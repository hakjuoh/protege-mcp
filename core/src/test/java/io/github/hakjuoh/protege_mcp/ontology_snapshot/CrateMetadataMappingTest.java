package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class CrateMetadataMappingTest {

    @Test
    void mapsDctermsAndRdfsAnnotations() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "My Ontology", "en", null),
                OntologyAnnotation.literal(CrateMetadataMapping.RDFS_COMMENT, "A test ontology.", "en", null),
                OntologyAnnotation.iri(CrateMetadataMapping.DCT_LICENSE,
                        "https://spdx.org/licenses/Apache-2.0"),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR, "Ada Lovelace", null, null),
                OntologyAnnotation.literal(CrateMetadataMapping.OWL_VERSION_INFO, "1.0.0", null, null)));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertEquals("My Ontology", mapped.title());
        assertEquals("A test ontology.", mapped.description());
        assertEquals(Map.of("@id", "https://spdx.org/licenses/Apache-2.0"), mapped.license());
        assertEquals("Person", mapped.creatorEntities().get(0).get("@type"));
        assertEquals("Ada Lovelace", mapped.creatorEntities().get(0).get("name"));
        assertEquals("1.0.0", mapped.versionInfo());
        assertEquals("https://spdx.org/licenses/Apache-2.0", mapped.licenseEntity().get("@id"));
    }

    @Test
    void policyMapLicenseThreadsNameIntoLicenseEntity() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.iri(CrateMetadataMapping.DCT_CREATOR,
                        "https://example.org/people/ada")));
        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                new CrateMetadataMapping.PolicyFallback(Map.of("license",
                        Map.of("@id", "https://spdx.org/licenses/CC-BY-4.0",
                                "name", "Creative Commons Attribution 4.0"))));
        assertEquals("Creative Commons Attribution 4.0",
                mapped.licenseEntity().get("name"));
        assertFalse(mapped.licenseEntity().containsKey("description"),
                "license entity must never gain a description");
        // IRI-only creator still has no name: no derivation from IRIs.
        assertFalse(mapped.creatorEntities().get(0).containsKey("name"));
    }

    @Test
    void missingAnnotationsYieldAbsentFields() {
        OntologySnapshot snapshot = snapshot(List.of());

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertNull(mapped.title());
        assertNull(mapped.description());
        assertNull(mapped.license());
        assertTrue(mapped.creators().isEmpty());
        assertNull(mapped.versionInfo());
    }

    @Test
    void languagePreferencePicksEnglishThenFirst() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Ontologie", "fr", null),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Ontology", "en", null)));

        assertEquals("Ontology", CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none()).title());

        OntologySnapshot frenchOnly = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Ontologie", "fr", null)));
        assertEquals("Ontologie", CrateMetadataMapping.map(frenchOnly,
                CrateMetadataMapping.PolicyFallback.none()).title());
    }

    @Test
    void policyFallbackUsedOnlyWhenOntologyLacksValue() {
        OntologySnapshot snapshot = snapshot(List.of());
        CrateMetadataMapping.PolicyFallback fallback = new CrateMetadataMapping.PolicyFallback(
                Map.of("title", "Policy Title", "license", "MIT", "creator", "Policy Author"));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot, fallback);

        assertEquals("Policy Title", mapped.title());
        assertEquals("MIT", mapped.license());
        assertEquals("Policy Author", mapped.creators().get(0).name());
        assertNull(mapped.licenseEntity());

        OntologySnapshot withTitle = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Ontology Title", "en", null)));
        assertEquals("Ontology Title", CrateMetadataMapping.map(withTitle, fallback).title());
    }

    @Test
    void iriCreatorAndLiteralLicense() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.iri(CrateMetadataMapping.DCT_CREATOR, "https://example.org/alice"),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_LICENSE, "CC-BY-4.0", null, null)));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertEquals("https://example.org/alice", mapped.creatorEntities().get(0).get("@id"));
        assertEquals("CC-BY-4.0", mapped.license());
        assertNull(mapped.licenseEntity());
    }

    private static OntologySnapshot snapshot(List<OntologyAnnotation> annotations) {
        return new OntologySnapshot("https://example.org/ont", null, false, 0, 0, Map.of(), 0,
                annotations.size(), List.of(), List.of(), annotations);
    }
}
