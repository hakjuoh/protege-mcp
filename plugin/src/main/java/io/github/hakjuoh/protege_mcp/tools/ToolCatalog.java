package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;
import java.util.function.Function;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;

/**
 * Aggregates every {@code @McpTool}-annotated tool provider the server exposes.
 *
 * <p>Each provider class is declared once in {@link #PROVIDERS}: {@link #annotatedClasses()} feeds
 * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} and {@link #buildAll(ToolContext)}
 * instantiates and registers the same list in declaration order.
 */
public final class ToolCatalog {

    record Entry(Class<?> type, Function<ToolContext, Object> factory) {
    }

    private static Entry entry(Class<?> type, Function<ToolContext, Object> factory) {
        return new Entry(type, factory);
    }

    private ToolCatalog() {
    }

    /**
     * Every tool provider, in registration order — the single source of truth for both
     * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} metadata scanning and
     * {@link #buildAll(ToolContext)} handler registration.
     */
    static final List<Entry> PROVIDERS = List.of(
            entry(ReadTools.class, ReadTools::new),
            entry(ContextTools.class, ContextTools::new),
            entry(RevisionTools.class, RevisionTools::new),
            entry(WriteTools.class, WriteTools::new),
            entry(ChangeSetTools.class, ChangeSetTools::new),
            entry(CurationTools.class, CurationTools::new),
            entry(RefactorTools.class, RefactorTools::new),
            entry(OntologyMetadataTools.class, OntologyMetadataTools::new),
            entry(OntologyDocumentTools.class, OntologyDocumentTools::new),
            entry(ModuleTools.class, ModuleTools::new),
            entry(RuleTools.class, RuleTools::new),
            entry(ImportTools.class, ImportTools::new),
            entry(BridgeTools.class, BridgeTools::new),
            entry(CatalogTools.class, CatalogTools::new),
            entry(DiffTools.class, DiffTools::new),
            entry(ImpactTools.class, ImpactTools::new),
            entry(ReasonerCapabilityTools.class, ReasonerCapabilityTools::new),
            entry(MaterializationTools.class, MaterializationTools::new),
            entry(ReasonerLifecycleTools.class, ReasonerLifecycleTools::new),
            entry(ReasonerQueryTools.class, ReasonerQueryTools::new),
            entry(ReasonerExplanationTools.class, ReasonerExplanationTools::new),
            entry(SparqlTools.class, SparqlTools::new),
            entry(SparqlAuthoringTools.class, SparqlAuthoringTools::new),
            entry(ValidationTools.class, ValidationTools::new),
            entry(GovernanceTools.class, GovernanceTools::new),
            entry(CompetencyQuestionTools.class, CompetencyQuestionTools::new),
            entry(ShaclTools.class, ShaclTools::new),
            entry(ProjectPolicyTools.class, ProjectPolicyTools::new),
            entry(MappingTools.class, MappingTools::new),
            entry(TemplateTools.class, TemplateTools::new),
            entry(ExternalTermTools.class, ExternalTermTools::new),
            entry(JobTools.class, JobTools::new),
            entry(ReleaseTools.class, ReleaseTools::new),
            entry(CrateTools.class, CrateTools::new),
            entry(AuditTools.class, AuditTools::new),
            entry(AskUserChoiceTools.class, AskUserChoiceTools::new),
            entry(UiContextTools.class, UiContextTools::new),
            entry(PluginBridgeTools.class, PluginBridgeTools::new),
            entry(CoverageAuditTools.class, CoverageAuditTools::new),
            entry(TestSuiteAuthoringTools.class, TestSuiteAuthoringTools::new));

    /** Tool provider classes scanned for {@code @McpTool} declarations, in registration order. */
    public static List<Class<?>> annotatedClasses() {
        return PROVIDERS.stream().<Class<?>>map(Entry::type).toList();
    }

    /** Build the full registered tool catalog. */
    public static List<SyncToolSpecification> buildAll(ToolContext ctx) {
        ToolRegistry registry = new ToolRegistry(ctx == null ? null : ctx.audit(),
                ctx == null ? null : ctx.executions());
        for (Entry entry : PROVIDERS) {
            registry.registerAnnotated(entry.factory().apply(ctx));
        }
        return registry.buildComplete();
    }
}
