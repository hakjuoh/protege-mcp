package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;

/** Immutable inputs shared by legacy and project-policy QC execution. */
final class QcRunConfig {
    private static final String INVARIANTS = "invariants";
    private static final List<String> LEGACY_STAGES = Arrays.asList(
            "interoperability", "reasoner", "profile", "governance", "structural",
            INVARIANTS, "cqs", "shacl");
    private static final List<String> POLICY_STAGES = Arrays.asList(
            "interoperability", "reasoner", "profile", "governance", "structural",
            INVARIANTS, "cqs", "shacl", "provider_evidence", "test_suites", "conflict_suites");
    private static final List<String> DEFAULT_STAGES = Arrays.asList(
            "reasoner", "profile", "structural");

    final Set<String> stages;
    final Set<String> requiredStages;
    final String failOn;
    final String profileName;
    final int limit;
    final int timeout;
    final List<InvariantQcService.Invariant> invariants;
    final List<CompetencyQuestion> policyCqs;
    final String shaclShapes;
    final String shaclShapesPath;
    final List<Path> shaclPaths;
    final Pattern iriPattern;
    final List<String> requiredNamespaces;
    final List<String> requiredAnnotations;
    final boolean checkOwnership;
    final PolicyGovernanceService.Rules policyGovernance;
    final Set<String> disabledStructural;
    final Map<String, String> structuralSeverity;
    final boolean projectMode;
    final String requiredReasoner;
    final String requiredOntologyIri;
    final QcInteroperabilityConfig interoperability;
    final List<Map<String, Object>> projectGovernanceChecks;
    final Map<String, String> policyPrefixes;
    /**
     * Capture the loaded import graph in the snapshot hop even outside project mode — needed when a
     * request-level {@code lock_mode=verify|required} must verify against the SAME-hop closure a
     * no-policy preview gate evaluated. Project mode always captures it regardless of this flag.
     */
    final boolean captureImportReport;
    final GraphMode graphMode;
    final String cqTier;
    final boolean obfuscate;
    final ProjectPolicy policy;
    final boolean includeQualitySmells;
    final boolean explicitIncludeQualitySmells;
    final int parallel;
    final List<String> reportFormats;

    QcRunConfig(Set<String> stages, Set<String> requiredStages, String failOn, String profileName,
            int limit, int timeout, List<InvariantQcService.Invariant> invariants,
            List<CompetencyQuestion> policyCqs, String shaclShapes, String shaclShapesPath,
            List<Path> shaclPaths, Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            PolicyGovernanceService.Rules policyGovernance,
            Set<String> disabledStructural, Map<String, String> structuralSeverity,
            boolean projectMode, String requiredReasoner, String requiredOntologyIri,
            QcInteroperabilityConfig interoperability) {
        this(stages, requiredStages, failOn, profileName, limit, timeout, invariants, policyCqs,
                shaclShapes, shaclShapesPath, shaclPaths, iriPattern, requiredNamespaces,
                requiredAnnotations, checkOwnership, policyGovernance, disabledStructural,
                structuralSeverity, projectMode, requiredReasoner, requiredOntologyIri,
                interoperability, List.of());
    }

    QcRunConfig(Set<String> stages, Set<String> requiredStages, String failOn, String profileName,
            int limit, int timeout, List<InvariantQcService.Invariant> invariants,
            List<CompetencyQuestion> policyCqs, String shaclShapes, String shaclShapesPath,
            List<Path> shaclPaths, Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            PolicyGovernanceService.Rules policyGovernance,
            Set<String> disabledStructural, Map<String, String> structuralSeverity,
            boolean projectMode, String requiredReasoner, String requiredOntologyIri,
            QcInteroperabilityConfig interoperability,
            List<Map<String, Object>> projectGovernanceChecks) {
        this(stages, requiredStages, failOn, profileName, limit, timeout, invariants, policyCqs,
                shaclShapes, shaclShapesPath, shaclPaths, iriPattern, requiredNamespaces,
                requiredAnnotations, checkOwnership, policyGovernance, disabledStructural,
                structuralSeverity, projectMode, requiredReasoner, requiredOntologyIri,
                interoperability, projectGovernanceChecks, Map.of());
    }

