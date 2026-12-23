package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.BufferingMode;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Verifies default baseline-attributed regression gating for authoring previews (both with and
 * without a project policy), strict result-state preservation for project QC / release gates, and
 * explicit user confirmation when a pre-existing ontology inconsistency prevents satisfiability
 * verification.
 */
class ChangeSetBaselineAttributionPreviewTest {

    private static final String ONTOLOGY_IRI = "https://example.org/baseline-preview";
    private static final String NS = ONTOLOGY_IRI + "#";

    private Preferences prefs;
    private String savedToken;
    private String savedReadOnly;
    private String savedConfirm;

    @BeforeEach
    void pinWritePrefs() {
        prefs = McpConfig.prefs();
        savedToken = prefs.getString(McpConfig.KEY_TOKEN, "");
        savedReadOnly = String.valueOf(prefs.getBoolean(McpConfig.KEY_READ_ONLY, false));
        savedConfirm = String.valueOf(prefs.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false));
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, false);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restoreWritePrefs() {
        prefs.putString(McpConfig.KEY_TOKEN, savedToken);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, Boolean.parseBoolean(savedReadOnly));
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, Boolean.parseBoolean(savedConfirm));
    }

    @Test
    @SuppressWarnings("unchecked")
    void cleanEditOverPreexistingProfileAndInteroperabilityDefectsCommitsWhileProjectQcStillFails(
            @TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        OWLOntology ontology = dirtyProfileAndInteropFixture(project);
        writeStrictProjectPolicy(project);
        ToolContext ctx = context(reasonerBackedManager(ontology));

        // 1. Clean addition on an unrelated class (even if it triggers a non-gating governance warning
        //    such as missing optional definition under fail_on=error) commits cleanly despite pre-existing
        //    reserved-vocab owl:qualifiedCardinality breaking profile + interoperability.
        Map<String, Object> previewArgs = new LinkedHashMap<>();
        previewArgs.put("operations", List.of(
                Map.of("op", "add", "axiom_type", "declaration", "entity_type", "class",
                        "entity", NS + "CleanTerm"),
                Map.of("op", "add", "axiom_type", "subclass_of",
                        "sub", NS + "CleanTerm", "super", NS + "Root"),
                Map.of("op", "add", "axiom_type", "annotation_assertion",
                        "subject", NS + "CleanTerm",
                        "property", "http://www.w3.org/2000/01/rdf-schema#label",
                        "value", "clean term", "lang", "en-US")));

        Map<String, Object> preview = structured(call(ctx, "preview_change_set", previewArgs));
        assertEquals(Boolean.TRUE, preview.get("committable"), preview::toString);
        assertNull(preview.get("requires_inconsistency_confirmation"), preview::toString);
        Map<String, Object> preflight = (Map<String, Object>) preview.get("preflight");
        assertNotNull(preflight);
        assertEquals(Boolean.FALSE, preflight.get("regression"), preflight::toString);
        List<String> preexisting = (List<String>) preflight.get("preexisting_failing_stages");
        assertNotNull(preexisting, preflight::toString);
        assertTrue(preexisting.contains("profile"), () -> "expected profile in " + preflight);
        assertTrue(preexisting.contains("interoperability"), () -> "expected interoperability in " + preflight);

        // Verify compact preview projection: no duplicate findings_summary, and passing governance
        // stage strips bulky examples/details sample lists while keeping counts.
        List<Map<String, Object>> previewStages = (List<Map<String, Object>>) preflight.get("stages");
        for (Map<String, Object> stage : previewStages) {
            assertNull(stage.get("findings_summary"), () -> "duplicate findings_summary on " + stage);
            if ("governance".equals(stage.get("stage"))) {
                assertEquals("pass", stage.get("status"));
                Map<String, Object> govDetails = (Map<String, Object>) stage.get("details");
                List<Map<String, Object>> govChecks = (List<Map<String, Object>>) govDetails.get("checks");
                assertNotNull(govChecks);
                assertFalse(govChecks.isEmpty());
                for (Map<String, Object> check : govChecks) {
                    assertNull(check.get("examples"), () -> "passing check should drop examples: " + check);
                    assertNull(check.get("details"), () -> "passing check should drop details: " + check);
                }
            }
        }

        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(Boolean.TRUE, commit.get("committed"), commit::toString);
        OWLDataFactory df = ontology.getOWLOntologyManager().getOWLDataFactory();
        assertTrue(ontology.containsAxiom(df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create(NS + "CleanTerm")),
                df.getOWLClass(IRI.create(NS + "Root")))));

        // 2. Full project QC gate STILL catches the standing profile + interoperability defects!
        Map<String, Object> projectQc = structured(call(ctx, "run_project_qc", Map.of()));
        assertFalse("pass".equals(projectQc.get("gate")),
                "project/release QC must remain strict result-state: " + projectQc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void newlyIntroducedRegressionOnAlreadyDirtyOntologyIsBlocked(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        OWLOntology ontology = dirtyProfileAndInteropFixture(project);
        writeStrictProjectPolicy(project);
        ToolContext ctx = context(reasonerBackedManager(ontology));

        // Adding A SubClassOf B when A DisjointWith B creates a NEW unsatisfiable class -> blocked!
        Map<String, Object> preview = structured(call(ctx, "preview_change_set", Map.of(
                "operations", List.of(Map.of(
                        "op", "add", "axiom_type", "subclass_of",
                        "sub", NS + "A", "super", NS + "B")))));

        assertEquals(Boolean.FALSE, preview.get("committable"), preview::toString);
        Map<String, Object> preflight = (Map<String, Object>) preview.get("preflight");
        assertEquals(Boolean.TRUE, preflight.get("regression"), preflight::toString);
        List<String> newlyFailing = (List<String>) preflight.get("newly_failing_stages");
        assertNotNull(newlyFailing, preflight::toString);
        assertTrue(newlyFailing.contains("reasoner"), () -> "expected reasoner in " + preflight);

        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(Boolean.FALSE, commit.get("committed"), commit::toString);
        assertEquals("change_set_not_committable", commit.get("error_code"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void standingInconsistencyRequiresExplicitUserConfirmationAndExplainsContradiction()
            throws Exception {
        OWLOntology ontology = inconsistentFixture();
        ToolContext ctx = context(reasonerBackedManager(ontology));

        // Preview an unrelated clean edit while the ontology is already inconsistent.
        Map<String, Object> preview = structured(call(ctx, "preview_change_set", Map.of(
                "operations", List.of(Map.of(
                        "op", "add", "axiom_type", "subclass_of",
                        "sub", NS + "D", "super", NS + "E")))));

        assertEquals(Boolean.TRUE, preview.get("committable"), preview::toString);
        assertEquals(Boolean.TRUE, preview.get("requires_inconsistency_confirmation"), preview::toString);
        Map<String, Object> preflight = (Map<String, Object>) preview.get("preflight");
        assertEquals(Boolean.FALSE, preflight.get("regression"), preflight::toString);
        assertEquals(Boolean.TRUE, preflight.get("baseline_inconsistent"), preflight::toString);
        Map<String, Object> explanation = (Map<String, Object>) preflight.get("inconsistency_explanation");
        assertNotNull(explanation, preflight::toString);
        assertEquals(Boolean.TRUE, explanation.get("minimal"), explanation::toString);
        List<String> axioms = (List<String>) explanation.get("axioms");
        assertNotNull(axioms);
        assertFalse(axioms.isEmpty(), explanation::toString);

        // 1. Commit WITHOUT explicit confirmation is refused without consuming the change set.
        Map<String, Object> unconfirmed = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(Boolean.FALSE, unconfirmed.get("committed"), unconfirmed::toString);
        assertEquals("preexisting_inconsistency_confirmation_required", unconfirmed.get("error_code"));
        OWLDataFactory df = ontology.getOWLOntologyManager().getOWLDataFactory();
        assertFalse(ontology.containsAxiom(df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create(NS + "D")), df.getOWLClass(IRI.create(NS + "E")))));

        // 2. Commit WITH explicit confirmation on the SAME change_set_id succeeds cleanly!
        Map<String, Object> confirmed = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"),
                "confirm_preexisting_inconsistency", true)));
        assertEquals(Boolean.TRUE, confirmed.get("committed"), confirmed::toString);
        assertTrue(ontology.containsAxiom(df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create(NS + "D")), df.getOWLClass(IRI.create(NS + "E")))));
    }

    @Test
    void repairingStandingInconsistencyCommitsWithoutExtraConfirmation() throws Exception {
        OWLOntology ontology = inconsistentFixture();
        ToolContext ctx = context(reasonerBackedManager(ontology));

        // Removing C SubClassOf B repairs the inconsistency -> no confirmation needed!
        Map<String, Object> preview = structured(call(ctx, "preview_change_set", Map.of(
                "operations", List.of(Map.of(
                        "op", "remove", "axiom_type", "subclass_of",
                        "sub", NS + "C", "super", NS + "B")))));

        assertEquals(Boolean.TRUE, preview.get("committable"), preview::toString);
        assertNull(preview.get("requires_inconsistency_confirmation"), preview::toString);

        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(Boolean.TRUE, commit.get("committed"), commit::toString);
    }

    // ------------------------------------------------------------------ fixtures

    private static OWLOntology dirtyProfileAndInteropFixture(Path project) throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = mgr.createOntology(IRI.create(ONTOLOGY_IRI));
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLClass root = df.getOWLClass(IRI.create(NS + "Root"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        for (OWLClass cls : List.of(root, a, b)) {
            mgr.addAxiom(ontology, df.getOWLDeclarationAxiom(cls));
            mgr.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), cls.getIRI(),
                    df.getOWLLiteral(cls.getIRI().getShortForm(), "en-US")));
        }
        mgr.addAxiom(ontology, df.getOWLDisjointClassesAxiom(a, b));
        // Mirror mllo.rdf's pre-existing reserved-vocabulary annotation property usage:
        // triggers BOTH OWL 2 DL profile violation AND RDFC-1.0 interoperability canonicalization error.
        OWLAnnotationProperty badReserved = df.getOWLAnnotationProperty(
                IRI.create("http://www.w3.org/2002/07/owl#qualifiedCardinality"));
        mgr.addAxiom(ontology, df.getOWLDeclarationAxiom(badReserved));
        mgr.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                badReserved, root.getIRI(), df.getOWLLiteral("1")));

        Path doc = project.resolve("ontology.ttl");
        Files.writeString(doc, "# placeholder\n");
        mgr.setOntologyDocumentIRI(ontology, IRI.create(doc.toUri()));
        return ontology;
    }

    private static void writeStrictProjectPolicy(Path project) throws Exception {
        String policy = ProjectPolicyFixtures.minimalPolicy("dirty-project", ONTOLOGY_IRI)
                + "reasoning:\n"
                + "  reasoner: HermiT\n"
                + "  owl_profile: DL\n"
                + "  required: true\n"
                + "  timeout_ms: 60000\n"
                + "validation:\n"
                + "  required_stages: [interoperability, reasoner, profile, governance, structural]\n"
                + "  fail_on: error\n"
                + "annotations:\n"
                + "  labels:\n"
                + "    properties: [http://www.w3.org/2000/01/rdf-schema#label]\n"
                + "    required_languages: [en-US]\n"
                + "  definitions:\n"
                + "    properties: [http://www.w3.org/2004/02/skos/core#definition]\n"
                + "    required: true\n"
                + "    required_languages: [en-US]\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);
    }

    private static OWLOntology inconsistentFixture() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = mgr.createOntology(IRI.create(ONTOLOGY_IRI));
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
        OWLClass e = df.getOWLClass(IRI.create(NS + "E"));
        for (OWLClass cls : List.of(a, b, c, d, e)) {
            mgr.addAxiom(ontology, df.getOWLDeclarationAxiom(cls));
            mgr.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), cls.getIRI(), df.getOWLLiteral(cls.getIRI().getShortForm())));
        }
        mgr.addAxiom(ontology, df.getOWLDisjointClassesAxiom(a, b));
        mgr.addAxiom(ontology, df.getOWLSubClassOfAxiom(c, a));
        mgr.addAxiom(ontology, df.getOWLSubClassOfAxiom(c, b));
        mgr.addAxiom(ontology, df.getOWLClassAssertionAxiom(c,
                df.getOWLNamedIndividual(IRI.create(NS + "i"))));
        return ontology;
    }

    private static ToolContext context(OWLModelManager mm) {
        return new ToolContext(HeadlessAccess.over(mm),
                new McpServerController(new OntologyAccess(null)));
    }

    private static OWLModelManager reasonerBackedManager(OWLOntology ontology) {
        OWLReasonerFactory factory = new org.semanticweb.HermiT.ReasonerFactory();
        OWLReasonerConfiguration configuration = new SimpleConfiguration();
        ProtegeOWLReasonerInfo info = (ProtegeOWLReasonerInfo) Proxy.newProxyInstance(
                ChangeSetBaselineAttributionPreviewTest.class.getClassLoader(),
                new Class<?>[] {ProtegeOWLReasonerInfo.class}, (proxy, method, args) ->
                        switch (method.getName()) {
                            case "getReasonerId" -> "org.semanticweb.HermiT";
                            case "getReasonerName" -> "HermiT";
                            case "getReasonerFactory" -> factory;
                            case "getRecommendedBuffering" -> BufferingMode.NON_BUFFERING;
                            case "getConfiguration" -> configuration;
                            case "toString" -> "HermiT baseline-preview-test info";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> throw new UnsupportedOperationException(method.getName());
                        });
        OWLReasonerManager reasoners = (OWLReasonerManager) Proxy.newProxyInstance(
                ChangeSetBaselineAttributionPreviewTest.class.getClassLoader(),
                new Class<?>[] {OWLReasonerManager.class}, (proxy, method, args) ->
                        switch (method.getName()) {
                            case "getReasonerStatus" -> ReasonerStatus.REASONER_NOT_INITIALIZED;
                            case "getCurrentReasonerFactory" -> info;
                            case "getCurrentReasonerFactoryId" -> "org.semanticweb.HermiT";
                            case "getCurrentReasonerName" -> "HermiT";
                            case "getInstalledReasonerFactories" -> Set.of(info);
                            case "getCurrentReasoner", "classifyAsynchronously" ->
                                    throw new AssertionError(
                                            "preview must never consult the live reasoner");
                            case "toString" -> "BaselinePreviewReasonerManager";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> throw new UnsupportedOperationException(method.getName());
                        });
        OWLModelManager base = FakeModelManager.over(ontology);
        return (OWLModelManager) Proxy.newProxyInstance(
                ChangeSetBaselineAttributionPreviewTest.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class}, (proxy, method, args) -> {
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

    private static CallToolResult call(ToolContext ctx, String name, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        ChangeSetTools.register(registry, ctx);
        ProjectPolicyTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (name.equals(spec.tool().name())) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, args));
            }
        }
        throw new AssertionError("No tool named " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        assertFalse(Boolean.TRUE.equals(result.isError()),
                () -> String.valueOf(result.structuredContent()));
        return (Map<String, Object>) result.structuredContent();
    }
}
