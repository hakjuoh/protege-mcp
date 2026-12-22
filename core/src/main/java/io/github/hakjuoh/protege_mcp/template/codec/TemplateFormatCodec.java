package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;

/**
 * Pluggable bidirectional template format codec SPI.
 *
 * <p>Implementations translate between a concrete external template syntax (e.g. OTTR, ROBOT,
 * canonical Pattern IR, or future formats discovered via {@link java.util.ServiceLoader}) and
 * normalized change operations / {@link PatternBundle}.
 */
public interface TemplateFormatCodec {

    /** Canonical wire identifier (e.g. {@code "ottr"}, {@code "robot"}, {@code "pattern_ir"}). */
    String id();

    /** Human-readable format name. */
    String displayName();

    /** Case-insensitive accepted format aliases (e.g. {@code "ottr-1.0"}, {@code "robot-1.9"}). */
    Set<String> aliases();

    /** Lowercase file extensions including dot (e.g. {@code ".stottr"}, {@code ".tsv"}). */
    Set<String> fileExtensions();

    /** Declarative capability profile of this codec. */
    FormatCapabilities capabilities();

    /** Inspect a template without modifying any ontology. */
    TemplateInspection inspect(TemplateSourceInput input, TemplateContext context);

    /** Compile a template into deterministic normalized change operations. */
    TemplateCompiler.Result compile(TemplateSourceInput input, TemplateContext context, int maxOperations);

    /** Emit a {@link PatternBundle} into this format, failing closed on unsupported features. */
    TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options);

    /**
     * Parse an input in this format into a canonical {@link PatternBundle} for cross-format
     * conversion. Returns {@link Optional#empty()} and appends diagnostics when the input uses
     * format-specific features that cannot be represented losslessly as a {@link PatternBundle}.
     */
    Optional<PatternBundle> toPatternBundle(
            TemplateSourceInput input,
            TemplateContext context,
            List<TemplateDiagnostic> diagnostics);
}
