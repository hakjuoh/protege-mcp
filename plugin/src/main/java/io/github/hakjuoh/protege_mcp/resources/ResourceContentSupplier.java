package io.github.hakjuoh.protege_mcp.resources;

/**
 * Supplies the text content for an MCP resource — the resource-side analogue of
 * {@link io.github.hakjuoh.protege_mcp.prompts.PromptTemplate}.
 */
@FunctionalInterface
public interface ResourceContentSupplier {

    /** Read the resource text content. */
    String read();
}
