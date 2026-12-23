package io.github.hakjuoh.protege_mcp.core.headless;

import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.bool;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.failure;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.optText;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.stringList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;
import io.github.hakjuoh.protege_mcp.core.qc.RobotCqFiles;
import io.github.hakjuoh.protege_mcp.core.qc.ValidationAssetLoader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Project-confined competency-question storage, convention resolution, filtering, and coverage
 * helpers backing the headless session workspace.
 */
final class HeadlessCompetencyQuestionStore {

    private static final ObjectMapper JSON = new ObjectMapper();

    record RunSelection(
            List<CompetencyQuestionService.Question> questions,
            Set<String> wantedIds,
            String defaultTier) {
    }

    private record Entry(
            CompetencyQuestionService.Question question,
            String convention,
            Path sourcePath) {
    }

    private record LoadedCqs(
            List<Entry> entries,
            Set<String> conventionsFound,
            List<Map<String, Object>> skipped) {
    }

    private record UpsertResult(Path path, boolean created) {
    }

    List<io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput> loadCoverageInputs(
            ProjectPolicy policy, Path projectRoot, OWLOntology activeOntology) throws IOException {
        LoadedCqs loaded = loadAll(policy, projectRoot, activeOntology);
        List<io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput> out =
                new ArrayList<>(loaded.entries.size());
        for (Entry entry : loaded.entries) {
            CompetencyQuestionService.Question q = entry.question;
            out.add(new io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput(
                    q.id(),
                    q.status(),
                    q.text(),
                    q.queryLang(),
                    q.query(),
                    q.relatedEntities() == null ? List.of() : List.copyOf(q.relatedEntities())));
        }
        return out;
    }

