package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.DesignPatternService;
import io.github.hakjuoh.protege_mcp.core.owl.DesignPatternService.CompiledPattern;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Live Protégé adapter for {@code instantiate_design_pattern}. */
final class DesignPatternTools {

    static final ChangeSetRecipe PATTERN_RECIPE = (mm, replay) -> {
        List<Map<String, Object>> operations = Tools.objList(replay, "operations");
        boolean strict = Tools.optBool(replay, "strict", false);
        String defaultOnt = Tools.optString(replay, "ontology");
        return ChangePlanner.plan(mm, operations, strict, defaultOnt);
    };

    private DesignPatternTools() {
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("instantiate_design_pattern", (ex, req) -> execute(ctx, ex, req));
    }

    private static CallToolResult execute(ToolContext ctx, McpSyncServerExchange exchange,
            CallToolRequest request) {
        Map<String, Object> args = Tools.args(request);
        String rawAction = Tools.optString(args, "action");
        String action = rawAction == null || rawAction.isBlank()
                ? "preview" : rawAction.trim().toLowerCase(Locale.ROOT);
        if (!"preview".equals(action) && !"extract".equals(action)) {
            throw new ToolArgException("action must be 'preview' or 'extract' (got '" + action + "').");
        }

        if ("extract".equals(action)) {
            return extract(ctx, args);
        }
        return preview(ctx, exchange, args);
    }

    /** The ontology a pattern is compiled against: the named target when given, else the active one. */
    static OWLOntology compileOntology(org.protege.editor.owl.model.OWLModelManager mm, String targetRef) {
        if (targetRef == null || targetRef.isBlank()) {
            return mm.getActiveOntology();
        }
        OWLOntology target = OntologyDocumentTools.findLoadedOntology(mm, targetRef.trim());
        if (target == null) {
            throw new ToolArgException("Target ontology not loaded: '" + targetRef + "'.");
        }
        return target;
    }

