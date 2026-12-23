package io.github.hakjuoh.protege_mcp.template.ir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.core.owl.StructuredAxiomType;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.TemplateSource;

/**
 * Format-agnostic canonical intermediate representation (IR) of a parameterized ontology design
 * pattern separating schema (prefixes, parameters, entity slots, structured OWL 2 axioms, and
 * disjoint groups) from instance binding rows.
 */
public record PatternBundle(
        String id,
        String description,
        Map<String, String> prefixes,
        List<PatternParam> parameters,
        List<PatternEntitySlot> entities,
        List<Map<String, Object>> axioms,
        List<List<String>> disjointGroups,
        List<Map<String, Object>> instances
) {
    public static final String DEFAULT_ID = "unnamed-pattern";

    public record PatternParam(
            String name,
            String type,
            boolean required,
            boolean nonBlank,
            boolean multiValued,
            String defaultValue
    ) {
        public PatternParam {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Pattern parameter name must not be blank.");
            }
            name = name.trim();
            type = (type == null || type.isBlank()) ? "rdfs:Resource" : type.trim();
            defaultValue = (defaultValue == null || defaultValue.isBlank()) ? null : defaultValue;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("type", type);
            m.put("required", required);
            if (nonBlank) {
                m.put("non_blank", true);
            }
            if (multiValued) {
                m.put("multi_valued", true);
            }
            if (defaultValue != null) {
                m.put("default_value", defaultValue);
            }
            return m;
        }
    }

    public record PatternAnnotation(
            String property,
            String value,
            String valueIri,
            String lang,
            String datatype
    ) {
        public PatternAnnotation {
            if (property == null || property.isBlank()) {
                throw new IllegalArgumentException("Pattern annotation property must not be blank.");
            }
            property = property.trim();
            value = value == null ? null : value;
            valueIri = (valueIri == null || valueIri.isBlank()) ? null : valueIri.trim();
            lang = (lang == null || lang.isBlank()) ? null : lang.trim();
            datatype = (datatype == null || datatype.isBlank()) ? null : datatype.trim();
            if (value == null && valueIri == null) {
                throw new IllegalArgumentException("Pattern annotation must specify 'value' or 'value_iri'.");
            }
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("property", property);
            if (value != null) {
                m.put("value", value);
            }
            if (valueIri != null) {
                m.put("value_iri", valueIri);
            }
            if (lang != null) {
                m.put("lang", lang);
            }
            if (datatype != null) {
                m.put("datatype", datatype);
            }
            return m;
        }
    }

    public record PatternEntitySlot(
            String role,
            String entityType,
            String iri,
            String localName,
            String label,
            String labelLang,
            boolean reuseIfExists,
            List<PatternAnnotation> annotations
    ) {
        public PatternEntitySlot {
            if (role == null || role.isBlank()) {
                throw new IllegalArgumentException("Pattern entity slot role must not be blank.");
            }
            role = role.trim();
            entityType = normalizeEntityType(entityType);
            iri = blankToNull(iri);
            localName = blankToNull(localName);
            label = blankToNull(label);
            labelLang = blankToNull(labelLang);
            annotations = annotations == null ? List.of() : List.copyOf(annotations);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("role", role);
            m.put("type", entityType);
            if (iri != null) {
                m.put("iri", iri);
            }
            if (localName != null) {
                m.put("local_name", localName);
            }
            if (label != null) {
                m.put("label", label);
            }
            if (labelLang != null) {
                m.put("label_lang", labelLang);
            }
            if (!reuseIfExists) {
                m.put("reuse_if_exists", false);
            }
            if (!annotations.isEmpty()) {
                m.put("annotations", annotations.stream().map(PatternAnnotation::toMap).toList());
            }
            return m;
        }
    }

    public PatternBundle {
        id = (id == null || id.isBlank()) ? DEFAULT_ID : id.trim();
        description = blankToNull(description);
        prefixes = prefixes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(prefixes));
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
        entities = entities == null ? List.of() : List.copyOf(entities);
        axioms = axioms == null ? List.of() : copyMapList(axioms);
        disjointGroups = disjointGroups == null ? List.of()
                : disjointGroups.stream().map(List::copyOf).toList();
        instances = instances == null ? List.of() : copyMapList(instances);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        if (description != null) {
            m.put("description", description);
        }
        if (!prefixes.isEmpty()) {
            m.put("prefixes", new LinkedHashMap<>(prefixes));
        }
        if (!parameters.isEmpty()) {
            m.put("parameters", parameters.stream().map(PatternParam::toMap).toList());
        }
        if (!entities.isEmpty()) {
            m.put("entities", entities.stream().map(PatternEntitySlot::toMap).toList());
        }
        if (!axioms.isEmpty()) {
            m.put("axioms", copyMapList(axioms));
        }
        if (!disjointGroups.isEmpty()) {
            m.put("disjoint_groups", disjointGroups.stream().map(ArrayList::new).toList());
        }
        if (!instances.isEmpty()) {
            m.put("instances", copyMapList(instances));
        }
        return m;
    }

    public PatternBundle withInstances(List<Map<String, Object>> newInstances) {
        return new PatternBundle(id, description, prefixes, parameters, entities, axioms, disjointGroups,
                newInstances);
    }

    public PatternBundle withPrefixes(Map<String, String> mergedPrefixes) {
        return new PatternBundle(id, description, mergedPrefixes, parameters, entities, axioms, disjointGroups,
                instances);
    }

    public static PatternBundle fromMap(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("Pattern definition must be a non-empty object.");
        }
        String id = optStr(raw.get("id"));
        String description = optStr(raw.get("description"));
        Map<String, String> prefixes = new LinkedHashMap<>();
        if (raw.get("prefixes") instanceof Map<?, ?> pm) {
            for (Map.Entry<?, ?> e : pm.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    String key = k.endsWith(":") ? k.substring(0, k.length() - 1) : k;
                    prefixes.put(key.trim(), v.trim());
                }
            }
        }

        List<PatternParam> params = new ArrayList<>();
        for (Map<String, Object> p : objList(raw.get("parameters"))) {
            String name = reqStr(p.get("name"), "parameter.name");
            String type = optStr(p.get("type"));
            if (type == null) {
                type = optStr(p.get("kind"));
            }
            boolean required = p.get("required") == null || Boolean.TRUE.equals(p.get("required"));
            boolean nonBlank = Boolean.TRUE.equals(p.get("non_blank"));
            boolean multiValued = Boolean.TRUE.equals(p.get("multi_valued"));
            String def = optStr(p.get("default_value"));
            params.add(new PatternParam(name, type, required, nonBlank, multiValued, def));
        }

        List<PatternEntitySlot> entitySlots = new ArrayList<>();
        for (Map<String, Object> s : objList(raw.get("entities"))) {
            String role = reqStr(s.get("role"), "entity.role");
            String type = optStr(s.get("type"));
            if (type == null) {
                type = optStr(s.get("entity_type"));
            }
            String iri = optStr(s.get("iri"));
            String localName = optStr(s.get("local_name"));
            String label = optStr(s.get("label"));
            String labelLang = optStr(s.get("label_lang"));
            boolean reuseIfExists = s.get("reuse_if_exists") == null
                    || Boolean.TRUE.equals(s.get("reuse_if_exists"));
            List<PatternAnnotation> anns = new ArrayList<>();
            for (Map<String, Object> a : objList(s.get("annotations"))) {
                String prop = reqStr(a.get("property"), "annotation.property");
                String val = a.get("value") instanceof String sv ? sv : null;
                String valIri = optStr(a.get("value_iri"));
                String lang = optStr(a.get("lang"));
                String dt = optStr(a.get("datatype"));
                anns.add(new PatternAnnotation(prop, val, valIri, lang, dt));
            }
            entitySlots.add(new PatternEntitySlot(role, type, iri, localName, label, labelLang,
                    reuseIfExists, anns));
        }

        List<Map<String, Object>> axioms = objList(raw.get("axioms"));

        List<List<String>> disjointGroups = new ArrayList<>();
        if (raw.get("disjoint_groups") instanceof List<?> groups) {
            for (Object g : groups) {
                if (g instanceof List<?> items) {
                    List<String> row = new ArrayList<>();
                    for (Object item : items) {
                        if (item instanceof String s && !s.isBlank()) {
                            row.add(s.trim());
                        }
                    }
                    if (row.size() >= 2) {
                        disjointGroups.add(row);
                    }
                }
            }
        }

        List<Map<String, Object>> instances = objList(raw.get("instances"));

        return new PatternBundle(id, description, prefixes, params, entitySlots, axioms, disjointGroups,
                instances);
    }

    public static String normalizeEntityType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "class";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "class", "object_property", "data_property", "annotation_property", "individual", "datatype" -> norm;
            case "named_individual" -> "individual";
            case "datatype_property" -> "data_property";
            default -> throw new IllegalArgumentException("Unsupported entity type in pattern: " + raw);
        };
    }

    private static List<Map<String, Object>> copyMapList(List<Map<String, Object>> in) {
        List<Map<String, Object>> out = new ArrayList<>(in.size());
        for (Map<String, Object> m : in) {
            out.add(Collections.unmodifiableMap(deepCopyMap(m)));
        }
        return Collections.unmodifiableList(out);
    }

    private static Map<String, Object> deepCopyMap(Map<?, ?> in) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : in.entrySet()) {
            if (e.getKey() instanceof String k) {
                out.put(k, deepCopyValue(e.getValue()));
            }
        }
        return out;
    }

    private static Object deepCopyValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            return Collections.unmodifiableMap(deepCopyMap(m));
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object item : l) {
                out.add(deepCopyValue(item));
            }
            return Collections.unmodifiableList(out);
        }
        return v;
    }

    private static List<Map<String, Object>> objList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                out.add(deepCopyMap(m));
            }
        }
        return out;
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String optStr(Object raw) {
        return raw instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static final ObjectMapper CANONICAL_JSON = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    /** Compute a deterministic SHA-256 hex digest over this bundle's canonical JSON form. */
    public String canonicalDigest() {
        try {
            byte[] canonical = CANONICAL_JSON.writeValueAsBytes(toMap());
            return TemplateSource.sha256Hex(canonical);
        } catch (IOException e) {
            return TemplateSource.sha256Hex(toMap().toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Validate that every axiom entry in {@code bundle} declares a recognized {@code axiom_type}. */
    public static void validateAxioms(PatternBundle bundle, List<TemplateDiagnostic> diagnostics) {
        if (bundle == null || bundle.axioms().isEmpty()) {
            return;
        }
        int idx = 0;
        for (Map<String, Object> axSpec : bundle.axioms()) {
            idx++;
            Object rawType = axSpec.get("axiom_type");
            if (!(rawType instanceof String axType) || axType.isBlank()) {
                diagnostics.add(TemplateDiagnostic.error("missing_axiom_type",
                        "Pattern axiom #" + idx + " must declare 'axiom_type' (e.g. 'subclass_of', "
                                + "'equivalent_classes', 'disjoint_classes', 'annotation_assertion').",
                        idx, 1));
                continue;
            }
            if (StructuredAxiomType.parse(axType) == null) {
                diagnostics.add(TemplateDiagnostic.error("unknown_axiom_type",
                        "Pattern axiom #" + idx + " has unknown axiom_type '" + axType + "'.",
                        idx, 1));
            }
        }
    }

    private static String reqStr(Object raw, String field) {
        String s = optStr(raw);
        if (s == null) {
            throw new IllegalArgumentException("Missing required pattern field: " + field);
        }
        return s;
    }
}
