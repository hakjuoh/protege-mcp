package io.github.hakjuoh.protege_mcp.prompts;

import io.github.hakjuoh.protege_mcp.core.prompts.PromptDefinitions;

/**
 * Registers the shared Protégé-free {@link PromptDefinitions} into the plugin's
 * {@link PromptRegistry} so both live and headless servers expand the exact same prompt templates.
 */
public final class Prompts {

    private Prompts() {
    }

    public static void register(PromptRegistry prompts) {
        for (PromptDefinitions.Definition definition : PromptDefinitions.all()) {
            prompts.prompt(definition.name(), definition::render);
        }
    }

    @SuppressWarnings("unused")
    private static String str(java.util.Map<String, Object> args, String key, String fallback) {
        return PromptDefinitions.str(args, key, fallback);
    }
}
