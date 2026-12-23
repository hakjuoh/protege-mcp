package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;

/** Delegates to the shared {@code core} {@link io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPatcher}. */
final class ProjectPolicyPatcher {

    private ProjectPolicyPatcher() {
    }

    static String apply(String yaml, Object rawPatch) throws IOException {
        return io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPatcher.apply(yaml, rawPatch);
    }
}
