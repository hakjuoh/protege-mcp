package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprints;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;

/** Protégé-free execution of QC stages that depend only on OWLAPI state and an injected reasoner. */
public final class HeadlessQcStageService {

    private HeadlessQcStageService() {
    }

    /**
     * Classification result and optional query snapshot. The snapshot is null when none was supplied;
     * callers must inspect {@link QuerySnapshot#inferredAvailable()} before executing inferred queries.
     */
    public record ReasoningOutcome(QcStageExecution execution, QuerySnapshot querySnapshot) {
        public ReasoningOutcome {
            if (execution == null) {
                throw new IllegalArgumentException("execution must not be null");
            }
        }
    }

    /** Compute the policy-pinned root RDF dataset identity. */
    public static QcStageExecution interoperability(OWLOntology root, ProjectPolicy policy) {
        if (root == null || policy == null || !policy.valid()) {
            return QcStageExecution.skipped("interoperability",
                    "interoperability requires a valid project policy and ontology snapshot");
        }
        Map<String, Object> interoperability = object(policy.effective().get("interoperability"));
        Map<String, Object> metadata = object(interoperability.get("metadata"));
        Map<String, Object> canonicalization = object(interoperability.get("canonicalization"));
        String algorithm = string(canonicalization.get("algorithm"));
        String hash = string(canonicalization.get("hash"));
        String scope = string(canonicalization.get("scope"));
        if (!RdfDatasetFingerprints.CANONICALIZATION_ALGORITHM.equals(algorithm)
                || !RdfDatasetFingerprints.HASH_ALGORITHM.equals(hash)
                || !RdfDatasetFingerprints.SCOPE.equals(scope)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("canonicalization_algorithm", algorithm);
            details.put("hash_algorithm", hash);
            details.put("scope", scope);
            return QcStageExecution.error("interoperability",
                    "unsupported RDF dataset identity contract", details);
        }
        try {
            long timeout = number(canonicalization.get("timeout_ms"),
                    RdfDatasetFingerprints.DEFAULT_TIMEOUT_MS);
            RdfDatasetFingerprint fingerprint = RdfDatasetFingerprints.compute(root, null, timeout);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("profile", interoperability.get("profile"));
            details.put("additional_profiles", interoperability.get("additional_profiles"));
            details.put("ro_crate_format", metadata.get("format"));
            details.put("manifest_path", path(policy, "interoperability_manifest"));
            details.put("root_artifact", interoperability.get("root_artifact"));
            details.put("canonicalization_algorithm", fingerprint.canonicalizationAlgorithm());
            details.put("hash_algorithm", fingerprint.hashAlgorithm());
            details.put("scope", fingerprint.scope());
            details.put("rdf_dataset_fingerprint", fingerprint.rdfDatasetFingerprint());
            details.put("canonical_nquads_bytes", fingerprint.canonicalNQuadsBytes());
            return new QcStageExecution("interoperability", QcStageVerdict.PASS, null, details);
        } catch (RuntimeException error) {
            return QcStageExecution.error("interoperability",
                    "RDF dataset canonicalization failed: " + message(error),
                    Map.of("error", message(error)));
        }
    }

    /** Check both the full loaded closure and the root document's owned axioms against an OWL profile. */
    public static QcStageExecution profile(OWLOntology root, String profileName, int limit) {
        return ProfileQcService.profile(root, profileName, limit);
    }

    /**
     * Evaluate OWL 2 profile conformance against a caller-supplied pre-flattened closure snapshot and
     * explicit owned axiom/header sets (supporting both active-only and closure-scoped audits).
     */
    public static QcStageExecution profileSnapshot(OWLOntology flattened, Set<OWLAxiom> ownedAxioms,
            Set<OWLAnnotation> ownedHeaderAnnotations, String profileName, int limit) {
        return ProfileQcService.profileSnapshot(
                flattened, ownedAxioms, ownedHeaderAnnotations, profileName, limit);
    }

    public static Map<String, Object> allProfilesSnapshot(OWLOntology flattened,
            Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedHeaderAnnotations, int limit) {
        return ProfileQcService.allProfilesSnapshot(
                flattened, ownedAxioms, ownedHeaderAnnotations, limit);
    }

    /** Classify one snapshot with a private reasoner and dispose it on every completion path. */
    public static QcStageExecution reasoner(OWLOntology root, OWLReasonerFactory factory,
            String requiredReasoner, long timeoutMs, int limit) {
        return reason(root, factory, requiredReasoner, timeoutMs, limit, null, false).execution();
    }

