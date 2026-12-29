package io.github.hakjuoh.protege_mcp.plugins;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.osgi.framework.Bundle;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLBuiltInAtom;
import org.semanticweb.owlapi.model.SWRLDArgument;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.SWRLVariable;
import org.semanticweb.owlapi.model.parameters.Imports;

import io.github.hakjuoh.protege_mcp.core.owl.SwrlRuleTextParser;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlVocabulary;

/**
 * Optional OSGi bridge to Protégé's {@code swrltab-plugin} ({@code org.swrlapi.*} + Drools engine).
 *
 * <p>Uses {@link Bundle#loadClass(String)} and {@link OsgiBridgeInvoker} to invoke SWRLAPI's
 * {@code SWRLAPIFactory}, {@code SWRLRuleEngine}, and {@code SQWRLQueryEngine} directly from an
 * installed {@code swrltab-plugin} bundle without embedding Drools or SWRLAPI inside
 * {@code protege-mcp}. All executions run over an isolated ontology snapshot so the live Protégé
 * model is never mutated behind {@code OWLModelManager}'s back.
 */
public final class SwrlTabPluginBridge implements ExternalPluginBridge {

    public static final String ID = "swrltab";
    static final String FACTORY_CLASS = "org.swrlapi.factory.SWRLAPIFactory";
    static final String INTERNAL_FACTORY_CLASS = "org.swrlapi.factory.SWRLAPIInternalFactory";
    static final String OWL2RL_TABLE_ENUM = "org.swrlapi.owl2rl.OWL2RLNames$OWL2RLRuleTable";
    static final String OWL2RL_RULE_ENUM = "org.swrlapi.owl2rl.OWL2RLNames$OWL2RLRule";

    private final AtomicBoolean warmedUp = new AtomicBoolean();
    private volatile List<BuiltInEntry> cachedBuiltIns;
    private volatile Owl2RlCatalogOutcome cachedOwl2Rl;

    /** Configuration for SWRLAPI's {@code OWL2RLEngine} rule selection on isolated snapshots. */
    public record Owl2RlConfig(String mode, List<String> tables, List<String> rules) {
        public static final Owl2RlConfig DEFAULT = new Owl2RlConfig("default", List.of(), List.of());

        public Owl2RlConfig {
            mode = (mode == null || mode.isBlank()) ? "default" : mode.trim().toLowerCase(Locale.ROOT);
            tables = tables == null ? List.of() : List.copyOf(tables);
            rules = rules == null ? List.of() : List.copyOf(rules);
        }

        public boolean isDefault() {
            return "default".equals(mode) && tables.isEmpty() && rules.isEmpty();
        }
    }

