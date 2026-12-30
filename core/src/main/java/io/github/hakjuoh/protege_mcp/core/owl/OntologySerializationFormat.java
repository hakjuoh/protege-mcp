package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import org.semanticweb.owlapi.formats.DLSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.FunctionalSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.KRSS2DocumentFormat;
import org.semanticweb.owlapi.formats.LatexDocumentFormat;
import org.semanticweb.owlapi.formats.ManchesterSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.NTriplesDocumentFormat;
import org.semanticweb.owlapi.formats.OBODocumentFormat;
import org.semanticweb.owlapi.formats.OWLXMLDocumentFormat;
import org.semanticweb.owlapi.formats.RDFJsonLDDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;

/**
 * Type-safe single source of truth for supported OWL ontology serialization formats,
 * mapping canonical wire names, aliases, and file extensions to OWLAPI {@link OWLDocumentFormat}s.
 */
public enum OntologySerializationFormat {

    RDF_XML("rdf_xml", ".owl", true, RDFXMLDocumentFormat::new),
    TURTLE("turtle", ".ttl", true, TurtleDocumentFormat::new),
    OWL_XML("owl_xml", ".owx", true, OWLXMLDocumentFormat::new),
    MANCHESTER("manchester", ".omn", true, ManchesterSyntaxDocumentFormat::new),
    FUNCTIONAL("functional", ".ofn", true, FunctionalSyntaxDocumentFormat::new),
    OBO("obo", ".obo", true, OBODocumentFormat::new),
    JSON_LD("json_ld", ".jsonld", true, RDFJsonLDDocumentFormat::new),
    N_TRIPLES("n_triples", ".nt", true, NTriplesDocumentFormat::new),
    LATEX("latex", ".tex", false, LatexDocumentFormat::new),
    DL_SYNTAX("dl_syntax", ".dl", false, DLSyntaxDocumentFormat::new),
    KRSS2("krss2", ".krss2", false, KRSS2DocumentFormat::new);

    private final String wireName;
    private final String defaultExtension;
    private final boolean roundTripSupported;
    private final Supplier<OWLDocumentFormat> factory;

    OntologySerializationFormat(
            String wireName,
            String defaultExtension,
            boolean roundTripSupported,
            Supplier<OWLDocumentFormat> factory) {
        this.wireName = wireName;
        this.defaultExtension = defaultExtension;
        this.roundTripSupported = roundTripSupported;
        this.factory = factory;
    }

    public String wireName() {
        return wireName;
    }

    public String defaultExtension() {
        return defaultExtension;
    }

    public boolean supportsRoundTrip() {
        return roundTripSupported;
    }

    public boolean isWriteOnly() {
        return !roundTripSupported;
    }

    public OWLDocumentFormat createFormat() {
        return factory.get();
    }

    public static List<String> wireNames() {
        return Arrays.stream(values()).map(OntologySerializationFormat::wireName).toList();
    }

    public static List<String> roundTripWireNames() {
        return Arrays.stream(values())
                .filter(OntologySerializationFormat::supportsRoundTrip)
                .map(OntologySerializationFormat::wireName)
                .toList();
    }

    /** Parse an explicit wire format name or common alias (case-insensitive). */
    public static OntologySerializationFormat parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "format must be one of: " + String.join(", ", wireNames()) + ".");
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "rdf_xml", "rdfxml", "rdf", "xml" -> RDF_XML;
            case "turtle", "ttl" -> TURTLE;
            case "owl_xml", "owlxml", "owx" -> OWL_XML;
            case "manchester", "omn" -> MANCHESTER;
            case "functional", "ofn", "fss" -> FUNCTIONAL;
            case "obo" -> OBO;
            case "json_ld", "jsonld", "json-ld" -> JSON_LD;
            case "n_triples", "ntriples", "n-triples", "nt" -> N_TRIPLES;
            case "latex", "tex" -> LATEX;
            case "dl_syntax", "dlsyntax", "dl-syntax", "dl" -> DL_SYNTAX;
            case "krss2", "krss" -> KRSS2;
            default -> throw new IllegalArgumentException(
                    "Unknown serialization format '" + raw + "'. Supported: "
                            + String.join(", ", wireNames()) + ".");
        };
    }

    /**
     * Infer format from a file path's extension, or {@code null} if the path has no extension.
     * Unrecognized non-empty extensions throw {@link IllegalArgumentException}.
     */
    public static OntologySerializationFormat fromPathExtension(String path) {
        if (path == null) {
            return null;
        }
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".ttl") || p.endsWith(".turtle")) {
            return TURTLE;
        }
        if (p.endsWith(".omn")) {
            return MANCHESTER;
        }
        if (p.endsWith(".ofn") || p.endsWith(".fss")) {
            return FUNCTIONAL;
        }
        if (p.endsWith(".owx")) {
            return OWL_XML;
        }
        if (p.endsWith(".obo")) {
            return OBO;
        }
        if (p.endsWith(".owl") || p.endsWith(".rdf") || p.endsWith(".xml")) {
            return RDF_XML;
        }
        if (p.endsWith(".jsonld")) {
            return JSON_LD;
        }
        if (p.endsWith(".nt")) {
            return N_TRIPLES;
        }
        if (p.endsWith(".tex")) {
            return LATEX;
        }
        if (p.endsWith(".dl")) {
            return DL_SYNTAX;
        }
        if (p.endsWith(".krss2") || p.endsWith(".krss")) {
            return KRSS2;
        }
        String ext = extension(p);
        if (ext != null) {
            throw new IllegalArgumentException(
                    "Unrecognized ontology file extension '."
                            + ext
                            + "'. Supported: .ttl/.turtle (Turtle), .owl/.rdf/.xml (RDF/XML), .owx"
                            + " (OWL/XML), .omn (Manchester), .ofn/.fss (Functional), .obo (OBO),"
                            + " .jsonld (JSON-LD), .nt (N-Triples), .tex (LaTeX),"
                            + " .dl (DL syntax), .krss2/.krss (KRSS2)."
                            + " Use one of these, or a path without an extension to keep the"
                            + " current format.");
        }
        return null;
    }

    /** Strip any recognized ontology file extension from a filename (preserving case of stem). */
    public static String stripKnownExtension(String filename) {
        if (filename == null) {
            return "";
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        for (String ext : List.of(
                ".turtle", ".jsonld", ".krss2", ".krss", ".ttl", ".owl", ".rdf", ".xml", ".owx",
                ".omn", ".ofn", ".fss", ".obo", ".nt", ".tex", ".dl")) {
            if (lower.endsWith(ext) && filename.length() > ext.length()) {
                return filename.substring(0, filename.length() - ext.length());
            }
        }
        return filename;
    }

    private static String extension(String lowerPath) {
        int slash = Math.max(lowerPath.lastIndexOf('/'), lowerPath.lastIndexOf('\\'));
        String name = lowerPath.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1) : null;
    }
}
