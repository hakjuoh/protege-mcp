package io.github.hakjuoh.protege_mcp.plugins;

import java.util.Objects;

import org.osgi.framework.Bundle;

/**
 * Runtime context supplied to an {@link ExternalPluginBridge} when probing or invoking its target
 * plugin bundle.
 */
public final class PluginBridgeContext {

    private final boolean osgiAvailable;
    private final Bundle bundle;
    private final OsgiBridgeInvoker invoker;

    public PluginBridgeContext(boolean osgiAvailable, Bundle bundle, OsgiBridgeInvoker invoker) {
        this.osgiAvailable = osgiAvailable;
        this.bundle = bundle;
        this.invoker = Objects.requireNonNull(invoker, "invoker");
    }

    public boolean osgiAvailable() {
        return osgiAvailable;
    }

    public Bundle bundle() {
        return bundle;
    }

    public OsgiBridgeInvoker invoker() {
        return invoker;
    }

    public Class<?> loadClass(String className) throws ClassNotFoundException {
        if (bundle == null) {
            throw new ClassNotFoundException("No OSGi bundle matched for " + className);
        }
        return invoker.loadClass(bundle, className);
    }
}
