package io.github.hakjuoh.protege_mcp.template.codec;

import java.nio.charset.StandardCharsets;
import java.util.List;

import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.TemplateSource;

/** Result of emitting a {@link io.github.hakjuoh.protege_mcp.template.ir.PatternBundle} into a target format. */
public record TemplateEmission(
        boolean success,
        String formatId,
        String templateText,
        String instancesText,
        String templateDigest,
        String instancesDigest,
        List<String> unsupportedFeatures,
        List<TemplateDiagnostic> diagnostics
) {
    public TemplateEmission {
        templateText = templateText == null ? "" : templateText;
        instancesText = (instancesText == null || instancesText.isEmpty()) ? null : instancesText;
        templateDigest = (templateDigest == null || templateDigest.isBlank())
                ? TemplateSource.sha256Hex(templateText.getBytes(StandardCharsets.UTF_8)) : templateDigest;
        if (instancesText != null && (instancesDigest == null || instancesDigest.isBlank())) {
            instancesDigest = TemplateSource.sha256Hex(instancesText.getBytes(StandardCharsets.UTF_8));
        }
        unsupportedFeatures = unsupportedFeatures == null ? List.of() : List.copyOf(unsupportedFeatures);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    public static TemplateEmission failure(String formatId, List<String> unsupportedFeatures,
            List<TemplateDiagnostic> diagnostics) {
        return new TemplateEmission(false, formatId, "", null, null, null, unsupportedFeatures, diagnostics);
    }
}
