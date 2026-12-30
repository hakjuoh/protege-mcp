package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.contracts.api.MaterializationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.RecordSchemaGenerator;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaCustomizer;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.CapabilityAuthorizer;
import io.github.hakjuoh.protege_mcp.core.diff.SemanticDiffService;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.jobs.JobArtifact;
import io.github.hakjuoh.protege_mcp.jobs.JobAdmission;
import io.github.hakjuoh.protege_mcp.jobs.JobCancelResult;
import io.github.hakjuoh.protege_mcp.jobs.JobDescriptor;
import io.github.hakjuoh.protege_mcp.jobs.JobHashes;
import io.github.hakjuoh.protege_mcp.jobs.JobException;
import io.github.hakjuoh.protege_mcp.jobs.JobInputIdentity;
import io.github.hakjuoh.protege_mcp.jobs.JobOwner;
import io.github.hakjuoh.protege_mcp.jobs.JobPage;
import io.github.hakjuoh.protege_mcp.jobs.JobPreCommitGuard;
import io.github.hakjuoh.protege_mcp.jobs.JobResultType;
import io.github.hakjuoh.protege_mcp.jobs.JobService;
import io.github.hakjuoh.protege_mcp.jobs.JobStartResult;
import io.github.hakjuoh.protege_mcp.jobs.JobSubmission;
import io.github.hakjuoh.protege_mcp.jobs.JobTask;
import io.github.hakjuoh.protege_mcp.jobs.JobTaskOutput;
import io.github.hakjuoh.protege_mcp.jobs.JobType;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.reasoner.CapabilityStatus;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationArtifact;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationCategory;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationException;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationInputIdentity;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Live-only public adapter for the bounded per-window asynchronous job runtime. */
public final class JobTools {
    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final ReasonerCapabilityRegistry REASONER_PROFILES =
            new ReasonerCapabilityRegistry();
    private static final long MAX_SNAPSHOT_AXIOMS = 500_000L;
    private static final long MAX_SECONDARY_BYTES = 64L * 1024 * 1024;

    private static final String UUID_PATTERN =
            "^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$";
    private static final String SHA256_PATTERN = "^sha256:[0-9a-f]{64}$";
    private static final String IDEMPOTENCY_KEY_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$";
    private static final String MEDIA_TYPE_PATTERN =
            "^[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,63}/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,63}$";

    private final ToolContext context;

    JobTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new JobTools(context));
    }

    @McpTool(
            tool = BuiltInTool.START_JOB,
            title = "Start Job",
            description = "Capture immutable inputs and start one owner-scoped asynchronous "
                    + "classification, project-QC, asserted semantic-diff, or "
                    + "inference-materialization job.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    public StartJobOutput startJob(StartJobInput input) {
        Map<String, Object> raw = ToolRegistry.currentArguments();
        Map<String, Object> args = raw.isEmpty() ? Tools.toArgMap(input) : raw;
        return Tools.unwrap(start(context, ToolRegistry.currentExchange(), args), StartJobOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.GET_JOB,
            title = "Get Job",
            description = "Return one immutable owner-scoped job descriptor or unknown_job.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public GetJobOutput getJob(JobIdInput input) {
        JobOwner owner = owner(context, principal(ToolRegistry.currentExchange()));
        JobDescriptor descriptor = call(() -> context.jobs().get(owner, input.jobId()));
        return new GetJobOutput(JSON.convertValue(jsonMap(descriptor), JobDescriptorOutput.class));
    }

    @McpTool(
            tool = BuiltInTool.CANCEL_JOB,
            title = "Cancel Job",
            description = "Request monotonic cancellation without waiting for blocking computation.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CancelJobOutput cancelJob(JobIdInput input) {
        JobOwner owner = owner(context, principal(ToolRegistry.currentExchange()));
        JobCancelResult cancelled = call(() -> context.jobs().cancel(owner, input.jobId()));
        return new CancelJobOutput(
                JSON.convertValue(jsonMap(cancelled.job()), JobDescriptorOutput.class),
                cancelled.outcome().id());
    }

    @McpTool(
            tool = BuiltInTool.LIST_JOBS,
            title = "List Jobs",
            description = "List the exact owner's jobs newest-first with an opaque stable cursor.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public ListJobsOutput listJobs(ListJobsInput input) {
        int limit = input.limit() == null ? 50 : input.limit();
        JobPage page = call(() -> context.jobs().list(
                owner(context, principal(ToolRegistry.currentExchange())), limit, input.cursor()));
        List<JobDescriptorOutput> jobs = page.jobs().stream()
                .map(j -> JSON.convertValue(jsonMap(j), JobDescriptorOutput.class))
                .toList();
        return new ListJobsOutput(jobs, page.nextCursor());
    }

    @McpTool(
            tool = BuiltInTool.EXPORT_JOB_ARTIFACT,
            title = "Export Job Artifact",
            description = "Explicitly copy one verified private job artifact to an authorized "
                    + "project path using confirmation, digest checks, no-clobber, and atomic "
                    + "publication.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    public ExportJobArtifactOutput exportJobArtifact(ExportJobArtifactInput input) {
        Map<String, Object> raw = ToolRegistry.currentArguments();
        Map<String, Object> args = raw.isEmpty() ? Tools.toArgMap(input) : raw;
        return Tools.unwrap(JobArtifactExporter.export(context, ToolRegistry.currentExchange(), args),
                ExportJobArtifactOutput.class);
    }

    // ---- Typed Input Records ----

    public record ClassificationJobRequest(
            @Param(min = 0, max = 10_000, description = "Maximum unsatisfiable classes or entries in report.")
            Integer limit,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path.")
            String policyPath) {
    }

    public record ProjectQcJobRequest(
            @Param(min = 0, max = 10_000, description = "Maximum findings per stage.")
            Integer limit,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path.")
            String policyPath) {
    }

    public record SemanticDiffJobRequest(
            @JsonProperty("right_document")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Project-confined comparison ontology path.")
            String rightDocument,
            @Param(min = 0, max = 10_000, description = "Maximum diff rows in report.")
            Integer limit,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path.")
            String policyPath,
            @JsonProperty("include_imports")
            @Param(constBoolean = Param.BooleanConst.FALSE, description = "Must be false for isolated asserted semantic diff.")
            Boolean includeImports,
            @Param(constString = "deny", description = "Must be 'deny' for offline diff execution.")
            String network) {
    }

    public record LiveMaterializationDestination(
            @Param(required = true, enumValues = {"new_ontology", "active_source"},
                    description = "Live materialization destination kind (new_ontology or active_source).")
            String kind,
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Target ontology IRI.")
            String identifier) {
    }

    public record LiveMaterializationLimits(
            @JsonProperty("max_axioms_per_category")
            @Param(required = true, min = 1, max = 500, description = "Max axioms per category (live cap 500).")
            int maxAxiomsPerCategory,
            @JsonProperty("max_axioms_total")
            @Param(required = true, min = 1, max = 500, description = "Max total axioms (live cap 500).")
            int maxAxiomsTotal,
            @JsonProperty("max_bytes")
            @Param(required = true, min = 1024, max = 67_108_864, description = "Max canonical UTF-8 bytes.")
            int maxBytes,
            @JsonProperty("timeout_ms")
            @Param(required = true, min = 1, max = 3_600_000, description = "Execution timeout in ms.")
            int timeoutMs) {
    }

    public record MaterializationJobRequest(
            @Param(required = true, minItems = 1, maxItems = 6, uniqueItems = true,
                    description = "Inferred axiom categories to materialize.")
            List<MaterializationCategory> categories,
            @Param(required = true, description = "Live target destination.")
            LiveMaterializationDestination destination,
            @Param(required = true, description = "Provenance metadata.")
            MaterializationToolApi.ProvenanceSpec provenance,
            @Param(required = true, description = "Live materialization bounds.")
            LiveMaterializationLimits limits,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path.")
            String policyPath) {
    }

    @SchemaCustomizer.Use(StartJobDiscriminatorCustomizer.class)
    public record StartJobInput(
            @Param(required = true,
                    description = "Background job type to enqueue (classification, project_qc, semantic_diff, or inference_materialization).")
            JobType type,
            @JsonProperty("idempotency_key")
            @Param(required = true, pattern = IDEMPOTENCY_KEY_PATTERN,
                    description = "Caller-supplied idempotency key to deduplicate repeated start_job calls.")
            String idempotencyKey,
            @Param(required = true,
                    anyOf = {ClassificationJobRequest.class, ProjectQcJobRequest.class,
                            SemanticDiffJobRequest.class, MaterializationJobRequest.class},
                    description = "Job-type-specific request parameters matching the selected type.")
            Object request) {
    }

    public record JobIdInput(
            @JsonProperty("job_id")
            @Param(required = true, pattern = UUID_PATTERN,
                    description = "UUID of the background job returned by start_job.")
            String jobId) {
    }

    public record ListJobsInput(
            @Param(min = 1, max = 100, description = "Maximum jobs to return per page (1-100).")
            Integer limit,
            @Param(minLength = 1, maxLength = 512,
                    description = "Opaque pagination cursor returned by a previous list_jobs call.")
            String cursor) {
    }

    public record ExportJobArtifactInput(
            @JsonProperty("job_id")
            @Param(required = true, pattern = UUID_PATTERN,
                    description = "UUID of the completed job owning the artifact.")
            String jobId,
            @JsonProperty("artifact_id")
            @Param(required = true, pattern = UUID_PATTERN,
                    description = "UUID of the job artifact to export.")
            String artifactId,
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Project-confined destination file path.")
            String destination,
            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to write the exported artifact.")
            Boolean confirm,
            @Param(description = "Allow overwriting an existing destination file (default false).")
            Boolean overwrite,
            @JsonProperty("expected_target_digest")
            @Param(pattern = SHA256_PATTERN,
                    description = "Optional expected SHA-256 digest of an existing destination file for compare-and-swap protection.")
            String expectedTargetDigest,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path for destination path confinement.")
            String policyPath) {
    }

    // ---- Typed Output Records ----

    public record SecondaryInputOutput(
            @Param(required = true, pattern = "^[A-Za-z][A-Za-z0-9_.-]{0,63}$", description = "Secondary input logical name.")
            String name,
            @JsonProperty("byte_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 digest of the secondary input bytes.")
            String byteDigest,
            @JsonProperty("provenance_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 digest of secondary input provenance.")
            String provenanceDigest) {
    }

    public record JobInputIdentityOutput(
            @JsonProperty("model_revision")
            @Param(required = true, description = "Captured workspace model revision.")
            MaterializationToolApi.ModelRevisionOutput modelRevision,
            @JsonProperty("closure_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Imports closure SHA-256 fingerprint.")
            String closureFingerprint,
            @JsonProperty("mapping_revision")
            @Param(required = true, nullable = true, pattern = SHA256_PATTERN, description = "Mapping store revision when present.")
            String mappingRevision,
            @JsonProperty("policy_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Effective project policy SHA-256 digest.")
            String policyDigest,
            @JsonProperty("preflight_asset_digest")
            @Param(required = true, nullable = true, pattern = SHA256_PATTERN, description = "Preflight asset digest when applicable.")
            String preflightAssetDigest,
            @JsonProperty("reasoner_digest")
            @Param(required = true, nullable = true, pattern = SHA256_PATTERN, description = "Captured reasoner profile digest when applicable.")
            String reasonerDigest,
            @JsonProperty("normalized_request_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 digest of the normalized job request.")
            String normalizedRequestDigest,
            @JsonProperty("secondary_inputs")
            @Param(required = true, minItems = 0, maxItems = 32, uniqueItems = true, description = "Secondary input digests bound to this job.")
            List<SecondaryInputOutput> secondaryInputs,
            @JsonProperty("identity_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Composite SHA-256 identity digest across all inputs.")
            String identityDigest) {
    }

    public record JobArtifactOutput(
            @JsonProperty("artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Unique artifact UUID.")
            String artifactId,
            @JsonProperty("media_type")
            @Param(required = true, pattern = MEDIA_TYPE_PATTERN, description = "Artifact MIME media type.")
            String mediaType,
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 digest of the artifact payload.")
            String sha256,
            @Param(required = true, min = 0, max = JobService.MAX_ARTIFACT_BYTES, description = "Artifact byte length.")
            long bytes,
            @JsonProperty("created_at")
            @Param(required = true, minLength = 1, maxLength = 64, description = "ISO-8601 UTC creation timestamp.")
            String createdAt,
            @JsonProperty("expires_at")
            @Param(required = true, minLength = 1, maxLength = 64, description = "ISO-8601 UTC expiration timestamp.")
            String expiresAt) {
    }

    public record ClassificationStructuredOutput(
            @Param(required = true, constString = "classification", description = "Structured result discriminator.")
            String kind,
            @JsonProperty("classification_completed")
            @Param(required = true, constBoolean = Param.BooleanConst.TRUE, description = "Always true on succeeded classification.")
            boolean classificationCompleted,
            @JsonProperty("consistency_status")
            @Param(required = true, enumValues = {"consistent", "inconsistent", "unsupported", "unknown", "untested"},
                    description = "Ontology consistency status.")
            String consistencyStatus,
            @JsonProperty("unsatisfiable_status")
            @Param(required = true, enumValues = {"complete", "not_applicable", "unsupported", "unknown", "untested"},
                    description = "Unsatisfiable class enumeration status.")
            String unsatisfiableStatus,
            @JsonProperty("unsatisfiable_count")
            @Param(required = true, nullable = true, min = 0, max = 1_000_000, description = "Count of unsatisfiable classes when evaluated.")
            Integer unsatisfiableCount,
            @JsonProperty("capability_limited")
            @Param(required = true, description = "True when reasoner capability limits constrained evaluation.")
            boolean capabilityLimited,
            @JsonProperty("reasoner_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Evaluated reasoner profile digest.")
            String reasonerDigest,
            @JsonProperty("report_artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Artifact UUID holding the full classification report.")
            String reportArtifactId) {
    }

    public record ProjectQcStructuredOutput(
            @Param(required = true, constString = "project_qc", description = "Structured result discriminator.")
            String kind,
            @Param(required = true, enumValues = {"pass", "fail", "error"}, description = "Overall QC gate outcome.")
            String gate,
            @JsonProperty("stages_ran")
            @Param(required = true, min = 0, max = 64, description = "Count of QC stages executed.")
            int stagesRan,
            @JsonProperty("stages_skipped")
            @Param(required = true, min = 0, max = 64, description = "Count of QC stages skipped.")
            int stagesSkipped,
            @JsonProperty("finding_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total findings emitted across stages.")
            int findingCount,
            @JsonProperty("semantic_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Evaluated ontology semantic fingerprint.")
            String semanticFingerprint,
            @JsonProperty("report_artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Artifact UUID holding the full QC report.")
            String reportArtifactId) {
    }

    public record SemanticDiffStructuredOutput(
            @Param(required = true, constString = "semantic_diff", description = "Structured result discriminator.")
            String kind,
            @Param(required = true, description = "True when left and right ontologies are semantically identical.")
            boolean identical,
            @Param(required = true, enumValues = {"metadata_only", "non_breaking", "potentially_breaking"},
                    description = "Classified semantic compatibility level.")
            String compatibility,
            @JsonProperty("added_axioms")
            @Param(required = true, min = 0, max = Long.MAX_VALUE, description = "Count of added axioms.")
            long addedAxioms,
            @JsonProperty("removed_axioms")
            @Param(required = true, min = 0, max = Long.MAX_VALUE, description = "Count of removed axioms.")
            long removedAxioms,
            @JsonProperty("report_artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Artifact UUID holding the full diff report.")
            String reportArtifactId) {
    }

    public record MaterializationStructuredOutput(
            @Param(required = true, constString = "inference_materialization", description = "Structured result discriminator.")
            String kind,
            @JsonProperty("materialization_artifact_id")
            @Param(required = true, pattern = "^[A-Za-z0-9._-]{1,128}$", description = "Staged materialization artifact id for commit_materialization.")
            String materializationArtifactId,
            @JsonProperty("materialization_artifact_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Staged materialization artifact fingerprint.")
            String materializationArtifactFingerprint,
            @JsonProperty("materialization_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Materialized axiom set SHA-256 digest.")
            String materializationDigest,
            @JsonProperty("axiom_count")
            @Param(required = true, min = 0, max = 50_000, description = "Count of materialized inferred axioms.")
            int axiomCount,
            @JsonProperty("report_artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Artifact UUID holding the materialization report.")
            String reportArtifactId) {
    }

    public record ClassificationJobResultEnvelope(
            @Param(required = true, constString = "classification", description = "Result discriminator.")
            String discriminator,
            @Param(required = true, description = "Structured classification outcome.")
            ClassificationStructuredOutput structured,
            @Param(required = true, minItems = 0, maxItems = JobService.MAX_ARTIFACTS_PER_JOB, uniqueItems = true,
                    description = "Produced job artifacts.")
            List<JobArtifactOutput> artifacts,
            @JsonProperty("audit_incomplete")
            @Param(required = true, description = "True if audit recording did not fully complete.")
            boolean auditIncomplete) {
    }

    public record ProjectQcJobResultEnvelope(
            @Param(required = true, constString = "project_qc", description = "Result discriminator.")
            String discriminator,
            @Param(required = true, description = "Structured project QC outcome.")
            ProjectQcStructuredOutput structured,
            @Param(required = true, minItems = 0, maxItems = JobService.MAX_ARTIFACTS_PER_JOB, uniqueItems = true,
                    description = "Produced job artifacts.")
            List<JobArtifactOutput> artifacts,
            @JsonProperty("audit_incomplete")
            @Param(required = true, description = "True if audit recording did not fully complete.")
            boolean auditIncomplete) {
    }

    public record SemanticDiffJobResultEnvelope(
            @Param(required = true, constString = "semantic_diff", description = "Result discriminator.")
            String discriminator,
            @Param(required = true, description = "Structured semantic diff outcome.")
            SemanticDiffStructuredOutput structured,
            @Param(required = true, minItems = 0, maxItems = JobService.MAX_ARTIFACTS_PER_JOB, uniqueItems = true,
                    description = "Produced job artifacts.")
            List<JobArtifactOutput> artifacts,
            @JsonProperty("audit_incomplete")
            @Param(required = true, description = "True if audit recording did not fully complete.")
            boolean auditIncomplete) {
    }

    public record MaterializationJobResultEnvelope(
            @Param(required = true, constString = "inference_materialization", description = "Result discriminator.")
            String discriminator,
            @Param(required = true, description = "Structured materialization outcome.")
            MaterializationStructuredOutput structured,
            @Param(required = true, minItems = 0, maxItems = JobService.MAX_ARTIFACTS_PER_JOB, uniqueItems = true,
                    description = "Produced job artifacts.")
            List<JobArtifactOutput> artifacts,
            @JsonProperty("audit_incomplete")
            @Param(required = true, description = "True if audit recording did not fully complete.")
            boolean auditIncomplete) {
    }

    public record JobErrorOutput(
            @Param(required = true, pattern = "^[a-z][a-z0-9_]{0,63}$", description = "Machine-readable job error code.")
            String code,
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Human-readable error message.")
            String message,
            @Param(required = true, description = "True when retrying the job may succeed.")
            boolean retryable,
            @Param(required = true, maxProperties = 32, jsonDepth = 2, description = "Bounded structured error details.")
            Map<String, Object> details) {
    }

    @SchemaCustomizer.Use(JobDescriptorInvariantCustomizer.class)
    public record JobDescriptorOutput(
            @JsonProperty("job_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Unique job UUID.")
            String jobId,
            @JsonProperty("workspace_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Owning workspace session UUID.")
            String workspaceId,
            @JsonProperty("owner_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 owner fingerprint.")
            String ownerFingerprint,
            @JsonProperty("principal_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 principal fingerprint.")
            String principalFingerprint,
            @JsonProperty("client_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 client fingerprint.")
            String clientFingerprint,
            @JsonProperty("grant_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 grant fingerprint.")
            String grantFingerprint,
            @Param(required = true, description = "Background job type.")
            JobType type,
            @Param(required = true,
                    enumValues = {"queued", "running", "cancel_pending", "succeeded", "failed", "cancelled"},
                    description = "Current monotonic job lifecycle state.")
            String state,
            @JsonProperty("created_at")
            @Param(required = true, minLength = 1, maxLength = 64, description = "ISO-8601 UTC creation timestamp.")
            String createdAt,
            @JsonProperty("started_at")
            @Param(required = true, nullable = true, minLength = 1, maxLength = 64, description = "ISO-8601 UTC start timestamp, or null while queued.")
            String startedAt,
            @JsonProperty("completed_at")
            @Param(required = true, nullable = true, minLength = 1, maxLength = 64, description = "ISO-8601 UTC completion timestamp, or null while active.")
            String completedAt,
            @JsonProperty("base_revision")
            @Param(required = true, description = "Workspace model revision captured when the job was admitted.")
            MaterializationToolApi.ModelRevisionOutput baseRevision,
            @JsonProperty("policy_digest")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Effective project policy digest.")
            String policyDigest,
            @Param(required = true, pattern = "^[a-z][a-z0-9_]{0,63}$", description = "Current execution phase token.")
            String phase,
            @JsonProperty("progress_message")
            @Param(required = true, minLength = 1, maxLength = JobService.MAX_PROGRESS_BYTES, description = "Latest bounded progress message.")
            String progressMessage,
            @JsonProperty("progress_sequence")
            @Param(required = true, min = 0, max = Long.MAX_VALUE, description = "Monotonic progress update counter.")
            long progressSequence,
            @JsonProperty("cancellation_requested")
            @Param(required = true, description = "True if cancellation was requested.")
            boolean cancellationRequested,
            @JsonProperty("cancellation_effective")
            @Param(required = true, description = "True if cancellation transitioned the job to cancelled.")
            boolean cancellationEffective,
            @JsonProperty("commit_started")
            @Param(required = true, description = "True once publication/commit phase started.")
            boolean commitStarted,
            @JsonProperty("idempotency_key")
            @Param(required = true, minLength = 1, maxLength = 128, description = "Caller idempotency key.")
            String idempotencyKey,
            @JsonProperty("required_capabilities")
            @Param(required = true, minItems = 1, maxItems = 16, uniqueItems = true, description = "Capabilities required to start and inspect this job.")
            @Items(pattern = "^[a-z][a-z0-9_.-]{0,63}:[a-z][a-z0-9_.:-]{0,127}$")
            List<String> requiredCapabilities,
            @JsonProperty("input_identity")
            @Param(required = true, description = "Complete captured input identity bound to this job.")
            JobInputIdentityOutput inputIdentity,
            @JsonProperty("result_discriminator")
            @Param(required = true, description = "Expected result discriminator matching type.")
            JobType resultDiscriminator,
            @Param(required = true, nullable = true,
                    description = "Terminal typed result envelope when state='succeeded', else null.")
            @SchemaCustomizer.Use(JobResultOneOfCustomizer.class)
            Map<String, Object> result,
            @Param(required = true, nullable = true,
                    description = "Structured error details when state='failed', else null.")
            JobErrorOutput error) {
    }

    public record StartJobOutput(
            @Param(required = true, description = "Admitted or reused job descriptor.")
            JobDescriptorOutput job,
            @Param(required = true, description = "True when an existing job matched the idempotency_key and inputs.")
            boolean reused) {
    }

    public record GetJobOutput(
            @Param(required = true, description = "Immutable owner-scoped job descriptor.")
            JobDescriptorOutput job) {
    }

    public record CancelJobOutput(
            @Param(required = true, description = "Updated job descriptor after cancellation request.")
            JobDescriptorOutput job,
            @Param(required = true,
                    enumValues = {"cancelled", "cancel_requested", "already_terminal", "commit_in_progress"},
                    description = "Monotonic cancellation request outcome.")
            String outcome) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ListJobsOutput(
            @Param(required = true, minItems = 0, maxItems = 100, description = "Owner jobs ordered newest-first.")
            List<JobDescriptorOutput> jobs,
            @JsonProperty("next_cursor")
            @Param(minLength = 1, maxLength = 512, description = "Opaque pagination cursor for fetching the next page.")
            String nextCursor) {
    }

    public record ExportJobArtifactOutput(
            @Param(required = true, constBoolean = Param.BooleanConst.TRUE, description = "Always true on successful export.")
            boolean exported,
            @JsonProperty("job_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Owning job UUID.")
            String jobId,
            @JsonProperty("artifact_id")
            @Param(required = true, pattern = UUID_PATTERN, description = "Exported artifact UUID.")
            String artifactId,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Published project-confined file path.")
            String path,
            @Param(required = true, pattern = SHA256_PATTERN, description = "Verified SHA-256 digest of the published file.")
            String sha256,
            @Param(required = true, min = 0, max = JobService.MAX_ARTIFACT_BYTES, description = "Published file byte size.")
            long bytes,
            @Param(required = true, description = "True when an existing destination file was atomically replaced.")
            boolean overwritten,
            @JsonProperty("backup_path")
            @Param(required = true, nullable = true, minLength = 1, maxLength = 4096, description = "Backup path of overwritten target, or null.")
            String backupPath,
            @JsonProperty("interactive_write_confirmation")
            @Param(required = true, description = "True when interactive user write confirmation was enabled.")
            boolean interactiveWriteConfirmation) {
    }

    // ---- Cross-field Schema Customizers ----

    public static final class StartJobDiscriminatorCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> schema = new LinkedHashMap<>(generated);
            Map<String, Map<String, Object>> requests = new LinkedHashMap<>();
            requests.put("classification", RecordSchemaGenerator.objectSchema(ClassificationJobRequest.class));
            requests.put("project_qc", RecordSchemaGenerator.objectSchema(ProjectQcJobRequest.class));
            requests.put("semantic_diff", RecordSchemaGenerator.objectSchema(SemanticDiffJobRequest.class));
            requests.put("inference_materialization", RecordSchemaGenerator.objectSchema(MaterializationJobRequest.class));
            schema.put("oneOf", requests.entrySet().stream()
                    .map(entry -> constraint(Map.of(
                            "type", Map.of("type", "string", "const", entry.getKey()),
                            "request", entry.getValue()), List.of("type", "request")))
                    .toList());
            return ImmutableJson.map(schema);
        }
    }

    public static final class JobResultOneOfCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return ImmutableJson.map(Map.of("oneOf", List.of(
                    RecordSchemaGenerator.objectSchema(ClassificationJobResultEnvelope.class),
                    RecordSchemaGenerator.objectSchema(ProjectQcJobResultEnvelope.class),
                    RecordSchemaGenerator.objectSchema(SemanticDiffJobResultEnvelope.class),
                    RecordSchemaGenerator.objectSchema(MaterializationJobResultEnvelope.class))));
        }
    }

    public static final class JobDescriptorInvariantCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> schema = new LinkedHashMap<>(generated);
            schema.put("allOf", List.of(
                    Map.of("oneOf", stateVariants()),
                    Map.of("oneOf", typeVariants())));
            return ImmutableJson.map(schema);
        }

        private static List<Map<String, Object>> typeVariants() {
            return List.of(
                    typeVariant("classification"),
                    typeVariant("project_qc"),
                    typeVariant("semantic_diff"),
                    typeVariant("inference_materialization"));
        }

        private static Map<String, Object> typeVariant(String type) {
            Map<String, Object> matchedResult = constraint(Map.of(
                    "discriminator", Map.of("type", "string", "const", type)),
                    List.of("discriminator"));
            return constraint(Map.of(
                    "type", Map.of("type", "string", "const", type),
                    "result_discriminator", Map.of("type", "string", "const", type),
                    "result", Map.of("anyOf", List.of(matchedResult, Map.of("type", "null")))),
                    List.of("type", "result_discriminator", "result"));
        }

        private static List<Map<String, Object>> stateVariants() {
            Map<String, Object> nullValue = Map.of("type", "null");
            Map<String, Object> nonNullValue = Map.of("not", nullValue);
            Map<String, Object> falseValue = Map.of("type", "boolean", "const", false);
            Map<String, Object> trueValue = Map.of("type", "boolean", "const", true);
            Map<String, Object> ts = Map.of("type", "string", "minLength", 1, "maxLength", 64);
            Map<String, Object> nullableTs = Map.of("anyOf", List.of(ts, nullValue));
            return List.of(
                    stateVariant("queued", nullValue, nullValue, nullValue, nullValue,
                            falseValue, falseValue, falseValue),
                    stateVariant("running", ts, nullValue, nullValue, nullValue,
                            falseValue, falseValue, Map.of("type", "boolean")),
                    stateVariant("cancel_pending", ts, nullValue, nullValue, nullValue,
                            trueValue, falseValue, falseValue),
                    stateVariant("succeeded", ts, ts, nonNullValue, nullValue,
                            falseValue, falseValue, Map.of("type", "boolean")),
                    stateVariant("failed", nullableTs, ts, nullValue, nonNullValue,
                            falseValue, falseValue, Map.of("type", "boolean")),
                    stateVariant("cancelled", nullableTs, ts, nullValue, nullValue,
                            trueValue, trueValue, falseValue));
        }

        private static Map<String, Object> stateVariant(String state,
                Map<String, Object> started, Map<String, Object> completed,
                Map<String, Object> result, Map<String, Object> error,
                Map<String, Object> cancellationRequested,
                Map<String, Object> cancellationEffective,
                Map<String, Object> commitStarted) {
            return constraint(Map.of(
                    "state", Map.of("type", "string", "const", state),
                    "started_at", started,
                    "completed_at", completed,
                    "result", result,
                    "error", error,
                    "cancellation_requested", cancellationRequested,
                    "cancellation_effective", cancellationEffective,
                    "commit_started", commitStarted),
                    List.of("state", "started_at", "completed_at", "result", "error",
                            "cancellation_requested", "cancellation_effective", "commit_started"));
        }
    }

    private static Map<String, Object> constraint(
            Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        if (!properties.isEmpty()) schema.put("properties", new LinkedHashMap<>(properties));
        if (!required.isEmpty()) schema.put("required", List.copyOf(required));
        return ImmutableJson.map(schema);
    }

    private static CallToolResult start(ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> arguments) {
        requireKeys(arguments, Set.of("type", "idempotency_key", "request"));
        JobType type;
        try {
            type = JobType.fromId(Tools.reqString(arguments, "type"));
        } catch (IllegalArgumentException invalid) {
            throw prevented("unknown_job_type", "Unknown asynchronous job type.", false);
        }
        Map<String, Object> request = object(arguments.get("request"), "request");
        AuthenticatedPrincipal principal = principal(exchange);
        Set<String> required = required(type);
        requireAuthorized(principal, required);
        String idempotencyKey = Tools.reqString(arguments, "idempotency_key");
        JobOwner owner = owner(context, principal);
        DirectAccessPolicy.Rules access = DirectAccessPolicy.resolve(
                context, exchange, Tools.optString(request, "policy_path"));
        try (JobAdmission admission = call(() -> context.reserveJob(
                access.policy(), owner, type, idempotencyKey))) {
            CapturedOperation operation = switch (type) {
                case CLASSIFICATION -> captureClassification(
                        context, principal, request, access);
                case PROJECT_QC -> captureProjectQc(
                        context, principal, request, access);
                case SEMANTIC_DIFF -> captureSemanticDiff(
                        context, principal, request, access);
                case INFERENCE_MATERIALIZATION -> captureMaterialization(
                        context, exchange, principal, request, access);
            };
            JobSubmission submission = new JobSubmission(
                    owner, type, idempotencyKey,
                    operation.identity(), required, operation.cancellationProven(),
                    operation.publicationGuard(), operation.task());
            JobStartResult started = call(() -> context.startJob(submission, admission));
            return Tools.ok(Map.of(
                    "job", jsonMap(started.job()), "reused", started.reused()));
        }
    }

    private static CapturedOperation captureClassification(ToolContext context,
            AuthenticatedPrincipal principal, Map<String, Object> request,
            DirectAccessPolicy.Rules access) {
        requireKeys(request, Set.of("limit", "policy_path"));
        int limit = Tools.optInt(request, "limit", 100);
        if (limit < 0 || limit > 10_000) {
            throw prevented("invalid_request",
                    "classification limit must be between 0 and 10000.", false);
        }
        ProjectCoordinates project = project(access.policy());
        ClassificationCapture captured = context.access().compute(manager -> {
            OWLOntology active = manager.getActiveOntology();
            requireSnapshotBound(active);
            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(
                    manager.getOWLReasonerManager());
            if (spec == null) {
                throw prevented("job_reasoner_required",
                        "Select a reasoner before starting classification.", false);
            }
            ModelRevision revision = context.revisions().current(
                    manager, project.policy().digest()).revision();
            String closure = WorkspaceFingerprints.closure(active.getImportsClosure());
            OWLOntology snapshot = RdfQueryService.buildSnapshotOntology(
                    OwlManagers.create(), active.getOntologyID(),
                    active.getImportsClosure());
            return new ClassificationCapture(revision, closure, spec, snapshot);
        });
        try (CaptureOwner captures = new CaptureOwner()
                .add(() -> cleanup(captured.snapshot()))) {
            boolean cancellation = context.reasonerCancellation().proven(captured.spec());
            if (!cancellation) {
                throw prevented("job_reasoner_not_cancellable",
                        "The exact reasoner profile has not proven bounded cancellation.",
                        false);
            }
            ReasonerCapabilityReport capabilities = REASONER_PROFILES.report(
                    captured.spec().capabilityIdentity());
            if (capabilities.owlStatus("class_hierarchy") != CapabilityStatus.SUPPORTED) {
                throw prevented("job_classification_not_supported",
                        "The exact reasoner profile does not support class-hierarchy classification.",
                        false);
            }
            String reasonerDigest = captured.spec().capabilityIdentity().profileKey();
            JobInputIdentity identity = identity(project, captured.revision(),
                    captured.closureFingerprint(), reasonerDigest, request, List.of());
            JobPreCommitGuard guard = guard(context, principal, project, identity,
                    reasonerDigest, null);
            ReasonerCancellationController reasonerCancellation =
                    new ReasonerCancellationController();
            JobTask task = captures.transfer(execution -> {
                execution.progress("classifying",
                        "Classifying the captured ontology snapshot.");
                OWLReasoner reasoner = null;
                try {
                    execution.checkCancelled();
                    reasoner = captured.spec().create(captured.snapshot());
                    if (!reasonerCancellation.register(reasoner)) {
                        execution.checkCancelled();
                    }
                reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);
                CapabilityStatus consistencyCapability =
                        capabilities.owlStatus("consistency");
                CapabilityStatus satisfiabilityCapability =
                        capabilities.owlStatus("satisfiability");
                String consistencyStatus = consistencyCapability.value();
                String unsatisfiableStatus = satisfiabilityCapability.value();
                Integer unsatisfiableCount = null;
                List<String> unsatisfiable = List.of();
                if (consistencyCapability == CapabilityStatus.SUPPORTED) {
                    boolean consistent = reasoner.isConsistent();
                    consistencyStatus = consistent ? "consistent" : "inconsistent";
                    if (!consistent) {
                        unsatisfiableStatus = "not_applicable";
                    } else if (satisfiabilityCapability == CapabilityStatus.SUPPORTED) {
                        unsatisfiable = reasoner.getUnsatisfiableClasses()
                                .getEntitiesMinusBottom().stream()
                                .map(value -> value.getIRI().toString()).sorted().toList();
                        unsatisfiableCount = unsatisfiable.size();
                        unsatisfiableStatus = "complete";
                    }
                }
                boolean capabilityLimited = !"consistent".equals(consistencyStatus)
                        && !"inconsistent".equals(consistencyStatus)
                        || !"complete".equals(unsatisfiableStatus)
                                && !"not_applicable".equals(unsatisfiableStatus);
                execution.checkCancelled();
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("kind", "classification");
                report.put("classification_completed", true);
                report.put("consistency_status", consistencyStatus);
                report.put("unsatisfiable_status", unsatisfiableStatus);
                report.put("unsatisfiable_count", unsatisfiableCount);
                report.put("unsatisfiable_classes",
                        unsatisfiable.stream().limit(limit).toList());
                report.put("unsatisfiable_truncated", unsatisfiable.size() > limit);
                report.put("capability_limited", capabilityLimited);
                report.put("reasoner", captured.spec().capabilityIdentity().toMap());
                JobArtifact.Reference artifact = execution.stageArtifact(
                        "application/json", jsonBytes(report));
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("kind", "classification");
                summary.put("classification_completed", true);
                summary.put("consistency_status", consistencyStatus);
                summary.put("unsatisfiable_status", unsatisfiableStatus);
                summary.put("unsatisfiable_count", unsatisfiableCount);
                summary.put("capability_limited", capabilityLimited);
                summary.put("reasoner_digest", reasonerDigest);
                summary.put("report_artifact_id", artifact.artifactId());
                return new JobTaskOutput(
                        JobResultType.CLASSIFICATION, summary, false);
                } finally {
                    reasonerCancellation.release(reasoner);
                    reasonerCancellation.awaitStoppedUninterruptibly(
                            Duration.ofSeconds(5));
                }
            }, reasonerCancellation::requestCancellation);
            return new CapturedOperation(identity, true, guard, task);
        }
    }

    private static CapturedOperation captureProjectQc(ToolContext context,
            AuthenticatedPrincipal principal, Map<String, Object> request,
            DirectAccessPolicy.Rules access) {
        requireKeys(request, Set.of("limit", "policy_path"));
        String policyPath = Tools.optString(request, "policy_path");
        Map<String, Object> authorized = access.authorizedPolicyArguments(request);
        ProjectQcTools.CapturedJob captured =
                ProjectQcTools.captureJob(context, authorized, access);
        try (CaptureOwner captures = new CaptureOwner()
                .add(() -> ProjectQcTools.discardJob(captured))) {
            ProjectPolicy policy = captured.policy();
            ProjectCoordinates currentProject = project(policy);
            if (!captured.preflightAssetDigest().equals(
                    currentProject.preflightAssetDigest())) {
                throw prevented("job_input_changed",
                        "Project policy assets changed after project-QC capture.", true);
            }
            ProjectCoordinates project = new ProjectCoordinates(
                    policy,
                    currentProject.mappingRevision(),
                    captured.preflightAssetDigest());
            QcSuiteTools.CapturedExecution qc = captured.captured();
            ModelRevision revision = qc.modelRevision();
            IsolatedReasonerSpec spec = qc.reasonerSpec();
            String reasonerDigest = spec == null
                    ? null : spec.capabilityIdentity().profileKey();
            boolean cancellation = spec == null || !qc.reasoningRequired()
                    || context.reasonerCancellation().proven(spec);
            if (!cancellation) {
                throw prevented("job_reasoner_not_cancellable",
                        "The exact project-QC reasoner profile has not proven bounded cancellation.",
                        false);
            }
            JobInputIdentity identity = identity(project, revision,
                    qc.closureFingerprint(), reasonerDigest, authorized, List.of());
            JobPreCommitGuard guard = guard(context, principal, project, identity,
                    reasonerDigest, null);
            JobTask task = captures.transfer(execution -> {
                execution.progress("project_qc",
                        "Running project QC over the captured snapshot.");
                execution.checkCancelled();
                Map<String, Object> report;
                try {
                    report = ProjectQcTools.runJob(captured);
                } catch (ToolArgException failure) {
                    throw jobFailure(failure);
                }
                execution.checkCancelled();
                JobArtifact.Reference artifact = execution.stageArtifact(
                        "application/json", jsonBytes(report));
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("kind", "project_qc");
                summary.put("gate", enumValue(report.get("gate"),
                        Set.of("pass", "fail", "error"), "error"));
                summary.put("stages_ran", number(report.get("stages_ran")));
                summary.put("stages_skipped", number(report.get("stages_skipped")));
                summary.put("finding_count",
                        report.get("findings") instanceof List<?> findings
                                ? findings.size() : 0);
                summary.put("semantic_fingerprint",
                        String.valueOf(report.getOrDefault(
                                "semantic_fingerprint", revision.semanticFingerprint())));
                summary.put("report_artifact_id", artifact.artifactId());
                return new JobTaskOutput(JobResultType.PROJECT_QC, summary, false);
            }, () -> { });
            return new CapturedOperation(identity, true, guard, task);
        }
    }

    private static CapturedOperation captureSemanticDiff(ToolContext context,
            AuthenticatedPrincipal principal, Map<String, Object> request,
            DirectAccessPolicy.Rules baseAccess) {
        requireKeys(request, Set.of(
                "right_document", "limit", "policy_path", "network", "include_imports"));
        if (Tools.optBool(request, "include_imports", false)) {
            throw prevented("job_semantic_diff_scope_unsupported",
                    "The 0.8 asynchronous semantic diff captures one secondary root document; "
                            + "use synchronous semantic_diff for import-closure comparison.", false);
        }
        int limit = Tools.optInt(request, "limit", 50);
        if (limit < 0 || limit > 10_000) {
            throw prevented("invalid_request",
                    "semantic-diff limit must be between 0 and 10000.", false);
        }
        String rightDocument = Tools.reqString(request, "right_document");
        String network = Tools.optString(request, "network");
        if (network != null && !"deny".equals(network)) {
            throw prevented("job_semantic_diff_network_unsupported",
                    "Asynchronous semantic diff requires network=deny.", false);
        }
        DirectAccessPolicy.Rules access = baseAccess.withRequestNetwork(
                network);
        DirectAccessPolicy.Source source = access.authorizeSource(rightDocument);
        if (source.network()) {
            throw prevented("job_semantic_diff_network_unsupported",
                    "Asynchronous semantic diff requires a project-confined local secondary "
                            + "document captured once; use synchronous semantic_diff for network input.",
                    false);
        }
        Path rightPath = Path.of(source.value()).toAbsolutePath().normalize();
        ProjectCoordinates project = project(access.policy());
        byte[] rightBytes = readBounded(
                project.policy().projectRoot(), rightPath);
        String rightDigest = JobHashes.digest(rightBytes);
        String provenanceDigest = JobHashes.digest(rightPath.toString());
        List<String> unresolved = new ArrayList<>();
        try (CaptureOwner captures = new CaptureOwner()) {
            OWLOntology right = DiffTools.loadRootDocument(
                    rightBytes, rightPath, unresolved);
            captures.add(() -> cleanup(right));
            SemanticCapture captured = context.access().compute(manager -> {
                OWLOntology active = manager.getActiveOntology();
                requireSnapshotBound(active);
                ModelRevision revision = context.revisions().current(
                        manager, project.policy().digest()).revision();
                String closure = WorkspaceFingerprints.closure(active.getImportsClosure());
                OWLOntology left = RdfQueryService.buildSnapshotOntology(
                        OwlManagers.create(), active.getOntologyID(),
                        Set.of(active));
                return new SemanticCapture(revision, closure, left, right, unresolved);
            });
            captures.add(() -> cleanup(captured.left()));
            List<JobInputIdentity.SecondaryInput> secondary = List.of(
                    new JobInputIdentity.SecondaryInput(
                            "right_document", rightDigest, provenanceDigest));
            JobInputIdentity identity = identity(project, captured.revision(),
                    captured.closureFingerprint(), null, request, secondary);
            JobPreCommitGuard guard = guard(context, principal, project, identity,
                    null, new SecondaryPath(rightPath, provenanceDigest));
            JobTask task = captures.transfer(execution -> {
                execution.progress("semantic_diff",
                        "Comparing the captured ontology documents.");
                execution.checkCancelled();
                Map<String, Object> report = SemanticDiffService.diff(
                        captured.left(), captured.right(), false, limit,
                        captured.unresolvedImports());
                execution.checkCancelled();
                JobArtifact.Reference artifact = execution.stageArtifact(
                        "application/json", jsonBytes(report));
                Map<?, ?> asserted = report.get("asserted_axioms") instanceof Map<?, ?> map
                        ? map : Map.of();
                Map<?, ?> added = asserted.get("added") instanceof Map<?, ?> map
                        ? map : Map.of();
                Map<?, ?> removed = asserted.get("removed") instanceof Map<?, ?> map
                        ? map : Map.of();
                Map<?, ?> compatibility = report.get("compatibility") instanceof Map<?, ?> map
                        ? map : Map.of();
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("kind", "semantic_diff");
                summary.put("identical", Boolean.TRUE.equals(report.get("identical")));
                summary.put("compatibility", enumValue(
                        compatibility.get("classification"),
                        Set.of("metadata_only", "non_breaking", "potentially_breaking"),
                        "potentially_breaking"));
                summary.put("added_axioms", number(added.get("count")));
                summary.put("removed_axioms", number(removed.get("count")));
                summary.put("report_artifact_id", artifact.artifactId());
                return new JobTaskOutput(JobResultType.SEMANTIC_DIFF, summary, false);
            }, () -> { });
            return new CapturedOperation(identity, true, guard, task);
        }
    }

    private static CapturedOperation captureMaterialization(ToolContext context,
            McpSyncServerExchange exchange, AuthenticatedPrincipal principal,
            Map<String, Object> request, DirectAccessPolicy.Rules access) {
        requireKeys(request, Set.of(
                "categories", "destination", "provenance", "limits", "policy_path"));
        MaterializationTools.CapturedJob captured =
                MaterializationTools.captureJob(context, exchange, request, access);
        try (CaptureOwner captures = new CaptureOwner()
                .add(() -> MaterializationTools.discardJob(captured))) {
            MaterializationInputIdentity materialization = captured.inputIdentity();
            JobInputIdentity identity = new JobInputIdentity(
                    materialization.modelRevision(),
                    materialization.closureFingerprint(),
                    materialization.mappingRevision(),
                    materialization.policyDigest(),
                    materialization.policyAssetDigest(),
                    materialization.reasonerIdentity().profileKey(),
                    requestDigest(request), List.of());
            ProjectCoordinates project = project(captured.policy());
            boolean cancellation = context.reasonerCancellation()
                    .proven(captured.reasonerSpec());
            if (!cancellation) {
                throw prevented("job_reasoner_not_cancellable",
                        "The exact materialization reasoner profile has not proven bounded cancellation.",
                        false);
            }
            JobPreCommitGuard guard = guard(context, principal, project, identity,
                    materialization.reasonerIdentity().profileKey(), null);
            JobTask task = captures.transfer(execution -> {
                execution.progress("materializing",
                        "Enumerating inferences over the captured ontology snapshot.");
                try {
                    execution.checkCancelled();
                    MaterializationArtifact artifact =
                            MaterializationTools.runJob(context, captured);
                    execution.checkCancelled();
                    Map<String, Object> report = artifact.report();
                    JobArtifact.Reference reportArtifact = execution.stageArtifact(
                            "application/json", jsonBytes(report));
                    Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("kind", "inference_materialization");
                    summary.put("materialization_artifact_id", artifact.artifactId());
                    summary.put("materialization_artifact_fingerprint",
                            artifact.artifactFingerprint());
                    summary.put("materialization_digest", artifact.materializationDigest());
                    summary.put("axiom_count", artifact.axioms().size());
                    summary.put("report_artifact_id", reportArtifact.artifactId());
                    JobTaskOutput prepared = new JobTaskOutput(
                            JobResultType.INFERENCE_MATERIALIZATION, summary, false);
                    return execution.withCommitPermit(
                            prepared, guard, () -> {
                                MaterializationTools.publishJobArtifact(
                                        context, captured, artifact);
                                return prepared;
                            });
                } catch (MaterializationException failure) {
                    throw new JobException(failure.code(), failure.getMessage(),
                            failure.details(), failure.retryable());
                } catch (ToolArgException failure) {
                    throw jobFailure(failure);
                }
            }, () -> { });
            return new CapturedOperation(identity, true, guard, task);
        }
    }


    private static JobPreCommitGuard guard(ToolContext context,
            AuthenticatedPrincipal principal, ProjectCoordinates project,
            JobInputIdentity expected, String reasonerDigest, SecondaryPath secondary) {
        return () -> {
            PrincipalExecutionGate.Lease lease;
            try {
                lease = context.executions().acquire(principal);
            } catch (ToolArgException revoked) {
                throw jobFailure(revoked);
            }
            try {
                ProjectCoordinates current = project(
                        context, project.policy().path() == null
                                ? null : project.policy().path().toString());
                VerificationCapture live = context.access().compute(manager -> {
                    ModelRevision revision = context.revisions().current(
                            manager,
                            current.policy().digest()).revision();
                    String closure = WorkspaceFingerprints.closure(
                            manager.getActiveOntology().getImportsClosure());
                    String currentReasoner = null;
                    if (reasonerDigest != null) {
                        IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(
                                manager.getOWLReasonerManager());
                        currentReasoner = spec == null
                                ? null : spec.capabilityIdentity().profileKey();
                    }
                    return new VerificationCapture(revision, closure, currentReasoner);
                });
                List<JobInputIdentity.SecondaryInput> inputs = List.of();
                if (secondary != null) {
                    byte[] bytes = readBounded(
                            current.policy().projectRoot(), secondary.path());
                    inputs = List.of(new JobInputIdentity.SecondaryInput(
                            "right_document", JobHashes.digest(bytes),
                            secondary.provenanceDigest()));
                }
                JobInputIdentity actual = identity(current, live.revision(),
                        live.closureFingerprint(), live.reasonerDigest(),
                        inputs, expected.normalizedRequestDigest());
                if (!expected.identityDigest().equals(actual.identityDigest())) {
                    throw new JobException("job_input_changed",
                            "Ontology, policy, mapping, reasoner, or secondary input changed "
                                    + "before result publication.",
                            Map.of("effects_prevented", true), true);
                }
                return lease::close;
            } catch (RuntimeException | Error failure) {
                lease.close();
                throw failure;
            }
        };
    }

    private static ProjectCoordinates project(ToolContext context, String policyPath) {
        RevisionTools.PolicyState state =
                RevisionTools.resolvePolicy(context, policyPath);
        if (state.error() != null) {
            throw prevented("job_policy_unavailable",
                    "The project policy could not be resolved.", true);
        }
        return project(state.policy());
    }

    private static ProjectCoordinates project(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid()
                || policy.digest() == null || policy.projectRoot() == null) {
            throw prevented("job_policy_required",
                    "A valid discovered project policy is required for asynchronous jobs.",
                    false);
        }
        return new ProjectCoordinates(policy,
                MaterializationTools.mappingRevision(policy),
                RevisionTools.preflightDigest(policy));
    }

    private static JobInputIdentity identity(ProjectCoordinates project,
            ModelRevision revision, String closure, String reasonerDigest,
            Map<String, Object> request,
            List<JobInputIdentity.SecondaryInput> secondaryInputs) {
        return identity(project, revision, closure, reasonerDigest,
                secondaryInputs, requestDigest(request));
    }

    private static JobInputIdentity identity(ProjectCoordinates project,
            ModelRevision revision, String closure, String reasonerDigest,
            List<JobInputIdentity.SecondaryInput> secondaryInputs,
            String normalizedRequestDigest) {
        return new JobInputIdentity(revision, closure,
                project.mappingRevision(),
                project.policy().digest(), project.preflightAssetDigest(),
                reasonerDigest, normalizedRequestDigest, secondaryInputs);
    }

    private static String requestDigest(Map<String, Object> request) {
        return JobHashes.digest(jsonBytes(canonicalJson(
                request == null ? Map.of() : request)));
    }

    private static Object canonicalJson(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new java.util.TreeMap<>();
            map.forEach((key, nested) -> {
                if (!(key instanceof String text)) {
                    throw prevented("invalid_request",
                            "Job request object keys must be strings.", false);
                }
                sorted.put(text, canonicalJson(nested));
            });
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(JobTools::canonicalJson).toList();
        }
        return value;
    }

    private static Set<String> required(JobType type) {
        return switch (type) {
            case CLASSIFICATION -> Set.of(
                    Capability.ONTOLOGY_READ.value(),
                    Capability.FILESYSTEM_PROJECT_READ.value());
            case PROJECT_QC, SEMANTIC_DIFF, INFERENCE_MATERIALIZATION -> Set.of(
                    Capability.ONTOLOGY_READ.value(),
                    Capability.FILESYSTEM_PROJECT_READ.value());
        };
    }

    private static void requireAuthorized(
            AuthenticatedPrincipal principal, Set<String> required) {
        List<String> missing = CapabilityAuthorizer.missing(
                principal == null ? null : principal.capabilities(), required);
        if (!missing.isEmpty()) {
            throw new ToolArgException("authorization_denied",
                    "Authorization denied for asynchronous job; missing capabilities: "
                            + String.join(", ", missing) + ".",
                    Map.of("missing_capabilities", missing,
                            "effects_prevented", true), false);
        }
    }

    private static JobOwner owner(
            ToolContext context, AuthenticatedPrincipal principal) {
        AuthenticatedPrincipal effective = principal == null
                ? AuthenticatedPrincipal.staticAdmin() : principal;
        return new JobOwner(context.revisions().workspaceId(),
                JobHashes.digest(effective.type(), effective.clientId()),
                JobHashes.digest(effective.clientId()),
                JobHashes.digest(effective.grantId()));
    }

    private static AuthenticatedPrincipal principal(McpSyncServerExchange exchange) {
        if (exchange == null) return AuthenticatedPrincipal.staticAdmin();
        Object value = exchange.transportContext() == null ? null
                : exchange.transportContext().get(AuthenticatedPrincipal.CONTEXT_KEY);
        return value instanceof AuthenticatedPrincipal principal ? principal : null;
    }

    private static byte[] readBounded(Path projectRoot, Path path) {
        try {
            return SecureProjectFileReader.capture(
                    projectRoot, path, MAX_SECONDARY_BYTES).bytes();
        } catch (ToolArgException known) {
            throw known;
        } catch (IOException failure) {
            throw prevented("job_secondary_input_invalid",
                    "The semantic-diff secondary input could not be captured as a stable, "
                            + "bounded project file.", true);
        }
    }

    private static void requireSnapshotBound(OWLOntology active) {
        long axioms = active.getImportsClosure().stream()
                .mapToLong(OWLOntology::getAxiomCount).sum();
        if (axioms > MAX_SNAPSHOT_AXIOMS) {
            throw prevented("job_snapshot_too_large",
                    "The ontology imports closure exceeds the live asynchronous snapshot bound.",
                    false);
        }
    }

    /** Exception-safe owner that transfers detached captures into exactly one retained task. */
    private static final class CaptureOwner implements AutoCloseable {
        private final List<Runnable> cleanup = new ArrayList<>();
        private final java.util.concurrent.atomic.AtomicBoolean released =
                new java.util.concurrent.atomic.AtomicBoolean();
        private boolean transferred;

        CaptureOwner add(Runnable action) {
            if (transferred) {
                throw new IllegalStateException("capture ownership was already transferred");
            }
            cleanup.add(Objects.requireNonNull(action, "action"));
            return this;
        }

        JobTask transfer(JobTask delegate, Runnable cancellation) {
            Objects.requireNonNull(delegate, "delegate");
            Objects.requireNonNull(cancellation, "cancellation");
            if (transferred) {
                throw new IllegalStateException("capture ownership was already transferred");
            }
            transferred = true;
            return new JobTask() {
                private final java.util.concurrent.atomic.AtomicBoolean claimed =
                        new java.util.concurrent.atomic.AtomicBoolean();

                @Override
                public JobTaskOutput execute(
                        io.github.hakjuoh.protege_mcp.jobs.JobExecution execution)
                        throws Exception {
                    if (!claimed.compareAndSet(false, true)) {
                        throw new IllegalStateException(
                                "job task capture was already consumed");
                    }
                    try {
                        return delegate.execute(execution);
                    } finally {
                        release();
                    }
                }

                @Override
                public void requestCancellation() {
                    cancellation.run();
                }

                @Override
                public void discard() {
                    if (claimed.compareAndSet(false, true)) release();
                }
            };
        }

        private void release() {
            if (!released.compareAndSet(false, true)) return;
            for (int index = cleanup.size() - 1; index >= 0; index--) {
                try {
                    cleanup.get(index).run();
                } catch (RuntimeException | LinkageError ignored) {
                    // Every remaining capture must still receive its cleanup attempt.
                }
            }
        }

        @Override
        public void close() {
            if (!transferred) release();
        }
    }

    private static void cleanup(OWLOntology ontology) {
        if (ontology == null) return;
        OWLOntologyManager manager = ontology.getOWLOntologyManager();
        for (OWLOntology loaded : new ArrayList<>(manager.getOntologies())) {
            manager.removeOntology(loaded);
        }
    }

    private static byte[] jsonBytes(Object value) {
        try {
            return JSON.writeValueAsBytes(value);
        } catch (IOException invalid) {
            throw new IllegalArgumentException("job report is not JSON serializable", invalid);
        }
    }

    private static Map<String, Object> jsonMap(Object value) {
        return JSON.convertValue(value, new TypeReference<Map<String, Object>>() { });
    }

    private static int number(Object value) {
        return value instanceof Number number ? Math.max(0, number.intValue()) : 0;
    }

    private static String enumValue(
            Object value, Set<String> allowed, String fallback) {
        String candidate = value == null ? null : String.valueOf(value);
        return allowed.contains(candidate) ? candidate : fallback;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value, String field) {
        if (!(value instanceof Map<?, ?> map)) {
            throw prevented("invalid_request", field + " must be an object.", false);
        }
        return new LinkedHashMap<>((Map<String, Object>) map);
    }

    private static void requireKeys(Map<String, Object> arguments, Set<String> allowed) {
        Set<String> unknown = new java.util.TreeSet<>(arguments.keySet());
        unknown.removeAll(allowed);
        if (!unknown.isEmpty()) {
            throw prevented("invalid_request",
                    "Unknown argument(s): " + String.join(", ", unknown), false);
        }
    }

    private static JobException jobFailure(ToolArgException failure) {
        Map<String, Object> details = new LinkedHashMap<>(failure.details());
        details.remove("outcome_unknown");
        return new JobException(failure.code(), failure.getMessage(),
                details, failure.retryable());
    }

    private static ToolArgException prevented(
            String code, String message, boolean retryable) {
        return new ToolArgException(code, message,
                Map.of("effects_prevented", true), retryable);
    }

    private static <T> T call(java.util.concurrent.Callable<T> action) {
        try {
            return action.call();
        } catch (JobException failure) {
            throw new ToolArgException(failure.error().code(),
                    failure.error().message(), failure.error().details(),
                    failure.error().retryable());
        } catch (RuntimeException runtime) {
            throw runtime;
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record ProjectCoordinates(ProjectPolicy policy,
            String mappingRevision, String preflightAssetDigest) { }

    private record ClassificationCapture(ModelRevision revision,
            String closureFingerprint, IsolatedReasonerSpec spec, OWLOntology snapshot) { }

    private record SemanticCapture(ModelRevision revision, String closureFingerprint,
            OWLOntology left, OWLOntology right, List<String> unresolvedImports) { }

    private record VerificationCapture(ModelRevision revision,
            String closureFingerprint, String reasonerDigest) { }

    private record SecondaryPath(Path path, String provenanceDigest) { }

    private record CapturedOperation(JobInputIdentity identity,
            boolean cancellationProven, JobPreCommitGuard publicationGuard,
            JobTask task) { }

}
