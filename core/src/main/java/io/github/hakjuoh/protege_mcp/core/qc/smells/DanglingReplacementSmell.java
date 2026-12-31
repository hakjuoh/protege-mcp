package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

public final class DanglingReplacementSmell implements SmellCheck {

    @Override
    public String id() {
        return "dangling_replacement";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<String> replacedByProps = EntityVocabulary.resolveReplacedByProperties(ctx.closure());
        boolean hasUnloadedImports = hasUnloadedImports(ctx.closure());
        Set<IRI> declaredIris = SmellHelpers.collectDeclaredIris(ctx.closure());
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(ctx.scope(), ctx.closure()).all) {
            if (examples.size() >= ctx.cap()) break;
            if (EntityVocabulary.isReserved(entity)) continue;
            for (OWLOntology ont : ctx.scope()) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    if (!replacedByProps.contains(ann.getProperty().getIRI().toString())) continue;
                    IRI target = ann.getValue().asIRI().orNull();
                    if (target == null) continue;
                    String reason = null;
                    if (target.equals(entity.getIRI())) {
                        reason = "self_replacement";
                    } else if (isDeprecatedIri(target, ctx.closure())) {
                        reason = "target_deprecated";
                    } else if (!hasUnloadedImports && !declaredIris.contains(target)
                            && !isCoreBuiltinIri(target.toString())) {
                        reason = "target_undeclared";
                    }
                    if (reason != null) {
                        examples.add(Map.of(
                                "entity", entity.getIRI().toString(),
                                "target", target.toString(),
                                "reason", reason));
                        if (examples.size() >= ctx.cap()) break;
                    }
                }
                if (examples.size() >= ctx.cap()) break;
            }
        }
        return SmellCheck.smellCheck("dangling_replacement", "warn",
                "Replacement pointer references itself, a deprecated term, or an undeclared IRI.",
                examples);
    }

    private static boolean hasUnloadedImports(Set<OWLOntology> closure) {
        Set<IRI> loaded = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            IRI ontIri = ont.getOntologyID().getOntologyIRI().orNull();
            if (ontIri != null) loaded.add(ontIri);
            IRI verIri = ont.getOntologyID().getVersionIRI().orNull();
            if (verIri != null) loaded.add(verIri);
        }
        for (OWLOntology ont : closure) {
            for (OWLImportsDeclaration decl : ont.getImportsDeclarations()) {
                if (!loaded.contains(decl.getIRI())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isDeprecatedIri(IRI target, Set<OWLOntology> closure) {
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(target)) {
                if (ax.getProperty().isDeprecated() && ax.getValue() instanceof OWLLiteral lit) {
                    if ("true".equalsIgnoreCase(lit.getLiteral().trim())) return true;
                }
            }
        }
        return false;
    }

    private static boolean isCoreBuiltinIri(String iri) {
        return iri.startsWith("http://www.w3.org/2002/07/owl#")
                || iri.startsWith("http://www.w3.org/1999/02/22-rdf-syntax-ns#")
                || iri.startsWith("http://www.w3.org/2000/01/rdf-schema#")
                || iri.startsWith("http://www.w3.org/2001/XMLSchema#");
    }
}
