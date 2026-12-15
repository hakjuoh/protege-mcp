package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.release.ReleaseReports;
import io.github.hakjuoh.protege_mcp.core.workspace.PortablePaths;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Formats CLI validation, project QC, and capture-failure reports in JSON, Markdown, JUnit, and SARIF.
 */
final class CliReportFormatter {

    private CliReportFormatter() {
    }

    static String renderProjectQcFormat(String format, ProjectQcReport combined,
            Map<String, Object> result, String sarifSource) throws Exception {
        return switch (format) {
            case "json" -> ReleaseReports.projectJson(result) + System.lineSeparator();
            case "markdown" -> ReleaseReports.projectMarkdown(combined, result, 100);
            case "junit" -> ReleaseReports.projectJunit(combined, null);
            case "sarif" -> ReleaseReports.projectSarifJson(combined, sarifSource)
                    + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    static String renderInvalidPolicyFormat(ObjectMapper json, String format, ProjectPolicy policy,
            Map<String, Object> result, boolean noNetwork, boolean noExternal) throws Exception {
        return switch (format) {
            case "json" -> json.writeValueAsString(result) + System.lineSeparator();
            case "markdown" -> policyMarkdown(policy, noNetwork, noExternal) + System.lineSeparator();
            case "junit" -> policyJunit(policy);
            case "sarif" -> json.writeValueAsString(policySarif(policy)) + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    static String renderCaptureFailureFormat(ObjectMapper json, String format, ProjectPolicy policy,
            IOException failure, Map<String, Object> result, boolean noNetwork,
            boolean noExternal) throws Exception {
        return switch (format) {
            case "json" -> ReleaseReports.projectJson(result) + System.lineSeparator();
            case "markdown" -> captureErrorMarkdown(policy, failure, noNetwork, noExternal);
            case "junit" -> captureErrorJunit(policy, failure);
            case "sarif" -> json.writeValueAsString(captureErrorSarif(policy, failure))
                    + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    static Map<String, Object> captureErrorEnvelope(ProjectPolicy policy,
            IOException failure, String scope, boolean noExternal) {
        String errorMessage = OwlParsingErrors.conciseMessage(failure);
        boolean lockError = isImportLockError(policy, errorMessage);
        String source = lockError ? "imports" : "workspace";
        String findingId = lockError ? "imports.lock" : "workspace.capture";
        String lockRel = lockRelativePath(policy);
        Map<String, Object> finding = new LinkedHashMap<>();
        finding.put("id", findingId);
        finding.put("source", source);
        finding.put("severity", "error");
        finding.put("message", errorMessage);
        finding.put("focus_iri", null);
        finding.put("axiom", null);
        finding.put("path", lockError ? lockRel : rootArtifact(policy));
        finding.put("rule_id", findingId);
        finding.put("waiver", null);
        finding.put("details", Map.of("error", errorMessage));

        Map<String, Object> stage = new LinkedHashMap<>();
        stage.put("stage", source);
        stage.put("required", true);
        stage.put("status", "error");
        stage.put("message", errorMessage);
        stage.put("findings", List.of(finding));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", scope);
        result.put("gate", "error");
        result.put("policy_loaded", reportedLoaded(policy));
        if (policy.version() > 0) result.put("policy_version", policy.version());
        if (policy.digest() != null) result.put("policy_digest", policy.digest());
        result.put("project_id", policy.effective().get("project_id"));
        result.put("policy_path", portablePolicyPath(policy));
        result.put("project_root", ".");
        result.put("surface", "headless");
        result.put("snapshot_consistent", false);
        result.put("stages_ran", 0);
        result.put("stages_skipped", 0);
        result.put("stages", List.of(stage));
        result.put("findings", List.of(finding));
        result.put("error", errorMessage);
        result.put("error_code", lockError ? "import_lock_invalid" : "workspace_capture_failed");
        if (lockError || isLockedMode(policy)) {
            Map<String, Object> verification = new LinkedHashMap<>();
            verification.put("valid", false);
            verification.put("errors", List.of(errorMessage));
            if (lockRel != null) verification.put("lockfile", lockRel);
            result.put("import_lock_verification", verification);
        }
        if (noExternal) result.put("no_external_paths", true);
        return result;
    }

    static boolean reportedLoaded(ProjectPolicy policy) {
        return policy.loaded() && policy.digest() != null;
    }

    static Map<String, Object> policyResult(ProjectPolicy policy) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("policy_loaded", reportedLoaded(policy));
        result.put("valid", policy.valid());
        result.put("policy_path", policy.path() == null ? null : policy.path().toString());
        result.put("project_root", policy.projectRoot() == null ? null : policy.projectRoot().toString());
        result.put("policy_digest", policy.digest());
        result.put("schema_version", policy.version() == 0 ? null : policy.version());
        if (policy.migration() != null) {
            result.put("migration", policy.migration().toJson());
        }
        result.put("errors", policy.issues().stream().filter(issue -> "error".equals(issue.severity()))
                .map(PolicyIssue::toJson).toList());
        result.put("warnings", policy.issues().stream().filter(issue -> !"error".equals(issue.severity()))
                .map(PolicyIssue::toJson).toList());
        return result;
    }

    /**
     * A valid policy passes (exit 0). An invalid policy with a canonical digest is a gate-style
     * failure (exit 1). A policy that could not be brought to an evaluable form is exit 2.
     */
    static int exitFor(ProjectPolicy policy) {
        if (policy.valid()) {
            return 0;
        }
        return policy.digest() != null ? 1 : 2;
    }

    private static boolean isLockedMode(ProjectPolicy policy) {
        if (policy == null || !policy.loaded()) return false;
        Object rawImports = policy.effective().get("imports");
        return rawImports instanceof Map<?, ?> map && "locked".equals(map.get("mode"));
    }

    private static boolean isImportLockError(ProjectPolicy policy, String errorMessage) {
        if (isLockedMode(policy)) return true;
        return errorMessage != null && errorMessage.toLowerCase(Locale.ROOT).contains("lock");
    }

    private static String lockRelativePath(ProjectPolicy policy) {
        if (policy == null) return null;
        List<Path> locks = policy.assets().getOrDefault("import_lock", List.of());
        if (locks.size() == 1 && policy.projectRoot() != null) {
            String rel = PortablePaths.relativize(policy.projectRoot(), locks.get(0));
            if (rel != null) {
                return rel;
            }
        }
        return "imports.lock.json";
    }

    private static String portablePolicyPath(ProjectPolicy policy) {
        if (policy == null || policy.path() == null) return null;
        if (policy.projectRoot() != null) {
            String rel = PortablePaths.relativize(policy.projectRoot(), policy.path());
            if (rel != null) {
                return rel;
            }
        }
        Path name = policy.path().getFileName();
        return name == null ? "project.yaml" : name.toString();
    }

    private static String captureErrorMarkdown(ProjectPolicy policy, IOException failure,
            boolean noNetwork, boolean noExternal) {
        StringBuilder md = new StringBuilder("# Project QC: error\n\n");
        md.append("- Project: `").append(policy.effective().get("project_id")).append("`\n");
        if (noNetwork) md.append("- Network: `deny`\n");
        if (noExternal) md.append("- External paths: `deny`\n");
        md.append("- Error: ").append(OwlParsingErrors.conciseMessage(failure)).append('\n');
        return md.toString();
    }

    private static String captureErrorJunit(ProjectPolicy policy, IOException failure) {
        String msg = OwlParsingErrors.conciseMessage(failure);
        String id = isImportLockError(policy, msg) ? "imports.lock" : "workspace.capture";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<testsuites name=\"protege-mcp-project-qc\" tests=\"1\" failures=\"0\" errors=\"1\" skipped=\"0\">\n"
                + "  <testsuite name=\"" + (isImportLockError(policy, msg) ? "imports" : "workspace")
                + "\" tests=\"1\" failures=\"0\" errors=\"1\" skipped=\"0\" time=\"0\">\n"
                + "    <testcase name=\"" + id + "\" classname=\"error\" time=\"0\">\n"
                + "      <error message=\"" + xmlText(msg).replace("\"", "&quot;") + "\">"
                + xmlText(msg) + "</error>\n"
                + "    </testcase>\n"
                + "  </testsuite>\n"
                + "</testsuites>\n";
    }

    private static Map<String, Object> captureErrorSarif(ProjectPolicy policy, IOException failure) {
        String msg = OwlParsingErrors.conciseMessage(failure);
        String id = isImportLockError(policy, msg) ? "imports.lock" : "workspace.capture";
        String uri = isImportLockError(policy, msg) ? lockRelativePath(policy) : rootArtifact(policy);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ruleId", id);
        result.put("level", "error");
        result.put("message", Map.of("text", msg));
        result.put("locations", List.of(Map.of("physicalLocation", Map.of(
                "artifactLocation", Map.of("uri", uri == null ? "ontology" : uri),
                "region", Map.of("startLine", 1)))));
        return Map.of("$schema", "https://json.schemastore.org/sarif-2.1.0.json",
                "version", "2.1.0", "runs", List.of(Map.of(
                        "tool", Map.of("driver", Map.of("name", "protege-mcp",
                                "rules", List.of(Map.of("id", id,
                                        "shortDescription", Map.of("text", id))))),
                        "results", List.of(result))));
    }

    private static String policyMarkdown(ProjectPolicy policy, boolean noNetwork, boolean noExternal) {
        StringBuilder md = new StringBuilder();
        md.append("# Policy validation: ").append(policy.valid() ? "valid" : "invalid").append("\n\n");
        md.append("- Scope: `policy_validation`\n");
        md.append("- Policy loaded: ").append(reportedLoaded(policy)).append("\n");
        md.append("- Policy path: ").append(policy.path() == null ? "_none_" : "`" + policy.path() + "`")
                .append("\n");
        md.append("- Project root: ")
                .append(policy.projectRoot() == null ? "_none_" : "`" + policy.projectRoot() + "`")
                .append("\n");
        md.append("- Policy digest: ")
                .append(policy.digest() == null ? "_none_" : "`" + policy.digest() + "`").append("\n");
        if (noNetwork) {
            md.append("- Network: `deny` (--no-network is a redundant affirmation)\n");
        }
        if (noExternal) {
            md.append("- External paths: `deny` (--no-external caller constraint)\n");
        }
        md.append('\n');
        appendIssueList(md, policy, "error", "Errors");
        appendIssueList(md, policy, "warning", "Warnings");
        return md.toString();
    }

    private static void appendIssueList(StringBuilder md, ProjectPolicy policy, String severity,
            String heading) {
        List<PolicyIssue> matching = policy.issues().stream()
                .filter(issue -> severity.equals(issue.severity())).toList();
        md.append("## ").append(heading).append(" (").append(matching.size()).append(")\n\n");
        if (matching.isEmpty()) {
            md.append("_None._\n\n");
            return;
        }
        for (PolicyIssue issue : matching) {
            md.append("- **").append(issue.code()).append("**");
            if (issue.path() != null) {
                md.append(" `").append(issue.path()).append('`');
            }
            md.append(" \u2014 ").append(issue.message().replace("\n", " ")).append('\n');
        }
        md.append('\n');
    }

    static String rootArtifact(ProjectPolicy policy) {
        Object value = policy.effective().get("interoperability");
        if (value instanceof Map<?, ?> interoperability) {
            Object artifact = interoperability.get("root_artifact");
            if (artifact instanceof String string && !string.isBlank()) return string;
        }
        return "ontology";
    }

    private static String policyJunit(ProjectPolicy policy) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<testsuites name=\"protege-mcp-policy\" tests=\"1\" failures=\"")
                .append(policy.digest() == null ? 0 : 1).append("\" errors=\"")
                .append(policy.digest() == null ? 1 : 0).append("\">\n")
                .append("  <testsuite name=\"policy\" tests=\"1\" failures=\"")
                .append(policy.digest() == null ? 0 : 1).append("\" errors=\"")
                .append(policy.digest() == null ? 1 : 0).append("\" skipped=\"0\" time=\"0\">\n")
                .append("  <testcase name=\"project-policy\" classname=\"policy\" time=\"0\">\n");
        String body = policy.issues().stream().map(issue -> issue.code() + ": " + issue.message())
                .reduce((left, right) -> left + "\n" + right).orElse("invalid project policy");
        String element = policy.digest() == null ? "error" : "failure";
        xml.append("    <").append(element).append(" message=\"invalid project policy\">")
                .append(xmlText(body)).append("</").append(element).append(">\n")
                .append("  </testcase>\n  </testsuite>\n</testsuites>\n");
        return xml.toString();
    }

    private static Map<String, Object> policySarif(ProjectPolicy policy) {
        List<Map<String, Object>> rules = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (var issue : policy.issues()) {
            String id = "policy." + issue.code();
            if (seen.add(id)) rules.add(Map.of("id", id,
                    "shortDescription", Map.of("text", issue.code())));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ruleId", id);
            result.put("level", "error".equals(issue.severity()) ? "error" : "warning");
            result.put("message", Map.of("text", issue.message()));
            result.put("locations", List.of(Map.of("physicalLocation", Map.of(
                    "artifactLocation", Map.of("uri", "project-policy"),
                    "region", Map.of("startLine", 1)))));
            results.add(result);
        }
        return Map.of("$schema", "https://json.schemastore.org/sarif-2.1.0.json",
                "version", "2.1.0", "runs", List.of(Map.of(
                        "tool", Map.of("driver", Map.of("name", "protege-mcp", "rules", rules)),
                        "results", results)));
    }

    private static String xmlText(String value) {
        StringBuilder safe = new StringBuilder(value.length());
        value.codePoints().filter(codePoint -> codePoint == 0x9 || codePoint == 0xA
                        || codePoint == 0xD || codePoint >= 0x20 && codePoint <= 0xD7FF
                        || codePoint >= 0xE000 && codePoint <= 0xFFFD
                        || codePoint >= 0x10000 && codePoint <= 0x10FFFF)
                .forEach(safe::appendCodePoint);
        return safe.toString().replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
