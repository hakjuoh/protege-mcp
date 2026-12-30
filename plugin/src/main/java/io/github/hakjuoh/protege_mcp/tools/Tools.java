package io.github.hakjuoh.protege_mcp.tools;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLObjectProperty;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Shared helpers for the tool handlers: argument extraction, result/error construction,
 * exception-to-error guarding, and entity/IRI resolution + rendering.
 */
public final class Tools {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private Tools() {
    }

    /**
     * Unwrap a {@link CallToolResult} produced by an internal helper into a typed output record.
     * If {@code result} is an error result, rethrows a canonical {@link ToolArgException} preserving
     * its {@code code}, {@code message}, {@code details}, and {@code retryable} metadata.
     */
    @SuppressWarnings("unchecked")
    public static <T> T unwrap(CallToolResult result, Class<T> outputType) {
        if (result == null) {
            throw new ToolArgException("internal_error", "Tool produced no result.", Map.of(), false);
        }
        if (Boolean.TRUE.equals(result.isError())) {
            Object content = result.structuredContent();
            if (content instanceof Map<?, ?> body) {
                String code = body.get("code") instanceof String c && !c.isBlank() ? c : "tool_error";
                String message = body.get("message") instanceof String m && !m.isBlank()
                        ? m
                        : (body.get("error") instanceof String e ? e : "Tool execution failed.");
                Map<String, Object> details = body.get("details") instanceof Map<?, ?> d
                        ? (Map<String, Object>) d : Map.of();
                boolean retryable = Boolean.TRUE.equals(body.get("retryable"));
                throw new ToolArgException(code, message, details, retryable);
            }
            throw new ToolArgException("tool_error", String.valueOf(content), Map.of(), false);
        }
        return JSON.convertValue(result.structuredContent(), outputType);
    }

