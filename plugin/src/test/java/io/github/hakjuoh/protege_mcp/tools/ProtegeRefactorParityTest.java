package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.refactor.ontology.EntityIRIUpdaterOntologyChangeStrategy;
import org.protege.editor.owl.model.refactor.ontology.OntologyMerger;
import org.protege.editor.owl.ui.action.AmalgamateDisjointClassesAction;
import org.protege.editor.owl.ui.action.AmalgamateSuperClassesAction;
import org.protege.editor.owl.ui.action.CoerceDataPropertyValuesIntoPropertyRangeAction;
import org.protege.editor.owl.ui.action.ConvertAssertionsOnPunsToAnnotations;
import org.protege.editor.owl.ui.action.ConvertMinOneToSomeValuesFromAction;
import org.protege.editor.owl.ui.action.ProtegeOWLAction;
import org.protege.editor.owl.ui.action.SplitDisjointClassesAction;
import org.protege.editor.owl.ui.action.SplitSubClassAxiomsAction;
import org.protege.editor.owl.ui.ontology.wizard.move.bydefinition.MoveAxiomsByDefinitionKit;
import org.protege.editor.owl.ui.ontology.wizard.move.byprofile.MoveAxiomsByProfileKit;
import org.protege.editor.owl.ui.ontology.wizard.move.byreference.MoveAxiomsByReferenceKit;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.SetOntologyID;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.util.OWLEntityRenamer;
import org.semanticweb.owlapi.util.OWLEntityURIConverter;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Direct parity verification suite comparing real Protégé 5.6.6 ({@code protege-editor-owl-5.6.6})
 * and OWLAPI 4.5.29 refactor classes against our MCP tools invoked end-to-end through
 * {@link ToolCatalog} / {@link ToolRegistry} on identically constructed ontologies.
 *
 * <p>Covers all 13 items in Protégé's Refactor menu. Where an MCP tool intentionally improves upon
 * Protégé 5.6.6 (such as adding {@code Declaration(AnnotationProperty)} for OWL 2 DL safety in item
 * #5, or converting object-property assertions and preserving still-used property declarations), the
 * exact delta is asserted and documented explicitly.
 */
class ProtegeRefactorParityTest {

    private static final String NS = "http://example.org/parity#";
    private static final String BASE_IRI = "http://example.org/base";
    private static final String APP_IRI = "http://example.org/app";

    @FunctionalInterface
    interface FixtureBuilder {
        void build(OWLOntologyManager om, OWLDataFactory df, OWLOntology active, OWLOntology imported)
                throws Exception;
    }

    private record Side(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology active,
            OWLOntology imported,
            OWLModelManager mm,
            Map<String, SyncToolSpecification> tools) {

        @SuppressWarnings("unchecked")
        Map<String, Object> call(String toolName, Map<String, Object> args) {
            SyncToolSpecification spec = tools.get(toolName);
            assertNotNull(spec, "Missing tool " + toolName);
            CallToolResult res = spec.callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest(toolName, args));
            assertFalse(Boolean.TRUE.equals(res.isError()),
                    () -> toolName + " failed: " + res.structuredContent());
            return (Map<String, Object>) res.structuredContent();
        }
    }

    private record Pair(Side protege, Side mcp) {
    }

    private static Side createSide(FixtureBuilder builder, boolean withTools) throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology imported = om.createOntology(IRI.create(BASE_IRI));
        OWLOntology active = om.createOntology(IRI.create(APP_IRI));
        om.applyChange(new AddImport(active, df.getOWLImportsDeclaration(IRI.create(BASE_IRI))));
        builder.build(om, df, active, imported);

        OWLModelManager baseMm = FakeModelManager.withNoReasonerSelected(active);
        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createNewOntology" -> om.createOntology((OWLOntologyID) args[0]);
                    case "setActiveOntology" -> null;
                    default -> method.invoke(baseMm, args);
                });

        Map<String, SyncToolSpecification> tools = Map.of();
        if (withTools) {
            OntologyAccess access = HeadlessAccess.over(mm);
            McpServerController controller = new McpServerController(access);
            ToolContext ctx = new ToolContext(access, controller);
            tools = ToolCatalog.buildAll(ctx).stream()
                    .collect(Collectors.toMap(s -> s.tool().name(), Function.identity()));
        }
        return new Side(om, df, active, imported, mm, tools);
    }

    private static Pair pair(FixtureBuilder builder) throws Exception {
        return new Pair(createSide(builder, false), createSide(builder, true));
    }

    private static void runProtegeAction(Side side, ProtegeOWLAction action) {
        action.actionPerformed(new ActionEvent(side.mm(), ActionEvent.ACTION_PERFORMED, "test"));
    }

    // ------------------------------------------------------------------ #1 Rename entity

    @Test
    void parity01_renameEntityAcrossImportsClosure() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
            OWLClass device = df.getOWLClass(IRI.create(NS + "Device"));
            om.addAxiom(imported, df.getOWLDeclarationAxiom(widget));
            om.addAxiom(imported, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), widget.getIRI(), df.getOWLLiteral("Widget", "en")));
            om.addAxiom(active, df.getOWLDeclarationAxiom(device));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(widget, device));
        });

        // Protégé native: OWLEntityRenamer over imports closure
        List<OWLOntologyChange> changes = new OWLEntityRenamer(
                p.protege().om(), p.protege().active().getImportsClosure())
                .changeIRI(IRI.create(NS + "Widget"), IRI.create(NS + "Gadget"));
        p.protege().om().applyChanges(changes);

        // MCP tool
        p.mcp().call("rename_entities", Map.of(
                "mode", "explicit",
                "renames", List.of(Map.of(
                        "entity", NS + "Widget",
                        "new_iri", NS + "Gadget")),
                "scope", "imports_closure"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
        assertEquals(p.protege().imported().getAxioms(), p.mcp().imported().getAxioms());
    }

    // ------------------------------------------------------------------ #2 Rename multiple entities

    @Test
    void parity02_renameMultipleEntitiesSearchReplaceRegex() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass oldA = df.getOWLClass(IRI.create(NS + "Legacy_Alpha"));
            OWLClass oldB = df.getOWLClass(IRI.create(NS + "Legacy_Beta"));
            OWLObjectProperty prop = df.getOWLObjectProperty(IRI.create(NS + "Legacy_rel"));
            om.addAxiom(imported, df.getOWLDeclarationAxiom(oldA));
            om.addAxiom(active, df.getOWLDeclarationAxiom(oldB));
            om.addAxiom(active, df.getOWLDeclarationAxiom(prop));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(
                    oldA, df.getOWLObjectSomeValuesFrom(prop, oldB)));
        });

        // Protégé native: OWLEntityRenamer with Map<OWLEntity, IRI>
        Map<OWLEntity, IRI> renameMap = new HashMap<>();
        for (OWLOntology o : p.protege().active().getImportsClosure()) {
            for (OWLEntity e : o.getSignature()) {
                String s = e.getIRI().toString();
                if (s.contains("Legacy_")) {
                    renameMap.put(e, IRI.create(s.replaceAll("Legacy_([A-Za-z]+)", "Modern_$1")));
                }
            }
        }
        p.protege().om().applyChanges(new OWLEntityRenamer(
                p.protege().om(), p.protege().active().getImportsClosure()).changeIRI(renameMap));

        // MCP tool
        p.mcp().call("rename_entities", Map.of(
                "mode", "search_replace",
                "find", "Legacy_([A-Za-z]+)",
                "replace", "Modern_$1",
                "regex", true,
                "scope", "imports_closure"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
        assertEquals(p.protege().imported().getAxioms(), p.mcp().imported().getAxioms());
    }

    // ------------------------------------------------------------------ #3 Change ontology IRI

    @Test
    void parity03_changeOntologyIdWithEntityIrisAndImports() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass widget = df.getOWLClass(IRI.create(APP_IRI + "#Widget"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(widget));
            // Make imported also import active so update_imports can be verified
            om.applyChange(new AddImport(imported, df.getOWLImportsDeclaration(IRI.create(APP_IRI))));
        });

        OWLOntologyID oldId = p.protege().active().getOntologyID();
        OWLOntologyID newId = new OWLOntologyID(IRI.create("http://example.org/app_v2"));

        // Protégé native: EntityIRIUpdaterOntologyChangeStrategy + SetOntologyID + import update
        EntityIRIUpdaterOntologyChangeStrategy strategy = new EntityIRIUpdaterOntologyChangeStrategy();
        p.protege().om().applyChange(new SetOntologyID(p.protege().active(), newId));
        p.protege().om().applyChanges(strategy.getChangesForRename(p.protege().active(), oldId, newId));
        p.protege().om().applyChange(new RemoveImport(
                p.protege().imported(),
                p.protege().df().getOWLImportsDeclaration(IRI.create(APP_IRI))));
        p.protege().om().applyChange(new AddImport(
                p.protege().imported(),
                p.protege().df().getOWLImportsDeclaration(IRI.create("http://example.org/app_v2"))));

        // MCP tool
        p.mcp().call("set_ontology_id", Map.of(
                "ontology_iri", "http://example.org/app_v2",
                "update_entity_iris", true,
                "update_imports", true,
                "scope", "active"));

        assertEquals(p.protege().active().getOntologyID(), p.mcp().active().getOntologyID());
        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
        assertEquals(p.protege().imported().getImportsDeclarations(),
                p.mcp().imported().getImportsDeclarations());
    }

    // ------------------------------------------------------------------ #4 Convert entity IRIs to labels

    @Test
    void parity04_convertEntityIrisToLabelsMatchesOwlApiUriConverter() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass alpha = df.getOWLClass(IRI.create(NS + "AlphaClass"));
            OWLClass beta = df.getOWLClass(IRI.create(NS + "BetaClass"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(alpha));
            om.addAxiom(active, df.getOWLDeclarationAxiom(beta));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(alpha, beta));
        });

        // Protégé native: OWLEntityURIConverter + rdfs:label axioms (raw local name)
        Map<IRI, IRI> map = Map.of(
                IRI.create(NS + "AlphaClass"), IRI.create("http://example.org/id/EX_0001"),
                IRI.create(NS + "BetaClass"), IRI.create("http://example.org/id/EX_0002"));
        p.protege().om().addAxiom(p.protege().active(), p.protege().df().getOWLAnnotationAssertionAxiom(
                p.protege().df().getRDFSLabel(), IRI.create(NS + "AlphaClass"),
                p.protege().df().getOWLLiteral("AlphaClass")));
        p.protege().om().addAxiom(p.protege().active(), p.protege().df().getOWLAnnotationAssertionAxiom(
                p.protege().df().getRDFSLabel(), IRI.create(NS + "BetaClass"),
                p.protege().df().getOWLLiteral("BetaClass")));
        OWLEntityURIConverter converter = new OWLEntityURIConverter(
                p.protege().om(),
                Set.of(p.protege().active()),
                e -> map.getOrDefault(e.getIRI(), e.getIRI()));
        p.protege().om().applyChanges(converter.getChanges());

        // MCP tool with word_separator="raw" (matches Protégé's raw short-form label)
        p.mcp().call("rename_entities", Map.of(
                "mode", "iris_to_labels",
                "scope", "active",
                "id_prefix", "http://example.org/id/",
                "id_prefix_token", "EX_",
                "id_digits", 4,
                "word_separator", "raw",
                "namespace_filter", NS));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #5 Convert pun assertions to annotations

    @Test
    void parity05_convertPunAssertionsToAnnotationsMatchesProtegePlusDlSafety() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            IRI punIri = IRI.create(NS + "MyConcept");
            OWLClass punCls = df.getOWLClass(punIri);
            OWLNamedIndividual punInd = df.getOWLNamedIndividual(punIri);
            OWLDataProperty dp = df.getOWLDataProperty(IRI.create(NS + "hasTag"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(punCls));
            om.addAxiom(active, df.getOWLDeclarationAxiom(punInd));
            om.addAxiom(active, df.getOWLDeclarationAxiom(dp));
            om.addAxiom(active, df.getOWLDataPropertyAssertionAxiom(dp, punInd, df.getOWLLiteral("v1")));
        });

        // Protégé native: ConvertAssertionsOnPunsToAnnotations
        runProtegeAction(p.protege(), new ConvertAssertionsOnPunsToAnnotations() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "convert_pun_assertions_to_annotations",
                "scope", "imports_closure"));

        // Intentional DL-safety delta: MCP also declares AnnotationProperty(hasTag).
        OWLAnnotationProperty expectedAp = p.mcp().df().getOWLAnnotationProperty(IRI.create(NS + "hasTag"));
        OWLAxiom apDecl = p.mcp().df().getOWLDeclarationAxiom(expectedAp);
        assertTrue(p.mcp().active().containsAxiom(apDecl),
                "MCP tool adds Declaration(AnnotationProperty) for OWL 2 DL safety");

        Set<OWLAxiom> mcpWithoutApDecl = new LinkedHashSet<>(p.mcp().active().getAxioms());
        mcpWithoutApDecl.remove(apDecl);
        assertEquals(p.protege().active().getAxioms(), mcpWithoutApDecl);
    }

    // ------------------------------------------------------------------ #6 Coerce data property values

    @Test
    void parity06_coerceDataPropertyValuesMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLNamedIndividual ind = df.getOWLNamedIndividual(IRI.create(NS + "Item1"));
            OWLDataProperty age = df.getOWLDataProperty(IRI.create(NS + "age"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(ind));
            om.addAxiom(active, df.getOWLDeclarationAxiom(age));
            om.addAxiom(active, df.getOWLDataPropertyRangeAxiom(
                    age, df.getOWLDatatype(OWL2Datatype.XSD_INTEGER.getIRI())));
            om.addAxiom(active, df.getOWLDataPropertyAssertionAxiom(
                    age, ind, df.getOWLLiteral("42")));
        });

        // Protégé native: CoerceDataPropertyValuesIntoPropertyRangeAction
        runProtegeAction(p.protege(), new CoerceDataPropertyValuesIntoPropertyRangeAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "coerce_data_property_values",
                "scope", "loaded"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #7 Split subclass axioms

    @Test
    void parity07_splitSubClassAxiomsMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(
                    a, df.getOWLObjectIntersectionOf(b, df.getOWLObjectIntersectionOf(c, d))));
        });

        // Protégé native: SplitSubClassAxiomsAction
        runProtegeAction(p.protege(), new SplitSubClassAxiomsAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "split_subclass_axioms",
                "scope", "imports_closure"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #8 Amalgamate subclass axioms

    @Test
    void parity08_amalgamateSubClassAxiomsMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(a, b));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(a, c));
        });

        // Protégé native: AmalgamateSuperClassesAction
        runProtegeAction(p.protege(), new AmalgamateSuperClassesAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "amalgamate_subclass_axioms",
                "scope", "loaded"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #9 Split disjoint classes

    @Test
    void parity09_splitDisjointClassesMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            om.addAxiom(active, df.getOWLDisjointClassesAxiom(a, b, c));
        });

        // Protégé native: SplitDisjointClassesAction
        runProtegeAction(p.protege(), new SplitDisjointClassesAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "split_disjoint_classes",
                "scope", "loaded"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #10 Amalgamate disjoint classes

    @Test
    void parity10_amalgamateDisjointClassesMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
            om.addAxiom(active, df.getOWLDisjointClassesAxiom(a, b));
            om.addAxiom(active, df.getOWLDisjointClassesAxiom(a, c));
            om.addAxiom(active, df.getOWLDisjointClassesAxiom(b, c));
            om.addAxiom(active, df.getOWLDisjointClassesAxiom(c, d));
        });

        // Protégé native: AmalgamateDisjointClassesAction
        runProtegeAction(p.protege(), new AmalgamateDisjointClassesAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "amalgamate_disjoint_classes",
                "scope", "loaded"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #11 Convert min 1 to someValuesFrom

    @Test
    void parity11_convertMin1ToSomeMatchesProtegeAction() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            OWLObjectProperty op = df.getOWLObjectProperty(IRI.create(NS + "p"));
            OWLDataProperty dp = df.getOWLDataProperty(IRI.create(NS + "d"));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(
                    a, df.getOWLObjectIntersectionOf(
                            df.getOWLObjectMinCardinality(1, op, b),
                            df.getOWLObjectMinCardinality(2, op, c))));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(
                    b, df.getOWLDataMinCardinality(1, dp, df.getIntegerOWLDatatype())));
        });

        // Protégé native: ConvertMinOneToSomeValuesFromAction
        runProtegeAction(p.protege(), new ConvertMinOneToSomeValuesFromAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return p.protege().mm();
            }

            @Override
            public OWLDataFactory getOWLDataFactory() {
                return p.protege().df();
            }
        });

        // MCP tool
        p.mcp().call("refactor_axioms", Map.of(
                "operation", "convert_min1_to_some",
                "scope", "imports_closure"));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
    }

    // ------------------------------------------------------------------ #12 Copy/move/delete axioms

    @Test
    void parity12_transferAxiomsMatchesProtegeMoveAxiomsKits() throws Exception {
        // 12a: referenced_entities (MoveAxiomsByReferenceKit) + move
        Pair refPair = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(a));
            om.addAxiom(active, df.getOWLDeclarationAxiom(b));
            om.addAxiom(active, df.getOWLDeclarationAxiom(c));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(b, a));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(b, c));
            om.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("A")));
        });

        OWLClass pA = refPair.protege().df().getOWLClass(IRI.create(NS + "A"));
        MoveAxiomsByReferenceKit refKit = new MoveAxiomsByReferenceKit();
        Set<OWLAxiom> expectedRefAxioms = refKit.getAxioms(
                Set.of(refPair.protege().active()), Set.of(pA));
        for (OWLAxiom ax : expectedRefAxioms) {
            refPair.protege().om().removeAxiom(refPair.protege().active(), ax);
            refPair.protege().om().addAxiom(refPair.protege().imported(), ax);
        }

        refPair.mcp().call("transfer_axioms", Map.of(
                "action", "move",
                "source_ontologies", List.of(APP_IRI),
                "target_ontology", BASE_IRI,
                "referenced_entities", List.of(NS + "A")));

        assertEquals(refPair.protege().active().getAxioms(), refPair.mcp().active().getAxioms());
        assertEquals(refPair.protege().imported().getAxioms(), refPair.mcp().imported().getAxioms());

        // 12b: defined_entities (MoveAxiomsByDefinitionKit) + copy
        Pair defPair = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(a));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(a, b));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(b, a));
            om.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("A")));
        });

        OWLClass pDefA = defPair.protege().df().getOWLClass(IRI.create(NS + "A"));
        MoveAxiomsByDefinitionKit defKit = new MoveAxiomsByDefinitionKit();
        Set<OWLAxiom> expectedDefAxioms = defKit.getAxioms(
                Set.of(defPair.protege().active()), Set.of(pDefA));
        for (OWLAxiom ax : expectedDefAxioms) {
            defPair.protege().om().addAxiom(defPair.protege().imported(), ax);
        }

        defPair.mcp().call("transfer_axioms", Map.of(
                "action", "copy",
                "source_ontologies", List.of(APP_IRI),
                "target_ontology", BASE_IRI,
                "defined_entities", List.of(NS + "A")));

        assertEquals(defPair.protege().imported().getAxioms(), defPair.mcp().imported().getAxioms());

        // 12c: profile_violations (complement of MoveAxiomsByProfileKit, which returns conforming axioms)
        Pair profPair = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(a, b));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(a, df.getOWLObjectUnionOf(b, c)));
        });

        MoveAxiomsByProfileKit profileKit = new MoveAxiomsByProfileKit();
        profileKit.setProfile(Profiles.OWL2_EL.getOWLProfile());
        Set<OWLAxiom> elConforming = profileKit.getAxioms(Set.of(profPair.protege().active()));
        Set<OWLAxiom> elViolating = new LinkedHashSet<>(profPair.protege().active().getAxioms());
        elViolating.removeAll(elConforming);
        for (OWLAxiom ax : elViolating) {
            profPair.protege().om().addAxiom(profPair.protege().imported(), ax);
        }

        profPair.mcp().call("transfer_axioms", Map.of(
                "action", "copy",
                "source_ontologies", List.of(APP_IRI),
                "target_ontology", BASE_IRI,
                "profile_violations", "OWL2_EL"));

        assertEquals(profPair.protege().imported().getAxioms(), profPair.mcp().imported().getAxioms());
    }

    // ------------------------------------------------------------------ #13 Merge ontologies

    @Test
    void parity13_mergeOntologiesMatchesProtegeOntologyMerger() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
            OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
            om.addAxiom(imported, df.getOWLDeclarationAxiom(a));
            om.addAxiom(active, df.getOWLSubClassOfAxiom(b, a));
            om.applyChange(new AddOntologyAnnotation(
                    imported, df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral("Base comment"))));
            om.applyChange(new AddImport(
                    imported, df.getOWLImportsDeclaration(IRI.create("http://example.org/external"))));
        });

        // Protégé native: OntologyMerger
        new OntologyMerger(
                p.protege().om(),
                Set.of(p.protege().imported()),
                p.protege().active()).mergeOntologies();

        // MCP tool with remove_merged_imports=false (exact OntologyMerger parity)
        p.mcp().call("merge_ontologies", Map.of(
                "source_ontologies", List.of(BASE_IRI),
                "target_ontology", APP_IRI,
                "remove_merged_imports", false));

        assertEquals(p.protege().active().getAxioms(), p.mcp().active().getAxioms());
        assertEquals(p.protege().active().getAnnotations(), p.mcp().active().getAnnotations());
        assertEquals(p.protege().active().getImportsDeclarations(),
                p.mcp().active().getImportsDeclarations());
    }

    @Test
    void renameEntitiesPreviewHandles250EntitiesAndFallsBackGracefullyWhenOversized() throws Exception {
        Pair p = pair((om, df, active, imported) -> {
            OWLClass root = df.getOWLClass(IRI.create(NS + "Root"));
            om.addAxiom(active, df.getOWLDeclarationAxiom(root));
            for (int i = 0; i < 250; i++) {
                OWLClass cls = df.getOWLClass(IRI.create(NS + "Term" + i));
                om.addAxiom(active, df.getOWLDeclarationAxiom(cls));
                om.addAxiom(active, df.getOWLSubClassOfAxiom(cls, root));
            }
        });

        Map<String, Object> medium = p.mcp().call("rename_entities", Map.of(
                "mode", "search_replace",
                "find", NS,
                "replace", "http://example.org/v2#",
                "preview", true));
        assertEquals(Boolean.TRUE, medium.get("preview"));
        assertEquals(251, ((Number) medium.get("renamed_entities")).intValue());
        assertNotNull(medium.get("change_set_id"),
                "251-entity rename preview must fit in ChangeSetStore and return change_set_id");

        // Oversized batch (> 2 MiB ChangeSet entry) falls back cleanly to non-cached dry-run summary
        Pair huge = pair((om, df, active, imported) -> {
            String pad = "x".repeat(2000);
            for (int i = 0; i < 400; i++) {
                OWLClass cls = df.getOWLClass(IRI.create(NS + pad + i));
                om.addAxiom(active, df.getOWLDeclarationAxiom(cls));
            }
        });
        Map<String, Object> fallback = huge.mcp().call("rename_entities", Map.of(
                "mode", "search_replace",
                "find", NS,
                "replace", "http://example.org/v2#",
                "preview", true));
        assertEquals(Boolean.TRUE, fallback.get("preview"));
        assertEquals(400, ((Number) fallback.get("renamed_entities")).intValue());
        org.junit.jupiter.api.Assertions.assertNull(fallback.get("change_set_id"));
        assertTrue(String.valueOf(fallback.get("note")).contains("ChangeSet preview limit"));
    }
}
