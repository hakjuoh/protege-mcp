package io.github.hakjuoh.protege_mcp.tools;

import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

import org.protege.editor.owl.model.OWLModelManager;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Strategy binding a change-set preview to its replayable planner, optional custom rebase flow,
 * optional pre-commit guard, and optional post-commit hook.
 */
@FunctionalInterface
interface ChangeSetRecipe {

    ChangePlanner.Plan plan(OWLModelManager modelManager, Map<String, Object> replayArguments);

    default CallToolResult customRebase(
            ToolContext ctx,
            McpSyncServerExchange ex,
            ChangeSetStore.Entry source,
            DirectAccessPolicy.Rules rules,
            Map<String, Object> previewArguments) {
        return null;
    }

    default PreCommitConflict verifyBeforeCommit(ChangeSetStore.Entry entry, ProjectPolicy policy) {
        return null;
    }

    default void afterCommit(OWLModelManager modelManager, ChangeSetStore.Entry entry) {
    }

    record PreCommitConflict(String errorCode, Map<String, Object> details) {
    }

    static ChangeSetRecipe of(
            BiFunction<OWLModelManager, Map<String, Object>, ChangePlanner.Plan> planner) {
        return planner::apply;
    }

    static ChangeSetRecipe of(
            BiFunction<OWLModelManager, Map<String, Object>, ChangePlanner.Plan> planner,
            BiConsumer<OWLModelManager, ChangeSetStore.Entry> afterCommit) {
        return new ChangeSetRecipe() {
            @Override
            public ChangePlanner.Plan plan(OWLModelManager modelManager,
                    Map<String, Object> replayArguments) {
                return planner.apply(modelManager, replayArguments);
            }

            @Override
            public void afterCommit(OWLModelManager modelManager, ChangeSetStore.Entry entry) {
                afterCommit.accept(modelManager, entry);
            }
        };
    }
}
