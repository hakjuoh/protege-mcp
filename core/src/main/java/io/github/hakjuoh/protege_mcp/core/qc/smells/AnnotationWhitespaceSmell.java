package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class AnnotationWhitespaceSmell implements SmellCheck {

    @Override
    public String id() {
        return "annotation_whitespace";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (examples.size() >= ctx.cap()) break;
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                if (!EntityVocabulary.isLabelProperty(prop, ctx.labelProps())
                        && !EntityVocabulary.isDefinitionProperty(prop, ctx.defProps())) {
                    continue;
                }
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String raw = lit.getLiteral();
                if (raw.isBlank() || !raw.equals(raw.trim()) || raw.contains("  ")) {
                    examples.add(Map.of(
                            "entity", subjIri.toString(),
                            "property", prop.getIRI().toString(),
                            "value", raw));
                }
            }
        }
        return SmellCheck.smellCheck("annotation_whitespace", "info",
                "Label or definition literal has leading/trailing whitespace, consecutive spaces, or is blank.",
                examples);
    }
}
