package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

class ProjectCrateGeneratorTest {

    private static final String ONT = "https://example.org/ont/root";
    private static final String VER = "https://example.org/ont/root/1.0.0";

    @Test
    void generatesValidCrateWithExtensionAndPreview(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = snapshot(null);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(
                snapshot, options, CrateMetadataMapping.PolicyFallback.none(), List.of());

        Path manifest = temp.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, crate.metadataJson());
        var result = RoCrateProjectProfileValidator.validate(manifest, RoCrateVersion.V1_1,
                crate.profile());
        assertTrue(result.valid(), () -> result.issues().toString());

        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode descriptor = entity(document, "ro-crate-metadata.json");
        assertEquals("https://w3id.org/ro/crate/1.1",
                descriptor.get("conformsTo").path("@id").asText());
        JsonNode root = entity(document, "./");
        assertEquals("Root Ontology", root.get("name").asText());
        assertEquals(ProjectInteroperability.PROFILE_IRI,
                root.get("conformsTo").path("@id").asText());
        assertFalse(root.has("license"));
        JsonNode ontology = entity(document, ONT);
        assertEquals(42, ontology.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY).intValue());
        assertEquals(VER, ontology.get(RoCrateOntologyExtension.VERSION_IRI_KEY).asText());
        JsonNode imported = entity(document, "https://example.org/ont/imported");
        assertEquals(true, imported.get(RoCrateOntologyExtension.DETACHED_KEY).booleanValue());
        assertFalse(imported.has("contentSize"));
        JsonNode preview = entity(document, ProjectCrateGenerator.PREVIEW_FILE);
        assertEquals("text/html", preview.get("encodingFormat").asText());
        assertTrue(crate.previewHtml().contains("Root Ontology"));
        assertTrue(crate.previewHtml().contains("https://example.org/ont/imported"));
    }

    @Test
    void embedsQcEvidenceAndProvenanceAgent() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        OntologySnapshot snapshot = snapshot(qc);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());

        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode ontology = entity(document, ONT);
        assertEquals("pass", ontology.get(RoCrateOntologyExtension.QC_GATE_KEY).asText());
        assertEquals("policy-sha", ontology.get(RoCrateOntologyExtension.POLICY_SHA256_KEY).asText());
        assertEquals(1, ontology.get(RoCrateOntologyExtension.QC_STAGES_KEY).size());
        JsonNode action = entity(document, "#crate-action");
        assertNotNull(action.get("agent"));
        assertEquals("https://github.com/hakjuoh/protege-mcp",
                action.get("instrument").path("@id").asText());
    }

    @Test
    void noQcOmitsQcProperties() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertFalse(ontology.has(RoCrateOntologyExtension.QC_GATE_KEY));
        assertFalse(ontology.has(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY));
    }

    @Test
    void goldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot snapshot = snapshot(null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertMatchesFixture("single-ontology-crate.json", crate.metadataJson());
        assertCrateValid(crate);
    }

    @Test
    void multiOntologyGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot module = new OntologySnapshot("https://example.org/ont/module",
                "https://example.org/ont/module/1.0.0", false, 7, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/module",
                        "https://example.org/ont/module/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Module Ontology", "en", null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(module));
        assertMatchesFixture("multi-ontology-crate.json", crate.metadataJson());
        assertCrateValid(crate);
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode moduleEntity = entity(document, "https://example.org/ont/module");
        assertEquals(7, moduleEntity.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY).intValue());
        JsonNode root = entity(document, "./");
        assertTrue(hasPart(root, "https://example.org/ont/module"),
                "root hasPart must list the extra ontology");
    }

    @Test
    void extraOntologyAlsoImportedEmitsOneEntityAndOneHasPart() throws Exception {
        // The most common multi-ontology shape: the root imports the module and
        // both are bound as extras. The module IRI must appear exactly once in
        // @graph (no entity_id_duplicate) and once in root hasPart, and the
        // module's creator entity must be present so its creator ref resolves.
        String module = "https://example.org/ont/module";
        OntologySnapshot root = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(module),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow(module, "https://example.org/ont/module/1.0.0",
                                null, "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
        OntologySnapshot moduleSnapshot = new OntologySnapshot(module,
                "https://example.org/ont/module/1.0.0", false, 7, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow(module, "https://example.org/ont/module/1.0.0",
                        null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Module Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Grace Hopper", null, null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(root,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(moduleSnapshot));
        assertCrateValid(crate);
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        int moduleEntities = 0;
        for (JsonNode node : document.get("@graph")) {
            if (module.equals(node.path("@id").asText())) {
                moduleEntities++;
            }
        }
        assertEquals(1, moduleEntities, "module IRI must be emitted exactly once");
        JsonNode rootEntity = entity(document, "./");
        int hasPartCount = 0;
        for (JsonNode part : rootEntity.get("hasPart")) {
            if (module.equals(part.path("@id").asText())) {
                hasPartCount++;
            }
        }
        assertEquals(1, hasPartCount, "hasPart must list the module once");
        JsonNode moduleEntity = entity(document, module);
        assertEquals(7, moduleEntity.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY).intValue(),
                "the bound module snapshot (not the detached import row) must win");
        assertTrue(moduleEntity.has("creator"), "module creator ref must be emitted");
        boolean creatorPresent = false;
        for (JsonNode node : document.get("@graph")) {
            if ("Grace Hopper".equals(node.path("name").asText())) {
                creatorPresent = true;
            }
        }
        assertTrue(creatorPresent, "module creator entity must be present in @graph");
    }

    @Test
    void qcPassGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0),
                        new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                2, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertMatchesFixture("qc-pass-crate.json", crate.metadataJson());
        assertCrateValid(crate);
    }

    @Test
    void qcFailGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("fail",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "fail", 2),
                        new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                2, 0, 2, "sha256:" + "b".repeat(64), "rdf-fp", "policy-sha", "HermiT", false);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertMatchesFixture("qc-fail-crate.json", crate.metadataJson());
        // A failing QC gate is still a well-formed crate: the evidence is recorded.
        assertCrateValid(crate);
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertEquals("fail", ontology.get(RoCrateOntologyExtension.QC_GATE_KEY).asText());
        assertEquals(2, ontology.get(RoCrateOntologyExtension.QC_FINDING_COUNT_KEY).intValue());
    }

    @Test
    void versionInfoUsesCompactOwlKey() throws Exception {
        OntologySnapshot versioned = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3, "ObjectProperty", 1), 4, 2,
                List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.OWL_VERSION_INFO,
                        "1.0.0", null, null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(versioned,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertEquals("1.0.0", ontology.get(RoCrateOntologyExtension.OWL_VERSION_INFO_KEY).asText());
        assertFalse(ontology.has("versionInfo"),
                "bare versionInfo is undefined in the RO-Crate @context");
        assertFalse(ontology.has(CrateMetadataMapping.OWL_VERSION_INFO),
                "full-IRI property keys are unexpected compaction keys; use owl:versionInfo");
        assertCrateValid(crate);
    }

    @Test
    void previewLinksAttachedFiles() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(new ProjectCrateGenerator.AttachedFile("reports/qc.json",
                                "application/json", "sha256:" + "c".repeat(64), 128),
                        new ProjectCrateGenerator.AttachedFile("reports/diff.json",
                                "application/json", null, 64)));
        assertTrue(crate.previewHtml().contains("href=\"reports/qc.json\""),
                "preview must link attached reports/qc.json");
        assertTrue(crate.previewHtml().contains("href=\"reports/diff.json\""),
                "preview must link attached reports/diff.json");
    }

    @Test
    void entityTypeCountsAndQcStagesAreHoistedRefs() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0),
                        new OntologySnapshot.QcEvidence.StageEvidence("profile", "fail", 2)),
                2, 0, 2, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode ontology = entity(document, ONT);
        JsonNode counts = ontology.get(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY);
        assertTrue(counts.isArray(), "entityTypeCounts must be a ref array");
        assertEquals(2, counts.size());
        assertEquals(ONT + "#entity-type-count-Class", counts.get(0).path("@id").asText());
        JsonNode classCount = entity(document, ONT + "#entity-type-count-Class");
        assertEquals("PropertyValue", classCount.get("@type").asText());
        assertEquals("Class", classCount.get("name").asText());
        assertEquals(3, classCount.get("value").intValue(),
                "hoisted count value must use the context-mapped value term");
        assertFalse(classCount.has("count"), "bare count key is undefined in the RO-Crate @context");
        JsonNode stages = ontology.get(RoCrateOntologyExtension.QC_STAGES_KEY);
        assertTrue(stages.isArray(), "qcStages must be a ref array");
        assertEquals(ONT + "#qc-stage-0", stages.get(0).path("@id").asText());
        assertEquals(ONT + "#qc-stage-1", stages.get(1).path("@id").asText());
        JsonNode stage1 = entity(document, ONT + "#qc-stage-1");
        assertEquals("profile", stage1.get("name").asText());
        assertEquals("fail", stage1.get("value").asText());
        assertFalse(stage1.has("stage"), "hoisted stage must use name, not bare stage");
        assertFalse(stage1.has("status"), "hoisted stage must use value, not bare status");
        assertEquals(2, stage1.get(RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY).intValue(),
                "hoisted findingCount must use the compact pmcp:findingCount key");
        assertFalse(stage1.has("findingCount"),
                "bare findingCount key is undefined in the RO-Crate @context");
        assertCrateValid(crate);
    }

    @Test
    void generatedOutputUsesOnlyContextMappedOrFullIriKeys() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        // Every key in @graph must be a JSON-LD reserved key, a term defined in one of
        // the normative RO-Crate @contexts (verified against the fetched 1.1/1.2/1.3
        // contexts), or a compact prefix:local key bound by the @context prefix map.
        // Full-IRI property keys are forbidden: external validators reject them as
        // unexpected compaction keys, and anything else would be dropped on expansion.
        java.util.Set<String> allowed = java.util.Set.of("@id", "@type", "@context", "@graph",
                "@value", "@language", "@list", "@set", "@base", "@vocab", "@prefix", "@nest",
                "@index", "@container", "@reverse", "@included", "@protected", "@version");
        for (JsonNode entity : ContractJson.mapper().readTree(crate.metadataJson()).get("@graph")) {
            java.util.Iterator<String> keys = entity.fieldNames();
            while (keys.hasNext()) {
                String key = keys.next();
                assertTrue(allowed.contains(key) || isNormativeTerm(key)
                                || isCompactPrefixKey(key),
                        "key is neither context-mapped nor a bound compact key: " + key
                                + " on " + entity);
                assertFalse(key.startsWith("http://") || key.startsWith("https://"),
                        "full-IRI property keys must not appear in @graph: " + key);
            }
        }
    }

    /** Compact keys bound by the fixed @context prefix map: pmcp:, wfrun:, owl:. */
    private static boolean isCompactPrefixKey(String key) {
        return key.startsWith("pmcp:") || key.startsWith("wfrun:") || key.startsWith("owl:");
    }

    /** The generated @context: normative version string plus the fixed three-prefix map. */
    private static void assertContextArray(JsonNode document, RoCrateVersion version) {
        JsonNode context = document.get("@context");
        assertTrue(context.isArray(), "@context must be an array");
        assertEquals(2, context.size());
        assertEquals(version.context(), context.get(0).asText());
        JsonNode prefixMap = context.get(1);
        assertTrue(prefixMap.isObject());
        assertEquals(3, prefixMap.size());
        assertEquals(RoCrateOntologyExtension.NAMESPACE, prefixMap.get("pmcp").asText());
        assertEquals(RoCrateOntologyExtension.WFRUN_NAMESPACE, prefixMap.get("wfrun").asText());
        assertEquals(RoCrateOntologyExtension.OWL_NAMESPACE, prefixMap.get("owl").asText());
    }

    /** Terms present in the normative RO-Crate 1.1/1.2/1.3 contexts. */
    private static boolean isNormativeTerm(String key) {
        return switch (key) {
            case "about", "actionStatus", "additionalType", "affiliation", "agent", "author",
                    "citation", "conformsTo", "contactPoint", "contactType", "contentSize",
                    "contributor", "creator", "datePublished", "description", "email",
                    "encodingFormat", "endTime", "funder", "funding", "hasPart", "identifier",
                    "instrument", "isBasedOn", "keywords", "license", "mainEntity", "maintainer",
                    "name", "object", "propertyID", "publisher", "result", "sameAs", "url",
                    "value", "version" -> true;
            default -> false;
        };
    }

    @Test
    void anonymousOntologyAlsoHoistsCounts() throws Exception {
        OntologySnapshot anon = new OntologySnapshot(null, null, true, 5, 4,
                Map.of("Class", 1), 1, 0, List.of(), List.of(), List.of(), null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(anon,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode ontology = entity(document, "#ontology");
        JsonNode counts = ontology.get(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY);
        assertTrue(counts.isArray());
        assertEquals("#entity-type-count-Class",
                counts.get(0).path("@id").asText());
        JsonNode count = entity(document, "#entity-type-count-Class");
        assertEquals(1, count.get("value").intValue());
        assertCrateValid(crate);
    }

    @Test
    void anonymousOntologyWithQcHoistsStageRefsToSingleFragmentBase() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        OntologySnapshot anon = new OntologySnapshot(null, null, true, 5, 4,
                Map.of("Class", 1), 1, 0, List.of(), List.of(), List.of(), qc);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(anon,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode ontology = entity(document, "#ontology");
        JsonNode stages = ontology.get(RoCrateOntologyExtension.QC_STAGES_KEY);
        assertTrue(stages.isArray());
        assertEquals("#qc-stage-0", stages.get(0).path("@id").asText());
        JsonNode stage = entity(document, "#qc-stage-0");
        assertEquals(0, stage.get(RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY).intValue());
        assertCrateValid(crate);
    }

    @Test
    void extraSnapshotQcStageRefsAnchorToExtraOntologyId() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        OntologySnapshot module = new OntologySnapshot("https://example.org/ont/module",
                "https://example.org/ont/module/1.0.0", false, 7, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/module",
                        "https://example.org/ont/module/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Module Ontology", "en", null)),
                qc);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(module));
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode moduleEntity = entity(document, "https://example.org/ont/module");
        JsonNode stages = moduleEntity.get(RoCrateOntologyExtension.QC_STAGES_KEY);
        assertTrue(stages.isArray());
        assertEquals("https://example.org/ont/module#qc-stage-0",
                stages.get(0).path("@id").asText());
        JsonNode stage = entity(document, "https://example.org/ont/module#qc-stage-0");
        assertEquals("structural", stage.get("name").asText());
        assertEquals("pass", stage.get("value").asText());
        assertCrateValid(crate);
    }

    @Test
    void previewIsContextualEntityNotInHasPartButStaysInGraphAndAction() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertCrateValid(crate);
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode root = entity(document, "./");
        assertFalse(hasPart(root, ProjectCrateGenerator.PREVIEW_FILE),
                "preview is a Contextual Entity, not a File Data Entity, so it must not be "
                        + "listed in root hasPart");
        JsonNode preview = entity(document, ProjectCrateGenerator.PREVIEW_FILE);
        assertEquals("CreativeWork", preview.get("@type").asText(),
                "preview must be a CreativeWork Contextual Entity");
        assertEquals("./", preview.get("about").path("@id").asText(),
                "preview about must reference the root Dataset");
        assertTrue(preview.has("encodingFormat") && preview.has("contentSize")
                && preview.has(RoCrateOntologyExtension.SHA256_KEY),
                "preview keeps digest-tracking fields on the Contextual Entity");
        JsonNode action = entity(document, "#crate-action");
        boolean inResult = false;
        for (JsonNode r : action.get("result")) {
            if (ProjectCrateGenerator.PREVIEW_FILE.equals(r.path("@id").asText())) inResult = true;
        }
        assertTrue(inResult, "preview must stay in #crate-action result");
    }

    @Test
    void rootAuthorMirrorsCreatorsOnlyWhenPresent() throws Exception {
        ProjectCrateGenerator.GeneratedCrate withCreators = ProjectCrateGenerator.generate(
                snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode root = entity(ContractJson.mapper().readTree(withCreators.metadataJson()), "./");
        assertNotNull(root.get("author"), "root author must be set when creators exist");
        OntologySnapshot noCreators = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
        ProjectCrateGenerator.GeneratedCrate without = ProjectCrateGenerator.generate(noCreators,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertFalse(entity(ContractJson.mapper().readTree(without.metadataJson()), "./").has("author"),
                "root author must be omitted when there are no creators");
    }

    @Test
    void ontologySpecEntityEmittedOnceAndDedupedAgainstProfiles() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        int specEntities = 0;
        for (JsonNode node : document.get("@graph")) {
            if (ProjectInteroperability.OWL2_SPEC.equals(node.path("@id").asText())) specEntities++;
        }
        assertEquals(1, specEntities, "OWL2 spec entity must appear exactly once");
        // Custom spec IRI equal to the profile IRI must not duplicate the profile entity.
        ProjectCrateGenerator.Options custom = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), ProjectInteroperability.PROFILE_IRI,
                ProjectInteroperability.PROFILE_IRI, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate deduped = ProjectCrateGenerator.generate(snapshot(null),
                custom, CrateMetadataMapping.PolicyFallback.none(), List.of());
        int profileEntities = 0;
        for (JsonNode node : ContractJson.mapper().readTree(deduped.metadataJson()).get("@graph")) {
            if (ProjectInteroperability.PROFILE_IRI.equals(node.path("@id").asText())) profileEntities++;
        }
        assertEquals(1, profileEntities, "spec IRI equal to profile IRI must not duplicate");
    }

    @Test
    void toolEntityCarriesUrlAndVersionWhenKnown() throws Exception {
        ProjectCrateGenerator.Options versioned = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                null, null, "0.9.0");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                versioned, CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode tool = entity(ContractJson.mapper().readTree(crate.metadataJson()),
                ProjectCrateGenerator.TOOL_ID);
        assertEquals(ProjectCrateGenerator.TOOL_ID, tool.get("url").asText());
        assertEquals("0.9.0", tool.get("version").asText());
        // Unknown-version sentinel: url still present, version omitted.
        ProjectCrateGenerator.Options unknown = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                null, null, "0.0.0");
        ProjectCrateGenerator.GeneratedCrate noVersion = ProjectCrateGenerator.generate(snapshot(null),
                unknown, CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode tool2 = entity(ContractJson.mapper().readTree(noVersion.metadataJson()),
                ProjectCrateGenerator.TOOL_ID);
        assertEquals(ProjectCrateGenerator.TOOL_ID, tool2.get("url").asText());
        assertFalse(tool2.has("version"), "unknown version must not be emitted");
    }

    @Test
    void licenseOmissionIsVersionIndependent() throws Exception {
        for (RoCrateVersion version : List.of(RoCrateVersion.V1_1, RoCrateVersion.V1_2,
                RoCrateVersion.V1_3)) {
            ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                    "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                    null, null, null, List.of(), null, null, version);
            ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(
                    snapshot(null), options, CrateMetadataMapping.PolicyFallback.none(), List.of());
            JsonNode root = entity(ContractJson.mapper().readTree(crate.metadataJson()), "./");
            assertFalse(root.has("license"), version + " must not invent a license");
            // Internal validation stays valid without a license for every version.
            Path dir = Files.createTempDirectory("crate-nolicense");
            Path manifest = dir.resolve(version.metadataFile());
            Files.writeString(manifest, crate.metadataJson());
            var result = RoCrateProjectProfileValidator.validate(manifest, version, crate.profile());
            assertTrue(result.valid(), () -> version + ": " + result.issues());
            Files.deleteIfExists(manifest);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    void v12AndV13ProfileEntitiesUseFormalProfileTypes() throws Exception {
        for (RoCrateVersion version : List.of(RoCrateVersion.V1_2, RoCrateVersion.V1_3)) {
            ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                    "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                    null, null, null, List.of(), null, null, version);
            ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(
                    snapshot(null), options, CrateMetadataMapping.PolicyFallback.none(), List.of());
            JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
            JsonNode profile = entity(document, ProjectInteroperability.PROFILE_IRI);
            assertTrue(profile.get("@type").isArray(), version + " profile @type must be an array");
            assertEquals(2, profile.get("@type").size());
            assertEquals("CreativeWork", profile.get("@type").get(0).asText());
            assertEquals("Profile", profile.get("@type").get(1).asText());
            assertContextArray(document, version);
            Path dir = Files.createTempDirectory("crate-" + version.version());
            Path manifest = dir.resolve(version.metadataFile());
            Files.writeString(manifest, crate.metadataJson());
            var result = RoCrateProjectProfileValidator.validate(manifest, version, crate.profile());
            assertTrue(result.valid(), () -> version + ": " + result.issues());
            Files.deleteIfExists(manifest);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    void v10DescriptorUsesJsonldFilenameAndContext() throws Exception {
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_0);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(
                snapshot(null), options, CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        assertContextArray(document, RoCrateVersion.V1_0);
        JsonNode descriptor = entity(document, "ro-crate-metadata.jsonld");
        assertEquals("https://w3id.org/ro/crate/1.0",
                descriptor.get("conformsTo").path("@id").asText());
        Path dir = Files.createTempDirectory("crate-v10");
        Path manifest = dir.resolve("ro-crate-metadata.jsonld");
        Files.writeString(manifest, crate.metadataJson());
        var result = RoCrateProjectProfileValidator.validate(manifest, RoCrateVersion.V1_0,
                crate.profile());
        assertTrue(result.valid(), () -> result.issues().toString());
        Files.deleteIfExists(manifest);
        Files.deleteIfExists(dir);
    }

    @Test
    void rootAuthorIsArrayWithTwoCreators() throws Exception {
        OntologySnapshot twoCreators = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Root Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Ada Lovelace", null, null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Grace Hopper", null, null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(twoCreators,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode root = entity(document, "./");
        JsonNode authors = root.get("author");
        assertTrue(authors.isArray(), "two creators must produce an author array");
        assertEquals(2, authors.size());
        // Author entries are refs to creator contextual entities; resolve them by name.
        java.util.Set<String> authorNames = new java.util.LinkedHashSet<>();
        authors.forEach(a -> authorNames.add(
                entity(document, a.path("@id").asText()).path("name").asText()));
        assertTrue(authorNames.contains("Ada Lovelace"), () -> "authors: " + authorNames);
        assertTrue(authorNames.contains("Grace Hopper"), () -> "authors: " + authorNames);
        assertCrateValid(crate);
    }

    @Test
    void toolVersionNullEmitsNoVersionKey() throws Exception {
        // 13-arg overload (no toolVersion): no version key on the tool entity.
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                null, null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                options, CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode tool = entity(ContractJson.mapper().readTree(crate.metadataJson()),
                ProjectCrateGenerator.TOOL_ID);
        assertFalse(tool.has("version"), "null toolVersion must emit no version key");
        assertEquals(ProjectCrateGenerator.TOOL_ID, tool.get("url").asText());
    }

    @Test
    void qcPresentWithEmptyStagesEmitsNoQcStagesKey() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(), 0, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT",
                true);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertFalse(ontology.has(RoCrateOntologyExtension.QC_STAGES_KEY),
                "empty stage list must not emit a spurious qcStages key");
        assertTrue(ontology.has(RoCrateOntologyExtension.QC_GATE_KEY));
        assertCrateValid(crate);
    }

    private static void assertMatchesFixture(String name, String actual) throws Exception {
        Path resolved = resolveFixture(name);
        if (Boolean.getBoolean("protege.crate.fixture.update")) {
            Files.writeString(resolved, actual);
        }
        assertEquals(Files.readString(resolved), actual,
                "golden fixture must be regenerated by the real generator");
    }

    private static Path resolveFixture(String name) {
        Path fixture = Path.of("src", "test", "resources", "fixtures", "crate", name);
        Path resolved = Files.exists(fixture) ? fixture : Path.of("core").resolve(fixture);
        assertTrue(Files.exists(resolved), "golden fixture missing: " + resolved);
        return resolved;
    }

    private static void assertCrateValid(ProjectCrateGenerator.GeneratedCrate crate)
            throws Exception {
        Path dir = Files.createTempDirectory("crate-golden-validate");
        try {
            Path manifest = dir.resolve(crate.version().metadataFile());
            Files.writeString(manifest, crate.metadataJson());
            var result = RoCrateProjectProfileValidator.validate(manifest, crate.version(),
                    crate.profile());
            assertTrue(result.valid(), () -> result.issues().toString());
        } finally {
            Files.deleteIfExists(dir.resolve(crate.version().metadataFile()));
            Files.deleteIfExists(dir);
        }
    }

    private static boolean hasPart(JsonNode root, String id) {
        JsonNode parts = root.get("hasPart");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (id.equals(part.path("@id").asText())) {
                    return true;
                }
            }
            return false;
        }
        return id.equals(parts.path("@id").asText());
    }

    @Test
    void boundOntologyEmitsFileEntityImportsDagAndVersionIriResolution() throws Exception {
        String coreIri = "https://example.org/ont/core";
        String coreVer = "https://example.org/ont/core/202601";
        String domainIri = "https://example.org/ont/domain";
        OntologySnapshot root = new OntologySnapshot(ONT, VER, false, 10, 5,
                Map.of("Class", 2), 2, 1, List.of(coreIri, domainIri),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow(coreIri, coreVer, null, "direct", 1, true),
                        new ImportedOntologyRow(domainIri, null, null, "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Suite Root", "en", null)),
                null);
        OntologySnapshot coreSnap = new OntologySnapshot(coreIri, coreVer, false, 20, 10,
                Map.of("Class", 5), 5, 1, List.of(),
                List.of(new ImportedOntologyRow(coreIri, coreVer, null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_ABSTRACT,
                        "Core module abstract.", "en", null)),
                null);
        // domain imports core by its version IRI; generator must link pmcp:imports to canonical coreIri.
        OntologySnapshot domainSnap = new OntologySnapshot(domainIri, null, false, 15, 8,
                Map.of("Class", 3), 3, 0, List.of(coreVer),
                List.of(new ImportedOntologyRow(domainIri, null, null, "root", 0, true)),
                List.of(), null);

        List<ProjectCrateGenerator.BoundOntology> bound = List.of(
                new ProjectCrateGenerator.BoundOntology(coreSnap, "core/Core.rdf",
                        "application/rdf+xml", 1234L, "a".repeat(64)),
                new ProjectCrateGenerator.BoundOntology(domainSnap, "domain/Domain.rdf",
                        "application/rdf+xml", 567L, "b".repeat(64)));
        ProjectCrateGenerator.DescriptionOverrides overrides =
                new ProjectCrateGenerator.DescriptionOverrides(
                        "Suite root authored description.",
                        Map.of(domainIri, "Domain module authored description."),
                        false, Map.of());

        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generateBound(
                root,
                ProjectCrateGenerator.Options.project("suite", "AboutSuite.rdf", "2026-12-25"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), bound, overrides);
        assertCrateValid(crate);
        assertEquals(RoCrateOntologyExtension.QC_STATUS_NOT_RUN, crate.qcStatus());
        assertTrue(crate.metadataGaps().isEmpty(), () -> crate.metadataGaps().toString());

        JsonNode doc = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode rootEntity = entity(doc, "./");
        assertEquals("Suite root authored description.", rootEntity.get("description").asText());
        assertTrue(hasPart(rootEntity, "core/Core.rdf"));
        assertTrue(hasPart(rootEntity, "domain/Domain.rdf"));

        JsonNode coreFile = entity(doc, "core/Core.rdf");
        assertEquals("File", coreFile.get("@type").asText());
        assertEquals("1234", coreFile.get("contentSize").asText());
        assertEquals("a".repeat(64), coreFile.get(RoCrateOntologyExtension.SHA256_KEY).asText());
        assertEquals(coreIri, coreFile.get("about").path("@id").asText());

        JsonNode domainOnt = entity(doc, domainIri);
        assertEquals("Domain module authored description.", domainOnt.get("description").asText());
        assertEquals(coreIri, domainOnt.get(RoCrateOntologyExtension.IMPORTS_KEY).path("@id").asText());
        assertTrue(crate.previewHtml().contains("Bound ontology modules"));
        assertTrue(crate.previewHtml().contains("Module import graph"));
    }

    @Test
    void mergesSiblingModuleAgentLabelsAndEmitsQcStageFailureDescription() throws Exception {
        String orcid = "https://orcid.org/0000-0002-1560-809X";
        String contributorsIri = "https://example.org/ont/contributors";
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("fail",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("reasoner", "fail", 1,
                        "reasoner reported fail (consistent=true, unsatisfiable_count=20)")),
                1, 0, 1, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        OntologySnapshot root = new OntologySnapshot(ONT, VER, false, 10, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true)),
                List.of(OntologyAnnotation.iri(CrateMetadataMapping.DCT_CREATOR, orcid)),
                qc, Map.of());
        OntologySnapshot contributors = new OntologySnapshot(contributorsIri, null, false, 3, 0,
                Map.of("NamedIndividual", 1), 1, 0, List.of(),
                List.of(new ImportedOntologyRow(contributorsIri, null, null, "root", 0, true)),
                List.of(), null, Map.of(orcid, "Jesper Friis"));

        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generateBound(
                root,
                ProjectCrateGenerator.Options.project("emmo-like", "root.ttl", "2026-12-25"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(),
                List.of(new ProjectCrateGenerator.BoundOntology(contributors, "contributors.ttl",
                        "text/turtle", 120L, "c".repeat(64))),
                ProjectCrateGenerator.DescriptionOverrides.none());
        assertCrateValid(crate);
        JsonNode doc = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode person = entity(doc, orcid);
        assertEquals("Jesper Friis", person.get("name").asText());
        JsonNode stage = entity(doc, ONT + "#qc-stage-0");
        assertEquals("reasoner", stage.get("name").asText());
        assertEquals("fail", stage.get("value").asText());
        assertEquals("reasoner reported fail (consistent=true, unsatisfiable_count=20)",
                stage.get("description").asText());
        assertTrue(crate.previewHtml().contains("Jesper Friis"));
        assertTrue(crate.previewHtml().contains("unsatisfiable_count=20"));
    }

    @Test
    void emitsRootFairDiscoveryMetadataAndSpdxLicenseDetails() throws Exception {
        OntologySnapshot rich = new OntologySnapshot(ONT, VER, false, 10, 5,
                Map.of("Class", 2), 2, 6, List.of(),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Rich Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_DESCRIPTION,
                                "An ontology with full FAIR metadata.", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.OWL_VERSION_INFO,
                                "2.0.0", null, null),
                        OntologyAnnotation.iri(CrateMetadataMapping.DCT_LICENSE,
                                "https://creativecommons.org/licenses/by/4.0/"),
                        OntologyAnnotation.iri(CrateMetadataMapping.DCT_PUBLISHER,
                                "https://example.org/org"),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCAT_KEYWORD,
                                "ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCAT_KEYWORD,
                                "semantics", "en", null),
                        OntologyAnnotation.iri(CrateMetadataMapping.FOAF_HOMEPAGE,
                                "https://example.org/project"),
                        OntologyAnnotation.iri(CrateMetadataMapping.FOAF_MBOX,
                                "mailto:contact@example.org")),
                null, Map.of("https://example.org/org", "Example Consortium"));

        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(rich,
                new ProjectCrateGenerator.Options("rich-project", "ontology.ttl", "text/turtle",
                        "2026-12-25", null, null, null, List.of(), null, null,
                        RoCrateVersion.V1_2),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        assertCrateValid(crate);
        JsonNode doc = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode root = entity(doc, "./");
        assertEquals("2.0.0", root.get("version").asText());
        assertEquals("https://example.org/project", root.get("url").asText());
        assertEquals(2, root.get("keywords").size());
        assertEquals("mailto:contact@example.org", root.get("contactPoint").path("@id").asText());

        JsonNode contact = entity(doc, "mailto:contact@example.org");
        assertEquals("ContactPoint", contact.get("@type").asText());
        assertEquals("contact@example.org", contact.get("email").asText());

        JsonNode org = entity(doc, "https://example.org/org");
        assertEquals("https://example.org/org", org.get("url").asText());
        assertEquals("mailto:contact@example.org", org.get("contactPoint").path("@id").asText());

        JsonNode license = entity(doc, "https://creativecommons.org/licenses/by/4.0/");
        assertEquals("Creative Commons Attribution 4.0 International", license.get("name").asText());
        assertEquals("CC-BY-4.0", license.get("identifier").asText());
        assertTrue(license.get("description").asText().contains("CC-BY-4.0"));

        assertTrue(crate.previewHtml().contains("Creative Commons Attribution 4.0 International (CC-BY-4.0)"));
        assertTrue(crate.previewHtml().contains("https://example.org/project"));
        assertTrue(crate.previewHtml().contains("ontology, semantics"));
        assertTrue(crate.previewHtml().contains("mailto:contact@example.org"));
    }

    @Test
    void emitsAcademicMetadataPropertyValueIdentifiersAndProfileVersion() throws Exception {
        CrateMetadataMapping.PolicyFallback academic = CrateMetadataMapping.PolicyFallback.fromMetadataMap(Map.of(
                "doi", "10.5281/zenodo.1234567",
                "creator", Map.of(
                        "@id", "https://orcid.org/0000-0001-2345-6789",
                        "name", "Ada Lovelace",
                        "affiliation", Map.of("@id", "https://ror.org/03f0f6041", "name", "Example University")),
                "maintainer", Map.of("@id", "https://orcid.org/0000-0002-9876-5432", "name", "Grace Hopper"),
                "citation", Map.of(
                        "@id", "https://doi.org/10.1000/j.ont.2026.01",
                        "name", "A Reference Paper on Ontology Packaging",
                        "datePublished", "2026"),
                "funder", List.of(
                        Map.of("@id", "https://ror.org/021nxhr62", "name", "National Science Foundation"),
                        Map.of("@type", "Grant", "name", "NSF Grant 12345", "identifier", "NSF-12345",
                                "funder", Map.of("@id", "https://ror.org/021nxhr62", "name", "National Science Foundation"))),
                "is_based_on", "https://example.org/ont/upstream",
                "same_as", "https://github.com/example/rich-ontology"));

        OntologySnapshot bare = new OntologySnapshot(ONT, VER, false, 10, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Academic Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_DESCRIPTION,
                                "Full academic metadata test.", "en", null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(bare,
                new ProjectCrateGenerator.Options("academic-project", "ontology.ttl", "text/turtle",
                        "2026-12-25", null, null, null, List.of(), null, null,
                        RoCrateVersion.V1_2),
                academic, List.of());
        assertCrateValid(crate);
        JsonNode doc = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode root = entity(doc, "./");
        assertEquals(2, root.get("identifier").size());
        JsonNode projId = entity(doc, ProjectCrateGenerator.PROJECT_IDENTIFIER_ID);
        assertEquals("PropertyValue", projId.get("@type").asText());
        assertEquals("academic-project", projId.get("value").asText());
        JsonNode doi = entity(doc, "https://doi.org/10.5281/zenodo.1234567");
        assertEquals("PropertyValue", doi.get("@type").asText());
        assertEquals("10.5281/zenodo.1234567", doi.get("value").asText());

        JsonNode profile = entity(doc, ProjectInteroperability.PROFILE_IRI);
        assertEquals(ProjectInteroperability.PROFILE_NAME, profile.get("name").asText());
        assertEquals(ProjectInteroperability.PROFILE_VERSION, profile.get("version").asText());

        JsonNode ada = entity(doc, "https://orcid.org/0000-0001-2345-6789");
        assertEquals("https://ror.org/03f0f6041", ada.get("affiliation").path("@id").asText());
        assertEquals("Organization", entity(doc, "https://ror.org/03f0f6041").get("@type").asText());
        assertEquals("https://orcid.org/0000-0002-9876-5432", root.get("maintainer").path("@id").asText());
        assertEquals("https://doi.org/10.1000/j.ont.2026.01", root.get("citation").path("@id").asText());
        assertEquals("ScholarlyArticle", entity(doc, "https://doi.org/10.1000/j.ont.2026.01").get("@type").asText());
        assertEquals("https://ror.org/021nxhr62", root.get("funder").path("@id").asText());
        assertTrue(root.has("funding"));
        assertEquals("https://example.org/ont/upstream", root.get("isBasedOn").asText());
        assertEquals("https://github.com/example/rich-ontology", root.get("sameAs").asText());
        assertTrue(crate.previewHtml().contains("10.5281/zenodo.1234567"));
        assertTrue(crate.previewHtml().contains("A Reference Paper on Ontology Packaging"));
        assertTrue(crate.previewHtml().contains("National Science Foundation"));
    }

    @Test
    void driftReportsStaleCountsAndClean() throws Exception {
        OntologySnapshot current = snapshot(null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(current,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path dir = Files.createTempDirectory("crate-drift");
        Path manifest = dir.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, crate.metadataJson());
        assertEquals("clean", CrateDrift.check(manifest, current).status());

        OntologySnapshot changed = new OntologySnapshot(ONT, VER, false, 43, 30,
                Map.of("Class", 3), 3, 2, List.of(), current.importsClosure(),
                current.annotations(), null);
        CrateDrift.DriftReport drift = CrateDrift.check(manifest, changed);
        assertEquals("drifted", drift.status());
        assertTrue(drift.differences().stream().anyMatch(d -> d.startsWith("axiomCount")));
        assertEquals("missing", CrateDrift.check(dir.resolve("absent.json"), current).status());
    }

    private static OntologySnapshot snapshot(OntologySnapshot.QcEvidence qc) {
        return new OntologySnapshot(ONT, VER, false, 42, 30, Map.of("Class", 3, "ObjectProperty", 1),
                4, 2, List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Root Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Ada Lovelace", null, null)),
                qc);
    }

    private static JsonNode entity(JsonNode document, String id) {
        for (JsonNode node : document.get("@graph")) {
            if (id.equals(node.path("@id").asText())) {
                return node;
            }
        }
        throw new AssertionError("entity not found: " + id);
    }
}