    QcRunConfig(Set<String> stages, Set<String> requiredStages, String failOn, String profileName,
            int limit, int timeout, List<InvariantQcService.Invariant> invariants,
            List<CompetencyQuestion> policyCqs, String shaclShapes, String shaclShapesPath,
            List<Path> shaclPaths, Pattern iriPattern, List<String> requiredNamespaces,
            List<String> requiredAnnotations, boolean checkOwnership,
            PolicyGovernanceService.Rules policyGovernance,
            Set<String> disabledStructural, Map<String, String> structuralSeverity,
            boolean projectMode, String requiredReasoner, String requiredOntologyIri,
            QcInteroperabilityConfig interoperability,
            List<Map<String, Object>> projectGovernanceChecks,
            Map<String, String> policyPrefixes) {
        this.stages = Collections.unmodifiableSet(new LinkedHashSet<>(stages));
        this.requiredStages = Collections.unmodifiableSet(new LinkedHashSet<>(requiredStages));
        this.failOn = failOn;
        this.profileName = profileName;
        this.limit = limit;
        this.timeout = timeout;
        this.invariants = List.copyOf(invariants);
        this.policyCqs = policyCqs == null ? null : List.copyOf(policyCqs);
        this.shaclShapes = shaclShapes;
        this.shaclShapesPath = shaclShapesPath;
        this.shaclPaths = List.copyOf(shaclPaths);
        this.iriPattern = iriPattern;
        this.requiredNamespaces = List.copyOf(requiredNamespaces);
        this.requiredAnnotations = List.copyOf(requiredAnnotations);
        this.checkOwnership = checkOwnership;
        this.policyGovernance = policyGovernance == null
                ? PolicyGovernanceService.Rules.empty() : policyGovernance;
        this.disabledStructural = Collections.unmodifiableSet(new LinkedHashSet<>(disabledStructural));
        this.structuralSeverity = Collections.unmodifiableMap(new LinkedHashMap<>(structuralSeverity));
        this.projectMode = projectMode;
        this.requiredReasoner = requiredReasoner;
        this.requiredOntologyIri = requiredOntologyIri;
        this.interoperability = interoperability;
        this.projectGovernanceChecks = List.copyOf(projectGovernanceChecks);
        this.policyPrefixes = policyPrefixes == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(policyPrefixes));
        this.captureImportReport = false;
        this.graphMode = GraphMode.AUTO;
        this.cqTier = "release";
        this.obfuscate = false;
        this.policy = null;
        this.includeQualitySmells = false;
        this.explicitIncludeQualitySmells = false;
        this.parallel = 1;
        this.reportFormats = List.of();
    }

    /** Single canonical copy constructor preserving every field across targeted updates. */
    private QcRunConfig(QcRunConfig base, int timeout, boolean captureImportReport,
            GraphMode graphMode, String cqTier, boolean obfuscate, ProjectPolicy policy,
            boolean includeQualitySmells, boolean explicitIncludeQualitySmells,
            int parallel, List<String> reportFormats) {
        this.stages = base.stages;
        this.requiredStages = base.requiredStages;
        this.failOn = base.failOn;
        this.profileName = base.profileName;
        this.limit = base.limit;
        this.timeout = timeout;
        this.invariants = base.invariants;
        this.policyCqs = base.policyCqs;
        this.shaclShapes = base.shaclShapes;
        this.shaclShapesPath = base.shaclShapesPath;
        this.shaclPaths = base.shaclPaths;
        this.iriPattern = base.iriPattern;
        this.requiredNamespaces = base.requiredNamespaces;
        this.requiredAnnotations = base.requiredAnnotations;
        this.checkOwnership = base.checkOwnership;
        this.policyGovernance = base.policyGovernance;
        this.disabledStructural = base.disabledStructural;
        this.structuralSeverity = base.structuralSeverity;
        this.projectMode = base.projectMode;
        this.requiredReasoner = base.requiredReasoner;
        this.requiredOntologyIri = base.requiredOntologyIri;
        this.interoperability = base.interoperability;
        this.projectGovernanceChecks = base.projectGovernanceChecks;
        this.policyPrefixes = base.policyPrefixes;
        this.captureImportReport = captureImportReport;
        this.graphMode = graphMode == null ? GraphMode.AUTO : graphMode;
        this.cqTier = cqTier == null ? "release" : cqTier;
        this.obfuscate = obfuscate;
        this.policy = policy;
        this.includeQualitySmells = includeQualitySmells;
        this.explicitIncludeQualitySmells = explicitIncludeQualitySmells;
        this.parallel = Math.max(1, parallel);
        this.reportFormats = reportFormats == null ? List.of() : List.copyOf(reportFormats);
    }

    QcRunConfig withPipelineOptions(GraphMode graphMode, String cqTier,
            boolean obfuscate, ProjectPolicy policy) {
        return withPipelineOptions(graphMode, cqTier, obfuscate, policy,
                this.includeQualitySmells, this.explicitIncludeQualitySmells,
                this.parallel, this.reportFormats);
    }

    QcRunConfig withPipelineOptions(GraphMode graphMode, String cqTier,
            boolean obfuscate, ProjectPolicy policy, boolean includeQualitySmells,
            boolean explicitIncludeQualitySmells, int parallel, List<String> reportFormats) {
        return new QcRunConfig(this, this.timeout, this.captureImportReport, graphMode, cqTier,
                obfuscate, policy, includeQualitySmells, explicitIncludeQualitySmells,
                parallel, reportFormats);
    }

    /** Same configuration with a different stage time budget. */
    QcRunConfig withTimeout(int timeoutMs) {
        return new QcRunConfig(this, timeoutMs, this.captureImportReport, this.graphMode,
                this.cqTier, this.obfuscate, this.policy, this.includeQualitySmells,
                this.explicitIncludeQualitySmells, this.parallel, this.reportFormats);
    }

    /** Same configuration, also capturing the loaded import graph in the snapshot hop. */
    QcRunConfig withImportReportCapture() {
        return captureImportReport ? this : new QcRunConfig(this, this.timeout, true,
                this.graphMode, this.cqTier, this.obfuscate, this.policy,
                this.includeQualitySmells, this.explicitIncludeQualitySmells,
                this.parallel, this.reportFormats);
    }

    static QcRunConfig legacy(Map<String, Object> arguments) {
        Set<String> stages = normalizeStages(Tools.stringList(arguments, "stages"));
        Set<String> required = normalizeOptionalStages(
                Tools.stringList(arguments, "required_stages"));
        stages.addAll(required);
        String profile = GovernanceTools.normalizeProfile(
                Tools.optString(arguments, "owl_profile"));
        int limit = Tools.boundedInt(arguments, "limit", 25, 0, 10_000);
        int timeout = Tools.optPositiveInt(arguments, "timeout_ms", 120_000);
        List<InvariantQcService.Invariant> invariants = stages.contains(INVARIANTS)
                ? Invariants.parse(Tools.objList(arguments, "invariants")) : Collections.emptyList();
        Pattern iriPattern = compilePattern(Tools.optString(arguments, "iri_pattern"));
        boolean includeQualitySmells = Tools.optBool(arguments, "include_quality_smells", false);
        int parallel = Tools.boundedInt(arguments, "parallel", 1, 1, 64);
        return new QcRunConfig(stages, required,
                normalizeFailOn(Tools.optString(arguments, "fail_on")),
                profile, limit, timeout, invariants, null,
                Tools.optString(arguments, "shacl_shapes"),
                Tools.optString(arguments, "shacl_shapes_path"),
                Collections.emptyList(), iriPattern,
                Tools.stringList(arguments, "required_namespaces"),
                Tools.stringList(arguments, "required_annotations"),
                Tools.optBool(arguments, "check_ownership", true), PolicyGovernanceService.Rules.empty(),
                Collections.emptySet(), Collections.emptyMap(), false, null, null, null, List.of())
                .withPipelineOptions(GraphMode.AUTO, "release", false, null,
                        includeQualitySmells, arguments.containsKey("include_quality_smells"),
                        parallel, List.of());
    }

    static Set<String> normalizeStages(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return new LinkedHashSet<>(DEFAULT_STAGES);
        }
        Set<String> out = new LinkedHashSet<>();
        for (String stage : requested) {
            String normalized = stage.trim().toLowerCase(Locale.ROOT);
            if (!LEGACY_STAGES.contains(normalized)) {
                throw new ToolArgException("Unknown stage '" + stage + "'. Use any of: "
                        + String.join(", ", LEGACY_STAGES) + ".");
            }
            out.add(normalized);
        }
        return out;
    }

    static Set<String> normalizeOptionalStages(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return new LinkedHashSet<>();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String stage : requested) {
            String normalized = stage.trim().toLowerCase(Locale.ROOT);
            if (!LEGACY_STAGES.contains(normalized)) {
                throw new ToolArgException("Unknown required stage '" + stage + "'. Use any of: "
                        + String.join(", ", LEGACY_STAGES) + ".");
            }
            out.add(normalized);
        }
        return out;
    }

    static Set<String> normalizePolicyStages(List<String> requested) {
        Set<String> out = new LinkedHashSet<>();
        for (String stage : requested) {
            String normalized = stage.trim().toLowerCase(Locale.ROOT);
            if (!POLICY_STAGES.contains(normalized)) {
                throw new ToolArgException("Unknown policy stage '" + stage + "'. Use any of: "
                        + String.join(", ", POLICY_STAGES) + ".");
            }
            out.add(normalized);
        }
        return out;
    }

    static String normalizeFailOn(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "error";
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "none", "warn", "error" -> normalized;
            default -> throw new ToolArgException(
                    "fail_on must be none, warn, or error (not '" + raw + "').");
        };
    }

    static Pattern compilePattern(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Pattern.compile(raw);
        } catch (java.util.regex.PatternSyntaxException e) {
            throw new ToolArgException(
                    "iri_pattern is not a valid regular expression: " + e.getMessage());
        }
    }
}
