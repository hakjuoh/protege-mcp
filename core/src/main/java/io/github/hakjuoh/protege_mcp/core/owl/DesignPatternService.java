package io.github.hakjuoh.protege_mcp.core.owl;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;
import org.yaml.snakeyaml.LoaderOptions;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;

/**
 * Ontology-agnostic declarative design-pattern (ODP) engine supporting:
 * <ul>
 *   <li>{@code compile}: parameterized multi-entity, multi-axiom compilation into normalized change
 *       operations with pre-flight entity reuse &amp; lexical similarity analysis.</li>
 *   <li>{@code extract}: read-only motif extraction from seed entities into a reusable declarative
 *       pattern definition.</li>
 * </ul>
 */
public final class DesignPatternService {

    public static final int MAX_PATTERN_BYTES = 1_048_576;
    private static final int MAX_OPERATIONS = 2_000;
    private static final int MAX_SIMILAR_PER_SLOT = 5;
    private static final double SIMILARITY_THRESHOLD = 0.5;
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([^}]+)\\}\\}");
    private static final ObjectMapper YAML_OR_JSON = createYamlMapper();

    private DesignPatternService() {
    }

    public record CompiledPattern(
            String patternId,
            String patternDigest,
            List<Map<String, Object>> operations,
            List<Map<String, Object>> reusedEntities,
            List<Map<String, Object>> mintedEntities,
            List<Map<String, Object>> existingSimilarEntities,
            boolean reviewRequired) {
    }

    public static Map<String, Object> parsePatternBytes(byte[] bytes, String sourceLabel) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Pattern source is empty: " + sourceLabel);
        }
        if (bytes.length > MAX_PATTERN_BYTES) {
            throw new IllegalArgumentException("Pattern source exceeds maximum size of "
                    + MAX_PATTERN_BYTES + " bytes.");
        }
        try (var parser = YAML_OR_JSON.getFactory().createParser(bytes)) {
            while (parser.nextToken() != null) {
                if (parser instanceof YAMLParser yp && yp.isCurrentAlias()) {
                    throw new IOException("YAML aliases are not supported in design pattern definitions.");
                }
            }
        }
        Map<String, Object> parsed = YAML_OR_JSON.readValue(
                bytes, new TypeReference<LinkedHashMap<String, Object>>() { });
        if (parsed == null || parsed.isEmpty()) {
            throw new IllegalArgumentException("Pattern definition must be a non-empty object.");
        }
        return parsed;
    }

    public static CompiledPattern compile(
            OWLOntology active,
            Map<String, Object> pattern,
            Map<String, String> bindings,
            Map<String, String> prefixMap,
            String targetOntologyRef) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (pattern == null || pattern.isEmpty()) {
            throw new IllegalArgumentException("pattern definition must not be empty");
        }
        String patternId = optStr(pattern.get("id"));
        if (patternId == null) {
            patternId = "unnamed-pattern";
        }

        Map<String, String> effectiveBindings = resolveBindings(pattern, bindings);
        Set<OWLOntology> closure = active.getImportsClosure();
        String activeNs = defaultNamespace(active);
        ClosureIndex index = ClosureIndex.build(closure, prefixMap);

        List<Map<String, Object>> entitySlots = objList(pattern.get("entities"));
        Map<String, String> slotIris = new LinkedHashMap<>();
        List<Map<String, Object>> reusedEntities = new ArrayList<>();
        List<Map<String, Object>> mintedEntities = new ArrayList<>();
        List<Map<String, Object>> similarEntities = new ArrayList<>();
        List<Map<String, Object>> ops = new ArrayList<>();

        for (Map<String, Object> slot : entitySlots) {
            String role = reqStr(slot.get("role"), "entity.role");
            String type = normalizeEntityType(optStr(slot.get("type")));
            String iriTemplate = optStr(slot.get("iri"));
            String localTemplate = optStr(slot.get("local_name"));
            String labelTemplate = optStr(slot.get("label"));
            boolean reuseIfExists = slot.get("reuse_if_exists") == null
                    || Boolean.TRUE.equals(slot.get("reuse_if_exists"));

            String resolvedLabel = labelTemplate == null ? null : substitute(labelTemplate, effectiveBindings, slotIris);
            String resolvedIri = null;
            if (iriTemplate != null) {
                resolvedIri = expandIriOrCurie(substitute(iriTemplate, effectiveBindings, slotIris), activeNs, prefixMap);
            } else if (localTemplate != null) {
                String local = sanitizeLocal(substitute(localTemplate, effectiveBindings, slotIris));
                resolvedIri = activeNs + local;
            } else if (resolvedLabel != null) {
                resolvedIri = activeNs + sanitizeLocal(resolvedLabel);
            } else {
                throw new IllegalArgumentException("Entity slot '" + role + "' must specify iri, local_name, or label.");
            }

            if (resolvedIri.endsWith("#") || resolvedIri.endsWith("/") || resolvedIri.endsWith(":")) {
                throw new IllegalArgumentException("Entity slot '" + role + "' resolves to '" + resolvedIri
                        + "', which has no local name (nothing usable was left after sanitizing); give the slot an "
                        + "explicit 'iri' or 'local_name'.");
            }
            for (Map.Entry<String, String> earlier : slotIris.entrySet()) {
                if (earlier.getValue().equals(resolvedIri) && !earlier.getKey().equals(role)) {
                    throw new IllegalArgumentException("Entity slots '" + earlier.getKey() + "' and '" + role
                            + "' resolve to the same IRI '" + resolvedIri + "'; they would collapse into one "
                            + "entity. Give them distinct 'iri' or 'local_name' values.");
                }
            }

            OWLEntity existing = null;
            if (reuseIfExists) {
                existing = index.findExact(type, resolvedIri, resolvedLabel);
            }

            if (existing != null) {
                String existingIri = existing.getIRI().toString();
                slotIris.put(role, existingIri);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("role", role);
                row.put("iri", existingIri);
                row.put("entity_type", type);
                String existingLabel = HeadlessEntitySupport.preferredLabel(existing, closure);
                if (existingLabel != null) {
                    row.put("label", existingLabel);
                }
                reusedEntities.add(row);
            } else {
                slotIris.put(role, resolvedIri);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("role", role);
                row.put("iri", resolvedIri);
                row.put("entity_type", type);
                if (resolvedLabel != null) {
                    row.put("label", resolvedLabel);
                }
                mintedEntities.add(row);

                similarEntities.addAll(index.findSimilar(role, resolvedLabel, IriNames.localName(resolvedIri)));

                Map<String, Object> declOp = new LinkedHashMap<>();
                declOp.put("op", "add");
                declOp.put("axiom_type", "declaration");
                declOp.put("entity_type", type);
                declOp.put("entity", resolvedIri);
                attachTargetOnt(declOp, targetOntologyRef);
                addOpBounded(ops, declOp);

                if (resolvedLabel != null && !resolvedLabel.isBlank()) {
                    Map<String, Object> labelOp = new LinkedHashMap<>();
                    labelOp.put("op", "add");
                    labelOp.put("axiom_type", "annotation_assertion");
                    labelOp.put("subject", resolvedIri);
                    labelOp.put("property", "rdfs:label");
                    labelOp.put("value", resolvedLabel);
                    attachTargetOnt(labelOp, targetOntologyRef);
                    addOpBounded(ops, labelOp);
                }

                for (Map<String, Object> ann : objList(slot.get("annotations"))) {
                    Map<String, Object> annOp = new LinkedHashMap<>();
                    annOp.put("op", "add");
                    annOp.put("axiom_type", "annotation_assertion");
                    annOp.put("subject", resolvedIri);
                    annOp.put("property", substitute(reqStr(ann.get("property"), "annotation.property"),
                            effectiveBindings, slotIris));
                    annOp.put("value", substitute(reqStr(ann.get("value"), "annotation.value"),
                            effectiveBindings, slotIris));
                    String lang = optStr(ann.get("lang"));
                    if (lang != null) annOp.put("lang", lang);
                    String dt = optStr(ann.get("datatype"));
                    if (dt != null) annOp.put("datatype", dt);
                    attachTargetOnt(annOp, targetOntologyRef);
                    addOpBounded(ops, annOp);
                }
            }
        }

        for (Map<String, Object> axSpec : objList(pattern.get("axioms"))) {
            Map<String, Object> op = new LinkedHashMap<>();
            op.put("op", "add");
            for (Map.Entry<String, Object> entry : axSpec.entrySet()) {
                String key = entry.getKey();
                Object val = substituteRecursive(entry.getValue(), effectiveBindings, slotIris);
                op.put(key, val);
            }
            if (!op.containsKey("axiom_type")) {
                throw new IllegalArgumentException("Every pattern axiom must declare 'axiom_type'.");
            }
            attachTargetOnt(op, targetOntologyRef);
            addOpBounded(ops, op);
        }

        if (pattern.get("disjoint_groups") instanceof List<?> groups) {
            for (Object gObj : groups) {
                if (!(gObj instanceof List<?> rawGroup) || rawGroup.size() < 2) {
                    continue;
                }
                List<String> resolvedClasses = new ArrayList<>();
                for (Object item : rawGroup) {
                    if (item instanceof String s && !s.isBlank()) {
                        resolvedClasses.add(substitute(s, effectiveBindings, slotIris));
                    }
                }
                if (resolvedClasses.size() >= 2) {
                    Map<String, Object> djOp = new LinkedHashMap<>();
                    djOp.put("op", "add");
                    djOp.put("axiom_type", "disjoint_classes");
                    djOp.put("classes", resolvedClasses);
                    attachTargetOnt(djOp, targetOntologyRef);
                    addOpBounded(ops, djOp);
                }
            }
        }

        if (ops.isEmpty()) {
            throw new IllegalArgumentException("Pattern compiled to zero operations.");
        }

        String digest = computeDigest(patternId, ops);
        boolean reviewRequired = !similarEntities.isEmpty();
        return new CompiledPattern(
                patternId,
                digest,
                Collections.unmodifiableList(ops),
                Collections.unmodifiableList(reusedEntities),
                Collections.unmodifiableList(mintedEntities),
                Collections.unmodifiableList(similarEntities),
                reviewRequired);
    }

    public static Map<String, Object> extractPattern(
            OWLOntology active,
            List<OWLEntity> seedEntities,
            int depth) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (seedEntities == null || seedEntities.isEmpty()) {
            throw new IllegalArgumentException("Provide 1 to 20 seed_entities for pattern extraction.");
        }
        int clampedDepth = Math.max(1, Math.min(2, depth));
        Set<OWLOntology> closure = active.getImportsClosure();

        Set<OWLEntity> motifEntities = new LinkedHashSet<>(seedEntities);
        if (clampedDepth > 1) {
            Set<OWLEntity> frontier = new LinkedHashSet<>(seedEntities);
            for (OWLEntity e : frontier) {
                if (e.isOWLClass()) {
                    for (OWLClassExpression sup : EntitySearcher.getSuperClasses(e.asOWLClass(), closure)) {
                        for (OWLEntity ref : sup.getSignature()) {
                            if (!ref.isBuiltIn()) {
                                motifEntities.add(ref);
                            }
                        }
                    }
                }
            }
        }

        Map<String, String> roleByIri = new LinkedHashMap<>();
        List<Map<String, Object>> entitySpecs = new ArrayList<>();
        List<Map<String, Object>> paramSpecs = new ArrayList<>();
        int idx = 1;
        for (OWLEntity e : motifEntities) {
            String iri = e.getIRI().toString();
            String role = "slot_" + idx;
            String paramName = "name_" + idx;
            roleByIri.put(iri, role);

            String label = HeadlessEntitySupport.preferredLabel(e, closure);
            String local = IriNames.localName(iri);

            Map<String, Object> param = new LinkedHashMap<>();
            param.put("name", paramName);
            param.put("required", true);
            param.put("default_value", label != null ? label : local);
            paramSpecs.add(param);

            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("role", role);
            slot.put("type", entityTypeWireName(e));
            slot.put("local_name", "{{" + paramName + "}}");
            slot.put("label", "{{" + paramName + "}}");
            slot.put("reuse_if_exists", true);
            entitySpecs.add(slot);
            idx++;
        }

        List<Map<String, Object>> axiomSpecs = new ArrayList<>();
        Set<String> seenAxiomKeys = new LinkedHashSet<>();
        for (OWLEntity e : motifEntities) {
            if (!e.isOWLClass()) {
                continue;
            }
            OWLClass cls = e.asOWLClass();
            String subRole = roleByIri.get(cls.getIRI().toString());
            for (OWLOntology ont : closure) {
                for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                    OWLClassExpression sup = ax.getSuperClass();
                    if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                        String supIri = sup.asOWLClass().getIRI().toString();
                        String supRef = roleByIri.containsKey(supIri)
                                ? "{{@" + roleByIri.get(supIri) + "}}"
                                : supIri;
                        String key = "sc|" + subRole + "|" + supRef;
                        if (seenAxiomKeys.add(key)) {
                            axiomSpecs.add(Map.of(
                                    "axiom_type", "subclass_of",
                                    "sub", "{{@" + subRole + "}}",
                                    "super", supRef));
                        }
                    } else if (sup.isAnonymous()) {
                        String manchester = LogicalRenderingService.renderAxiom(ax, closure).get("manchester") + "";
                        String replaced = replaceIrisWithSlots(manchester, motifEntities, roleByIri, closure);
                        String superExpr = extractManchesterRhs(replaced);
                        if (superExpr != null && !superExpr.isBlank()) {
                            String key = "sc_expr|" + subRole + "|" + superExpr;
                            if (seenAxiomKeys.add(key)) {
                                axiomSpecs.add(Map.of(
                                        "axiom_type", "subclass_of",
                                        "sub", "{{@" + subRole + "}}",
                                        "super", superExpr));
                            }
                        }
                    }
                }
                for (OWLEquivalentClassesAxiom eq : ont.getEquivalentClassesAxioms(cls)) {
                    for (OWLClassExpression other : eq.getClassExpressions()) {
                        if (!other.equals(cls) && other.isAnonymous()) {
                            String rendered = HeadlessEntitySupport.renderObject(other, closure);
                            String expr = replaceIrisWithSlots(rendered, motifEntities, roleByIri, closure);
                            String key = "eq|" + subRole + "|" + expr;
                            if (seenAxiomKeys.add(key)) {
                                axiomSpecs.add(Map.of(
                                        "axiom_type", "equivalent_classes",
                                        "classes", List.of("{{@" + subRole + "}}", expr)));
                            }
                        }
                    }
                }
            }
        }

        List<List<String>> disjointGroups = new ArrayList<>();
        for (OWLOntology ont : closure) {
            for (OWLDisjointClassesAxiom dj : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
                List<String> matched = new ArrayList<>();
                for (OWLClassExpression ce : dj.getClassExpressions()) {
                    if (!ce.isAnonymous() && roleByIri.containsKey(ce.asOWLClass().getIRI().toString())) {
                        matched.add("{{@" + roleByIri.get(ce.asOWLClass().getIRI().toString()) + "}}");
                    }
                }
                if (matched.size() >= 2) {
                    disjointGroups.add(matched);
                }
            }
        }

        Map<String, Object> extracted = new LinkedHashMap<>();
        extracted.put("id", "extracted-motif");
        extracted.put("parameters", paramSpecs);
        extracted.put("entities", entitySpecs);
        extracted.put("axioms", axiomSpecs);
        if (!disjointGroups.isEmpty()) {
            extracted.put("disjoint_groups", disjointGroups);
        }
        return extracted;
    }

    private static String replaceIrisWithSlots(String text, Set<OWLEntity> motifEntities,
            Map<String, String> roleByIri, Set<OWLOntology> closure) {
        // name -> slot token for every motif entity (full IRI and rendered name).
        Map<String, String> tokenByName = new LinkedHashMap<>();
        for (OWLEntity e : motifEntities) {
            String roleToken = "{{@" + roleByIri.get(e.getIRI().toString()) + "}}";
            tokenByName.put(e.getIRI().toString(), roleToken);
            String rendered = HeadlessEntitySupport.renderObject(e, closure);
            if (!rendered.isBlank()) {
                tokenByName.putIfAbsent(rendered, roleToken);
            }
        }
        if (tokenByName.isEmpty()) {
            return text;
        }
        // One pass, longest name first, whole tokens only: a raw per-entity String.replace turned
        // 'hasPart' into 'has{{@slot}}' when Part was a motif entity, depended on set iteration order,
        // and could rewrite text inside an already-inserted slot token.
        List<String> names = new ArrayList<>(tokenByName.keySet());
        names.sort((x, y) -> y.length() != x.length() ? y.length() - x.length() : x.compareTo(y));
        StringBuilder alternation = new StringBuilder();
        for (String name : names) {
            if (alternation.length() > 0) {
                alternation.append('|');
            }
            alternation.append(java.util.regex.Pattern.quote(name));
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![\\p{L}\\p{N}_])(?:" + alternation + ")(?![\\p{L}\\p{N}_])")
                .matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(tokenByName.get(m.group())));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String extractManchesterRhs(String manchesterSubClass) {
        int idx = manchesterSubClass.indexOf(" SubClassOf ");
        if (idx >= 0) {
            return manchesterSubClass.substring(idx + " SubClassOf ".length()).trim();
        }
        return null;
    }

    private static Map<String, String> resolveBindings(Map<String, Object> pattern, Map<String, String> bindings) {
        Map<String, String> out = new LinkedHashMap<>();
        if (bindings != null) {
            out.putAll(bindings);
        }
        for (Map<String, Object> p : objList(pattern.get("parameters"))) {
            String name = reqStr(p.get("name"), "parameter.name");
            boolean required = p.get("required") == null || Boolean.TRUE.equals(p.get("required"));
            String val = out.get(name);
            if (val == null || val.isBlank()) {
                String def = optStr(p.get("default_value"));
                if (def != null) {
                    out.put(name, def);
                } else if (required) {
                    throw new IllegalArgumentException("Missing required pattern parameter: '" + name + "'.");
                }
            }
        }
        return out;
    }

    private static Object substituteRecursive(Object raw, Map<String, String> bindings,
            Map<String, String> slotIris) {
        if (raw instanceof String s) {
            return substitute(s, bindings, slotIris);
        }
        if (raw instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(substituteRecursive(item, bindings, slotIris));
            }
            return out;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() instanceof String k) {
                    out.put(k, substituteRecursive(e.getValue(), bindings, slotIris));
                }
            }
            return out;
        }
        return raw;
    }

    private static String substitute(String template, Map<String, String> bindings,
            Map<String, String> slotIris) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String replacement;
            if (key.startsWith("@")) {
                String role = key.substring(1);
                replacement = slotIris.get(role);
                if (replacement == null) {
                    throw new IllegalArgumentException("Unknown pattern entity slot '@" + role + "'.");
                }
            } else {
                replacement = bindings.get(key);
                if (replacement == null) {
                    throw new IllegalArgumentException("Unbound pattern parameter '{{" + key + "}}'.");
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String expandIriOrCurie(String ref, String defaultNs, Map<String, String> prefixMap) {
        String trimmed = ref.trim();
        if (trimmed.contains("://") || trimmed.startsWith("urn:")) {
            return trimmed;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0 && prefixMap != null) {
            String pfx = trimmed.substring(0, colon);
            String local = trimmed.substring(colon + 1);
            String ns = prefixMap.get(pfx);
            if (ns == null) {
                ns = prefixMap.get(pfx + ":");
            }
            if (ns != null) {
                return ns + local;
            }
        }
        return defaultNs + sanitizeLocal(trimmed);
    }

    private static String defaultNamespace(OWLOntology active) {
        IRI iri = active.getOntologyID().getOntologyIRI().orNull();
        if (iri == null) {
            return "https://example.org/ontology#";
        }
        String s = iri.toString();
        if (s.endsWith("#") || s.endsWith("/")) {
            return s;
        }
        return s + "#";
    }

    /**
     * Whitespace becomes '_' and anything that is not a letter, digit, '.', '_' or '-' is dropped. Unicode
     * letters/digits are KEPT: they are valid IRI characters, and stripping them reduced a label written in
     * Hangul/Kana/CJK/Cyrillic to the empty string (every such slot then minted the bare namespace IRI) and
     * mangled accented labels ("Café" became "Caf").
     */
    private static String sanitizeLocal(String raw) {
        return raw.trim().replaceAll("\\s+", "_").replaceAll("[^\\p{L}\\p{N}._-]", "");
    }

    private static String normalizeEntityType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "class";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "class", "object_property", "data_property", "annotation_property", "individual" -> norm;
            default -> throw new IllegalArgumentException("Unsupported entity type in pattern: " + raw);
        };
    }

    private static String entityTypeWireName(OWLEntity e) {
        if (e.isOWLClass()) return "class";
        if (e.isOWLObjectProperty()) return "object_property";
        if (e.isOWLDataProperty()) return "data_property";
        if (e.isOWLAnnotationProperty()) return "annotation_property";
        if (e.isOWLNamedIndividual()) return "individual";
        return "class";
    }

    private static void attachTargetOnt(Map<String, Object> op, String targetOntologyRef) {
        if (targetOntologyRef != null && !targetOntologyRef.isBlank()) {
            op.put("ontology", targetOntologyRef);
        }
    }

    private static void addOpBounded(List<Map<String, Object>> ops, Map<String, Object> op) {
        if (ops.size() >= MAX_OPERATIONS) {
            throw new IllegalArgumentException(
                    "Compiled pattern operations exceed the limit of " + MAX_OPERATIONS + ".");
        }
        ops.add(op);
    }

    private static String computeDigest(String patternId, List<Map<String, Object>> ops) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(patternId.getBytes(StandardCharsets.UTF_8));
            for (Map<String, Object> op : ops) {
                md.update(op.toString().getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static List<Map<String, Object>> objList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (e.getKey() instanceof String k) {
                        copy.put(k, e.getValue());
                    }
                }
                out.add(copy);
            }
        }
        return out;
    }

    private static String optStr(Object raw) {
        return raw instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static String reqStr(Object raw, String field) {
        String s = optStr(raw);
        if (s == null) {
            throw new IllegalArgumentException("Missing required pattern field: " + field);
        }
        return s;
    }

    private static ObjectMapper createYamlMapper() {
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setNestingDepthLimit(64);
        loaderOptions.setCodePointLimit(MAX_PATTERN_BYTES);
        YAMLFactory factory = YAMLFactory.builder()
                .loaderOptions(loaderOptions)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(64)
                        .maxStringLength(MAX_PATTERN_BYTES)
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        return new ObjectMapper(factory)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    private static final class ClosureIndex {
        private final Map<String, OWLEntity> byTypedIri = new LinkedHashMap<>();
        private final Map<String, OWLEntity> byTypedLabel = new LinkedHashMap<>();
        private final List<IndexedEntity> allEntities = new ArrayList<>();

        private record IndexedEntity(OWLEntity entity, String iri, String entityType,
                String label, Set<String> tokens) {
        }

        static ClosureIndex build(Set<OWLOntology> closure, Map<String, String> prefixMap) {
            ClosureIndex idx = new ClosureIndex();
            Set<OWLEntity> seen = new LinkedHashSet<>();
            for (OWLOntology ont : closure) {
                for (OWLEntity e : ont.getSignature()) {
                    if (e.isBuiltIn() || !seen.add(e)) {
                        continue;
                    }
                    String iri = e.getIRI().toString();
                    String type = entityTypeWireName(e);
                    idx.byTypedIri.putIfAbsent(type + "|" + iri, e);
                    String label = HeadlessEntitySupport.preferredLabel(e, closure);
                    if (label != null && !label.isBlank()) {
                        idx.byTypedLabel.putIfAbsent(type + "|" + label.trim().toLowerCase(Locale.ROOT), e);
                    }
                    Set<String> tokens = new LinkedHashSet<>();
                    tokenize(IriNames.localName(iri), tokens);
                    if (label != null) {
                        tokenize(label, tokens);
                    }
                    idx.allEntities.add(new IndexedEntity(e, iri, type, label, tokens));
                }
            }
            return idx;
        }

        OWLEntity findExact(String type, String iri, String label) {
            OWLEntity byIri = byTypedIri.get(type + "|" + iri);
            if (byIri != null) {
                return byIri;
            }
            if (label != null && !label.isBlank()) {
                return byTypedLabel.get(type + "|" + label.trim().toLowerCase(Locale.ROOT));
            }
            return null;
        }

        List<Map<String, Object>> findSimilar(String role, String label, String localName) {
            Set<String> queryTokens = new LinkedHashSet<>();
            if (label != null) tokenize(label, queryTokens);
            if (localName != null) tokenize(localName, queryTokens);
            if (queryTokens.isEmpty()) {
                return List.of();
            }
            List<Map<String, Object>> hits = new ArrayList<>();
            for (IndexedEntity cand : allEntities) {
                if (cand.tokens().isEmpty()) {
                    continue;
                }
                Set<String> intersection = new LinkedHashSet<>(queryTokens);
                intersection.retainAll(cand.tokens());
                if (intersection.isEmpty()) {
                    continue;
                }
                Set<String> union = new LinkedHashSet<>(queryTokens);
                union.addAll(cand.tokens());
                double jaccard = (double) intersection.size() / union.size();
                if (jaccard >= SIMILARITY_THRESHOLD) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("slot_role", role);
                    m.put("candidate_iri", cand.iri());
                    m.put("candidate_entity_type", cand.entityType());
                    if (cand.label() != null) {
                        m.put("candidate_label", cand.label());
                    }
                    m.put("overlap_tokens", List.copyOf(intersection));
                    hits.add(m);
                }
            }
            hits.sort(Comparator.comparing(m -> String.valueOf(m.get("candidate_iri"))));
            return hits.size() > MAX_SIMILAR_PER_SLOT ? hits.subList(0, MAX_SIMILAR_PER_SLOT) : hits;
        }

        private static void tokenize(String text, Set<String> out) {
            if (text == null || text.isBlank()) {
                return;
            }
            String splitCamel = text.replaceAll("([a-z])([A-Z])", "$1 $2");
            for (String tok : splitCamel.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                if (tok.length() >= 2) {
                    out.add(tok);
                }
            }
        }
    }
}
