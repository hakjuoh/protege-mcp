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
import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** On-demand project RO-Crate generation command: {@code crate generate}. */
final class CliCrateCommand {

    private CliCrateCommand() {
    }

    /**
     * {@code crate generate --project FILE --ontology FILE [--created-at UTC]
     * [--description TEXT] [--qc skip|run] [--write] [--no-network] [--no-external]} —
     * on-demand project RO-Crate generation from a loaded ontology, preview by default with
     * drift detection; {@code --write} persists {@code ro-crate-metadata.json} and
     * {@code ro-crate-preview.html} after self-validation. Honors the explicit
     * {@code interoperability.ro_crate} opt-in.
     */
    static int crate(String[] args, PrintStream out) throws Exception {
        if (args.length < 2 || !"generate".equals(args[1])) {
            throw new IllegalArgumentException(
                    "usage: crate generate --project FILE --ontology FILE [--created-at UTC] "
                            + "[--description TEXT] [--attach FILE]... [--archive FILE] "
                            + "[--archive-format zip|bagit-zip] [--qc skip|run] [--write]");
        }
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--project", "--ontology", "--created-at", "--description", "--qc",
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
                ? io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                        .normalizeFormat(opts.values.get("--archive-format"))
                : null;
        List<String> attachedFiles = opts.multiValues.getOrDefault("--attach", List.of());
        // Bootstrap-tolerant: the manifest this command creates may not exist yet.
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
            var factory = new org.semanticweb.HermiT.ReasonerFactory();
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
                // Drift falls back to presence-only when the digest cannot be computed.
            }
        }
        ProjectCrateGenerator.DescriptionOverrides overrides =
                new ProjectCrateGenerator.DescriptionOverrides(
                        opts.values.get("--description"), Map.of(), false, Map.of());
        ProjectCrateService.GenerationOptions genOptions =
                new ProjectCrateService.GenerationOptions(
                        overrides, attachedFiles,
                        io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping
                                .PolicyFallback.none());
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
            Path archiveTarget = io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                    .resolveArchivePath(policy.projectRoot(), archiveArg);
            if (opts.flags.contains("--write")) {
                Path target = policy.projectRoot().resolve(generation.crate().version().metadataFile());
                List<Path> written = ProjectCrateService.write(generation, target);
                var archive = io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                        .writeArchive(generation, policy.projectRoot(), archiveTarget, archiveFormat);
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
}
