package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.util.OWLObjectDuplicator;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.AnnotationNormalizeConfig;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.AnnotationNormalizeResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.MigrateDeprecatedResult;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Deterministic planners for ontology maintenance: deprecated-entity reference migration and bulk
 * annotation normalization.
 */
final class OntologyMaintenanceRefactorer {

    private OntologyMaintenanceRefactorer() {
    }

    static IRI discoverReplacedBy(
            Set<OWLOntology> closure,
            IRI entityIri,
            OWLAnnotationProperty preferredProp) {
        if (closure == null || entityIri == null) {
            return null;
        }
        Set<IRI> candidateProps = new LinkedHashSet<>();
        if (preferredProp != null) {
            candidateProps.add(preferredProp.getIRI());
        }
        List<String> discovered = new ArrayList<>();
        for (String propIri : EntityVocabulary.resolveReplacedByProperties(closure)) {
            if (!EntityVocabulary.DCTERMS_IS_REPLACED_BY.equals(propIri)) {
                discovered.add(propIri);
            }
        }
        Collections.sort(discovered);
        for (String propIri : discovered) {
            candidateProps.add(IRI.create(propIri));
        }
        candidateProps.add(IRI.create(EntityVocabulary.DCTERMS_IS_REPLACED_BY));

        for (IRI propIri : candidateProps) {
            for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(closure)) {
                for (OWLAnnotationAssertionAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getAnnotationAssertionAxioms(entityIri))) {
                    if (ax.getProperty().getIRI().equals(propIri)
                            && ax.getValue() instanceof IRI val) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    static MigrateDeprecatedResult planMigrateDeprecatedReferences(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            OWLEntity deprecatedEntity,
            IRI replacementIri) {
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(deprecatedEntity, "deprecatedEntity");
        Objects.requireNonNull(replacementIri, "replacementIri");
        if (deprecatedEntity.getIRI().equals(replacementIri)) {
            throw new IllegalArgumentException(
                    "Replacement IRI must differ from deprecated entity IRI <" + replacementIri + ">.");
        }
        OWLObjectDuplicator duplicator = new OWLObjectDuplicator(
                df, Map.of(deprecatedEntity.getIRI(), replacementIri));
        List<OWLOntologyChange> changes = new ArrayList<>();
        int migratedAxioms = 0;
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            Set<OWLAxiom> queuedAdds = new LinkedHashSet<>();
            for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(ont.getReferencingAxioms(deprecatedEntity))) {
                if (!ax.isLogicalAxiom()) {
                    continue;
                }
                OWLAxiom rewritten = duplicator.duplicateObject(ax);
                if (rewritten.equals(ax)) {
                    continue;
                }
                changes.add(new RemoveAxiom(ont, ax));
                if (!ont.containsAxiom(rewritten) && queuedAdds.add(rewritten)) {
                    changes.add(new AddAxiom(ont, rewritten));
                }
                migratedAxioms++;
            }
        }
        return new MigrateDeprecatedResult(
                List.copyOf(changes),
                migratedAxioms,
                OntologyRefactorSupport.affectedOntologyLabels(changes));
    }

