package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.JsonMaps;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Shared orchestration for template inspection and compilation across live Protégé tools,
 * headless {@code stdio}, and the standalone CLI.
 */
public final class TemplateToolService {

    private TemplateToolService() {
    }

    public record InspectResult(Map<String, Object> response, boolean valid) {
    }

    public record CompileResult(Map<String, Object> response, boolean compiled) {
    }

    public static final class ArtifactExistsException extends IOException {
        private static final long serialVersionUID = 1L;
        private final Map<String, Object> details;

        ArtifactExistsException(String message, Map<String, Object> details, Throwable cause) {
            super(message, cause);
            this.details = details;
        }

        public Map<String, Object> details() {
            return details;
        }
    }

    public static Map<String, String> policyPrefixes(ProjectPolicy policy) {
        if (policy == null || policy.effective() == null) {
            return Map.of();
        }
        return new LinkedHashMap<>(JsonMaps.stringMap(policy.effective(), "prefixes"));
    }

    public static TemplateDocument parse(byte[] bytes, String sourcePath, String formatArg) {
        TemplateProfile profile = TemplateProfile.resolve(formatArg, sourcePath);
        return profile == TemplateProfile.OTTR_1_0
                ? OttrTemplateParser.parse(bytes, sourcePath)
                : RobotTemplateParser.parse(bytes, sourcePath);
    }

    public static InspectResult inspect(String sourceArg, byte[] bytes, String sourcePath,
            String formatArg, Map<String, String> prefixMap) {
        TemplateDocument doc = parse(bytes, sourcePath, formatArg);
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap);

        List<Map<String, Object>> columns = new ArrayList<>();
        for (TemplateColumn col : doc.columns()) {
            columns.add(Map.of(
                    "index", col.index(),
                    "header", col.header(),
                    "directive", col.rawDirective(),
                    "type", col.directive().type().name()
            ));
        }

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
        boolean valid = !doc.hasErrors() && compiled.success();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", sourceArg);
        result.put("format", doc.profile().id());
        result.put("template_digest", doc.templateDigest());
        result.put("valid", valid);
        result.put("row_count", compiled.rowCount());
        result.put("column_count", doc.columns().size());
        result.put("columns", columns);
        result.put("entity_count", compiled.generatedEntityCount());
        result.put("prefix_map", compiled.effectivePrefixes());
        result.put("diagnostics", rendered.diagnostics());
        result.put("diagnostics_truncated", rendered.truncated());
        return new InspectResult(result, valid);
    }

    public static CompileResult compile(String sourceArg, byte[] bytes, String sourcePath,
            String formatArg, Map<String, String> prefixMap, int limit, boolean dryRun,
            String outputArg, Path projectRoot, Path outputResolved) throws IOException {
        TemplateDocument doc = parse(bytes, sourcePath, formatArg);
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap, limit);

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
        List<Map<String, Object>> diagnostics = rendered.diagnostics();
        boolean writeArtifact = !dryRun && outputArg != null && compiled.success();
        TemplatePlanExport.Prepared exported = TemplatePlanExport.prepare(
                sourceArg, doc.profile(), doc.templateDigest(), compiled, writeArtifact);

        String writtenArtifactPath = null;
        if (writeArtifact) {
            try {
                TemplateArtifactWriter.write(projectRoot, outputResolved, exported.artifactBytes());
            } catch (FileAlreadyExistsException exists) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("source", sourceArg);
                details.put("format", doc.profile().id());
                details.put("template_digest", doc.templateDigest());
                details.put("compiler_version", compiled.compilerVersion());
                details.put("plan_fingerprint", exported.planFingerprint());
                details.put("row_count", compiled.rowCount());
                details.put("entity_count", compiled.generatedEntityCount());
                details.put("axiom_count", compiled.generatedAxiomCount());
                details.put("diagnostics", diagnostics);
                details.put("diagnostics_truncated", rendered.truncated());
                details.put("artifact_path", outputArg);
                details.put("effects_prevented", true);
                throw new ArtifactExistsException(
                        "Compiled artifact destination already exists: " + outputArg, details, exists);
            }
            writtenArtifactPath = outputArg;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", sourceArg);
        result.put("format", doc.profile().id());
        result.put("template_digest", doc.templateDigest());
        result.put("compiled", compiled.success());
        result.put("compiler_version", compiled.compilerVersion());
        result.put("plan_fingerprint", exported.planFingerprint());
        result.put("row_count", compiled.rowCount());
        result.put("entity_count", compiled.generatedEntityCount());
        result.put("axiom_count", compiled.generatedAxiomCount());
        result.put("operations", exported.inlineOperations());
        result.put("operations_truncated", exported.operationsTruncated());
        result.put("axiom_type_counts", compiled.axiomTypeCounts());
        if (writtenArtifactPath != null) {
            result.put("artifact_path", writtenArtifactPath);
        }
        result.put("diagnostics", diagnostics);
        result.put("diagnostics_truncated", rendered.truncated());
        return new CompileResult(result, compiled.success());
    }
}