    private static CallToolResult extract(ToolContext ctx, Map<String, Object> args) {
        List<String> seedRefs = Tools.stringList(args, "seed_entities");
        if (seedRefs.isEmpty()) {
            throw new ToolArgException("action='extract' requires 'seed_entities'.");
        }
        int depth = Tools.optInt(args, "depth", 1);
        return ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            List<OWLEntity> seeds = new ArrayList<>();
            for (String ref : seedRefs) {
                OWLEntity found = EntityResolver.findEntity(mm, ref, false);
                if (found == null) {
                    throw new ToolArgException("Seed entity not found: '" + ref + "'.");
                }
                seeds.add(found);
            }
            Map<String, Object> extracted = DesignPatternService.extractPattern(active, seeds, depth);
            return Tools.json()
                    .put("action", "extract")
                    .put("extracted_pattern", extracted)
                    .result();
        });
    }

    @SuppressWarnings("unchecked")
    private static CallToolResult preview(ToolContext ctx, McpSyncServerExchange exchange,
            Map<String, Object> args) {
        Object rawPattern = args.get("pattern");
        String patternPathArg = Tools.optString(args, "pattern_path");
        if ((rawPattern == null) == (patternPathArg == null || patternPathArg.isBlank())) {
            throw new ToolArgException("Provide exactly one of 'pattern' or 'pattern_path'.");
        }

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(
                ctx, exchange, Tools.optString(args, "policy_path"));

        final Map<String, Object> pattern;
        if (patternPathArg != null && !patternPathArg.isBlank()) {
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
            Path root = requireProjectRoot(rules.policy());
            Path sourcePath = resolveConfinedFile(root, patternPathArg);
            try {
                SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                        root, sourcePath, DesignPatternService.MAX_PATTERN_BYTES);
                pattern = DesignPatternService.parsePatternBytes(captured.bytes(), patternPathArg);
            } catch (IOException e) {
                throw new ToolArgException("pattern_io_error",
                        "Failed to read pattern file: " + e.getMessage(), false);
            }
        } else if (rawPattern instanceof Map<?, ?> map) {
            pattern = (Map<String, Object>) map;
        } else {
            throw new ToolArgException("'pattern' must be an object.");
        }

        Map<String, String> bindings = new LinkedHashMap<>();
        if (args.get("bindings") instanceof Map<?, ?> rawBindings) {
            for (Map.Entry<?, ?> e : rawBindings.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() != null) {
                    bindings.put(k, String.valueOf(e.getValue()));
                }
            }
        }
        String targetOntology = Tools.optString(args, "ontology");
        boolean strict = Tools.optBool(args, "strict", false);

        CompiledPattern compiled = ctx.access().compute(mm -> {
            // Reuse, similarity and the default namespace must come from the ontology the axioms are
            // written into, not the active one (a slot already present in the target was minted twice).
            OWLOntology compileAgainst = compileOntology(mm, targetOntology);
            Map<String, String> prefixMap = collectPrefixes(mm, rules.policy());
            return DesignPatternService.compile(compileAgainst, pattern, bindings, prefixMap, targetOntology);
        });

        Map<String, Object> replayArguments = new LinkedHashMap<>();
        replayArguments.put("pattern_id", compiled.patternId());
        replayArguments.put("pattern_digest", compiled.patternDigest());
        replayArguments.put("operations", compiled.operations());
        replayArguments.put("strict", strict);
        if (targetOntology != null && !targetOntology.isBlank()) {
            replayArguments.put("ontology", targetOntology);
        }

        Map<String, Object> previewArguments = new LinkedHashMap<>(args);
        previewArguments.put("operations", compiled.operations());
        previewArguments = rules.authorizedPolicyArguments(previewArguments);

        Map<String, Object> extraFields = new LinkedHashMap<>();
        extraFields.put("action", "preview");
        extraFields.put("pattern_id", compiled.patternId());
        extraFields.put("pattern_digest", compiled.patternDigest());
        extraFields.put("reused_entities", compiled.reusedEntities());
        extraFields.put("minted_entities", compiled.mintedEntities());
        extraFields.put("existing_similar_entities", compiled.existingSimilarEntities());
        extraFields.put("review_required", compiled.reviewRequired());

        return ChangeSetTools.previewPrepared(
                ctx,
                previewArguments,
                mm -> ChangePlanner.plan(mm, compiled.operations(), strict, targetOntology),
                PATTERN_RECIPE,
                replayArguments,
                null,
                extraFields,
                rules);
    }

    private static Map<String, String> collectPrefixes(OWLModelManager mm, ProjectPolicy policy) {
        Map<String, String> prefixMap = new LinkedHashMap<>();
        OWLOntology ont = mm.getActiveOntology();
        if (ont != null) {
            prefixMap.putAll(SparqlTools.prefixMap(mm, ont));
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
                    "Parameter 'pattern_path' requires a loaded, valid project policy.", false);
        }
        try {
            return policy.projectRoot().toRealPath();
        } catch (IOException e) {
            throw new ToolArgException("invalid_project_policy",
                    "Could not resolve project root: " + e.getMessage(), false);
        }
    }

    private static Path resolveConfinedFile(Path root, String configured) {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("symlink_forbidden",
                    "pattern_path cannot be a symbolic link: " + configured, false);
        }
        try {
            if (!Files.exists(candidate)) {
                throw new ToolArgException("file_not_found",
                        "Pattern file does not exist: " + configured, false);
            }
            Path real = candidate.toRealPath();
            if (!real.startsWith(root) || !Files.isRegularFile(real)) {
                throw new ToolArgException("project_containment_violation",
                        "pattern_path must stay inside project_root: " + configured, false);
            }
            return real;
        } catch (IOException e) {
            throw new ToolArgException("io_error",
                    "Failed to resolve pattern_path: " + e.getMessage(), false);
        }
    }
}