    Map<String, Object> list(Map<String, Object> args, ProjectPolicy policy, Path projectRoot,
            OWLOntology activeOntology) throws IOException {
        List<String> filterTags = stringList(args, "tags");
        String filterTier = optText(args, "tier");
        String filterType = optText(args, "type");
        String filterSuite = optText(args, "suite");
        String filterDomain = optText(args, "domain");
        String filterStatus = optText(args, "status");
        boolean checkCoverage = bool(args, "check_coverage", false);

        LoadedCqs loaded = loadAll(policy, projectRoot, activeOntology);
        List<Map<String, Object>> outQuestions = new ArrayList<>();
        List<CompetencyQuestionService.Question> matching = new ArrayList<>();
        for (Entry entry : loaded.entries) {
            if (matchesFilter(entry.question, filterTags, filterTier, filterType,
                    filterSuite, filterDomain, filterStatus)) {
                matching.add(entry.question);
                outQuestions.add(summaryMap(entry));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", outQuestions.size());
        result.put("conventions_found", List.copyOf(loaded.conventionsFound));
        result.put("competency_questions", outQuestions);
        result.put("skipped", loaded.skipped);
        if (checkCoverage) {
            result.put("coverage_summary", computeCoverage(loaded.entries, matching));
        }
        return result;
    }

    Map<String, Object> add(Map<String, Object> args, ProjectPolicy policy, Path projectRoot,
            OWLOntology activeOntology) throws IOException {
        if (projectRoot == null) {
            throw failure("project_root_required",
                    "add_competency_question requires a valid project_root.", false);
        }
        String convention = optText(args, "convention");
        if ("ontology-annotations".equalsIgnoreCase(convention)) {
            throw failure("ontology_annotations_unsupported_in_headless",
                    "Headless stdio cannot mutate ontology annotations; use 'robot-sparql-dir' "
                            + "or 'sidecar-manifest'.", false);
        }
        String text = optText(args, "text");
        String query = optText(args, "query");
        String type = optText(args, "type");
        String status = io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionFilter
                .defaultStatus(optText(args, "status"), query, type);
        if (!Set.of("active", "draft", "retired").contains(status)) {
            throw failure("invalid_request",
                    "Invalid status '" + status + "'; expected active, draft, or retired.", false);
        }
        if ((query == null || query.isBlank())
                && !"draft".equals(status)
                && !"retired".equals(status)
                && !"scoping".equalsIgnoreCase(type)) {
            throw failure("invalid_request",
                    "'query' is required unless status='draft', status='retired', or type='Scoping'.", false);
        }
        String tier = optText(args, "tier");
        if (tier != null && !"release".equalsIgnoreCase(tier) && !"provisional".equalsIgnoreCase(tier)) {
            throw failure("invalid_request",
                    "Invalid tier '" + tier + "'; expected release or provisional.", false);
        }
        String graphModeStr = optText(args, "graph_mode");
        if (graphModeStr != null) {
            GraphMode.parse(graphModeStr, GraphMode.AUTO);
        }
        String suite = optText(args, "suite");
        String domain = optText(args, "domain");
        String queryLang = optText(args, "query_lang");
        if (queryLang == null) {
            queryLang = "sparql";
        } else {
            queryLang = queryLang.toLowerCase(Locale.ROOT);
            if (!Set.of("sparql", "dl").contains(queryLang)) {
                throw failure("invalid_request", "query_lang must be 'sparql' or 'dl'.", false);
            }
        }
        boolean includeInferred = bool(args, "include_inferred", true);
        Object rawExpected = args.get("expected");
        String expectedStr = rawExpected instanceof String s && !s.isBlank() ? s.trim() : "nonEmpty";
        List<String> tags = stringList(args, "tags");
        String sourceDoc = optText(args, "source_doc");
        String stakeholder = optText(args, "stakeholder");
        List<String> relatedEntities = stringList(args, "related_entities");

        LoadedCqs existing = loadAll(policy, projectRoot, activeOntology);
        String targetConv = resolveWriteConvention(convention, existing, policy);
        if ("ontology-annotations".equalsIgnoreCase(targetConv)) {
            throw failure("ontology_annotations_unsupported_in_headless",
                    "Project only has ontology-annotations CQs; pass convention='robot-sparql-dir' "
                            + "or 'sidecar-manifest' in headless mode.", false);
        }
        String id = optText(args, "id");
        if (id == null) {
            id = mintCqId(existing.entries, resolveDefaultSparqlDir(policy, projectRoot));
        }

        String storedQuery = query;
        if (storedQuery != null && !storedQuery.isBlank() && "sparql".equalsIgnoreCase(queryLang)) {
            storedQuery = RdfQueryService.embedMissingPrefixes(
                    storedQuery, HeadlessEntitySupport.prefixes(activeOntology));
        }

        UpsertResult upserted;
        if ("sidecar-manifest".equalsIgnoreCase(targetConv)) {
            upserted = upsertSidecarManifestCq(policy, projectRoot, id, storedQuery, text, type,
                    status, tier, graphModeStr, suite, domain, queryLang, includeInferred,
                    rawExpected != null ? rawExpected : expectedStr, tags, sourceDoc, stakeholder,
                    relatedEntities);
            targetConv = "sidecar-manifest";
        } else {
            upserted = upsertRobotSparqlCq(policy, projectRoot, id, storedQuery, text, type,
                    status, tier, graphModeStr, suite, domain, queryLang, includeInferred,
                    expectedStr, tags, sourceDoc, stakeholder, relatedEntities);
            targetConv = "robot-sparql-dir";
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("created", upserted.created());
        out.put("convention", targetConv);
        out.put("status", status);
        out.put("tier", tier == null ? "release" : tier.toLowerCase(Locale.ROOT));
        out.put("path", projectRoot.relativize(upserted.path()).toString().replace('\\', '/'));
        return out;
    }

    Map<String, Object> remove(Map<String, Object> args, ProjectPolicy policy, Path projectRoot,
            OWLOntology activeOntology) throws IOException {
        if (projectRoot == null) {
            throw failure("project_root_required",
                    "remove_competency_question requires a valid project_root.", false);
        }
        String id = optText(args, "id");
        if (id == null) {
            throw failure("invalid_request", "'id' is required.", false);
        }
        String convention = optText(args, "convention");
        if ("ontology-annotations".equalsIgnoreCase(convention)) {
            throw failure("ontology_annotations_unsupported_in_headless",
                    "Headless stdio cannot mutate ontology annotations.", false);
        }
        LoadedCqs existing = loadAll(policy, projectRoot, activeOntology);
        List<Entry> matches = existing.entries.stream()
                .filter(e -> id.equals(e.question.id())
                        && (convention == null || convention.equalsIgnoreCase(e.convention)))
                .toList();
        if (matches.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("removed", false);
            out.put("id", id);
            out.put("convention", convention == null ? "none" : convention);
            return out;
        }
        Set<String> conventions = new LinkedHashSet<>();
        matches.forEach(m -> conventions.add(m.convention));
        if (conventions.size() > 1 && convention == null) {
            throw failure("ambiguous_cq_id",
                    "Competency question '" + id + "' exists in multiple conventions ("
                            + String.join(", ", conventions) + "). Pass convention=.", false);
        }
        Entry target = matches.get(0);
        if ("ontology-annotations".equalsIgnoreCase(target.convention)) {
            throw failure("ontology_annotations_unsupported_in_headless",
                    "Competency question '" + id + "' is stored in ontology annotations; "
                            + "headless stdio cannot mutate ontology annotations.", false);
        }
        boolean removed = false;
        if ("robot-sparql-dir".equals(target.convention)) {
            for (Entry match : matches) {
                if ("robot-sparql-dir".equals(match.convention) && match.sourcePath != null
                        && Files.deleteIfExists(match.sourcePath)) {
                    removed = true;
                }
            }
        } else if ("sidecar-manifest".equals(target.convention) && target.sourcePath != null) {
            removed = removeFromSidecarManifest(target.sourcePath, id);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("removed", removed);
        out.put("id", id);
        out.put("convention", target.convention);
        return out;
    }

    RunSelection selectForRun(Map<String, Object> args, ProjectPolicy policy, Path projectRoot,
            OWLOntology activeOntology) throws IOException {
        String convention = optText(args, "convention");
        List<String> filterTags = stringList(args, "tags");
        String filterTier = optText(args, "tier");
        String filterType = optText(args, "type");
        String filterSuite = optText(args, "suite");
        String filterDomain = optText(args, "domain");

        List<CompetencyQuestionService.Question> questions;
        String defaultTier = "release";
        if (convention != null) {
            if ("ontology-annotations".equals(convention)) {
                questions = ValidationAssetLoader.loadQuestions(
                        "ontology-annotations", List.of(), activeOntology);
            } else if (policyConfiguresCqs(policy)) {
                questions = ValidationAssetLoader.loadQuestions(policy, policy.assets(), activeOntology);
            } else if ("robot-sparql-dir".equals(convention)) {
                questions = ValidationAssetLoader.loadQuestions(
                        "robot-sparql-dir",
                        List.of(resolveDefaultSparqlDir(policy, projectRoot)),
                        activeOntology);
            } else if ("sidecar-manifest".equals(convention)) {
                questions = ValidationAssetLoader.loadQuestions(
                        "sidecar-manifest",
                        List.of(resolveDefaultSidecarFile(policy, projectRoot)),
                        activeOntology);
            } else {
                throw failure("invalid_project_policy",
                        "Convention '" + convention + "' requires a valid project policy.", false);
            }
        } else if (policy != null && policy.valid() && !policyConfiguresCqs(policy)) {
            // A valid policy with no competency_questions block (the state headless add_competency_question
            // leaves behind): run what add/list see in the default locations instead of failing with
            // an opaque internal_error from the policy-driven loader.
            questions = loadAll(policy, projectRoot, activeOntology).entries.stream()
                    .map(Entry::question).toList();
        } else if (policy != null && policy.valid()) {
            questions = ValidationAssetLoader.loadQuestions(policy, policy.assets(), activeOntology);
            Object rawValidation = policy.effective().get("validation");
            if (rawValidation instanceof Map<?, ?> validation
                    && validation.get("competency_questions") instanceof Map<?, ?> cqs
                    && cqs.get("tier") instanceof String t && "provisional".equalsIgnoreCase(t)) {
                defaultTier = "provisional";
            }
        } else {
            questions = ValidationAssetLoader.loadQuestions(
                    "ontology-annotations", List.of(), activeOntology);
        }

        Set<String> wantedIds = new LinkedHashSet<>();
        if (args.get("ids") instanceof List<?> rawIds && !rawIds.isEmpty()) {
            for (Object item : rawIds) {
                if (item instanceof String s && !s.isBlank()) {
                    wantedIds.add(s.trim());
                }
            }
            questions = questions.stream().filter(q -> wantedIds.contains(q.id())).toList();
        }
        questions = questions.stream()
                .filter(q -> !q.isRetired())
                .filter(q -> matchesFilter(q, filterTags, filterTier, filterType,
                        filterSuite, filterDomain, null))
                .toList();
        return new RunSelection(questions, wantedIds, defaultTier);
    }

    /** True when the valid policy names a CQ convention or suites, so the policy loader can resolve it. */
    private static boolean policyConfiguresCqs(ProjectPolicy policy) {
        if (policy == null || !policy.valid()) {
            return false;
        }
        if (policy.effective().get("validation") instanceof Map<?, ?> validation
                && validation.get("competency_questions") instanceof Map<?, ?> cqs) {
            return (cqs.get("convention") instanceof String c && !c.isBlank())
                    || (cqs.get("suites") instanceof List<?> suites && !suites.isEmpty());
        }
        return false;
    }

    private LoadedCqs loadAll(ProjectPolicy policy, Path projectRoot, OWLOntology activeOntology)
            throws IOException {
        List<Entry> entries = new ArrayList<>();
        Set<String> conventions = new LinkedHashSet<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        Path sparqlDir = resolveDefaultSparqlDir(policy, projectRoot);
        if (sparqlDir != null && Files.isDirectory(sparqlDir, LinkOption.NOFOLLOW_LINKS)) {
            conventions.add("robot-sparql-dir");
            try (var stream = Files.list(sparqlDir)) {
                List<Path> files = stream
                        .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                                && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".rq"))
                        .sorted()
                        .toList();
                for (Path file : files) {
                    try {
                        // One file at a time (each entry keeps its own source path for removal). The
                        // directory loader wants a DIRECTORY and rejected every single-file call, so every
                        // CQ in a populated folder was skipped with "path must be a directory".
                        entries.add(new Entry(
                                ValidationAssetLoader.readQuestionFile(file), "robot-sparql-dir", file));
                    } catch (RuntimeException ex) {
                        skipped.add(Map.of("convention", "robot-sparql-dir",
                                "path", projectRoot.relativize(file).toString().replace('\\', '/'),
                                "reason", String.valueOf(ex.getMessage())));
                    }
                }
            }
        }
        Path sidecar = resolveDefaultSidecarFile(policy, projectRoot);
        if (sidecar != null && Files.isRegularFile(sidecar, LinkOption.NOFOLLOW_LINKS)) {
            conventions.add("sidecar-manifest");
            try {
                for (CompetencyQuestionService.Question q : ValidationAssetLoader.loadQuestions(
                        "sidecar-manifest", List.of(sidecar), activeOntology)) {
                    entries.add(new Entry(q, "sidecar-manifest", sidecar));
                }
            } catch (RuntimeException ex) {
                skipped.add(Map.of("convention", "sidecar-manifest",
                        "path", projectRoot.relativize(sidecar).toString().replace('\\', '/'),
                        "reason", String.valueOf(ex.getMessage())));
            }
        }
        if (activeOntology != null) {
            try {
                List<CompetencyQuestionService.Question> embedded = ValidationAssetLoader.loadQuestions(
                        "ontology-annotations", List.of(), activeOntology);
                if (!embedded.isEmpty()) {
                    conventions.add("ontology-annotations");
                    for (CompetencyQuestionService.Question q : embedded) {
                        entries.add(new Entry(q, "ontology-annotations", null));
                    }
                }
            } catch (RuntimeException ex) {
                skipped.add(Map.of("convention", "ontology-annotations",
                        "reason", String.valueOf(ex.getMessage())));
            }
        }
        return new LoadedCqs(entries, conventions, skipped);
    }

    private Path resolveDefaultSparqlDir(ProjectPolicy policy, Path projectRoot) {
        return resolveDefaultCqPath(policy, projectRoot, "robot-sparql-dir", "sparql");
    }

    private Path resolveDefaultSidecarFile(ProjectPolicy policy, Path projectRoot) {
        return resolveDefaultCqPath(policy, projectRoot, "sidecar-manifest", "competency-questions.json");
    }

    private static boolean sameLocation(Path a, Path b) {
        if (a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize())) {
            return true;
        }
        try {
            return Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b);
        } catch (IOException unreadable) {
            return false;
        }
    }

