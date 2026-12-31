package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class DuplicateDefinitionSmell implements SmellCheck {

    @Override
    public String id() {
        return "duplicate_definition";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<String, Set<String>> byDef = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                if (!EntityVocabulary.isDefinitionProperty(ax.getProperty(), ctx.defProps())) continue;
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String norm = lit.getLiteral().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
                if (norm.length() < 8) continue;
                byDef.computeIfAbsent(norm, ignored -> new LinkedHashSet<>()).add(subjIri.toString());
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var e : byDef.entrySet()) {
            if (examples.size() >= ctx.cap()) break;
            if (e.getValue().size() > 1) {
                examples.add(Map.of(
                        "entities", List.copyOf(e.getValue()),
                        "definition", e.getKey()));
            }
        }
        return SmellCheck.smellCheck("duplicate_definition", "warn",
                "Distinct entities share identical normalized textual definitions.",
                examples);
    }
}
