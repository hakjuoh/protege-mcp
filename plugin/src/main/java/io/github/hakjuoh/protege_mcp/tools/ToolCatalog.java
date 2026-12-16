package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.server.SessionToolProfileRegistry;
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
            PreviewTools::register,
            ChangeSetTools::register,
            CurationTools::register,
            RefactorTools::register,
            OntologyMetadataTools::register,
            OntologyDocumentTools::register,
            ModuleTools::register,
            RuleTools::register,
            ImportTools::register,
            BridgeTools::register,
            ImportLockTools::register,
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
            VerifyOntologyTools::register,
            ShaclTools::register,
            ProjectPolicyTools::register,
            MappingTools::register,
            TemplateTools::register,
            ExternalTermTools::register,
            QcSuiteTools::register,
            JobTools::register,
            ReleaseTools::register,
            AuditTools::register,
            GroundingSignalTools::register,
            AskUserChoiceTools::register,
            UiFocusTools::register,
            CoverageAuditTools::register,
            TestSuiteAuthoringTools::register,
            DesignPatternTools::register);

    /** Build the full tool catalog (delegates to {@link ToolProfile#FULL}). */
    public static List<SyncToolSpecification> buildAll(ToolContext ctx) {
        return buildAll(ctx, ToolProfile.FULL);
    }

    /** Build the registered tool specifications filtered by {@code profile}. */
    public static List<SyncToolSpecification> buildAll(ToolContext ctx, ToolProfile profile) {
        return buildAll(ctx, profile, null);
    }

    /**
     * Build registered tool specifications filtered by server {@code profile} and bound to a
     * per-session profile registry for runtime enforcement.
     */
    public static List<SyncToolSpecification> buildAll(ToolContext ctx, ToolProfile profile,
            SessionToolProfileRegistry sessionProfiles) {
        ToolRegistry registry = new ToolRegistry(ctx == null ? null : ctx.audit(),
                ctx == null ? null : ctx.executions(), sessionProfiles);
        for (ToolProvider provider : PROVIDERS) {
            provider.register(registry, ctx);
        }
        return registry.buildComplete(profile);
    }
}
