package io.github.hakjuoh.protege_mcp.template;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser for Reasonable Ontology Templates (OTTR 1.0 stOTTR textual syntax: prefixes, template
 * definitions, signatures, and instance calls).
 */
public final class OttrTemplateParser {

    private OttrTemplateParser() {
    }

    public static TemplateDocument parse(byte[] rawBytes, String sourcePath) {
        TemplateSource.Decoded decoded = TemplateSource.decode(rawBytes);
        if (!decoded.validUtf8()) {
            return TemplateSource.invalidEncodingDocument(
                    sourcePath, TemplateProfile.OTTR_1_0, decoded.rawDigest(), decoded.errorMessage());
        }
        return parseDecoded(decoded.text(), sourcePath, decoded.rawDigest());
    }

    public static TemplateDocument parse(String content, String sourcePath) {
        String safeContent = content == null ? "" : content;
        String digest = TemplateSource.sha256Hex(safeContent.getBytes(StandardCharsets.UTF_8));
        return parseDecoded(safeContent, sourcePath, digest);
    }

    private static TemplateDocument parseDecoded(String rawContent, String sourcePath, String digest) {
        String safeContent = TemplateSource.stripLeadingBom(rawContent);
        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        Map<String, String> inlinePrefixes = new LinkedHashMap<>();

        if (safeContent.trim().isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("empty_template", "Template content is empty.", 0, 0));
            return new TemplateDocument(sourcePath, safeContent, digest, TemplateProfile.OTTR_1_0,
                    List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        List<TemplateColumn> columns = List.of(
                new TemplateColumn(0, "Template", "OTTR_TEMPLATE", TemplateDirective.ottrInstance("OTTR_TEMPLATE", "%")),
                new TemplateColumn(1, "Arguments", "OTTR_ARGS", TemplateDirective.classExpression("OTTR_ARGS", "%", ","))
        );
        return new TemplateDocument(sourcePath, "", digest, TemplateProfile.OTTR_1_0, columns, List.of(),
                inlinePrefixes, diagnostics, null, safeContent);
    }
}
