package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.LinkedHashSet;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;

/** Partitioned signature of an audited ontology scope for structural and governance QC. */
public final class OwnedSignature {

    public final Set<OWLEntity> all = new LinkedHashSet<>();
    public final Set<OWLClass> classes = new LinkedHashSet<>();
    public final Set<OWLObjectProperty> objectProperties = new LinkedHashSet<>();
    public final Set<OWLDataProperty> dataProperties = new LinkedHashSet<>();
    public final Set<OWLEntity> labelBearing = new LinkedHashSet<>();
    public final Set<OWLEntity> labelable = new LinkedHashSet<>();
    public final Set<OWLEntity> definable = new LinkedHashSet<>();
    public final Set<OWLEntity> declaredInClosure = new LinkedHashSet<>();

    private OwnedSignature() {
    }

    public static OwnedSignature of(Set<OWLOntology> scope, Set<OWLOntology> closure) {
        OwnedSignature signature = new OwnedSignature();
        scope.forEach(ontology -> signature.all.addAll(OwlDocumentSignature.of(ontology)));
        for (OWLOntology ontology : scope) {
            ontology.getClassesInSignature().stream()
                    .filter(value -> !EntityVocabulary.isReserved(value))
                    .forEach(signature.classes::add);
        }
        Set<OWLEntity> declaredInScope = declarations(scope);
        Set<OWLEntity> declaredInClosure = new LinkedHashSet<>(declaredInScope);
        declaredInClosure.addAll(declarations(closure));
        signature.declaredInClosure.addAll(declaredInClosure);
        for (OWLEntity entity : signature.all) {
            if (EntityVocabulary.isReserved(entity)) {
                continue;
            }
            if (entity.isOWLClass() || entity.isOWLObjectProperty() || entity.isOWLDataProperty()
                    || entity.isOWLNamedIndividual()) {
                signature.labelBearing.add(entity);
            }
            if (!declaredInScope.contains(entity) && declaredInClosure.contains(entity)) {
                continue;
            }
            if (entity.isOWLClass()) {
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLObjectProperty()) {
                signature.objectProperties.add(entity.asOWLObjectProperty());
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLDataProperty()) {
                signature.dataProperties.add(entity.asOWLDataProperty());
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLNamedIndividual()) {
                signature.labelable.add(entity);
            } else if (entity.isOWLAnnotationProperty()) {
                signature.definable.add(entity);
            }
        }
        return signature;
    }

    private static Set<OWLEntity> declarations(Set<OWLOntology> ontologies) {
        Set<OWLEntity> declared = new LinkedHashSet<>();
        for (OWLOntology ontology : ontologies) {
            for (OWLDeclarationAxiom axiom : ontology.getAxioms(AxiomType.DECLARATION)) {
                declared.add(axiom.getEntity());
            }
        }
        return declared;
    }
}
