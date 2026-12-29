package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.Version;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.SWRLDataRangeAtom;
import org.semanticweb.owlapi.model.SWRLRule;

import io.github.hakjuoh.protege_mcp.plugins.BridgeAvailability;
import io.github.hakjuoh.protege_mcp.plugins.BridgeProbeResult;
import io.github.hakjuoh.protege_mcp.plugins.ExternalPluginBridge;
import io.github.hakjuoh.protege_mcp.plugins.OsgiBridgeInvoker;
import io.github.hakjuoh.protege_mcp.plugins.PluginBridgeContext;
import io.github.hakjuoh.protege_mcp.plugins.PluginBridgeRegistry;
import io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService;
import io.github.hakjuoh.protege_mcp.plugins.SwrlTabPluginBridge;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

class SwrlEnhancementsAndPluginBridgeTest {

    private static final String NS = "http://example.org/swrl-ext#";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void dataRangeAtomAndRuleTextRoundTripAndChangeSetUpdate() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/swrl-ext"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "Person"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "Adult"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "Senior"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLDataProperty(IRI.create(NS + "hasAge"))));
        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ont);

        // 1. Add structured rule with data_range atom and verify list_rules round-trip
        CallToolResult addedDr = RuleTools.addRule(mm, Map.of(
                "body", List.of(
                        Map.of("type", "class", "predicate", NS + "Person", "arg1", "?x"),
                        Map.of("type", "data_property", "predicate", NS + "hasAge", "arg1", "?x", "arg2", "?a"),
                        Map.of("type", "data_range", "range", "xsd:integer[>= 18]", "arg1", "?a")),
                "head", List.of(
                        Map.of("type", "class", "predicate", NS + "Adult", "arg1", "?x")),
                "strict", true));
        assertFalse(Boolean.TRUE.equals(addedDr.isError()));
        JsonNode drNode = parse(addedDr);
        assertTrue(drNode.get("added").asBoolean());
        assertEquals(1, ont.getAxioms(AxiomType.SWRL_RULE).size());
        SWRLRule stored = ont.getAxioms(AxiomType.SWRL_RULE).iterator().next();
        assertTrue(stored.getBody().stream().anyMatch(SWRLDataRangeAtom.class::isInstance));

        // Verify ruleJson emits type="data_range" (not "unknown") and can remove by structured round-trip
        Map<String, Object> serialized = RuleTools.ruleJson(mm, stored, 0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bodyMaps = (List<Map<String, Object>>) serialized.get("body");
        assertTrue(bodyMaps.stream().anyMatch(m -> "data_range".equals(m.get("type"))));

        // 2. Add rule via SWRL text syntax
        CallToolResult addedText = RuleTools.addRule(mm, Map.of(
                "rule", "<" + NS + "Person>(?p) ^ <" + NS + "hasAge>(?p, ?age) ^ "
                        + "swrlb:greaterThanOrEqual(?age, 65) -> <" + NS + "Senior>(?p)",
                "annotations", List.of(Map.of("property", "rdfs:label", "value", "senior-rule")),
                "strict", true));
        assertFalse(Boolean.TRUE.equals(addedText.isError()));
        assertEquals(2, ont.getAxioms(AxiomType.SWRL_RULE).size());

        // 3. Remove text rule via text syntax
        CallToolResult removedText = RuleTools.removeRule(mm, Map.of(
                "rule", "<" + NS + "Person>(?p) ^ <" + NS + "hasAge>(?p, ?age) ^ "
                        + "swrlb:greaterThanOrEqual(?age, 65) -> <" + NS + "Senior>(?p)",
                "annotations", List.of(Map.of("property", "rdfs:label", "value", "senior-rule"))));
        assertFalse(Boolean.TRUE.equals(removedText.isError()));
        assertEquals(1, parse(removedText).get("removed").asInt());
        assertEquals(1, ont.getAxioms(AxiomType.SWRL_RULE).size());

        // 4. Atomic ChangeSet planning (remove old data_range rule + add updated rule via Axioms.build)
        OWLAxiom builtViaAxioms = Axioms.build(mm, Map.of(
                "axiom_type", "swrl_rule",
                "rule", "<" + NS + "Person>(?x) ^ <" + NS + "hasAge>(?x, ?a) ^ "
                        + "xsd:integer[>= 21](?a) -> <" + NS + "Adult>(?x)"), true);
        assertTrue(builtViaAxioms instanceof SWRLRule);
        ChangePlanner.Plan plan = ChangePlanner.plan(mm, List.of(
                Map.of("op", "remove",
                        "axiom_type", "swrl_rule",
                        "body", serialized.get("body"),
                        "head", serialized.get("head")),
                Map.of("op", "add",
                        "axiom_type", "swrl_rule",
                        "rule", "<" + NS + "Person>(?x) ^ <" + NS + "hasAge>(?x, ?a) ^ "
                                + "xsd:integer[>= 21](?a) -> <" + NS + "Adult>(?x)")),
                true);
        assertTrue(plan.errors().isEmpty(), () -> "Unexpected plan errors: " + plan.errors());
        assertEquals(2, plan.changes().size());
    }

    @Test
    void pluginDiscoverySupportsExtensibleBridgesAndGracefulUnavailableStates() throws Exception {
        // Custom second bridge proving the SPI is not coupled to SWRLTab
        ExternalPluginBridge customBridge = new ExternalPluginBridge() {
            @Override public String id() { return "cellfie"; }
            @Override public String displayName() { return "Cellfie Bridge"; }
            @Override public String description() { return "Example custom plugin bridge."; }
            @Override public List<String> capabilities() { return List.of("spreadsheet:transform"); }
            @Override public List<String> mcpTools() { return List.of(); }
            @Override public boolean matches(Bundle bundle) {
                return bundle.getSymbolicName() != null && bundle.getSymbolicName().contains("cellfie");
            }
            @Override public BridgeProbeResult probe(PluginBridgeContext context) {
                return new BridgeProbeResult(id(), displayName(), description(),
                        BridgeAvailability.AVAILABLE, capabilities(), mcpTools(),
                        context.bundle().getSymbolicName(), context.bundle().getVersion().toString(),
                        OsgiBridgeInvoker.bundleStateName(context.bundle().getState()),
                        "Cellfie bundle active.");
            }
        };

        // Case A: Outside OSGi (BundleContext == null)
        PluginBridgeRegistry registry = PluginBridgeRegistry.of(List.of(new SwrlTabPluginBridge(), customBridge));
        PluginDiscoveryService noOsgi = new PluginDiscoveryService(() -> null, registry, new OsgiBridgeInvoker());
        JsonNode noOsgiJson = parse(PluginBridgeTools.listPlugins(noOsgi, false, null));
        assertFalse(noOsgiJson.get("osgi_available").asBoolean());
        assertEquals(2, noOsgiJson.get("bridge_count").asInt());
        assertEquals("osgi_unavailable", noOsgiJson.get("bridges").get(0).get("status").asText());

        // Case B: OSGi active with Cellfie installed, SWRLTab NOT installed, plus a system bundle
        Bundle felixSystem = fakeBundle(0L, "org.apache.felix.framework", "Apache Felix", "7.0.5",
                Bundle.ACTIVE, null);
        Bundle cellfieBundle = fakeBundle(12L, "org.protege.editor.owl.cellfie", "Cellfie", "2.1.0",
                Bundle.ACTIVE, null);
        PluginDiscoveryService.PluginEnvironment stubEnv = new PluginDiscoveryService.PluginEnvironment(
                "https://protege.example.org/plugins.repository",
                "/opt/protege/plugins",
                "/home/tester/.Protege/plugins");
        PluginDiscoveryService withoutSwrlTab = new PluginDiscoveryService(
                () -> fakeBundleContext(felixSystem, cellfieBundle), registry, new OsgiBridgeInvoker(),
                osgi -> osgi ? stubEnv : PluginDiscoveryService.PluginEnvironment.EMPTY);

        JsonNode filteredPlugins = parse(PluginBridgeTools.listPlugins(withoutSwrlTab, false, null));
        assertTrue(filteredPlugins.get("osgi_available").asBoolean());
        assertEquals(1, filteredPlugins.get("plugin_count").asInt());
        assertEquals("org.protege.editor.owl.cellfie",
                filteredPlugins.get("plugins").get(0).get("symbolic_name").asText());
        assertEquals("not_installed", filteredPlugins.get("bridges").get(0).get("status").asText());
        assertEquals("available", filteredPlugins.get("bridges").get(1).get("status").asText());

        JsonNode withSystem = parse(PluginBridgeTools.listPlugins(withoutSwrlTab, true, "swrltab"));
        assertEquals(2, withSystem.get("plugin_count").asInt());
        assertEquals(1, withSystem.get("bridge_count").asInt());

        // run_swrl_rules & run_sqwrl_query degrade gracefully when SWRLTab is absent
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/no-swrltab"));
        ToolContext ctx = new ToolContext(HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont)),
                new McpServerController(HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont))));
        ctx.setPluginDiscovery(withoutSwrlTab);

        JsonNode swrlUnavailable = parse(PluginBridgeTools.runSwrlRules(ctx, null, true, false, 50, 5_000));
        assertFalse(swrlUnavailable.get("bridge_available").asBoolean());
        assertFalse(swrlUnavailable.get("executed").asBoolean());
        assertEquals("not_installed", swrlUnavailable.get("bridge").get("status").asText());
        assertEquals("SWRLTab Plugin (swrltab-plugin)",
                swrlUnavailable.get("bridge").get("target_plugin").asText());
        assertEquals("https://protege.example.org/plugins.repository",
                swrlUnavailable.get("bridge").get("plugin_registry_url").asText());
        assertEquals("/opt/protege/plugins",
                swrlUnavailable.get("bridge").get("plugins_directory").asText());
        assertEquals("/home/tester/.Protege/plugins",
                swrlUnavailable.get("bridge").get("user_plugins_directory").asText());
        String swrlMsg = swrlUnavailable.get("message").asText();
        assertTrue(swrlMsg.contains("SWRLTab Plugin (swrltab-plugin)"), swrlMsg);
        assertTrue(swrlMsg.contains("SWRL rule execution"), swrlMsg);
        assertTrue(swrlMsg.contains("https://protege.example.org/plugins.repository"), swrlMsg);
        assertTrue(swrlMsg.contains("/opt/protege/plugins"), swrlMsg);
        assertFalse(swrlMsg.contains("Target plugin bundle"), swrlMsg);
        assertFalse(swrlMsg.contains("github.com/protegeproject/swrltab-plugin"), swrlMsg);

        JsonNode sqwrlUnavailable = parse(PluginBridgeTools.runSqwrlQuery(
                ctx, "q1", "Person(?p) -> sqwrl:select(?p)", true, 50, 5_000));
        assertFalse(sqwrlUnavailable.get("bridge_available").asBoolean());
        assertFalse(sqwrlUnavailable.get("executed").asBoolean());
        assertEquals("not_installed", sqwrlUnavailable.get("bridge").get("status").asText());
        assertTrue(sqwrlUnavailable.get("message").asText().contains("SWRLTab Plugin (swrltab-plugin)"));
    }

    @Test
    void swrlTabBridgeExecutesPreviewApplyAndSqwrlOverIsolatedSnapshot() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/bridge-exec"));
        var person = df.getOWLClass(IRI.create(NS + "Person"));
        var adult = df.getOWLClass(IRI.create(NS + "Adult"));
        var alice = df.getOWLNamedIndividual(IRI.create(NS + "alice"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(adult));
        om.addAxiom(ont, df.getOWLClassAssertionAxiom(person, alice));

        // Fake OSGi swrltab bundle exposing a stub SWRLAPIFactory loaded via Bundle.loadClass
        Bundle swrlTabBundle = fakeBundle(42L, "edu.stanford.swrl.swrltab-plugin", "SWRLTab Plugin",
                "2.1.4", Bundle.ACTIVE, name -> {
                    if ("org.swrlapi.factory.SWRLAPIFactory".equals(name)) {
                        return StubSwrlApiFactory.class;
                    }
                    throw new ClassNotFoundException(name);
                });
        PluginDiscoveryService discovery = new PluginDiscoveryService(
                () -> fakeBundleContext(swrlTabBundle),
                PluginBridgeRegistry.withDefaults(),
                new OsgiBridgeInvoker());

        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ctx.setPluginDiscovery(discovery);

        // 1. list_plugins reports swrltab available
        StubSwrlApiFactory.SWRL_RUNS.set(0);
        JsonNode listed = parse(PluginBridgeTools.listPlugins(discovery, false, null));
        assertEquals("available", listed.get("bridges").get(0).get("status").asText());
        assertEquals("2.1.4", listed.get("bridges").get(0).get("bundle_version").asText());
        assertEquals("SWRLTab Plugin (swrltab-plugin)",
                listed.get("bridges").get(0).get("target_plugin").asText());

        // 2. run_swrl_rules preview (apply=false) does NOT mutate active ontology
        JsonNode preview = parse(PluginBridgeTools.runSwrlRules(ctx, null, true, false, 50, 5_000));
        assertTrue(preview.get("bridge_available").asBoolean());
        assertTrue(preview.get("executed").asBoolean());
        assertTrue(preview.get("preview_only").asBoolean());
        assertFalse(preview.get("applied").asBoolean());
        assertEquals(2, preview.get("total_inferred_count").asInt());
        assertEquals(1, preview.get("new_inferred_count").asInt());
        assertEquals(1, preview.get("already_asserted_count").asInt());
        assertEquals("StubDrools", preview.get("bridge").get("engine_name").asText());
        assertEquals(1, StubSwrlApiFactory.SWRL_RUNS.get());
        assertFalse(ont.containsAxiom(df.getOWLClassAssertionAxiom(adult, alice)),
                "preview must never mutate active ontology");

        // 2b. Repeated preview on unchanged ontology hits revision-keyed cache (no second engine run)
        JsonNode previewCached = parse(PluginBridgeTools.runSwrlRules(ctx, null, true, false, 100, 5_000));
        assertEquals(2, previewCached.get("total_inferred_count").asInt());
        assertEquals(1, StubSwrlApiFactory.SWRL_RUNS.get(),
                "unchanged ontology preview should hit revision-keyed SWRL cache");

        // 3. run_swrl_rules apply=true right after preview reuses cached outcome and commits only new axiom
        JsonNode applied = parse(PluginBridgeTools.runSwrlRules(ctx, null, true, true, 50, 5_000));
        assertTrue(applied.get("applied").asBoolean());
        assertEquals(1, applied.get("applied_count").asInt());
        assertEquals(1, StubSwrlApiFactory.SWRL_RUNS.get(),
                "apply=true on unchanged ontology should reuse preview outcome before mutating");
        assertTrue(ont.containsAxiom(df.getOWLClassAssertionAxiom(adult, alice)),
                "apply=true must commit newly inferred axiom to active ontology");

        // 3b. Preview AFTER apply=true sees mutated revision -> cache miss -> runs engine again
        JsonNode postApplyPreview = parse(PluginBridgeTools.runSwrlRules(ctx, null, true, false, 50, 5_000));
        assertEquals(0, postApplyPreview.get("new_inferred_count").asInt());
        assertEquals(2, postApplyPreview.get("already_asserted_count").asInt());
        assertEquals(2, StubSwrlApiFactory.SWRL_RUNS.get(),
                "mutating ontology must invalidate revision-keyed SWRL cache");

        // 3c. warmUp is idempotent (runs at most once per bridge instance)
        SwrlTabPluginBridge bridgeInstance = discovery.registry().findByType(SwrlTabPluginBridge.class).orElseThrow();
        PluginBridgeContext warmCtx = new PluginBridgeContext(true, swrlTabBundle, discovery.invoker());
        int beforeWarm = StubSwrlApiFactory.SWRL_RUNS.get();
        bridgeInstance.warmUp(warmCtx);
        bridgeInstance.warmUp(warmCtx);
        assertEquals(beforeWarm + 1, StubSwrlApiFactory.SWRL_RUNS.get(),
                "warmUp must execute engine at most once");

        // 4. run_sqwrl_query executes ad-hoc SQWRL query and extracts typed entity & literal cells
        JsonNode sqwrl = parse(PluginBridgeTools.runSqwrlQuery(
                ctx, "adults", "Person(?p) -> sqwrl:select(?p, 30)", true, 50, 5_000));
        assertTrue(sqwrl.get("bridge_available").asBoolean());
        assertTrue(sqwrl.get("executed").asBoolean());
        assertEquals("adults", sqwrl.get("query_name").asText());
        assertEquals(2, sqwrl.get("columns").size());
        assertEquals(1, sqwrl.get("row_count").asInt());
        JsonNode cells = sqwrl.get("rows").get(0).get("cells");
        assertEquals("entity", cells.get(0).get("kind").asText());
        assertEquals(NS + "alice", cells.get(0).get("iri").asText());
        assertEquals("literal", cells.get(1).get("kind").asText());
        assertEquals("30", cells.get(1).get("value").asText());
        assertNotNull(sqwrl.get("bridge").get("api_calls"));
    }

    // ---- Stub SWRLAPI reflection targets for unit testing ----

    public static final class StubSwrlApiFactory {
        static final java.util.concurrent.atomic.AtomicInteger SWRL_RUNS =
                new java.util.concurrent.atomic.AtomicInteger();

        public static StubSwrlRuleEngine createSWRLRuleEngine(OWLOntology ontology) {
            return new StubSwrlRuleEngine(ontology);
        }

        public static StubSqwrlQueryEngine createSQWRLQueryEngine(OWLOntology ontology) {
            return new StubSqwrlQueryEngine(ontology);
        }
    }

    public static final class StubSwrlRuleEngine {
        private final OWLOntology snapshot;
        private Set<OWLAxiom> inferred = Set.of();

        StubSwrlRuleEngine(OWLOntology snapshot) {
            this.snapshot = snapshot;
        }

        public String getRuleEngineName() {
            return "StubDrools";
        }

        public void importAssertedOWLAxioms() {
            // no-op in stub
        }

        public void run() {
            StubSwrlApiFactory.SWRL_RUNS.incrementAndGet();
            OWLDataFactory df = snapshot.getOWLOntologyManager().getOWLDataFactory();
            var person = df.getOWLClass(IRI.create(NS + "Person"));
            var adult = df.getOWLClass(IRI.create(NS + "Adult"));
            var alice = df.getOWLNamedIndividual(IRI.create(NS + "alice"));
            inferred = Set.of(
                    df.getOWLClassAssertionAxiom(person, alice),
                    df.getOWLClassAssertionAxiom(adult, alice));
        }

        public Set<OWLAxiom> getInferredOWLAxioms() {
            return inferred;
        }
    }

    public static final class StubSqwrlQueryEngine {
        private final OWLOntology snapshot;

        StubSqwrlQueryEngine(OWLOntology snapshot) {
            this.snapshot = snapshot;
        }

        public String getRuleEngineName() {
            return "StubDrools";
        }

        public StubSqwrlResult runSQWRLQuery(String queryName) {
            return runSQWRLQuery(queryName, "");
        }

        public StubSqwrlResult runSQWRLQuery(String queryName, String queryText) {
            OWLDataFactory df = snapshot.getOWLOntologyManager().getOWLDataFactory();
            return new StubSqwrlResult(
                    List.of("?p", "?age"),
                    List.of(List.of(
                            new StubEntityCell(IRI.create(NS + "alice"), "alice"),
                            new StubLiteralCell(df.getOWLLiteral(30)))));
        }
    }

    public static final class StubSqwrlResult {
        private final List<String> columns;
        private final List<List<Object>> rows;
        private int cursor = -1;

        StubSqwrlResult(List<String> columns, List<List<Object>> rows) {
            this.columns = columns;
            this.rows = rows;
        }

        public List<String> getColumnNames() {
            return columns;
        }

        public int getNumberOfRows() {
            return rows.size();
        }

        public boolean next() {
            cursor++;
            return cursor < rows.size();
        }

        public Object getValue(int columnIndex) {
            return rows.get(cursor).get(columnIndex);
        }
    }

    public static final class StubEntityCell {
        private final IRI iri;
        private final String shortName;

        StubEntityCell(IRI iri, String shortName) {
            this.iri = iri;
            this.shortName = shortName;
        }

        public boolean isEntityResult() { return true; }
        public boolean isLiteralResult() { return false; }
        public StubEntityCell asEntityResult() { return this; }
        public IRI getIRI() { return iri; }
        public String getShortName() { return shortName; }
    }

    public static final class StubLiteralCell {
        private final OWLLiteral literal;

        StubLiteralCell(OWLLiteral literal) {
            this.literal = literal;
        }

        public boolean isEntityResult() { return false; }
        public boolean isLiteralResult() { return true; }
        public StubLiteralCell asLiteralResult() { return this; }
        public OWLLiteral getOWLLiteral() { return literal; }
    }

    @FunctionalInterface
    private interface ClassLookup {
        Class<?> load(String name) throws ClassNotFoundException;
    }

    private static Bundle fakeBundle(long id, String symbolicName, String name, String version,
            int state, ClassLookup lookup) {
        Dictionary<String, String> headers = new Hashtable<>();
        headers.put(Constants.BUNDLE_NAME, name);
        headers.put(Constants.BUNDLE_VENDOR, "Test Vendor");
        return (Bundle) Proxy.newProxyInstance(
                Bundle.class.getClassLoader(),
                new Class<?>[] { Bundle.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getBundleId" -> id;
                    case "getSymbolicName" -> symbolicName;
                    case "getVersion" -> Version.parseVersion(version);
                    case "getState" -> state;
                    case "getHeaders" -> headers;
                    case "loadClass" -> {
                        if (lookup != null) {
                            yield lookup.load((String) args[0]);
                        }
                        throw new ClassNotFoundException(String.valueOf(args[0]));
                    }
                    case "getEntry" -> null;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> Long.hashCode(id);
                    case "toString" -> symbolicName + ":" + version;
                    default -> null;
                });
    }

    private static BundleContext fakeBundleContext(Bundle... bundles) {
        return (BundleContext) Proxy.newProxyInstance(
                BundleContext.class.getClassLoader(),
                new Class<?>[] { BundleContext.class },
                (proxy, method, args) -> "getBundles".equals(method.getName()) ? bundles : null);
    }

    private static JsonNode parse(CallToolResult result) throws Exception {
        TextContent content = (TextContent) result.content().get(0);
        return JSON.readTree(content.text());
    }
}
