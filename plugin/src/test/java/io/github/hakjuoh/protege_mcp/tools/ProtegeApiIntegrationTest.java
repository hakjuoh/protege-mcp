package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.annotation.EntityCreationMetadataProvider;
import org.protege.editor.owl.model.entity.OWLEntityCreationSet;
import org.protege.editor.owl.model.entity.OWLEntityFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Verifies Protégé built-in API integrations: {@code ReferenceFinder} in entity usage lookup,
 * {@code OWLEntityFactory.preview()} and {@code EntityCreationMetadataProvider} in entity creation,
 * and imports-closure prefix supplementation in {@link SparqlTools#prefixMap}.
 */
class ProtegeApiIntegrationTest {

    private static final String NS = "http://example.org/ont#";

    @Test
    @SuppressWarnings("unchecked")
    void getAxiomsForEntityIncludesAnnotationValueReferencesViaReferenceFinder() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        OWLClass target = df.getOWLClass(IRI.create(NS + "Target"));
        OWLClass other = df.getOWLClass(IRI.create(NS + "Other"));
        OWLAnnotationProperty seeAlso = df.getOWLAnnotationProperty(IRI.create(NS + "seeAlso"));

        om.addAxiom(ont, df.getOWLDeclarationAxiom(target));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), target.getIRI(), df.getOWLLiteral("Target")));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                seeAlso, other.getIRI(), target.getIRI()));

        OWLModelManager mm = FakeModelManager.over(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolRegistry registry = new ToolRegistry();
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ReadTools.register(registry, ctx);

        SyncToolSpecification spec = registry.build().stream()
                .filter(s -> "get_axioms_for_entity".equals(s.tool().name()))
                .findFirst().orElseThrow();

        CallToolResult res = spec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("get_axioms_for_entity", Map.of("entity", target.getIRI().toString())));
        assertFalse(Boolean.TRUE.equals(res.isError()),
                "unexpected error: " + ((TextContent) res.content().get(0)).text());

        Map<String, Object> body = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(((TextContent) res.content().get(0)).text(), Map.class);
        Map<String, Object> axioms = (Map<String, Object>) body.get("axioms");
        assertEquals(3, ((Number) axioms.get("count")).intValue(),
                "declaration + subject annotation assertion + value annotation assertion");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteEntityToolPreviewHandlesOntologyAnnotationRemovals() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        OWLClass target = df.getOWLClass(IRI.create(NS + "Target"));
        OWLAnnotationProperty note = df.getOWLAnnotationProperty(IRI.create(NS + "note"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(target));
        om.applyChange(new org.semanticweb.owlapi.model.AddOntologyAnnotation(
                ont, df.getOWLAnnotation(note, target.getIRI())));

        OWLModelManager mm = FakeModelManager.over(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolRegistry registry = new ToolRegistry();
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        RefactorTools.register(registry, ctx);

        SyncToolSpecification spec = registry.build().stream()
                .filter(s -> "delete_entity".equals(s.tool().name()))
                .findFirst().orElseThrow();

        CallToolResult res = spec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("delete_entity", Map.of(
                        "entity", target.getIRI().toString(), "preview", true)));
        assertFalse(Boolean.TRUE.equals(res.isError()),
                "preview with ontology annotation removal should succeed: "
                        + ((TextContent) res.content().get(0)).text());
        Map<String, Object> body = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(((TextContent) res.content().get(0)).text(), Map.class);
        assertEquals(1, ((Number) body.get("removed_axioms")).intValue());
        assertEquals(1, ((Number) body.get("removed_ontology_annotations")).intValue());
    }

    @Test
    void createEntityUsesFactoryPreviewDuringDryRunWithoutAdvancingCounter() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));

        AtomicInteger autoId = new AtomicInteger(1);
        AtomicInteger previewCalls = new AtomicInteger(0);
        AtomicInteger createCalls = new AtomicInteger(0);

        OWLEntityFactory factory = (OWLEntityFactory) Proxy.newProxyInstance(
                OWLEntityFactory.class.getClassLoader(),
                new Class<?>[] { OWLEntityFactory.class },
                (proxy, method, args) -> {
                    if ("preview".equals(method.getName())) {
                        previewCalls.incrementAndGet();
                        int next = autoId.get(); // preview does not advance the counter
                        OWLClass cls = df.getOWLClass(IRI.create(NS + "ID_" + next));
                        return new OWLEntityCreationSet<>(cls,
                                List.of(new AddAxiom(ont, df.getOWLDeclarationAxiom(cls))));
                    }
                    if ("createOWLClass".equals(method.getName())) {
                        createCalls.incrementAndGet();
                        int next = autoId.getAndIncrement();
                        OWLClass cls = df.getOWLClass(IRI.create(NS + "ID_" + next));
                        return new OWLEntityCreationSet<>(cls,
                                List.of(new AddAxiom(ont, df.getOWLDeclarationAxiom(cls))));
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        OWLModelManager mm = withEntityFactory(FakeModelManager.over(ont), factory);

        List<OWLOntologyChange> previewChanges = new ArrayList<>();
        OWLEntity previewed = EntityWriteService.createEntity(
                mm, "class", Map.of("name", "Alpha"), previewChanges, true);
        assertEquals(IRI.create(NS + "ID_1"), previewed.getIRI());
        assertEquals(1, previewCalls.get(), "preview=true should call OWLEntityFactory.preview");
        assertEquals(0, createCalls.get(), "preview=true should not call createOWLClass");
        assertEquals(1, autoId.get(), "AutoID counter must not advance on preview");

        List<OWLOntologyChange> realChanges = new ArrayList<>();
        OWLEntity created = EntityWriteService.createEntity(
                mm, "class", Map.of("name", "Alpha"), realChanges, false);
        assertEquals(IRI.create(NS + "ID_1"), created.getIRI());
        assertEquals(1, createCalls.get(), "preview=false should call createOWLClass");
        assertEquals(2, autoId.get(), "AutoID counter advances on real creation");
    }

    @Test
    void createEntityAtExplicitIriAppendsCreationMetadata() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        OWLModelManager mm = FakeModelManager.over(ont);

        OWLAnnotationProperty creatorProp = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/elements/1.1/creator"));
        EntityCreationMetadataProvider provider = (entity, targetOnt, dataFactory) -> List.of(
                new AddAxiom(targetOnt, dataFactory.getOWLAnnotationAssertionAxiom(
                        creatorProp, entity.getIRI(), dataFactory.getOWLLiteral("tester"))));

        List<OWLOntologyChange> changes = new ArrayList<>();
        OWLEntity created = EntityWriteService.createEntity(
                mm, "class", Map.of("iri", NS + "Pinned", "name", "Pinned"), changes, false, provider);

        boolean hasCreator = changes.stream()
                .filter(OWLOntologyChange::isAddAxiom)
                .map(OWLOntologyChange::getAxiom)
                .filter(OWLAnnotationAssertionAxiom.class::isInstance)
                .map(OWLAnnotationAssertionAxiom.class::cast)
                .anyMatch(ax -> creatorProp.equals(ax.getProperty())
                        && created.getIRI().equals(ax.getSubject()));
        assertTrue(hasCreator, "explicit-IRI creation should include EntityCreationMetadataProvider changes");
    }

    @Test
    void creationMetadataStaysOutOfTheRebaseResolutionSignature() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        OWLModelManager mm = FakeModelManager.over(ont);
        OWLAnnotationProperty dateProp = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/elements/1.1/date"));
        EntityCreationMetadataProvider provider = (e, target, f) -> List.of(new AddAxiom(target,
                f.getOWLAnnotationAssertionAxiom(dateProp, e.getIRI(),
                        f.getOWLLiteral(java.time.Instant.now().toString()))));

        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        EntityWriteService.createEntity(mm, "class", Map.of("iri", NS + "Stamped", "name", "Stamped"),
                changes, false, provider);

        assertTrue(changes.stream().anyMatch(c -> String.valueOf(c.getAxiom()).contains("dc/elements/1.1/date")),
                "the date stamp is still applied");
        assertTrue(changes.resolution().stream().noneMatch(r -> r.contains("dc/elements/1.1/date")),
                "but a time-dependent stamp never enters the resolution signature: " + changes.resolution());
        assertTrue(changes.resolution().stream().anyMatch(r -> r.contains("Stamped")),
                "the declaration and label still do");
    }

    @Test
    void curationRebaseRecipesUsePreviewAwareFactoryPath() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        java.util.concurrent.atomic.AtomicInteger previewCalls = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger createCalls = new java.util.concurrent.atomic.AtomicInteger();
        OWLEntityFactory recordingFactory = (OWLEntityFactory) Proxy.newProxyInstance(
                OWLEntityFactory.class.getClassLoader(),
                new Class<?>[] { OWLEntityFactory.class },
                (proxy, method, args) -> {
                    if ("preview".equals(method.getName())) {
                        previewCalls.incrementAndGet();
                        Class<?> cls = (Class<?>) args[0];
                        String name = (String) args[1];
                        OWLEntity entity = cls == OWLClass.class
                                ? df.getOWLClass(IRI.create(NS + name))
                                : df.getOWLObjectProperty(IRI.create(NS + name));
                        return new OWLEntityCreationSet<>(entity,
                                List.of(new AddAxiom(ont, df.getOWLDeclarationAxiom(entity))));
                    }
                    if (method.getName().startsWith("createOWL")) {
                        createCalls.incrementAndGet();
                        throw new AssertionError("Rebase recipe must use preview(), not " + method.getName());
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        OWLModelManager mm = withEntityFactory(FakeModelManager.over(ont), recordingFactory);

        CurationTools.CREATE_TERMS_RECIPE.plan(mm,
                Map.of("terms", List.of(Map.of("name", "RebasedTerm"))));
        CurationTools.CREATE_PROPERTIES_RECIPE.plan(mm,
                Map.of("properties", List.of(Map.of("name", "rebasedProp", "property_type", "object"))));

        assertEquals(2, previewCalls.get(), "both rebase recipes should call OWLEntityFactory.preview");
        assertEquals(0, createCalls.get(), "rebase recipes must not call non-preview createOWL*");
    }

    @Test
    void createEntityAtAnExistingIriIsRefusedWithoutQueuingChanges() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLObjectProperty(IRI.create(NS + "owns"))));
        OWLModelManager mm = FakeModelManager.over(ont);

        List<OWLOntologyChange> changes = new ArrayList<>();
        ToolArgException refused = org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityWriteService.createEntity(
                        mm, "data_property", Map.of("iri", NS + "owns"), changes, false));
        assertTrue(refused.getMessage().contains("illegal punning"));
        assertTrue(changes.isEmpty(), "nothing is queued: no second declaration, label or metadata");
    }

    @Test
    void recreatingAnExistingLabelledTermAddsNoSecondLabelOrMetadata() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));
        OWLClass entity = df.getOWLClass(IRI.create(NS + "BFO_0000001"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(entity));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), entity.getIRI(), df.getOWLLiteral("entity")));
        OWLModelManager mm = FakeModelManager.over(ont);
        OWLAnnotationProperty creatorProp = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/elements/1.1/creator"));
        EntityCreationMetadataProvider provider = (e, target, f) -> List.of(new AddAxiom(target,
                f.getOWLAnnotationAssertionAxiom(creatorProp, e.getIRI(), f.getOWLLiteral("tester"))));

        List<OWLOntologyChange> changes = new ArrayList<>();
        EntityWriteService.createEntity(mm, "class",
                Map.of("iri", NS + "BFO_0000001", "name", "BFO_0000001"), changes, false, provider);

        assertTrue(changes.stream().noneMatch(c -> c.getAxiom() instanceof OWLAnnotationAssertionAxiom),
                "no second label and no creator stamp on an existing labelled term: " + changes);
    }

    @Test
    void prefixMapSupplementsImportsClosureWhilePreservingActivePrecedence() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();

        OWLOntology imported = om.createOntology(IRI.create("http://example.org/imported"));
        TurtleDocumentFormat impFmt = new TurtleDocumentFormat();
        impFmt.setDefaultPrefix("http://example.org/imported-default#");
        impFmt.setPrefix("imp:", "http://example.org/imported#");
        impFmt.setPrefix("shared:", "http://example.org/from-imported#");
        om.setOntologyFormat(imported, impFmt);

        OWLOntology active = om.createOntology(IRI.create("http://example.org/active"));
        TurtleDocumentFormat activeFmt = new TurtleDocumentFormat();
        activeFmt.setPrefix("shared:", "http://example.org/from-active#");
        activeFmt.setPrefix("rdfs:", "http://example.org/custom-rdfs#");
        om.setOntologyFormat(active, activeFmt);
        om.applyChange(new AddImport(active,
                df.getOWLImportsDeclaration(imported.getOntologyID().getOntologyIRI().get())));

        OWLModelManager mm = FakeModelManager.over(active);
        Map<String, String> prefixes = SparqlTools.prefixMap(mm, active);

        assertEquals("http://example.org/imported#", prefixes.get("imp:"),
                "named prefix from imported ontology is supplemented");
        assertEquals("http://example.org/from-active#", prefixes.get("shared:"),
                "active ontology prefix takes precedence over imported ontology");
        assertEquals("http://example.org/custom-rdfs#", prefixes.get("rdfs:"),
                "active ontology override of standard prefix is preserved");
        assertFalse(prefixes.containsKey(":"),
                "imported ontology empty default prefix must not hijack active default prefix");
        assertEquals("http://www.w3.org/2002/07/owl#", prefixes.get("owl:"),
                "missing standard prefixes are still supplemented");
    }

    private static OWLModelManager withEntityFactory(OWLModelManager delegate, OWLEntityFactory factory) {
        return (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] { OWLModelManager.class },
                (proxy, method, args) -> {
                    if ("getOWLEntityFactory".equals(method.getName())) {
                        return factory;
                    }
                    return method.invoke(delegate, args);
                });
    }
}
