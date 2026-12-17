package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.external.ProviderConfigurationStore;
import io.github.hakjuoh.protege_mcp.external.ProviderFailure;
import io.github.hakjuoh.protege_mcp.external.ProviderOwnerConfig;
import io.github.hakjuoh.protege_mcp.external.ProviderPolicyBindings;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.PolicyPreset;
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
        Path canonicalTarget = validateAndCanonicalizeTarget(policyPath);
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);

        if (!Files.exists(canonicalTarget, LinkOption.NOFOLLOW_LINKS)) {
            ProjectPolicy missing = ProjectPolicy.notFound();
            return new LoadedPolicy(canonicalTarget, projectRoot, false, "", "", missing, List.of());
        }
        if (!Files.isRegularFile(canonicalTarget, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Project policy path is not a regular file: " + canonicalTarget);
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
            String projectId) throws IOException {
        Objects.requireNonNull(targetPath, "targetPath");
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);
        ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(
                targetPath, activeDocument, activeOntologyIri, reasoners,
                selectedReasoner, profile, projectId);
        boolean hasPendingInvariants = !scaffold.recommendedInvariantFiles().isEmpty();
        ValidationReport report = validateDraftInternal(
                targetPath, scaffold.template().yaml(), activeDocument, activeOntologyIri, reasoners,
                true, hasPendingInvariants);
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
        return validateDraftInternal(
                targetPath, draftYaml, activeDocument, activeOntologyIri, installedReasoners, true, false);
    }

    private static ValidationReport validateDraftInternal(
            Path targetPath,
            String draftYaml,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners,
            boolean ignorePendingMetadata) throws IOException {
        return validateDraftInternal(
                targetPath, draftYaml, activeDocument, activeOntologyIri, installedReasoners,
                ignorePendingMetadata, false);
    }

    private static ValidationReport validateDraftInternal(
            Path targetPath,
            String draftYaml,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners,
            boolean ignorePendingMetadata,
            boolean ignorePendingInvariants) throws IOException {
        Objects.requireNonNull(targetPath, "targetPath");
        Path canonicalTarget = validateAndCanonicalizeTarget(targetPath);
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
        ProjectPolicy candidate = ProjectPolicyTools.validateCandidate(canonicalTarget, bytes, live);
        List<PolicyIssue> issues = combineWithOwnerWarnings(candidate);
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        boolean pendingAssetsValid = !candidate.valid() && ignorePendingMetadata
                && isValidIgnoringPendingScaffoldAssets(
                        canonicalTarget, projectRoot, candidate, ignorePendingInvariants);
        boolean valid = candidate.valid() || pendingAssetsValid;
        if (pendingAssetsValid) {
            issues = removePendingScaffoldAssetErrors(issues, ignorePendingInvariants);
        }
        return new ValidationReport(valid, candidate, issues);
    }

    private static List<PolicyIssue> removePendingScaffoldAssetErrors(
            List<PolicyIssue> issues, boolean ignorePendingInvariants) {
        List<PolicyIssue> out = new ArrayList<>(issues.size());
        for (PolicyIssue issue : issues) {
            if (isPendingMetadataIssue(issue)
                    || (ignorePendingInvariants && isPendingInvariantIssue(issue))) {
                continue;
            }
            out.add(issue);
        }
        return List.copyOf(out);
    }

    private static boolean isPendingMetadataIssue(PolicyIssue issue) {
        return "error".equals(issue.severity())
                && "asset_missing".equals(issue.code())
                && "interoperability.metadata.path".equals(issue.path());
    }

    private static boolean isPendingInvariantIssue(PolicyIssue issue) {
        return "error".equals(issue.severity())
                && "asset_pattern_empty".equals(issue.code())
                && "validation.invariants.paths".equals(issue.path());
    }

    private static boolean isValidIgnoringPendingScaffoldAssets(
            Path canonicalTarget, Path projectRoot, ProjectPolicy candidate,
            boolean ignorePendingInvariants) {
        if (Files.exists(canonicalTarget)) {
            return false;
        }
        boolean allowMetadata = !Files.exists(projectRoot.resolve(ProjectPolicyScaffold.RO_CRATE_METADATA));
        boolean sawPendingAsset = false;
        for (PolicyIssue issue : candidate.issues()) {
            if (!"error".equals(issue.severity())) {
                continue;
            }
            if (allowMetadata && isPendingMetadataIssue(issue)) {
                sawPendingAsset = true;
            } else if (ignorePendingInvariants && isPendingInvariantIssue(issue)) {
                sawPendingAsset = true;
            } else {
                return false;
            }
        }
        return sawPendingAsset;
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
        Path initialCanonical = validateAndCanonicalizeTarget(targetPath);
        List<String> reasoners = installedReasoners == null ? List.of() : List.copyOf(installedReasoners);
        byte[] bytes = (draftYaml == null ? "" : draftYaml).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > ProjectPolicyLoader.MAX_POLICY_BYTES) {
            return new SaveResult(false, false,
                    "Policy draft exceeds maximum size of "
                            + ProjectPolicyLoader.MAX_POLICY_BYTES + " bytes.",
                    null);
        }

        synchronized (ProjectPolicyTools.policyWriteLock(initialCanonical)) {
            Path canonicalTarget = validateAndCanonicalizeTarget(targetPath);
            Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
            boolean existsNow = Files.exists(canonicalTarget, LinkOption.NOFOLLOW_LINKS);
            String expected = expectedSourceHash == null ? "" : expectedSourceHash;
            if (existsNow) {
                if (!Files.isRegularFile(canonicalTarget, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Project policy path is not a regular file: " + canonicalTarget);
                }
                PolicySourcePin pin = ProjectPolicyLoader.pinCanonicalPolicy(canonicalTarget, projectRoot);
                CapturedPolicy current = ProjectPolicyLoader.captureStablePolicy(pin);
                String currentHash = ProjectPolicyTools.sha256(current.bytes());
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

            Path metadataPath = projectRoot.resolve(ProjectPolicyScaffold.RO_CRATE_METADATA);
            byte[] metadataBytes = null;
            boolean createdMetadata = false;
            if (createMetadataIfMissing && !Files.exists(metadataPath)
                    && activeDocument != null && activeOntologyIri != null) {
                String draftProjectId = extractDraftProjectId(draftYaml);
                ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(
                        canonicalTarget, activeDocument, activeOntologyIri, reasoners,
                        null, "general", draftProjectId);
                metadataBytes = scaffold.metadataBytes();
                createdMetadata = ProjectPolicyTools.createMetadata(metadataPath, metadataBytes);
            }

            try {
                ValidationReport report = validateDraftInternal(
                        canonicalTarget, draftYaml, activeDocument, activeOntologyIri,
                        reasoners, false);
                if (!report.valid()) {
                    ProjectPolicyTools.rollbackCreatedMetadata(
                            metadataPath, createdMetadata, metadataBytes);
                    return new SaveResult(false, false,
                            "Policy draft has validation errors: " + report.issues(), null);
                }
                validateAndCanonicalizeTarget(targetPath);
                boolean stillExists = Files.exists(canonicalTarget, LinkOption.NOFOLLOW_LINKS);
                if (stillExists != existsNow) {
                    ProjectPolicyTools.rollbackCreatedMetadata(
                            metadataPath, createdMetadata, metadataBytes);
                    LoadedPolicy reloaded = load(
                            canonicalTarget, activeDocument, activeOntologyIri, reasoners);
                    return new SaveResult(false, true,
                            "Policy file changed on disk during validation.", reloaded);
                }
                if (stillExists) {
                    PolicySourcePin preWritePin = ProjectPolicyLoader.pinCanonicalPolicy(
                            canonicalTarget, projectRoot);
                    CapturedPolicy preWriteCaptured = ProjectPolicyLoader.captureStablePolicy(preWritePin);
                    if (!ProjectPolicyTools.sha256(preWriteCaptured.bytes()).equals(expected)) {
                        ProjectPolicyTools.rollbackCreatedMetadata(
                                metadataPath, createdMetadata, metadataBytes);
                        LoadedPolicy reloaded = load(
                                canonicalTarget, activeDocument, activeOntologyIri, reasoners);
                        return new SaveResult(false, true,
                                "Policy file changed on disk since it was loaded.", reloaded);
                    }
                }
                ProjectPolicyTools.atomicWrite(canonicalTarget, bytes, existsNow);
            } catch (FileAlreadyExistsException concurrentCreate) {
                ProjectPolicyTools.rollbackCreatedMetadata(metadataPath, createdMetadata, metadataBytes);
                LoadedPolicy reloaded = load(
                        canonicalTarget, activeDocument, activeOntologyIri, reasoners);
                return new SaveResult(false, true,
                        "Policy file was created concurrently on disk.", reloaded);
            } catch (IOException writeFailure) {
                ProjectPolicyTools.rollbackCreatedMetadata(metadataPath, createdMetadata, metadataBytes);
                throw writeFailure;
            }
            LoadedPolicy reloaded = load(canonicalTarget, activeDocument, activeOntologyIri, reasoners);
            return new SaveResult(true, false, "Saved project policy.", reloaded);
        }
    }

    public static List<String> scaffoldRecommendedInvariants(Path policyPath, PolicyPreset preset)
            throws IOException {
        Objects.requireNonNull(policyPath, "policyPath");
        Path canonicalTarget = validateAndCanonicalizeTarget(policyPath);
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        Map<String, String> files = ProjectPolicyTemplate.recommendedInvariantFiles(preset);
        List<String> created = new ArrayList<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            Path target = projectRoot.resolve(entry.getKey()).normalize();
            if (!target.startsWith(projectRoot)) {
                throw new IOException("Invariant path escapes project root: " + entry.getKey());
            }
            if (!Files.exists(target)) {
                ProjectPolicyTools.atomicWrite(
                        target, entry.getValue().getBytes(StandardCharsets.UTF_8), false);
                created.add(entry.getKey());
            }
        }
        return List.copyOf(created);
    }

    private static Path validateAndCanonicalizeTarget(Path rawTarget) throws IOException {
        Path normalized = rawTarget.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) {
            throw new IOException("Symbolic-link project policy path is not permitted: " + normalized);
        }
        Path parent = normalized.getParent();
        if (parent != null && Files.isSymbolicLink(parent)) {
            throw new IOException("Symbolic-link project policy directory is not permitted: " + parent);
        }
        Path canonical = DirectAccessPolicy.canonicalCandidate(normalized);
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonical);
        if (!canonical.startsWith(projectRoot)) {
            throw new IOException("Policy path escapes project root: " + normalized);
        }
        return canonical;
    }

    private static String extractDraftProjectId(String draftYaml) {
        if (draftYaml == null || draftYaml.isBlank()) {
            return null;
        }
        for (String line : draftYaml.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("project_id:")) {
                String value = stripInlineCommentQuoteAware(
                        trimmed.substring("project_id:".length())).trim();
                if (value.length() >= 2
                        && ((value.startsWith("\"") && value.endsWith("\""))
                                || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1).trim();
                }
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private static String stripInlineCommentQuoteAware(String raw) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && inDouble && i + 1 < raw.length()) {
                i++;
                continue;
            }
            if (c == '\'' && !inDouble) {
                if (inSingle && i + 1 < raw.length() && raw.charAt(i + 1) == '\'') {
                    i++;
                    continue;
                }
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble
                    && (i == 0 || Character.isWhitespace(raw.charAt(i - 1)))) {
                return raw.substring(0, i);
            }
        }
        return raw;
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
