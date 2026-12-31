package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;

public final class UnusedImportSmell implements SmellCheck {

    @Override
    public String id() {
        return "unused_import";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        if (ctx.active().getLogicalAxiomCount() == 0) {
            return SmellCheck.smellCheck("unused_import", "info",
                    "Direct owl:imports module has no entities referenced by the ctx.active() ontology.",
                    List.of());
        }
        Set<IRI> referenced = new LinkedHashSet<>();
        for (OWLEntity e : ctx.active().getSignature()) {
            referenced.add(e.getIRI());
        }
        for (OWLAnnotation ann : ctx.active().getAnnotations()) {
            referenced.add(ann.getProperty().getIRI());
            IRI iriVal = ann.getValue().asIRI().orNull();
            if (iriVal != null) referenced.add(iriVal);
        }
        for (OWLAnnotationAssertionAxiom ax : ctx.active().getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
            IRI iriVal = ax.getValue().asIRI().orNull();
            if (iriVal != null) referenced.add(iriVal);
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLImportsDeclaration decl : ctx.active().getImportsDeclarations()) {
            if (examples.size() >= ctx.cap()) break;
            OWLOntology imported = findLoadedOntology(decl.getIRI(), ctx.closure());
            if (imported == null) continue;
            Set<IRI> importedDeclared = SmellHelpers.collectDeclaredIris(imported.getImportsClosure());
            if (importedDeclared.isEmpty()) continue;
            boolean anyUsed = false;
            for (IRI iri : importedDeclared) {
                if (referenced.contains(iri)) {
                    anyUsed = true;
                    break;
                }
            }
            if (!anyUsed) {
                examples.add(Map.of(
                        "imported_iri", decl.getIRI().toString(),
                        "declared_entities", importedDeclared.size()));
            }
        }
        return SmellCheck.smellCheck("unused_import", "info",
                "Direct owl:imports module has no entities referenced by the ctx.active() ontology.",
                examples);
    }

    private static OWLOntology findLoadedOntology(IRI importIri, Set<OWLOntology> closure) {
        for (OWLOntology ont : closure) {
            if (ont.getOntologyID().getOntologyIRI().asSet().contains(importIri)
                    || ont.getOntologyID().getVersionIRI().asSet().contains(importIri)) {
                return ont;
            }
        }
        return null;
    }
}