    /**
     * Classify once and optionally materialize inferred query data before disposing the reasoner.
     * {@code timeoutMs} is one wall-clock budget for both classification and requested materialization.
     */
    public static ReasoningOutcome reason(OWLOntology root, OWLReasonerFactory factory,
            String requiredReasoner, long timeoutMs, int limit, QuerySnapshot querySnapshot,
            boolean materializeInferences) {
        return reason(root, factory, requiredReasoner, timeoutMs, limit, querySnapshot,
                materializeInferences, EnumSet.allOf(InferenceType.class));
    }

    public static ReasoningOutcome reason(OWLOntology root, OWLReasonerFactory factory,
            String requiredReasoner, long timeoutMs, int limit, QuerySnapshot querySnapshot,
            boolean materializeInferences, Set<InferenceType> inferenceTypes) {
        if (materializeInferences && querySnapshot == null) {
            throw new IllegalArgumentException(
                    "querySnapshot is required when materializeInferences is true");
        }
        if (materializeInferences && !querySnapshot.capturedFrom(root)) {
            throw new IllegalArgumentException(
                    "querySnapshot was not captured from the current root import closure");
        }
        if (root == null || factory == null) {
            return unavailable(QcStageExecution.skipped("reasoner",
                    "no headless reasoner is available"), querySnapshot, materializeInferences,
                    "No headless reasoner is available.");
        }
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeout_ms must be positive");
        }
        if (limit < 0 || limit > 10_000) {
            throw new IllegalArgumentException("limit must be between 0 and 10000");
        }
        String discoveredName;
        try {
            discoveredName = factory.getReasonerName();
        } catch (RuntimeException error) {
            return unavailable(QcStageExecution.error("reasoner",
                            "could not inspect headless reasoner: " + message(error),
                            Map.of("error", message(error))),
                    querySnapshot, materializeInferences,
                    "The headless reasoner configuration could not be inspected: "
                            + message(error));
        }
        final String name = displayReasonerName(factory, discoveredName);
        if (requiredReasoner != null && !requiredReasoner.isBlank()
                && !ReasonerNames.resolve(requiredReasoner, List.of(
                        new ReasonerNames.Candidate(name, factory.getClass().getName()))).unique()) {
            String reason = "policy requires reasoner '" + requiredReasoner
                    + "' but headless runtime provides '" + name + "'";
            return unavailable(QcStageExecution.error("reasoner", reason,
                            Map.of("required_reasoner", requiredReasoner,
                                    "available_reasoner", name)),
                    querySnapshot, materializeInferences, reason);
        }

