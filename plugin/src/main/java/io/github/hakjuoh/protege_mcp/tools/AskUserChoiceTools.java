package io.github.hakjuoh.protege_mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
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

    private final ToolContext ctx;

    AskUserChoiceTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new AskUserChoiceTools(ctx));
    }

    record ChoiceOptionInput(
            @Param(required = true, minLength = 1, maxLength = 120,
                    description = "Stable option identifier.")
            String id,

            @Param(required = true, minLength = 1, maxLength = 240,
                    description = "Human-readable option label.")
            String label,

            @Param(maxLength = 1000, description = "Optional explanatory description for the option.")
            String description) {
    }

    record AskUserChoiceInput(
            @Param(required = true, minLength = 1, maxLength = 2000,
                    description = "Clear question to present to the user.")
            String question,

            @Param(required = true, minItems = 2, maxItems = 10,
                    description = "Selectable choices presented to the user (2 to 10 options, each with an id and human-readable label).")
            List<ChoiceOptionInput> options,

            @JsonProperty("allow_custom")
            @Param(description = "Whether the user may enter a custom free-text response.")
            Boolean allowCustom,

            @JsonProperty("default_option")
            @Param(description = "Optional option id to highlight as default.")
            String defaultOption) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AskUserChoiceOutput(
            @Param(required = true, description = "True when the user selected an option or entered custom text.")
            boolean answered,

            @JsonProperty("selected_id")
            @Param(description = "Identifier of the selected option.")
            String selectedId,

            @JsonProperty("selected_label")
            @Param(description = "Display label of the selected option.")
            String selectedLabel,

            @JsonProperty("custom_text")
            @Param(description = "Custom free-text response when allow_custom=true and user entered custom text.")
            String customText,

            @Param(description = "Cancellation or dismissal reason when answered=false.")
            String reason) {
    }

    @McpTool(
            tool = BuiltInTool.ASK_USER_CHOICE,
            title = "Ask User Choice",
            description = "Present a structured multi-option question to the user in the "
                    + "Ontology Assistant and return the selected option or cancellation.",
            readOnly = true,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public AskUserChoiceOutput askUserChoice(AskUserChoiceInput input) {
        return Tools.unwrap(
                askUserChoice(ctx, ToolRegistry.currentExchange(), Tools.toArgMap(input)),
                AskUserChoiceOutput.class);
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