    static AnnotationNormalizeResult planNormalizeAnnotations(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            AnnotationNormalizeConfig cfg) {
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(cfg, "cfg");
        Set<OWLOntology> effectiveClosure = closure == null ? targets : closure;

        boolean hasSetLang = cfg.setLang() != null && !cfg.setLang().isBlank();
        boolean hasPropMove = cfg.fromProperty() != null || cfg.toProperty() != null;
        if ((cfg.fromProperty() == null) != (cfg.toProperty() == null)) {
            throw new IllegalArgumentException(
                    "Both 'from_property' and 'to_property' must be provided together.");
        }
        if (cfg.fromProperty() != null && cfg.fromProperty().equals(cfg.toProperty())) {
            throw new IllegalArgumentException("'from_property' and 'to_property' must differ.");
        }
        if (cfg.stripLang() && hasSetLang) {
            throw new IllegalArgumentException("'set_lang' and 'strip_lang' cannot be used together.");
        }
        if (!cfg.trimWhitespace() && !cfg.collapseWhitespace()
                && !hasSetLang && !cfg.stripLang() && !hasPropMove) {
            throw new IllegalArgumentException("Specify at least one normalization action "
                    + "(trim_whitespace, collapse_whitespace, set_lang, strip_lang, or "
                    + "from_property + to_property).");
        }

        Set<IRI> propFilter = cfg.propertyFilter() != null ? cfg.propertyFilter() : Set.of();
        Set<IRI> effectivePropFilter = !propFilter.isEmpty()
                ? propFilter
                : (cfg.fromProperty() != null ? Set.of(cfg.fromProperty().getIRI()) : Set.of());
        Set<IRI> entityFilter = cfg.entityFilter() != null ? cfg.entityFilter() : Set.of();
        String targetLang = hasSetLang ? cfg.setLang().trim() : null;

        List<OWLOntologyChange> changes = new ArrayList<>();
        int normalizedAxioms = 0;

        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            Set<OWLAxiom> queuedAdds = new LinkedHashSet<>();
            Set<OWLAnnotationProperty> declaredProps = new LinkedHashSet<>();
            for (OWLAnnotationAssertionAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.ANNOTATION_ASSERTION))) {
                if (!entityFilter.isEmpty()) {
                    if (!(ax.getSubject() instanceof IRI subj) || !entityFilter.contains(subj)) {
                        continue;
                    }
                }
                if (!effectivePropFilter.isEmpty()
                        && !effectivePropFilter.contains(ax.getProperty().getIRI())) {
                    continue;
                }
                OWLAnnotationProperty newProp =
                        (cfg.fromProperty() != null && ax.getProperty().equals(cfg.fromProperty()))
                                ? cfg.toProperty()
                                : ax.getProperty();
                OWLAnnotationValue newVal = ax.getValue();
                if (ax.getValue() instanceof OWLLiteral lit) {
                    if (cfg.langFilter() != null) {
                        String lf = cfg.langFilter().trim();
                        if (lf.isEmpty() || "none".equalsIgnoreCase(lf)) {
                            if (lit.hasLang()) {
                                continue;
                            }
                        } else if (!lit.hasLang() || !lit.getLang().equalsIgnoreCase(lf)) {
                            continue;
                        }
                    }
                    boolean isTextLiteral = lit.isRDFPlainLiteral()
                            || lit.getDatatype().isString()
                            || lit.hasLang();
                    if (isTextLiteral) {
                        String text = lit.getLiteral();
                        if (cfg.collapseWhitespace()) {
                            text = OntologyRefactorSupport.MULTI_SPACE.matcher(text.trim()).replaceAll(" ");
                        } else if (cfg.trimWhitespace()) {
                            text = text.trim();
                        }
                        if (cfg.stripLang()) {
                            newVal = df.getOWLLiteral(text);
                        } else if (targetLang != null) {
                            if (!lit.hasLang() || cfg.overwriteLang()
                                    || lit.getLang().equalsIgnoreCase(targetLang)) {
                                newVal = df.getOWLLiteral(text, targetLang);
                            } else if (!text.equals(lit.getLiteral())) {
                                newVal = df.getOWLLiteral(text, lit.getLang());
                            }
                        } else if (!text.equals(lit.getLiteral())) {
                            if (lit.hasLang()) {
                                newVal = df.getOWLLiteral(text, lit.getLang());
                            } else if (lit.isRDFPlainLiteral()) {
                                newVal = df.getOWLLiteral(text, (String) null);
                            } else {
                                newVal = df.getOWLLiteral(text, lit.getDatatype());
                            }
                        }
                    }
                } else if (cfg.langFilter() != null) {
                    continue;
                }

                OWLAnnotationAssertionAxiom updated = df.getOWLAnnotationAssertionAxiom(
                        newProp, ax.getSubject(), newVal, ax.getAnnotations());
                if (!updated.equals(ax)) {
                    if (!newProp.equals(ax.getProperty()) && !newProp.isBuiltIn()
                            && !ont.isDeclared(newProp)
                            && (!effectiveClosure.contains(ont)
                                    || !OntologyRefactorSupport.isDeclaredAnywhere(effectiveClosure, newProp))
                            && declaredProps.add(newProp)) {
                        changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(newProp)));
                    }
                    changes.add(new RemoveAxiom(ont, ax));
                    if (!ont.containsAxiom(updated) && queuedAdds.add(updated)) {
                        changes.add(new AddAxiom(ont, updated));
                    }
                    normalizedAxioms++;
                }
            }
        }

        OntologyRefactorSupport.AxiomChangeCounts counts = OntologyRefactorSupport.countAxiomChanges(changes);
        return new AnnotationNormalizeResult(
                List.copyOf(changes),
                normalizedAxioms,
                counts.removed(),
                counts.added(),
                OntologyRefactorSupport.affectedOntologyLabels(changes),
                List.of());
    }
}
