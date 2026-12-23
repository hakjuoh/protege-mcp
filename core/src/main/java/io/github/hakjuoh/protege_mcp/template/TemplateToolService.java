package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.contracts.JsonMaps;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.OttrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.PatternIrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatRegistry;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateInspection;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.verify.TemplateOntologyMatcher;
import io.github.hakjuoh.protege_mcp.template.verify.TemplateRoundTripVerifier;

/**
 * Shared orchestration for bidirectional template export, inspection, verification, and
 * compilation across live Protégé tools, headless {@code stdio}, and the standalone CLI.
 */
public final class TemplateToolService {

    private TemplateToolService() {
    }

    public record InspectResult(Map<String, Object> response, boolean valid) {
    }

    public record CompileResult(Map<String, Object> response, boolean compiled) {
    }

    public record ExportResult(Map<String, Object> response, boolean exported) {
    }

    public record ExportTarget(
            String formatArg,
            EmitOptions options,
            String outputArg,
            Path outputResolved,
            String instancesOutputArg,
            Path instancesOutputResolved) {
    }

    private record PlannedWrite(
            String argPath,
            Path resolvedPath,
            byte[] bytes,
            List<String> targetWrittenPaths) {
    }

    public static final class ArtifactExistsException extends IOException {
        private static final long serialVersionUID = 1L;
        private final Map<String, Object> details;

        ArtifactExistsException(String message, Map<String, Object> details, Throwable cause) {
            super(message, cause);
            this.details = details;
        }

        public Map<String, Object> details() {
            return details;
        }
    }

    public static Map<String, String> policyPrefixes(ProjectPolicy policy) {
        if (policy == null || policy.effective() == null) {
            return Map.of();
        }
        return new LinkedHashMap<>(JsonMaps.stringMap(policy.effective(), "prefixes"));
    }

    public static TemplateDocument parse(byte[] bytes, String sourcePath, String formatArg) {
        TemplateProfile profile = TemplateProfile.resolve(formatArg, sourcePath);
        return profile == TemplateProfile.OTTR_1_0
                ? OttrTemplateParser.parse(bytes, sourcePath)
                : RobotTemplateParser.parse(bytes, sourcePath);
    }

    /** Legacy convenience overload used by CLI and unit tests. */
    public static InspectResult inspect(String sourceArg, byte[] bytes, String sourcePath,
            String formatArg, Map<String, String> prefixMap) {
        return inspect(
                TemplateSourceInput.fromBytes(sourceArg != null ? sourceArg : sourcePath, bytes),
                formatArg,
                TemplateContext.of(prefixMap),
                false);
    }