    private Path resolveDefaultCqPath(ProjectPolicy policy, Path projectRoot,
            String convention, String defaultRelative) {
        if (policy != null && policy.valid()) {
            Object rawVal = policy.effective().get("validation");
            // The policy schema, the loader and the shipped examples use the SINGULAR key
            // `validation.competency_questions.path` (this used to read a non-existent `paths` list, so the
            // governed CQ location was never used: added CQs landed in sparql/ where QC never runs them, and
            // ids were minted against an empty listing, duplicating ids in the governed folder).
            if (rawVal instanceof Map<?, ?> val
                    && val.get("competency_questions") instanceof Map<?, ?> cqs
                    && convention.equals(cqs.get("convention"))
                    && cqs.get("path") instanceof String configured && !configured.isBlank()) {
                Path candidate = projectRoot.resolve(configured).normalize();
                // Trust only what the policy loader already resolved and confined (same rules as QC).
                for (Path asset : policy.assets().getOrDefault("cqs", List.of())) {
                    if (sameLocation(candidate, asset)) {
                        return candidate;
                    }
                }
            }
        }
        return projectRoot == null ? null : projectRoot.resolve(defaultRelative).normalize();
    }

    private String resolveWriteConvention(String requested, LoadedCqs existing, ProjectPolicy policy) {
        if (requested != null && !requested.isBlank()) {
            return requested.toLowerCase(Locale.ROOT);
        }
        if (policy != null && policy.valid()) {
            Object rawVal = policy.effective().get("validation");
            if (rawVal instanceof Map<?, ?> val
                    && val.get("competency_questions") instanceof Map<?, ?> cqs
                    && cqs.get("convention") instanceof String conv && !conv.isBlank()) {
                return conv.toLowerCase(Locale.ROOT);
            }
        }
        if (existing.conventionsFound.contains("robot-sparql-dir")) {
            return "robot-sparql-dir";
        }
        if (existing.conventionsFound.contains("sidecar-manifest")) {
            return "sidecar-manifest";
        }
        return "robot-sparql-dir";
    }