    /** Status of a single OWL 2 RL rule within a W3C OWL 2 RL rule table. */
    public record Owl2RlRuleEntry(String name, String status, boolean enabled) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("status", status);
            m.put("enabled", enabled);
            return m;
        }
    }

    /** One W3C OWL 2 RL rule table (RuleTable4..RuleTable9) and its rules. */
    public record Owl2RlTableEntry(String table, List<Owl2RlRuleEntry> rules) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", table);
            m.put("rules", rules.stream().map(Owl2RlRuleEntry::toMap).toList());
            return m;
        }
    }

    /** Full catalog of SWRLAPI's OWL 2 RL tables and rules. */
    public record Owl2RlCatalogOutcome(
            int totalRules,
            int enabledCount,
            int switchableCount,
            int permanentlyOnCount,
            int unsupportedCount,
            List<Owl2RlTableEntry> tables,
            List<String> apiCalls) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("total_rules", totalRules);
            m.put("enabled_count", enabledCount);
            m.put("switchable_count", switchableCount);
            m.put("permanently_on_count", permanentlyOnCount);
            m.put("unsupported_count", unsupportedCount);
            m.put("tables", tables.stream().map(Owl2RlTableEntry::toMap).toList());
            return m;
        }
    }

    /** Metadata for one SQWRL query discovered in an ontology via {@code SQWRLQueryEngine}. */
    public record SqwrlQueryInfo(String name, boolean active, String comment, boolean hasCollections) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("active", active);
            m.put("comment", comment == null ? "" : comment);
            m.put("has_collections", hasCollections);
            return m;
        }
    }

    /** One built-in registered in the installed SWRLAPI built-in library manager. */
    public record BuiltInEntry(String prefixedName, String iri, String prefix) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("prefixed_name", prefixedName);
            m.put("iri", iri);
            m.put("prefix", prefix);
            return m;
        }
    }

    /** Structured result of querying the installed SWRLAPI built-in catalog. */
    public record BuiltInCatalogOutcome(
            int totalCount,
            int filteredCount,
            boolean truncated,
            Map<String, Integer> prefixCounts,
            List<BuiltInEntry> builtIns,
            List<String> apiCalls,
            long elapsedMs) {
    }

    /** Structured result of dry-run evaluating draft SWRL rules over an isolated snapshot. */
    public record DraftEvaluationOutcome(
            boolean valid,
            String engineName,
            Set<OWLAxiom> totalInferredAxioms,
            Set<OWLAxiom> draftDeltaAxioms,
            Set<OWLAxiom> injectedAxioms,
            int importedRuleCount,
            int owl2RlEnabledRuleCount,
            int owl2RlTotalRuleCount,
            String error,
            List<String> apiCalls,
            long elapsedMs) {
    }

    /** Structured result of one isolated SWRL rule engine execution. */
    public record SwrlExecutionOutcome(
            String engineName,
            Set<OWLAxiom> inferredAxioms,
            Set<OWLAxiom> injectedAxioms,
            int importedRuleCount,
            int assertedAxiomCount,
            int owl2RlEnabledRuleCount,
            int owl2RlTotalRuleCount,
            List<String> apiCalls,
            long elapsedMs) {
    }

    /** Structured cell value extracted from a {@code SQWRLResult} row. */
    public record SqwrlCell(
            String column,
            String kind,
            String value,
            String iri,
            String datatype,
            String lang) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("column", column);
            m.put("kind", kind);
            m.put("value", value == null ? "" : value);
            if (iri != null) m.put("iri", iri);
            if (datatype != null) m.put("datatype", datatype);
            if (lang != null) m.put("lang", lang);
            return m;
        }
    }

    /** Structured result of one isolated SQWRL query execution. */
    public record SqwrlExecutionOutcome(
            String engineName,
            String queryName,
            List<String> columns,
            int totalRows,
            List<List<SqwrlCell>> rows,
            boolean truncated,
            List<String> apiCalls,
            long elapsedMs) {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "SWRLTab Plugin Bridge";
    }

    @Override
    public String targetPluginName() {
        return "SWRLTab Plugin (swrltab-plugin)";
    }

    @Override
    public String expectedBundleSymbolicName() {
        return "swrltab-plugin";
    }

    @Override
    public String description() {
        return "Delegates SWRL rule execution (including swrlb: built-ins) and SQWRL queries to "
                + "Protégé's installed swrltab-plugin (SWRLAPI + Drools) over isolated snapshots.";
    }

    @Override
    public String requiredFor() {
        return "SWRL rule execution (including swrlb: built-ins) and SQWRL queries";
    }

    @Override
    public void warmUp(PluginBridgeContext context) {
        if (!warmedUp.compareAndSet(false, true)) {
            return;
        }
        try {
            OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
            OWLOntology empty = manager.createOntology(IRI.create("urn:protege-mcp:swrl-warmup"));
            executeSwrlRules(context, empty, 90_000L);
        } catch (Exception ignored) {
            // Best-effort warm-up: allow a retry on the next real call if initialization failed.
            warmedUp.set(false);
        }
    }

    @Override
    public List<String> capabilities() {
        return List.of("swrl:execute", "swrl:builtins", "swrl:builtins_catalog",
                "swrl:draft_evaluate", "swrl:parser", "swrl:owl2rl",
                "swrl:external_builtins", "sqwrl:query");
    }

    @Override
    public List<String> mcpTools() {
        return List.of("run_swrl_rules", "run_sqwrl_query", "list_swrl_builtins");
    }

    @Override
    public boolean matches(Bundle bundle) {
        if (bundle == null) {
            return false;
        }
        String symbolic = bundle.getSymbolicName();
        if (symbolic != null) {
            String lower = symbolic.toLowerCase(Locale.ROOT);
            if (lower.contains("protege-mcp") || lower.contains("protege_mcp")) {
                return false;
            }
            if (lower.contains("swrltab") || lower.contains("swrlapi")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public BridgeProbeResult probe(PluginBridgeContext context) {
        Bundle bundle = context.bundle();
        String symbolic = bundle.getSymbolicName();
        String version = bundle.getVersion() == null ? "" : bundle.getVersion().toString();
        String state = OsgiBridgeInvoker.bundleStateName(bundle.getState());
        try {
            Class<?> factory = context.loadClass(FACTORY_CLASS);
            Method createSwrl = factory.getMethod("createSWRLRuleEngine", OWLOntology.class);
            Method createSqwrl = factory.getMethod("createSQWRLQueryEngine", OWLOntology.class);
            Class<?> swrlEngineType = createSwrl.getReturnType();
            Class<?> sqwrlEngineType = createSqwrl.getReturnType();
            boolean hasSeparatedRun = hasMethod(swrlEngineType, "importAssertedOWLAxioms")
                    && hasMethod(swrlEngineType, "run")
                    && hasMethod(swrlEngineType, "getInferredOWLAxioms");
            boolean hasInfer = hasMethod(swrlEngineType, "infer")
                    && hasMethod(swrlEngineType, "getInferredOWLAxioms");
            if (!hasSeparatedRun && !hasInfer) {
                return new BridgeProbeResult(
                        id(), displayName(), description(), BridgeAvailability.INCOMPATIBLE,
                        capabilities(), mcpTools(), symbolic, version, state,
                        "Loaded SWRLAPIFactory, but SWRLRuleEngine lacks expected inference/axiom retrieval methods.");
            }
            boolean hasSqwrlRun = hasMethod(sqwrlEngineType, "runSQWRLQuery", String.class);
            String detail = "SWRLAPIFactory verified (SWRLRuleEngine="
                    + swrlEngineType.getSimpleName()
                    + (hasSeparatedRun ? " [importAssertedOWLAxioms+run+getInferredOWLAxioms]" : " [infer+getInferredOWLAxioms]")
                    + ", SQWRLQueryEngine=" + sqwrlEngineType.getSimpleName()
                    + (hasSqwrlRun ? " [ready]" : " [limited]") + ").";
            return new BridgeProbeResult(
                    id(), displayName(), description(), BridgeAvailability.AVAILABLE,
                    capabilities(), mcpTools(), symbolic, version, state, detail);
        } catch (ClassNotFoundException e) {
            return new BridgeProbeResult(
                    id(), displayName(), description(), BridgeAvailability.INCOMPATIBLE,
                    capabilities(), mcpTools(), symbolic, version, state,
                    "Matched bundle does not provide " + FACTORY_CLASS + ": " + e.getMessage());
        } catch (NoSuchMethodException | LinkageError e) {
            return new BridgeProbeResult(
                    id(), displayName(), description(), BridgeAvailability.INCOMPATIBLE,
                    capabilities(), mcpTools(), symbolic, version, state,
                    "Incompatible SWRLAPI signature in bundle: " + e.getMessage());
        }
    }

    /**
     * Execute all SWRL rules in {@code snapshot} via the target bundle's SWRLAPI rule engine
     * with default OWL 2 RL settings and no external built-in directory.
     */
    public SwrlExecutionOutcome executeSwrlRules(PluginBridgeContext context, OWLOntology snapshot,
            long timeoutMs) {
        return executeSwrlRules(context, snapshot, Owl2RlConfig.DEFAULT, null, timeoutMs);
    }

    /**
     * Execute all SWRL rules in {@code snapshot} via the target bundle's SWRLAPI rule engine.
     * Mirrors SWRLTab's {@code OWL+SWRL->Drools} + {@code Run Drools} phases without exporting
     * back to the live ontology, while honoring OWL 2 RL rule configuration and optional external
     * built-in library loading.
     */
    public SwrlExecutionOutcome executeSwrlRules(PluginBridgeContext context, OWLOntology snapshot,
            Owl2RlConfig owl2RlConfig, Path externalBuiltInsDir, long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> apiCalls = new ArrayList<>();
        Owl2RlConfig effectiveOwl2Rl = owl2RlConfig == null ? Owl2RlConfig.DEFAULT : owl2RlConfig;
        validateExternalBuiltInsDir(externalBuiltInsDir);
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }

        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            ensureBuiltInEntityDeclarations(snapshot);
            Method createEngine = factoryClass.getMethod("createSWRLRuleEngine", OWLOntology.class);
            apiCalls.add(FACTORY_CLASS + ".createSWRLRuleEngine(OWLOntology)");
            Object engine = createEngine.invoke(null, snapshot);
            String engineName = readEngineName(engine, apiCalls);

            loadExternalBuiltInsIfProvided(engine, externalBuiltInsDir, apiCalls);
            int[] owl2RlCounts = applyOwl2RlConfig(context, engine, effectiveOwl2Rl, apiCalls);

            Method importMethod = findMethod(engine.getClass(), "importAssertedOWLAxioms");
            Method runMethod = findMethod(engine.getClass(), "run");
            if (importMethod != null && runMethod != null) {
                apiCalls.add(importMethod.getDeclaringClass().getSimpleName() + ".importAssertedOWLAxioms()");
                importMethod.invoke(engine);
                apiCalls.add(runMethod.getDeclaringClass().getSimpleName() + ".run()");
                runMethod.invoke(engine);
            } else {
                Method inferMethod = requireMethod(engine.getClass(), "infer");
                apiCalls.add(inferMethod.getDeclaringClass().getSimpleName() + ".infer()");
                inferMethod.invoke(engine);
            }

            Set<OWLAxiom> inferred = readAxiomSet(engine, "getInferredOWLAxioms", true, apiCalls);
            Set<OWLAxiom> injected = readAxiomSet(engine, "getInjectedOWLAxioms", false, apiCalls);
            int importedRules = readIntMetric(engine, "getNumberOfImportedSWRLRules", -1);
            int assertedAxioms = readIntMetric(engine, "getNumberOfAssertedOWLAxioms", -1);
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new SwrlExecutionOutcome(
                    engineName,
                    Collections.unmodifiableSet(inferred),
                    Collections.unmodifiableSet(injected),
                    importedRules,
                    assertedAxioms,
                    owl2RlCounts[0],
                    owl2RlCounts[1],
                    List.copyOf(apiCalls),
                    elapsedMs);
        });
    }

    /**
     * Execute either a named SQWRL query already present in {@code snapshot} or an ad-hoc SQWRL
     * query string via the target bundle's {@code SQWRLQueryEngine}.
     */
    public SqwrlExecutionOutcome executeSqwrlQuery(PluginBridgeContext context, OWLOntology snapshot,
            String queryName, String queryText, int limit, long timeoutMs) {
        return executeSqwrlQuery(context, snapshot, queryName, queryText, limit,
                Owl2RlConfig.DEFAULT, null, timeoutMs);
    }

    /**
     * Execute a named or ad-hoc SQWRL query with explicit OWL 2 RL configuration and optional
     * external built-in libraries.
     */
    public SqwrlExecutionOutcome executeSqwrlQuery(PluginBridgeContext context, OWLOntology snapshot,
            String queryName, String queryText, int limit, Owl2RlConfig owl2RlConfig,
            Path externalBuiltInsDir, long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> apiCalls = new ArrayList<>();
        Owl2RlConfig effectiveOwl2Rl = owl2RlConfig == null ? Owl2RlConfig.DEFAULT : owl2RlConfig;
        validateExternalBuiltInsDir(externalBuiltInsDir);
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }

        String effectiveName = (queryName == null || queryName.isBlank())
                ? "protege_mcp_adhoc_sqwrl"
                : queryName.trim();

        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            ensureBuiltInEntityDeclarations(snapshot);
            Method createEngine = factoryClass.getMethod("createSQWRLQueryEngine", OWLOntology.class);
            apiCalls.add(FACTORY_CLASS + ".createSQWRLQueryEngine(OWLOntology)");
            Object engine = createEngine.invoke(null, snapshot);
            String engineName = readEngineName(engine, apiCalls);

            loadExternalBuiltInsIfProvided(engine, externalBuiltInsDir, apiCalls);
            applyOwl2RlConfig(context, engine, effectiveOwl2Rl, apiCalls);

            String normalizedQuery = SwrlRuleTextParser.normalizeSqwrlRingForSwrlApi(queryText);
            Object result;
            if (normalizedQuery != null && !normalizedQuery.isBlank()) {
                Method runWithText = findMethod(engine.getClass(), "runSQWRLQuery",
                        String.class, String.class);
                if (runWithText != null) {
                    apiCalls.add(runWithText.getDeclaringClass().getSimpleName() + ".runSQWRLQuery(String, String)");
                    result = runWithText.invoke(engine, effectiveName, normalizedQuery);
                } else {
                    Method createQuery = requireMethod(engine.getClass(), "createSQWRLQuery",
                            String.class, String.class);
                    apiCalls.add(createQuery.getDeclaringClass().getSimpleName() + ".createSQWRLQuery(String, String)");
                    createQuery.invoke(engine, effectiveName, normalizedQuery);
                    Method runNamed = requireMethod(engine.getClass(), "runSQWRLQuery", String.class);
                    apiCalls.add(runNamed.getDeclaringClass().getSimpleName() + ".runSQWRLQuery(String)");
                    result = runNamed.invoke(engine, effectiveName);
                }
            } else {
                Method runNamed = requireMethod(engine.getClass(), "runSQWRLQuery", String.class);
                apiCalls.add(runNamed.getDeclaringClass().getSimpleName() + ".runSQWRLQuery(String)");
                result = runNamed.invoke(engine, effectiveName);
            }

            List<String> columns = extractColumns(result, apiCalls);
            int totalRows = extractRowCount(result, apiCalls);
            List<List<SqwrlCell>> rows = extractRows(result, columns, limit, apiCalls);
            boolean truncated = totalRows > rows.size();
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new SqwrlExecutionOutcome(engineName, effectiveName, columns, totalRows, rows,
                    truncated, List.copyOf(apiCalls), elapsedMs);
        });
    }

    /**
     * List all SWRL/SQWRL built-ins registered in the installed {@code swrltab-plugin}'s
     * {@code SWRLBuiltInLibraryManager}.
     */
    public BuiltInCatalogOutcome listBuiltIns(PluginBridgeContext context, String prefixFilter,
            String queryFilter, int limit, long timeoutMs) {
        return listBuiltIns(context, prefixFilter, queryFilter, limit, null, timeoutMs);
    }

    /**
     * List all SWRL/SQWRL built-ins registered in the installed {@code swrltab-plugin}'s
     * {@code SWRLBuiltInLibraryManager}, optionally loading additional built-in libraries from
     * {@code externalBuiltInsDir}.
     */
    public BuiltInCatalogOutcome listBuiltIns(PluginBridgeContext context, String prefixFilter,
            String queryFilter, int limit, Path externalBuiltInsDir, long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> apiCalls = new ArrayList<>();
        validateExternalBuiltInsDir(externalBuiltInsDir);
        List<BuiltInEntry> all;
        if (externalBuiltInsDir == null && this.cachedBuiltIns != null) {
            all = this.cachedBuiltIns;
            apiCalls.add("SWRLBuiltInLibraryManager.getSWRLBuiltInIRIs() [cached]");
        } else {
            all = loadBuiltInsFromBundle(context, externalBuiltInsDir, timeoutMs, apiCalls);
            if (externalBuiltInsDir == null) {
                this.cachedBuiltIns = all;
            }
        }

        Map<String, Integer> prefixCounts = new TreeMap<>();
        for (BuiltInEntry entry : all) {
            prefixCounts.merge(entry.prefix(), 1, Integer::sum);
        }

        String normPrefix = prefixFilter == null || prefixFilter.isBlank()
                ? null
                : prefixFilter.trim().toLowerCase(Locale.ROOT).replace(":", "");
        String normQuery = queryFilter == null || queryFilter.isBlank()
                ? null
                : queryFilter.trim().toLowerCase(Locale.ROOT);

        List<BuiltInEntry> filtered = new ArrayList<>();
        for (BuiltInEntry entry : all) {
            if (normPrefix != null && !entry.prefix().equalsIgnoreCase(normPrefix)) {
                continue;
            }
            if (normQuery != null
                    && !entry.prefixedName().toLowerCase(Locale.ROOT).contains(normQuery)
                    && !entry.iri().toLowerCase(Locale.ROOT).contains(normQuery)) {
                continue;
            }
            filtered.add(entry);
        }
        int bounded = Math.max(1, Math.min(1000, limit));
        boolean truncated = filtered.size() > bounded;
        List<BuiltInEntry> returned = truncated ? List.copyOf(filtered.subList(0, bounded)) : List.copyOf(filtered);
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BuiltInCatalogOutcome(
                all.size(),
                filtered.size(),
                truncated,
                Collections.unmodifiableMap(prefixCounts),
                returned,
                List.copyOf(apiCalls),
                elapsedMs);
    }

    /**
     * Inspect SWRLAPI's {@code OWL2RLEngine} rule tables, rule names, support statuses
     * ({@code Unsupported}, {@code PermanentlyOn}, {@code Switchable}), and default enabled flags.
     */
    public Owl2RlCatalogOutcome inspectOwl2Rl(PluginBridgeContext context, long timeoutMs) {
        Owl2RlCatalogOutcome cached = this.cachedOwl2Rl;
        if (cached != null) {
            return cached;
        }
        List<String> apiCalls = new ArrayList<>();
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }
        Owl2RlCatalogOutcome out = context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            OWLOntologyManager om = OWLManager.createOWLOntologyManager();
            OWLOntology empty = om.createOntology(IRI.create("urn:protege-mcp:owl2rl-inspect"));
            Method createEngine = factoryClass.getMethod("createSWRLRuleEngine", OWLOntology.class);
            apiCalls.add(FACTORY_CLASS + ".createSWRLRuleEngine(OWLOntology)");
            Object engine = createEngine.invoke(null, empty);
            Method getOwl2Rl = findMethod(engine.getClass(), "getOWL2RLEngine");
            if (getOwl2Rl == null) {
                return new Owl2RlCatalogOutcome(0, 0, 0, 0, 0, List.of(), List.copyOf(apiCalls));
            }
            apiCalls.add(getOwl2Rl.getDeclaringClass().getSimpleName() + ".getOWL2RLEngine()");
            Object owl2rl = getOwl2Rl.invoke(engine);
            if (owl2rl == null) {
                return new Owl2RlCatalogOutcome(0, 0, 0, 0, 0, List.of(), List.copyOf(apiCalls));
            }
            Method getRuleTables = requireMethod(owl2rl.getClass(), "getRuleTables");
            Class<?> tableEnum = context.loadClass(OWL2RL_TABLE_ENUM);
            Class<?> ruleEnum = context.loadClass(OWL2RL_RULE_ENUM);
            Method getRulesForTable = requireMethod(owl2rl.getClass(), "getRules", tableEnum);
            Method getRuleStatus = requireMethod(owl2rl.getClass(), "getRuleStatus", ruleEnum);
            Method isRuleEnabled = requireMethod(owl2rl.getClass(), "isRuleEnabled", ruleEnum);
            apiCalls.add("OWL2RLEngine.getRuleTables()/getRules(...)/getRuleStatus(...)/isRuleEnabled(...)");

            int total = 0;
            int enabled = 0;
            int switchable = 0;
            int permanent = 0;
            int unsupported = 0;
            List<Owl2RlTableEntry> tableEntries = new ArrayList<>();
            Object rawTables = getRuleTables.invoke(owl2rl);
            if (rawTables instanceof Collection<?> cols) {
                for (Object table : cols) {
                    List<Owl2RlRuleEntry> ruleEntries = new ArrayList<>();
                    Object rawRules = getRulesForTable.invoke(owl2rl, table);
                    if (rawRules instanceof Collection<?> rcol) {
                        for (Object rule : rcol) {
                            String ruleName = String.valueOf(rule);
                            String status = String.valueOf(getRuleStatus.invoke(owl2rl, rule));
                            boolean isEn = Boolean.TRUE.equals(isRuleEnabled.invoke(owl2rl, rule));
                            ruleEntries.add(new Owl2RlRuleEntry(ruleName, status, isEn));
                            total++;
                            if (isEn) enabled++;
                            if ("Switchable".equalsIgnoreCase(status)) switchable++;
                            else if ("PermanentlyOn".equalsIgnoreCase(status)) permanent++;
                            else if ("Unsupported".equalsIgnoreCase(status)) unsupported++;
                        }
                    }
                    tableEntries.add(new Owl2RlTableEntry(String.valueOf(table), List.copyOf(ruleEntries)));
                }
            }
            return new Owl2RlCatalogOutcome(
                    total, enabled, switchable, permanent, unsupported,
                    List.copyOf(tableEntries), List.copyOf(apiCalls));
        });
        this.cachedOwl2Rl = out;
        return out;
    }

    /**
     * List all named SQWRL queries present in {@code snapshot} using {@code SQWRLQueryEngine.getSQWRLQueries()}.
     */
    public List<SqwrlQueryInfo> listSqwrlQueries(PluginBridgeContext context, OWLOntology snapshot,
            Path externalBuiltInsDir, long timeoutMs) {
        validateExternalBuiltInsDir(externalBuiltInsDir);
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }
        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            Method createEngine = factoryClass.getMethod("createSQWRLQueryEngine", OWLOntology.class);
            Object engine = createEngine.invoke(null, snapshot);
            loadExternalBuiltInsIfProvided(engine, externalBuiltInsDir, new ArrayList<>());
            Method getQueries = findMethod(engine.getClass(), "getSQWRLQueries");
            if (getQueries == null) {
                return List.of();
            }
            Object raw = getQueries.invoke(engine);
            List<SqwrlQueryInfo> out = new ArrayList<>();
            if (raw instanceof Collection<?> col) {
                for (Object q : col) {
                    if (q == null) continue;
                    String qName = String.valueOf(invokeIfPresent(q, "getQueryName"));
                    boolean active = Boolean.TRUE.equals(invokeIfPresent(q, "isActive"));
                    Object c = invokeIfPresent(q, "getComment");
                    String comment = c == null ? "" : String.valueOf(c);
                    boolean hasCol = Boolean.TRUE.equals(invokeIfPresent(q, "hasSQWRLCollections"));
                    out.add(new SqwrlQueryInfo(qName, active, comment, hasCol));
                }
            }
            out.sort(Comparator.comparing(SqwrlQueryInfo::name));
            return List.copyOf(out);
        });
    }

    /**
     * Parse a SWRL rule or SQWRL query (including SQWRL collection {@code °} syntax and
     * built-in entity arguments such as {@code temporal:Minutes}) using SWRLAPI's official
     * {@code SWRLParser} over an isolated ontology snapshot, returning the resulting OWLAPI
     * {@link SWRLRule} axiom without mutating the live ontology.
     */
    public SWRLRule parseRuleWithSwrlApi(PluginBridgeContext context, OWLOntology snapshot,
            String ruleText, String ruleName, String comment, boolean enabled,
            Path externalBuiltInsDir, long timeoutMs) {
        validateExternalBuiltInsDir(externalBuiltInsDir);
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }
        String effectiveName = (ruleName == null || ruleName.isBlank()) ? "R1" : ruleName.trim();
        String effectiveComment = comment == null ? "" : comment;
        String normalizedText = SwrlRuleTextParser.normalizeSqwrlRingForSwrlApi(ruleText);
        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            ensureBuiltInEntityDeclarations(snapshot);
            Method createEngine = factoryClass.getMethod("createSWRLRuleEngine", OWLOntology.class);
            Object engine = createEngine.invoke(null, snapshot);
            loadExternalBuiltInsIfProvided(engine, externalBuiltInsDir, new ArrayList<>());

            Set<SWRLRule> before = new LinkedHashSet<>(snapshot.getAxioms(AxiomType.SWRL_RULE));
            Method createRule = findMethod(engine.getClass(), "createSWRLRule",
                    String.class, String.class, String.class, boolean.class);
            if (createRule != null) {
                createRule.invoke(engine, effectiveName, normalizedText, effectiveComment, enabled);
                for (SWRLRule candidate : snapshot.getAxioms(AxiomType.SWRL_RULE)) {
                    if (!before.contains(candidate)) {
                        return candidate;
                    }
                }
            }
            Method createParser = requireMethod(engine.getClass(), "createSWRLParser");
            Object parser = createParser.invoke(engine);
            Method parseMethod = requireMethod(parser.getClass(), "parseSWRLRule",
                    String.class, boolean.class, String.class, String.class);
            Object opt = parseMethod.invoke(parser, normalizedText, false, effectiveName, effectiveComment);
            if (opt instanceof java.util.Optional<?> o && o.isPresent() && o.get() instanceof SWRLRule rule) {
                return rule;
            }
            throw new IllegalArgumentException("SWRLAPI parser did not produce a SWRLRule for: " + ruleText);
        });
    }

    /**
     * Ensure standard SWRLAPI built-in individual constants (e.g. {@code temporal:Minutes},
     * {@code temporal:Days}) referenced as arguments in built-in atoms are declared as
     * {@code OWLNamedIndividual}s in the isolated execution snapshot so SWRLAPI binds them as
     * named-individual built-in arguments rather than unbound variables even when the ontology
     * does not explicitly import {@code temporal.owl}.
     */
    private static void ensureBuiltInEntityDeclarations(OWLOntology snapshot) {
        if (snapshot == null) {
            return;
        }
        OWLOntologyManager mgr = snapshot.getOWLOntologyManager();
        var df = mgr.getOWLDataFactory();
        for (SWRLRule rule : snapshot.getAxioms(AxiomType.SWRL_RULE, Imports.INCLUDED)) {
            declareTemporalBuiltInConstants(snapshot, mgr, df, rule.getBody());
            declareTemporalBuiltInConstants(snapshot, mgr, df, rule.getHead());
        }
    }

    private static void declareTemporalBuiltInConstants(OWLOntology snapshot,
            OWLOntologyManager mgr, org.semanticweb.owlapi.model.OWLDataFactory df,
            Set<SWRLAtom> atoms) {
        for (SWRLAtom atom : atoms) {
            if (atom instanceof SWRLBuiltInAtom bi) {
                for (SWRLDArgument arg : bi.getArguments()) {
                    if (arg instanceof SWRLVariable v) {
                        IRI iri = v.getIRI();
                        if (iri.toString().startsWith(SwrlVocabulary.TEMPORAL_NS)) {
                            var ind = df.getOWLNamedIndividual(iri);
                            if (!snapshot.isDeclared(ind, Imports.INCLUDED)) {
                                mgr.applyChange(new AddAxiom(snapshot, df.getOWLDeclarationAxiom(ind)));
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Evaluate an isolated ontology snapshot containing candidate/draft SWRL rules against the
     * installed SWRLAPI/Drools engine and compute the pure inference delta relative to
     * {@code baselineInferred}. Engine/built-in validation errors are captured cleanly in the
     * returned outcome instead of throwing.
     */
    public DraftEvaluationOutcome evaluateDraftRules(PluginBridgeContext context,
            OWLOntology snapshotWithDrafts, List<SWRLRule> candidateRules,
            Set<OWLAxiom> baselineInferred, long timeoutMs) {
        return evaluateDraftRules(context, snapshotWithDrafts, candidateRules, baselineInferred,
                Owl2RlConfig.DEFAULT, null, timeoutMs);
    }

    /**
     * Evaluate draft SWRL rules with explicit OWL 2 RL configuration and optional external
     * built-in library directory.
     */
    public DraftEvaluationOutcome evaluateDraftRules(PluginBridgeContext context,
            OWLOntology snapshotWithDrafts, List<SWRLRule> candidateRules,
            Set<OWLAxiom> baselineInferred, Owl2RlConfig owl2RlConfig,
            Path externalBuiltInsDir, long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> unknownBuiltIns = findUnknownBuiltIns(
                context, candidateRules, externalBuiltInsDir, timeoutMs);
        if (!unknownBuiltIns.isEmpty()) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new DraftEvaluationOutcome(
                    false,
                    "SWRLBuiltInLibraryManager",
                    Set.of(),
                    Set.of(),
                    Set.of(),
                    0,
                    0,
                    0,
                    "Unknown SWRL built-in(s) not registered in SWRLTab: "
                            + String.join(", ", unknownBuiltIns)
                            + ". Call list_swrl_builtins to inspect supported built-ins.",
                    List.of("SWRLBuiltInLibraryManager.getSWRLBuiltInIRIs()"),
                    elapsedMs);
        }
        try {
            SwrlExecutionOutcome outcome = executeSwrlRules(
                    context, snapshotWithDrafts, owl2RlConfig, externalBuiltInsDir, timeoutMs);
            Set<OWLAxiom> baseline = baselineInferred == null ? Set.of() : baselineInferred;
            Set<OWLAxiom> delta = new LinkedHashSet<>();
            for (OWLAxiom ax : outcome.inferredAxioms()) {
                if (!baseline.contains(ax)) {
                    delta.add(ax);
                }
            }
            return new DraftEvaluationOutcome(
                    true,
                    outcome.engineName(),
                    outcome.inferredAxioms(),
                    Collections.unmodifiableSet(delta),
                    outcome.injectedAxioms(),
                    outcome.importedRuleCount(),
                    outcome.owl2RlEnabledRuleCount(),
                    outcome.owl2RlTotalRuleCount(),
                    null,
                    outcome.apiCalls(),
                    outcome.elapsedMs());
        } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new DraftEvaluationOutcome(
                    false,
                    null,
                    Set.of(),
                    Set.of(),
                    Set.of(),
                    0,
                    0,
                    0,
                    failure.getMessage(),
                    List.of(FACTORY_CLASS + ".createSWRLRuleEngine(OWLOntology)"),
                    elapsedMs);
        }
    }

    private List<String> findUnknownBuiltIns(PluginBridgeContext context,
            List<SWRLRule> candidateRules, Path externalBuiltInsDir, long timeoutMs) {
        if (candidateRules == null || candidateRules.isEmpty()) {
            return List.of();
        }
        Set<IRI> used = new LinkedHashSet<>();
        for (SWRLRule rule : candidateRules) {
            if (rule == null) continue;
            for (SWRLAtom atom : rule.getBody()) {
                if (atom instanceof SWRLBuiltInAtom bi) {
                    used.add(bi.getPredicate());
                }
            }
            for (SWRLAtom atom : rule.getHead()) {
                if (atom instanceof SWRLBuiltInAtom bi) {
                    used.add(bi.getPredicate());
                }
            }
        }
        if (used.isEmpty()) {
            return List.of();
        }
        try {
            BuiltInCatalogOutcome catalog = listBuiltIns(
                    context, null, null, 1000, externalBuiltInsDir, timeoutMs);
            Set<String> knownIris = new LinkedHashSet<>();
            for (BuiltInEntry entry : catalog.builtIns()) {
                knownIris.add(entry.iri());
            }
            if (knownIris.isEmpty()) {
                return List.of();
            }
            List<String> unknown = new ArrayList<>();
            for (IRI iri : used) {
                if (!knownIris.contains(iri.toString())) {
                    unknown.add(SwrlVocabulary.renderBuiltIn(iri) + " <" + iri + ">");
                }
            }
            return List.copyOf(unknown);
        } catch (RuntimeException ignored) {
            // If built-in enumeration is unavailable in a stub/custom bridge, defer to engine execution.
            return List.of();
        }
    }

    private List<BuiltInEntry> loadBuiltInsFromBundle(PluginBridgeContext context,
            Path externalBuiltInsDir, long timeoutMs, List<String> apiCalls) {
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }
        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            Set<IRI> iris = new LinkedHashSet<>();
            Object libManager = null;
            try {
                Class<?> internalFactory = context.loadClass(INTERNAL_FACTORY_CLASS);
                Method createMgr = findMethod(internalFactory, "createSWRLBuiltInLibraryManager");
                if (createMgr != null) {
                    apiCalls.add(INTERNAL_FACTORY_CLASS + ".createSWRLBuiltInLibraryManager()");
                    libManager = createMgr.invoke(null);
                    loadExternalBuiltInsIfProvided(libManager, externalBuiltInsDir, apiCalls);
                    Method getIris = requireMethod(libManager.getClass(), "getSWRLBuiltInIRIs");
                    apiCalls.add(getIris.getDeclaringClass().getSimpleName() + ".getSWRLBuiltInIRIs()");
                    collectIris(getIris.invoke(libManager), iris);
                }
            } catch (ClassNotFoundException ignored) {
                // Fall back to SWRLRuleEngine.getSWRLBuiltInIRIs() when internal factory is absent (e.g. stubs).
            }
            if (iris.isEmpty()) {
                OWLOntologyManager om = OWLManager.createOWLOntologyManager();
                OWLOntology empty = om.createOntology(IRI.create("urn:protege-mcp:swrl-builtins-probe"));
                Method createEngine = factoryClass.getMethod("createSWRLRuleEngine", OWLOntology.class);
                apiCalls.add(FACTORY_CLASS + ".createSWRLRuleEngine(OWLOntology)");
                Object engine = createEngine.invoke(null, empty);
                loadExternalBuiltInsIfProvided(engine, externalBuiltInsDir, apiCalls);
                Method getIris = requireMethod(engine.getClass(), "getSWRLBuiltInIRIs");
                apiCalls.add(getIris.getDeclaringClass().getSimpleName() + ".getSWRLBuiltInIRIs()");
                collectIris(getIris.invoke(engine), iris);
            }
            Method iriToPrefixed = libManager == null
                    ? null
                    : findMethod(libManager.getClass(), "swrlBuiltInIRI2PrefixedName", IRI.class);
            List<BuiltInEntry> entries = new ArrayList<>(iris.size());
            for (IRI iri : iris) {
                String prefixed = resolvePrefixedName(libManager, iriToPrefixed, iri);
                String prefix = extractPrefix(prefixed, iri);
                entries.add(new BuiltInEntry(prefixed, iri.toString(), prefix));
            }
            entries.sort(Comparator.comparing(BuiltInEntry::prefixedName)
                    .thenComparing(BuiltInEntry::iri));
            return List.copyOf(entries);
        });
    }

    private static void validateExternalBuiltInsDir(Path externalBuiltInsDir) {
        if (externalBuiltInsDir == null) {
            return;
        }
        if (!Files.exists(externalBuiltInsDir) || !Files.isDirectory(externalBuiltInsDir)) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "external_builtins_dir does not exist or is not a directory: " + externalBuiltInsDir,
                    null, false);
        }
    }

    private static void loadExternalBuiltInsIfProvided(Object target, Path externalBuiltInsDir,
            List<String> apiCalls) throws ReflectiveOperationException {
        if (externalBuiltInsDir == null || target == null) {
            return;
        }
        Method loadMethod = findMethod(target.getClass(), "loadExternalSWRLBuiltInLibraries", File.class);
        if (loadMethod == null) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Target SWRLAPI object does not support loadExternalSWRLBuiltInLibraries(File).",
                    null, false);
        }
        apiCalls.add(loadMethod.getDeclaringClass().getSimpleName()
                + ".loadExternalSWRLBuiltInLibraries(" + externalBuiltInsDir.getFileName() + ")");
        loadMethod.invoke(target, externalBuiltInsDir.toFile());
    }

    /**
     * Apply {@code config} to {@code engine.getOWL2RLEngine()} and return {@code [enabledCount, totalCount]}.
     */
    private static int[] applyOwl2RlConfig(PluginBridgeContext context, Object engine,
            Owl2RlConfig config, List<String> apiCalls) throws ReflectiveOperationException {
        Method getOwl2Rl = findMethod(engine.getClass(), "getOWL2RLEngine");
        if (getOwl2Rl == null) {
            if (!config.isDefault()) {
                throw new IllegalArgumentException(
                        "Installed SWRL rule engine does not expose getOWL2RLEngine() for owl2rl_mode='"
                                + config.mode() + "'.");
            }
            return new int[] { -1, -1 };
        }
        Object owl2rl = getOwl2Rl.invoke(engine);
        if (owl2rl == null) {
            return new int[] { -1, -1 };
        }
        switch (config.mode()) {
            case "default" -> {
                // Keep SWRLAPI's default enabled rule set.
            }
            case "all" -> {
                Method enableAll = requireMethod(owl2rl.getClass(), "enableAll");
                apiCalls.add("OWL2RLEngine.enableAll()");
                enableAll.invoke(owl2rl);
            }
            case "none" -> {
                Method disableAll = requireMethod(owl2rl.getClass(), "disableAll");
                apiCalls.add("OWL2RLEngine.disableAll()");
                disableAll.invoke(owl2rl);
            }
            case "tables" -> {
                if (config.tables().isEmpty()) {
                    throw new IllegalArgumentException(
                            "owl2rl_mode='tables' requires at least one entry in 'owl2rl_tables' "
                                    + "(RuleTable4..RuleTable9).");
                }
                Class<?> tableEnum = context.loadClass(OWL2RL_TABLE_ENUM);
                Object arr = Array.newInstance(tableEnum, config.tables().size());
                for (int i = 0; i < config.tables().size(); i++) {
                    Array.set(arr, i, resolveOwl2RlTable(tableEnum, config.tables().get(i)));
                }
                Method disableAll = requireMethod(owl2rl.getClass(), "disableAll");
                Method enableTables = requireMethod(owl2rl.getClass(), "enableTables", arr.getClass());
                apiCalls.add("OWL2RLEngine.disableAll()");
                disableAll.invoke(owl2rl);
                apiCalls.add("OWL2RLEngine.enableTables(" + config.tables() + ")");
                enableTables.invoke(owl2rl, arr);
            }
            case "rules" -> {
                if (config.rules().isEmpty()) {
                    throw new IllegalArgumentException(
                            "owl2rl_mode='rules' requires at least one entry in 'owl2rl_rules' "
                                    + "(e.g. EQ_SYM, PRP_TRP, CAX_SCO).");
                }
                Class<?> ruleEnum = context.loadClass(OWL2RL_RULE_ENUM);
                Object arr = Array.newInstance(ruleEnum, config.rules().size());
                for (int i = 0; i < config.rules().size(); i++) {
                    Array.set(arr, i, resolveOwl2RlRule(ruleEnum, config.rules().get(i)));
                }
                Method disableAll = requireMethod(owl2rl.getClass(), "disableAll");
                Method enableRules = requireMethod(owl2rl.getClass(), "enableRules", arr.getClass());
                apiCalls.add("OWL2RLEngine.disableAll()");
                disableAll.invoke(owl2rl);
                apiCalls.add("OWL2RLEngine.enableRules(" + config.rules() + ")");
                enableRules.invoke(owl2rl, arr);
            }
            default -> throw new IllegalArgumentException(
                    "Invalid owl2rl_mode '" + config.mode()
                            + "'. Expected one of: default, all, none, tables, rules.");
        }
        int enabledCount = -1;
        int totalCount = -1;
        Method getEnabled = findMethod(owl2rl.getClass(), "getEnabledRules");
        if (getEnabled != null && getEnabled.invoke(owl2rl) instanceof Collection<?> col) {
            enabledCount = col.size();
        }
        Method getTotal = findMethod(owl2rl.getClass(), "getNumberOfRules");
        if (getTotal != null && getTotal.invoke(owl2rl) instanceof Number n) {
            totalCount = n.intValue();
        }
        return new int[] { enabledCount, totalCount };
    }

    private static Object resolveOwl2RlTable(Class<?> tableEnum, String raw) {
        String clean = raw == null ? "" : raw.trim();
        String norm = clean.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
        if (norm.startsWith("table") && !norm.startsWith("ruletable")) {
            norm = "rule" + norm;
        }
        Object[] constants = tableEnum.getEnumConstants();
        if (constants != null) {
            for (Object c : constants) {
                String cn = String.valueOf(c).toLowerCase(Locale.ROOT);
                if (cn.equals(norm)) {
                    return c;
                }
            }
        }
        throw new IllegalArgumentException(
                "Unknown OWL 2 RL rule table '" + raw + "'. Valid tables: RuleTable4..RuleTable9.");
    }

    private static Object resolveOwl2RlRule(Class<?> ruleEnum, String raw) {
        String clean = raw == null ? "" : raw.trim();
        String norm = clean.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        Object[] constants = ruleEnum.getEnumConstants();
        if (constants != null) {
            for (Object c : constants) {
                if (String.valueOf(c).equalsIgnoreCase(norm)) {
                    return c;
                }
            }
        }
        throw new IllegalArgumentException(
                "Unknown OWL 2 RL rule '" + raw
                        + "'. Call list_swrl_builtins(include_owl2rl=true) to inspect valid rule names.");
    }

    private static Set<OWLAxiom> readAxiomSet(Object engine, String methodName, boolean required,
            List<String> apiCalls) throws ReflectiveOperationException {
        Method m = required ? requireMethod(engine.getClass(), methodName)
                : findMethod(engine.getClass(), methodName);
        if (m == null) {
            return Set.of();
        }
        apiCalls.add(m.getDeclaringClass().getSimpleName() + "." + methodName + "()");
        Object raw = m.invoke(engine);
        Set<OWLAxiom> out = new LinkedHashSet<>();
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof OWLAxiom ax) {
                    out.add(ax);
                }
            }
        }
        return out;
    }

    private static int readIntMetric(Object engine, String methodName, int fallback) {
        Method m = findMethod(engine.getClass(), methodName);
        if (m == null) {
            return fallback;
        }
        try {
            Object val = m.invoke(engine);
            return val instanceof Number n ? n.intValue() : fallback;
        } catch (ReflectiveOperationException ignored) {
            return fallback;
        }
    }

    private static void collectIris(Object raw, Set<IRI> out) {
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof IRI iri) {
                    out.add(iri);
                }
            }
        }
    }

    private static String resolvePrefixedName(Object libManager, Method iriToPrefixed, IRI iri) {
        if (libManager != null && iriToPrefixed != null) {
            try {
                Object opt = iriToPrefixed.invoke(libManager, iri);
                if (opt instanceof java.util.Optional<?> o && o.isPresent()) {
                    String val = String.valueOf(o.get()).trim();
                    if (!val.isEmpty()) {
                        return val;
                    }
                }
            } catch (ReflectiveOperationException ignored) {
                // Fall back to SwrlVocabulary rendering below.
            }
        }
        return SwrlVocabulary.renderBuiltIn(iri);
    }

    private static String extractPrefix(String prefixed, IRI iri) {
        int colon = prefixed.indexOf(':');
        if (colon > 0) {
            return prefixed.substring(0, colon);
        }
        return SwrlVocabulary.builtInPrefixOf(iri);
    }

    private static String readEngineName(Object engine, List<String> apiCalls) {
        Method m = findMethod(engine.getClass(), "getRuleEngineName");
        if (m == null) {
            return engine.getClass().getSimpleName();
        }
        try {
            apiCalls.add(m.getDeclaringClass().getSimpleName() + ".getRuleEngineName()");
            Object val = m.invoke(engine);
            return val == null ? engine.getClass().getSimpleName() : String.valueOf(val);
        } catch (ReflectiveOperationException ignored) {
            return engine.getClass().getSimpleName();
        }
    }

    private static List<String> extractColumns(Object result, List<String> apiCalls)
            throws ReflectiveOperationException {
        Method getColNames = requireMethod(result.getClass(), "getColumnNames");
        apiCalls.add(getColNames.getDeclaringClass().getSimpleName() + ".getColumnNames()");
        Object raw = getColNames.invoke(result);
        List<String> cols = new ArrayList<>();
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                cols.add(item == null ? "" : String.valueOf(item));
            }
        }
        return List.copyOf(cols);
    }

    private static int extractRowCount(Object result, List<String> apiCalls)
            throws ReflectiveOperationException {
        Method getCount = findMethod(result.getClass(), "getNumberOfRows");
        if (getCount != null) {
            apiCalls.add(getCount.getDeclaringClass().getSimpleName() + ".getNumberOfRows()");
            Object val = getCount.invoke(result);
            if (val instanceof Number n) {
                return n.intValue();
            }
        }
        return 0;
    }

    private static List<List<SqwrlCell>> extractRows(Object result, List<String> columns,
            int limit, List<String> apiCalls) throws ReflectiveOperationException {
        Method nextMethod = requireMethod(result.getClass(), "next");
        Method getValueByIdx = findMethod(result.getClass(), "getValue", int.class);
        Method getValueByName = findMethod(result.getClass(), "getValue", String.class);
        apiCalls.add(nextMethod.getDeclaringClass().getSimpleName() + ".next()/getValue(...)");
        List<List<SqwrlCell>> rows = new ArrayList<>();
        while (rows.size() < limit && Boolean.TRUE.equals(nextMethod.invoke(result))) {
            List<SqwrlCell> cells = new ArrayList<>(columns.size());
            for (int c = 0; c < columns.size(); c++) {
                String colName = columns.get(c);
                Object cellVal = getValueByIdx != null
                        ? getValueByIdx.invoke(result, c)
                        : getValueByName.invoke(result, colName);
                cells.add(convertCell(colName, cellVal));
            }
            rows.add(List.copyOf(cells));
        }
        return List.copyOf(rows);
    }

    private static SqwrlCell convertCell(String colName, Object cellVal)
            throws ReflectiveOperationException {
        if (cellVal == null) {
            return new SqwrlCell(colName, "unknown", "", null, null, null);
        }
        Class<?> cls = cellVal.getClass();
        Method isEntity = findMethod(cls, "isEntity");
        if (isEntity == null) {
            isEntity = findMethod(cls, "isEntityResult");
        }
        if (isEntity != null && Boolean.TRUE.equals(isEntity.invoke(cellVal))) {
            Object entityRes = invokeIfPresent(cellVal, "asEntityResult");
            Object target = entityRes != null ? entityRes : cellVal;
            Object iriObj = invokeIfPresent(target, "getIRI");
            String iri = iriObj instanceof IRI i ? i.toString() : (iriObj == null ? null : String.valueOf(iriObj));
            Object shortObj = invokeIfPresent(target, "getShortName");
            if (shortObj == null) {
                shortObj = invokeIfPresent(target, "getPrefixedName");
            }
            String display = shortObj != null ? String.valueOf(shortObj) : (iri != null ? iri : String.valueOf(target));
            return new SqwrlCell(colName, "entity", display, iri, null, null);
        }
        Method isLiteral = findMethod(cls, "isLiteral");
        if (isLiteral == null) {
            isLiteral = findMethod(cls, "isLiteralResult");
        }
        if (isLiteral != null && Boolean.TRUE.equals(isLiteral.invoke(cellVal))) {
            Object litRes = invokeIfPresent(cellVal, "asLiteralResult");
            Object target = litRes != null ? litRes : cellVal;
            Object owlLitObj = invokeIfPresent(target, "getOWLLiteral");
            if (owlLitObj instanceof OWLLiteral owlLit) {
                String lang = owlLit.hasLang() ? owlLit.getLang() : null;
                String dt = owlLit.hasLang() ? null : owlLit.getDatatype().getIRI().toString();
                return new SqwrlCell(colName, "literal", owlLit.getLiteral(), null, dt, lang);
            }
            Object rawVal = invokeIfPresent(target, "getValue");
            if (rawVal == null) {
                rawVal = invokeIfPresent(target, "getLiteral");
            }
            String valueStr = rawVal == null ? String.valueOf(target) : String.valueOf(rawVal);
            return new SqwrlCell(colName, "literal", valueStr, null, null, null);
        }
        return new SqwrlCell(colName, "unknown", String.valueOf(cellVal), null, null, null);
    }

    private static Object invokeIfPresent(Object target, String methodName)
            throws ReflectiveOperationException {
        Method m = findMethod(target.getClass(), methodName);
        return m == null ? null : m.invoke(target);
    }

    private static boolean hasMethod(Class<?> type, String name, Class<?>... params) {
        return findMethod(type, name, params) != null;
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... params) {
        return OsgiBridgeInvoker.findPublicMethod(type, name, params);
    }

    private static Method requireMethod(Class<?> type, String name, Class<?>... params)
            throws NoSuchMethodException {
        Method m = findMethod(type, name, params);
        if (m == null) {
            throw new NoSuchMethodException(type.getName() + "." + name);
        }
        return m;
    }
}