    /**
     * Convert a typed input record into a mutable argument map, omitting entries whose value is
     * {@code null} (so {@code containsKey} checks match raw JSON requests with optional fields
     * omitted).
     */
    public static Map<String, Object> toArgMap(Object input) {
        if (input == null) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> raw = JSON.convertValue(input, MAP_TYPE);
        Map<String, Object> clean = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            if (entry.getValue() != null) {
                clean.put(entry.getKey(), stripNullMapValues(entry.getValue()));
            }
        }
        return clean;
    }

    private static Object stripNullMapValues(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getValue() != null) {
                    copy.put(String.valueOf(e.getKey()), stripNullMapValues(e.getValue()));
                }
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            java.util.ArrayList<Object> copy = new java.util.ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(stripNullMapValues(item));
            }
            return copy;
        }
        return value;
    }

    // ------------------------------------------------------------------ results (structured JSON)

    /** Build a {@link CallToolResult} from a result object (success). */
    public static CallToolResult ok(Map<String, Object> data) {
        return ToolResults.ok(data);
    }

    /**
     * A plain confirmation/message result: {@code {"message": s}}. Kept so trivial confirmations stay
     * one-liners and any not-yet-restructured handler still emits valid JSON.
     */
    public static CallToolResult text(String s) {
        return ToolResults.text(s);
    }

    /** An error result: {@code {"error": message}} with {@code isError=true}. */
    public static CallToolResult error(String message) {
        return ToolResults.error(message);
    }

    /** Serialize a result object to pretty JSON; never throws (falls back to {@code toString}). */
    public static String serialize(Object data) {
        return ToolResults.serialize(data);
    }

    /** A small fluent builder for an ordered JSON object result. */
    public static Json json() {
        return new Json();
    }

    /** Fluent builder over a {@link LinkedHashMap} (stable key order) that yields a result. */
    public static final class Json {
        private final Map<String, Object> m = new LinkedHashMap<>();

        /** Put {@code k=v} (a null {@code v} becomes JSON {@code null}). */
        public Json put(String k, Object v) {
            m.put(k, v);
            return this;
        }

        /** Put {@code k=v} only when {@code v} is non-null. */
        public Json putIfNotNull(String k, Object v) {
            if (v != null) {
                m.put(k, v);
            }
            return this;
        }

        public Map<String, Object> map() {
            return m;
        }

        public CallToolResult result() {
            return ok(m);
        }
    }

    /** Run a handler body, converting expected exceptions into a non-fatal MCP error result. */
    public static CallToolResult guard(Supplier<CallToolResult> body) {
        return ToolResults.guard(body);
    }

    // ------------------------------------------------------------------ arguments

    public static Map<String, Object> args(CallToolRequest req) {
        return ToolArgs.args(req);
    }

    public static String optString(Map<String, Object> a, String key) {
        return ToolArgs.optString(a, key);
    }

    public static String reqString(Map<String, Object> a, String key) {
        return ToolArgs.reqString(a, key);
    }

    public static int optInt(Map<String, Object> a, String key, int def) {
        return ToolArgs.optInt(a, key, def);
    }

    public static int boundedInt(Map<String, Object> a, String key, int def, int min, int max) {
        return ToolArgs.boundedInt(a, key, def, min, max);
    }

    public static int optPositiveInt(Map<String, Object> a, String key, int def) {
        return ToolArgs.optPositiveInt(a, key, def);
    }

    public static boolean optBool(Map<String, Object> a, String key, boolean def) {
        return ToolArgs.optBool(a, key, def);
    }

    public static List<String> stringList(Map<String, Object> a, String key) {
        return ToolArgs.stringList(a, key);
    }

    /** Read {@code key} as a list of object maps (e.g. the {@code annotations} operand). */
    public static List<Map<String, Object>> objList(Map<String, Object> a, String key) {
        return ToolArgs.objList(a, key);
    }

    // ------------------------------------------------------------------ entity resolution

    /** Parse {@code ref} as an absolute IRI, or return null if it is not one (e.g. a display name). */
    public static IRI asIri(String ref) {
        return EntityResolver.asIri(ref);
    }

    /** Resolve a single entity by IRI (preferred) or by Protégé display rendering. Null if none. */
    public static OWLEntity findEntity(OWLModelManager mm, String ref) {
        return EntityResolver.findEntity(mm, ref);
    }

    public static OWLEntity findEntity(OWLModelManager mm, String ref, boolean strict) {
        return EntityResolver.findEntity(mm, ref, strict);
    }

    /** All entities matching {@code ref} (IRI may be "punned" across several entity types). */
    public static Set<OWLEntity> findEntities(OWLModelManager mm, String ref) {
        return EntityResolver.findEntities(mm, ref);
    }

    public static OWLClass resolveClass(OWLModelManager mm, String ref) {
        return EntityResolver.resolveClass(mm, ref);
    }

    public static OWLClass resolveClass(OWLModelManager mm, String ref, boolean strict) {
        return EntityResolver.resolveClass(mm, ref, strict);
    }

    /**
     * Resolve {@code ref} to a class expression (existing class, minted from a full IRI, or Manchester
     * syntax). See {@link EntityResolver#resolveClassExpression}. Must run on the EDT.
     */
    public static OWLClassExpression resolveClassExpression(OWLModelManager mm, String ref) {
        return EntityResolver.resolveClassExpression(mm, ref);
    }

    public static OWLClassExpression resolveClassExpression(OWLModelManager mm, String ref,
            boolean strict) {
        return EntityResolver.resolveClassExpression(mm, ref, strict);
    }

    /** Parse {@code ref} with the OWL API Manchester parser (full-IRI aware); null if it cannot. */
    static OWLClassExpression tryManchesterClassExpression(OWLModelManager mm, String ref) {
        return EntityResolver.tryManchesterClassExpression(mm, ref);
    }

    public static OWLNamedIndividual resolveIndividual(OWLModelManager mm, String ref) {
        return EntityResolver.resolveIndividual(mm, ref);
    }

    public static OWLNamedIndividual resolveIndividual(OWLModelManager mm, String ref,
            boolean strict) {
        return EntityResolver.resolveIndividual(mm, ref, strict);
    }

    public static OWLObjectProperty resolveObjectProperty(OWLModelManager mm, String ref) {
        return EntityResolver.resolveObjectProperty(mm, ref);
    }

    public static OWLObjectProperty resolveObjectProperty(OWLModelManager mm, String ref,
            boolean strict) {
        return EntityResolver.resolveObjectProperty(mm, ref, strict);
    }

    public static OWLDataProperty resolveDataProperty(OWLModelManager mm, String ref) {
        return EntityResolver.resolveDataProperty(mm, ref);
    }

    public static OWLDataProperty resolveDataProperty(OWLModelManager mm, String ref,
            boolean strict) {
        return EntityResolver.resolveDataProperty(mm, ref, strict);
    }

    public static OWLAnnotationProperty resolveAnnotationProperty(OWLModelManager mm, String ref) {
        return EntityResolver.resolveAnnotationProperty(mm, ref);
    }

    public static OWLAnnotationProperty resolveAnnotationProperty(OWLModelManager mm, String ref,
            boolean strict) {
        return EntityResolver.resolveAnnotationProperty(mm, ref, strict);
    }

    public static OWLDatatype resolveDatatype(OWLModelManager mm, String ref) {
        return EntityResolver.resolveDatatype(mm, ref);
    }

    public static OWLDatatype resolveDatatype(OWLModelManager mm, String ref, boolean strict) {
        return EntityResolver.resolveDatatype(mm, ref, strict);
    }

    /**
     * Resolve {@code ref} to a data range (named datatype, minted from a full IRI, or Manchester
     * syntax). See {@link EntityResolver#resolveDataRange}. Must run on the EDT.
     */
    public static OWLDataRange resolveDataRange(OWLModelManager mm, String ref) {
        return EntityResolver.resolveDataRange(mm, ref);
    }

    public static OWLDataRange resolveDataRange(OWLModelManager mm, String ref, boolean strict) {
        return EntityResolver.resolveDataRange(mm, ref, strict);
    }

    /** Resolve {@code ref} to a bare IRI: an existing entity's IRI, or an absolute IRI string. */
    public static IRI iriRef(OWLModelManager mm, String ref) {
        return EntityResolver.iriRef(mm, ref);
    }

    public static IRI iriRef(OWLModelManager mm, String ref, boolean strict) {
        return EntityResolver.iriRef(mm, ref, strict);
    }

    // ------------------------------------------------------------------ annotations

    /** Resolve the subject of an annotation assertion: an existing entity's IRI, or an absolute IRI. */
    public static IRI annotationSubject(OWLModelManager mm, String ref) {
        return AnnotationBuilder.annotationSubject(mm, ref);
    }

    public static IRI annotationSubject(OWLModelManager mm, String ref, boolean strict) {
        return AnnotationBuilder.annotationSubject(mm, ref, strict);
    }

    /** Resolve an annotation property; {@code null}/'rdfs:label' → label, 'rdfs:comment' → comment. */
    public static OWLAnnotationProperty annotationProperty(OWLModelManager mm, String ref) {
        return AnnotationBuilder.annotationProperty(mm, ref);
    }

    public static OWLAnnotationProperty annotationProperty(OWLModelManager mm, String ref,
            boolean strict) {
        return AnnotationBuilder.annotationProperty(mm, ref, strict);
    }

    /** Build an annotation value from {@code a}. See {@link AnnotationBuilder#annotationValue}. */
    public static OWLAnnotationValue annotationValue(OWLModelManager mm, Map<String, Object> a) {
        return AnnotationBuilder.annotationValue(mm, a);
    }

    public static OWLAnnotationValue annotationValue(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        return AnnotationBuilder.annotationValue(mm, a, strict);
    }

    /** Build a single annotation from a map {@code {property, value | value_iri, lang, datatype}}. */
    public static OWLAnnotation buildAnnotation(OWLModelManager mm, Map<String, Object> a) {
        return AnnotationBuilder.buildAnnotation(mm, a);
    }

    /** Build the (possibly empty) set of axiom/ontology annotations from the {@code key} array operand. */
    public static Set<OWLAnnotation> annotationSet(OWLModelManager mm, Map<String, Object> a, String key) {
        return AnnotationBuilder.annotationSet(mm, a, key);
    }

    public static Set<OWLAnnotation> annotationSet(OWLModelManager mm, Map<String, Object> a,
            String key, boolean strict) {
        return AnnotationBuilder.annotationSet(mm, a, key, strict);
    }

    // ------------------------------------------------------------------ rendering

    public static String renderEntity(OWLModelManager mm, OWLEntity e) {
        return EntityRendering.renderEntity(mm, e);
    }

    public static String renderAxiom(OWLModelManager mm, OWLAxiom ax) {
        return EntityRendering.renderAxiom(mm, ax);
    }

    /** Render any OWL object (class expression, axiom, ...) via Protégé, falling back to toString. */
    public static String renderObject(OWLModelManager mm, OWLObject o) {
        return EntityRendering.renderObject(mm, o);
    }

    // ------------------------------------------------------------------ JSON serializers

    /** The standard JSON shape for an entity: {@code {iri, display, type}}. */
    public static Map<String, Object> entityJson(OWLModelManager mm, OWLEntity e) {
        return EntityJson.entityJson(mm, e);
    }

    /** The standard JSON shape for an axiom: {@code {axiom_type, rendering}}. */
    public static Map<String, Object> axiomJson(OWLModelManager mm, OWLAxiom ax) {
        return EntityJson.axiomJson(mm, ax);
    }

    /** The canonical JSON shape for an annotation. See {@link EntityJson#annotationJson}. */
    public static Map<String, Object> annotationJson(OWLModelManager mm, OWLAnnotation ann) {
        return EntityJson.annotationJson(mm, ann);
    }

    /** A capped, display-sorted entity list {@code {count, items, truncated?}}. See {@link EntityJson#entityList}. */
    public static Map<String, Object> entityList(OWLModelManager mm,
            Collection<? extends OWLEntity> entities, int limit) {
        return EntityJson.entityList(mm, entities, limit);
    }

    /** A capped, sorted axiom list {@code {count, items, truncated?}}. See {@link EntityJson#axiomList}. */
    public static Map<String, Object> axiomList(OWLModelManager mm,
            Collection<? extends OWLAxiom> axioms, int limit) {
        return EntityJson.axiomList(mm, axioms, limit);
    }

    /** A paginated entity window {@code {count, offset, returned, items, next_offset?}}. See {@link EntityJson#entityPage}. */
    public static Map<String, Object> entityPage(OWLModelManager mm,
            Collection<? extends OWLEntity> entities, int offset, int limit) {
        return EntityJson.entityPage(mm, entities, offset, limit);
    }

    /** A paginated axiom window {@code {count, offset, returned, items, next_offset?}}. See {@link EntityJson#axiomPage}. */
    public static Map<String, Object> axiomPage(OWLModelManager mm,
            Collection<? extends OWLAxiom> axioms, int offset, int limit) {
        return EntityJson.axiomPage(mm, axioms, offset, limit);
    }

    public static Map<String, Object> axiomPage(OWLModelManager mm,
            Collection<? extends OWLAxiom> axioms, int offset, int limit,
            java.util.function.Function<OWLAxiom, Map<String, Object>> toItem) {
        return EntityJson.axiomPage(mm, axioms, offset, limit, toItem);
    }
}