    private static String mintCqId(List<Entry> entries, Path sparqlDir) {
        Set<String> used = new LinkedHashSet<>();
        for (Entry e : entries) {
            used.add(e.question.id());
        }
        used.addAll(RobotCqFiles.existingIds(sparqlDir));
        int n = 1;
        while (used.contains("CQ-" + n)) {
            n++;
        }
        return "CQ-" + n;
    }

    private UpsertResult upsertRobotSparqlCq(ProjectPolicy policy, Path projectRoot, String id, String query,
            String text, String type, String status, String tier, String graphMode, String suite,
            String domain, String queryLang, boolean includeInferred, String expected,
            List<String> tags, String sourceDoc, String stakeholder, List<String> relatedEntities)
            throws IOException {
        Path dir = resolveDefaultSparqlDir(policy, projectRoot);
        if (dir == null || !dir.startsWith(projectRoot)) {
            throw failure("invalid_project_policy", "Resolved sparql dir escapes project_root.", false);
        }
        Files.createDirectories(dir);
        Path target = RobotCqFiles.resolveTargetFile(dir, id);
        if (!target.startsWith(dir) || !target.startsWith(projectRoot)) {
            throw failure("invalid_request", "CQ filename escapes project_root.", false);
        }
        boolean created = !Files.exists(target, LinkOption.NOFOLLOW_LINKS);
        StringBuilder sb = new StringBuilder();
        sb.append("# id: ").append(id).append('\n');
        if (text != null) sb.append("# text: ").append(text.replace('\n', ' ')).append('\n');
        if (type != null) sb.append("# type: ").append(type).append('\n');
        sb.append("# status: ").append(status).append('\n');
        if (tier != null) sb.append("# tier: ").append(tier.toLowerCase(Locale.ROOT)).append('\n');
        if (graphMode != null) sb.append("# graph_mode: ").append(graphMode.toLowerCase(Locale.ROOT)).append('\n');
        if (suite != null) sb.append("# suite: ").append(suite).append('\n');
        if (domain != null) sb.append("# domain: ").append(domain).append('\n');
        sb.append("# query_lang: ").append(queryLang).append('\n');
        sb.append("# include_inferred: ").append(includeInferred).append('\n');
        sb.append("# expected: ").append(expected).append('\n');
        if (!tags.isEmpty()) sb.append("# tags: ").append(String.join(", ", tags)).append('\n');
        if (sourceDoc != null) sb.append("# source_doc: ").append(sourceDoc).append('\n');
        if (stakeholder != null) sb.append("# stakeholder: ").append(stakeholder).append('\n');
        if (!relatedEntities.isEmpty()) {
            sb.append("# related_entities: ").append(String.join(", ", relatedEntities)).append('\n');
        }
        if (query != null && !query.isBlank()) {
            sb.append('\n').append(query.trim()).append('\n');
        }
        atomicWriteString(target, sb.toString());
        return new UpsertResult(target, created);
    }

