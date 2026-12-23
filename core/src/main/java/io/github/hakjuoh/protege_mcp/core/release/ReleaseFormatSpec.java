package io.github.hakjuoh.protege_mcp.core.release;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import org.semanticweb.owlapi.formats.FunctionalSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.OBODocumentFormat;
import org.semanticweb.owlapi.formats.OWLXMLDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;

/** Shared OWL serialization format mapping, RO-Crate license extraction, and import provenance. */
public record ReleaseFormatSpec(OWLDocumentFormat format, String extension, String mediaType) {

    public static ReleaseFormatSpec of(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "turtle" -> new ReleaseFormatSpec(new TurtleDocumentFormat(), ".ttl", "text/turtle");
            case "rdfxml" -> new ReleaseFormatSpec(new RDFXMLDocumentFormat(), ".owl", "application/rdf+xml");
            case "functional" -> new ReleaseFormatSpec(new FunctionalSyntaxDocumentFormat(), ".ofn",
                    "application/owl-functional");
            case "owlxml" -> new ReleaseFormatSpec(new OWLXMLDocumentFormat(), ".owx", "application/owl+xml");
            case "obo" -> new ReleaseFormatSpec(new OBODocumentFormat(), ".obo", "text/obo");
            default -> throw new IllegalArgumentException("Unsupported release format: " + name);
        };
    }

    public static Object extractRoCrateLicense(List<Path> manifests) {
        if (manifests == null || manifests.size() != 1) {
            return null;
        }
        Path manifest = manifests.get(0);
        try {
            if (!Files.isRegularFile(manifest)
                    || Files.size(manifest) > RoCrateProjectProfileValidator.MAX_BYTES) {
                return null;
            }
            try (var in = Files.newInputStream(manifest)) {
                JsonNode crate = ContractJson.mapper().readTree(in);
                JsonNode graph = crate == null ? null : crate.get("@graph");
                if (graph == null || !graph.isArray()) {
                    return null;
                }
                for (JsonNode entity : graph) {
                    if ("./".equals(entity.path("@id").asText())) {
                        JsonNode license = entity.get("license");
                        return license == null || license.isNull() ? null
                                : ContractJson.mapper().convertValue(license, Object.class);
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
        return null;
    }

    /**
     * Policy-declared license from {@code interoperability.metadata.license} (string or
     * {@code {@code @id}} map), normalized like {@code CrateMetadataMapping.license}:
     * absolute-IRI strings become {@code {@code @id}} references. Returns null when the
     * policy declares no usable license.
     *
     * <p>License precedence across the release pipeline is: ontology {@code dcterms:license}
     * (via {@code CrateMetadataMapping} at crate-generation time) &gt; policy
     * {@code interoperability.metadata.license} (this helper, consulted by both release
     * gates) &gt; the pre-existing crate root license ({@link #extractRoCrateLicense}).
     * Gates therefore try the policy value first and fall back to the on-disk crate.
     */
    public static Object policyLicense(Map<String, Object> effective) {
        if (effective == null) {
            return null;
        }
        Object interop = effective.get("interoperability");
        if (!(interop instanceof Map<?, ?> interopMap)
                || !(interopMap.get("metadata") instanceof Map<?, ?> metadata)) {
            return null;
        }
        Object license = metadata.get("license");
        if (license instanceof String text && !text.isBlank()) {
            if (text.matches("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$")) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", text);
                return ref;
            }
            return text;
        }
        if (license instanceof Map<?, ?> map && map.get("@id") instanceof String id
                && !id.isBlank()) {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("@id", id);
            return ref;
        }
        return null;
    }

    public static List<Map<String, Object>> provenance(List<Map<String, Object>> ontologies,
            Function<String, Object> documentNormalizer) {
        List<Map<String, Object>> members = new ArrayList<>();
        if (ontologies == null) {
            return members;
        }
        for (Map<String, Object> ontology : ontologies) {
            if ("root".equals(ontology.get("role"))) {
                continue;
            }
            Object rawSource = ontology.get("source_type");
            String sourceType = rawSource == null ? null : String.valueOf(rawSource);
            Object rawDoc = ontology.get("document_iri");
            String doc = rawDoc == null ? null : String.valueOf(rawDoc);
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("ontology_iri", ontology.get("ontology_iri"));
            member.put("version_iri", ontology.get("version_iri"));
            member.put("document", documentNormalizer == null ? rawDoc : documentNormalizer.apply(doc));
            member.put("source_type", sourceType);
            member.put("backed_by", "local".equals(sourceType) ? "local_file" : sourceType);
            members.add(member);
        }
        return members;
    }
}
