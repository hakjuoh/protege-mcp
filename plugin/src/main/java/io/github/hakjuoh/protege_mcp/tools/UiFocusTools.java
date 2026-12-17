package io.github.hakjuoh.protege_mcp.tools;

import java.util.Locale;
import java.util.Map;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;

/**
 * Live Protégé Desktop selection &amp; navigation bridge ({@code focus_entity_in_ui}).
 */
final class UiFocusTools {

    private UiFocusTools() {
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("focus_entity_in_ui", (ex, req) -> execute(ctx, Tools.args(req)));
    }

    private static io.modelcontextprotocol.spec.McpSchema.CallToolResult execute(
            ToolContext ctx, Map<String, Object> args) {
        String rawAction = Tools.optString(args, "action");
        String action = rawAction == null || rawAction.isBlank()
                ? "get" : rawAction.trim().toLowerCase(Locale.ROOT);
        if (!"get".equals(action) && !"focus".equals(action)) {
            throw new ToolArgException("action must be 'get' or 'focus' (got '" + action + "').");
        }
        UiFocusGateway gateway = ctx.uiFocusGateway();
        if ("get".equals(action)) {
            return Tools.ok(ctx.access().compute(gateway::getSelection));
        }

        String entityRef = Tools.optString(args, "entity");
        String entityType = Tools.optString(args, "entity_type");
        String axiomType = Tools.optString(args, "axiom_type");
        if ((entityRef == null || entityRef.isBlank()) && (axiomType == null || axiomType.isBlank())) {
            throw new ToolArgException("action='focus' requires 'entity' or 'axiom_type'.");
        }

        return Tools.ok(ctx.access().compute(mm -> {
            OWLEntity entity = null;
            if (entityRef != null && !entityRef.isBlank()) {
                if (entityType != null && !entityType.isBlank()) {
                    entity = switch (entityType.trim().toLowerCase(Locale.ROOT)) {
                        case "class" -> EntityResolver.resolveClass(mm, entityRef, false);
                        case "object_property" -> EntityResolver.resolveObjectProperty(mm, entityRef, false);
                        case "data_property" -> EntityResolver.resolveDataProperty(mm, entityRef, false);
                        case "annotation_property" -> EntityResolver.resolveAnnotationProperty(mm, entityRef, false);
                        case "individual" -> EntityResolver.resolveIndividual(mm, entityRef, false);
                        case "datatype" -> EntityResolver.resolveDatatype(mm, entityRef);
                        default -> EntityResolver.findEntity(mm, entityRef, false);
                    };
                } else {
                    entity = EntityResolver.findEntity(mm, entityRef, false);
                }
                if (entity == null) {
                    throw new ToolArgException("No entity found for '" + entityRef
                            + "'. Use search_entities to discover IRIs.");
                }
            }
            OWLAxiom axiom = null;
            if (axiomType != null && !axiomType.isBlank()) {
                axiom = Axioms.build(mm, args);
            }
            return gateway.focus(mm, entity, axiom);
        }));
    }
}
