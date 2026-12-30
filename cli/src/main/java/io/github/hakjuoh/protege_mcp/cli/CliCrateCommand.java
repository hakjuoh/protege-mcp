package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.crate.FileDigest;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateInspector;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateManager;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateOntologyBridge;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * RO-Crate CLI commands: {@code crate inspect}, {@code crate validate}, {@code crate manage},
 * and {@code crate generate} (ontology project shortcut).
 */
final class CliCrateCommand {

    private CliCrateCommand() {
    }

    static int crate(String[] args, PrintStream out) throws Exception {
        if (args.length < 2) {
            throw usage();
        }
        return switch (args[1]) {
            case "inspect" -> inspect(args, out);
            case "validate" -> validate(args, out);
            case "manage" -> manage(args, out);
            case "generate" -> generate(args, out);
            default -> throw usage();
        };
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException(
                "usage: crate <inspect|validate|manage|generate> [options]");
    }

    private static int inspect(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--path", "--ontology", "--entity-type", "--limit"),
                Set.of("--entity-id"),
                Set.of("--include-graph"));
        Path cratePath = Path.of(CliSupport.required(opts, "--path"));
        OWLOntology ontology = loadOptionalOntology(opts.values.get("--ontology"));
        int limit = opts.values.containsKey("--limit")
                ? Integer.parseInt(opts.values.get("--limit")) : 100;
        RoCrateInspector.InspectOptions inspectOpts = new RoCrateInspector.InspectOptions(
                opts.flags.contains("--include-graph"),
                opts.multiValues.getOrDefault("--entity-id", List.of()),
                opts.values.get("--entity-type"),
                limit);
        Map<String, Object> result = RoCrateInspector.inspect(cratePath, inspectOpts, ontology);
        result.put("scope", "crate");
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return Boolean.TRUE.equals(result.get("found")) ? 0 : 1;
    }

    private static int validate(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--path", "--version", "--shacl", "--ontology", "--project", "--limit"),
                Set.of(),
                Set.of("--no-strict-files", "--check-ontology-terms", "--check-project-profile"));
        Path cratePath = Path.of(CliSupport.required(opts, "--path"));
        RoCrateVersion version = RoCrateToolArgs.parseVersion(opts.values.get("--version"));
        OWLOntology ontology = loadOptionalOntology(opts.values.get("--ontology"));
        ProjectPolicy policy = opts.values.containsKey("--project")
                ? ProjectPolicyLoader.loadForCrateBootstrap(
                        Path.of(opts.values.get("--project")), null, null, null, true)
                : null;
        int limit = opts.values.containsKey("--limit")
                ? Integer.parseInt(opts.values.get("--limit")) : 50;
        RoCrateInspector.ValidateOptions valOpts = new RoCrateInspector.ValidateOptions(
                version,
                !opts.flags.contains("--no-strict-files"),
                null,
                opts.values.get("--shacl"),
                opts.flags.contains("--check-ontology-terms"),
                true,
                opts.flags.contains("--check-project-profile"),
                limit);
        Map<String, Object> result = RoCrateInspector.validate(cratePath, valOpts, ontology, policy);
        result.put("scope", "crate");
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return Boolean.TRUE.equals(result.get("valid")) ? 0 : 1;
    }

    private static int manage(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--path", "--mode", "--version", "--root-id", "--name", "--description",
                        "--license", "--main-entity", "--created-at", "--ontology", "--project",
                        "--overlay-profile", "--root-artifact", "--archive", "--archive-format"),
                Set.of("--attach", "--attach-recursive", "--profile", "--context"),
                Set.of("--bind-vocab", "--overlay", "--write", "--no-preview"));
        Path crateRoot = Path.of(CliSupport.required(opts, "--path")).toAbsolutePath().normalize();
        OWLOntology ontology = loadOptionalOntology(opts.values.get("--ontology"));
        ProjectPolicy policy = opts.values.containsKey("--project")
                ? ProjectPolicyLoader.loadForCrateBootstrap(
                        Path.of(opts.values.get("--project")), null, null, null, true)
                : null;

        Map<String, Object> rootProps = new LinkedHashMap<>();
        if (opts.values.containsKey("--name")) rootProps.put("name", opts.values.get("--name"));
        if (opts.values.containsKey("--description")) rootProps.put("description", opts.values.get("--description"));
        if (opts.values.containsKey("--license")) rootProps.put("license", opts.values.get("--license"));

        List<RoCrateManager.ProfileSpec> profiles = new ArrayList<>();
        for (String profId : opts.multiValues.getOrDefault("--profile", List.of())) {
            profiles.add(new RoCrateManager.ProfileSpec(profId, null, null, null, List.of()));
        }
        List<Object> contexts = new ArrayList<>(opts.multiValues.getOrDefault("--context", List.of()));
        List<RoCrateManager.AttachPathSpec> attachments = new ArrayList<>();
        for (String p : opts.multiValues.getOrDefault("--attach", List.of())) {
            attachments.add(new RoCrateManager.AttachPathSpec(
                    p, List.of(), null, null, null, null, null, null, Map.of(), false, true, null));
        }
        for (String p : opts.multiValues.getOrDefault("--attach-recursive", List.of())) {
            attachments.add(new RoCrateManager.AttachPathSpec(
                    p, List.of(), null, null, null, null, null, null, Map.of(), true, true, null));
        }

        RoCrateManager.Request request = new RoCrateManager.Request(
                crateRoot,
                opts.values.getOrDefault("--mode", "upsert"),
                RoCrateToolArgs.parseVersion(opts.values.get("--version")),
                opts.values.get("--root-id"),
                List.of(),
                opts.values.get("--created-at"),
                contexts,
                List.of(),
                profiles,
                false,
                opts.values.containsKey("--main-entity"),
                opts.values.get("--main-entity"),
                rootProps,
                List.of(),
                true,
                List.of(),
                true,
                attachments,
                opts.flags.contains("--bind-vocab")
                        ? RoCrateOntologyBridge.VocabularyBindingOptions.defaults() : null,
                opts.flags.contains("--overlay"),
                opts.values.getOrDefault("--overlay-profile", "project"),
                opts.values.get("--root-artifact"),
                true,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(),
                null,
                opts.flags.contains("--write"),
                !opts.flags.contains("--no-preview"),
                opts.values.get("--archive"),
                opts.values.get("--archive-format"));

        RoCrateManager.Outcome outcome = RoCrateManager.execute(
                request, ontology, null, policy, false);
        Map<String, Object> result = outcome.toMap(crateRoot);
        result.put("scope", "crate");
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return outcome.validation().valid() ? 0 : 1;
    }

    /**
     * {@code crate generate --project FILE --ontology FILE [--created-at UTC]
     * [--description TEXT] [--attach FILE]... [--archive FILE] [--archive-format zip|bagit-zip]
     * [--qc skip|run] [--write]} — ontology-project RO-Crate shortcut.
     */
    private static int generate(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--project", "--ontology", "--reasoner", "--created-at", "--description", "--qc",
                        "--archive", "--archive-format"),
                Set.of("--attach"),
                Set.of("--write", "--no-network", "--no-external"));
        Path policyPath = Path.of(CliSupport.required(opts, "--project"));
        Path ontologyPath = Path.of(CliSupport.required(opts, "--ontology"));
        String qcMode = opts.values.getOrDefault("--qc", "skip");
        if (!"skip".equals(qcMode) && !"run".equals(qcMode)) {
            throw new IllegalArgumentException("--qc must be 'skip' or 'run' (got '" + qcMode + "')");
        }
        String archiveArg = opts.values.get("--archive");
        String archiveFormat = archiveArg != null
                ? RoCrateArchivePackager.normalizeFormat(opts.values.get("--archive-format"))
                : null;
        List<String> attachedFiles = opts.multiValues.getOrDefault("--attach", List.of());
        ProjectPolicy policy = ProjectPolicyLoader.loadForCrateBootstrap(
                policyPath, null, null, null, true);
        if (!policy.valid()) {
            Map<String, Object> invalid = CliReportFormatter.policyResult(policy);
            invalid.put("scope", "crate");
            CliSupport.JSON.writeValue(out, invalid);
            out.println();
            return CliReportFormatter.exitFor(policy);
        }
        if (!ProjectCrateService.crateOptIn(policy)) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("scope", "crate");
            refused.put("opt_in", false);
            refused.put("error", "interoperability.ro_crate is not true in the project policy");
            CliSupport.JSON.writeValue(out, refused);
            out.println();
            return 2;
        }
        boolean noNetwork = opts.flags.contains("--no-network");
        boolean noExternal = opts.flags.contains("--no-external");
        List<String> unresolved = new ArrayList<>();
        if ((noNetwork || noExternal) && !Files.isRegularFile(ontologyPath)) {
            throw new IllegalArgumentException("--no-network/--no-external requires a local "
                    + "ontology file: " + ontologyPath);
        }
        OWLOntology ontology = CliDiffCommands.loadDocument(
                new CliDiffCommands.ResolvedOperand(ontologyPath, null, null),
                unresolved, true);

        ProjectQcReport qcReport = null;
        if ("run".equals(qcMode)) {
            FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(policyPath);
            var factory = io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                    .defaultRegistry()
                    .resolveForStartup(opts.values.get("--reasoner"), policy)
                    .factory();
            try (WorkspaceSnapshot snapshot = workspace.captureForCrateBootstrap()) {
                qcReport = HeadlessProjectQcService.runCaptured(workspace, snapshot, factory, 25,
                        LocalDate.now(ZoneOffset.UTC),
                        HeadlessProjectQcService.Options.defaults()).report();
            }
        }
        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology, qcReport);

        Map<String, FileDigest> artifactDigests = new LinkedHashMap<>();
        if (Files.isRegularFile(ontologyPath, LinkOption.NOFOLLOW_LINKS)) {
            try {
                FileDigest digest = FileDigest.compute(ontologyPath);
                String key = ontologyPath.getFileName().toString();
                if (policy.projectRoot() != null
                        && ontologyPath.toAbsolutePath().normalize()
                                .startsWith(policy.projectRoot().toAbsolutePath().normalize())) {
                    key = policy.projectRoot().toAbsolutePath().normalize()
                            .relativize(ontologyPath.toAbsolutePath().normalize())
                            .toString().replace('\\', '/');
                }
                artifactDigests.put(key, digest);
            } catch (IOException unreadable) {
                // Drift falls back to presence-only when digest cannot be computed.
            }
        }
        ProjectCrateGenerator.DescriptionOverrides overrides =
                new ProjectCrateGenerator.DescriptionOverrides(
                        opts.values.get("--description"), Map.of(), false, Map.of());
        ProjectCrateService.GenerationOptions genOptions =
                new ProjectCrateService.GenerationOptions(
                        overrides, attachedFiles, CrateMetadataMapping.PolicyFallback.none());
        ProjectCrateService.Generation generation = ProjectCrateService.generateWithOptions(
                snapshot, policy, null, null, null, opts.values.get("--created-at"),
                null, artifactDigests, List.of(), genOptions);
        Map<String, Object> result = generation.toMap();
        result.put("scope", "crate");
        result.put("qc_source", "run".equals(qcMode) ? "executed" : "skipped");
        result.put("wrote", false);
        if (archiveArg != null) {
            if (policy.projectRoot() == null) {
                throw new IllegalStateException("cannot archive crate: policy has no project root");
            }
            Path archiveTarget = RoCrateArchivePackager.resolveArchivePath(
                    policy.projectRoot(), archiveArg);
            if (opts.flags.contains("--write")) {
                Path target = policy.projectRoot().resolve(generation.crate().version().metadataFile());
                List<Path> written = ProjectCrateService.write(generation, target);
                var archive = RoCrateArchivePackager.writeArchive(
                        generation, policy.projectRoot(), archiveTarget, archiveFormat);
                result.put("wrote", true);
                result.put("written", written.stream().map(Path::toString).toList());
                result.put("archive", archive.toMap());
            } else {
                result.put("archive_preview", Map.of("path", archiveTarget.toString(),
                        "format", archiveFormat));
            }
        } else if (opts.flags.contains("--write")) {
            if (policy.projectRoot() == null) {
                throw new IllegalStateException("cannot write crate: policy has no project root");
            }
            Path target = policy.projectRoot().resolve(generation.crate().version().metadataFile());
            List<Path> written = ProjectCrateService.write(generation, target);
            result.put("wrote", true);
            result.put("written", written.stream().map(Path::toString).toList());
        }
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return generation.validation().valid() ? 0 : 1;
    }

    private static OWLOntology loadOptionalOntology(String rawPath) throws Exception {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        List<String> unresolved = new ArrayList<>();
        return CliDiffCommands.loadDocument(
                new CliDiffCommands.ResolvedOperand(Path.of(rawPath), null, null),
                unresolved, true);
    }
}
