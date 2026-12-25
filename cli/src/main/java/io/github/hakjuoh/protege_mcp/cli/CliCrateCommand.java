package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService;
import io.github.hakjuoh.protege_mcp.core.io.BoundedFiles;
import io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** On-demand project RO-Crate generation command: {@code crate generate}. */
final class CliCrateCommand {

    private CliCrateCommand() {
    }

    /**
     * {@code crate generate --project FILE --ontology FILE [--created-at UTC] [--write]
     * [--no-network] [--no-external]} — on-demand project RO-Crate generation from a loaded
     * ontology, preview by default with drift detection; {@code --write} persists
     * {@code ro-crate-metadata.json} and {@code ro-crate-preview.html} after self-validation.
     * Honors the explicit {@code interoperability.ro_crate} opt-in.
     */
    static int crate(String[] args, PrintStream out) throws Exception {
        if (args.length < 2 || !"generate".equals(args[1])) {
            throw new IllegalArgumentException(
                    "usage: crate generate --project FILE --ontology FILE [--created-at UTC] [--write]");
        }
        CliSupport.Options opts = CliSupport.parse(Arrays.copyOfRange(args, 1, args.length),
                Set.of("--project", "--ontology", "--created-at"),
                Set.of("--write", "--no-network", "--no-external"));
        Path policyPath = Path.of(CliSupport.required(opts, "--project"));
        Path ontologyPath = Path.of(CliSupport.required(opts, "--ontology"));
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
        // Honor --no-network/--no-external: crate generation loads only the local
        // ontology document, so network access is never used; refuse remote
        // operands when either flag is set rather than silently ignoring them.
        if ((noNetwork || noExternal) && !Files.isRegularFile(ontologyPath)) {
            throw new IllegalArgumentException("--no-network/--no-external requires a local "
                    + "ontology file: " + ontologyPath);
        }
        OWLOntology ontology = CliDiffCommands.loadDocument(
                new CliDiffCommands.ResolvedOperand(ontologyPath, null, null),
                unresolved, true);
        // The ontology file was just loaded from disk; pass its bytes so drift can
        // verify real digests. The crate-relative key comes from the policy root when
        // the file sits under it, else the bare file name.
        Map<String, byte[]> artifactBytes = Map.of();
        if (Files.isRegularFile(ontologyPath, LinkOption.NOFOLLOW_LINKS)) {
            try {
                byte[] bytes = BoundedFiles.readBounded(
                        ontologyPath, VerifiedOntologyRoundTrip.MAX_ARTIFACT_BYTES,
                        false, "Ontology document");
                String key = ontologyPath.getFileName().toString();
                if (policy.projectRoot() != null
                        && ontologyPath.toAbsolutePath().normalize()
                                .startsWith(policy.projectRoot().toAbsolutePath().normalize())) {
                    key = policy.projectRoot().toAbsolutePath().normalize()
                            .relativize(ontologyPath.toAbsolutePath().normalize())
                            .toString().replace('\\', '/');
                }
                artifactBytes = Map.of(key, bytes);
            } catch (IOException unreadable) {
                // Drift falls back to presence-only when the bytes cannot be read.
            }
        }
        ProjectCrateService.Generation generation = ProjectCrateService.generate(
                ontology, null, policy, null, null, null,
                opts.values.get("--created-at"), null, artifactBytes);
        Map<String, Object> result = generation.toMap();
        result.put("scope", "crate");
        result.put("wrote", false);
        if (opts.flags.contains("--write")) {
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
