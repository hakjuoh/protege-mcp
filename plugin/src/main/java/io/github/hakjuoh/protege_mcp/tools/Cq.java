package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Shared constants and a small JSON helper for the competency-question subsystem: the
 * ROBOT-compatible SPARQL directory convention id and default folder name.
 */
final class Cq {

    private Cq() {
    }

    static final String CONV_ROBOT =
            io.github.hakjuoh.protege_mcp.core.qc.ValidationAssetLoader.ROBOT;

    /** The default writer's query folder next to the ontology document. */
    static final String DIR = "cqs";

    static final JsonIo JSON = new JsonIo();

    /** A minimal JSON reader/writer over Jackson; never leaks a checked exception. */
    static final class JsonIo {
        private final ObjectMapper mapper = new ObjectMapper();

        private JsonIo() {
        }

        /** Parse {@code json} to a generic tree ({@code Map}/{@code List}/scalars), or {@code null} on error. */
        Object readOrNull(String json) {
            if (json == null || json.trim().isEmpty()) {
                return null;
            }
            try {
                return mapper.readValue(json, Object.class);
            } catch (RuntimeException | IOException e) {
                return null;
            }
        }

        /** Compact JSON for {@code value}, or {@code ""} on failure (used in {@code .rq} header comments). */
        String toJsonOrEmpty(Object value) {
            try {
                return mapper.writeValueAsString(value);
            } catch (JsonProcessingException e) {
                return "";
            }
        }
    }
}
