package io.github.hakjuoh.protege_mcp.plugins;

import java.util.List;

import org.osgi.framework.Bundle;

/**
 * Common Service Provider Interface (SPI) for integrating optional external Protégé plugins with
 * {@code protege-mcp} without hard compile-time or OSGi {@code Import-Package} dependencies.
 *
 * <p>Future plugin integrations (e.g. Cellfie, Snap-SPARQL, visualization/debuggers) implement
 * this interface and register in {@link PluginBridgeRegistry} so discovery ({@code list_plugins}),
 * lifecycle probing, TCCL switching, timeout guards, and ontology snapshot isolation are shared
 * uniformly across every plugin bridge.
 */
public interface ExternalPluginBridge {

    /** Stable lowercase bridge identifier (e.g. {@code "swrltab"}). */
    String id();

    /** Human-readable plugin bridge name (e.g. {@code "SWRLTab Plugin Bridge"}). */
    String displayName();

    /** Human-readable name of the external Protégé plugin required by this bridge (e.g. {@code "SWRLTab Plugin (swrltab-plugin)"}). */
    default String targetPluginName() {
        return displayName();
    }

    /** Expected OSGi symbolic name of the target Protégé plugin bundle (e.g. {@code "swrltab-plugin"}). */
    default String expectedBundleSymbolicName() {
        return id();
    }

    /** Concise summary of what capabilities this bridge unlocks when the target plugin is installed. */
    String description();

    /** Plain-language summary of what features require this external plugin. */
    default String requiredFor() {
        return description();
    }

    /** Capability tags unlocked by this bridge (e.g. {@code "swrl:execute"}, {@code "sqwrl:query"}). */
    List<String> capabilities();

    /** MCP tool wire names powered by this bridge (e.g. {@code "run_swrl_rules"}, {@code "run_sqwrl_query"}). */
    List<String> mcpTools();

    /** Return true if {@code bundle} is the installed OSGi bundle targeted by this bridge. */
    boolean matches(Bundle bundle);

    /**
     * Probe whether the matched bundle is active/resolved and exposes the expected runtime API.
     * Never throws on missing or incompatible bundles; returns a structured {@link BridgeProbeResult}.
     */
    BridgeProbeResult probe(PluginBridgeContext context);

    /**
     * Optional one-time asynchronous warm-up hook invoked on a low-priority background daemon
     * thread after Protégé attaches so heavy embedded engines (such as Drools/ECJ/MVEL) pay
     * classloading and rule-compiler initialization before the first interactive user request.
     * Implementations must be idempotent and never throw.
     */
    default void warmUp(PluginBridgeContext context) {
        // No-op by default.
    }
}