    private UpsertResult upsertSidecarManifestCq(ProjectPolicy policy, Path projectRoot, String id, String query,
            String text, String type, String status, String tier, String graphMode, String suite,
            String domain, String queryLang, boolean includeInferred, Object expected,
            List<String> tags, String sourceDoc, String stakeholder, List<String> relatedEntities)
            throws IOException {
        Path file = resolveDefaultSidecarFile(policy, projectRoot);
        if (file == null || !file.startsWith(projectRoot)) {
            throw failure("invalid_project_policy", "Resolved sidecar manifest escapes project_root.", false);
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Map<String, Object> manifest = new LinkedHashMap<>();
        List<Map<String, Object>> items = new ArrayList<>();
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            Object parsed = JSON.readValue(file.toFile(), Object.class);
            if (parsed instanceof Map<?, ?> m) {
                m.forEach((k, v) -> manifest.put(String.valueOf(k), v));
                if (m.get("questions") instanceof List<?> qs) {
                    for (Object q : qs) {
                        if (q instanceof Map<?, ?> qm) {
                            Map<String, Object> copy = new LinkedHashMap<>();
                            qm.forEach((k, v) -> copy.put(String.valueOf(k), v));
                            items.add(copy);
                        }
                    }
                }
            }
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", id);
        if (text != null) entry.put("text", text);
        if (type != null) entry.put("type", type);
        entry.put("status", status);
        if (tier != null) entry.put("tier", tier.toLowerCase(Locale.ROOT));
        if (graphMode != null) entry.put("graph_mode", graphMode.toLowerCase(Locale.ROOT));
        if (suite != null) entry.put("suite", suite);
        if (domain != null) entry.put("domain", domain);
        entry.put("query_lang", queryLang);
        entry.put("include_inferred", includeInferred);
        entry.put("expected", expected);
        if (!tags.isEmpty()) entry.put("tags", tags);
        if (sourceDoc != null) entry.put("source_doc", sourceDoc);
        if (stakeholder != null) entry.put("stakeholder", stakeholder);
        if (!relatedEntities.isEmpty()) entry.put("related_entities", relatedEntities);
        if (query != null && !query.isBlank()) entry.put("query", query);

        int idx = -1;
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).get("id"))) {
                idx = i;
                break;
            }
        }
        boolean created = idx < 0;
        if (idx >= 0) items.set(idx, entry);
        else items.add(entry);
        manifest.put("questions", items);
        atomicWriteString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest) + "\n");
        return new UpsertResult(file, created);
    }

    private boolean removeFromSidecarManifest(Path file, String id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        Object parsed = JSON.readValue(file.toFile(), Object.class);
        if (!(parsed instanceof Map<?, ?> m) || !(m.get("questions") instanceof List<?> qs)) {
            return false;
        }
        Map<String, Object> manifest = new LinkedHashMap<>();
        m.forEach((k, v) -> manifest.put(String.valueOf(k), v));
        List<Object> kept = new ArrayList<>();
        boolean removed = false;
        for (Object q : qs) {
            if (q instanceof Map<?, ?> qm && id.equals(qm.get("id"))) {
                removed = true;
            } else {
                kept.add(q);
            }
        }
        if (!removed) {
            return false;
        }
        manifest.put("questions", kept);
        atomicWriteString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest) + "\n");
        return true;
    }

    private static void atomicWriteString(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent != null ? parent : Path.of("."), ".cq-tmp-", ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static boolean matchesFilter(CompetencyQuestionService.Question q,
            List<String> filterTags, String filterTier, String filterType,
            String filterSuite, String filterDomain, String filterStatus) {
        return io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionFilter.matches(
                q.tags(), q.tier(), q.type(), q.suite(), q.domain(), q.status(),
                filterTags, filterTier, filterType, filterSuite, filterDomain, filterStatus);
    }

    private static Map<String, Object> summaryMap(Entry entry) {
        CompetencyQuestionService.Question q = entry.question;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", q.id());
        m.put("convention", entry.convention);
        if (q.text() != null) m.put("text", q.text());
        if (q.type() != null) m.put("type", q.type());
        m.put("status", q.status());
        m.put("tier", q.tier());
        if (q.graphMode() != null) m.put("graph_mode", q.graphMode());
        if (q.suite() != null) m.put("suite", q.suite());
        if (q.domain() != null) m.put("domain", q.domain());
        m.put("query_lang", q.isDl() ? "dl" : "sparql");
        m.put("include_inferred", q.includeInferred());
        if (q.tags() != null && !q.tags().isEmpty()) m.put("tags", q.tags());
        if (q.query() != null) m.put("query", q.query());
        return m;
    }

    private static Map<String, Object> computeCoverage(List<Entry> all,
            List<CompetencyQuestionService.Question> matched) {
        Map<String, Integer> byDomain = new LinkedHashMap<>();
        Map<String, Integer> bySuite = new LinkedHashMap<>();
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        int draftCount = 0;
        for (CompetencyQuestionService.Question q : matched) {
            if ("draft".equalsIgnoreCase(q.status())) draftCount++;
            String dom = q.domain() == null ? "_unspecified" : q.domain();
            byDomain.merge(dom, 1, Integer::sum);
            String st = q.suite() == null ? "_default" : q.suite();
            bySuite.merge(st, 1, Integer::sum);
            byStatus.merge(q.status(), 1, Integer::sum);
        }
        Map<String, Object> cov = new LinkedHashMap<>();
        cov.put("total_loaded", all.size());
        cov.put("matched", matched.size());
        cov.put("draft_count", draftCount);
        cov.put("by_domain", byDomain);
        cov.put("by_suite", bySuite);
        cov.put("by_status", byStatus);
        return cov;
    }
}
