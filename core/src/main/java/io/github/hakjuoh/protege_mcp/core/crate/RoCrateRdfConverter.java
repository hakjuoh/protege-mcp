package io.github.hakjuoh.protege_mcp.core.crate;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;

import org.apache.jena.datatypes.RDFDatatype;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;

/**
 * Strictly offline JSON-LD to Apache Jena RDF {@link Model} expander for flattened RO-Crate
 * documents.
 *
 * <p>Resolves normative RO-Crate 1.0–1.3 terms, well-known community extension context URLs,
 * inline prefix bindings, inline term definitions, {@code @vocab}, {@code @reverse}, value
 * objects, and relative {@code @id}s without ever performing network resolution.
 */
public final class RoCrateRdfConverter {

    public static final String DEFAULT_BASE_IRI = "urn:ro-crate:root/";
    private static final String SCHEMA = "http://schema.org/";
    private static final String DCT = "http://purl.org/dc/terms/";
    private static final String PROF = "http://www.w3.org/ns/dx/prof/";
    private static final String BIOSCHEMAS = "https://bioschemas.org/";
    private static final String BIOSCHEMAS_PROPS = "https://bioschemas.org/properties/";
    private static final String WFRUN = "https://w3id.org/ro/terms/workflow-run#";
    private static final String WFTEST = "https://w3id.org/ro/terms/test#";
    private static final String LDAC = "https://w3id.org/ldac/terms#";
    private static final String PCDM = "http://pcdm.org/models#";

    private static final Map<String, String> BASE_PREFIXES = Map.ofEntries(
            Map.entry("schema", SCHEMA),
            Map.entry("dct", DCT),
            Map.entry("dc", "http://purl.org/dc/elements/1.1/"),
            Map.entry("foaf", "http://xmlns.com/foaf/0.1/"),
            Map.entry("prov", "http://www.w3.org/ns/prov#"),
            Map.entry("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#"),
            Map.entry("rdfs", "http://www.w3.org/2000/01/rdf-schema#"),
            Map.entry("owl", "http://www.w3.org/2002/07/owl#"),
            Map.entry("xsd", "http://www.w3.org/2001/XMLSchema#"),
            Map.entry("sh", "http://www.w3.org/ns/shacl#"),
            Map.entry("prof", PROF),
            Map.entry("pcdm", PCDM),
            Map.entry("bibo", "http://purl.org/ontology/bibo/"));

    /** Core RO-Crate terms whose normative IRIs are outside schema.org. */
    private static final Map<String, String> BASE_TERM_IRIS = Map.ofEntries(
            Map.entry("File", SCHEMA + "MediaObject"),
            Map.entry("conformsTo", DCT + "conformsTo"),
            Map.entry("Profile", PROF + "Profile"),
            Map.entry("ResourceDescriptor", PROF + "ResourceDescriptor"),
            Map.entry("hasResource", PROF + "hasResource"),
            Map.entry("hasRole", PROF + "hasRole"),
            Map.entry("hasArtifact", PROF + "hasArtifact"),
            Map.entry("ComputationalWorkflow", BIOSCHEMAS + "ComputationalWorkflow"),
            Map.entry("FormalParameter", BIOSCHEMAS + "FormalParameter"),
            Map.entry("input", BIOSCHEMAS_PROPS + "input"),
            Map.entry("output", BIOSCHEMAS_PROPS + "output"),
            Map.entry("RepositoryCollection", PCDM + "Collection"),
            Map.entry("RepositoryObject", PCDM + "Object"),
            Map.entry("hasMember", PCDM + "hasMember"),
            Map.entry("memberOf", PCDM + "memberOf"));

    private static final Map<String, String> WFRUN_TERMS = Map.ofEntries(
            Map.entry("ContainerImage", WFRUN + "ContainerImage"),
            Map.entry("DockerImage", WFRUN + "DockerImage"),
            Map.entry("SIFImage", WFRUN + "SIFImage"),
            Map.entry("ParameterConnection", WFRUN + "ParameterConnection"),
            Map.entry("containerImage", WFRUN + "containerImage"),
            Map.entry("connection", WFRUN + "connection"),
            Map.entry("sourceParameter", WFRUN + "sourceParameter"),
            Map.entry("targetParameter", WFRUN + "targetParameter"),
            Map.entry("environment", WFRUN + "environment"),
            Map.entry("resourceUsage", WFRUN + "resourceUsage"),
            Map.entry("registry", WFRUN + "registry"),
            Map.entry("tag", WFRUN + "tag"),
            Map.entry("sha256", WFRUN + "sha256"),
            Map.entry("sha1", WFRUN + "sha1"),
            Map.entry("md5", WFRUN + "md5"));