    public static InspectResult inspect(
            TemplateSourceInput input,
            String formatArg,
            TemplateContext context,
            boolean verifyAgainstOntology) {
        TemplateFormatCodec codec = TemplateFormatRegistry.defaults().resolve(formatArg, input);
        TemplateInspection inspected = codec.inspect(input, context);
        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(inspected.diagnostics());

        TemplateRoundTripVerifier.VerificationReport verification = null;
        if (verifyAgainstOntology && inspected.valid() && context.activeOntology() != null) {
            verification = TemplateRoundTripVerifier.verify(context.activeOntology(),
                    inspected.compiled().operations());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", input.sourceLabel());
        result.put("format", inspected.formatId());
        result.put("template_digest", inspected.templateDigest());
        result.put("library_digests", inspected.libraryDigests());
        result.put("valid", inspected.valid());
        result.put("row_count", inspected.rowCount());
        result.put("column_count", inspected.columnCount());
        result.put("columns", inspected.columns());
        result.put("templates", inspected.templates());
        result.put("entity_count", inspected.entityCount());
        result.put("axiom_count", inspected.axiomCount());
        result.put("axiom_type_counts", inspected.axiomTypeCounts());
        result.put("prefix_map", inspected.prefixMap());
        result.put("capabilities", inspected.capabilities().toMap());
        result.put("verification", verification == null ? null : verification.toMap());
        result.put("diagnostics", rendered.diagnostics());
        result.put("diagnostics_truncated", rendered.truncated());
        return new InspectResult(result, inspected.valid());
    }

    public static ExportResult export(
            TemplateSourceInput sourceInput,
            String fromFormatArg,
            String targetFormatArg,
            TemplateContext context,
            EmitOptions options,
            List<String> extractEntities,
            String extractRootClass,
            boolean extractIncludeImports,
            boolean extractRequested,
            Boolean verifyAgainstOntology,
            Path projectRoot,
            String outputArg,
            Path outputResolved,
            String instancesOutputArg,
            Path instancesOutputResolved) throws IOException {
        return export(sourceInput, fromFormatArg, targetFormatArg, context, options,
                extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                verifyAgainstOntology, projectRoot, outputArg, outputResolved,
                instancesOutputArg, instancesOutputResolved, false);
    }

    public static ExportResult export(
            TemplateSourceInput sourceInput,
            String fromFormatArg,
            String targetFormatArg,
            TemplateContext context,
            EmitOptions options,
            List<String> extractEntities,
            String extractRootClass,
            boolean extractIncludeImports,
            boolean extractRequested,
            Boolean verifyAgainstOntology,
            Path projectRoot,
            String outputArg,
            Path outputResolved,
            String instancesOutputArg,
            Path instancesOutputResolved,
            boolean overwrite) throws IOException {
        TemplateFormatRegistry registry = TemplateFormatRegistry.defaults();
        TemplateFormatCodec targetCodec = registry.require(targetFormatArg);

        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        PatternBundle bundle = resolveSourceBundle(sourceInput, fromFormatArg, registry, context, diagnostics);
        if (bundle == null) {
            return failedExport(targetCodec, diagnostics);
        }

        TemplateOntologyMatcher.ExtractionResult extraction = maybeExtractInstances(
                bundle, context, extractEntities, extractRootClass, extractIncludeImports, extractRequested);
        if (extraction != null && !extraction.instances().isEmpty()) {
            bundle = bundle.withInstances(extraction.instances());
        }

        ExportTarget target = new ExportTarget(targetFormatArg, options,
                outputArg, outputResolved, instancesOutputArg, instancesOutputResolved);
        List<PlannedWrite> plannedWrites = new ArrayList<>();
        Map<String, Object> result = prepareSingleExportTarget(
                bundle, target, targetCodec, context, extraction, verifyAgainstOntology,
                projectRoot, diagnostics, true, plannedWrites);
        commitPlannedWrites(projectRoot, plannedWrites, overwrite);
        return new ExportResult(result, Boolean.TRUE.equals(result.get("exported")));
    }

    public static ExportResult exportBatch(
            TemplateSourceInput sourceInput,
            String fromFormatArg,
            List<ExportTarget> targets,
            TemplateContext context,
            List<String> extractEntities,
            String extractRootClass,
            boolean extractIncludeImports,
            boolean extractRequested,
            Boolean verifyAgainstOntology,
            Path projectRoot) throws IOException {
        return exportBatch(sourceInput, fromFormatArg, targets, context,
                extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                verifyAgainstOntology, projectRoot, false);
    }

    public static ExportResult exportBatch(
            TemplateSourceInput sourceInput,
            String fromFormatArg,
            List<ExportTarget> targets,
            TemplateContext context,
            List<String> extractEntities,
            String extractRootClass,
            boolean extractIncludeImports,
            boolean extractRequested,
            Boolean verifyAgainstOntology,
            Path projectRoot,
            boolean overwrite) throws IOException {
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("At least one export target is required.");
        }
        TemplateFormatRegistry registry = TemplateFormatRegistry.defaults();
        List<TemplateFormatCodec> codecs = new ArrayList<>(targets.size());
        for (ExportTarget t : targets) {
            codecs.add(registry.require(t.formatArg()));
        }

        List<TemplateDiagnostic> sharedDiagnostics = TemplateLimits.newBoundedDiagnostics();
        PatternBundle bundle = resolveSourceBundle(sourceInput, fromFormatArg, registry, context, sharedDiagnostics);
        if (bundle == null) {
            ExportResult failed = failedExport(codecs.get(0), sharedDiagnostics);
            Map<String, Object> body = new LinkedHashMap<>(failed.response());
            body.put("format", "multi");
            body.put("exported_count", 0);
            body.put("failed_count", targets.size());
            body.put("results", List.of());
            return new ExportResult(body, false);
        }

        TemplateOntologyMatcher.ExtractionResult extraction = maybeExtractInstances(
                bundle, context, extractEntities, extractRootClass, extractIncludeImports, extractRequested);
        if (extraction != null && !extraction.instances().isEmpty()) {
            bundle = bundle.withInstances(extraction.instances());
        }

        // Phase 1: Emit and verify all targets in memory; collect all planned writes without touching disk.
        List<Map<String, Object>> results = new ArrayList<>(targets.size());
        List<PlannedWrite> plannedWrites = new ArrayList<>();
        List<String> allUnsupported = new ArrayList<>();
        List<TemplateDiagnostic> allDiagnostics = TemplateLimits.newBoundedDiagnostics();
        allDiagnostics.addAll(sharedDiagnostics);
        StringBuilder digestInput = new StringBuilder();
        int exportedCount = 0;
        int failedCount = 0;
        boolean anyReviewRequired = extraction != null
                && (!extraction.unmatchedEntities().isEmpty()
                        || !extraction.partialMatches().isEmpty()
                        || extraction.matchedEntities().size() < 2);

        for (int i = 0; i < targets.size(); i++) {
            ExportTarget target = targets.get(i);
            TemplateFormatCodec codec = codecs.get(i);
            List<TemplateDiagnostic> targetDiags = TemplateLimits.newBoundedDiagnostics();
            Map<String, Object> item = prepareSingleExportTarget(
                    bundle, target, codec, context, extraction, verifyAgainstOntology,
                    projectRoot, targetDiags, false, plannedWrites);
            results.add(item);
            if (Boolean.TRUE.equals(item.get("exported"))) {
                exportedCount++;
            } else {
                failedCount++;
            }
            if (Boolean.TRUE.equals(item.get("review_required"))) {
                anyReviewRequired = true;
            }
            if (item.get("unsupported_features") instanceof List<?> uf) {
                for (Object u : uf) allUnsupported.add(codec.id() + ": " + u);
            }
            allDiagnostics.addAll(targetDiags);
            digestInput.append(codec.id()).append(':').append(item.get("template_digest")).append('\n');
        }

        // Phase 2: Pre-validate EVERY destination across all targets BEFORE writing a single byte.
        List<String> allWrittenPaths = commitPlannedWrites(projectRoot, plannedWrites, overwrite);

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(allDiagnostics);
        boolean anyExported = exportedCount > 0;
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("exported", anyExported);
        response.put("format", "multi");
        response.put("exported_count", exportedCount);
        response.put("failed_count", failedCount);
        response.put("template_text", "");
        response.put("instances_text", null);
        response.put("template_digest", TemplateSource.sha256Hex(
                digestInput.toString().getBytes(StandardCharsets.UTF_8)));
        response.put("instances_digest", null);
        response.put("written_paths", allWrittenPaths);
        response.put("capabilities", codecs.get(0).capabilities().toMap());
        response.put("extraction_summary", extraction == null ? null : extraction.summaryMap());
        response.put("verification", null);
        response.put("unsupported_features", allUnsupported);
        response.put("diagnostics", rendered.diagnostics());
        response.put("diagnostics_truncated", rendered.truncated());
        response.put("review_required", anyReviewRequired || failedCount > 0);
        response.put("results", results);
        return new ExportResult(response, anyExported);
    }

