package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.qc.ImportGraphAnalysisService;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Read-only inspection of the active ontology's resolved and unresolved import graph. */
public final class ImportTools {

    private final ToolContext ctx;

    ImportTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ImportTools(ctx));
    }

    record InspectImportsInput(
            @JsonProperty("check_framework_conflicts")
            @Param(description = "Detect competing upper-ontology hierarchies, ontology version divergence, inline cross-module re-axiomatization, and cross-namespace label collisions (default false).")
            Boolean checkFrameworkConflicts) {
    }

    record ValidateCatalogInput(
            @Param(description = "Catalog file (default catalog-v001.xml beside active ontology).")
            String path,
            @JsonProperty("compare_imports")
            @Param(description = "Require every active import declaration to have a mapping.")
            Boolean compareImports) {
    }

    @McpTool(
            tool = BuiltInTool.INSPECT_IMPORTS,
            title = "Inspect Imports",
            description = "Inspect the active ontology's direct and transitive import graph "
                    + "without fetching or changing anything. Reports every declaration, the "
                    + "ontology and document it currently resolves to, local/remote source type, "
                    + "missing imports, strongly-connected cycles, loaded version/document "
                    + "conflicts, and optional framework conflict analysis.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public CallToolResult inspectImports(InspectImportsInput input) {
        boolean checkFrameworkConflicts = Boolean.TRUE.equals(input.checkFrameworkConflicts());
        return ctx.access().compute(mm -> inspect(mm, checkFrameworkConflicts));
    }

    @McpTool(
            tool = BuiltInTool.VALIDATE_CATALOG,
            title = "Validate Catalog",
            description = "Parse an OASIS catalog-v001.xml with hardened no-network XML settings "
                    + "and report malformed, duplicate, remote, or missing local URI mappings. "
                    + "Optionally compare catalog names with the active import declarations. "
                    + "Read-only.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    public CallToolResult validateCatalog(ValidateCatalogInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        return ImportCatalogValidator.validateCatalog(
                ctx, Tools.toArgMap(input), DirectAccessPolicy.resolve(ctx, ex));
    }

    static CallToolResult inspect(OWLModelManager mm) {
        return inspect(mm, false);
    }

    static CallToolResult inspect(OWLModelManager mm, boolean checkFrameworkConflicts) {
        ImportReport report = analyze(mm.getActiveOntology());
        if (!checkFrameworkConflicts) {
            return report.result();
        }
        return report.result(ImportGraphAnalysisService.analyzeFrameworkConflicts(
                mm.getActiveOntology()));
    }

    /** Analyze one already-loaded graph. This never installs mappers or attempts document I/O. */
    static ImportReport analyze(OWLOntology root) {
        return new ImportReport(ImportGraphAnalysisService.analyze(root));
    }

    static String sourceType(String documentIri) {
        return ImportGraphAnalysisService.sourceType(documentIri);
    }

    /** Immutable adapter retained for existing plugin callers. */
    static final class ImportReport {
        final Map<String, Object> root;
        final List<Map<String, Object>> ontologies;
        final List<Map<String, Object>> imports;
        final List<Map<String, Object>> resolvedImports;
        final List<Map<String, Object>> missingImports;
        final List<Map<String, Object>> cycles;
        final List<Map<String, Object>> conflicts;
        final Map<String, Object> summary;

        ImportReport(ImportGraphAnalysisService.Report report) {
            this(report.root(), report.ontologies(), report.imports(), report.resolvedImports(),
                    report.missingImports(), report.cycles(), report.conflicts(), report.summary());
        }

        ImportReport(Map<String, Object> root, List<Map<String, Object>> ontologies,
                List<Map<String, Object>> imports, List<Map<String, Object>> resolvedImports,
                List<Map<String, Object>> missingImports, List<Map<String, Object>> cycles,
                List<Map<String, Object>> conflicts, Map<String, Object> summary) {
            this.root = root;
            this.ontologies = ontologies;
            this.imports = imports;
            this.resolvedImports = resolvedImports;
            this.missingImports = missingImports;
            this.cycles = cycles;
            this.conflicts = conflicts;
            this.summary = summary;
        }

        CallToolResult result() {
            return result(null);
        }

        CallToolResult result(Map<String, Object> frameworkConflicts) {
            boolean missingClear = missingImports.isEmpty();
            boolean conflictsClear = conflicts.isEmpty();
            Tools.Json out = Tools.json()
                    .put("root", root)
                    .put("summary", summary)
                    .put("ontologies", ontologies)
                    .put("imports", imports)
                    .put("missing_imports", missingImports)
                    .put("cycles", cycles)
                    .put("conflicts", conflicts)
                    .put("missing_imports_clear", missingClear)
                    .put("conflicts_clear", conflictsClear)
                    .put("import_integrity_ok", missingClear && conflictsClear);
            if (frameworkConflicts != null) {
                out.put("framework_conflicts", frameworkConflicts);
            }
            return out.result();
        }
    }
}
