package io.github.hakjuoh.protege_mcp.core.diff;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.BufferingMode;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.GovernanceQcService;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessQcStageService;
import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ModuleGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.QuerySnapshot;
import io.github.hakjuoh.protege_mcp.core.qc.ShaclValidationService;
import io.github.hakjuoh.protege_mcp.core.qc.ValidationAssetLoader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Protégé-free {@code semantic_diff} ({@code mode=asserted|inferred|both}) orchestration and
 * shared fail-closed compatibility / module-ownership / stage-delta helpers.
 */
public final class HeadlessInferredDiffService {

    public static final int VERDICT_SUPERSET_CAP = 5_000;
    public static final int DISJOINTNESS_REPORT_CAP = 5_000;
    private static final Set<String> POLICY_STAGE_DELTAS = Set.of(
            "cqs", "invariants", "shacl", "governance");

    private HeadlessInferredDiffService() {
    }

    /** Execute {@code semantic_diff} over two loaded ontologies without Protégé runtime dependencies. */
    public static Map<String, Object> evaluate(
            OWLOntology left,
            OWLOntology right,
            boolean includeImports,
            String modeRaw,
            OWLReasonerFactory reasonerFactory,
            ProjectPolicy policy,
            List<String> unresolvedRightImports,
            boolean rightIsDocument,
            int timeoutMs,
            int limit) {
        if (left == null || right == null) {
            throw new IllegalArgumentException("left and right ontologies must not be null");
        }
        String mode = normalizeMode(modeRaw);
        List<String> unresolved = unresolvedRightImports == null
                ? List.of() : List.copyOf(unresolvedRightImports);
        if ("asserted".equals(mode)) {
            if (policy != null) {
                throw new IllegalArgumentException(
                        "policy_path drives the module_ownership and stage_deltas categories of "
                                + "mode=inferred|both; mode=asserted does not evaluate it, so the "
                                + "request is refused rather than silently ignored.");
            }
            return SemanticDiffService.diff(left, right, includeImports, limit, unresolved);
        }
        if (reasonerFactory == null) {
            throw new IllegalArgumentException(
                    "semantic_diff mode=inferred|both requires an OWL reasoner factory.");
        }

        boolean wantsAsserted = "both".equals(mode);
        Map<String, Object> asserted = wantsAsserted
                ? SemanticDiffService.diff(left, right, includeImports, limit, unresolved) : null;

        OWLOntology leftFlat = HeadlessQcStageService.flatten(left.getOntologyID(),
                includeImports ? left.getImportsClosure() : Set.of(left));
        OWLOntology rightFlat = HeadlessQcStageService.flatten(right.getOntologyID(),
                includeImports ? right.getImportsClosure() : Set.of(right));

        Set<String> leftClasses = typedSignature(left, includeImports, true);
        Set<String> rightClasses = typedSignature(right, includeImports, true);
        Set<String> leftIndividuals = typedSignature(left, includeImports, false);
        Set<String> rightIndividuals = typedSignature(right, includeImports, false);
        InferredDiffService.Sigma sigma = new InferredDiffService.Sigma(
                intersection(leftClasses, rightClasses),
                intersection(leftIndividuals, rightIndividuals));

        PolicyCategories categories = policyCategories(
                policy, union(leftClasses, leftIndividuals), union(rightClasses, rightIndividuals),
                limit);
        Map<String, Object> evaluated = runInferred(
                leftFlat, rightFlat, sigma, reasonerFactory, timeoutMs, limit, categories.plan());
        @SuppressWarnings("unchecked")
        Map<String, Object> stageDeltas = evaluated.get("stage_deltas") instanceof Map<?, ?> sd
                ? (Map<String, Object>) sd : categories.stageDeltas();

        return assembleInferred(mode, asserted, evaluated, includeImports, unresolved,
                rightIsDocument, categories.moduleOwnership(), stageDeltas);
    }