    private static final Map<String, String> WFTEST_TERMS = Map.ofEntries(
            Map.entry("TestSuite", WFTEST + "TestSuite"),
            Map.entry("TestInstance", WFTEST + "TestInstance"),
            Map.entry("TestService", WFTEST + "TestService"),
            Map.entry("TestDefinition", WFTEST + "TestDefinition"),
            Map.entry("runsOn", WFTEST + "runsOn"),
            Map.entry("definition", WFTEST + "definition"),
            Map.entry("instance", WFTEST + "instance"),
            Map.entry("resource", WFTEST + "resource"),
            Map.entry("engineVersion", WFTEST + "engineVersion"));

    private static final Map<String, String> LDAC_TERMS = Map.ofEntries(
            Map.entry("ldac", LDAC),
            Map.entry("DataReuseLicense", LDAC + "DataReuseLicense"),
            Map.entry("PrimaryMaterial", LDAC + "PrimaryMaterial"),
            Map.entry("DerivedMaterial", LDAC + "DerivedMaterial"));

    private RoCrateRdfConverter() {
    }

    /** Resolved offline expansion context for one RO-Crate document. */
    public record ExpansionContext(
            String vocab,
            Map<String, String> prefixes,
            Map<String, String> terms,
            Map<String, String> reverseTerms) {

        public String expandTerm(String term) {
            if (term == null || term.isBlank()) {
                return null;
            }
            String direct = terms.get(term);
            if (direct != null) {
                return direct;
            }
            int colon = term.indexOf(':');
            if (colon > 0) {
                String prefix = term.substring(0, colon);
                String local = term.substring(colon + 1);
                if (!local.startsWith("//")) {
                    String ns = prefixes.get(prefix);
                    if (ns != null) {
                        return ns + local;
                    }
                }
                if (RoCrateDocument.isRemoteOrAbsoluteIri(term)) {
                    return term;
                }
            }
            return vocab + term;
        }
    }

