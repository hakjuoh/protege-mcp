package io.github.hakjuoh.protege_mcp.chat;

import java.util.List;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.config.McpConfig;

/**
 * Shared boilerplate for CLI-backed {@link ChatProvider} implementations: profile validation,
 * preference-backed display name, model/effort catalog lookup, and executable resolution.
 */
public abstract class BaseCliProvider implements ChatProvider {

    protected final ChatClientProfile profile;

    protected BaseCliProvider(ChatClientProfile profile, String expectedAdapterId, String providerClassName) {
        Objects.requireNonNull(profile, "profile");
        if (!expectedAdapterId.equals(profile.adapterId())) {
            throw new IllegalArgumentException(
                    providerClassName + " requires the " + expectedAdapterId + " adapter");
        }
        this.profile = profile;
    }

    @Override
    public final String id() {
        return profile.id();
    }

    @Override
    public final String displayName() {
        return ChatClientPreferences.displayName(McpConfig.prefs(), profile);
    }

    @Override
    public final boolean isAvailable() {
        return resolveExecutable() != null;
    }

    @Override
    public final List<String> listModels() {
        return new ChatClientModelCatalog(profile).pickerModels(McpConfig.prefs());
    }

    @Override
    public final List<String> reasoningEfforts() {
        return reasoningEfforts("");
    }

    @Override
    public final List<String> reasoningEfforts(String model) {
        return new ChatClientModelCatalog(profile).reasoningEfforts(McpConfig.prefs(), model);
    }

    @Override
    public final String defaultModel() {
        return "";
    }

    protected final String resolveExecutable() {
        String override = McpConfig.prefs().getString(
                ChatClientPreferences.executablePathPrefKey(profile.id()), "");
        return CliSupport.resolveExecutable(profile.executable(), override);
    }
}