        EnumSet<InferenceType> effectiveTypes = (inferenceTypes == null || inferenceTypes.isEmpty())
                ? EnumSet.allOf(InferenceType.class)
                : EnumSet.copyOf(inferenceTypes);
        AtomicReference<OWLReasoner> running = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        FutureTask<ReasoningOutcome> task = new FutureTask<>(
                () -> classify(root, factory, name, timeoutMs, limit, running, cancelled,
                        querySnapshot, materializeInferences, effectiveTypes));
        Thread worker = new Thread(task, "protege-mcp-headless-qc-reasoner");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            cancelled.set(true);
            task.cancel(true);
            dispose(running);
            String operation = materializeInferences
                    ? "classification and inference materialization" : "classification";
            String reason = operation + " timed out after " + timeoutMs + " ms";
            return unavailable(QcStageExecution.error("reasoner", reason,
                            Map.of("reasoner", name, "timeout_ms", timeoutMs)),
                    querySnapshot, materializeInferences, reason);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            cancelled.set(true);
            task.cancel(true);
            dispose(running);
            return unavailable(QcStageExecution.error("reasoner",
                            "classification was interrupted", Map.of("reasoner", name)),
                    querySnapshot, materializeInferences, "classification was interrupted");
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            String reason = io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                    "classification failed", cause);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reasoner", name);
            details.put("error", message(cause));
            details.putAll(io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(cause));
            return unavailable(QcStageExecution.error("reasoner", reason, details),
                    querySnapshot, materializeInferences, reason);
        }
    }

    private static ReasoningOutcome classify(OWLOntology root, OWLReasonerFactory factory,
            String name, long timeoutMs, int limit, AtomicReference<OWLReasoner> running,
            AtomicBoolean cancelled, QuerySnapshot querySnapshot,
            boolean materializeInferences, EnumSet<InferenceType> inferenceTypes) {
        OWLReasoner reasoner = null;
        try {
            reasoner = factory.createReasoner(root, new SimpleConfiguration(timeoutMs));
            running.set(reasoner);
            if (cancelled.get()) {
                return unavailable(QcStageExecution.error("reasoner",
                                "classification was cancelled", Map.of("reasoner", name)),
                        querySnapshot, materializeInferences, "classification was cancelled");
            }
            boolean consistent = reasoner.isConsistent();
            if (consistent && inferenceTypes != null && !inferenceTypes.isEmpty()) {
                Set<InferenceType> supported = reasoner.getPrecomputableInferenceTypes();
                EnumSet<InferenceType> toPrecompute = EnumSet.noneOf(InferenceType.class);
                for (InferenceType type : inferenceTypes) {
                    if (supported == null || supported.contains(type)) {
                        toPrecompute.add(type);
                    }
                }
                if (!toPrecompute.isEmpty()) {
                    reasoner.precomputeInferences(toPrecompute.toArray(new InferenceType[0]));
                }
            }
            Set<org.semanticweb.owlapi.model.OWLClass> unsatisfiable = consistent
                    ? reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom() : Set.of();
            List<String> items = unsatisfiable.stream().map(value -> value.getIRI().toString())
                    .sorted().limit(limit).toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reasoner", name);
            details.put("reasoner_configuration", Map.of(
                    "reasoner_name", name,
                    "factory_class", factory.getClass().getName()));
            details.put("consistent", consistent);
            details.put("unsatisfiable_count", unsatisfiable.size());
            details.put("unsatisfiable_classes", Map.of(
                    "count", unsatisfiable.size(), "items", items,
                    "truncated", unsatisfiable.size() > items.size()));
            String swrlWarning = SwrlReasonerSupport.ignoredWarning(
                    root.getImportsClosure(), name, factory.getClass().getName());
            if (swrlWarning != null) {
                details.put("warning", swrlWarning);
                details.put("swrl_ignored", true);
            }
            QcStageExecution execution = new QcStageExecution("reasoner",
                    consistent && unsatisfiable.isEmpty()
                            ? QcStageVerdict.PASS : QcStageVerdict.FAIL,
                    null, details);
            QuerySnapshot completed = querySnapshot;
            if (materializeInferences) {
                if (!consistent) {
                    completed = querySnapshot.withInferenceError(
                            "The isolated ontology is inconsistent; inferred query data cannot be "
                                    + "materialized soundly.");
                } else {
                    try {
                        completed = querySnapshot.withInferences(reasoner);
                    } catch (RuntimeException materializationFailure) {
                        completed = querySnapshot.withInferenceError(
                                "Inference materialization failed after classification completed: "
                                        + message(materializationFailure));
                    }
                }
            }
            return new ReasoningOutcome(execution, completed);
        } catch (RuntimeException error) {
            String failure = io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                    "classification failed", error);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reasoner", name);
            details.put("error", message(error));
            details.putAll(io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(error));
            return unavailable(QcStageExecution.error("reasoner", failure, details),
                    querySnapshot, materializeInferences, failure);
        } finally {
            if (reasoner != null && running.compareAndSet(reasoner, null)) {
                reasoner.dispose();
            }
        }
    }

    private static ReasoningOutcome unavailable(QcStageExecution execution,
            QuerySnapshot querySnapshot, boolean materializeInferences, String reason) {
        QuerySnapshot completed = materializeInferences
                ? querySnapshot.withInferenceError(reason) : querySnapshot;
        return new ReasoningOutcome(execution, completed);
    }

    private static void dispose(AtomicReference<OWLReasoner> running) {
        OWLReasoner reasoner = running.getAndSet(null);
        if (reasoner != null) {
            try {
                reasoner.interrupt();
            } catch (RuntimeException ignored) {
            }
            try {
                reasoner.dispose();
            } catch (RuntimeException ignored) {
                // The stage result already records the primary timeout/interruption.
            }
        }
    }

    /** Flatten an ontology's imports closure into an isolated in-memory ontology for profile checks. */
    public static OWLOntology flatten(OWLOntology source) {
        return ProfileQcService.flatten(source);
    }

    /** Flatten an explicit closure into an isolated in-memory ontology with {@code activeId}. */
    public static OWLOntology flatten(OWLOntologyID activeId, Collection<OWLOntology> closure) {
        return ProfileQcService.flatten(activeId, closure);
    }

    private static Map<String, Object> object(Object value) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.asObjectMap(value);
    }

    private static String path(ProjectPolicy policy, String key) {
        List<java.nio.file.Path> paths = policy.assets().getOrDefault(key, List.of());
        return paths.size() == 1 ? paths.get(0).toString() : null;
    }

    private static long number(Object value, long fallback) {
        return value instanceof Number number ? number.longValue() : fallback;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    public static String displayReasonerName(OWLReasonerFactory factory, String discoveredName) {
        String className = factory.getClass().getName();
        if (className.startsWith("org.semanticweb.HermiT.")) return "HermiT";
        if (className.startsWith("org.semanticweb.elk.")) return "ELK";
        if (org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory.class.getName()
                .equals(className)) {
            return "Structural Reasoner";
        }
        return discoveredName == null || discoveredName.isBlank() ? className : discoveredName;
    }
}
