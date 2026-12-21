package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

import java.util.List;

/**
 * Toolkit-agnostic gateway for interactive Assistant confirmations, narrow capability escalation
 * prompts, and structured multi-option user choices.
 */
public interface InteractivePromptGateway {

    enum WriteDecision {
        ALLOW_ONCE,
        ALLOW_TURN,
        DENY,
        TIMED_OUT
    }

    enum CapabilityDecision {
        ALLOW_ONCE,
        ALLOW_SESSION,
        DENY,
        TIMED_OUT
    }

    record ChoiceOption(String id, String label, String description) {
    }

    record ChoiceRequest(
            String question,
            List<ChoiceOption> options,
            boolean allowCustom,
            String defaultOption) {
    }

    record ChoiceResponse(
            boolean answered,
            String selectedId,
            String selectedLabel,
            String customText,
            String reason) {
    }

    boolean handles(AuthenticatedPrincipal principal);

    WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary);

    CapabilityDecision confirmCapability(
            AuthenticatedPrincipal principal,
            String capability,
            String target,
            String reason);

    ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request);

    default void cancelPendingForGrant(String grantId) {}

    default void cancelAllPending() {}

    default void notifyGrantStateChanged() {}
}
