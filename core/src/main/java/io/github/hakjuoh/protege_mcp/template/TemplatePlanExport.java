package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/** Deterministic plan fingerprint and bounded artifact-backed export helper for template compilation. */
public final class TemplatePlanExport {

    public static final int MAX_INLINE_OPERATIONS_WITH_ARTIFACT = 200;

    private static final ObjectMapper CANONICAL_MAPPER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final ObjectMapper PRETTY_MAPPER = new ObjectMapper();

    private TemplatePlanExport() {}

    public record Prepared(
            String planFingerprint,
            byte[] artifactBytes,
            List<Map<String, Object>> inlineOperations,
            boolean operationsTruncated
    ) {
        public Prepared {
            artifactBytes = artifactBytes == null ? null : artifactBytes.clone();
            inlineOperations = inlineOperations == null ? List.of() : List.copyOf(inlineOperations);
        }

        @Override
        public byte[] artifactBytes() {
            return artifactBytes == null ? null : artifactBytes.clone();
        }
    }

    public static Prepared prepare(
            String source,
            TemplateProfile profile,
            String templateDigest,
            TemplateCompiler.Result compiled,
            boolean artifactRequested) throws IOException {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(compiled, "compiled must not be null");

        Map<String, Object> canonicalPayload = new LinkedHashMap<>();
        canonicalPayload.put("source", source);
        canonicalPayload.put("format", profile.id());
        canonicalPayload.put("template_digest", templateDigest);
        canonicalPayload.put("compiler_version", compiled.compilerVersion());
        canonicalPayload.put("operations", compiled.operations());

        byte[] canonicalBytes = CANONICAL_MAPPER.writeValueAsBytes(canonicalPayload);
        String planFingerprint = TemplateSource.sha256Hex(canonicalBytes);

        byte[] artifactBytes = null;
        if (artifactRequested && compiled.success()) {
            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("plan_fingerprint", planFingerprint);
            artifact.put("source", source);
            artifact.put("format", profile.id());
            artifact.put("template_digest", templateDigest);
            artifact.put("compiler_version", compiled.compilerVersion());
            artifact.put("operations", compiled.operations());
            artifactBytes = PRETTY_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(artifact);
        }

        List<Map<String, Object>> ops = compiled.operations();
        boolean truncated = artifactRequested && compiled.success()
                && ops.size() > MAX_INLINE_OPERATIONS_WITH_ARTIFACT;
        List<Map<String, Object>> inlineOps = truncated
                ? ops.subList(0, MAX_INLINE_OPERATIONS_WITH_ARTIFACT)
                : ops;
        return new Prepared(planFingerprint, artifactBytes, inlineOps, truncated);
    }
}
