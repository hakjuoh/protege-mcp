package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class PunningUsageSmell implements SmellCheck {

    @Override
    public String id() {
        return "punning_usage";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<IRI, Set<String>> typesByIri = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn() || EntityVocabulary.isReserved(e)) continue;
                typesByIri.computeIfAbsent(e.getIRI(), ignored -> new LinkedHashSet<>())
                        .add(e.getEntityType().getName());
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : typesByIri.entrySet()) {
            if (examples.size() >= ctx.cap()) break;
            if (entry.getValue().size() >= 2) {
                examples.add(Map.of(
                        "iri", entry.getKey().toString(),
                        "entity_types", List.copyOf(entry.getValue())));
            }
        }
        return SmellCheck.smellCheck("punning_usage", "info",
                "IRI is punned across multiple OWL entity types (e.g., Class and NamedIndividual).",
                examples);
    }
}
