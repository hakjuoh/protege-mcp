package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;

/** Aggregates every tool specification the server exposes. */
public final class ToolCatalog {

    private ToolCatalog() {
    }

    /**
     * Every tool provider, in registration order - the single source of truth. A provider is declared
     * exactly once here; {@link #buildAll} lets each contribute into one shared {@link ToolRegistry}.
     * Package-private so the aggregation test iterates this same list rather than re-listing the
     * providers (which previously duplicated this order in two places and could silently drift).
     */
    static final List<ToolProvider> PROVIDERS = List.of(
            ReadTools::register,
            ContextTools::register,
            RevisionTools::register,
            WriteTools::register,
            ChangeSetTools::register,
            CurationTools::register,
            RefactorTools::register,
            OntologyMetadataTools::register,
            OntologyDocumentTools::register,
            ModuleTools::register,
            RuleTools::register,
            ImportTools::register,
            BridgeTools::register,
            CatalogTools::register,
            DiffTools::register,
            ImpactTools::register,
            ReasonerCapabilityTools::register,
            MaterializationTools::register,
            ReasonerTools::register,
            SparqlTools::register,
            SparqlAuthoringTools::register,
            ValidationTools::register,
            GovernanceTools::register,
            CompetencyQuestionTools::register,
            ShaclTools::register,
            ProjectPolicyTools::register,
            MappingTools::register,
            TemplateTools::register,
            ExternalTermTools::register,
            JobTools::register,
            ReleaseTools::register,
            CrateTools::register,
            AuditTools::register,
            AskUserChoiceTools::register,
            UiContextTools::register,
            PluginBridgeTools::register,
            CoverageAuditTools::register,
            TestSuiteAuthoringTools::register);

    /** Build the full registered tool catalog. */
    public static List<SyncToolSpecification> buildAll(ToolContext ctx) {
        ToolRegistry registry = new ToolRegistry(ctx == null ? null : ctx.audit(),
                ctx == null ? null : ctx.executions());
        for (ToolProvider provider : PROVIDERS) {
            provider.register(registry, ctx);
        }
        return registry.buildComplete();
    }
}
