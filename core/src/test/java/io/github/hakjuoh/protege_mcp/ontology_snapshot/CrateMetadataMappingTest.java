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

    @Test
    void mapsDctermsAbstractBcp47EnglishAndXsdAnyUriLicense() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Titel", "de", null),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE, "Title", "en-US", null),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_ABSTRACT,
                        "Abstract description.", "en-GB", null),
                OntologyAnnotation.literal(CrateMetadataMapping.RDFS_COMMENT,
                        "Fallback comment.", "en", null),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_LICENSE,
                        "http://opensource.org/licenses/MIT", null,
                        CrateMetadataMapping.XSD_ANY_URI)));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertEquals("Title", mapped.title());
        assertEquals("Abstract description.", mapped.description());
        assertEquals("dcterms:abstract", mapped.descriptionSource());
        assertEquals(Map.of("@id", "http://opensource.org/licenses/MIT"), mapped.license());
        assertEquals("CreativeWork", mapped.licenseEntity().get("@type"));
        assertEquals("http://opensource.org/licenses/MIT", mapped.licenseEntity().get("@id"));
        assertEquals("http://opensource.org/licenses/MIT", mapped.licenseEntity().get("name"));
    }

    @Test
    void mapsLegacyDcContributorPublisherAndPlainUrlLicense() {
        OntologySnapshot snapshot = snapshot(List.of(
                OntologyAnnotation.literal(CrateMetadataMapping.DC_TITLE, "Legacy Title", null, null),
                OntologyAnnotation.literal(CrateMetadataMapping.DC_DESCRIPTION, "Legacy desc.", "en", null),
                OntologyAnnotation.literal(CrateMetadataMapping.DC_CONTRIBUTOR, "Barry Smith", null, null),
                OntologyAnnotation.iri(CrateMetadataMapping.DCT_PUBLISHER, "https://emmc.eu"),
                OntologyAnnotation.literal(CrateMetadataMapping.DCT_LICENSE,
                        "https://creativecommons.org/licenses/by/4.0/legalcode", null, null)));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertEquals("Legacy Title", mapped.title());
        assertEquals("Legacy desc.", mapped.description());
        assertEquals("dc:description", mapped.descriptionSource());
        assertEquals(1, mapped.contributors().size());
        assertEquals("Barry Smith", mapped.contributors().get(0).name());
        assertEquals(1, mapped.publishers().size());
        assertEquals("https://emmc.eu", mapped.publishers().get(0).id());
        assertEquals("Organization", mapped.publisherEntities().get(0).get("@type"));
        assertEquals(Map.of("@id", "https://creativecommons.org/licenses/by/4.0/legalcode"),
                mapped.license());
        assertEquals("CreativeWork", mapped.licenseEntity().get("@type"));
    }

    @Test
    void resolvesIriAgentNamesFromSnapshotAgentLabels() {
        String orcid = "https://orcid.org/0000-0002-1560-809X";
        String orgUrl = "https://emmc.eu";
        OntologySnapshot snapshot = new OntologySnapshot("https://example.org/ont", null, false,
                0, 0, Map.of(), 0, 2, List.of(), List.of(),
                List.of(OntologyAnnotation.iri(CrateMetadataMapping.DCT_CREATOR, orcid),
                        OntologyAnnotation.iri(CrateMetadataMapping.DCT_PUBLISHER, orgUrl)),
                null,
                Map.of(orcid, "Jesper Friis", orgUrl, "EMMC ASBL"));

        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot,
                CrateMetadataMapping.PolicyFallback.none());

        assertEquals("Jesper Friis", mapped.creatorEntities().get(0).get("name"));
        assertEquals("EMMC ASBL", mapped.publisherEntities().get(0).get("name"));
    }

    private static OntologySnapshot snapshot(List<OntologyAnnotation> annotations) {
        return new OntologySnapshot("https://example.org/ont", null, false, 0, 0, Map.of(), 0,
                annotations.size(), List.of(), List.of(), annotations);
    }
}
