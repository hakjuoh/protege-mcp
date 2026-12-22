package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.core.owl.FolAlignmentService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.FindingJson;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessQcStageService;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.StructuralQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ValidationSupport;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/**
 * Live Protégé adapter for {@code validate_ontology}, delegating the eleven-rule structural
 * checks and quality-smell selection to {@link StructuralQcService}.
 */
public final class ValidationTools {

    private ValidationTools() {
    }

    static final String SKOS_DEFINITION = EntityVocabulary.SKOS_DEFINITION;

    /** The check ids, in report order. */
    static final List<String> CHECK_IDS = StructuralQcService.CHECK_IDS;

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("validate_ontology",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    boolean includeQualitySmells = Tools.optBool(a, "include_quality_smells", false);
                    boolean withReasoner = Tools.optBool(a, "with_reasoner", false);
                    boolean checkProfile = Tools.optBool(a, "check_profile", false);
                    String explicitProfileRaw = Tools.optString(a, "owl_profile");
                    final String explicitProfile;
                    if (explicitProfileRaw != null && !explicitProfileRaw.isBlank()) {
                        try {
                            explicitProfile = ValidationSupport.normalizeOwlProfile(explicitProfileRaw);
                        } catch (IllegalArgumentException invalidProfile) {
                            throw new ToolArgException(invalidProfile.getMessage());
                        }
                    } else {
                        explicitProfile = null;
                    }
                    List<String> requested = Tools.stringList(a, "checks");
                    try {
                        StructuralQcService.requireKnownChecks(requested);
                    } catch (IllegalArgumentException unknownCheck) {
                        throw new ToolArgException(unknownCheck.getMessage());
                    }
                    int limit = Tools.boundedInt(a, "limit", 25, 0, 10_000);
                    int timeout = Tools.optPositiveInt(a, "timeout_ms", 60_000);
                    final int timeoutMs = timeout;

                    record CapturedValidation(
                            List<Map<String, Object>> checksJson,
                            List<ValidationSupport.CheckCount> mechanicalCounts,
                            int totalIssues,
                            Map<String, Object> reasonerJson,
                            ProjectPolicy policy,
                            OWLOntology flattenedClosure,
                            Set<OWLAxiom> ownedAxioms,
                            Set<OWLAnnotation> ownedHeaders,
                            List<Map<String, Object>> policyEffects) {
                    }

                    CapturedValidation captured = ctx.access().compute(mm -> {
                        OWLOntology active = mm.getActiveOntology();
                        Set<OWLOntology> closure = active.getImportsClosure();
                        Set<OWLOntology> scope = includeImports
                                ? closure
                                : Collections.singleton(active);
                        ProjectPolicyTools.PolicyContext policyCtx = ProjectPolicyTools.capture(mm);
                        ProjectPolicy capturedPolicy = ProjectPolicyLoader.load(null,
                                policyCtx.documentPath(),
                                policyCtx.activeOntologyIri(),
                                policyCtx.installedReasoners());
                        EntityVocabulary.PolicyHints policyHints =
                                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig
                                        .policyHints(capturedPolicy);
                        io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.StructuralSettings structural =
                                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig
                                        .structuralSettings(capturedPolicy);
                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.Builder policyEffects =
                                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.builder();
                        List<Finding> findings = analyze(scope, closure, policyHints);
                        List<Map<String, Object>> checksJson = new ArrayList<>();
                        List<ValidationSupport.CheckCount> mechanicalCounts = new ArrayList<>();
                        int totalIssues = 0;
                        int irisPerGroup = Math.min(limit, 10);
                        for (Finding f : findings) {
                            if (structural.isDisabled(f.id)) {
                                if (requested.isEmpty() || requested.contains(f.id)) {
                                    policyEffects.record("validation.structural.disabled",
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SKIPPED,
                                            f.id, structural.disabledReason(f.id));
                                }
                                continue;
                            }
                            if (!requested.isEmpty() && !requested.contains(f.id)) {
                                continue;
                            }
                            totalIssues += f.count();
                            Map<String, Object> findingJson = structural.withSeverityOverride(f.toJson(mm, limit));
                            if (structural.severityOverrides().containsKey(f.id)) {
                                policyEffects.record("validation.structural.severity_overrides",
                                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN,
                                        f.id + "=" + findingJson.get("severity"),
                                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON);
                            }
                            checksJson.add(findingJson);
                            List<String> sampleIris = irisPerGroup <= 0
                                    ? List.of()
                                    : f.entities.stream()
                                            .limit(irisPerGroup)
                                            .map(entity -> entity.getIRI().toString())
                                            .toList();
                            mechanicalCounts.add(
                                    new ValidationSupport.CheckCount(f.id, f.count(), sampleIris));
                        }
                        Set<String> enabledSmells = StructuralQcService.resolveEnabledSmells(
                                requested, includeQualitySmells);
                        if (!structural.disabled().isEmpty() && !enabledSmells.isEmpty()) {
                            Set<String> filtered = new LinkedHashSet<>();
                            for (String smellId : enabledSmells) {
                                if (structural.isDisabled(smellId)) {
                                    policyEffects.record("validation.structural.disabled",
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SKIPPED,
                                            smellId, structural.disabledReason(smellId));
                                } else {
                                    filtered.add(smellId);
                                }
                            }
                            enabledSmells = filtered;
                        }
                        if (!enabledSmells.isEmpty()) {
                            OWLReasonerManager rm = mm.getOWLReasonerManager();
                            ReasonerStatus st = rm == null ? null : rm.getReasonerStatus();
                            OWLReasoner classified =
                                    withReasoner && st == ReasonerStatus.INITIALIZED
                                            ? rm.getCurrentReasoner()
                                            : null;
                            for (Map<String, Object> smell : io.github.hakjuoh.protege_mcp.core.qc.ModelingQualitySmells.run(
                                    active, includeImports, enabledSmells, limit, classified, policyHints)) {
                                Map<String, Object> adjusted = structural.withSeverityOverride(smell);
                                Object smellId = adjusted.get("id");
                                if (smellId instanceof String id && structural.severityOverrides().containsKey(id)) {
                                    policyEffects.record("validation.structural.severity_overrides",
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN,
                                            id + "=" + adjusted.get("severity"),
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON);
                                }
                                checksJson.add(adjusted);
                                if (smell.get("count") instanceof Number n) {
                                    totalIssues += n.intValue();
                                }
                            }
                        }
                        Map<String, Object> reasonerJson = withReasoner
                                ? reasonerVerdict(mm, limit)
                                : null;

                        OWLOntology flattenedClosure = null;
                        Set<OWLAxiom> ownedAxioms = Collections.emptySet();
                        Set<OWLAnnotation> ownedHeaders = Collections.emptySet();
                        if (checkProfile) {
                            flattenedClosure = HeadlessQcStageService.flatten(
                                    active.getOntologyID(), closure);
                            if (includeImports) {
                                ownedAxioms = flattenedClosure.getAxioms();
                                ownedHeaders = flattenedClosure.getAnnotations();
                            } else {
                                ownedAxioms = new LinkedHashSet<>(active.getAxioms());
                                ownedHeaders = new LinkedHashSet<>(active.getAnnotations());
                            }
                        }
                        return new CapturedValidation(checksJson, mechanicalCounts, totalIssues,
                                reasonerJson, capturedPolicy, flattenedClosure, ownedAxioms, ownedHeaders,
                                policyEffects.buildMaps());
                    }, timeoutMs);

                    ProjectPolicy policy = captured.policy();
                    io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.Builder finalEffects =
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.builder()
                                    .addAll(captured.policyEffects());

                    Tools.Json json = Tools.json()
                            .put("scope", includeImports ? "imports_closure" : "active")
                            .put("total_issues", captured.totalIssues())
                            .put("checks", captured.checksJson());
                    if (captured.reasonerJson() != null) {
                        json.put("reasoner", captured.reasonerJson());
                    }
                    if (checkProfile) {
                        String profileName = explicitProfile != null
                                ? explicitProfile
                                : ValidationSupport.policyOwlProfile(policy);
                        if (explicitProfile == null && policy != null && policy.loaded()) {
                            finalEffects.record("reasoning.owl_profile",
                                    io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_DEFAULTED,
                                    profileName,
                                    io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_OWL_PROFILE_REASON);
                        }
                        QcStageExecution profileExecution = HeadlessQcStageService.profileSnapshot(
                                captured.flattenedClosure(), captured.ownedAxioms(),
                                captured.ownedHeaders(), profileName, limit);
                        json.put("profile", profileExecution.details());
                    }
                    json.put("recommended_next_step", ValidationSupport.recommendedNextStep(policy));
                    Map<String, Object> batchHint = ValidationSupport.batchRemediationHint(
                            captured.mechanicalCounts());
                    if (batchHint != null) {
                        json.put("batch_remediation_hint", batchHint);
                    }
                    List<Map<String, Object>> effectsList = finalEffects.buildMaps();
                    if (!effectsList.isEmpty()) {
                        json.put(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD, effectsList);
                    }
                    return json
                            .put("reasoner_note", "These are modelling-quality checks. For logical "
                                    + "consistency/satisfiability run run_reasoner then "
                                    + "get_unsatisfiable_classes (or pass with_reasoner=true).")
                            .result();
                });
        tools.tool("audit_modeling_quality",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    boolean withReasoner = Tools.optBool(a, "with_reasoner", false);
                    List<String> requested = Tools.stringList(a, "checks");
                    Set<String> enabledSmells = new LinkedHashSet<>();
                    if (requested.isEmpty()) {
                        enabledSmells.addAll(
                                io.github.hakjuoh.protege_mcp.core.qc.ModelingQualitySmells.SMELL_IDS);
                    } else {
                        List<String> unknown = new ArrayList<>();
                        for (String id : requested) {
                            if (io.github.hakjuoh.protege_mcp.core.qc.ModelingQualitySmells.SMELL_IDS
                                    .contains(id)) {
                                enabledSmells.add(id);
                            } else {
                                unknown.add(id);
                            }
                        }
                        if (!unknown.isEmpty()) {
                            throw new ToolArgException("Unknown modeling quality check id(s): "
                                    + String.join(", ", unknown)
                                    + ". Valid ids: "
                                    + String.join(", ",
                                            io.github.hakjuoh.protege_mcp.core.qc.ModelingQualitySmells.SMELL_IDS
                                                    .stream().sorted().toList()));
                        }
                    }
                    int limit = Tools.boundedInt(a, "limit", 25, 0, 10_000);
                    int timeout = Tools.optPositiveInt(a, "timeout_ms", 60_000);
                    final int timeoutMs = timeout;

                    record CapturedSmells(int checksRun, List<Map<String, Object>> smells,
                            List<Map<String, Object>> policyEffects) {
                    }

                    CapturedSmells capturedSmells = ctx.access().compute(mm -> {
                        OWLOntology active = mm.getActiveOntology();
                        ProjectPolicyTools.PolicyContext policyCtx = ProjectPolicyTools.capture(mm);
                        ProjectPolicy capturedPolicy = ProjectPolicyLoader.load(null,
                                policyCtx.documentPath(),
                                policyCtx.activeOntologyIri(),
                                policyCtx.installedReasoners());
                        EntityVocabulary.PolicyHints policyHints =
                                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig
                                        .policyHints(capturedPolicy);
                        io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.StructuralSettings structural =
                                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig
                                        .structuralSettings(capturedPolicy);
                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.Builder policyEffects =
                                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.builder();
                        Set<String> effectiveSmells = new LinkedHashSet<>();
                        for (String smellId : enabledSmells) {
                            if (structural.isDisabled(smellId)) {
                                policyEffects.record("validation.structural.disabled",
                                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SKIPPED,
                                        smellId, structural.disabledReason(smellId));
                            } else {
                                effectiveSmells.add(smellId);
                            }
                        }
                        OWLReasonerManager rm = mm.getOWLReasonerManager();
                        ReasonerStatus st = rm == null ? null : rm.getReasonerStatus();
                        OWLReasoner classified =
                                withReasoner && st == ReasonerStatus.INITIALIZED
                                        ? rm.getCurrentReasoner()
                                        : null;
                        List<Map<String, Object>> results = new ArrayList<>();
                        if (!effectiveSmells.isEmpty()) {
                            for (Map<String, Object> smell : io.github.hakjuoh.protege_mcp.core.qc.ModelingQualitySmells.run(
                                    active, includeImports, effectiveSmells, limit, classified, policyHints)) {
                                Map<String, Object> adjusted = structural.withSeverityOverride(smell);
                                Object smellId = adjusted.get("id");
                                if (smellId instanceof String id && structural.severityOverrides().containsKey(id)) {
                                    policyEffects.record("validation.structural.severity_overrides",
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN,
                                            id + "=" + adjusted.get("severity"),
                                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON);
                                }
                                results.add(adjusted);
                            }
                        }
                        return new CapturedSmells(effectiveSmells.size(), results, policyEffects.buildMaps());
                    }, timeoutMs);

                    List<Map<String, Object>> smells = capturedSmells.smells();
                    Map<String, Integer> summary = new LinkedHashMap<>();
                    int totalIssues = 0;
                    for (Map<String, Object> smell : smells) {
                        String id = String.valueOf(smell.get("id"));
                        int count = smell.get("count") instanceof Number n ? n.intValue() : 0;
                        summary.put(id, count);
                        totalIssues += count;
                    }

                    Tools.Json out = Tools.json()
                            .put("scope", includeImports ? "imports_closure" : "active")
                            .put("checks_run", capturedSmells.checksRun())
                            .put("findings_count", smells.size())
                            .put("total_issues", totalIssues)
                            .put("summary", summary)
                            .put("checks", smells);
                    if (!capturedSmells.policyEffects().isEmpty()) {
                        out.put(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD,
                                capturedSmells.policyEffects());
                    }
                    return out.result();
                });
        tools.tool("validate_fol_alignment",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.optString(a, "entity");
                    String folText = Tools.optString(a, "fol_text");
                    String annProp = Tools.optString(a, "annotation_property");
                    boolean hasEntity = entityRef != null && !entityRef.isBlank();
                    boolean hasFolText = folText != null && !folText.isBlank();
                    boolean hasItems = a.containsKey("items") && a.get("items") != null;
                    if (hasItems && (hasEntity || hasFolText)) {
                        throw new ToolArgException("Pass either 'items' or 'entity', not both.");
                    }
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    int limit = Tools.optInt(a, "limit", 50);
                    if (hasItems) {
                        List<Map<String, Object>> rawItems = Tools.objList(a, "items");
                        if (rawItems.isEmpty()
                                || rawItems.size() > FolAlignmentService.MAX_EXPLICIT_BATCH_ITEMS) {
                            throw new ToolArgException("'items' must contain between 1 and "
                                    + FolAlignmentService.MAX_EXPLICIT_BATCH_ITEMS + " entries.");
                        }
                        return ctx.access().compute(mm -> {
                            OWLOntology active = mm.getActiveOntology();
                            List<FolAlignmentService.BatchTarget> targets = new ArrayList<>(rawItems.size());
                            for (int i = 0; i < rawItems.size(); i++) {
                                Map<String, Object> item = rawItems.get(i);
                                String itemEntityRef = Tools.optString(item, "entity");
                                if (itemEntityRef == null || itemEntityRef.isBlank()) {
                                    throw new ToolArgException("Item " + i + ": missing required 'entity'.");
                                }
                                OWLEntity entity = EntityResolver.findEntity(mm, itemEntityRef, false);
                                if (entity == null) {
                                    throw new ToolArgException("Item " + i + ": No entity found for '"
                                            + itemEntityRef + "'. Use search_entities to discover IRIs.");
                                }
                                String itemFol = Tools.optString(item, "fol_text");
                                String itemAnnProp = Tools.optString(item, "annotation_property");
                                targets.add(new FolAlignmentService.BatchTarget(
                                        entity, itemFol, itemAnnProp != null ? itemAnnProp : annProp));
                            }
                            return Tools.ok(FolAlignmentService.validateExplicitBatch(active, targets));
                        });
                    }
                    return ctx.access().compute(mm -> {
                        OWLOntology active = mm.getActiveOntology();
                        if (hasEntity) {
                            OWLEntity entity = EntityResolver.findEntity(mm, entityRef, false);
                            if (entity == null) {
                                throw new ToolArgException("No entity found for '" + entityRef
                                        + "'. Use search_entities to discover IRIs.");
                            }
                            Map<String, Object> res = new LinkedHashMap<>();
                            res.put("mode", "single");
                            res.putAll(FolAlignmentService.validateSingle(active, entity, folText, annProp));
                            return Tools.ok(res);
                        }
                        if (hasFolText) {
                            throw new ToolArgException("'fol_text' requires 'entity'.");
                        }
                        return Tools.ok(FolAlignmentService.validateBatch(
                                active, includeImports, annProp, limit));
                    });
                });
    }

    static Map<String, Object> reasonerVerdict(OWLModelManager mm, int limit) {
        OWLReasonerManager rm = mm.getOWLReasonerManager();
        ReasonerStatus status = rm.getReasonerStatus();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", String.valueOf(status));
        boolean current = status == ReasonerStatus.INITIALIZED || status == ReasonerStatus.INCONSISTENT;
        m.put("results_available", current);
        if (!current) {
            m.put("note", "No current reasoner results — run run_reasoner first for a logical verdict.");
            return m;
        }
        m.putAll(reasonerVerdict(mm, rm.getCurrentReasoner(), limit));
        return m;
    }

    static Map<String, Object> reasonerVerdict(OWLModelManager mm, OWLReasoner reasoner, int limit) {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            boolean consistent = reasoner.isConsistent();
            m.put("consistent", consistent);
            if (consistent) {
                Set<OWLClass> unsat = reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom();
                m.put("unsatisfiable_count", unsat.size());
                m.put("unsatisfiable_classes", Tools.entityList(mm, unsat, limit));
            } else {
                m.put("note", "Ontology is INCONSISTENT — everything is entailed. Run "
                        + "explain_inconsistency to find a minimal set of axioms causing the "
                        + "contradiction.");
            }
        } catch (RuntimeException e) {
            m.put("error", e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
        return m;
    }

    // ------------------------------------------------------------------ analysis core (delegates to core)

    static List<Finding> analyze(Set<OWLOntology> scope, Set<OWLOntology> closure,
            EntityVocabulary.PolicyHints policyHints) {
        List<StructuralQcService.Check> checks = StructuralQcService.analyze(scope, closure, policyHints);
        List<Finding> out = new ArrayList<>(checks.size());
        for (StructuralQcService.Check c : checks) {
            Finding f = new Finding(c.id, c.severity, c.title, c.suggestion);
            f.entities.addAll(c.entities);
            f.details.addAll(c.details);
            out.add(f);
        }
        return out;
    }

    static boolean isDefinitionProperty(OWLAnnotationProperty p) {
        return EntityVocabulary.isDefinitionProperty(p);
    }

    // ------------------------------------------------------------------ types

    static final class Finding {
        final String id;
        final String severity;
        final String title;
        final String suggestion;
        final Set<OWLEntity> entities = new LinkedHashSet<>();
        final List<String> details = new ArrayList<>();

        Finding(String id, String severity, String title, String suggestion) {
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.suggestion = suggestion;
        }

        int count() {
            return entities.size();
        }

        Map<String, Object> toJson(OWLModelManager mm, int limit) {
            Tools.Json json = Tools.json()
                    .put("id", id)
                    .put("severity", severity)
                    .put("title", title)
                    .put("count", entities.size())
                    .put("suggestion", suggestion)
                    .put("examples", Tools.entityList(mm, entities, limit));
            FindingJson.putDetails(json.map(), details, limit);
            return json.map();
        }
    }

    static final class Signature {
        final Set<OWLEntity> all;
        final Set<OWLClass> classes;
        final Set<OWLObjectProperty> objectProperties;
        final Set<OWLDataProperty> dataProperties;
        final Set<OWLEntity> labelBearing;
        final Set<OWLEntity> labelable;
        final Set<OWLEntity> definable;
        final Set<OWLEntity> declaredInClosure;

        private Signature(OwnedSignature shared) {
            this.all = shared.all;
            this.classes = shared.classes;
            this.objectProperties = shared.objectProperties;
            this.dataProperties = shared.dataProperties;
            this.labelBearing = shared.labelBearing;
            this.labelable = shared.labelable;
            this.definable = shared.definable;
            this.declaredInClosure = shared.declaredInClosure;
        }

        static Signature of(Set<OWLOntology> scope) {
            Set<OWLOntology> closure = new LinkedHashSet<>();
            for (OWLOntology ontology : scope) {
                closure.addAll(ontology.getImportsClosure());
            }
            return of(scope, closure);
        }

        static Signature of(Set<OWLOntology> scope, Set<OWLOntology> closure) {
            return new Signature(OwnedSignature.of(scope, closure));
        }
    }
}