    private static List<String> commitPlannedWrites(
            Path projectRoot, List<PlannedWrite> plannedWrites, boolean overwrite) throws IOException {
        if (projectRoot == null || plannedWrites.isEmpty()) {
            return List.of();
        }
        Set<Path> seen = new LinkedHashSet<>();
        List<String> existing = new ArrayList<>();
        for (PlannedWrite pw : plannedWrites) {
            Path norm = pw.resolvedPath().toAbsolutePath().normalize();
            if (!seen.add(norm)) {
                throw new IllegalArgumentException(
                        "Duplicate export destination path in batch: " + pw.argPath());
            }
            if (TemplateArtifactWriter.existsAtDestination(projectRoot, pw.resolvedPath()) && !overwrite) {
                existing.add(pw.argPath());
            }
        }
        if (!existing.isEmpty()) {
            String first = existing.get(0);
            String msg = existing.size() == 1
                    ? "Export destination already exists: " + first
                            + ". Pass overwrite=true to replace it."
                    : "Export destination already exists: " + first
                            + " (and " + (existing.size() - 1) + " more). Pass overwrite=true to replace existing files.";
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("artifact_path", first);
            details.put("existing_paths", existing);
            details.put("effects_prevented", true);
            throw new ArtifactExistsException(msg, details, new FileAlreadyExistsException(first));
        }

        List<String> written = new ArrayList<>(plannedWrites.size());
        for (PlannedWrite pw : plannedWrites) {
            try {
                TemplateArtifactWriter.write(projectRoot, pw.resolvedPath(), pw.bytes(), overwrite);
                pw.targetWrittenPaths().add(pw.argPath());
                written.add(pw.argPath());
            } catch (FileAlreadyExistsException exists) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("artifact_path", pw.argPath());
                details.put("existing_paths", List.of(pw.argPath()));
                details.put("effects_prevented", written.isEmpty());
                throw new ArtifactExistsException(
                        "Export destination already exists: " + pw.argPath()
                                + ". Pass overwrite=true to replace it.",
                        details, exists);
            }
        }
        return written;
    }

    private static PatternBundle resolveSourceBundle(
            TemplateSourceInput sourceInput,
            String fromFormatArg,
            TemplateFormatRegistry registry,
            TemplateContext context,
            List<TemplateDiagnostic> diagnostics) {
        PatternBundle bundle;
        if (sourceInput.inlineBundle() != null) {
            bundle = sourceInput.inlineBundle();
        } else {
            TemplateFormatCodec sourceCodec = registry.resolve(fromFormatArg, sourceInput);
            Optional<PatternBundle> converted = sourceCodec.toPatternBundle(sourceInput, context, diagnostics);
            bundle = converted.orElse(null);
        }
        if (bundle == null) {
            return null;
        }
        PatternIrFormatCodec.validateAxioms(bundle, diagnostics);
        if (diagnostics.stream().anyMatch(d -> d.severity() == FindingSeverity.ERROR)) {
            return null;
        }
        return bundle;
    }

    private static TemplateOntologyMatcher.ExtractionResult maybeExtractInstances(
            PatternBundle bundle,
            TemplateContext context,
            List<String> extractEntities,
            String extractRootClass,
            boolean extractIncludeImports,
            boolean extractRequested) {
        if (!extractRequested || context.activeOntology() == null) {
            return null;
        }
        return TemplateOntologyMatcher.extractInstances(
                context.activeOntology(), bundle, context.prefixes(),
                extractEntities, extractRootClass, extractIncludeImports);
    }

    private static ExportResult failedExport(TemplateFormatCodec targetCodec, List<TemplateDiagnostic> diagnostics) {
        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(diagnostics);
        Map<String, Object> failed = new LinkedHashMap<>();
        failed.put("exported", false);
        failed.put("format", targetCodec.id());
        failed.put("template_text", "");
        failed.put("instances_text", null);
        failed.put("template_digest", TemplateSource.sha256Hex(new byte[0]));
        failed.put("instances_digest", null);
        failed.put("written_paths", List.of());
        failed.put("capabilities", targetCodec.capabilities().toMap());
        failed.put("extraction_summary", null);
        failed.put("verification", null);
        failed.put("unsupported_features", List.of());
        failed.put("diagnostics", rendered.diagnostics());
        failed.put("diagnostics_truncated", rendered.truncated());
        failed.put("review_required", true);
        return new ExportResult(failed, false);
    }

    private static Map<String, Object> prepareSingleExportTarget(
            PatternBundle bundle,
            ExportTarget target,
            TemplateFormatCodec targetCodec,
            TemplateContext context,
            TemplateOntologyMatcher.ExtractionResult extraction,
            Boolean verifyAgainstOntology,
            Path projectRoot,
            List<TemplateDiagnostic> diagnostics,
            boolean includeExtractionSummary,
            List<PlannedWrite> plannedWrites) {
        EmitOptions options = target.options() == null ? EmitOptions.defaults() : target.options();
        TemplateEmission emitted = targetCodec.emit(bundle, context, options);
        diagnostics.addAll(emitted.diagnostics());

        TemplateRoundTripVerifier.VerificationReport verification = null;
        boolean shouldVerify = verifyAgainstOntology != null ? verifyAgainstOntology
                : (!bundle.instances().isEmpty() && context.activeOntology() != null);
        if (emitted.success() && shouldVerify && context.activeOntology() != null) {
            TemplateCompiler.Result rtCompiled = compileEmittedForVerification(
                    targetCodec, emitted, options, context);
            if (rtCompiled.success()) {
                verification = TemplateRoundTripVerifier.verify(context.activeOntology(),
                        rtCompiled.operations());
            } else {
                diagnostics.addAll(rtCompiled.diagnostics());
            }
        }

        List<String> writtenPaths = new ArrayList<>();
        if (emitted.success() && projectRoot != null) {
            if (target.outputResolved() != null && target.outputArg() != null) {
                plannedWrites.add(new PlannedWrite(
                        target.outputArg(), target.outputResolved(),
                        emitted.templateText().getBytes(StandardCharsets.UTF_8), writtenPaths));
            }
            if (target.instancesOutputResolved() != null && target.instancesOutputArg() != null
                    && emitted.instancesText() != null) {
                plannedWrites.add(new PlannedWrite(
                        target.instancesOutputArg(), target.instancesOutputResolved(),
                        emitted.instancesText().getBytes(StandardCharsets.UTF_8), writtenPaths));
            }
        }

        if (emitted.success()) {
            addEntitySupportDiagnostics(diagnostics, verification, extraction);
        }

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(diagnostics);
        boolean hasErrorDiagnostic = diagnostics.stream()
                .anyMatch(d -> d.severity() == FindingSeverity.ERROR);
        boolean reviewRequired = !emitted.success()
                || hasErrorDiagnostic
                || !emitted.unsupportedFeatures().isEmpty()
                || (verification != null && verification.reviewRequired())
                || (extraction != null && (!extraction.unmatchedEntities().isEmpty()
                        || !extraction.partialMatches().isEmpty()
                        || extraction.matchedEntities().size() < 2));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exported", emitted.success());
        result.put("format", targetCodec.id());
        result.put("template_text", emitted.templateText());
        result.put("instances_text", emitted.instancesText());
        result.put("template_digest", emitted.templateDigest());
        result.put("instances_digest", emitted.instancesDigest());
        result.put("written_paths", writtenPaths);
        result.put("capabilities", targetCodec.capabilities().toMap());
        if (includeExtractionSummary) {
            result.put("extraction_summary", extraction == null ? null : extraction.summaryMap());
        }
        result.put("verification", verification == null ? null : verification.toMap());
        result.put("unsupported_features", emitted.unsupportedFeatures());
        result.put("diagnostics", rendered.diagnostics());
        result.put("diagnostics_truncated", rendered.truncated());
        result.put("review_required", reviewRequired);
        return result;
    }

    private static void addEntitySupportDiagnostics(
            List<TemplateDiagnostic> diagnostics,
            TemplateRoundTripVerifier.VerificationReport verification,
            TemplateOntologyMatcher.ExtractionResult extraction) {
        if (verification != null) {
            if (verification.verifiedEntities() == 1) {
                String msg;
                if (verification.unverifiedSiblingCount() > 0) {
                    msg = "Template verified against only 1 entity ("
                            + verification.unverifiedSiblingCount()
                            + " unverified sibling class(es) share its asserted parent(s)).";
                } else if (extraction != null && extraction.candidateCount() > 1) {
                    msg = "Template verified against only 1 of "
                            + extraction.candidateCount() + " candidate entities.";
                } else {
                    msg = "Template verified against only 1 entity.";
                }
                diagnostics.add(TemplateDiagnostic.warning(
                        "single_entity_pattern", msg, 0, 0, null, null, null));
            } else if (verification.verifiedEntities() == 0) {
                diagnostics.add(TemplateDiagnostic.warning(
                        "no_matched_entities",
                        "Template verification matched 0 entities in the active ontology.",
                        0, 0, null, null, null));
            }
            return;
        }
        if (extraction != null) {
            int matched = extraction.matchedEntities().size();
            if (matched == 1) {
                String msg = extraction.candidateCount() > 1
                        ? "Template extraction matched only 1 of "
                                + extraction.candidateCount() + " candidate entities."
                        : "Template extraction matched only 1 entity.";
                diagnostics.add(TemplateDiagnostic.warning(
                        "single_entity_pattern", msg, 0, 0, null, null, null));
            } else if (matched == 0) {
                diagnostics.add(TemplateDiagnostic.warning(
                        "no_matched_entities",
                        "Template extraction matched 0 entities in the active ontology.",
                        0, 0, null, null, null));
            }
        }
    }

    private static TemplateCompiler.Result compileEmittedForVerification(
            TemplateFormatCodec codec,
            TemplateEmission emitted,
            EmitOptions options,
            TemplateContext context) {
        if (OttrFormatCodec.ID.equals(codec.id()) && emitted.instancesText() != null) {
            String instName = EmitOptions.INSTANCES_TABULAR.equals(options.instanceFormat())
                    ? "emitted-instances.tsv" : "emitted-instances.stottr";
            TemplateSourceInput rtInput = TemplateSourceInput.fromInlineText(
                    instName, emitted.instancesText(),
                    List.of(TemplateLibrarySource.fromInline("emitted-def.stottr", emitted.templateText())));
            return codec.compile(rtInput, context, TemplateCompiler.DEFAULT_MAX_OPERATIONS);
        }
        String label = switch (codec.id()) {
            case "robot" -> EmitOptions.DELIM_CSV.equals(options.delimiter()) ? "emitted.csv" : "emitted.tsv";
            case "ottr" -> "emitted.stottr";
            default -> "emitted.yaml";
        };
        return codec.compile(TemplateSourceInput.fromInlineText(label, emitted.templateText(), List.of()),
                context, TemplateCompiler.DEFAULT_MAX_OPERATIONS);
    }

    /** CLI offline compile helper (supports external libraries via {@link TemplateFormatRegistry}). */
    public static CompileResult compile(String sourceArg, byte[] bytes, String sourcePath,
            String formatArg, Map<String, String> prefixMap, int limit, boolean dryRun,
            String outputArg, Path projectRoot, Path outputResolved) throws IOException {
        return compile(
                TemplateSourceInput.fromBytes(sourceArg != null ? sourceArg : sourcePath, bytes),
                formatArg, TemplateContext.of(prefixMap), limit, dryRun, outputArg, projectRoot, outputResolved);
    }

    public static CompileResult compile(
            TemplateSourceInput input,
            String formatArg,
            TemplateContext context,
            int limit,
            boolean dryRun,
            String outputArg,
            Path projectRoot,
            Path outputResolved) throws IOException {
        TemplateFormatCodec codec = TemplateFormatRegistry.defaults().resolve(formatArg, input);
        TemplateCompiler.Result compiled = codec.compile(input, context, limit);

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
        List<Map<String, Object>> diagnostics = rendered.diagnostics();
        boolean writeArtifact = !dryRun && outputArg != null && compiled.success();
        TemplatePlanExport.Prepared exported = TemplatePlanExport.prepare(
                input.sourceLabel(), compiled.profile(), compiled.templateDigest(), compiled, writeArtifact);

        String writtenArtifactPath = null;
        if (writeArtifact) {
            try {
                TemplateArtifactWriter.write(projectRoot, outputResolved, exported.artifactBytes());
            } catch (FileAlreadyExistsException exists) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("source", input.sourceLabel());
                details.put("format", codec.id());
                details.put("template_digest", compiled.templateDigest());
                details.put("compiler_version", compiled.compilerVersion());
                details.put("plan_fingerprint", exported.planFingerprint());
                details.put("row_count", compiled.rowCount());
                details.put("entity_count", compiled.generatedEntityCount());
                details.put("axiom_count", compiled.generatedAxiomCount());
                details.put("diagnostics", diagnostics);
                details.put("diagnostics_truncated", rendered.truncated());
                details.put("artifact_path", outputArg);
                details.put("effects_prevented", true);
                throw new ArtifactExistsException(
                        "Compiled artifact destination already exists: " + outputArg, details, exists);
            }
            writtenArtifactPath = outputArg;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", input.sourceLabel());
        result.put("format", codec.id());
        result.put("template_digest", compiled.templateDigest());
        result.put("compiled", compiled.success());
        result.put("compiler_version", compiled.compilerVersion());
        result.put("plan_fingerprint", exported.planFingerprint());
        result.put("row_count", compiled.rowCount());
        result.put("entity_count", compiled.generatedEntityCount());
        result.put("axiom_count", compiled.generatedAxiomCount());
        result.put("operations", exported.inlineOperations());
        result.put("operations_truncated", exported.operationsTruncated());
        result.put("axiom_type_counts", compiled.axiomTypeCounts());
        if (writtenArtifactPath != null) {
            result.put("artifact_path", writtenArtifactPath);
        }
        result.put("diagnostics", diagnostics);
        result.put("diagnostics_truncated", rendered.truncated());
        return new CompileResult(result, compiled.success());
    }
}
