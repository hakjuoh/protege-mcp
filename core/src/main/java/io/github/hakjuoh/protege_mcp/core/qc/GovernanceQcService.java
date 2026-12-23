package io.github.hakjuoh.protege_mcp.core.qc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;

/** Shared IRI, annotation, import-layering, and policy governance stage. */
public final class GovernanceQcService {

    private GovernanceQcService() {
    }

    public record Result(QcStageExecution execution, Set<String> gatingIdentities) {
        public Result {
            gatingIdentities = Set.copyOf(gatingIdentities);
        }
    }

    /** Adapter-owned presentation and legacy annotation-property grounding. */
    public interface Presentation {
        String renderEntity(OWLEntity entity);
        String renderAxiom(OWLAxiom axiom);
        OWLAnnotationProperty resolveAnnotationProperty(String reference);
        Map<String, Object> entityList(Collection<? extends OWLEntity> entities, int limit);
        Map<String, Object> axiomList(Collection<? extends OWLAxiom> axioms, int limit);

        static Presentation canonical() {
            return CanonicalPresentation.INSTANCE;
        }
    }

    public static Result evaluate(OWLOntology active, Set<OWLOntology> closure,
            Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            PolicyGovernanceService.Rules policyRules, LocalDate today,
            List<Map<String, Object>> projectChecks, int limit, Presentation presentation) {
        return evaluate(active, closure, iriPattern, requiredNamespaces, requiredAnnotations,
                checkOwnership, policyRules, today, projectChecks, Set.of(), limit, presentation);
    }

