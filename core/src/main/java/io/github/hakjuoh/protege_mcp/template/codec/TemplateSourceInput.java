package io.github.hakjuoh.protege_mcp.template.codec;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.template.TemplateSource;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundleSerializer;

/** Unified input payload accepted by every {@link TemplateFormatCodec}. */
public record TemplateSourceInput(
        String sourceLabel,
        byte[] bytes,
        PatternBundle inlineBundle,
        String digest,
        List<TemplateLibrarySource> libraries,
        Map<String, String> bindings,
        String targetOntologyRef
) {
    public TemplateSourceInput {
        sourceLabel = (sourceLabel == null || sourceLabel.isBlank()) ? "<inline>" : sourceLabel;
        bytes = bytes == null ? null : bytes.clone();
        if (digest == null || digest.isBlank()) {
            if (bytes != null) {
                digest = TemplateSource.sha256Hex(bytes);
            } else if (inlineBundle != null) {
                digest = PatternBundleSerializer.canonicalDigest(inlineBundle);
            } else {
                digest = TemplateSource.sha256Hex(new byte[0]);
            }
        }
        libraries = libraries == null ? List.of() : List.copyOf(libraries);
        bindings = bindings == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(bindings));
        targetOntologyRef = (targetOntologyRef == null || targetOntologyRef.isBlank()) ? null : targetOntologyRef.trim();
    }

    @Override
    public byte[] bytes() {
        return bytes == null ? null : bytes.clone();
    }

    public static TemplateSourceInput fromBytes(String sourceLabel, byte[] bytes) {
        return new TemplateSourceInput(sourceLabel, bytes, null, null, List.of(), Map.of(), null);
    }

    public static TemplateSourceInput fromBytes(String sourceLabel, byte[] bytes,
            List<TemplateLibrarySource> libraries) {
        return new TemplateSourceInput(sourceLabel, bytes, null, null, libraries, Map.of(), null);
    }

    public static TemplateSourceInput fromInlineText(String sourceLabel, String text,
            List<TemplateLibrarySource> libraries) {
        byte[] raw = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        return new TemplateSourceInput(sourceLabel, raw, null, null, libraries, Map.of(), null);
    }

    public static TemplateSourceInput fromBundle(String sourceLabel, PatternBundle bundle,
            Map<String, String> bindings, String targetOntologyRef) {
        return new TemplateSourceInput(sourceLabel, null, bundle, null, List.of(), bindings, targetOntologyRef);
    }
}
