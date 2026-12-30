package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * End-to-end tests for all 6 Protégé Refactor-parity tools (2 extended + 4 new) routed through
 * {@link ToolCatalog} / {@link ToolRegistry} so both input schemas and strict typed output schemas
 * are validated on every call.
 */
class RefactorToolsTest {

    private static final String NS = "http://example.org/ref#";

    private record Harness(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology active,
            OWLOntology imported,
            McpServerController controller,
            Map<String, SyncToolSpecification> tools) {
    }

    private static Harness createHarness() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology imported = om.createOntology(IRI.create("http://example.org/base"));
        OWLOntology active = om.createOntology(IRI.create("http://example.org/app"));
        om.applyChange(new AddImport(active, df.getOWLImportsDeclaration(
                IRI.create("http://example.org/base"))));
        OWLModelManager baseMm = FakeModelManager.withNoReasonerSelected(active);
        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createNewOntology" -> om.createOntology((OWLOntologyID) args[0]);
                    case "setActiveOntology" -> null;
                    default -> method.invoke(baseMm, args);
                });
        OntologyAccess access = HeadlessAccess.over(mm);
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller);
        Map<String, SyncToolSpecification> tools = ToolCatalog.buildAll(ctx).stream()
                .collect(Collectors.toMap(s -> s.tool().name(), Function.identity()));
        return new Harness(om, df, active, imported, controller, tools);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> callOk(
            Harness h, String toolName, Map<String, Object> args) {
        SyncToolSpecification spec = h.tools().get(toolName);
        assertNotNull(spec, "Missing tool " + toolName);
        CallToolResult res = spec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest(toolName, args));
        assertFalse(Boolean.TRUE.equals(res.isError()),
                () -> toolName + " failed: " + res.structuredContent());
        return (Map<String, Object>) res.structuredContent();
    }

    @Test
    void multiModuleRenameEntityAndBatchRenameRoundTripViaChangeSet() throws Exception {
        Harness h = createHarness();
        OWLClass oldCls = h.df().getOWLClass(IRI.create(NS + "OldTerm"));
        OWLClass parent = h.df().getOWLClass(IRI.create(NS + "Parent"));
        IRI skosDef = IRI.create("http://www.w3.org/2004/02/skos/core#definition");
        var skosDefProp = h.df().getOWLAnnotationProperty(skosDef);
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(skosDefProp));
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(oldCls));
        h.om().addAxiom(h.imported(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), oldCls.getIRI(), h.df().getOWLLiteral("Old Term")));
        h.om().addAxiom(h.imported(), h.df().getOWLAnnotationAssertionAxiom(
                skosDefProp, oldCls.getIRI(), h.df().getOWLLiteral("An old test term.")));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(skosDefProp));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(parent));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), parent.getIRI(), h.df().getOWLLiteral("Parent")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                skosDefProp, parent.getIRI(), h.df().getOWLLiteral("A parent test term.")));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(parent, oldCls));

        // 1. rename_entities (mode=explicit) with scope=imports_closure, preview=true -> commit_change_set
        Map<String, Object> preview = callOk(h, "rename_entities", Map.of(
                "mode", "explicit",
                "renames", List.of(Map.of(
                        "entity", oldCls.getIRI().toString(),
                        "new_iri", NS + "NewTerm")),
                "scope", "imports_closure",
                "preview", true));
        assertEquals(true, preview.get("preview"));
        assertEquals("imports_closure", preview.get("scope"));
        assertNotNull(preview.get("change_set_id"));
        assertEquals(true, preview.get("committable"),
                () -> "reasons: " + preview.get("committable_reasons")
                        + " preflight: " + preview.get("preflight"));

        Map<String, Object> commit = callOk(h, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision")));
        assertEquals(true, commit.get("committed"));
        assertTrue(h.imported().containsClassInSignature(IRI.create(NS + "NewTerm")));
        assertTrue(h.active().containsClassInSignature(IRI.create(NS + "NewTerm")));
        assertFalse(h.imported().containsClassInSignature(oldCls.getIRI()));

        // 2. rename_entities (iris_to_labels) with preview=true -> commit_change_set
        Map<String, Object> iriPreview = callOk(h, "rename_entities", Map.of(
                "mode", "iris_to_labels",
                "scope", "imports_closure",
                "id_prefix", "http://example.org/id/",
                "id_prefix_token", "EX_",
                "id_digits", 4,
                "namespace_filter", NS,
                "gates", List.of("profile"),
                "preview", true));
        assertEquals(true, iriPreview.get("preview"));
        assertEquals("iris_to_labels", iriPreview.get("mode"));
        assertEquals(2, ((Number) iriPreview.get("renamed_entities")).intValue());
        assertEquals(true, iriPreview.get("committable"),
                () -> "reasons: " + iriPreview.get("committable_reasons"));

        Map<String, Object> iriCommit = callOk(h, "commit_change_set", Map.of(
                "change_set_id", iriPreview.get("change_set_id"),
                "expected_revision", iriPreview.get("base_revision")));
        assertEquals(true, iriCommit.get("committed"));
        assertTrue(h.active().containsClassInSignature(IRI.create("http://example.org/id/EX_0001")));
    }

    @Test
    void setOntologyIdCascadesAndHonorsReadOnly() throws Exception {
        Harness h = createHarness();
        OWLClass widget = h.df().getOWLClass(IRI.create("http://example.org/app#Widget"));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(widget));
        h.om().applyChange(new AddImport(
                h.imported(), h.df().getOWLImportsDeclaration(IRI.create("http://example.org/app"))));

        boolean prevReadOnly = McpConfig.prefs().getBoolean(McpConfig.KEY_READ_ONLY, false);
        try {
            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, true);
            Map<String, Object> preview = callOk(h, "set_ontology_id", Map.of(
                    "ontology_iri", "http://example.org/app_v2",
                    "update_entity_iris", true,
                    "update_imports", true,
                    "preview", true));
            assertEquals(true, preview.get("preview"));
            assertEquals(1, ((Number) preview.get("entity_renames")).intValue());
            assertEquals(1, ((Number) preview.get("updated_imports")).intValue());

            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, false);
            Map<String, Object> applied = callOk(h, "set_ontology_id", Map.of(
                    "ontology_iri", "http://example.org/app_v2",
                    "update_entity_iris", true,
                    "update_imports", true));
            assertEquals("http://example.org/app_v2", applied.get("ontology_iri"));
            assertTrue(h.active().containsClassInSignature(IRI.create("http://example.org/app_v2#Widget")));
        } finally {
            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, prevReadOnly);
        }
    }

    @Test
    void refactorAxiomsTransferAxiomsAndMergeOntologiesValidateTypedOutputs() throws Exception {
        Harness h = createHarness();
        OWLClass a = h.df().getOWLClass(IRI.create(NS + "A"));
        OWLClass b = h.df().getOWLClass(IRI.create(NS + "B"));
        OWLClass c = h.df().getOWLClass(IRI.create(NS + "C"));
        OWLObjectProperty p = h.df().getOWLObjectProperty(IRI.create(NS + "p"));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(
                a, h.df().getOWLObjectIntersectionOf(b, c)));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(
                b, h.df().getOWLObjectMinCardinality(1, p, c)));

        Map<String, Object> splitPreview = callOk(h, "refactor_axioms", Map.of(
                "operation", "split_subclass_axioms",
                "preview", true));
        assertEquals(true, splitPreview.get("preview"));
        assertEquals(1, ((Number) splitPreview.get("axioms_removed")).intValue());
        assertEquals(2, ((Number) splitPreview.get("axioms_added")).intValue());

        Map<String, Object> splitApplied = callOk(h, "refactor_axioms", Map.of(
                "operation", "split_subclass_axioms"));
        assertEquals(false, splitApplied.get("preview"));
        assertEquals(2, ((Number) splitApplied.get("axioms_added")).intValue());

        Map<String, Object> min1Applied = callOk(h, "refactor_axioms", Map.of(
                "operation", "convert_min1_to_some"));
        assertEquals(1, ((Number) min1Applied.get("axioms_added")).intValue());

        // transfer_axioms copy to new ontology
        Map<String, Object> transferPreview = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "target_ontology", "http://example.org/base",
                "axiom_types", List.of("SubClassOf"),
                "referenced_entities", List.of(a.getIRI().toString()),
                "preview", true));
        assertEquals(true, transferPreview.get("preview"));
        assertEquals(2, ((Number) transferPreview.get("matched_axioms")).intValue());
        assertNotNull(transferPreview.get("change_set_id"));

        Map<String, Object> transferNew = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "new_ontology_iri", "http://example.org/extracted",
                "keep_active", true,
                "axiom_types", List.of("SubClassOf"),
                "referenced_entities", List.of(a.getIRI().toString())));
        assertEquals(true, transferNew.get("created_new_ontology"));
        assertEquals(2, ((Number) transferNew.get("axioms_added")).intValue());

        // merge_ontologies
        Map<String, Object> mergePreview = callOk(h, "merge_ontologies", Map.of(
                "source_ontologies", List.of("http://example.org/base"),
                "target_ontology", "http://example.org/app",
                "preview", true));
        assertEquals(true, mergePreview.get("preview"));
        assertEquals(1, ((Number) mergePreview.get("imports_removed")).intValue());

        Map<String, Object> mergeApplied = callOk(h, "merge_ontologies", Map.of(
                "source_ontologies", List.of("http://example.org/base"),
                "target_ontology", "http://example.org/app"));
        assertEquals(true, mergeApplied.get("merged"));
        assertEquals(1, ((Number) mergeApplied.get("imports_removed")).intValue());
    }

    @Test
    void multiModuleDeleteEntityAndBatchWriteToolsTargetLoadedOntologies() throws Exception {
        Harness h = createHarness();
        OWLClass x = h.df().getOWLClass(IRI.create(NS + "TargetX"));
        OWLClass y = h.df().getOWLClass(IRI.create(NS + "TargetY"));
        OWLClass z = h.df().getOWLClass(IRI.create(NS + "TargetZ"));
        IRI skosDef = IRI.create("http://www.w3.org/2004/02/skos/core#definition");
        var skosDefProp = h.df().getOWLAnnotationProperty(skosDef);
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(skosDefProp));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(skosDefProp));

        // 1. Multi-module preview_change_set + apply_changes (mixed per-op ontology and top-level ontology)
        Map<String, Object> batchPreview = callOk(h, "preview_change_set", Map.of(
                "ontology", "http://example.org/base",
                "operations", List.of(
                        Map.of("axiom_type", "declaration", "entity", x.getIRI().toString(), "entity_type", "class"),
                        Map.of("axiom_type", "declaration", "entity", y.getIRI().toString(), "entity_type", "class",
                                "ontology", "http://example.org/app"),
                        Map.of("axiom_type", "subclass_of", "sub", y.getIRI().toString(), "super", x.getIRI().toString(),
                                "ontology", "http://example.org/app"))));
        assertTrue(((Number) ((Map<?, ?>) batchPreview.get("summary")).get("adds")).intValue() >= 3);

        Map<String, Object> batchApplied = callOk(h, "apply_changes", Map.of(
                "ontology", "http://example.org/base",
                "operations", List.of(
                        Map.of("axiom_type", "declaration", "entity", x.getIRI().toString(), "entity_type", "class"),
                        Map.of("axiom_type", "annotation_assertion", "property", "rdfs:label",
                                "subject", x.getIRI().toString(), "value", "Target X"),
                        Map.of("axiom_type", "annotation_assertion", "property", skosDef.toString(),
                                "subject", x.getIRI().toString(), "value", "Target X definition."),
                        Map.of("axiom_type", "declaration", "entity", y.getIRI().toString(), "entity_type", "class",
                                "ontology", "http://example.org/app"),
                        Map.of("axiom_type", "annotation_assertion", "property", "rdfs:label",
                                "subject", y.getIRI().toString(), "value", "Target Y",
                                "ontology", "http://example.org/app"),
                        Map.of("axiom_type", "annotation_assertion", "property", skosDef.toString(),
                                "subject", y.getIRI().toString(), "value", "Target Y definition.",
                                "ontology", "http://example.org/app"),
                        Map.of("axiom_type", "subclass_of", "sub", y.getIRI().toString(), "super", x.getIRI().toString(),
                                "ontology", "http://example.org/app"))));
        assertEquals(7, ((Number) ((Map<?, ?>) batchApplied.get("summary")).get("added")).intValue());
        assertTrue(h.imported().containsAxiom(h.df().getOWLDeclarationAxiom(x)));
        assertTrue(h.active().containsAxiom(h.df().getOWLSubClassOfAxiom(y, x)));

        // 2. Multi-module preview_change_set -> commit_change_set
        Map<String, Object> csPreview = callOk(h, "preview_change_set", Map.of(
                "ontology", "http://example.org/base",
                "gates", List.of("profile"),
                "operations", List.of(
                        Map.of("axiom_type", "declaration", "entity", z.getIRI().toString(), "entity_type", "class"),
                        Map.of("axiom_type", "annotation_assertion", "property", "rdfs:label",
                                "subject", z.getIRI().toString(), "value", "Target Z"),
                        Map.of("axiom_type", "annotation_assertion", "property", skosDef.toString(),
                                "subject", z.getIRI().toString(), "value", "Target Z definition."))));
        assertEquals(true, csPreview.get("committable"),
                () -> "reasons: " + csPreview.get("committable_reasons"));
        Map<String, Object> csCommit = callOk(h, "commit_change_set", Map.of(
                "change_set_id", csPreview.get("change_set_id"),
                "expected_revision", csPreview.get("base_revision")));
        assertEquals(true, csCommit.get("committed"));
        assertTrue(h.imported().containsAxiom(h.df().getOWLDeclarationAxiom(z)));

        // 3. Multi-module delete_entity (scope=imports_closure) preview -> commit_change_set
        Map<String, Object> delPreview = callOk(h, "delete_entity", Map.of(
                "entity", x.getIRI().toString(),
                "scope", "imports_closure",
                "preview", true));
        assertEquals("imports_closure", delPreview.get("scope"));
        assertEquals(5, ((Number) delPreview.get("removed_axioms")).intValue());
        assertEquals(true, delPreview.get("committable"),
                () -> "reasons: " + delPreview.get("committable_reasons")
                        + " preflight: " + delPreview.get("preflight"));
        callOk(h, "commit_change_set", Map.of(
                "change_set_id", delPreview.get("change_set_id"),
                "expected_revision", delPreview.get("base_revision")));
        assertFalse(h.imported().containsEntityInSignature(x.getIRI()));
        assertFalse(h.active().containsAxiom(h.df().getOWLSubClassOfAxiom(y, x)));
    }

    @Test
    void deprecateEntityMigratesReferencesAndNormalizeAnnotationsValidatesTypedOutput() throws Exception {
        Harness h = createHarness();
        OWLClass oldTerm = h.df().getOWLClass(IRI.create(NS + "OldConcept"));
        OWLClass newTerm = h.df().getOWLClass(IRI.create(NS + "NewConcept"));
        OWLClass sub = h.df().getOWLClass(IRI.create(NS + "SubConcept"));
        OWLClass superCls = h.df().getOWLClass(IRI.create(NS + "SuperConcept"));
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(oldTerm));
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(newTerm));
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(superCls));
        h.om().addAxiom(h.imported(), h.df().getOWLSubClassOfAxiom(oldTerm, superCls));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(sub));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(sub, oldTerm));
        h.om().addAxiom(h.imported(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), newTerm.getIRI(), h.df().getOWLLiteral("  New   Concept  ")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSComment(), sub.getIRI(), h.df().getOWLLiteral("  Sub   definition  ")));

        // 1. deprecate_entity with migrate_references=true & scope=imports_closure (direct apply)
        Map<String, Object> depRes = callOk(h, "deprecate_entity", Map.of(
                "entity", oldTerm.getIRI().toString(),
                "replaced_by", newTerm.getIRI().toString(),
                "migrate_references", true,
                "scope", "imports_closure"));
        assertEquals(newTerm.getIRI().toString(), depRes.get("replaced_by"));
        assertEquals(2, ((Number) depRes.get("migrated_references")).intValue());
        assertTrue(h.imported().containsAxiom(h.df().getOWLDeclarationAxiom(oldTerm)));
        assertTrue(h.imported().containsAxiom(h.df().getOWLSubClassOfAxiom(newTerm, superCls)));
        assertTrue(h.active().containsAxiom(h.df().getOWLSubClassOfAxiom(sub, newTerm)));
        assertFalse(h.active().containsAxiom(h.df().getOWLSubClassOfAxiom(sub, oldTerm)));

        // 2. normalize_annotations (collapse_whitespace + set_lang + property migration) via preview -> commit
        Map<String, Object> normPreview = callOk(h, "normalize_annotations", Map.of(
                "scope", "imports_closure",
                "properties", List.of("rdfs:label"),
                "collapse_whitespace", true,
                "set_lang", "en",
                "gates", List.of("profile"),
                "preview", true));
        assertEquals(true, normPreview.get("preview"));
        assertEquals(1, ((Number) normPreview.get("normalized_axioms")).intValue());
        assertEquals(true, normPreview.get("committable"));
        callOk(h, "commit_change_set", Map.of(
                "change_set_id", normPreview.get("change_set_id"),
                "expected_revision", normPreview.get("base_revision")));
        assertTrue(h.imported().containsAxiom(h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), newTerm.getIRI(), h.df().getOWLLiteral("New Concept", "en"))));
    }

    @Test
    void emptyLangFilterRestrictsNormalizationToUntaggedLiterals() throws Exception {
        Harness h = createHarness();
        OWLClass cat = h.df().getOWLClass(IRI.create(NS + "Cat"));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(cat));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), cat.getIRI(), h.df().getOWLLiteral("Cat")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), cat.getIRI(), h.df().getOWLLiteral("Chat", "fr")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), cat.getIRI(), h.df().getOWLLiteral("Katze", "de")));

        Map<String, Object> preview = callOk(h, "normalize_annotations", Map.of(
                "set_lang", "en",
                "overwrite_lang", true,
                "lang_filter", "",
                "gates", List.of("profile"),
                "preview", true));

        assertEquals(1, ((Number) preview.get("normalized_axioms")).intValue(),
                () -> "only the untagged literal may be rewritten: " + preview);
    }

    @Test
    void transferAxiomsSupportsAblationProjectionPrefixesAndStageablePreview() throws Exception {
        Harness h = createHarness();
        TurtleDocumentFormat srcFmt = new TurtleDocumentFormat();
        srcFmt.setPrefix("ex:", NS);
        srcFmt.setPrefix("meta:", "http://example.org/meta#");
        h.om().setOntologyFormat(h.active(), srcFmt);

        OWLAnnotation headerNote = h.df().getOWLAnnotation(
                h.df().getRDFSComment(), h.df().getOWLLiteral("App ontology header"));
        h.om().applyChange(new AddOntologyAnnotation(h.active(), headerNote));

        OWLClass a = h.df().getOWLClass(IRI.create(NS + "Widget"));
        OWLClass b = h.df().getOWLClass(IRI.create(NS + "Artifact"));
        OWLClass c = h.df().getOWLClass(IRI.create(NS + "Component"));
        OWLObjectProperty p = h.df().getOWLObjectProperty(IRI.create(NS + "hasPart"));
        OWLAnnotationProperty exProp = h.df().getOWLAnnotationProperty(
                IRI.create("http://example.org/meta#example"));
        OWLAnnotationProperty folProp = h.df().getOWLAnnotationProperty(
                IRI.create("http://example.org/meta#fol"));
        OWLAnnotation axNote = h.df().getOWLAnnotation(
                h.df().getRDFSComment(), h.df().getOWLLiteral("axiom-note"));

        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(a));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(b));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(c));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(p));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(exProp));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(folProp));

        OWLSubClassOfAxiom namedSub = h.df().getOWLSubClassOfAxiom(a, b, java.util.Set.of(axNote));
        OWLSubClassOfAxiom restrictionSub = h.df().getOWLSubClassOfAxiom(
                a, h.df().getOWLObjectSomeValuesFrom(p, c));
        OWLSubClassOfAxiom gciSub = h.df().getOWLSubClassOfAxiom(
                h.df().getOWLObjectSomeValuesFrom(p, b), c);
        h.om().addAxiom(h.active(), namedSub);
        h.om().addAxiom(h.active(), restrictionSub);
        h.om().addAxiom(h.active(), gciSub);
        h.om().addAxiom(h.active(), h.df().getOWLDisjointClassesAxiom(b, c));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), a.getIRI(), h.df().getOWLLiteral("Widget", "en")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), a.getIRI(), h.df().getOWLLiteral("Widget plain")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), p.getIRI(), h.df().getOWLLiteral("has part", "en")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                exProp, a.getIRI(), h.df().getOWLLiteral("e.g. gear")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                folProp, a.getIRI(), h.df().getOWLLiteral("forall x (Widget(x) -> Artifact(x))")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), exProp.getIRI(), h.df().getOWLLiteral("example", "en")));

        // 1. One-shot ablation projection preview + apply to new ontology
        Map<String, Object> ablationArgs = new LinkedHashMap<>();
        ablationArgs.put("action", "copy");
        ablationArgs.put("new_ontology_iri", "http://example.org/ablation-v1");
        ablationArgs.put("keep_active", true);
        ablationArgs.put("exclude_axiom_types", List.of("DisjointClasses", "Declaration"));
        ablationArgs.put("exclude_annotation_properties", List.of(
                exProp.getIRI().toString(), folProp.getIRI().toString()));
        ablationArgs.put("class_expression_kind", "no_anonymous");
        ablationArgs.put("strip_axiom_annotations", true);
        ablationArgs.put("include_declarations", true);
        ablationArgs.put("copy_ontology_annotations", true);
        ablationArgs.put("copy_imports", true);
        ablationArgs.put("preview", true);

        Map<String, Object> ablationPreview = callOk(h, "transfer_axioms", ablationArgs);
        assertEquals(true, ablationPreview.get("preview"));
        assertEquals(1, ((Number) ablationPreview.get("axiom_annotations_stripped")).intValue());
        assertEquals(1, ((Number) ablationPreview.get("annotations_added")).intValue());
        assertEquals(1, ((Number) ablationPreview.get("imports_added")).intValue());
        assertEquals(2, ((Number) ablationPreview.get("prefixes_copied")).intValue());
        assertTrue(((Number) ablationPreview.get("declarations_added")).intValue() >= 3);

        ablationArgs.put("preview", false);
        Map<String, Object> ablationApplied = callOk(h, "transfer_axioms", ablationArgs);
        assertEquals(true, ablationApplied.get("created_new_ontology"));
        assertEquals(2, ((Number) ablationApplied.get("prefixes_copied")).intValue());

        OWLOntology created = h.om().getOntology(IRI.create("http://example.org/ablation-v1"));
        assertNotNull(created);
        assertTrue(created.containsAxiom(h.df().getOWLSubClassOfAxiom(a, b)),
                "named SubClassOf preserved with axiom annotation stripped");
        assertFalse(created.containsAxiom(namedSub));
        assertFalse(created.containsAxiom(restrictionSub));
        assertFalse(created.containsAxiom(gciSub));
        assertFalse(created.containsAxiom(h.df().getOWLDisjointClassesAxiom(b, c)));
        assertTrue(created.containsAxiom(h.df().getOWLDeclarationAxiom(a)));
        assertTrue(created.containsAxiom(h.df().getOWLDeclarationAxiom(b)));
        assertTrue(created.containsAxiom(h.df().getOWLDeclarationAxiom(p)));
        assertTrue(created.getAnnotations().contains(headerNote));
        assertTrue(created.getImportsDeclarations().contains(
                h.df().getOWLImportsDeclaration(IRI.create("http://example.org/base"))));
        PrefixDocumentFormat createdFmt =
                h.om().getOntologyFormat(created).asPrefixOWLOntologyFormat();
        assertEquals(NS, createdFmt.getPrefix("ex:"));
        assertEquals("http://example.org/meta#", createdFmt.getPrefix("meta:"));

        // 2. Existing target with axiom-only preview -> stageable ChangeSet + commit
        Map<String, Object> stagePreview = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "target_ontology", "http://example.org/base",
                "axiom_types", List.of("SubClassOf"),
                "class_expression_kind", "named_only",
                "strip_axiom_annotations", true,
                "include_declarations", true,
                "gates", List.of("profile"),
                "preview", true));
        assertEquals(true, stagePreview.get("committable"),
                () -> "reasons: " + stagePreview.get("committable_reasons"));
        assertNotNull(stagePreview.get("change_set_id"));
        callOk(h, "commit_change_set", Map.of(
                "change_set_id", stagePreview.get("change_set_id"),
                "expected_revision", stagePreview.get("base_revision")));
        assertTrue(h.imported().containsAxiom(h.df().getOWLSubClassOfAxiom(a, b)));
        assertTrue(h.imported().containsAxiom(h.df().getOWLDeclarationAxiom(a)));

        // 3. Existing target with metadata copy (copy_prefixes=true) degrades preview cleanly (committable=false)
        Map<String, Object> metaPreview = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "target_ontology", "http://example.org/base",
                "axiom_types", List.of("SubClassOf"),
                "class_expression_kind", "gci_only",
                "copy_prefixes", true,
                "preview", true));
        assertEquals(false, metaPreview.get("committable"));
        assertEquals(2, ((Number) metaPreview.get("prefixes_copied")).intValue());

        // 4. Delete with empty annotation_lang ("") deletes only untagged annotation literals
        Map<String, Object> delUntagged = callOk(h, "transfer_axioms", Map.of(
                "action", "delete",
                "annotation_properties", List.of("rdfs:label"),
                "annotation_lang", ""));
        assertEquals(1, ((Number) delUntagged.get("matched_axioms")).intValue());
        assertFalse(h.active().containsAxiom(h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), a.getIRI(), h.df().getOWLLiteral("Widget plain"))));
        assertTrue(h.active().containsAxiom(h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), a.getIRI(), h.df().getOWLLiteral("Widget", "en"))));

        // 5. Delete with subject_entity_types=["object_property"] removes only property annotations
        Map<String, Object> delObjPropAnns = callOk(h, "transfer_axioms", Map.of(
                "action", "delete",
                "axiom_types", List.of("AnnotationAssertion"),
                "subject_entity_types", List.of("object_property")));
        assertEquals(1, ((Number) delObjPropAnns.get("matched_axioms")).intValue());
        assertFalse(h.active().containsAxiom(h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), p.getIRI(), h.df().getOWLLiteral("has part", "en"))));

        // 6. Invalid copy-only options on action=delete are rejected cleanly
        CallToolResult invalidRes = h.tools().get("transfer_axioms").callHandler().apply(
                null, new CallToolRequest("transfer_axioms", Map.of(
                        "action", "delete",
                        "axiom_types", List.of("SubClassOf"),
                        "strip_axiom_annotations", true)));
        assertTrue(Boolean.TRUE.equals(invalidRes.isError()));
    }
}
