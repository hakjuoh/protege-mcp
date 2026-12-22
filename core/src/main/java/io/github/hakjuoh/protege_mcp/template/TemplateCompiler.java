package io.github.hakjuoh.protege_mcp.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.template.codec.OntologyVocabularyContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;

/**
 * Deterministic compiler from {@link TemplateDocument} into normalized ontology change operations.
 *
 * <p>Produces operations compatible with {@code ChangePlanner} and {@code preview_change_set}.
 */
public final class TemplateCompiler {

    public static final int DEFAULT_MAX_OPERATIONS = 10_000;
    public static final String COMPILER_VERSION = "0.9.0";

    private static final Map<String, String> STANDARD_PREFIXES = Map.ofEntries(
            Map.entry("owl", "http://www.w3.org/2002/07/owl#"),
            Map.entry("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#"),
            Map.entry("rdfs", "http://www.w3.org/2000/01/rdf-schema#"),
            Map.entry("xsd", "http://www.w3.org/2001/XMLSchema#"),
            Map.entry("obo", "http://purl.obolibrary.org/obo/"),
            Map.entry("dc", "http://purl.org/dc/elements/1.1/"),
            Map.entry("dcterms", "http://purl.org/dc/terms/"),
            Map.entry("skos", "http://www.w3.org/2004/02/skos/core#"),
            Map.entry("oboInOwl", "http://www.geneontology.org/formats/oboInOwl#")
    );

    public record Result(
            boolean success,
            String templateDigest,
            TemplateProfile profile,
            String compilerVersion,
            int rowCount,
            int generatedEntityCount,
            int generatedAxiomCount,
            List<Map<String, Object>> operations,
            Map<String, Integer> axiomTypeCounts,
            Set<String> generatedEntities,
            List<TemplateDiagnostic> diagnostics,
            Map<String, String> effectivePrefixes
    ) {
        public Result {
            operations = operations == null ? List.of() : List.copyOf(operations);
            axiomTypeCounts = axiomTypeCounts == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(axiomTypeCounts));
            generatedEntities = generatedEntities == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(generatedEntities));
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            effectivePrefixes = effectivePrefixes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(effectivePrefixes));
        }
    }

    public static Result compile(TemplateDocument document, Map<String, String> contextualPrefixes) {
        return compile(document, contextualPrefixes, DEFAULT_MAX_OPERATIONS, List.of(),
                OntologyVocabularyContext.empty());
    }

    public static Result compile(TemplateDocument document, Map<String, String> contextualPrefixes, int maxOperations) {
        return compile(document, contextualPrefixes, maxOperations, List.of(),
                OntologyVocabularyContext.empty());
    }

    public static Result compile(
            TemplateDocument document,
            Map<String, String> contextualPrefixes,
            int maxOperations,
            List<TemplateLibrarySource> libraries,
            OntologyVocabularyContext vocabulary) {
        return compile(document, contextualPrefixes, maxOperations, libraries, vocabulary, Map.of());
    }

    public static Result compile(
            TemplateDocument document,
            Map<String, String> contextualPrefixes,
            int maxOperations,
            List<TemplateLibrarySource> libraries,
            OntologyVocabularyContext vocabulary,
            Map<String, String> bindings) {
        Objects.requireNonNull(document, "document must not be null");
        if (maxOperations < 1) {
            throw new IllegalArgumentException("maxOperations must be at least 1");
        }
        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        for (TemplateDiagnostic diagnostic : document.diagnostics()) {
            diagnostics.add(diagnostic);
        }

        if (document.hasErrors()) {
            return new Result(false, document.templateDigest(), document.profile(), COMPILER_VERSION,
                    document.rows().size(), 0, 0, List.of(), Map.of(), Set.of(), diagnostics, contextualPrefixes);
        }

        Map<String, String> mergedPrefixes = new LinkedHashMap<>();
        TemplateCompilerSupport.mergePrefixes(mergedPrefixes, STANDARD_PREFIXES);
        TemplateCompilerSupport.mergePrefixes(mergedPrefixes, contextualPrefixes);
        TemplateCompilerSupport.mergePrefixes(mergedPrefixes, document.inlinePrefixes());

        if (document.profile() == TemplateProfile.OTTR_1_0) {
            return OttrTemplateCompiler.compile(document, mergedPrefixes, maxOperations,
                    libraries == null ? List.of() : libraries,
                    vocabulary == null ? OntologyVocabularyContext.empty() : vocabulary,
                    bindings == null ? Map.of() : bindings,
                    diagnostics);
        }

        return RobotTemplateCompiler.compile(document, mergedPrefixes, maxOperations, diagnostics);
    }

    public static boolean isValidLanguageTag(String tag) {
        return tag != null && tag.matches("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*");
    }
}
