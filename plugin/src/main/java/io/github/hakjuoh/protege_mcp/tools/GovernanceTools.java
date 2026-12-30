package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.search.EntitySearcher;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.GovernanceSummary;
import io.github.hakjuoh.protege_mcp.core.qc.QcFindingIdentity;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Project-governance validation: the layer above {@code validate_ontology}'s generic modelling-quality
 * checks. Where {@code validate_ontology} asks "is this well-formed?", {@code validate_governance} asks
 * "does this obey <em>this project's</em> conventions?" — a configurable policy rather than universal
 * smells. It checks:
 *
 * <ul>
 *   <li><b>OWL 2 profile conformance</b> (DL / EL / QL / RL) via the OWL API's own profile checker, so a
 *       project that must stay in a decidable/tractable profile catches a stray axiom that leaves it.</li>
 *   <li><b>IRI policy</b> — every entity the ontology owns must live under a required namespace and/or
 *       match a required IRI pattern (guards against terms minted in the wrong namespace).</li>
 *   <li><b>Required annotation suite</b> — every owned class/property must carry a configured set of
 *       annotation properties (e.g. a label AND a definition AND a project curation-status).</li>
 *   <li><b>Module ownership / import layering</b> — the active module must not assert logical (TBox)
 *       axioms whose subject is an imported term, i.e. it must not silently re-axiomatise upstream
 *       BFO/IOF classes it only means to reference.</li>
 * </ul>
 *
 * <p>The expensive profile computation runs <em>off the EDT</em> on a private, flattened
 * imports-closure snapshot (a flat merge is conformance-equivalent to checking the live closure);
 * taking that snapshot copies the closure's axioms and so still runs on the model thread, but the
 * conformance analysis — the costly part — does not. The per-entity checks (rendered to JSON on the
 * model thread, whose renderer is EDT-only) also run there; {@code timeout_ms} bounds the caller's
 * wait (it cannot interrupt an already-running check) and {@code limit} samples the offenders. Every
 * check is a pure function over plain OWL API types, so each is unit-tested on a hand-built ontology.
 */
public final class GovernanceTools {

    private final ToolContext ctx;

    GovernanceTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    /** Default OWL 2 profile checked when the caller does not name one. */
    static final String DEFAULT_PROFILE = "DL";

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new GovernanceTools(ctx));
    }

    record ValidateGovernanceInput(
            @JsonProperty("include_imports")
            @Param(description = "Treat the whole imports closure as owned and audit it too (default false: only the active ontology's own terms).")
            Boolean includeImports,

            @JsonProperty("owl_profile")
            @Param(description = "OWL 2 profile to check conformance against: DL (default), EL, QL, RL. Pass 'none' or 'Full' to skip.")
            String owlProfile,

            @JsonProperty("required_namespaces")
            @Param(description = "Owned entity IRIs must start with one of these namespace prefixes (optional).")
            List<String> requiredNamespaces,

            @JsonProperty("iri_pattern")
            @Param(description = "Owned entity IRIs must match this Java regular expression (optional).")
            String iriPattern,

            @JsonProperty("required_annotations")
            @Param(description = "Annotation properties every owned class/property must carry (IRI/CURIE/name, or 'label'/'definition').")
            List<String> requiredAnnotations,

            @JsonProperty("entity_types")
            @Param(description = "Optional OWL entity type filter: Class, ObjectProperty, DataProperty, AnnotationProperty, NamedIndividual.")
            List<String> entityTypes,

            @JsonProperty("check_ownership")
            @Param(description = "Flag logical axioms in the active ontology whose subject is an imported term (default true).")
            Boolean checkOwnership,

            @Param(min = 0, max = 10_000, description = "Max sample offenders/details per check (default 25).")
            Integer limit,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms before the call returns a timeout error (default 60000).")
            Integer timeoutMs) {
    }

    @McpTool(
            tool = BuiltInTool.VALIDATE_GOVERNANCE,
            title = "Validate Governance",
            description = "Audit the active ontology against project governance rules: OWL 2 "
                    + "profile conformance (default DL), module ownership / import layering "
                    + "(default check_ownership=true), optional IRI namespace/pattern policy, and "
                    + "optional required annotations, returning exact audited_entities summaries "
                    + "and per-check findings.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public CallToolResult validateGovernance(ValidateGovernanceInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    boolean checkOwnership = Tools.optBool(a, "check_ownership", true);
                    List<String> requiredNamespaces = Tools.stringList(a, "required_namespaces");
                    List<String> requiredAnnotations = Tools.stringList(a, "required_annotations");
                    Set<String> entityTypes = parseEntityTypes(Tools.stringList(a, "entity_types"));
                    String iriPatternRaw = Tools.optString(a, "iri_pattern");
                    int limit = Tools.boundedInt(a, "limit", 25, 0, 10_000);
                    int timeout = Tools.optPositiveInt(a, "timeout_ms", 60_000);

                    String profileName = normalizeProfile(Tools.optString(a, "owl_profile"));
                    Profiles profile = profileFor(profileName);

                    final Pattern iriPattern;
                    if (iriPatternRaw != null) {
                        try {
                            iriPattern = Pattern.compile(iriPatternRaw);
                        } catch (PatternSyntaxException e) {
                            return Tools.error("iri_pattern is not a valid regular expression: "
                                    + e.getMessage());
                        }
                    } else {
                        iriPattern = null;
                    }

                    final int timeoutMs = timeout;
                    // Phase 1 (model thread, bounded): the per-entity/axiom checks (they need Protégé
                    // rendering) plus a flat imports-closure snapshot for the off-EDT profile check.
                    Phase1 p1 = ctx.access().compute(mm -> phase1(mm, includeImports, iriPattern,
                            requiredNamespaces, requiredAnnotations, checkOwnership, profile, limit,
                            entityTypes), timeoutMs);

                    List<Map<String, Object>> checks = new ArrayList<>();
                    int totalViolations = 0;
                    // Phase 2 (off the EDT): the heavy OWL 2 profile check on the private snapshot.
                    if (profile != null && p1.profileSnapshot != null) {
                        Map<String, Object> profileCheck = profileCheck(profile, profileName,
                                p1.profileSnapshot, p1.ownedAxioms, p1.ownedAnnotations, limit);
                        totalViolations += (int) profileCheck.get("count");
                        checks.add(profileCheck);
                    }
                    // The per-entity/axiom findings were already rendered on the EDT in phase 1 (they
                    // need Protégé's renderer, which is only safe there) — just collect them here.
                    for (Map<String, Object> check : p1.checks) {
                        totalViolations += ((Number) check.get("count")).intValue();
                        checks.add(check);
                    }

                    Tools.Json json = Tools.json()
                            .put("scope", includeImports ? "imports_closure" : "active")
                            .put("profile", profile == null ? (profileName == null ? "none" : profileName)
                                    : profileName);
                    if (!entityTypes.isEmpty()) {
                        json.put("entity_types_filter", new ArrayList<>(entityTypes));
                    }
                    json.put("audited_entities", p1.auditedEntities)
                            .put("total_violations", totalViolations)
                            .put("checks", checks);
                    if (!p1.notes.isEmpty()) {
                        json.put("notes", p1.notes);
                    }
                    return json
                            .put("note", "Governance rules are project policy, not logical consistency: "
                                    + "run run_reasoner for satisfiability and validate_ontology for "
                                    + "generic modelling quality.")
                            .result();
    }

    // ================================================================== phase 1 (model thread)

    /** Everything phase 1 gathers: the rendered non-profile findings, the profile snapshot, and notes. */
    private static final class Phase1 {
        /** Non-profile findings, already rendered to JSON on the EDT (their renderer is EDT-only). */
        final List<Map<String, Object>> checks;
        final OWLOntology profileSnapshot;
        /** Axioms the audited scope owns — lets the profile check attribute violations to owned vs imports. */
        final Set<OWLAxiom> ownedAxioms;
        /** The scope's ontology-header annotations — attributes the axiomless header violations. */
        final Set<OWLAnnotation> ownedAnnotations;
        final List<String> notes;
        final Map<String, Object> auditedEntities;

        Phase1(List<Map<String, Object>> checks, OWLOntology profileSnapshot, Set<OWLAxiom> ownedAxioms,
                Set<OWLAnnotation> ownedAnnotations, List<String> notes,
                Map<String, Object> auditedEntities) {
            this.checks = checks;
            this.profileSnapshot = profileSnapshot;
            this.ownedAxioms = ownedAxioms;
            this.ownedAnnotations = ownedAnnotations;
            this.notes = notes;
            this.auditedEntities = auditedEntities;
        }
    }

    private static ActiveLocation activeLocation(OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        if (active == null) {
            return new ActiveLocation(null, null);
        }
        String ontologyIri = active.getOntologyID().getOntologyIRI().orNull() == null
                ? null : active.getOntologyID().getOntologyIRI().orNull().toString();
        java.io.File doc = null;
        if (mm.getOWLOntologyManager() != null) {
            doc = SidecarPaths.toFile(mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
        }
        return new ActiveLocation(doc == null ? null : doc.toPath(), ontologyIri);
    }

    private record ActiveLocation(java.nio.file.Path documentPath, String ontologyIri) {
    }

    private static Set<String> parseEntityTypes(List<String> raw) {
        try {
            return GovernanceSummary.normalizeEntityTypes(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Phase1 phase1(OWLModelManager mm, boolean includeImports, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations, boolean checkOwnership,
            Profiles profile, int limit) {
        return phase1(mm, includeImports, iriPattern, requiredNamespaces, requiredAnnotations,
                checkOwnership, profile, limit, Collections.emptySet());
    }

    private static Phase1 phase1(OWLModelManager mm, boolean includeImports, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations, boolean checkOwnership,
            Profiles profile, int limit, Set<String> entityTypes) {
        OWLOntology active = mm.getActiveOntology();
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLOntology> scope = includeImports
                ? closure
                : Collections.singleton(active);
        ValidationTools.Signature sig = ValidationTools.Signature.of(scope, closure);
        Set<OWLEntity> auditedPool = GovernanceSummary.filterByEntityTypes(iriPolicyTargets(sig), entityTypes);
        Map<String, Object> auditedEntities = GovernanceSummary.summarizeAuditedEntities(
                auditedPool, scope, includeImports, !entityTypes.isEmpty());
        List<String> notes = new ArrayList<>();

        // Delegate intrinsic checks to GovernanceQcService via GovernancePresentation so live
        // validate_governance and headless/project QC share one implementation. Rendering runs
        // HERE on the EDT (mm.getRendering is not thread-safe).
        List<Map<String, Object>> rendered = io.github.hakjuoh.protege_mcp.core.qc.GovernanceQcService
                .evaluateIntrinsicChecks(active, scope, closure, iriPattern, requiredNamespaces,
                        requiredAnnotations, checkOwnership, entityTypes,
                        limit, new GovernancePresentation(mm), notes, null);
        OWLOntology snapshot = profile != null
                ? flatten(active.getOntologyID(), closure) : null;
        Set<OWLAxiom> owned = profile != null ? axiomsOf(scope) : Collections.emptySet();
        Set<OWLAnnotation> ownedAnnotations = profile != null
                ? annotationsOf(scope) : Collections.emptySet();
        return new Phase1(rendered, snapshot, owned, ownedAnnotations, notes, auditedEntities);
    }

    /** The union of the axioms of every ontology in {@code scope} (the audited scope's owned axioms). */
    private static Set<OWLAxiom> axiomsOf(Set<OWLOntology> scope) {
        Set<OWLAxiom> out = new HashSet<>();
        for (OWLOntology o : scope) {
            out.addAll(o.getAxioms());
        }
        return out;
    }

    /** The union of the ontology-header annotations of every ontology in {@code scope}. */
    private static Set<OWLAnnotation> annotationsOf(Set<OWLOntology> scope) {
        Set<OWLAnnotation> out = new HashSet<>();
        for (OWLOntology o : scope) {
            out.addAll(o.getAnnotations());
        }
        return out;
    }

    /** Owned named entities an IRI policy applies to: classes, properties, individuals. */
    static Set<OWLEntity> iriPolicyTargets(ValidationTools.Signature sig) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        out.addAll(sig.labelable);   // owned classes, object/data properties, individuals
        out.addAll(sig.definable);   // + owned annotation properties
        return out;
    }

    /** Entities declared in an imported ontology but NOT declared in {@code active} (upstream-owned). */
    static Set<OWLEntity> foreignDeclaredEntities(OWLOntology active) {
        return foreignDeclaredEntities(active, active.getImportsClosure());
    }

    static Set<OWLEntity> foreignDeclaredEntities(OWLOntology active, Set<OWLOntology> closure) {
        return SyntacticImpactService.foreignDeclaredEntities(active, closure);
    }

    /**
     * The named entities a logical axiom "characterises" (its subject position) for import-layering
     * purposes: the subclass of a SubClassOf, the members of an equivalent/disjoint-classes axiom, the
     * property of a domain/range/characteristic/sub-property axiom, etc. ABox axioms (class/property
     * assertions, same/different individuals) are deliberately excluded — asserting facts about local
     * individuals that merely reference an upstream class is normal, not a layering violation. Axiom
     * shapes not enumerated here contribute no subjects (conservative: no false positives).
     */
    static Set<OWLEntity> subjectEntities(OWLAxiom ax) {
        return SyntacticImpactService.subjectEntities(ax);
    }

    // ================================================================== phase 2 (off the EDT)

    /**
     * Run the OWL 2 profile check on {@code snapshot} (a flattened imports closure) and render the
     * violations. Pure OWL API — no Protégé types — so it is safe to run off the model thread and is
     * unit-tested directly.
     */
    static Map<String, Object> profileCheck(Profiles profile, String profileName, OWLOntology snapshot,
            int limit) {
        // Back-compat overload: with no owned sets, treat the whole snapshot as owned — the historical
        // whole-closure behaviour, still exercised by unit tests over import-less ontologies.
        return profileCheck(profile, profileName, snapshot, snapshot.getAxioms(),
                snapshot.getAnnotations(), limit);
    }

    /**
     * Run the OWL 2 profile check on {@code snapshot} (a flattened imports closure) and render the
     * violations, PARTITIONED into those the audited scope OWNS ({@code ownedAxioms} and, for the
     * axiomless ontology-annotation violations, {@code ownedAnnotations}) versus those inherited from
     * imported ontologies. Profile conformance is a closure property, so the check must see the whole
     * closure; but a module author cares whether THEIR axioms leave the profile — an imported non-DL
     * upstream (e.g. BFO's undeclared-annotation-property axioms) must not drown out, or fail, their own
     * status. So {@code count}/{@code examples}/{@code owned_in_profile} report the OWNED violations (the
     * actionable ones), while the inherited ones are surfaced only as {@code imported_violations} context.
     * Pure OWL API — safe off the model thread, unit-tested directly.
     */
    static Map<String, Object> profileCheck(Profiles profile, String profileName, OWLOntology snapshot,
            Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedAnnotations, int limit) {
        return profileCheck(profile, profileName, snapshot, ownedAxioms, ownedAnnotations, limit, null);
    }

    /**
     * As {@link #profileCheck(Profiles, String, OWLOntology, Set, Set, int)} but, when
     * {@code identityOut} is non-null, also collects the owned-violation identity strings (the same
     * ones behind {@code identity_digest}) so verified-apply attribution can set-diff them. The
     * returned map is byte-for-byte unchanged, so this never affects the standalone profile output.
     */
    static Map<String, Object> profileCheck(Profiles profile, String profileName, OWLOntology snapshot,
            Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedAnnotations, int limit,
            Set<String> identityOut) {
        return io.github.hakjuoh.protege_mcp.core.qc.ProfileQcService.profileCheck(
                profile, profileName, snapshot, ownedAxioms, ownedAnnotations, limit, identityOut);
    }

    static OWLOntology flatten(OWLOntologyID activeId, Set<OWLOntology> closure) {
        return SparqlTools.buildSnapshotOntology(OwlManagers.create(), activeId, closure);
    }

    // ================================================================== profile name mapping

    /** Normalise an owl_profile argument to DL/EL/QL/RL/Full, defaulting to {@link #DEFAULT_PROFILE}. */
    static String normalizeProfile(String raw) {
        if (raw != null && !raw.isEmpty() && raw.isBlank()) {
            throw new ToolArgException("Unknown owl_profile '" + raw + "'. Use DL, EL, QL, RL, or 'none' to skip.");
        }
        try {
            return io.github.hakjuoh.protege_mcp.core.qc.ProfileQcService.normalizeProfile(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    /** Map a normalised profile name to the OWL API {@link Profiles} enum ({@code null} = skip). */
    static Profiles profileFor(String normalized) {
        return io.github.hakjuoh.protege_mcp.core.qc.ProfileQcService.profileFor(normalized);
    }

    // ================================================================== finding type

    /**
     * One governance check's result: offending entities and/or axioms plus human-readable detail lines,
     * rendered to JSON with Protégé's renderer. Carries {@code mm} so the entity/axiom renderings match
     * the rest of the tool output; the profile check renders itself separately (off the EDT).
     */
    static final class GovFinding {
        private final OWLModelManager mm;
        final String id;
        final String severity;
        final String title;
        final String suggestion;
        final Set<OWLEntity> entities = new LinkedHashSet<>();
        final Set<OWLAxiom> axioms = new LinkedHashSet<>();
        final List<String> details = new ArrayList<>();
        final List<Map<String, Object>> byAnnotation = new ArrayList<>();

        GovFinding(OWLModelManager mm, String id, String severity, String title, String suggestion) {
            this.mm = mm;
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.suggestion = suggestion;
        }

        int count() {
            return entities.size() + axioms.size();
        }

        /** Whether this finding gates (its severity contributes to the stage verdict). */
        boolean gates() {
            return "error".equals(severity) || "warning".equals(severity) || "warn".equals(severity);
        }

        /**
         * The STABLE per-offender identities (entity IRIs and axioms) behind {@code identity_digest},
         * excluding the mutable detail strings. Verified-apply attribution set-diffs these so a batch
         * that removes standing governance violations while adding a fresh one (total count DOWN) is
         * still caught, and a pure removal is not misattributed.
         */
        Set<String> stableIdentities() {
            Set<String> out = new LinkedHashSet<>();
            entities.forEach(entity -> out.add(QcFindingIdentity.entity(entity)));
            axioms.forEach(axiom -> out.add(QcFindingIdentity.axiom(axiom)));
            return out;
        }

        Map<String, Object> toJson(int limit) {
            int safeLimit = Math.max(0, limit);
            List<String> identities = new ArrayList<>();
            entities.forEach(entity -> identities.add(QcFindingIdentity.entity(entity)));
            axioms.forEach(axiom -> identities.add(QcFindingIdentity.axiom(axiom)));
            details.forEach(detail -> identities.add("detail\u0000" + detail));
            Tools.Json json = Tools.json()
                    .put("id", id)
                    .put("severity", severity)
                    .put("title", title)
                    .put("count", count())
                    .put("identity_digest", QcFindingIdentity.digest(identities))
                    .put("suggestion", suggestion);
            if (!entities.isEmpty()) {
                json.put("by_entity_type", GovernanceSummary.countByEntityType(entities));
            }
            if (!byAnnotation.isEmpty()) {
                json.put("by_annotation", byAnnotation);
            }
            if (!entities.isEmpty()) {
                json.put("examples", Tools.entityList(mm, entities, safeLimit));
            }
            if (!axioms.isEmpty()) {
                json.put("axioms", Tools.axiomList(mm, axioms, safeLimit));
            }
            io.github.hakjuoh.protege_mcp.core.qc.FindingJson.putDetails(json.map(), details, safeLimit);
            return json.map();
        }
    }
}
