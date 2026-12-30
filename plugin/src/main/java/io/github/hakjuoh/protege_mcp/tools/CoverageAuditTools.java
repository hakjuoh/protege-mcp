package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.api.CoverageAuditToolApi;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.Options;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.SuiteFixtureInput;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteService;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;

/** Live Protégé adapter for {@code analyze_cq_coverage}. */
final class CoverageAuditTools implements CoverageAuditToolApi {

    private static final ObjectMapper JSON = ContractJson.mapper();

    private final ToolContext ctx;

    CoverageAuditTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    @Override
    public AnalyzeCqCoverageOutput analyzeCqCoverage(AnalyzeCqCoverageInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        boolean includeImports = Boolean.TRUE.equals(input.includeImports());
        String entityType = input.entityType();
        boolean onlyUncovered = Boolean.TRUE.equals(input.onlyUncovered());
        int limit = input.limit() == null ? CoverageAuditService.DEFAULT_LIMIT : input.limit();
        int offset = input.offset() == null ? 0 : input.offset();
        List<String> explicitShaclArgs = input.shaclPaths() == null ? List.of() : input.shaclPaths();
        String policyPath = input.policyPath();

        final Options options;
        try {
            options = new Options(includeImports, entityType, onlyUncovered, limit, offset);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, exchange, policyPath);
        ProjectPolicy policy = rules.policy();
        boolean hasValidPolicy = policy != null && policy.loaded() && policy.valid() && policy.projectRoot() != null;

        Set<Path> shaclPathSet = new LinkedHashSet<>();
        if (!explicitShaclArgs.isEmpty()) {
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
            Path root = requireProjectRoot(policy);
            for (String raw : explicitShaclArgs) {
                shaclPathSet.add(resolveConfinedFile(root, raw, "shacl_paths"));
            }
        }
        List<SuiteFixtureInput> testSuites = new ArrayList<>();
        List<SuiteFixtureInput> conflictSuites = new ArrayList<>();

        if (hasValidPolicy) {
            shaclPathSet.addAll(policy.assets().getOrDefault("shacl", List.of()));
            shaclPathSet.addAll(policy.assets().getOrDefault("test_suite_shacl", List.of()));
            shaclPathSet.addAll(policy.assets().getOrDefault("conflict_shacl", List.of()));

            for (TestSuiteService.SuiteSpec spec : TestSuiteService.resolveSuites(policy, null)) {
                testSuites.add(new SuiteFixtureInput(spec.id(), spec.resolvedDataPaths()));
            }
            for (ConflictSuiteService.SuiteSpec spec : ConflictSuiteService.resolveSuites(policy, null)) {
                List<Path> paths = spec.resolvedPath() == null ? List.of() : List.of(spec.resolvedPath());
                conflictSuites.add(new SuiteFixtureInput(spec.id(), paths));
            }
        }

        record CapturedModel(
                OWLOntology isolatedCopy,
                List<CqInput> cqs,
                Map<String, String> prefixes) {
        }

        CapturedModel captured = ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            List<CqInput> cqInputs = collectCqs(mm, hasValidPolicy ? policy : null);
            Map<String, String> prefixMap = collectPrefixes(mm, policy);
            return new CapturedModel(BridgeTools.isolatedCopy(active), cqInputs, prefixMap);
        });

        Map<String, Object> raw = CoverageAuditService.analyze(
                captured.isolatedCopy(),
                captured.cqs(),
                captured.prefixes(),
                List.copyOf(shaclPathSet),
                testSuites,
                conflictSuites,
                options);
        return JSON.convertValue(raw, AnalyzeCqCoverageOutput.class);
    }

    private static List<CqInput> collectCqs(OWLModelManager mm, ProjectPolicy policy) {
        CqContext cqContext = CqContext.of(mm);
        CompetencyQuestionTools.LoadedCqs loaded =
                CompetencyQuestionTools.loadConfiguredCqs(cqContext, policy, null);
        List<CqInput> list = new ArrayList<>();
        for (CompetencyQuestion cq : loaded.ok) {
            list.add(new CqInput(
                    cq.id,
                    cq.status,
                    cq.text,
                    cq.queryLang,
                    cq.query,
                    cq.relatedEntities == null ? List.of() : List.copyOf(cq.relatedEntities)));
        }
        return list;
    }

    private static Map<String, String> collectPrefixes(OWLModelManager mm, ProjectPolicy policy) {
        Map<String, String> prefixMap = new LinkedHashMap<>();
        OWLOntology ont = mm.getActiveOntology();
        if (ont != null) {
            OWLDocumentFormat format = mm.getOWLOntologyManager().getOntologyFormat(ont);
            if (format instanceof PrefixDocumentFormat pFormat) {
                for (Map.Entry<String, String> e : pFormat.getPrefixName2PrefixMap().entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        prefixMap.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        if (policy != null && policy.effective() != null
                && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(k, v);
                }
            }
        }
        return Collections.unmodifiableMap(prefixMap);
    }

    private static Path requireProjectRoot(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new ToolArgException("invalid_project_policy",
                    "Explicit 'shacl_paths' requires a loaded, valid project policy.", false);
        }
        try {
            return policy.projectRoot().toRealPath();
        } catch (IOException e) {
            throw new ToolArgException("invalid_project_policy",
                    "Could not resolve project root: " + e.getMessage(), false);
        }
    }

    private static Path resolveConfinedFile(Path root, String configured, String fieldName) {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("symlink_forbidden",
                    fieldName + " entry cannot be a symbolic link: " + configured, false);
        }
        try {
            if (!Files.exists(candidate)) {
                throw new ToolArgException("file_not_found",
                        fieldName + " file does not exist: " + configured, false);
            }
            Path real = candidate.toRealPath();
            if (!real.startsWith(root) || !Files.isRegularFile(real)) {
                throw new ToolArgException("project_containment_violation",
                        fieldName + " path must stay inside project_root: " + configured, false);
            }
            return real;
        } catch (IOException e) {
            throw new ToolArgException("io_error",
                    "Failed to resolve " + fieldName + " path: " + e.getMessage(), false);
        }
    }
}
