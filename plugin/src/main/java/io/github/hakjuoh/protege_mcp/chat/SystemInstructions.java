package io.github.hakjuoh.protege_mcp.chat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.github.hakjuoh.protege_mcp.core.guides.ServerInstructions;

/**
 * Loads the global ontology development system instruction provided to in-app chat assistants,
 * composing the in-Protégé Assistant role framing with the shared {@link ServerInstructions}
 * core principles and on-demand guide resource index.
 */
public final class SystemInstructions {

    static final String RESOURCE = "/io/github/hakjuoh/protege_mcp/chat/system-instruction.md";

    private SystemInstructions() {}

    /**
     * Returns the global system instruction text framing the assistant's role across the
     * ontology development lifecycle and indexing the on-demand MCP guide resources.
     */
    public static String get() {
        return Holder.INSTANCE;
    }

    static String load(InputStream input) {
        if (input == null) {
            throw new IllegalStateException("System instruction resource is missing: " + RESOURCE);
        }
        try (input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read system instruction resource " + RESOURCE, e);
        }
    }

    private static final class Holder {
        private static final String INSTANCE = loadResource();

        private static String loadResource() {
            String preamble = load(SystemInstructions.class.getResourceAsStream(RESOURCE));
            return preamble + "\n\n" + ServerInstructions.sharedGuidance(GuideResources.specs());
        }
    }
}
