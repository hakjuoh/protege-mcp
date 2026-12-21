package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class UiFocusToolsTest {

    private static final String NS = "https://example.org/ui-focus#";

    @Test
    @SuppressWarnings("unchecked")
    void focusEntityInUiSupportsGetFocusAndUnavailableFallbackHeadlessly() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/ui-focus"));
        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        OWLClass dog = df.getOWLClass(IRI.create(NS + "Dog"));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(dog, animal));

        OWLModelManager mm = FakeModelManager.over(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        // 1. Default gateway without an attached OWLWorkspace returns ui_available=false cleanly
        var specsDefault = ToolCatalog.buildAll(ctx);
        var focusSpec = specsDefault.stream()
                .filter(s -> "focus_entity_in_ui".equals(s.tool().name()))
                .findFirst()
                .orElseThrow();

        CallToolResult unavail = focusSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("focus_entity_in_ui", Map.of("action", "get")));
        assertFalse(Boolean.TRUE.equals(unavail.isError()));
        Map<String, Object> unavailBody = (Map<String, Object>) unavail.structuredContent();
        assertEquals(false, unavailBody.get("ui_available"));
        assertEquals(false, unavailBody.get("focused"));

        // 2. Inject headless UiFocusGateway stub and test focus + get
        AtomicReference<OWLEntity> selectedEntity = new AtomicReference<>();
        AtomicReference<OWLAxiom> selectedAxiom = new AtomicReference<>();
        ctx.setUiFocusGateway(new UiFocusGateway() {
            @Override
            public Map<String, Object> getSelection(OWLModelManager modelMgr) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("action", "get");
                out.put("ui_available", true);
                out.put("focused", selectedEntity.get() != null || selectedAxiom.get() != null);
                out.put("selected_entity", selectedEntity.get() == null ? null : Map.of(
                        "iri", selectedEntity.get().getIRI().toString(),
                        "entity_type", "class",
                        "label", "Dog"));
                out.put("selected_axiom", selectedAxiom.get() == null ? null : Map.of(
                        "axiom_type", selectedAxiom.get().getAxiomType().getName(),
                        "manchester", "Dog SubClassOf Animal"));
                out.put("message", "ok");
                return out;
            }

            @Override
            public Map<String, Object> focus(OWLModelManager modelMgr, OWLEntity entity, OWLAxiom axiom) {
                selectedEntity.set(entity);
                selectedAxiom.set(axiom);
                Map<String, Object> out = new LinkedHashMap<>(getSelection(modelMgr));
                out.put("action", "focus");
                return out;
            }
        });

        CallToolResult focused = focusSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("focus_entity_in_ui", Map.of(
                        "action", "focus",
                        "entity", dog.getIRI().toString(),
                        "axiom_type", "subclass_of",
                        "sub", dog.getIRI().toString(),
                        "super", animal.getIRI().toString())));
        assertFalse(Boolean.TRUE.equals(focused.isError()));
        Map<String, Object> focusedBody = (Map<String, Object>) focused.structuredContent();
        assertEquals(true, focusedBody.get("ui_available"));
        assertEquals(true, focusedBody.get("focused"));
        assertNotNull(selectedEntity.get());
        assertNotNull(selectedAxiom.get());
        assertEquals(dog.getIRI(), selectedEntity.get().getIRI());

        CallToolResult got = focusSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("focus_entity_in_ui", Map.of("action", "get")));
        assertTrue(Boolean.TRUE.equals(((Map<String, Object>) got.structuredContent()).get("focused")));

        // 3. Unknown entity with entity_type set returns focused=false without calling gateway
        selectedEntity.set(null);
        selectedAxiom.set(null);
        CallToolResult missingEntity = focusSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("focus_entity_in_ui", Map.of(
                        "action", "focus",
                        "entity", NS + "Typo",
                        "entity_type", "class")));
        assertFalse(Boolean.TRUE.equals(missingEntity.isError()));
        Map<String, Object> missingEntityBody = (Map<String, Object>) missingEntity.structuredContent();
        assertEquals(false, missingEntityBody.get("focused"));
        assertEquals(null, missingEntityBody.get("selected_entity"));
        assertEquals(null, selectedEntity.get());

        // 4. Unasserted axiom returns focused=false without calling gateway
        CallToolResult missingAxiom = focusSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("focus_entity_in_ui", Map.of(
                        "action", "focus",
                        "axiom_type", "subclass_of",
                        "sub", animal.getIRI().toString(),
                        "super", dog.getIRI().toString())));
        assertFalse(Boolean.TRUE.equals(missingAxiom.isError()));
        Map<String, Object> missingAxiomBody = (Map<String, Object>) missingAxiom.structuredContent();
        assertEquals(false, missingAxiomBody.get("focused"));
        assertEquals(null, missingAxiomBody.get("selected_axiom"));
        assertEquals(null, selectedAxiom.get());

        // 5. Wire entity_type matches input enum vocabulary
        assertEquals("object_property", UiFocusGateway.ProtegeDefault.wireEntityType(
                df.getOWLObjectProperty(IRI.create(NS + "p"))));
        assertEquals("individual", UiFocusGateway.ProtegeDefault.wireEntityType(
                df.getOWLNamedIndividual(IRI.create(NS + "i"))));
    }
}
