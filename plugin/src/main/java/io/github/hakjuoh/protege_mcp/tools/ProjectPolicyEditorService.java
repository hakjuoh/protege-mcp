package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.external.ProviderConfigurationStore;
import io.github.hakjuoh.protege_mcp.external.ProviderFailure;
import io.github.hakjuoh.protege_mcp.external.ProviderOwnerConfig;
import io.github.hakjuoh.protege_mcp.external.ProviderPolicyBindings;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.CapturedPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PolicySourcePin;

/**
 * Shared Swing-free policy load, starter preview, validation, structured patch, and CAS-guarded
 * save service for the in-Protégé Project Policy Editor, delegating directly to existing {@code tools}
 * primitives with zero schema or validation duplication.
 */
public final class ProjectPolicyEditorService {

    public record LoadedPolicy(
            Path policyPath,
            Path projectRoot,
            boolean exists,
            String yaml,
            String sourceHash,
            ProjectPolicy policy,
            List<PolicyIssue> issues) {
    }

    public record StarterPreview(
            Path policyPath,
            Path projectRoot,
            String profile,
            String yaml,
            Path metadataPath,
            byte[] metadataBytes,
            boolean valid,
            ProjectPolicy validatedPolicy,
            List<PolicyIssue> issues) {
    }

    public record ValidationReport(
            boolean valid,
            ProjectPolicy policy,
            List<PolicyIssue> issues) {
    }

    public record SaveResult(
            boolean saved,
            boolean conflict,
            String message,
            LoadedPolicy reloaded) {
    }

    private ProjectPolicyEditorService() {
    }

    public static Path defaultPolicyPath(Path activeDocument) {
        if (activeDocument == null) {
            return null;
        }
        Path parent = activeDocument.toAbsolutePath().normalize().getParent();
        if (parent == null) {
            return null;
        }
        return parent.resolve(ProjectPolicyLoader.DEFAULT_RELATIVE_PATH).normalize();
    }

    public static LoadedPolicy load(
            Path policyPath,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners) throws IOException {
        Objects.requireNonNull(policyPath, "policyPath");
        Path canonicalTarget = DirectAccessPolicy.canonicalCandidate(
                policyPath.toAbsolutePath().normalize());
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);

        if (!Files.exists(canonicalTarget)) {
            ProjectPolicy missing = ProjectPolicy.notFound();
            return new LoadedPolicy(canonicalTarget, projectRoot, false, "", "", missing, List.of());
        }

