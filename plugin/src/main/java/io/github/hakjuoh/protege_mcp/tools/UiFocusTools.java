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
            org.semanticweb.owlapi.model.OWLOntology active = mm.getActiveOntology();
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
                if (entity == null || (!entity.isBuiltIn() && !isEntityInClosure(active, entity))) {
                    return notFoundResult(gateway, mm,
                            "Entity '" + entityRef + "' was not found in the active imports closure.");
                }
            }
            OWLAxiom axiom = null;
            if (axiomType != null && !axiomType.isBlank()) {
                axiom = Axioms.build(mm, args);
                if (!isAxiomInClosure(active, axiom)) {
                    return notFoundResult(gateway, mm,
                            "Axiom of type '" + axiomType
                                    + "' is not asserted in the active imports closure.");
                }
            }
            return gateway.focus(mm, entity, axiom);
        }));
    }

    private static boolean isEntityInClosure(org.semanticweb.owlapi.model.OWLOntology active,
            OWLEntity entity) {
        if (active == null || entity == null) {
            return false;
        }
        for (org.semanticweb.owlapi.model.OWLOntology ont : active.getImportsClosure()) {
            if (ont.getEntitiesInSignature(entity.getIRI()).contains(entity)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAxiomInClosure(org.semanticweb.owlapi.model.OWLOntology active,
            OWLAxiom axiom) {
        if (active == null || axiom == null) {
            return false;
        }
        for (org.semanticweb.owlapi.model.OWLOntology ont : active.getImportsClosure()) {
            if (ont.containsAxiom(axiom) || ont.containsAxiomIgnoreAnnotations(axiom)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> notFoundResult(UiFocusGateway gateway,
            org.protege.editor.owl.model.OWLModelManager mm, String message) {
        boolean uiAvailable = Boolean.TRUE.equals(gateway.getSelection(mm).get("ui_available"));
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("action", "focus");
        out.put("ui_available", uiAvailable);
        out.put("focused", false);
        out.put("selected_entity", null);
        out.put("selected_axiom", null);
        out.put("message", message);
        return out;
    }
}
