package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class CircularDefinitionSmell implements SmellCheck {

    @Override
    public String id() {
        return "circular_definition";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= ctx.cap()) continue;
                if (!SmellHelpers.isOwnedClass(cls, ctx.includeImports(), ctx.ownedSig())) continue;
                String label = HeadlessEntitySupport.preferredLabel(cls, ctx.closure());
                if (label == null || label.trim().length() < 3) continue;
                String lblLower = label.trim().toLowerCase(Locale.ROOT);
                boolean hasDedicatedDef = false;
                List<OWLAnnotationAssertionAxiom> candidates = new ArrayList<>();
                for (OWLOntology o : ctx.closure()) {
                    for (OWLAnnotationAssertionAxiom ax : o.getAnnotationAssertionAxioms(cls.getIRI())) {
                        if (isFormalLogicDefinitionProperty(ax.getProperty(), ctx.closure())) {
                            continue;
                        }
                        if (EntityVocabulary.isDefinitionProperty(ax.getProperty(), ctx.defProps())
                                && ax.getValue() instanceof OWLLiteral lit
                                && !lit.getLiteral().isBlank()) {
                            candidates.add(ax);
                            if (!ax.getProperty().isComment()) {
                                hasDedicatedDef = true;
                            }
                        }
                    }
                }
                for (OWLAnnotationAssertionAxiom ax : candidates) {
                    if (hasDedicatedDef && ax.getProperty().isComment()) continue;
                    String def = ((OWLLiteral) ax.getValue()).getLiteral().trim();
                    String defLower = def.toLowerCase(Locale.ROOT);
                    String body = definiensBody(defLower, lblLower);
                    if (SmellHelpers.containsWholePhrase(body, lblLower)) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("entity", cls.getIRI().toString());
                        row.put("label", label);
                        row.put("property", ax.getProperty().getIRI().toString());
                        row.put("definition", def);
                        row.put("parents", SmellHelpers.directNamedParentLabels(cls, ctx.closure()));
                        row.put("formal_axioms", SmellHelpers.sampleFormalAxioms(cls, ctx.closure(), ctx.closure(), 5));
                        examples.add(row);
                        break;
                    }
                }
            }
        }
        return SmellCheck.smellReviewCheck("circular_definition", "warn",
                "Entity's natural-language definition directly contains its own preferred label.",
                examples, false);
    }

private static String stripParentheticalExamples(String text) {
    var m = SmellHelpers.PARENTHETICAL_EXAMPLE_START.matcher(text);
    if (!m.find()) {
        return text;
    }
    StringBuilder sb = new StringBuilder(text.length());
    int pos = 0;
    do {
        if (m.start() < pos) {
            continue;
        }
        sb.append(text, pos, m.start());
        int depth = 1;
        int i = m.start() + 1;
        while (i < text.length() && depth > 0) {
            char ch = text.charAt(i++);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
            }
        }
        sb.append(' ');
        pos = i;
    } while (m.find());
    if (pos < text.length()) {
        sb.append(text, pos, text.length());
    }
    return sb.toString();
}

private static String definiensBody(String defLower, String lblLower) {
    String cleaned = stripParentheticalExamples(defLower);
    var eqDefMatcher = SmellHelpers.EQ_DEF_PATTERN.matcher(cleaned);
    if (eqDefMatcher.find()) {
        cleaned = cleaned.substring(eqDefMatcher.end()).trim();
    } else {
        Pattern leadingDefiniendum = Pattern.compile(
                "^\\s*(?:\\(elucidation\\)\\s*)?(?:[a-z]\\s+is\\s+(?:a|an)\\s+|(?:a|an|the)\\s+)?'?"
                        + Pattern.quote(lblLower)
                        + "'?(?:\\s+[a-z])?(?:\\s+entity)?"
                        + "\\s*(?:is\\s+(?:a|an|the)\\b|is\\b|means\\b:?|refers\\s+to\\b|denotes\\b|holds\\s+between\\b|iff\\b|if\\b|:|\\()");
        var matcher = leadingDefiniendum.matcher(cleaned);
        if (matcher.find()) {
            cleaned = cleaned.substring(matcher.end()).trim();
        }
    }
    Pattern restatement = Pattern.compile(
            "(?:^|\\.\\s+)(?:a|an|the)\\s+"
                    + Pattern.quote(lblLower)
                    + "(?:\\s+[a-z])?(?:\\s+entity)?\\s+(?:is|can\\s+be|may\\s+be|refers\\s+to|denotes)\\b");
    return restatement.matcher(cleaned).replaceAll(" ").trim();
}

private static boolean isFormalLogicDefinitionProperty(OWLAnnotationProperty prop,
        Set<OWLOntology> closure) {
    String sf = prop.getIRI().getShortForm();
    if (sf != null) {
        String compact = sf.toLowerCase(Locale.ROOT).replaceAll("[_-]", "");
        if (compact.contains("firstorderlogic") || compact.contains("semiformal")
                || compact.contains("formaldefinition") || compact.contains("foldefinition")
                || compact.contains("folaxiom")) {
            return true;
        }
    }
    String lbl = HeadlessEntitySupport.preferredLabel(prop, closure);
    if (lbl != null) {
        String lower = lbl.toLowerCase(Locale.ROOT);
        return lower.contains("first order logic") || lower.contains("semi-formal")
                || lower.contains("semiformal");
    }
    return false;
}
}