    public static Result evaluate(OWLOntology active, Set<OWLOntology> closure,
            Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            PolicyGovernanceService.Rules policyRules, LocalDate today,
            List<Map<String, Object>> projectChecks, Set<String> evidencedExternalIris,
            int limit, Presentation presentation) {
        if (active == null || closure == null || requiredNamespaces == null
                || requiredAnnotations == null || today == null || projectChecks == null
                || presentation == null) {
            throw new IllegalArgumentException("governance inputs must not be null");
        }
        if (!closure.contains(active)) {
            throw new IllegalArgumentException("closure must contain the active ontology");
        }
        Set<String> evidenced = evidencedExternalIris == null ? Set.of() : evidencedExternalIris;
        Set<String> identities = new LinkedHashSet<>();
        List<Map<String, Object>> checks = intrinsicChecks(active, closure, iriPattern,
                requiredNamespaces, requiredAnnotations, checkOwnership, evidenced, limit,
                presentation, identities);
        checks.addAll(PolicyGovernanceService.checks(active, closure,
                policyRules == null ? PolicyGovernanceService.Rules.empty() : policyRules,
                today, limit));
        checks.addAll(projectChecks);

        List<Map<String, Object>> sanitized = new ArrayList<>();
        int warnings = 0;
        int errors = 0;
        for (Map<String, Object> check : checks) {
            Map<String, Object> copy = new LinkedHashMap<>(check);
            ModuleGovernanceService.drainAttributionIdentities(copy, identities);
            int count = number(copy.get("count"));
            String severity = String.valueOf(copy.get("severity"));
            if ("error".equals(severity)) errors += count;
            else if ("warning".equals(severity) || "warn".equals(severity)) warnings += count;
            sanitized.add(copy);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("violations", warnings + errors);
        summary.put("warnings", warnings);
        summary.put("errors", errors);
        Set<OWLOntology> scope = Set.of(active);
        OwnedSignature ownedSig = OwnedSignature.of(scope, closure);
        Set<OWLEntity> audited = new LinkedHashSet<>(ownedSig.labelable);
        audited.addAll(ownedSig.definable);
        summary.put("audited_entities", GovernanceSummary.summarizeAuditedEntities(audited, scope));
        summary.put("checks", sanitized);
        QcStageVerdict verdict = errors > 0 ? QcStageVerdict.FAIL
                : warnings > 0 ? QcStageVerdict.WARNING : QcStageVerdict.PASS;
        return new Result(new QcStageExecution("governance", verdict, null, summary), identities);
    }

    private static List<Map<String, Object>> intrinsicChecks(OWLOntology active,
            Set<OWLOntology> closure, Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            Set<String> evidencedExternalIris, int limit,
            Presentation presentation, Set<String> gatingIdentities) {
        return evaluateIntrinsicChecks(active, Set.of(active), closure, iriPattern,
                requiredNamespaces, requiredAnnotations, checkOwnership, evidencedExternalIris,
                Set.of(), limit, presentation, null, gatingIdentities);
    }

    /**
     * Evaluate the intrinsic governance checks ({@code iri_policy}, {@code required_annotations},
     * {@code import_layering}) over {@code scope} using {@code presentation}. Shared by both
     * {@code validate_governance} and {@code run_project_qc} / {@code run_qc_suite}.
     */
    public static List<Map<String, Object>> evaluateIntrinsicChecks(OWLOntology active,
            Set<OWLOntology> scope, Set<OWLOntology> closure, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations,
            boolean checkOwnership, Set<String> evidencedExternalIris, Set<String> entityTypes,
            int limit, Presentation presentation, List<String> notesOut,
            Set<String> gatingIdentities) {
        OwnedSignature signature = OwnedSignature.of(scope, closure);
        Set<String> types = entityTypes == null ? Set.of() : entityTypes;
        List<GovFinding> findings = new ArrayList<>();
        if (iriPattern != null || !requiredNamespaces.isEmpty()) {
            findings.add(iriPolicy(signature, iriPattern, requiredNamespaces,
                    evidencedExternalIris, types, presentation));
        }
        if (!requiredAnnotations.isEmpty()) {
            findings.add(requiredAnnotations(scope, signature, requiredAnnotations, types,
                    notesOut, presentation));
        }
        if (checkOwnership) findings.add(ownership(active, closure, presentation));
        List<Map<String, Object>> rendered = new ArrayList<>();
        for (GovFinding finding : findings) {
            rendered.add(finding.toJson(limit));
            if (gatingIdentities != null && finding.gates() && finding.count() > 0) {
                for (String identity : finding.stableIdentities()) {
                    gatingIdentities.add(finding.id + "|" + identity);
                }
            }
        }
        return rendered;
    }

    private static GovFinding iriPolicy(OwnedSignature signature, Pattern iriPattern,
            List<String> requiredNamespaces, Set<String> evidencedExternalIris,
            Set<String> entityTypes, Presentation presentation) {
        StringBuilder rule = new StringBuilder("Owned entity IRIs must ");
        if (!requiredNamespaces.isEmpty()) {
            rule.append("start with one of: ").append(String.join(", ", requiredNamespaces));
        }
        if (iriPattern != null) {
            rule.append(requiredNamespaces.isEmpty() ? "" : " and ")
                    .append("match /").append(iriPattern.pattern()).append('/');
        }
        GovFinding finding = new GovFinding(presentation, "iri_policy", "warn",
                rule.toString(),
                "Mint the term in the project namespace (create_terms/create_entity with 'namespace'), "
                        + "reuse via external_terms (accept_reuse_proposal action='reuse_iri'), "
                        + "or rename_entities to a conforming IRI.");
        Set<OWLEntity> targets = new LinkedHashSet<>(signature.labelable);
        targets.addAll(signature.definable);
        int exemptedReused = 0;
        for (OWLEntity entity : GovernanceSummary.filterByEntityTypes(targets, entityTypes)) {
            String iri = entity.getIRI().toString();
            if (evidencedExternalIris != null && evidencedExternalIris.contains(iri)) {
                exemptedReused++;
                continue;
            }
            boolean namespaceOk = requiredNamespaces.isEmpty()
                    || startsWithAny(iri, requiredNamespaces);
            boolean patternOk = iriPattern == null || iriPattern.matcher(iri).matches();
            if (!namespaceOk || !patternOk) {
                finding.entities.add(entity);
            }
        }
        if (exemptedReused > 0) {
            finding.evidencedReusedTerms = exemptedReused;
        }
        return finding;
    }

    private static boolean startsWithAny(String iri, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (prefix != null && !prefix.isEmpty() && iri.startsWith(prefix)) return true;
        }
        return false;
    }

