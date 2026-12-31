package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import uk.ac.manchester.cs.owlapi.modularity.ModuleType;
import uk.ac.manchester.cs.owlapi.modularity.SyntacticLocalityModuleExtractor;

/**
 * Protégé-free syntactic-locality module extraction and source prefix inheritance shared by live
 * and headless {@code extract_module} handlers.
 */
public final class LocalityModuleExtractor {

    private LocalityModuleExtractor() {
    }

    /** Parse {@code module_type}: STAR (default), BOT/BOTTOM, or TOP. */
    public static ModuleType parseModuleType(String raw) {
        if (raw == null || raw.isBlank()) {
            return ModuleType.STAR;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "STAR" -> ModuleType.STAR;
            case "BOT", "BOTTOM" -> ModuleType.BOT;
            case "TOP" -> ModuleType.TOP;
            default -> throw new IllegalArgumentException(
                    "Unknown module_type '" + raw + "'. Use STAR (default), BOT, or TOP.");
        };
    }

    /** Parse {@code source}: {@code imports_closure} (default, returns true) or {@code active}. */
    public static boolean parseFromClosure(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("active".equals(s)) {
            return false;
        }
        if ("imports_closure".equals(s) || "closure".equals(s) || "imports".equals(s)) {
            return true;
        }
        throw new IllegalArgumentException(
                "Unknown source '" + raw + "'. Use imports_closure (default) or active.");
    }

    /**
     * Snapshot the axioms from {@code scope} into a private Protégé-free ontology suitable for
     * running the locality extractor off any UI thread.
     */
    public static OWLOntology snapshotSource(Collection<OWLOntology> scope)
            throws OWLOntologyCreationException {
        Objects.requireNonNull(scope, "scope");
        Set<OWLAxiom> axioms = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            axioms.addAll(ont.getAxioms());
        }
        OWLOntologyManager priv = OwlManagers.create();
        return priv.createOntology(axioms);
    }

    /** Run the OWL API syntactic-locality module extractor over {@code source}. */
    public static Set<OWLAxiom> extract(
            OWLOntology source, Set<OWLEntity> signature, ModuleType moduleType) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(signature, "signature");
        Objects.requireNonNull(moduleType, "moduleType");
        SyntacticLocalityModuleExtractor extractor = new SyntacticLocalityModuleExtractor(
                source.getOWLOntologyManager(), source, moduleType);
        return extractor.extract(signature);
    }

    /**
     * Collect deterministic prefix bindings from {@code activeFirst} followed by any additional
     * ontologies in {@code scope}. Earlier ontologies take precedence when prefix names collide.
     */
    public static Map<String, String> collectSourcePrefixes(
            OWLOntologyManager manager, OWLOntology activeFirst, Collection<OWLOntology> scope) {
        Objects.requireNonNull(manager, "manager");
        List<OWLOntology> ordered = new ArrayList<>();
        if (activeFirst != null) {
            ordered.add(activeFirst);
        }
        if (scope != null) {
            List<OWLOntology> rest = new ArrayList<>();
            for (OWLOntology ont : scope) {
                if (ont != null && !ont.equals(activeFirst)) {
                    rest.add(ont);
                }
            }
            rest.sort(Comparator.comparing(OntologyRefactorSupport::ontologyLabel));
            ordered.addAll(rest);
        }
        Map<String, String> prefixes = new LinkedHashMap<>();
        for (OWLOntology ont : ordered) {
            OWLDocumentFormat fmt = manager.getOntologyFormat(ont);
            if (fmt instanceof PrefixDocumentFormat pfx) {
                for (Map.Entry<String, String> entry : pfx.getPrefixName2PrefixMap().entrySet()) {
                    String name = entry.getKey();
                    String ns = entry.getValue();
                    if (name != null && ns != null && !ns.isBlank()) {
                        prefixes.putIfAbsent(name, ns);
                    }
                }
            }
        }
        return prefixes;
    }

    /**
     * Copy prefix bindings not already mapped in {@code targetFormat}. Returns the count of newly
     * copied prefix mappings.
     */
    public static int copyPrefixesToFormat(
            Map<String, String> sourcePrefixes, OWLDocumentFormat targetFormat) {
        if (sourcePrefixes == null || sourcePrefixes.isEmpty()
                || !(targetFormat instanceof PrefixDocumentFormat targetPfx)) {
            return 0;
        }
        int copied = 0;
        for (Map.Entry<String, String> entry : sourcePrefixes.entrySet()) {
            String name = entry.getKey();
            String ns = entry.getValue();
            if (name != null && ns != null && !ns.isBlank()
                    && !targetPfx.containsPrefixMapping(name)) {
                targetPfx.setPrefix(name, ns);
                copied++;
            }
        }
        return copied;
    }

    /**
     * Ensure {@code target} has a prefix-capable document format on {@code manager} and copy
     * {@code sourcePrefixes} into it. Returns the count of newly copied prefix mappings.
     */
    public static int applyPrefixesToOntology(
            OWLOntologyManager manager, OWLOntology target, Map<String, String> sourcePrefixes) {
        if (sourcePrefixes == null || sourcePrefixes.isEmpty()) {
            return 0;
        }
        OWLDocumentFormat fmt = manager.getOntologyFormat(target);
        if (fmt == null) {
            fmt = new RDFXMLDocumentFormat();
            manager.setOntologyFormat(target, fmt);
        }
        return copyPrefixesToFormat(sourcePrefixes, fmt);
    }
}
