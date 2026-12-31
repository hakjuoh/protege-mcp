package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

public final class ImportedLabelCollisionSmell implements SmellCheck {

    @Override
    public String id() {
        return "imported_label_collision";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<OWLOntology> imported = new LinkedHashSet<>(ctx.closure());
        imported.remove(ctx.active());
        if (imported.isEmpty()) return null;
        Map<String, String> importedLabels = new LinkedHashMap<>();
        for (OWLOntology ont : imported) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn() || ctx.active().containsEntityInSignature(e.getIRI())) continue;
                String lbl = HeadlessEntitySupport.preferredLabel(e, ctx.closure());
                if (lbl != null && !lbl.isBlank()) {
                    importedLabels.putIfAbsent(
                            lbl.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT),
                            e.getIRI().toString());
                }
            }
        }
        if (importedLabels.isEmpty()) return null;
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity e : ctx.active().getSignature()) {
            if (e.isBuiltIn() || examples.size() >= ctx.cap()) continue;
            if (SmellHelpers.declaredIn(e, imported)) continue;
            String lbl = HeadlessEntitySupport.preferredLabel(e, ctx.closure());
            if (lbl == null || lbl.isBlank()) continue;
            String norm = lbl.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            String impIri = importedLabels.get(norm);
            if (impIri != null && !impIri.equals(e.getIRI().toString())) {
                examples.add(Map.of(
                        "owned_entity", e.getIRI().toString(),
                        "imported_entity", impIri,
                        "label", lbl));
            }
        }
        return SmellCheck.smellCheck("imported_label_collision", "warn",
                "Owned entity duplicates the preferred label of an imported upstream entity.",
                examples);
    }
}
