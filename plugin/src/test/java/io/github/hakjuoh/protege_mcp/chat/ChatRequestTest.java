package io.github.hakjuoh.protege_mcp.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatRequestTest {

    private static final McpEndpoint ENDPOINT = new McpEndpoint("http://127.0.0.1:8123/mcp", "tok");

    @Test
    void providerPromptExpandsAttachmentPlaceholders(@TempDir Path dir) throws Exception {
        Path image = Files.writeString(dir.resolve("mock.png"), "not really an image");
        ChatAttachment pasted = ChatAttachment.pastedText("Pasted content #1: 2,100 chars", "long body");
        ChatAttachment img = ChatAttachment.image("Image #1", image.toFile(), "image/png");

        ChatRequest req = new ChatRequest("", "please inspect [Pasted content #1: 2,100 chars] and [Image #1]",
                null, ENDPOINT, List.of(pasted, img));

        String prompt = req.providerPrompt();
        assertTrue(prompt.contains("please inspect"));
        assertTrue(prompt.contains("[Pasted content #1: 2,100 chars]"));
        assertTrue(prompt.contains("long body"));
        assertTrue(prompt.contains("[Image #1]"));
        assertTrue(prompt.contains(image.toFile().getAbsolutePath()));
        assertEquals(List.of(image.toFile().getAbsoluteFile()), req.imageFiles());
        assertEquals(List.of(dir.toFile().getAbsoluteFile()), req.attachmentDirectories());
    }

    @Test
    void providerPromptIsUnchangedWithoutAttachments() {
        ChatRequest req = new ChatRequest("", "plain prompt", null, ENDPOINT);
        assertEquals("plain prompt", req.providerPrompt());
    }

    @Test
    void providerPromptPrependsSystemInstruction() {
        ChatRequest req = new ChatRequest("", "user request", null, ENDPOINT, List.of(), false, "", "", "SYSTEM INSTRUCTION");
        assertEquals("SYSTEM INSTRUCTION\n\nuser request", req.providerPrompt());
    }

    @Test
    void fileAttachmentExpandsToPathAndDirectory(@TempDir Path dir) throws Exception {
        Path doc = Files.writeString(dir.resolve("notes.txt"), "hello");
        ChatRequest req = new ChatRequest("", "see [File #1: notes.txt]", null, ENDPOINT,
                List.of(ChatAttachment.file("File #1: notes.txt", doc.toFile(), null)));

        String prompt = req.providerPrompt();
        assertTrue(prompt.contains("Attached file path: " + doc.toFile().getAbsolutePath()));
        assertTrue(req.imageFiles().isEmpty(), "a plain file is not a native image attachment");
        assertEquals(List.of(dir.toFile().getAbsoluteFile()), req.attachmentDirectories());
    }

    @Test
    void mixedAttachmentsKeepOrderDedupeDirsAndSplitImages(@TempDir Path a, @TempDir Path b) throws Exception {
        Path img = Files.writeString(a.resolve("shot.png"), "img");
        Path doc1 = Files.writeString(a.resolve("one.txt"), "1");   // same dir as the image -> deduped
        Path doc2 = Files.writeString(b.resolve("two.txt"), "2");
        ChatRequest req = new ChatRequest("", "[Image #1] [File #1: one.txt] [File #2: two.txt]", null, ENDPOINT,
                List.of(ChatAttachment.image("Image #1", img.toFile(), "image/png"),
                        ChatAttachment.file("File #1: one.txt", doc1.toFile(), null),
                        ChatAttachment.file("File #2: two.txt", doc2.toFile(), null)));

        assertEquals(List.of(img.toFile().getAbsoluteFile()), req.imageFiles(),
                "only the image is passed via a native image flag");
        assertEquals(List.of(a.toFile().getAbsoluteFile(), b.toFile().getAbsoluteFile()),
                req.attachmentDirectories(), "parent dirs are deduped, in prompt order");
    }

    @Test
    void sanitizeLabelStripsCharactersThatCouldForgeAPlaceholder() {
        // A filename like "notes-[Image #1].csv" must not embed another attachment's "[Image #1]" placeholder.
        assertEquals("notes-_Image _1_.csv", ChatAttachment.sanitizeLabel("notes-[Image #1].csv"));
        assertEquals("plain.txt", ChatAttachment.sanitizeLabel("plain.txt"));
        assertEquals("", ChatAttachment.sanitizeLabel(null));
    }

    @Test
    void largePastedTextIsReferencedByPathNotInlined(@TempDir Path dir) throws Exception {
        Path buf = Files.writeString(dir.resolve("pasted.txt"), "BODYTEXT");
        ChatRequest req = new ChatRequest("", "see [Pasted content #1: 9,000 chars]", null, ENDPOINT,
                List.of(ChatAttachment.pastedTextFile("Pasted content #1: 9,000 chars", "BODYTEXT",
                        buf.toFile())));

        String prompt = req.providerPrompt();
        assertTrue(prompt.contains("saved to local file: " + buf.toFile().getAbsolutePath()));
        assertFalse(prompt.contains("Full pasted text:\nBODYTEXT"), "the body must not be inlined on the argv");
        assertEquals(List.of(dir.toFile().getAbsoluteFile()), req.attachmentDirectories());
    }

    @Test
    void transcriptTextExpandsPastedContentAndKeepsOtherPlaceholders(@TempDir Path dir) throws Exception {
        Path image = Files.writeString(dir.resolve("diagram.png"), "img");
        Path doc = Files.writeString(dir.resolve("spec.txt"), "spec");
        Path largeBuf = Files.writeString(dir.resolve("pasted.txt"), "LARGE_BODY");
        ChatAttachment inline = ChatAttachment.pastedText(
                "Pasted content #1: 2,135 chars", "\r\nLine 1\r\nLine 2\r\n");
        ChatAttachment fileBacked = ChatAttachment.pastedTextFile(
                "Pasted content #2: 9,000 chars", "LARGE_BODY", largeBuf.toFile());
        ChatAttachment img = ChatAttachment.image("Image #1", image.toFile(), "image/png");
        ChatAttachment file = ChatAttachment.file("File #1: spec.txt", doc.toFile(), "text/plain");

        assertEquals("Line 1\nLine 2",
                ChatRequest.transcriptText("[Pasted content #1: 2,135 chars]", List.of(inline)));

        String mixed = ChatRequest.transcriptText(
                "Review:\n[Pasted content #1: 2,135 chars]\nAnd:\n[Pasted content #2: 9,000 chars]\n"
                        + "With [Image #1] and [File #1: spec.txt]",
                List.of(inline, fileBacked, img, file));
        assertEquals("Review:\n\nLine 1\nLine 2\n\nAnd:\nLARGE_BODY\nWith [Image #1] and [File #1: spec.txt]",
                mixed);
    }

    @Test
    void transcriptTextDoesNotReExpandPlaceholderAppearingInsidePastedBody() {
        ChatAttachment first = ChatAttachment.pastedText(
                "Pasted content #1: 2,100 chars", "literal [Pasted content #2: 2,200 chars] $1 \\n");
        ChatAttachment second = ChatAttachment.pastedText(
                "Pasted content #2: 2,200 chars", "SECOND");

        String expanded = ChatRequest.transcriptText(
                "[Pasted content #1: 2,100 chars]\n---\n[Pasted content #2: 2,200 chars]",
                List.of(first, second));
        assertEquals("literal [Pasted content #2: 2,200 chars] $1 \\n\n---\nSECOND", expanded);
    }

    @Test
    void transcriptTextHandlesEmptyAndWhitespaceOnlyPastedContent() {
        assertEquals("", ChatRequest.transcriptText(null, List.of()));
        assertEquals("plain", ChatRequest.transcriptText("plain", List.of()));

        ChatAttachment blank = ChatAttachment.pastedText("Pasted content #1: 2,000 chars", "   \n  ");
        assertEquals("[Pasted content #1: 2,000 chars]",
                ChatRequest.transcriptText("[Pasted content #1: 2,000 chars]", List.of(blank)));
    }
}
