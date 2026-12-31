package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class InconsistentAnnotationPropertySmell implements SmellCheck {

    @Override
    public String id() {
        return "inconsistent_annotation_property";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<IRI> tboxIris = new LinkedHashSet<>();
        Set<IRI> individualIris = new LinkedHashSet<>();
        for (OWLOntology ont : ctx.closure()) {
            ont.getClassesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getObjectPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getDataPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getAnnotationPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getIndividualsInSignature().forEach(e -> individualIris.add(e.getIRI()));
        }
        Map<String, Integer> propCounts = new LinkedHashMap<>();
        Map<String, Set<String>> propByEntity = new LinkedHashMap<>();
        Set<String> allDefCandidates = new LinkedHashSet<>(ctx.defProps());
        allDefCandidates.addAll(EntityVocabulary.DEDICATED_DEFINITION_PROPERTIES);
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                if (individualIris.contains(subjIri) && !tboxIris.contains(subjIri)) continue;
                String propIri = ax.getProperty().getIRI().toString();
                if (!allDefCandidates.contains(propIri)) continue;
                String subj = subjIri.toString();
                propByEntity.computeIfAbsent(subj, ignored -> new LinkedHashSet<>()).add(propIri);
                propCounts.merge(propIri, 1, Integer::sum);
            }
        }
        if (propCounts.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        if (!ctx.hints().definitionProperties().isEmpty()) {
            for (var entry : propByEntity.entrySet()) {
                if (examples.size() >= ctx.cap()) break;
                Set<String> used = entry.getValue();
                boolean hasPolicyDef = used.stream().anyMatch(ctx.hints().definitionProperties()::contains);
                if (!hasPolicyDef) {
                    examples.add(Map.of(
                            "entity", entry.getKey(),
                            "used_properties", List.copyOf(used),
                            "expected_properties", List.copyOf(ctx.hints().definitionProperties())));
                }
            }
            return SmellCheck.smellCheck("inconsistent_annotation_property", "warn",
                    "Entities use a definition property outside the project policy's configured definition properties.",
                    examples);
        }
        if (propCounts.size() < 2) {
            return null;
        }
        String dominant = propCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        if (dominant == null) {
            return null;
        }
        for (var entry : propByEntity.entrySet()) {
            if (examples.size() >= ctx.cap()) break;
            Set<String> used = entry.getValue();
            if (!used.contains(dominant)) {
                examples.add(Map.of(
                        "entity", entry.getKey(),
                        "used_properties", List.copyOf(used),
                        "dominant_property", dominant));
            }
        }
        return SmellCheck.smellCheck("inconsistent_annotation_property", "warn",
                "Entities use an alternate definition property instead of the dominant ontology definition property.",
                examples);
    }
}
