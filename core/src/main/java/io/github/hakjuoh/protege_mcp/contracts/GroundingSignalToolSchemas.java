package io.github.hakjuoh.protege_mcp.contracts;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for {@code export_grounding_signals}. */
public final class GroundingSignalToolSchemas {

    public static final String TOOL_NAME = "export_grounding_signals";
    public static final Set<String> NAMES = Set.of(TOOL_NAME);

    private GroundingSignalToolSchemas() {
    }

    public static String description() {
        return "Export deterministic, redacted, revision-bound grounding and class-minting "
                + "training signals as JSON Lines (dry_run=true by default).";
    }

    public static Map<String, Object> input(boolean policyPath) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("output", Map.of("type", "string", "minLength", 1, "maxLength", 4096,
                "description", "Optional project-confined JSONL output path."));
        if (policyPath) {
            properties.put("policy_path", Map.of("type", "string", "minLength", 1, "maxLength", 4096,
                    "description", "Optional explicit project policy path."));
        }
        properties.put("dry_run", Map.of("type", "boolean",
                "description", "When true (default), return the JSONL preview without writing."));
        properties.put("overwrite", Map.of("type", "boolean",
                "description", "Allow overwriting an existing output file."));
        properties.put("expected_target_digest", Map.of("type", "string",
                "pattern", "^sha256:[0-9a-f]{64}$",
                "description", "Required SHA-256 digest when overwriting an existing file."));
        properties.put("confirm", Map.of("type", "boolean",
                "description", "Required true when dry_run=false."));
        properties.put("signal_types", Map.of("type", "array",
                "items", Map.of("type", "string", "minLength", 1, "maxLength", 128),
                "maxItems", 64,
                "description", "Optional filter of signal_type values to include."));
        properties.put("since_sequence", Map.of("type", "integer", "minimum", 0,
                "description", "Return only records with sequence > since_sequence."));
        properties.put("since_export_digest", Map.of("type", "string",
                "pattern", "^sha256:[0-9a-f]{64}$",
                "description", "Skip emitting records if full store digest equals since_export_digest."));
        properties.put("reconcile_active", Map.of("type", "boolean",
                "description", "Reconcile positive signals against the active ontology, canonical SSSOM store, and compensating events, annotating still_active and inactive_reason (default false)."));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of());
        schema.put("additionalProperties", false);
        return schema;
    }

    public static Map<String, Object> output() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("dry_run", Map.of("type", "boolean"));
        properties.put("written", Map.of("type", "boolean"));
        properties.put("source_path", Map.of("type", "string", "minLength", 1, "maxLength", 4096));
        properties.put("output_path", Map.of("type", "string", "minLength", 1, "maxLength", 4096));
        properties.put("record_count", Map.of("type", "integer", "minimum", 0, "maximum", 50_000));
        properties.put("bytes", Map.of("type", "integer", "minimum", 0, "maximum", 16_777_216));
        properties.put("export_digest", Map.of("type", "string", "pattern", "^sha256:[0-9a-f]{64}$"));
        properties.put("counts_by_type", Map.of("type", "object",
                "additionalProperties", Map.of("type", "integer", "minimum", 0)));
        properties.put("jsonl", Map.of("type", "string"));
        properties.put("latest_sequence", Map.of("type", "integer", "minimum", 0));
        properties.put("reconciled", Map.of("type", "boolean"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("dry_run", "written", "source_path", "output_path",
                "record_count", "bytes", "export_digest", "counts_by_type"));
        schema.put("additionalProperties", false);
        return schema;
    }
}
