package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boundedEnum;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableObject;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableString;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.stringWithDesc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for Protégé Desktop UI focus synchronization tools. */
public final class UiFocusToolSchemas {

    public static final Set<String> NAMES = Set.of("focus_entity_in_ui");

    private UiFocusToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Inspect or update the entity or axiom currently selected in Protégé Desktop's "
                + "active workspace UI. Pass action='get' to read the current GUI selection, "
                + "or action='focus' with entity (and optional axiom_type/axiom args) to "
                + "navigate Protégé's selection to that entity or axiom.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", boundedEnum(List.of("get", "focus"),
                "Action to perform: 'get' (default) reads current Protégé UI selection; "
                        + "'focus' selects the target entity/axiom in Protégé."));
        p.put("entity", stringWithDesc(1, 2048,
                "Target entity IRI, CURIE, or label when action='focus'."));
        p.put("entity_type", boundedEnum(
                List.of("class", "object_property", "data_property",
                        "annotation_property", "individual", "datatype"),
                "Optional entity type hint when resolving 'entity'."));
        p.put("axiom_type", stringWithDesc(1, 128,
                "Optional structured axiom_type (same schema as add_axiom) to highlight an axiom."));
        p.put("sub", stringWithDesc(1, 4096, "Optional SubClassOf subclass expression."));
        p.put("super", stringWithDesc(1, 4096, "Optional SubClassOf superclass expression."));
        p.put("classes", arrayWithDesc(string(1, 4096), 64,
                "Optional class expressions when highlighting an EquivalentClasses or DisjointClasses axiom."));
        p.put("class", stringWithDesc(1, 4096, "Optional ClassAssertion class expression."));
        p.put("individual", stringWithDesc(1, 2048, "Optional individual IRI/name."));
        p.put("property", stringWithDesc(1, 2048, "Optional property IRI/name."));
        p.put("super_property", stringWithDesc(1, 2048, "Optional super-property IRI/name."));
        p.put("subject", stringWithDesc(1, 2048, "Optional assertion subject."));
        p.put("object", stringWithDesc(1, 2048, "Optional assertion object."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", string(1, 32));
        p.put("ui_available", boolType());
        p.put("focused", boolType());
        p.put("selected_entity", nullableObject(Map.of(
                "iri", string(1, 4096),
                "entity_type", string(1, 64),
                "label", nullableString(0, 4096))));
        p.put("selected_axiom", nullableObject(Map.of(
                "axiom_type", string(1, 128),
                "manchester", string(0, 65536))));
        p.put("message", string(0, 4096));
        return object(p, List.of());
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown UI focus tool: " + name);
        }
    }
}