    private static GovFinding requiredAnnotations(Set<OWLOntology> scope, OwnedSignature signature,
            List<String> references, Set<String> entityTypes, List<String> notesOut,
            Presentation presentation) {
        List<Requirement> requirements = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (String reference : references) {
            Requirement requirement = requirement(presentation, reference, notesOut);
            if (requirement != null) {
                requirements.add(requirement);
                labels.add(requirement.label);
            }
        }
        GovFinding finding = new GovFinding(presentation, "required_annotations", "warn",
                "Every owned class/property must carry: " + String.join(", ", labels),
                "Add the missing annotation(s) with preview_change_set (annotation_assertion) / create_terms (definition), "
                        + "or narrow the requirement.");
        if (requirements.isEmpty()) return finding;
        Set<OWLEntity> targets = GovernanceSummary.filterByEntityTypes(signature.definable, entityTypes);
        int auditedCount = targets.size();
        int[] presentCounts = new int[requirements.size()];
        List<List<OWLEntity>> missingByReq = new ArrayList<>(requirements.size());
        for (int i = 0; i < requirements.size(); i++) {
            missingByReq.add(new ArrayList<>());
        }
        for (OWLEntity entity : targets) {
            List<OWLAnnotationProperty> present = annotationPropertiesOf(entity, scope);
            List<String> missing = new ArrayList<>();
            for (int i = 0; i < requirements.size(); i++) {
                Requirement requirement = requirements.get(i);
                if (requirement.satisfiedBy(present)) {
                    presentCounts[i]++;
                } else {
                    missing.add(requirement.label);
                    missingByReq.get(i).add(entity);
                }
            }
            if (!missing.isEmpty()) {
                finding.entities.add(entity);
                finding.details.add(presentation.renderEntity(entity) + " missing "
                        + String.join(", ", missing));
            }
        }
        for (int i = 0; i < requirements.size(); i++) {
            Requirement requirement = requirements.get(i);
            finding.byAnnotation.add(GovernanceSummary.annotationCoverage(
                    requirement.label, requirement.iri(), auditedCount,
                    presentCounts[i], missingByReq.get(i)));
        }
        return finding;
    }

    private static List<OWLAnnotationProperty> annotationPropertiesOf(OWLEntity entity,
            Set<OWLOntology> scope) {
        List<OWLAnnotationProperty> out = new ArrayList<>();
        for (OWLOntology ontology : scope) {
            for (OWLAnnotation annotation : EntitySearcher.getAnnotations(entity, ontology)) {
                out.add(annotation.getProperty());
            }
        }
        return out;
    }

    private static Requirement requirement(Presentation presentation, String reference,
            List<String> notesOut) {
        String lower = reference.toLowerCase(Locale.ROOT);
        if (lower.equals("label")) {
            return new Requirement("label (rdfs:label)", null, true, false);
        }
        if (lower.equals("definition")) {
            return new Requirement("definition", null, false, true);
        }
        try {
            OWLAnnotationProperty property = presentation.resolveAnnotationProperty(reference);
            String iri = property.getIRI().toString();
            if (EntityVocabulary.RDFS_LABEL.equals(iri)
                    || (lower.equals("rdfs:label") && "rdfs:label".equalsIgnoreCase(iri))) {
                return new Requirement("label (rdfs:label)", null, true, false);
            }
            return new Requirement(presentation.renderEntity(property), property, false, false);
        } catch (RuntimeException invalid) {
            if (lower.equals("rdfs:label")) {
                return new Requirement("label (rdfs:label)", null, true, false);
            }
            if (notesOut != null) {
                notesOut.add("required_annotations: could not resolve '" + reference
                        + "' to an annotation property — skipped (pass a full IRI, a known CURIE, "
                        + "or 'label'/'definition').");
            }
            return null;
        }
    }

