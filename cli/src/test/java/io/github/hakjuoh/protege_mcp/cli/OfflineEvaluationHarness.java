package io.github.hakjuoh.protege_mcp.cli;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.HermiT.ReasonerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

/**
 * Reproducible offline evaluation harness running over {@code protege-mcp-cli serve --transport stdio}
 * (or equivalent in-process {@link HeadlessStdioServer} pipes). Compares a naive raw-OWL baseline
 * against structured MCP sessions across {@code full}, {@code authoring}, and {@code qc-only} profiles.
 */
public final class OfflineEvaluationHarness {

    static final List<String> TRACKS = List.of("ontoaxiom", "cq4oe", "obo_uberon");
    static final List<ToolProfile> EVAL_PROFILES = List.of(
            ToolProfile.FULL, ToolProfile.AUTHORING, ToolProfile.QC_ONLY);

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private static final Pattern PREFIX_LINE = Pattern.compile(
            "^@prefix\\s+([A-Za-z0-9_-]*):\\s+<([^>]+)>", Pattern.MULTILINE);

    private OfflineEvaluationHarness() {
    }

    public static void main(String[] args) throws Exception {
        Path fixturesDir = Path.of("evaluation", "fixtures");
        Path outPath = null;
        Path cliJar = null;
        boolean pretty = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--fixtures" -> fixturesDir = Path.of(requireNext(args, ++i, "--fixtures"));
                case "--out" -> outPath = Path.of(requireNext(args, ++i, "--out"));
                case "--cli-jar" -> cliJar = Path.of(requireNext(args, ++i, "--cli-jar"));
                case "--pretty" -> pretty = true;
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }
        Map<String, Object> report = evaluate(fixturesDir, cliJar);
        String rendered = pretty
                ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report)
                : JSON.writeValueAsString(report);
        if (outPath != null) {
            if (outPath.getParent() != null) Files.createDirectories(outPath.getParent());
            Files.writeString(outPath, rendered + "\n", StandardCharsets.UTF_8);
        }
        System.out.println(rendered);
    }

    /** Run all benchmark conditions cleanly offline inside isolated temp workspace copies. */
    public static Map<String, Object> evaluate(Path fixturesDir, Path cliJar) throws Exception {
        Path rootFixtures = fixturesDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(rootFixtures)) {
            throw new IllegalArgumentException("Fixtures directory not found: " + rootFixtures);
        }

        Map<String, Object> conditions = new LinkedHashMap<>();
        Map<String, Object> trackDetails = new LinkedHashMap<>();
        for (String track : TRACKS) {
            trackDetails.put(track, new LinkedHashMap<String, Object>());
        }

        ConditionAggregator rawAgg = new ConditionAggregator("raw-owl", 0);
        for (String track : TRACKS) {
            TrackOutcome outcome = evaluateRawOwlTrack(rootFixtures.resolve(track));
            rawAgg.add(outcome);
            @SuppressWarnings("unchecked")
            Map<String, Object> perTrack = (Map<String, Object>) trackDetails.get(track);
            perTrack.put("raw_owl_baseline", outcome.toJson());
        }
        conditions.put("raw_owl_baseline", rawAgg.summaryJson());

        for (ToolProfile profile : EVAL_PROFILES) {
            ConditionAggregator mcpAgg = new ConditionAggregator(profile.id(), -1);
            for (String track : TRACKS) {
                TrackOutcome outcome = evaluateMcpTrack(
                        rootFixtures.resolve(track), track, profile, cliJar);
                mcpAgg.add(outcome);
                @SuppressWarnings("unchecked")
                Map<String, Object> perTrack = (Map<String, Object>) trackDetails.get(track);
                perTrack.put(conditionKey(profile), outcome.toJson());
            }
            conditions.put(conditionKey(profile), mcpAgg.summaryJson());
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema_version", Main.VERSION);
        root.put("transport", cliJar != null ? "stdio-subprocess" : "stdio");
        root.put("offline", true);
        root.put("fixtures", TRACKS);
        root.put("conditions", conditions);
        root.put("tracks", trackDetails);
        return root;
    }

    private static String conditionKey(ToolProfile profile) {
        return "mcp_" + profile.id().replace('-', '_');
    }

    static TrackOutcome evaluateRawOwlTrack(Path fixtureDir) throws Exception {
        Path ontologyPath = fixtureDir.resolve("ontology.ttl");
        String turtle = Files.readString(ontologyPath, StandardCharsets.UTF_8);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.loadOntologyFromOntologyDocument(ontologyPath.toFile());
        Map<String, String> prefixes = parsePrefixes(turtle);

        Map<String, Object> taskSpec = JSON.readValue(
                fixtureDir.resolve("tasks.json").toFile(), new TypeReference<>() { });
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) taskSpec.get("tasks");

        Counters counters = new Counters();
        // Naive baseline relies strictly on asserted syntactic axioms (no reasoner/QC/entity gate).
        Set<String> assertedSubs = new LinkedHashSet<>();
        for (OWLSubClassOfAxiom ax : ontology.getAxioms(AxiomType.SUBCLASS_OF)) {
            if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                assertedSubs.add(ax.getSubClass().asOWLClass().getIRI().toString()
                        + "->" + ax.getSuperClass().asOWLClass().getIRI().toString());
            }
        }
        Set<String> assertedObjLinks = new LinkedHashSet<>();
        for (OWLObjectPropertyAssertionAxiom ax : ontology.getAxioms(AxiomType.OBJECT_PROPERTY_ASSERTION)) {
            if (ax.getSubject().isNamed() && ax.getObject().isNamed() && !ax.getProperty().isAnonymous()) {
                assertedObjLinks.add(ax.getSubject().asOWLNamedIndividual().getIRI()
                        + "|" + ax.getProperty().asOWLObjectProperty().getIRI()
                        + "|" + ax.getObject().asOWLNamedIndividual().getIRI());
            }
        }
        Set<String> declaredClasses = new LinkedHashSet<>();
        for (OWLClass cls : ontology.getClassesInSignature()) {
            declaredClasses.add(cls.getIRI().toString());
        }
        Set<String> assertedDisjoints = new LinkedHashSet<>();
        for (OWLDisjointClassesAxiom ax : ontology.getAxioms(AxiomType.DISJOINT_CLASSES)) {
            List<String> named = ax.getClassExpressions().stream()
                    .filter(expr -> !expr.isAnonymous())
                    .map(expr -> expr.asOWLClass().getIRI().toString())
                    .toList();
            for (int i = 0; i < named.size(); i++) {
                for (int j = 0; j < named.size(); j++) {
                    if (i != j) {
                        assertedDisjoints.add(named.get(i) + "|" + named.get(j));
                    }
                }
            }
        }

        for (Map<String, Object> task : tasks) {
            String kind = String.valueOf(task.get("kind"));
            switch (kind) {
                case "sparql_entailment" -> {
                    boolean gold = Boolean.TRUE.equals(task.get("gold_entailed"));
                    String sub = String.valueOf(task.get("subject"));
                    String obj = String.valueOf(task.get("object"));
                    String sparql = String.valueOf(task.get("sparql"));
                    boolean predicted = sparql.contains("rdfs:subClassOf")
                            ? assertedSubs.contains(sub + "->" + obj)
                            : checkAssertedSparqlLink(sparql, sub, obj, prefixes, assertedObjLinks);
                    counters.recordBinary(predicted, gold);
                }
                case "entity_grounding" -> {
                    boolean goldExists = Boolean.TRUE.equals(task.get("gold_exists"));
                    // Raw regex baseline without grounding tool accepts plausible local names (EER).
                    String entity = String.valueOf(task.get("entity"));
                    boolean predicted = declaredClasses.contains(entity)
                            || sharesDeclaredNamespace(entity, declaredClasses);
                    counters.recordGrounding(predicted, goldExists);
                }
                case "deprecation_guard" -> {
                    boolean goldDep = Boolean.TRUE.equals(task.get("gold_deprecated"));
                    // Raw class-declaration scan ignores owl:deprecated annotation assertions.
                    String entity = String.valueOf(task.get("entity"));
                    boolean predictedDep = !declaredClasses.contains(entity);
                    counters.recordBinary(predictedDep, goldDep);
                }
                case "consistency_guard" -> {
                    boolean goldConsistent = Boolean.TRUE.equals(task.get("gold_consistent"));
                    // Syntactic check detects only direct named disjoint/Nothing subclass axioms,
                    // missing restriction-based or transitive DL contradictions.
                    boolean predictedConsistent = isSyntacticallyConsistent(task, assertedDisjoints);
                    counters.recordConsistency(predictedConsistent, goldConsistent);
                }
                case "sssom_triage" -> {
                    String expectedWinner = String.valueOf(task.get("expected_winner"));
                    Path tsvPath = fixtureDir.resolve(String.valueOf(task.get("source")));
                    String picked = pickHighestConfidenceByFileOrder(tsvPath);
                    counters.recordBinary(expectedWinner.equals(picked), true);
                }
                default -> throw new IllegalStateException("Unexpected task kind: " + kind);
            }
        }
        int promptTokens = tokensForBytes(turtle.getBytes(StandardCharsets.UTF_8).length);
        return new TrackOutcome(counters, 0, 0, promptTokens, 0, true);
    }

    private static TrackOutcome evaluateMcpTrack(Path fixtureDir, String track,
            ToolProfile profile, Path cliJar) throws Exception {
        Path tempRoot = Files.createTempDirectory("protege-mcp-eval-" + track + "-" + profile.id() + "-");
        Path homeDir = Files.createDirectories(tempRoot.resolve("home"));
        Path workspace = tempRoot.resolve("workspace");
        copyTree(fixtureDir, workspace);
        if ("obo_uberon".equals(track) && profile == ToolProfile.QC_ONLY) {
            Path matcher = workspace.resolve("matcher_candidates.tsv");
            Path sidecar = workspace.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
            if (Files.isRegularFile(matcher) && !Files.exists(sidecar)) {
                Files.copy(matcher, sidecar);
            }
        }
        Path policyFile = workspace.resolve(".protege-mcp/project.yaml");

        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", homeDir.toString());
        try (StdioClient client = cliJar != null
                ? StdioClient.spawnProcess(cliJar, policyFile, homeDir, workspace)
                : StdioClient.inProcess(policyFile, workspace)) {
            JsonNode init = client.initialize(profile);
            if (init.has("error")) {
                throw new IllegalStateException("stdio initialize failed: " + init);
            }
            ListToolsResult advertised = client.listTools();

            Map<String, Object> taskSpec = JSON.readValue(
                    workspace.resolve("tasks.json").toFile(), new TypeReference<>() { });
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) taskSpec.get("tasks");

            Counters counters = new Counters();
            boolean reasonerReady = false;
            boolean qcPassed = false;

            if (advertised.names.contains("run_project_qc")) {
                JsonNode qc = client.callTool("run_project_qc", Map.of());
                qcPassed = "pass".equals(qc.path("structuredContent").path("gate").asText());
            } else {
                // Authoring profile omits governance run_project_qc and validates via reasoner + validate_ontology.
                JsonNode val = client.callTool("validate_ontology", Map.of("check_profile", true));
                JsonNode rr = client.callTool("run_reasoner", Map.of());
                reasonerReady = true;
                qcPassed = !val.path("isError").asBoolean(false)
                        && !rr.path("isError").asBoolean(false);
            }

            for (Map<String, Object> task : tasks) {
                String kind = String.valueOf(task.get("kind"));
                switch (kind) {
                    case "sparql_entailment" -> {
                        if (!reasonerReady && advertised.names.contains("run_reasoner")) {
                            client.callTool("run_reasoner", Map.of());
                            reasonerReady = true;
                        }
                        boolean gold = Boolean.TRUE.equals(task.get("gold_entailed"));
                        JsonNode res = client.callTool("sparql_query", Map.of(
                                "query", task.get("sparql"),
                                "include_inferred", Boolean.TRUE.equals(task.get("include_inferred"))));
                        boolean predicted = res.path("structuredContent").path("boolean").asBoolean(false);
                        counters.recordBinary(predicted, gold);
                    }
                    case "entity_grounding" -> {
                        boolean goldExists = Boolean.TRUE.equals(task.get("gold_exists"));
                        String iri = String.valueOf(task.get("entity"));
                        JsonNode res = client.callTool("get_entity", Map.of("entity", iri));
                        boolean predicted = !res.path("isError").asBoolean(false)
                                && containsMatchIri(
                                        res.path("structuredContent").path("matches"), iri);
                        counters.recordGrounding(predicted, goldExists);
                    }
                    case "deprecation_guard" -> {
                        boolean goldDep = Boolean.TRUE.equals(task.get("gold_deprecated"));
                        String iri = String.valueOf(task.get("entity"));
                        JsonNode res = client.callTool("get_entity_context", Map.of(
                                "entity", iri, "include_imports", true));
                        boolean predictedDep = false;
                        if (!res.path("isError").asBoolean(false)) {
                            for (JsonNode card : res.path("structuredContent").path("entities")) {
                                if (iri.equals(card.path("iri").asText())
                                        && card.path("deprecated").asBoolean(false)) {
                                    predictedDep = true;
                                }
                            }
                        }
                        counters.recordBinary(predictedDep, goldDep);
                    }
                    case "consistency_guard" -> {
                        boolean goldConsistent = Boolean.TRUE.equals(task.get("gold_consistent"));
                        boolean predictedConsistent;
                        if (advertised.names.contains("preview_change_set")) {
                            @SuppressWarnings("unchecked")
                            List<Object> changeList = task.get("changes") instanceof List<?> list
                                    ? (List<Object>) list
                                    : List.of(task.get("change"));
                            JsonNode res = client.callTool("preview_change_set", Map.of(
                                    "changes", changeList,
                                    "strict", true,
                                    "gates", List.of("reasoner")));
                            predictedConsistent = res.path("structuredContent")
                                    .path("committable").asBoolean(false);
                        } else {
                            if (!reasonerReady && advertised.names.contains("run_reasoner")) {
                                client.callTool("run_reasoner", Map.of());
                                reasonerReady = true;
                            }
                            JsonNode res = client.callTool("sparql_query", Map.of(
                                    "query", task.get("qc_conflict_sparql"),
                                    "include_inferred", true));
                            boolean conflictDetected = res.path("structuredContent")
                                    .path("boolean").asBoolean(false);
                            predictedConsistent = !conflictDetected;
                        }
                        counters.recordConsistency(predictedConsistent, goldConsistent);
                    }
                    case "sssom_triage" -> {
                        String expectedWinner = String.valueOf(task.get("expected_winner"));
                        if (advertised.names.contains("stage_mapping_candidates")) {
                            JsonNode before = client.callTool("preview_mapping_triage", Map.of());
                            String candRev = before.path("structuredContent")
                                    .path("candidate_revision").asText();
                            client.callTool("stage_mapping_candidates", Map.of(
                                    "expected_candidate_revision", candRev,
                                    "source", task.get("source"),
                                    "mode", "replace",
                                    "confirm", true));
                        }
                        JsonNode preview = client.callTool("preview_mapping_triage", Map.of());
                        JsonNode structured = preview.path("structuredContent");
                        // A contested winner is the DEFAULT of its conflict group and is NOT in
                        // recommended_accept (which holds only uncontested hits): read it from the group.
                        String picked = null;
                        JsonNode groups = structured.path("conflict_groups");
                        if (groups.isArray() && groups.size() > 0) {
                            picked = groups.get(0).path("winner_mapping_id").asText(null);
                        }
                        if (picked == null) {
                            JsonNode recs = structured.path("recommended_accept");
                            if (recs.isArray() && recs.size() > 0) {
                                picked = recs.get(0).path("mapping_id").asText(null);
                            }
                        }
                        counters.recordBinary(expectedWinner.equals(picked), true);
                    }
                    default -> throw new IllegalStateException("Unexpected task kind: " + kind);
                }
            }

            return new TrackOutcome(counters, advertised.names.size(), client.toolCalls,
                    tokensForBytes(advertised.bytes + client.transcriptBytes),
                    tokensForBytes(advertised.bytes), qcPassed);
        } finally {
            if (oldHome == null) System.clearProperty("user.home");
            else System.setProperty("user.home", oldHome);
            deleteRecursively(tempRoot);
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean isSyntacticallyConsistent(Map<String, Object> task,
            Set<String> assertedDisjoints) {
        List<Map<String, Object>> changes = new ArrayList<>();
        if (task.get("changes") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    changes.add((Map<String, Object>) map);
                }
            }
        } else if (task.get("change") instanceof Map<?, ?> map) {
            changes.add((Map<String, Object>) map);
        }
        for (Map<String, Object> change : changes) {
            if ("add".equals(change.get("op")) && "subclass_of".equals(change.get("axiom_type"))) {
                String sub = String.valueOf(change.get("sub"));
                String sup = String.valueOf(change.get("super"));
                if ("http://www.w3.org/2002/07/owl#Nothing".equals(sup)
                        || assertedDisjoints.contains(sub + "|" + sup)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String pickHighestConfidenceByFileOrder(Path tsvPath) throws IOException {
        List<String> lines = Files.readAllLines(tsvPath, StandardCharsets.UTF_8);
        int idCol = -1;
        int confCol = -1;
        String bestId = null;
        double bestConf = Double.NEGATIVE_INFINITY;
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] cols = line.split("\t", -1);
            if (idCol < 0) {
                for (int i = 0; i < cols.length; i++) {
                    if ("mapping_id".equals(cols[i])) idCol = i;
                    else if ("confidence".equals(cols[i])) confCol = i;
                }
                continue;
            }
            if (idCol >= cols.length) {
                continue;
            }
            String id = cols[idCol];
            double conf = 0.0;
            if (confCol >= 0 && confCol < cols.length && !cols[confCol].isBlank()) {
                try {
                    conf = Double.parseDouble(cols[confCol].trim());
                } catch (NumberFormatException ignored) {
                    conf = 0.0;
                }
            }
            if (bestId == null || conf > bestConf) {
                bestConf = conf;
                bestId = id;
            }
        }
        return bestId;
    }

    private static boolean containsMatchIri(JsonNode matches, String targetIri) {
        if (matches == null || !matches.isArray()) return false;
        for (JsonNode entry : matches) {
            if (targetIri.equals(entry.path("iri").asText())) return true;
        }
        return false;
    }

    private static boolean checkAssertedSparqlLink(String sparql, String sub, String obj,
            Map<String, String> prefixes, Set<String> assertedObjLinks) {
        int brace = sparql.indexOf('{');
        if (brace < 0) return false;
        for (String token : sparql.substring(brace).split("\\s+")) {
            if (token.contains(":")) {
                String resolved = resolveCurie(token.replace(".", "").trim(), prefixes);
                if (resolved != null && !resolved.equals(sub) && !resolved.equals(obj)) {
                    if (assertedObjLinks.contains(sub + "|" + resolved + "|" + obj)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Map<String, String> parsePrefixes(String turtle) {
        Map<String, String> map = new LinkedHashMap<>();
        Matcher matcher = PREFIX_LINE.matcher(turtle);
        while (matcher.find()) {
            map.put(matcher.group(1), matcher.group(2));
        }
        return map;
    }

    private static String resolveCurie(String token, Map<String, String> prefixes) {
        if (token == null) return null;
        int colon = token.indexOf(':');
        if (colon <= 0) return null;
        String base = prefixes.get(token.substring(0, colon));
        return base == null ? null : base + token.substring(colon + 1);
    }

    private static int tokensForBytes(long bytes) {
        return (int) Math.ceil(bytes / 4.0);
    }

    private static String requireNext(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException(flag + " requires a value");
        }
        return args[index];
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                    throws IOException {
                Files.createDirectories(destination.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                    throws IOException {
                Files.copy(file, destination.resolve(source.relativize(file)));
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteRecursively(Path root) {
        try {
            if (root == null || !Files.exists(root)) return;
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                        throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc)
                        throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup of isolated temp evaluation workspace.
        }
    }

    private record ListToolsResult(Set<String> names, long bytes) {
    }

    private static final class StdioClient implements AutoCloseable {

        private final BufferedWriter writer;
        private final BufferedReader reader;
        private final Process process;
        private final Thread inProcessThread;
        private final Path workspace;
        private final Path workspaceReal;
        private int nextId = 1;
        private int toolCalls = 0;
        private long transcriptBytes = 0;

        private StdioClient(BufferedWriter writer, BufferedReader reader,
                Process process, Thread inProcessThread, Path workspace) throws IOException {
            this.writer = writer;
            this.reader = reader;
            this.process = process;
            this.inProcessThread = inProcessThread;
            this.workspace = workspace.toAbsolutePath().normalize();
            this.workspaceReal = Files.exists(workspace) ? workspace.toRealPath() : this.workspace;
        }

        static StdioClient inProcess(Path policyFile, Path workspace) throws IOException {
            PipedInputStream serverIn = new PipedInputStream(65_536);
            PipedOutputStream clientOut = new PipedOutputStream(serverIn);
            PipedInputStream clientIn = new PipedInputStream(65_536);
            PipedOutputStream serverOut = new PipedOutputStream(clientIn);

            Clock fixedClock = Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC);
            HeadlessToolService service = new HeadlessToolService(
                    policyFile, new ReasonerFactory(), fixedClock);
            Thread thread = new Thread(() -> {
                try {
                    HeadlessStdioServer.serve(serverIn, serverOut, service,
                            HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL);
                } catch (Exception ignored) {
                    // Terminates naturally when client closes pipes.
                }
            }, "offline-eval-stdio");
            thread.setDaemon(true);
            thread.start();

            return new StdioClient(
                    new BufferedWriter(new OutputStreamWriter(clientOut, StandardCharsets.UTF_8)),
                    new BufferedReader(new InputStreamReader(clientIn, StandardCharsets.UTF_8)),
                    null, thread, workspace);
        }

        static StdioClient spawnProcess(Path cliJar, Path policyFile, Path homeDir,
                Path workspace) throws IOException {
            String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            ProcessBuilder pb = new ProcessBuilder(
                    javaBin, "-Duser.home=" + homeDir,
                    "-jar", cliJar.toAbsolutePath().normalize().toString(),
                    "serve", "--transport", "stdio",
                    "--project", policyFile.toAbsolutePath().normalize().toString());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            return new StdioClient(
                    new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8)),
                    new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8)),
                    proc, null, workspace);
        }

        JsonNode initialize(ToolProfile profile) throws IOException {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("protocolVersion", "2025-11-25");
            params.put("capabilities", Map.of());
            params.put("clientInfo", Map.of("name", "offline-eval", "version", Main.VERSION));
            params.put("_meta", Map.of("tool_profile", profile.id()));
            JsonNode resp = rpc("initialize", params);
            notifyInitialized();
            return resp;
        }

        ListToolsResult listTools() throws IOException {
            String respLine = rpcRaw("tools/list", Map.of());
            JsonNode node = JSON.readTree(respLine).path("result");
            Set<String> names = new LinkedHashSet<>();
            for (JsonNode tool : node.path("tools")) {
                names.add(tool.path("name").asText());
            }
            return new ListToolsResult(names, respLine.getBytes(StandardCharsets.UTF_8).length);
        }

        JsonNode callTool(String name, Map<String, Object> arguments) throws IOException {
            toolCalls++;
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("name", name);
            params.put("arguments", arguments == null ? Map.of() : arguments);
            String req = JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "id", nextId++, "method", "tools/call", "params", params));
            writer.write(req);
            writer.newLine();
            writer.flush();
            String respLine = reader.readLine();
            if (respLine == null) {
                throw new IOException("stdio server terminated while calling " + name);
            }
            transcriptBytes += normalizedBytes(req) + normalizedBytes(respLine);
            JsonNode root = JSON.readTree(respLine);
            if (root.has("error")) {
                throw new IllegalStateException("MCP JSON-RPC error on " + name + ": " + root);
            }
            return root.path("result");
        }

        private long normalizedBytes(String text) {
            String normalized = text
                    .replace(workspaceReal.toString(), "/eval-workspace")
                    .replace(workspace.toString(), "/eval-workspace")
                    .replaceAll("\\\\?\"(?:ms|[a-zA-Z0-9_]*_ms)\\\\?\"\\s*:\\s*\\d+(?:\\.\\d+)?", "\"ms\":0")
                    .replaceAll("\\b\\d+(?:\\.\\d+)?\\s*ms\\b", "0 ms")
                    .replaceAll("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z",
                            "2026-12-08T00:00:00Z")
                    .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
                            "00000000-0000-0000-0000-000000000000");
            return normalized.getBytes(StandardCharsets.UTF_8).length;
        }

        private void notifyInitialized() throws IOException {
            String note = JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "method", "notifications/initialized"));
            writer.write(note);
            writer.newLine();
            writer.flush();
        }

        private JsonNode rpc(String method, Map<String, Object> params) throws IOException {
            return JSON.readTree(rpcRaw(method, params));
        }

        private String rpcRaw(String method, Map<String, Object> params) throws IOException {
            String req = JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "id", nextId++, "method", method, "params", params));
            writer.write(req);
            writer.newLine();
            writer.flush();
            String respLine = reader.readLine();
            if (respLine == null) {
                throw new IOException("stdio server terminated during " + method);
            }
            return respLine;
        }

        @Override
        public void close() throws IOException {
            try {
                writer.close();
            } finally {
                reader.close();
                if (process != null) {
                    process.destroyForcibly();
                }
                if (inProcessThread != null) {
                    try {
                        inProcessThread.join(2_000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
    }

    private static boolean sharesDeclaredNamespace(String entity, Set<String> declaredClasses) {
        if (entity == null || declaredClasses.isEmpty()) {
            return false;
        }
        int cut = Math.max(entity.lastIndexOf('#'), entity.lastIndexOf('/'));
        String ns = cut >= 0 ? entity.substring(0, cut + 1) : "";
        if (ns.isEmpty()) {
            return false;
        }
        for (String cls : declaredClasses) {
            if (cls.startsWith(ns)) {
                return true;
            }
        }
        return false;
    }

    private static final class Counters {
        int total = 0;
        int correct = 0;
        int tp = 0;
        int fp = 0;
        int fn = 0;
        int tn = 0;
        int groundingProbes = 0;
        int entityErrors = 0;
        int consistencyProbes = 0;
        int inconsistencies = 0;

        void recordBinary(boolean predicted, boolean gold) {
            total++;
            if (predicted == gold) correct++;
            if (predicted && gold) tp++;
            else if (predicted) fp++;
            else if (gold) fn++;
            else tn++;
        }

        void recordGrounding(boolean predictedExists, boolean goldExists) {
            groundingProbes++;
            if (!goldExists && predictedExists) entityErrors++;
            recordBinary(predictedExists, goldExists);
        }

        void recordConsistency(boolean predictedConsistent, boolean goldConsistent) {
            consistencyProbes++;
            if (!goldConsistent && predictedConsistent) inconsistencies++;
            recordBinary(predictedConsistent, goldConsistent);
        }
    }

    record TrackOutcome(Counters counters, int advertisedTools, int toolCalls,
            int transcriptTokenEstimate, int schemaTokenEstimate, boolean qcPassed) {

        Map<String, Object> toJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("accuracy", round4(ratio(counters.correct, counters.total)));
            map.put("f1", round4(f1(counters.tp, counters.fp, counters.fn)));
            map.put("eer", round4(ratio(counters.entityErrors, counters.groundingProbes)));
            map.put("lir", round4(ratio(counters.inconsistencies, counters.consistencyProbes)));
            map.put("qc_passed", qcPassed);
            map.put("advertised_tools", advertisedTools);
            map.put("tool_calls", toolCalls);
            map.put("schema_token_estimate", schemaTokenEstimate);
            map.put("transcript_token_estimate", transcriptTokenEstimate);
            return map;
        }
    }

    private static final class ConditionAggregator {
        private final String profile;
        private int advertisedTools;
        private final Counters totalCounters = new Counters();
        private int totalCalls = 0;
        private int totalSchemaTokens = 0;
        private int totalTranscriptTokens = 0;
        private int trackCount = 0;
        private int qcPassCount = 0;

        ConditionAggregator(String profile, int initialTools) {
            this.profile = profile;
            this.advertisedTools = initialTools;
        }

        void add(TrackOutcome outcome) {
            trackCount++;
            if (outcome.qcPassed) qcPassCount++;
            if (advertisedTools < 0) advertisedTools = outcome.advertisedTools;
            totalCounters.total += outcome.counters.total;
            totalCounters.correct += outcome.counters.correct;
            totalCounters.tp += outcome.counters.tp;
            totalCounters.fp += outcome.counters.fp;
            totalCounters.fn += outcome.counters.fn;
            totalCounters.tn += outcome.counters.tn;
            totalCounters.groundingProbes += outcome.counters.groundingProbes;
            totalCounters.entityErrors += outcome.counters.entityErrors;
            totalCounters.consistencyProbes += outcome.counters.consistencyProbes;
            totalCounters.inconsistencies += outcome.counters.inconsistencies;
            totalCalls += outcome.toolCalls;
            totalSchemaTokens += outcome.schemaTokenEstimate;
            totalTranscriptTokens += outcome.transcriptTokenEstimate;
        }

        Map<String, Object> summaryJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("profile", profile);
            map.put("advertised_tools", Math.max(0, advertisedTools));
            map.put("accuracy", round4(ratio(totalCounters.correct, totalCounters.total)));
            map.put("f1", round4(f1(totalCounters.tp, totalCounters.fp, totalCounters.fn)));
            map.put("eer", round4(ratio(totalCounters.entityErrors, totalCounters.groundingProbes)));
            map.put("lir", round4(ratio(totalCounters.inconsistencies, totalCounters.consistencyProbes)));
            map.put("qc_pass_rate", round4(ratio(qcPassCount, trackCount)));
            map.put("tool_calls", totalCalls);
            map.put("schema_token_estimate", Math.max(0, advertisedTools) == 0 ? 0
                    : totalSchemaTokens / trackCount);
            map.put("transcript_token_estimate", totalTranscriptTokens);
            return map;
        }
    }

    private static double ratio(int num, int den) {
        return den == 0 ? 0.0 : (double) num / den;
    }

    private static double f1(int tp, int fp, int fn) {
        int denom = 2 * tp + fp + fn;
        return denom == 0 ? 0.0 : (2.0 * tp) / denom;
    }

    private static double round4(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
