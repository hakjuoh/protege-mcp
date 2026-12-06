package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceOption;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceRequest;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceResponse;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Interactive multi-option prompt tool allowing the Ontology Assistant to ask the user a
 * structured question during a turn. Fails closed for non-interactive MCP clients.
 */
final class AskUserChoiceTools {

    private AskUserChoiceTools() {
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("ask_user_choice", (ex, req) -> askUserChoice(ctx, ex, Tools.args(req)));
    }

    static CallToolResult askUserChoice(
            ToolContext ctx, McpSyncServerExchange exchange, Map<String, Object> arguments) {
        String question = Tools.reqString(arguments, "question");
        if (question.isBlank()) {
            return Tools.error("'question' must be a non-empty string.");
        }
        Object rawOptions = arguments.get("options");
        if (!(rawOptions instanceof List<?> optionList)
                || optionList.size() < 2 || optionList.size() > 10) {
            return Tools.error("'options' must be an array of 2 to 10 option objects.");
        }
        List<ChoiceOption> options = new ArrayList<>(optionList.size());
        Set<String> seenIds = new LinkedHashSet<>();
        for (int i = 0; i < optionList.size(); i++) {
            Object item = optionList.get(i);
            if (!(item instanceof Map<?, ?> map)) {
                return Tools.error("options[" + i + "] must be an object with 'id' and 'label'.");
            }
            Object rawId = map.get("id");
            Object rawLabel = map.get("label");
            if (!(rawId instanceof String id) || id.isBlank()) {
                return Tools.error("options[" + i + "].id must be a non-empty string.");
            }
            if (!(rawLabel instanceof String label) || label.isBlank()) {
                return Tools.error("options[" + i + "].label must be a non-empty string.");
            }
            if (!seenIds.add(id)) {
                return Tools.error("Duplicate option id: '" + id + "'.");
            }
            Object rawDesc = map.get("description");
            String description = rawDesc instanceof String s && !s.isBlank() ? s : null;
            options.add(new ChoiceOption(id, label, description));
        }
        boolean allowCustom = Tools.optBool(arguments, "allow_custom", false);
        String defaultOption = null;
        if (arguments != null && arguments.get("default_option") != null) {
            Object rawDefault = arguments.get("default_option");
            if (!(rawDefault instanceof String s) || s.isBlank()) {
                return Tools.error(
                        "'default_option' must be a non-empty string matching one of the option ids.");
            }
            defaultOption = s;
        }
        if (defaultOption != null && !seenIds.contains(defaultOption)) {
            return Tools.error("'default_option' must match one of the option ids.");
        }

        AuthenticatedPrincipal principal = exchange == null
                ? null : DirectAccessPolicy.principal(exchange);
        InteractivePromptGateway gateway = ctx == null ? null : ctx.interactivePromptGateway();
        if (principal == null || gateway == null || !gateway.handles(principal)) {
            return Tools.error(
                    "ask_user_choice requires an active interactive Ontology Assistant session.");
        }

        ChoiceResponse response = gateway.askChoice(
                principal, new ChoiceRequest(question, List.copyOf(options), allowCustom, defaultOption));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("answered", response != null && response.answered());
        if (response != null && response.selectedId() != null) {
            out.put("selected_id", response.selectedId());
        }
        if (response != null && response.selectedLabel() != null) {
            out.put("selected_label", response.selectedLabel());
        }
        if (response != null && response.customText() != null) {
            out.put("custom_text", response.customText());
        }
        if (response != null && response.reason() != null) {
            out.put("reason", response.reason());
        }
        return Tools.ok(out);
    }
}