    private static GovFinding ownership(OWLOntology active, Set<OWLOntology> closure,
            Presentation presentation) {
        GovFinding finding = new GovFinding(presentation, "import_layering", "warn",
                "The active module asserts logical axioms about IMPORTED terms",
                "Keep upstream terms unchanged: assert such axioms in the module that owns the term, or "
                        + "reference the imported term only in the object position (e.g. as a superclass "
                        + "or range) rather than re-axiomatising it.");
        Set<OWLEntity> foreign = SyntacticImpactService.foreignDeclaredEntities(active, closure);
        for (OWLAxiom axiom : active.getLogicalAxioms()) {
            for (OWLEntity subject : SyntacticImpactService.subjectEntities(axiom)) {
                if (foreign.contains(subject)) {
                    finding.axioms.add(axiom);
                    finding.details.add(presentation.renderEntity(subject) + " ← "
                            + presentation.renderAxiom(axiom));
                    break;
                }
            }
        }
        return finding;
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private record Requirement(String label, OWLAnnotationProperty exact,
            boolean labelFamily, boolean definitionFamily) {
        String iri() {
            if (exact != null) return exact.getIRI().toString();
            if (labelFamily) return EntityVocabulary.RDFS_LABEL;
            return null;
        }

        boolean satisfiedBy(List<OWLAnnotationProperty> present) {
            for (OWLAnnotationProperty property : present) {
                if (labelFamily && property.isLabel()) return true;
                if (definitionFamily && EntityVocabulary.isDefinitionProperty(property)) return true;
                if (exact != null && property.equals(exact)) return true;
            }
            return false;
        }
    }

    private static final class GovFinding {
        private final Presentation presentation;
        private final String id;
        private final String severity;
        private final String title;
        private final String suggestion;
        private final Set<OWLEntity> entities = new LinkedHashSet<>();
        private final Set<OWLAxiom> axioms = new LinkedHashSet<>();
        private final List<String> details = new ArrayList<>();
        private final List<Map<String, Object>> byAnnotation = new ArrayList<>();
        private int evidencedReusedTerms;

        GovFinding(Presentation presentation, String id, String severity, String title,
                String suggestion) {
            this.presentation = presentation;
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.suggestion = suggestion;
        }

        int count() {
            return entities.size() + axioms.size();
        }

        boolean gates() {
            return "error".equals(severity) || "warning".equals(severity)
                    || "warn".equals(severity);
        }

        Set<String> stableIdentities() {
            Set<String> out = new LinkedHashSet<>();
            entities.forEach(entity -> out.add(QcFindingIdentity.entity(entity)));
            axioms.forEach(axiom -> out.add(QcFindingIdentity.axiom(axiom)));
            return out;
        }

        Map<String, Object> toJson(int limit) {
            List<String> identities = new ArrayList<>();
            entities.forEach(entity -> identities.add(QcFindingIdentity.entity(entity)));
            axioms.forEach(axiom -> identities.add(QcFindingIdentity.axiom(axiom)));
            details.forEach(detail -> identities.add("detail\u0000" + detail));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", id);
            out.put("severity", severity);
            out.put("title", title);
            out.put("count", count());
            out.put("identity_digest", QcFindingIdentity.digest(identities));
            out.put("suggestion", suggestion);
            if (evidencedReusedTerms > 0) {
                out.put("evidenced_reused_terms", evidencedReusedTerms);
            }
            if (!entities.isEmpty()) {
                out.put("by_entity_type", GovernanceSummary.countByEntityType(entities));
            }
            if (!byAnnotation.isEmpty()) {
                out.put("by_annotation", byAnnotation);
            }
            if (!entities.isEmpty() && details.isEmpty()) {
                out.put("examples", presentation.entityList(entities, limit));
            }
            if (!axioms.isEmpty() && details.isEmpty()) {
                out.put("axioms", presentation.axiomList(axioms, limit));
            }
            FindingJson.putDetails(out, details, limit);
            return out;
        }
    }

    private enum CanonicalPresentation implements Presentation {
        INSTANCE;

        @Override
        public String renderEntity(OWLEntity entity) {
            return entity.getIRI().toString();
        }

        @Override
        public String renderAxiom(OWLAxiom axiom) {
            return axiom.toString();
        }

        @Override
        public OWLAnnotationProperty resolveAnnotationProperty(String reference) {
            return OWLManager.getOWLDataFactory().getOWLAnnotationProperty(IRI.create(reference));
        }

        @Override
        public Map<String, Object> entityList(Collection<? extends OWLEntity> entities, int limit) {
            List<OWLEntity> sorted = new ArrayList<>(entities);
            sorted.sort(Comparator.comparing((OWLEntity entity) ->
                            renderEntity(entity).toLowerCase(Locale.ROOT))
                    .thenComparing(entity -> entity.getIRI().toString()));
            int max = Math.max(0, limit);
            List<Map<String, Object>> items = new ArrayList<>();
            for (int index = 0; index < sorted.size() && index < max; index++) {
                OWLEntity entity = sorted.get(index);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("iri", entity.getIRI().toString());
                item.put("display", renderEntity(entity));
                item.put("type", entity.getEntityType().getName());
                items.add(item);
            }
            return boundedList(entities.size(), items);
        }

        @Override
        public Map<String, Object> axiomList(Collection<? extends OWLAxiom> axioms, int limit) {
            List<OWLAxiom> sorted = new ArrayList<>(axioms);
            Map<OWLAxiom, String> rendering = new HashMap<>();
            sorted.forEach(axiom -> rendering.put(axiom, renderAxiom(axiom)));
            sorted.sort(Comparator.comparing((OWLAxiom axiom) -> rendering.get(axiom))
                    .thenComparing(Comparator.naturalOrder()));
            int max = Math.max(0, limit);
            List<Map<String, Object>> items = new ArrayList<>();
            for (int index = 0; index < sorted.size() && index < max; index++) {
                OWLAxiom axiom = sorted.get(index);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("axiom_type", axiom.getAxiomType().getName());
                item.put("rendering", rendering.get(axiom));
                items.add(item);
            }
            return boundedList(axioms.size(), items);
        }

        private static Map<String, Object> boundedList(int count, List<Map<String, Object>> items) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("count", count);
            out.put("items", items);
            if (count > items.size()) out.put("truncated", count - items.size());
            return out;
        }
    }
}
