package io.github.hakjuoh.protege_mcp.core.headless;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;

/**
 * Registry of OWLAPI reasoner factories available in headless CLI and stdio MCP runtimes.
 *
 * <p>Resolves reasoner references with the same {@link ReasonerNames} rule used by live Protégé
 * ({@code set_reasoner}, policy {@code reasoning.reasoner}, and {@code semantic_diff}).</p>
 */
public final class HeadlessReasonerRegistry {

    public static final String HERMIT_CLASS = "org.semanticweb.HermiT.ReasonerFactory";
    public static final String ELK_CLASS = "org.semanticweb.elk.owlapi.ElkReasonerFactory";
    public static final String STRUCTURAL_CLASS = StructuralReasonerFactory.class.getName();

    public record Entry(String id, String name, OWLReasonerFactory factory) {
        public Entry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(factory, "factory");
        }

        public ReasonerNames.Candidate candidate() {
            return new ReasonerNames.Candidate(name, id);
        }
    }

    private final List<Entry> entries;

    private HeadlessReasonerRegistry(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    /** Discover all bundled headless reasoners on the classpath in deterministic order. */
    public static HeadlessReasonerRegistry defaultRegistry() {
        List<Entry> found = new ArrayList<>();
        tryLoad(HERMIT_CLASS, "HermiT").ifPresent(found::add);
        tryLoad(ELK_CLASS, "ELK").ifPresent(found::add);
        found.add(new Entry(STRUCTURAL_CLASS, "Structural Reasoner", new StructuralReasonerFactory()));
        return new HeadlessReasonerRegistry(found);
    }

    /**
     * Build a registry containing {@code primary} plus any bundled default reasoners whose factory
     * class is not already represented by {@code primary}.
     */
    public static HeadlessReasonerRegistry withPrimary(OWLReasonerFactory primary) {
        Objects.requireNonNull(primary, "primary");
        Map<String, Entry> byId = new LinkedHashMap<>();
        Entry primaryEntry = entryFor(primary);
        byId.put(primaryEntry.id(), primaryEntry);
        for (Entry bundled : defaultRegistry().entries()) {
            byId.putIfAbsent(bundled.id(), bundled);
        }
        return new HeadlessReasonerRegistry(new ArrayList<>(byId.values()));
    }

    public static Entry entryFor(OWLReasonerFactory factory) {
        Objects.requireNonNull(factory, "factory");
        String id = factory.getClass().getName();
        return new Entry(id, displayName(factory), factory);
    }

    public List<Entry> entries() {
        return entries;
    }

    public List<String> installedNames() {
        return entries.stream().map(Entry::name).toList();
    }

    public List<String> availableLabels() {
        return entries.stream().map(e -> e.name() + " [" + e.id() + "]").toList();
    }

    public Entry defaultEntry() {
        if (entries.isEmpty()) {
            throw new IllegalStateException("No headless reasoners are available on the classpath.");
        }
        return entries.get(0);
    }

    public Entry entryForFactory(OWLReasonerFactory factory) {
        if (factory == null) {
            return defaultEntry();
        }
        String id = factory.getClass().getName();
        for (Entry entry : entries) {
            if (entry.id().equals(id)) {
                return entry;
            }
        }
        return entryFor(factory);
    }

    /** Resolve one reasoner reference by display name or factory class id. */
    public Entry resolve(String requested) {
        if (requested == null || requested.isBlank()) {
            throw new IllegalArgumentException("Reasoner reference must not be blank.");
        }
        List<ReasonerNames.Candidate> candidates = entries.stream().map(Entry::candidate).toList();
        ReasonerNames.Resolution resolution = ReasonerNames.resolve(requested, candidates);
        if (resolution.ambiguous()) {
            throw new IllegalArgumentException("Reasoner reference '" + requested
                    + "' matches more than one available headless reasoner ("
                    + String.join(", ", resolution.candidateLabels())
                    + "). Use an exact display name or factory id.");
        }
        if (!resolution.unique()) {
            throw new IllegalArgumentException("No headless reasoner matches '" + requested
                    + "'. Available: " + String.join(", ", availableLabels()) + ".");
        }
        String matchedId = resolution.match().id();
        for (Entry entry : entries) {
            if (entry.id().equals(matchedId)) {
                return entry;
            }
        }
        throw new IllegalStateException("Resolved reasoner id not found in registry: " + matchedId);
    }

    /**
     * Resolve the startup reasoner for headless CLI commands.
     *
     * <p>Precedence: explicit {@code cliReasoner} option (always fails closed if unknown), then
     * {@code reasoning.reasoner} from {@code policy} when it matches a bundled headless reasoner,
     * then the registry default (HermiT when bundled). When {@code policy} names an unbundled
     * reasoner (e.g. Pellet) and {@code cliReasoner} is absent, the default factory is returned so
     * downstream QC/release gates report the structured policy mismatch rather than a CLI usage
     * error.</p>
     */
    public Entry resolveForStartup(String cliReasoner, ProjectPolicy policy) {
        if (cliReasoner != null && !cliReasoner.isBlank()) {
            return resolve(cliReasoner);
        }
        String policyReasoner = policyReasonerName(policy);
        if (policyReasoner != null) {
            try {
                return resolve(policyReasoner);
            } catch (IllegalArgumentException unbundled) {
                return defaultEntry();
            }
        }
        return defaultEntry();
    }

    public static String policyReasonerName(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || policy.effective() == null) {
            return null;
        }
        Object reasoningObj = policy.effective().get("reasoning");
        if (!(reasoningObj instanceof Map<?, ?> reasoning)) {
            return null;
        }
        Object raw = reasoning.get("reasoner");
        if (raw instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return null;
    }

    public static String displayName(OWLReasonerFactory factory) {
        Objects.requireNonNull(factory, "factory");
        String className = factory.getClass().getName();
        if (className.startsWith("org.semanticweb.HermiT.")) {
            return "HermiT";
        }
        if (className.startsWith("org.semanticweb.elk.")) {
            return "ELK";
        }
        if (STRUCTURAL_CLASS.equals(className)) {
            return "Structural Reasoner";
        }
        String name;
        try {
            name = factory.getReasonerName();
        } catch (RuntimeException ignored) {
            name = null;
        }
        return (name == null || name.isBlank()) ? className : name;
    }

    private static java.util.Optional<Entry> tryLoad(String className, String displayName) {
        try {
            Class<?> cls = Class.forName(className, true,
                    HeadlessReasonerRegistry.class.getClassLoader());
            Object instance = cls.getDeclaredConstructor().newInstance();
            if (instance instanceof OWLReasonerFactory factory) {
                return java.util.Optional.of(new Entry(className, displayName, factory));
            }
            return java.util.Optional.empty();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return java.util.Optional.empty();
        }
    }
}