    public static String normalizeMode(String raw) {
        String normalized = raw == null || raw.isBlank()
                ? "asserted" : raw.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("asserted", "inferred", "both").contains(normalized)) {
            throw new IllegalArgumentException("mode must be asserted, inferred, or both.");
        }
        return normalized;
    }

    /** Assemble top-level {@code semantic_diff} JSON envelope for {@code inferred|both}. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> assembleInferred(String mode, Map<String, Object> asserted,
            Map<String, Object> evaluated, boolean includeImports, List<String> unresolvedImports,
            boolean rightIsDocument, Map<String, Object> moduleOwnership,
            Map<String, Object> stageDeltas) {
        Map<String, Object> assertedCompatibility = asserted == null ? null
                : (Map<String, Object>) asserted.get("compatibility");
        Map<String, Object> inferred = (Map<String, Object>) evaluated.get("inferred");
        Map<String, Object> result = new LinkedHashMap<>();
        if ("both".equals(mode)) {
            result.putAll(asserted);
            result.put("mode", "both");
            result.remove("compatibility");
        } else {
            result.put("mode", "inferred");
            result.put("include_imports", includeImports);
            if (rightIsDocument) {
                result.put("right_document_unresolved_imports",
                        unresolvedImports.stream().distinct().sorted().toList());
            }
            if (includeImports && !unresolvedImports.isEmpty()) {
                List<String> sortedUnresolved = unresolvedImports.stream()
                        .distinct().sorted().toList();
                Map<String, Object> syntheticAsserted = new LinkedHashMap<>();
                syntheticAsserted.put("classification", "potentially_breaking");
                syntheticAsserted.put("policy_driven", false);
                syntheticAsserted.put("caveat",
                        "The right side's imports closure is truncated - unresolved imports: "
                                + String.join(", ", sortedUnresolved)
                                + ". Their axioms are invisible to this diff, so the "
                                + "classification was forced to potentially_breaking.");
                assertedCompatibility = syntheticAsserted;
            }
        }
        result.put("inferred", inferred);
        if (evaluated.get("reasoner") != null) {
            result.put("reasoner", evaluated.get("reasoner"));
        }
        result.put("module_ownership", moduleOwnership);
        result.put("stage_deltas", stageDeltas);
        result.put("compatibility", mergedCompatibility(
                assertedCompatibility, inferred, stageDeltas));
        return result;
    }

    /** Fail-closed worker execution for headless inferred comparison + stage deltas. */
    static Map<String, Object> runInferred(OWLOntology leftFlat, OWLOntology rightFlat,
            InferredDiffService.Sigma sigma, OWLReasonerFactory reasonerFactory, int timeoutMs,
            int limit, StagePlan plan) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        InferredDiffService.BudgetGuard guard = () -> {
            if (System.nanoTime() > deadline) {
                throw new BudgetExpiredException(
                        "inferred diff budget of " + timeoutMs + " ms expired");
            }
        };
        AtomicReference<OWLReasoner> live = new AtomicReference<>();
        AtomicBoolean abandoned = new AtomicBoolean();
        FutureTask<Map<String, Object>> task = new FutureTask<>(() -> evaluateBothSides(
                leftFlat, rightFlat, sigma, reasonerFactory, guard, limit, plan, deadline,
                live, abandoned));
        Thread worker = new Thread(task, "protege-mcp-headless-inferred-diff");
        worker.setDaemon(true);
        worker.start();
        try {
            long waitMs = Math.max(0L, timeoutMs) + 2_000L;
            return task.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            abandoned.set(true);
            worker.interrupt();
            OWLReasoner leaked = live.getAndSet(null);
            if (leaked != null) {
                try {
                    leaked.dispose();
                } catch (RuntimeException ignored) {
                }
            }
            return erroredSection("the inferred evaluation did not complete within "
                    + timeoutMs + " ms and was abandoned", plan != null);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return erroredSection(cause.getMessage() == null
                    ? cause.getClass().getSimpleName() : cause.getMessage(), plan != null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return erroredSection("interrupted while evaluating the inferred diff", plan != null);
        }
    }

    private static Map<String, Object> evaluateBothSides(
            OWLOntology leftFlat,
            OWLOntology rightFlat,
            InferredDiffService.Sigma sigma,
            OWLReasonerFactory factory,
            InferredDiffService.BudgetGuard guard,
            int limit,
            StagePlan plan,
            long deadlineNanos,
            AtomicReference<OWLReasoner> live,
            AtomicBoolean abandoned) {
        TreeSet<List<String>> superset = new TreeSet<>(
                Comparator.<List<String>, String>comparing(pair -> pair.get(0))
                        .thenComparing(pair -> pair.get(1)));
        superset.addAll(InferredDiffService.assertedCandidatePairs(leftFlat, sigma));
        superset.addAll(InferredDiffService.assertedCandidatePairs(rightFlat, sigma));
        List<List<String>> supersetPairs = new ArrayList<>();
        for (List<String> pair : superset) {
            if (supersetPairs.size() >= VERDICT_SUPERSET_CAP) {
                break;
            }
            supersetPairs.add(pair);
        }
        InferredDiffService.Candidates verdictSuperset = new InferredDiffService.Candidates(
                List.copyOf(supersetPairs), superset.size(), superset.size() > supersetPairs.size());

        SideResult left = evaluateSide(leftFlat, sigma, factory, verdictSuperset,
                guard, deadlineNanos, live, abandoned);
        SideResult right = evaluateSide(rightFlat, sigma, factory, verdictSuperset,
                guard, deadlineNanos, live, abandoned);

        InferredDiffService.Candidates candidates = InferredDiffService.disjointnessCandidates(
                left.evaluation(), right.evaluation(), DISJOINTNESS_REPORT_CAP);
        Map<String, Object> inferred = InferredDiffService.compare(left.evaluation(),
                right.evaluation(), left.verdicts(), right.verdicts(), candidates, limit);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inferred", inferred);
        out.put("reasoner", left.parity() != null ? left.parity() : right.parity());
        if (plan != null) {
            out.put("stage_deltas", stageDeltas(
                    leftFlat, rightFlat, plan, guard, limit, deadlineNanos));
        }
        return out;
    }

    private record SideResult(
            InferredDiffService.Evaluation evaluation,
            Map<String, Boolean> verdicts,
            Map<String, Object> parity) {
    }

    private static SideResult evaluateSide(
            OWLOntology flattened,
            InferredDiffService.Sigma sigma,
            OWLReasonerFactory factory,
            InferredDiffService.Candidates verdictSuperset,
            InferredDiffService.BudgetGuard guard,
            long deadlineNanos,
            AtomicReference<OWLReasoner> live,
            AtomicBoolean abandoned) {
        OWLReasoner reasoner = null;
        Map<String, Object> parity = null;
        try {
            guard.check();
            if (abandoned.get()) {
                throw new BudgetExpiredException("the inferred evaluation was abandoned");
            }
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(
                    deadlineNanos - System.nanoTime()));
            OWLReasonerConfiguration config = new SimpleConfiguration(remainingMs);
            reasoner = factory.createNonBufferingReasoner(flattened, config);
            if (!live.compareAndSet(null, reasoner)) {
                reasoner.dispose();
                reasoner = null;
                throw new BudgetExpiredException("the inferred evaluation was abandoned");
            }
            parity = reasonerMetadata(factory, config, reasoner);
            InferredDiffService.Evaluation evaluation = InferredDiffService.evaluate(
                    flattened, reasoner, sigma, guard);
            Map<String, Boolean> verdicts;
            if (evaluation.consistent() && !evaluation.categoryErrors().containsKey("consistency")
                    && !evaluation.categoryErrors().containsKey("disjointness")) {
                try {
                    long rem = deadlineNanos - System.nanoTime();
                    long subDeadline = System.nanoTime() + Math.max(rem / 4,
                            TimeUnit.MILLISECONDS.toNanos(250));
                    InferredDiffService.BudgetGuard subGuard = () -> {
                        guard.check();
                        if (System.nanoTime() > subDeadline) {
                            throw new BudgetExpiredException(
                                    "disjointness verdict sub-budget expired on this side");
                        }
                    };
                    verdicts = InferredDiffService.disjointnessVerdicts(
                            flattened, reasoner, verdictSuperset, subGuard);
                } catch (RuntimeException e) {
                    verdicts = null;
                }
            } else {
                verdicts = Map.of();
            }
            return new SideResult(evaluation, verdicts, parity);
        } catch (RuntimeException creationFailure) {
            Map<String, String> errors = new java.util.TreeMap<>();
            String message = creationFailure.getMessage() == null
                    ? creationFailure.getClass().getSimpleName() : creationFailure.getMessage();
            errors.put("consistency", "reasoner unavailable: " + message);
            return new SideResult(new InferredDiffService.Evaluation(true, sigma, Set.of(), Map.of(),
                    Map.of(), Map.of(), Set.of(), errors), null, parity);
        } finally {
            OWLReasoner owned = reasoner == null ? null
                    : live.getAndSet(null) == reasoner ? reasoner : null;
            if (owned != null) {
                try {
                    owned.dispose();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static Map<String, Object> reasonerMetadata(OWLReasonerFactory factory,
            OWLReasonerConfiguration config, OWLReasoner reasoner) {
        String id = factory.getClass().getName();
        String name = id.startsWith("org.semanticweb.HermiT.")
                ? "HermiT" : safeReasonerName(factory, id);
        BufferingMode actual = null;
        try {
            actual = reasoner.getBufferingMode();
        } catch (RuntimeException ignored) {
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reasoner_id", id);
        out.put("reasoner_name", name);
        out.put("factory_class", id);
        out.put("configuration_class", config.getClass().getName());
        out.put("selected_buffering_mode", BufferingMode.NON_BUFFERING.toString());
        out.put("actual_buffering_mode", actual == null ? null : actual.toString());
        out.put("fresh_entity_policy", config.getFreshEntityPolicy().toString());
        out.put("individual_node_set_policy", config.getIndividualNodeSetPolicy().toString());
        out.put("configuration_timeout_ms", config.getTimeOut());
        out.put("configuration_object_preserved", true);
        out.put("configuration_parity", null);
        out.put("buffering_parity", actual == null || actual == BufferingMode.NON_BUFFERING);
        return out;
    }

    private static String safeReasonerName(OWLReasonerFactory factory, String fallback) {
        try {
            String n = factory.getReasonerName();
            return (n == null || n.isBlank()) ? fallback : n;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private record PolicyCategories(
            Map<String, Object> moduleOwnership,
            Map<String, Object> stageDeltas,
            StagePlan plan) {
    }

    private record StagePlan(
            List<String> stages,
            ProjectPolicy policy,
            PolicyGovernanceConfig gov) {
    }

    @SuppressWarnings("unchecked")
    private static PolicyCategories policyCategories(ProjectPolicy policy,
            Set<String> leftSig, Set<String> rightSig, int limit) {
        if (policy == null) {
            return new PolicyCategories(
                    unavailable("no project policy with modules[].owned_namespaces was loaded"),
                    unavailable("pass policy_path to evaluate policy-required stage deltas"),
                    null);
        }
        String error = null;
        if (!policy.loaded()) {
            error = "no project policy could be loaded from policy_path";
        } else if (!policy.valid()) {
            error = "the loaded project policy is invalid (see validate_project_policy); "
                    + "policy-driven diff categories fail closed";
        }
        if (error != null) {
            Map<String, Object> errored = new LinkedHashMap<>();
            errored.put("error", error);
            return new PolicyCategories(errored, new LinkedHashMap<>(errored), null);
        }
        Object modules = policy.effective().get("modules");
        Map<String, Object> ownership = moduleOwnership(
                leftSig, rightSig,
                modules instanceof List<?> list ? (List<Map<String, Object>>) list : List.of(),
                limit);
        List<String> stages = requiredDeltaStages(policy);
        if (stages.isEmpty()) {
            return new PolicyCategories(
                    ownership,
                    unavailable("the loaded policy requires none of the cqs, invariants, "
                            + "shacl, or governance stages"),
                    null);
        }
        PolicyGovernanceConfig gov = PolicyGovernanceConfig.fromPolicy(policy);
        return new PolicyCategories(ownership, null, new StagePlan(stages, policy, gov));
    }

    private static List<String> requiredDeltaStages(ProjectPolicy policy) {
        Object rawValidation = policy.effective().get("validation");
        if (!(rawValidation instanceof Map<?, ?> validation)) {
            return List.of();
        }
        Object rawReq = validation.get("required_stages");
        if (!(rawReq instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s) {
                String norm = s.trim().toLowerCase(Locale.ROOT);
                if (POLICY_STAGE_DELTAS.contains(norm) && !out.contains(norm)) {
                    out.add(norm);
                }
            }
        }
        return List.copyOf(out);
    }

    private static Map<String, Object> stageDeltas(
            OWLOntology leftFlat,
            OWLOntology rightFlat,
            StagePlan plan,
            InferredDiffService.BudgetGuard guard,
            int limit,
            long deadlineNanos) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        QuerySnapshot leftSnap = null;
        QuerySnapshot rightSnap = null;
        if (plan.stages().contains("cqs") || plan.stages().contains("invariants")
                || plan.stages().contains("shacl")) {
            leftSnap = QuerySnapshot.capture(leftFlat, Set.of(leftFlat), plan.gov().prefixes());
            rightSnap = QuerySnapshot.capture(rightFlat, Set.of(rightFlat), plan.gov().prefixes());
        }
        for (String stage : plan.stages()) {
            guard.check();
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(
                    deadlineNanos - System.nanoTime()));
            Map<String, Object> stageResult = evaluateStageDelta(
                    stage, leftFlat, rightFlat, leftSnap, rightSnap, plan, limit, remainingMs);
            out.put(stage, stageResult);
        }
        return out;
    }

    private static Map<String, Object> evaluateStageDelta(
            String stage,
            OWLOntology leftFlat,
            OWLOntology rightFlat,
            QuerySnapshot leftSnap,
            QuerySnapshot rightSnap,
            StagePlan plan,
            int limit,
            long remainingMs) {
        try {
            SideIdentities left = stageIdentities(
                    "left", stage, leftFlat, leftSnap, plan, limit, remainingMs);
            if (left.error() != null) {
                return Map.of("error", left.error());
            }
            SideIdentities right = stageIdentities(
                    "right", stage, rightFlat, rightSnap, plan, limit, remainingMs);
            if (right.error() != null) {
                return Map.of("error", right.error());
            }
            Map<String, Object> delta = new LinkedHashMap<>();
            if ("governance".equals(stage)) {
                delta.put("scope", "policy_rules_only");
            }
            delta.put("entered", boundedMembers(minus(right.identities(), left.identities()), limit));
            delta.put("left", boundedMembers(minus(left.identities(), right.identities()), limit));
            return delta;
        } catch (RuntimeException failure) {
            return Map.of("error", message(failure));
        }
    }

    private record SideIdentities(Set<String> identities, String error) {
    }

    private static SideIdentities stageIdentities(
            String sideLabel,
            String stage,
            OWLOntology flat,
            QuerySnapshot snap,
            StagePlan plan,
            int limit,
            long timeoutMs) {
        return switch (stage) {
            case "cqs" -> {
                List<CompetencyQuestionService.Question> questions =
                        ValidationAssetLoader.loadQuestions(
                                plan.policy(), plan.policy().assets(), flat);
                CompetencyQuestionService.Result res = CompetencyQuestionService.evaluate(
                        snap, questions, limit, timeoutMs);
                yield checkStageFailures(sideLabel, "competency question(s)", res.execution(),
                        res.gatingIdentities());
            }
            case "invariants" -> {
                List<InvariantQcService.Invariant> invariants =
                        ValidationAssetLoader.loadInvariants(
                                plan.policy().assets().getOrDefault("invariants", List.of()));
                InvariantQcService.Result res = InvariantQcService.evaluate(
                        snap, invariants, limit, timeoutMs);
                yield checkStageFailures(sideLabel, "invariant(s)", res.execution(),
                        res.gatingIdentities());
            }
            case "shacl" -> {
                ShaclValidationService.Result res = ShaclValidationService.evaluatePolicy(
                        snap.assertedTurtle(),
                        plan.policy().assets().getOrDefault("shacl", List.of()),
                        limit, timeoutMs);
                if (res.execution().verdict().executionError()) {
                    yield new SideIdentities(Set.of(),
                            sideLabel + " side: " + res.execution().message());
                }
                yield new SideIdentities(res.gatingIdentities(), null);
            }
            case "governance" -> {
                GovernanceQcService.Result res = GovernanceQcService.evaluate(
                        flat, Set.of(flat), null, List.of(), List.of(), false,
                        plan.gov().rules(), LocalDate.now(ZoneOffset.UTC), List.of(),
                        limit, GovernanceQcService.Presentation.canonical());
                yield new SideIdentities(res.gatingIdentities(), null);
            }
            default -> new SideIdentities(Set.of(), "unsupported delta stage: " + stage);
        };
    }

    private static SideIdentities checkStageFailures(String sideLabel, String noun,
            QcStageExecution exec, Set<String> identities) {
        if (exec.verdict().executionError()) {
            return new SideIdentities(Set.of(), sideLabel + " side: " + exec.message());
        }
        Map<String, Object> details = exec.details() == null ? Map.of() : exec.details();
        int errors = number(details.get("errors"));
        int caveats = number(details.get("inference_caveats"));
        if (errors > 0 || caveats > 0) {
            return new SideIdentities(Set.of(), sideLabel + " side: " + (errors + caveats) + " "
                    + noun + " could not execute with requested data");
        }
        return new SideIdentities(identities, null);
    }

    /** Shared errored inferred-section builder (ADR 0004). */
    public static Map<String, Object> erroredSection(String message, boolean withStageDeltas) {
        Map<String, Object> inferred = new LinkedHashMap<>();
        inferred.put("entailment_set", InferredDiffService.ENTAILMENT_SET);
        inferred.put("error", message);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inferred", inferred);
        if (withStageDeltas) {
            Map<String, Object> deltas = new LinkedHashMap<>();
            deltas.put("error", message);
            out.put("stage_deltas", deltas);
        }
        return out;
    }

    /** Shared unavailable shape for {@code module_ownership} and {@code stage_deltas}. */
    public static Map<String, Object> unavailable(String reason) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", false);
        out.put("reason", reason);
        return out;
    }

    /** Bounded sorted member list helper. */
    public static Map<String, Object> boundedMembers(Set<String> values, int limit) {
        TreeSet<String> sorted = values instanceof TreeSet<String> ts
                ? ts : new TreeSet<>(values);
        List<String> items = new ArrayList<>();
        for (String value : sorted) {
            if (items.size() >= Math.max(0, limit)) {
                break;
            }
            items.add(value);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", sorted.size());
        out.put("items", items);
        if (sorted.size() > items.size()) {
            out.put("truncated", true);
        }
        return out;
    }

    /** Shared module-ownership policy delta over {@code modules[].owned_namespaces}. */
    public static Map<String, Object> moduleOwnership(Set<String> leftSignature,
            Set<String> rightSignature, List<Map<String, Object>> modules, int limit) {
        Map<String, TreeSet<String>> owners = new LinkedHashMap<>();
        if (modules != null) {
            for (Map<String, Object> module : modules) {
                Object label = module.get("ontology_iri");
                Object namespaces = module.get("owned_namespaces");
                if (!(label instanceof String) || !(namespaces instanceof List<?>)) {
                    continue;
                }
                for (Object namespace : (List<?>) namespaces) {
                    if (namespace instanceof String s) {
                        owners.computeIfAbsent(s, key -> new TreeSet<>()).add((String) label);
                    }
                }
            }
        }
        if (owners.isEmpty()) {
            return unavailable("no project policy with modules[].owned_namespaces was loaded");
        }
        TreeSet<String> union = new TreeSet<>(leftSignature);
        union.addAll(rightSignature);
        int total = 0;
        List<Map<String, Object>> changes = new ArrayList<>();
        int cap = Math.max(0, limit);
        for (String iri : union) {
            String was = leftSignature.contains(iri) ? owningModules(iri, owners) : null;
            String now = rightSignature.contains(iri) ? owningModules(iri, owners) : null;
            if (Objects.equals(was, now)) {
                continue;
            }
            total++;
            if (changes.size() < cap) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("iri", iri);
                row.put("was_module", was);
                row.put("now_module", now);
                changes.add(row);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("count", total);
        out.put("changes", changes);
        if (total > changes.size()) {
            out.put("truncated", true);
        }
        return out;
    }

    private static String owningModules(String iri, Map<String, TreeSet<String>> owners) {
        String namespace = ModuleGovernanceService.mostSpecificOwnedNamespace(
                iri, owners.keySet());
        return namespace == null ? null : String.join(", ", owners.get(namespace));
    }

    /** Shared fail-closed result-level compatibility merge (ADR 0004 decisions 7–8). */
    public static Map<String, Object> mergedCompatibility(Map<String, Object> assertedCompatibility,
            Map<String, Object> inferred, Map<String, Object> stageDeltas) {
        Map<String, Object> merged = new LinkedHashMap<>();
        String classification = "non_breaking";
        List<String> caveats = new ArrayList<>();
        if (assertedCompatibility != null) {
            classification = String.valueOf(assertedCompatibility.get("classification"));
            merged.putAll(assertedCompatibility);
            Object caveat = assertedCompatibility.get("caveat");
            if (caveat != null) {
                caveats.add(String.valueOf(caveat));
            }
        } else {
            merged.put("policy_driven", false);
        }

        List<String> forced = new ArrayList<>();
        if (inferred != null) {
            if (inferred.containsKey("error")) {
                forced.add("the inferred section errored (" + inferred.get("error") + ")");
            }
            Object erroredCategories = inferred.get("errored_categories");
            if (erroredCategories instanceof List<?> errored && !errored.isEmpty()) {
                forced.add("inferred categories " + errored + " errored");
            }
            if (inferred.get("consistency") instanceof Map<?, ?> consistency
                    && Boolean.TRUE.equals(consistency.get("changed"))) {
                forced.add("the consistency verdict changed");
            }
            if (Boolean.TRUE.equals(inferred.get("categories_suppressed"))) {
                forced.add("member-level inferred categories were suppressed by an inconsistency");
            }
            if (inferred.get("satisfiability") instanceof Map<?, ?> satisfiability
                    && satisfiability.get("newly_unsatisfiable") instanceof Map<?, ?> newly
                    && newly.get("count") instanceof Integer count && count > 0) {
                forced.add(count + " class(es) became unsatisfiable");
            }
        }
        if (stageDeltas != null) {
            if (stageDeltas.containsKey("error")) {
                forced.add("the policy stage deltas errored (" + stageDeltas.get("error") + ")");
            } else {
                for (Map.Entry<String, Object> entry : stageDeltas.entrySet()) {
                    if (entry.getValue() instanceof Map<?, ?> stage && stage.containsKey("error")) {
                        forced.add("the '" + entry.getKey() + "' stage delta errored ("
                                + stage.get("error") + ")");
                    }
                }
            }
        }
        if (!forced.isEmpty()) {
            classification = "potentially_breaking";
            caveats.add("Inferred evidence forces potentially_breaking: "
                    + String.join("; ", forced) + ".");
        }
        merged.put("classification", classification);
        if (!caveats.isEmpty()) {
            merged.put("caveat", String.join(" ", caveats));
        }
        return merged;
    }

    private static Set<String> typedSignature(OWLOntology ontology, boolean includeImports,
            boolean classes) {
        Set<String> iris = new TreeSet<>();
        Set<OWLOntology> scope = includeImports
                ? ontology.getImportsClosure() : Set.of(ontology);
        for (OWLOntology member : scope) {
            for (var entity : OwlDocumentSignature.of(member)) {
                if (classes ? entity.isOWLClass() : entity.isOWLNamedIndividual()) {
                    iris.add(entity.getIRI().toString());
                }
            }
        }
        return iris;
    }

    private static Set<String> intersection(Set<String> left, Set<String> right) {
        Set<String> result = new TreeSet<>(left);
        result.retainAll(right);
        return result;
    }

    private static Set<String> union(Set<String> left, Set<String> right) {
        Set<String> result = new TreeSet<>(left);
        result.addAll(right);
        return result;
    }

    private static TreeSet<String> minus(Set<String> base, Set<String> remove) {
        TreeSet<String> out = new TreeSet<>(base);
        out.removeAll(remove);
        return out;
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static String message(RuntimeException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static final class BudgetExpiredException extends RuntimeException {
        BudgetExpiredException(String message) {
            super(message);
        }
    }
}
