package io.github.hakjuoh.protege_mcp.sssom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

class SssomAuthoringEnhancementsTest {

    @Test
    void updateMappingPatchesAndClearsOptionalColumnsWithCas(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path storePath = root.resolve(".protege-mcp/mappings.sssom.tsv");
        SssomMappingStore store = new SssomMappingStore(root, storePath);
        String rev0 = store.read(SssomValidationPolicy.structural(), SssomEntityIndex.unavailable())
                .mappingRevision();

        SssomMappingStore.Mutation added = store.add(rev0,
                new MappingRecord(Map.of(
                        "subject_id", "ex:A",
                        "predicate_id", "skos:closeMatch",
                        "object_id", "ex:B",
                        "mapping_justification", "semapv:LexicalMatching",
                        "confidence", "0.75",
                        "comment", "initial")),
                Map.of("mapping_set_id", "https://example.org/set",
                        "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", "https://example.org/"),
                SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                SssomMappingStore.MutationGuard.none());

        String id1 = added.validation().document().records().get(0).mappingId();
        assertTrue(id1.startsWith("sha256:"));

        SssomMappingStore.Mutation updated = store.update(added.mappingRevision(), id1,
                Map.of("predicate_id", "skos:exactMatch", "confidence", "0.95"),
                Set.of("comment"),
                SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                SssomMappingStore.MutationGuard.none());
        MappingRecord row = updated.validation().document().records().get(0);
        assertEquals("skos:exactMatch", row.predicateId());
        assertEquals("0.95", row.value("confidence"));
        assertEquals("", row.value("comment"));
        assertNotEquals(id1, row.mappingId());

        // Stale revision fails closed
        SssomStoreException stale = assertThrows(SssomStoreException.class,
                () -> store.update(added.mappingRevision(), row.mappingId(),
                        Map.of("comment", "stale"), Set.of(),
                        SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                        SssomMappingStore.MutationGuard.none()));
        assertEquals("mapping_revision_conflict", stale.code());

        // Clearing required column fails closed
        SssomStoreException clearReq = assertThrows(SssomStoreException.class,
                () -> store.update(updated.mappingRevision(), row.mappingId(),
                        Map.of(), Set.of("predicate_id"),
                        SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                        SssomMappingStore.MutationGuard.none()));
        assertEquals("required_column_clear_forbidden", clearReq.code());
    }

    @Test
    void updateMetadataEditsSetMetadataAndPrefixMapUnderCas(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path storePath = root.resolve(".protege-mcp/mappings.sssom.tsv");
        SssomMappingStore store = new SssomMappingStore(root, storePath);
        String rev0 = store.read(SssomValidationPolicy.structural(), SssomEntityIndex.unavailable())
                .mappingRevision();

        SssomMappingStore.Mutation added = store.add(rev0,
                new MappingRecord(Map.of(
                        "subject_id", "ex:A",
                        "predicate_id", "skos:exactMatch",
                        "object_id", "ex:B",
                        "mapping_justification", "semapv:ManualMappingCuration")),
                Map.of("mapping_set_id", "https://example.org/set",
                        "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", "https://example.org/"),
                SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                SssomMappingStore.MutationGuard.none());

        SssomMappingStore.Mutation metaUpdated = store.updateMetadata(added.mappingRevision(),
                Map.of("mapping_set_title", "Domain Alignment Set",
                        "creator_id", List.of("https://orcid.org/0000-0001-2345-6789")),
                Set.of(),
                Map.of("ext", "https://external.example.org/vocab/"),
                Set.of(),
                SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                SssomMappingStore.MutationGuard.none());

        SssomDocument doc = metaUpdated.validation().document();
        assertEquals("Domain Alignment Set", doc.metadataText("mapping_set_title"));
        assertEquals("https://external.example.org/vocab/",
                doc.prefixMap().get("ext"));

        // Removing required metadata or redefining built-in prefix fails closed
        SssomStoreException rmLicense = assertThrows(SssomStoreException.class,
                () -> store.updateMetadata(metaUpdated.mappingRevision(),
                        Map.of(), Set.of("license"), Map.of(), Set.of(),
                        SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                        SssomMappingStore.MutationGuard.none()));
        assertEquals("required_metadata_remove_forbidden", rmLicense.code());

        SssomStoreException redefBuiltin = assertThrows(SssomStoreException.class,
                () -> store.updateMetadata(metaUpdated.mappingRevision(),
                        Map.of(), Set.of(), Map.of("skos", "https://evil.example/"), Set.of(),
                        SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                        SssomMappingStore.MutationGuard.none()));
        assertEquals("builtin_prefix_redefinition_forbidden", redefBuiltin.code());
    }

    @Test
    void extractsOboInOwlDbXrefAndSkosMatchesIntoCandidateStoreOnly(@TempDir Path root) throws Exception {
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        IRI ontIri = IRI.create("https://example.org/ont");
        OWLOntology ont = man.createOntology(ontIri);
        IRI subj = IRI.create("https://example.org/ont#DrugBatch");
        man.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(subj)));
        man.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(OWLRDFVocabulary.RDFS_LABEL.getIRI()),
                subj, df.getOWLLiteral("Drug Batch", "en")));
        man.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.geneontology.org/formats/oboInOwl#hasDbXref")),
                subj, df.getOWLLiteral("CHEBI:12345")));
        man.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.w3.org/2004/02/skos/core#exactMatch")),
                subj, IRI.create("https://spec.industrialontologies.org/ontology/core/Core/MaterialArtifact")));
        man.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.geneontology.org/formats/oboInOwl#hasDbXref")),
                subj, df.getOWLLiteral("UNKNOWN:999")));

        SssomOntologyExtractor.ExtractionResult extracted = SssomOntologyExtractor.extract(
                ont, Set.of(ont), false,
                Map.of("CHEBI", "http://purl.obolibrary.org/obo/CHEBI_"),
                null, 100,
                Map.of("mapping_set_id", "https://example.org/candidates"),
                Map.of());

        assertEquals(2, extracted.extractedCount());
        assertEquals(1, extracted.skippedCount());
        assertFalse(extracted.truncated());
        assertEquals(List.of("UNKNOWN"), extracted.unresolvedPrefixes());
        assertEquals("http://www.geneontology.org/formats/oboInOwl#",
                extracted.document().prefixMap().get("oboInOwl"));

        Files.createDirectories(root.resolve(".protege-mcp"));
        Path canonicalPath = root.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatePath = root.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
        SssomMappingStore canonicalStore = new SssomMappingStore(root, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(root, candidatePath);
        String candRev0 = candidateStore.read(SssomValidationPolicy.structural(),
                SssomEntityIndex.unavailable()).mappingRevision();

        Map<String, Object> staged = SssomAlignmentTriageService.stageExtracted(
                candidateStore, candRev0, extracted, SssomMappingStore.ImportMode.REPLACE,
                SssomValidationPolicy.structural(), SssomEntityIndex.unavailable(),
                SssomMappingStore.MutationGuard.none());
        assertEquals(2, staged.get("record_count"));
        assertTrue(Files.exists(candidatePath));
        assertFalse(Files.exists(canonicalPath));
    }
}
