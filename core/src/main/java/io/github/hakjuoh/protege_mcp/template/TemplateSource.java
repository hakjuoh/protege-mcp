package io.github.hakjuoh.protege_mcp.template;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Strict UTF-8 decoding and raw-byte SHA-256 digest calculation for template sources. */
public final class TemplateSource {

    public record Decoded(String text, String rawDigest, boolean validUtf8, String errorMessage) { }

    private TemplateSource() {
    }

    public static Decoded decode(byte[] rawBytes) {
        byte[] safe = rawBytes == null ? new byte[0] : rawBytes;
        String digest = sha256Hex(safe);
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(safe))
                    .toString();
            return new Decoded(text, digest, true, null);
        } catch (CharacterCodingException e) {
            return new Decoded("", digest, false, "Template source is not valid UTF-8.");
        }
    }

    public static TemplateDocument invalidEncodingDocument(String sourcePath, TemplateProfile profile,
            String rawDigest, String errorMessage) {
        return new TemplateDocument(
                sourcePath,
                "",
                rawDigest,
                profile,
                List.of(),
                List.of(),
                Map.of(),
                List.of(TemplateDiagnostic.error("invalid_encoding", errorMessage, 1, 1, null, null, null)),
                null);
    }

    public static String stripLeadingBom(String content) {
        if (content == null) {
            return "";
        }
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }

    public static int[] buildLineStarts(String content) {
        if (content == null || content.isEmpty()) {
            return new int[] { 0 };
        }
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        int[] result = new int[starts.size()];
        for (int i = 0; i < starts.size(); i++) {
            result[i] = starts.get(i);
        }
        return result;
    }

    public static int lineNumberAt(int[] lineStarts, long characterPosition) {
        if (lineStarts == null || lineStarts.length == 0) {
            return 1;
        }
        int offset = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, characterPosition));
        int idx = Arrays.binarySearch(lineStarts, offset);
        return idx >= 0 ? idx + 1 : -idx - 1;
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
