package io.github.hakjuoh.protege_mcp.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;

class ProtegeFocusLinksTest {

    private static final String TRAINING_IRI =
            "https://spec.industrialontologies.org/ontology/construct/MachineLearningTraining";
    private static final String PROP_A_IRI =
            "https://spec.industrialontologies.org/ontology/construct/hasConfigurationSettingAtSomeTime";
    private static final String PROP_B_IRI =
            "https://spec.industrialontologies.org/ontology/construct/isConfigurationSettingOfAtSomeTime";

    private static final Map<String, String> TOKENS = Map.of(
            "iof-constr:MachineLearningTraining", TRAINING_IRI,
            "MachineLearningTraining", TRAINING_IRI,
            TRAINING_IRI, TRAINING_IRI,
            "hasConfigurationSettingAtSomeTime", PROP_A_IRI,
            "isConfigurationSettingOfAtSomeTime", PROP_B_IRI);

    @Test
    void roundTripsFocusUrlAndTooltip() {
        String url = ProtegeFocusLinks.buildFocusUrl(TRAINING_IRI);
        assertTrue(ProtegeFocusLinks.isFocusUrl(url));
        ProtegeFocusLinks.FocusTarget target = ProtegeFocusLinks.parseFocusUrl(url);
        assertNotNull(target);
        assertEquals(TRAINING_IRI, target.entity());
        assertNull(target.entityType());
        assertEquals("Focus in Protégé: " + TRAINING_IRI, ProtegeFocusLinks.tooltipFor(url));

        assertFalse(ProtegeFocusLinks.isFocusUrl("https://example.org/foo"));
        assertNull(ProtegeFocusLinks.parseFocusUrl("https://example.org/foo"));
    }

    @Test
    void linkifiesCuriesLocalNamesInlineCodeAndTablesWhilePreservingFencesAndExistingLinks() {
        String md = String.join("\n",
                "Inspect iof-constr:MachineLearningTraining and `hasConfigurationSettingAtSomeTime`.",
                "Pair: hasConfigurationSettingAtSomeTime ↔ isConfigurationSettingOfAtSomeTime.",
                "Existing [MachineLearningTraining](https://example.org/docs) stays intact.",
                "",
                "```sparql",
                "SELECT ?x WHERE { ?x a iof-constr:MachineLearningTraining }",
                "```",
                "",
                "| Property | Inverse |",
                "| --- | --- |",
                "| hasConfigurationSettingAtSomeTime | isConfigurationSettingOfAtSomeTime |");

        String linked = ProtegeFocusLinks.linkifyMarkdown(md, TOKENS::get);

        String trainingUrl = ProtegeFocusLinks.buildFocusUrl(TRAINING_IRI);
        String propAUrl = ProtegeFocusLinks.buildFocusUrl(PROP_A_IRI);
        String propBUrl = ProtegeFocusLinks.buildFocusUrl(PROP_B_IRI);

        assertTrue(linked.contains("[iof-constr:MachineLearningTraining](" + trainingUrl + ")"));
        assertTrue(linked.contains("[`hasConfigurationSettingAtSomeTime`](" + propAUrl + ")"));
        assertTrue(linked.contains("[isConfigurationSettingOfAtSomeTime](" + propBUrl + ")"));
        // Existing link untouched
        assertTrue(linked.contains("[MachineLearningTraining](https://example.org/docs)"));
        // Fenced code block untouched
        assertTrue(linked.contains("SELECT ?x WHERE { ?x a iof-constr:MachineLearningTraining }"));
        // Table cells linkified
        assertTrue(linked.contains("| [hasConfigurationSettingAtSomeTime](" + propAUrl
                + ") | [isConfigurationSettingOfAtSomeTime](" + propBUrl + ") |"));
    }

    @Test
    void chatMarkdownAttachesLinkUrlForProtegeFocusScheme() {
        String url = ProtegeFocusLinks.buildFocusUrl(TRAINING_IRI);
        List<ChatMarkdown.Run> runs = ChatMarkdown.render(
                "See [MachineLearningTraining](" + url + ") and [bad](javascript:alert(1)).",
                13, ChatMarkdown.Palette.light());

        boolean foundFocusLink = runs.stream()
                .anyMatch(r -> url.equals(r.attributes().getAttribute(ChatMarkdown.LINK_URL)));
        boolean foundUnsafeLink = runs.stream()
                .anyMatch(r -> r.attributes().getAttribute(ChatMarkdown.LINK_URL) != null
                        && String.valueOf(r.attributes().getAttribute(ChatMarkdown.LINK_URL))
                                .startsWith("javascript:"));

        assertTrue(foundFocusLink, "protege://focus link must carry ChatMarkdown.LINK_URL");
        assertFalse(foundUnsafeLink, "javascript: scheme must remain blocked");
    }

    @Test
    void assistantSegmentRendersFocusLinksWhilePreservingOriginalSourceMarkdown() throws Exception {
        String raw = "Updated `hasConfigurationSettingAtSomeTime` and isConfigurationSettingOfAtSomeTime.";
        StyledDocument doc = new DefaultStyledDocument();
        AssistantSegment segment = new AssistantSegment();
        segment.setMarkdownPreprocessor(md -> ProtegeFocusLinks.linkifyMarkdown(md, TOKENS::get));

        segment.appendAndRender(doc, raw, 13, ChatMarkdown.Palette.light());
        String savedSource = segment.close(doc);

        assertEquals(raw, savedSource, "Copy-as-Markdown source must remain unmodified");
        assertEquals(raw, AssistantSegment.sourceAt(doc, 0));

        String propAUrl = ProtegeFocusLinks.buildFocusUrl(PROP_A_IRI);
        String propBUrl = ProtegeFocusLinks.buildFocusUrl(PROP_B_IRI);
        boolean foundA = false;
        boolean foundB = false;
        for (int i = 0; i < doc.getLength(); i++) {
            Object link = doc.getCharacterElement(i).getAttributes().getAttribute(ChatMarkdown.LINK_URL);
            if (propAUrl.equals(link)) {
                foundA = true;
            }
            if (propBUrl.equals(link)) {
                foundB = true;
            }
        }
        assertTrue(foundA, "Rendered document must contain clickable focus link for prop A");
        assertTrue(foundB, "Rendered document must contain clickable focus link for prop B");
    }

    @Test
    void linkifiesLowercaseEntityNamesInInlineCodeAndRelationPairsButNotPlainProse() {
        String executedIri = "https://spec.industrialontologies.org/ontology/construct/executed";
        String isExecutedInIri = "https://spec.industrialontologies.org/ontology/construct/isExecutedIn";
        Map<String, String> map = Map.of(
                "executed", executedIri,
                "isExecutedIn", isExecutedInIri);

        String md = "An algorithm is executed here.\n"
                + "• `executed` ↔ `isExecutedIn`\n"
                + "• executed ↔ isExecutedIn";
        String linked = ProtegeFocusLinks.linkifyMarkdown(md, map::get);
        String execUrl = ProtegeFocusLinks.buildFocusUrl(executedIri);
        String invUrl = ProtegeFocusLinks.buildFocusUrl(isExecutedInIri);

        assertTrue(linked.startsWith("An algorithm is executed here.\n"),
                "Plain lowercase English word in prose must not be linkified");
        assertTrue(linked.contains("[`executed`](" + execUrl + ") ↔ [`isExecutedIn`](" + invUrl + ")"));
        assertTrue(linked.contains("[executed](" + execUrl + ") ↔ [isExecutedIn](" + invUrl + ")"));
    }
}