    /** Build the offline expansion context from a document's {@code @context} entries. */
    public static ExpansionContext buildContext(RoCrateDocument document) {
        String vocab = SCHEMA;
        Map<String, String> prefixes = new LinkedHashMap<>(BASE_PREFIXES);
        Map<String, String> terms = new LinkedHashMap<>(BASE_TERM_IRIS);
        Map<String, String> reverseTerms = new LinkedHashMap<>();

        for (Object entry : document.contextEntries()) {
            if (entry instanceof String url) {
                String lower = url.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("workflow-run")) {
                    terms.putAll(WFRUN_TERMS);
                } else if (lower.contains("/ro/terms/test")) {
                    terms.putAll(WFTEST_TERMS);
                } else if (lower.contains("ldac") || lower.contains("language-data-commons")) {
                    prefixes.put("ldac", LDAC);
                    terms.putAll(LDAC_TERMS);
                }
            } else if (entry instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> kv : map.entrySet()) {
                    if (!(kv.getKey() instanceof String key) || key.isBlank()) {
                        continue;
                    }
                    Object val = kv.getValue();
                    if ("@vocab".equals(key) && val instanceof String v && !v.isBlank()) {
                        vocab = v;
                    } else if ("@base".equals(key)) {
                        // Base override is ignored for deterministic local-entity resolution.
                    } else if (val instanceof String s && !s.isBlank()) {
                        if (isNamespace(s)) {
                            prefixes.put(key, s);
                        } else {
                            terms.put(key, resolveCompactOrAbsolute(s, prefixes, vocab));
                        }
                    } else if (val instanceof Map<?, ?> def) {
                        if (def.get("@reverse") instanceof String rev && !rev.isBlank()) {
                            reverseTerms.put(key, resolveCompactOrAbsolute(rev, prefixes, vocab));
                        } else if (def.get("@id") instanceof String idVal && !idVal.isBlank()) {
                            String resolved = resolveCompactOrAbsolute(idVal, prefixes, vocab);
                            if (isNamespace(resolved)) {
                                prefixes.put(key, resolved);
                            } else {
                                terms.put(key, resolved);
                            }
                        }
                    }
                }
            }
        }
        return new ExpansionContext(vocab, prefixes, terms, reverseTerms);
    }

    /** Convert a flattened {@link RoCrateDocument} to a Jena {@link Model} completely offline. */
    public static Model toModel(RoCrateDocument document) {
        return toModel(document, DEFAULT_BASE_IRI);
    }

    /** Convert a flattened {@link RoCrateDocument} to a Jena {@link Model} using {@code baseIri}. */
    public static Model toModel(RoCrateDocument document, String baseIri) {
        if (document == null) {
            throw new IllegalArgumentException("document must not be null");
        }
        String effectiveBase = (baseIri == null || baseIri.isBlank()) ? DEFAULT_BASE_IRI : baseIri;
        ExpansionContext ctx = buildContext(document);
        Model model = ModelFactory.createDefaultModel();
        for (Map.Entry<String, String> p : ctx.prefixes().entrySet()) {
            model.setNsPrefix(p.getKey(), p.getValue());
        }

        for (Map<String, Object> entity : document.entities().values()) {
            Object rawId = entity.get("@id");
            if (!(rawId instanceof String id) || id.isBlank()) {
                continue;
            }
            Resource subject = toResource(model, id, effectiveBase, ctx);
            for (String type : RoCrateDocument.typesOf(entity)) {
                String typeIri = ctx.expandTerm(type);
                if (typeIri != null && isValidAbsoluteIri(typeIri)) {
                    subject.addProperty(RDF.type, model.createResource(typeIri));
                }
            }
            for (Map.Entry<String, Object> kv : entity.entrySet()) {
                String key = kv.getKey();
                if ("@id".equals(key) || "@type".equals(key)) {
                    continue;
                }
                if ("@reverse".equals(key) && kv.getValue() instanceof Map<?, ?> revMap) {
                    addReverseMap(model, subject, revMap, effectiveBase, ctx);
                    continue;
                }
                if (key.startsWith("@")) {
                    continue;
                }
                String reversePropIri = ctx.reverseTerms().get(key);
                if (reversePropIri != null && isValidAbsoluteIri(reversePropIri)) {
                    Property prop = model.createProperty(reversePropIri);
                    addReverseValues(model, subject, prop, kv.getValue(), effectiveBase, ctx);
                    continue;
                }
                String propIri = ctx.expandTerm(key);
                if (propIri == null || !isValidAbsoluteIri(propIri)) {
                    continue;
                }
                Property prop = model.createProperty(propIri);
                addValues(model, subject, prop, kv.getValue(), effectiveBase, ctx);
            }
        }
        return model;
    }

    private static void addReverseMap(Model model, Resource object, Map<?, ?> revMap,
            String baseIri, ExpansionContext ctx) {
        for (Map.Entry<?, ?> kv : revMap.entrySet()) {
            if (!(kv.getKey() instanceof String key) || key.isBlank()) {
                continue;
            }
            String propIri = ctx.expandTerm(key);
            if (propIri != null && isValidAbsoluteIri(propIri)) {
                addReverseValues(model, object, model.createProperty(propIri),
                        kv.getValue(), baseIri, ctx);
            }
        }
    }

    private static void addReverseValues(Model model, Resource object, Property prop,
            Object value, String baseIri, ExpansionContext ctx) {
        if (value instanceof List<?> list) {
            for (Object item : list) {
                addReverseValues(model, object, prop, item, baseIri, ctx);
            }
            return;
        }
        if (value instanceof Map<?, ?> map && map.get("@id") instanceof String id && !id.isBlank()) {
            Resource subj = toResource(model, id, baseIri, ctx);
            subj.addProperty(prop, object);
        }
    }

    private static void addValues(Model model, Resource subject, Property prop, Object value,
            String baseIri, ExpansionContext ctx) {
        if (value == null) {
            return;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                addValues(model, subject, prop, item, baseIri, ctx);
            }
            return;
        }
        if (value instanceof Map<?, ?> map) {
            if (map.get("@id") instanceof String id && !id.isBlank()) {
                subject.addProperty(prop, toResource(model, id, baseIri, ctx));
            } else if (map.containsKey("@value")) {
                Literal lit = toValueObjectLiteral(model, map, ctx);
                if (lit != null) {
                    subject.addProperty(prop, lit);
                }
            }
            return;
        }
        RDFNode literal = toScalarLiteral(model, value);
        if (literal != null) {
            subject.addProperty(prop, literal);
        }
    }

    private static Literal toValueObjectLiteral(Model model, Map<?, ?> map, ExpansionContext ctx) {
        Object raw = map.get("@value");
        if (raw == null) {
            return null;
        }
        String lexical = String.valueOf(raw);
        if (map.get("@language") instanceof String lang && !lang.isBlank()) {
            return model.createLiteral(lexical, lang);
        }
        if (map.get("@type") instanceof String dt && !dt.isBlank()) {
            String expanded = ctx.expandTerm(dt);
            if (expanded != null && isValidAbsoluteIri(expanded)) {
                RDFDatatype datatype = TypeMapper.getInstance().getSafeTypeByName(expanded);
                return model.createTypedLiteral(lexical, datatype);
            }
        }
        return model.createLiteral(lexical);
    }

    private static RDFNode toScalarLiteral(Model model, Object value) {
        if (value instanceof String s) {
            return model.createLiteral(s);
        }
        if (value instanceof Boolean b) {
            return model.createTypedLiteral(b.booleanValue());
        }
        if (value instanceof Integer || value instanceof Long
                || value instanceof java.math.BigInteger) {
            return model.createTypedLiteral(value.toString(), XSDDatatype.XSDinteger);
        }
        if (value instanceof Double d) {
            return model.createTypedLiteral(d.doubleValue());
        }
        if (value instanceof Number n) {
            return model.createTypedLiteral(n.doubleValue());
        }
        return null;
    }

    private static Resource toResource(Model model, String id, String baseIri,
            ExpansionContext ctx) {
        if (id.startsWith("_:")) {
            return model.createResource(org.apache.jena.rdf.model.AnonId.create(id.substring(2)));
        }
        if (RoCrateDocument.isRemoteOrAbsoluteIri(id)) {
            int colon = id.indexOf(':');
            if (colon > 0 && !id.contains("://")) {
                String prefix = id.substring(0, colon);
                String ns = ctx.prefixes().get(prefix);
                if (ns != null) {
                    return model.createResource(ns + id.substring(colon + 1));
                }
            }
            return model.createResource(id);
        }
        if ("./".equals(id)) {
            return model.createResource(baseIri);
        }
        if (id.startsWith("#")) {
            return model.createResource(baseIri + id);
        }
        try {
            URI base = URI.create(baseIri);
            String cleaned = id.startsWith("./") ? id.substring(2) : id;
            String encoded = cleaned.replace(" ", "%20");
            return model.createResource(base.resolve(encoded).toString());
        } catch (IllegalArgumentException invalid) {
            return model.createResource(baseIri + id.replace(" ", "%20"));
        }
    }

    private static String resolveCompactOrAbsolute(String raw, Map<String, String> prefixes,
            String vocab) {
        if (RoCrateDocument.isRemoteOrAbsoluteIri(raw)) {
            return raw;
        }
        int colon = raw.indexOf(':');
        if (colon > 0) {
            String ns = prefixes.get(raw.substring(0, colon));
            if (ns != null) {
                return ns + raw.substring(colon + 1);
            }
        }
        return vocab + raw;
    }

    private static boolean isNamespace(String value) {
        return RoCrateDocument.isRemoteOrAbsoluteIri(value)
                && (value.endsWith("#") || value.endsWith("/"));
    }

    private static boolean isValidAbsoluteIri(String value) {
        return value != null && RoCrateDocument.isRemoteOrAbsoluteIri(value)
                && !value.contains(" ");
    }
}
