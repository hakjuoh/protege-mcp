package io.github.hakjuoh.protege_mcp.plugins;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.osgi.framework.Bundle;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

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

    private final AtomicBoolean warmedUp = new AtomicBoolean();

    /** Structured result of one isolated SWRL rule engine execution. */
    public record SwrlExecutionOutcome(
            String engineName,
            Set<OWLAxiom> inferredAxioms,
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
        return List.of("swrl:execute", "swrl:builtins", "sqwrl:query");
    }

    @Override
    public List<String> mcpTools() {
        return List.of("run_swrl_rules", "run_sqwrl_query");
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
     * Execute all SWRL rules in {@code snapshot} via the target bundle's SWRLAPI rule engine.
     * Mirrors SWRLTab's {@code OWL+SWRL->Drools} + {@code Run Drools} phases without exporting
     * back to the live ontology.
     */
    public SwrlExecutionOutcome executeSwrlRules(PluginBridgeContext context, OWLOntology snapshot,
            long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> apiCalls = new ArrayList<>();
        Class<?> factoryClass;
        try {
            factoryClass = context.loadClass(FACTORY_CLASS);
        } catch (ClassNotFoundException e) {
            throw new OsgiBridgeInvoker.BridgeInvocationException(
                    "Cannot load " + FACTORY_CLASS + " from swrltab bundle.", e, false);
        }

        return context.invoker().callWithClassLoader(factoryClass.getClassLoader(), timeoutMs, () -> {
            Method createEngine = factoryClass.getMethod("createSWRLRuleEngine", OWLOntology.class);
            apiCalls.add(FACTORY_CLASS + ".createSWRLRuleEngine(OWLOntology)");
            Object engine = createEngine.invoke(null, snapshot);
            String engineName = readEngineName(engine, apiCalls);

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

            Method getInferred = requireMethod(engine.getClass(), "getInferredOWLAxioms");
            apiCalls.add(getInferred.getDeclaringClass().getSimpleName() + ".getInferredOWLAxioms()");
            Object rawAxioms = getInferred.invoke(engine);
            Set<OWLAxiom> inferred = new LinkedHashSet<>();
            if (rawAxioms instanceof Collection<?> col) {
                for (Object item : col) {
                    if (item instanceof OWLAxiom ax) {
                        inferred.add(ax);
                    }
                }
            }
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new SwrlExecutionOutcome(engineName, Collections.unmodifiableSet(inferred),
                    List.copyOf(apiCalls), elapsedMs);
        });
    }

    /**
     * Execute either a named SQWRL query already present in {@code snapshot} or an ad-hoc SQWRL
     * query string via the target bundle's {@code SQWRLQueryEngine}.
     */
    public SqwrlExecutionOutcome executeSqwrlQuery(PluginBridgeContext context, OWLOntology snapshot,
            String queryName, String queryText, int limit, long timeoutMs) {
        long startNanos = System.nanoTime();
        List<String> apiCalls = new ArrayList<>();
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
            Method createEngine = factoryClass.getMethod("createSQWRLQueryEngine", OWLOntology.class);
            apiCalls.add(FACTORY_CLASS + ".createSQWRLQueryEngine(OWLOntology)");
            Object engine = createEngine.invoke(null, snapshot);
            String engineName = readEngineName(engine, apiCalls);

            Object result;
            if (queryText != null && !queryText.isBlank()) {
                Method runWithText = findMethod(engine.getClass(), "runSQWRLQuery",
                        String.class, String.class);
                if (runWithText != null) {
                    apiCalls.add(runWithText.getDeclaringClass().getSimpleName() + ".runSQWRLQuery(String, String)");
                    result = runWithText.invoke(engine, effectiveName, queryText);
                } else {
                    Method createQuery = requireMethod(engine.getClass(), "createSQWRLQuery",
                            String.class, String.class);
                    apiCalls.add(createQuery.getDeclaringClass().getSimpleName() + ".createSQWRLQuery(String, String)");
                    createQuery.invoke(engine, effectiveName, queryText);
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
