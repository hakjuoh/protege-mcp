package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.BufferingMode;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class FolAbductionAndBridgeToolsTest {

    private static final String NS = "https://example.org/authoring-tools#";

    @TempDir
    Path tempDir;

    @Test
    @SuppressWarnings("unchecked")
    void validateFolAndDiagnoseMissingInferenceWorkThroughToolRegistryWithSchemaValidation() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/authoring-tools"));

        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLClass personWithChild = df.getOWLClass(IRI.create(NS + "PersonWithChild"));
        OWLObjectProperty hasChild = df.getOWLObjectProperty(IRI.create(NS + "hasChild"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, person));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, df.getOWLObjectSomeValuesFrom(hasChild, person)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(personWithChild, person));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(personWithChild, df.getOWLObjectSomeValuesFrom(hasChild, person)));

        OWLModelManager mm = withHermit(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);

        SyncToolSpecification folSpec = tool(specs, "validate_fol_alignment");
        CallToolResult folRes = folSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_fol_alignment", Map.of(
                        "entity", parent.getIRI().toString(),
                        "fol_text", "∀x (Parent(x) → (Person(x) ∧ ∃y (hasChild(x, y) ∧ Person(y))))")));
        assertFalse(Boolean.TRUE.equals(folRes.isError()), () -> String.valueOf(folRes.structuredContent()));
        Map<String, Object> folBody = (Map<String, Object>) folRes.structuredContent();
        assertEquals("aligned", folBody.get("status"));
        List<String> folKeys = List.copyOf(folBody.keySet());
        assertEquals("mode", folKeys.get(0));
        assertTrue(folKeys.indexOf("status") < folKeys.indexOf("predicates"),
                "Expected summary field 'status' before verbose 'predicates': " + folKeys);

        // Explicit batch draft validation validates multiple entities/formulas in one call
        CallToolResult batchRes = folSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_fol_alignment", Map.of(
                        "items", List.of(
                                Map.of("entity", parent.getIRI().toString(),
                                        "fol_text", "∀x (Parent(x) → (Person(x) ∧ ∃y (hasChild(x, y) ∧ Person(y))))"),
                                Map.of("entity", personWithChild.getIRI().toString(),
                                        "fol_text", "∀x (PersonWithChild(x) ↔ (Person(x) ∧ ∃y (hasChild(x, y) ∧ Person(y))))")))));
        assertFalse(Boolean.TRUE.equals(batchRes.isError()), () -> String.valueOf(batchRes.structuredContent()));
        Map<String, Object> batchBody = (Map<String, Object>) batchRes.structuredContent();
        assertEquals("batch", batchBody.get("mode"));
        assertEquals(2, batchBody.get("checked_count"));
        assertEquals(1, batchBody.get("aligned_count"));
        assertEquals(1, batchBody.get("mismatch_count"));
        assertEquals(false, batchBody.get("truncated"));
        List<String> batchKeys = List.copyOf(batchBody.keySet());
        assertTrue(batchKeys.indexOf("checked_count") < batchKeys.indexOf("items"),
                "Expected summary counts before items: " + batchKeys);

        // Mutual exclusion: items + entity fails closed
        CallToolResult conflictRes = folSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_fol_alignment", Map.of(
                        "entity", parent.getIRI().toString(),
                        "items", List.of(Map.of("entity", parent.getIRI().toString())))));
        assertTrue(Boolean.TRUE.equals(conflictRes.isError()));

        SyncToolSpecification abdSpec = tool(specs, "diagnose_missing_inference");
        CallToolResult abdRes = abdSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("diagnose_missing_inference", Map.of(
                        "axiom_type", "subclass_of",
                        "sub", personWithChild.getIRI().toString(),
                        "super", parent.getIRI().toString())));
        assertFalse(Boolean.TRUE.equals(abdRes.isError()), () -> String.valueOf(abdRes.structuredContent()));
        Map<String, Object> abdBody = (Map<String, Object>) abdRes.structuredContent();
        assertEquals(false, abdBody.get("entailed"));
        assertEquals(true, abdBody.get("counter_model_exists"));
        assertFalse(((List<?>) abdBody.get("abduction_candidates")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void validateFolAlignmentBoundsOversizedAxiomsAndEntityListsWithinResultContract() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/large-fol"));
        OWLClass root = df.getOWLClass(IRI.create("https://example.org/large-fol#Root"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(root));

        java.util.Set<OWLClass> unionMembers = new java.util.LinkedHashSet<>();
        String longStem = "VeryLongComponentClassNameForOversizedFormulaTruncationCheck_";
        for (int i = 0; i < 600; i++) {
            OWLClass c = df.getOWLClass(IRI.create("https://example.org/large-fol#" + longStem + i));
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
            unionMembers.add(c);
        }
        // EquivalentClasses union of 600 long-named classes renders > 32768 characters even with linear O(n) FOL.
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(root, df.getOWLObjectUnionOf(unionMembers)));

        java.util.Set<OWLClass> disjointMembers = new java.util.LinkedHashSet<>();
        disjointMembers.add(root);
        for (int i = 0; i < 520; i++) {
            OWLClass c = df.getOWLClass(IRI.create("https://example.org/large-fol#D" + i));
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
            disjointMembers.add(c);
        }
        // DisjointClasses of 521 classes produces > 500 referenced entities.
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(disjointMembers));

        OWLModelManager mm = FakeModelManager.over(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);
        SyncToolSpecification folSpec = tool(specs, "validate_fol_alignment");

        CallToolResult res = folSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_fol_alignment", Map.of(
                        "entity", root.getIRI().toString(),
                        "fol_text", "∀x (Root(x) → " + longStem + "0(x))")));
        assertFalse(Boolean.TRUE.equals(res.isError()),
                () -> "Oversized axiom should be truncated, not fail contract: " + res.structuredContent());
        Map<String, Object> body = (Map<String, Object>) res.structuredContent();
        assertEquals(Boolean.TRUE, body.get("truncated"));
        List<String> refs = (List<String>) body.get("owl_fol_reference");
        assertTrue(refs.stream().allMatch(s -> s.length() <= 32_768));
        assertTrue(refs.stream().anyMatch(s -> s.endsWith("... [truncated]")));
        List<?> owlRefs = (List<?>) body.get("owl_referenced_entities");
        assertEquals(500, owlRefs.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void simulateMergePreviewAndCompileBridgeRespectConfinementAndConfirmGuard() throws Exception {
        Path projectRoot = tempDir.resolve("proj");
        Files.createDirectories(projectRoot.resolve(".protege-mcp"));
        Path ontPath = projectRoot.resolve("active.ttl");
        Path incomingPath = projectRoot.resolve("incoming.ttl");

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology active = mgr.createOntology(IRI.create("https://example.org/active"));
        OWLClass clsA = df.getOWLClass(IRI.create("https://example.org/active#Alpha"));
        mgr.addAxiom(active, df.getOWLDeclarationAxiom(clsA));
        mgr.saveOntology(active, IRI.create(ontPath.toUri()));

        OWLOntologyManager mgr2 = OWLManager.createOWLOntologyManager();
        OWLDataFactory df2 = mgr2.getOWLDataFactory();
        OWLOntology incoming = mgr2.createOntology(IRI.create("https://example.org/incoming"));
        OWLClass clsB = df2.getOWLClass(IRI.create("https://example.org/incoming#Beta"));
        mgr2.addAxiom(incoming, df2.getOWLDeclarationAxiom(clsB));
        mgr2.saveOntology(incoming, IRI.create(incomingPath.toUri()));

        String policyYaml = """
                schema_version: 3
                project_id: authoring-tools-test
                ontology:
                  name: Authoring Tools Test
                """;
        Path policyPath = projectRoot.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyPath, policyYaml);

        OWLModelManager mm = withHermit(active);
        mm.getOWLOntologyManager().setOntologyDocumentIRI(active, IRI.create(ontPath.toUri()));
        OntologyAccess access = HeadlessAccess.over(mm);
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller, summary -> true);
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);

        // 1. simulate_framework_merge
        SyncToolSpecification simSpec = tool(specs, "simulate_framework_merge");
        CallToolResult simRes = simSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("simulate_framework_merge", Map.of(
                        "sources", List.of("incoming.ttl"),
                        "policy_path", policyPath.toString())));
        assertFalse(Boolean.TRUE.equals(simRes.isError()), () -> String.valueOf(simRes.structuredContent()));
        Map<String, Object> simBody = (Map<String, Object>) simRes.structuredContent();
        assertEquals(3, simBody.get("merged_ontology_count"));

        // 2. preview_bridge_module
        SyncToolSpecification prevSpec = tool(specs, "preview_bridge_module");
        Map<String, Object> bridgeArgs = Map.of(
                "bridge_ontology_iri", "https://example.org/bridge",
                "import_iris", List.of("https://example.org/active", "https://example.org/incoming"),
                "context_ontologies", List.of("incoming.ttl"),
                "mappings", List.of(Map.of(
                        "subject_id", clsA.getIRI().toString(),
                        "predicate_id", "skos:exactMatch",
                        "object_id", clsB.getIRI().toString())),
                "policy_path", policyPath.toString());
        CallToolResult prevRes = prevSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("preview_bridge_module", bridgeArgs));
        assertFalse(Boolean.TRUE.equals(prevRes.isError()), () -> String.valueOf(prevRes.structuredContent()));
        Map<String, Object> prevBody = (Map<String, Object>) prevRes.structuredContent();
        assertEquals(1, prevBody.get("axiom_count"));

        // 3. compile_bridge_module without confirm=true fails closed
        SyncToolSpecification compSpec = tool(specs, "compile_bridge_module");
        CallToolResult noConfirm = compSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("compile_bridge_module", Map.of(
                        "bridge_ontology_iri", "https://example.org/bridge",
                        "output", "bridges/bridge.ttl",
                        "policy_path", policyPath.toString())));
        assertTrue(Boolean.TRUE.equals(noConfirm.isError()));

        // 4. compile_bridge_module with confirm=true writes verified bridge file
        CallToolResult compiled = compSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("compile_bridge_module", Map.of(
                        "bridge_ontology_iri", "https://example.org/bridge",
                        "import_iris", List.of("https://example.org/active", "https://example.org/incoming"),
                        "context_ontologies", List.of("incoming.ttl"),
                        "mappings", List.of(Map.of(
                                "subject_id", clsA.getIRI().toString(),
                                "predicate_id", "skos:exactMatch",
                                "object_id", clsB.getIRI().toString())),
                        "output", "bridges/bridge.ttl",
                        "policy_path", policyPath.toString(),
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(compiled.isError()), () -> String.valueOf(compiled.structuredContent()));
        Map<String, Object> compBody = (Map<String, Object>) compiled.structuredContent();
        assertEquals("bridges/bridge.ttl", compBody.get("output_path"));
        assertNotNull(compBody.get("sha256"));
        assertTrue(Files.exists(projectRoot.resolve("bridges/bridge.ttl")));
    }

    private static SyncToolSpecification tool(List<SyncToolSpecification> specs, String name) {
        return specs.stream().filter(s -> name.equals(s.tool().name())).findFirst().orElseThrow();
    }

    static OWLModelManager withHermit(OWLOntology ontology) {
        ReasonerFactory factory = new ReasonerFactory();
        ProtegeOWLReasonerInfo info = (ProtegeOWLReasonerInfo) Proxy.newProxyInstance(
                FolAbductionAndBridgeToolsTest.class.getClassLoader(),
                new Class<?>[] { ProtegeOWLReasonerInfo.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getReasonerFactory" -> factory;
                    case "getConfiguration" -> new SimpleConfiguration();
                    case "getRecommendedBuffering" -> BufferingMode.NON_BUFFERING;
                    case "getReasonerId" -> "org.semanticweb.HermiT.ReasonerFactory";
                    case "getReasonerName" -> "HermiT";
                    case "toString" -> "HermiTInfo";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        OWLReasonerManager reasoners = (OWLReasonerManager) Proxy.newProxyInstance(
                FolAbductionAndBridgeToolsTest.class.getClassLoader(),
                new Class<?>[] { OWLReasonerManager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getReasonerStatus" -> ReasonerStatus.INITIALIZED;
                    case "getCurrentReasonerFactory" -> info;
                    case "getInstalledReasonerFactories" -> java.util.Set.of(info);
                    case "getCurrentReasonerFactoryId" -> "org.semanticweb.HermiT.ReasonerFactory";
                    case "getCurrentReasonerName" -> "HermiT";
                    case "toString" -> "HermiTReasonerManager";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        OWLModelManager base = FakeModelManager.over(ontology);
        return (OWLModelManager) Proxy.newProxyInstance(
                FolAbductionAndBridgeToolsTest.class.getClassLoader(),
                new Class<?>[] { OWLModelManager.class },
                (proxy, method, args) -> {
                    if ("getOWLReasonerManager".equals(method.getName())) {
                        return reasoners;
                    }
                    try {
                        return method.invoke(base, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    void isolatedCopyPreservesImportClosureAndOntologyAnnotations() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology parentOnt = mgr.createOntology(IRI.create("https://example.org/isolated-parent"));
        OWLClass mid = df.getOWLClass(IRI.create("https://example.org/isolated#Mid"));
        OWLClass top = df.getOWLClass(IRI.create("https://example.org/isolated#Top"));
        mgr.addAxiom(parentOnt, df.getOWLSubClassOfAxiom(mid, top));

        OWLOntology childOnt = mgr.createOntology(IRI.create("https://example.org/isolated-child"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(childOnt,
                df.getOWLImportsDeclaration(IRI.create("https://example.org/isolated-parent"))));
        OWLClass sub = df.getOWLClass(IRI.create("https://example.org/isolated#Sub"));
        mgr.addAxiom(childOnt, df.getOWLSubClassOfAxiom(sub, mid));

        OWLOntology copy = BridgeTools.isolatedCopy(childOnt);
        assertEquals(2, copy.getImportsClosure().size());
        assertTrue(copy.getAxioms(org.semanticweb.owlapi.model.parameters.Imports.INCLUDED)
                .contains(df.getOWLSubClassOfAxiom(mid, top)));
    }
}