        PolicySourcePin pin = ProjectPolicyLoader.pinCanonicalPolicy(canonicalTarget, projectRoot);
        CapturedPolicy captured = ProjectPolicyLoader.captureStablePolicy(pin);
        ProjectPolicy loadedPolicy = ProjectPolicyLoader.loadCaptured(
                captured, activeOntologyIri, reasoners, false);
        String yaml = new String(captured.bytes(), StandardCharsets.UTF_8);
        String hash = ProjectPolicyTools.sha256(captured.bytes());
        List<PolicyIssue> issues = combineWithOwnerWarnings(loadedPolicy);
        return new LoadedPolicy(canonicalTarget, projectRoot, true, yaml, hash, loadedPolicy, issues);
    }

    public static StarterPreview previewStarter(
            Path targetPath,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners,
            String selectedReasoner,
            String profile,
            String projectId,
            int version) throws IOException {
        Objects.requireNonNull(targetPath, "targetPath");
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);
        ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(
                targetPath, activeDocument, activeOntologyIri, reasoners,
                selectedReasoner, profile, projectId, version);
        ValidationReport report = validateDraft(
                targetPath, scaffold.template().yaml(), activeDocument, activeOntologyIri, reasoners);
        return new StarterPreview(
                DirectAccessPolicy.canonicalCandidate(targetPath.toAbsolutePath().normalize()),
                scaffold.projectRoot(),
                scaffold.profile(),
                scaffold.template().yaml(),
                scaffold.metadataPath(),
                scaffold.metadataBytes(),
                report.valid(),
                report.policy(),
                report.issues());
    }

    public static ValidationReport validateDraft(
            Path targetPath,
            String draftYaml,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners) throws IOException {
        Objects.requireNonNull(targetPath, "targetPath");
        byte[] bytes = (draftYaml == null ? "" : draftYaml).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > ProjectPolicyLoader.MAX_POLICY_BYTES) {
            PolicyIssue sizeIssue = new PolicyIssue("error", "policy_too_large", null,
                    "Project policy exceeds maximum size of "
                            + ProjectPolicyLoader.MAX_POLICY_BYTES + " bytes.");
            return new ValidationReport(false, ProjectPolicy.notFound(), List.of(sizeIssue));
        }
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);
        ProjectPolicyTools.PolicyContext live = new ProjectPolicyTools.PolicyContext(
                activeDocument, activeOntologyIri, reasoners, null);
        ProjectPolicy candidate = ProjectPolicyTools.validateCandidate(targetPath, bytes, live);
        List<PolicyIssue> issues = combineWithOwnerWarnings(candidate);
        Path canonicalTarget = DirectAccessPolicy.canonicalCandidate(
                targetPath.toAbsolutePath().normalize());
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        boolean valid = candidate.valid() || isValidIgnoringPendingMetadata(
                canonicalTarget, projectRoot, candidate);
        return new ValidationReport(valid, candidate, issues);
    }

    private static boolean isValidIgnoringPendingMetadata(
            Path canonicalTarget, Path projectRoot, ProjectPolicy candidate) {
        if (Files.exists(canonicalTarget)
                || Files.exists(projectRoot.resolve(ProjectPolicyScaffold.RO_CRATE_METADATA))) {
            return false;
        }
        boolean sawPendingMetadata = false;
        for (PolicyIssue issue : candidate.issues()) {
            if (!"error".equals(issue.severity())) {
                continue;
            }
            if ("asset_missing".equals(issue.code())
                    && "interoperability.metadata.path".equals(issue.path())) {
                sawPendingMetadata = true;
            } else {
                return false;
            }
        }
        return sawPendingMetadata;
    }

    public static String applyStructuredPatch(String draftYaml, Map<String, Object> patch)
            throws IOException {
        return ProjectPolicyPatcher.apply(draftYaml == null ? "" : draftYaml, patch);
    }

    public static SaveResult save(
            Path targetPath,
            String draftYaml,
            String expectedSourceHash,
            boolean createMetadataIfMissing,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners) throws IOException {
        Objects.requireNonNull(targetPath, "targetPath");
        Path canonicalTarget = DirectAccessPolicy.canonicalCandidate(
                targetPath.toAbsolutePath().normalize());
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);
        byte[] bytes = (draftYaml == null ? "" : draftYaml).getBytes(StandardCharsets.UTF_8);

        synchronized (ProjectPolicyTools.policyWriteLock(canonicalTarget)) {
            boolean existsNow = Files.exists(canonicalTarget);
            String expected = expectedSourceHash == null ? "" : expectedSourceHash;
            if (existsNow) {
                byte[] currentBytes = Files.readAllBytes(canonicalTarget);
                String currentHash = ProjectPolicyTools.sha256(currentBytes);
                if (!currentHash.equals(expected)) {
                    LoadedPolicy reloaded = load(
                            canonicalTarget, activeDocument, activeOntologyIri, reasoners);
                    return new SaveResult(false, true,
                            "Policy file changed on disk since it was loaded.", reloaded);
                }
            } else if (!expected.isEmpty()) {
                LoadedPolicy reloaded = load(
                        canonicalTarget, activeDocument, activeOntologyIri, reasoners);
                return new SaveResult(false, true,
                        "Policy file was deleted on disk since it was loaded.", reloaded);
            }

            Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
            Path metadataPath = projectRoot.resolve(ProjectPolicyScaffold.RO_CRATE_METADATA);
            byte[] metadataBytes = null;
            boolean createdMetadata = false;
            if (createMetadataIfMissing && !Files.exists(metadataPath)
                    && activeDocument != null && activeOntologyIri != null) {
                String draftProjectId = extractDraftProjectId(draftYaml);
                ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(
                        canonicalTarget, activeDocument, activeOntologyIri, reasoners,
                        null, "general", draftProjectId, 3);
                metadataBytes = scaffold.metadataBytes();
                createdMetadata = ProjectPolicyTools.createMetadata(metadataPath, metadataBytes);
            }

            try {
                ValidationReport report = validateDraft(
                        canonicalTarget, draftYaml, activeDocument, activeOntologyIri, reasoners);
                if (!report.valid()) {
                    ProjectPolicyTools.rollbackCreatedMetadata(
                            metadataPath, createdMetadata, metadataBytes);
                    return new SaveResult(false, false,
                            "Policy draft has validation errors: " + report.issues(), null);
                }
                ProjectPolicyTools.atomicWrite(canonicalTarget, bytes, true);
            } catch (IOException writeFailure) {
                ProjectPolicyTools.rollbackCreatedMetadata(metadataPath, createdMetadata, metadataBytes);
                throw writeFailure;
            }
            LoadedPolicy reloaded = load(canonicalTarget, activeDocument, activeOntologyIri, reasoners);
            return new SaveResult(true, false, "Saved project policy.", reloaded);
        }
    }

    private static String extractDraftProjectId(String draftYaml) {
        if (draftYaml == null || draftYaml.isBlank()) {
            return null;
        }
        for (String line : draftYaml.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("project_id:")) {
                String value = trimmed.substring("project_id:".length()).trim();
                int comment = value.indexOf('#');
                if (comment >= 0) {
                    value = value.substring(0, comment).trim();
                }
                if ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1).trim();
                }
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private static List<PolicyIssue> combineWithOwnerWarnings(ProjectPolicy policy) {
        List<PolicyIssue> combined = new ArrayList<>(policy.issues());
        try {
            ProviderOwnerConfig owner = new ProviderConfigurationStore().load();
            combined.addAll(ProviderPolicyBindings.warnings(policy, owner));
        } catch (ProviderFailure | RuntimeException ignored) {
            // Best-effort owner warning lookup; core policy issues remain intact.
        }
        return List.copyOf(combined);
    }
}
