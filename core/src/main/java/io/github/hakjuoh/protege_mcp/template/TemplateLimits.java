package io.github.hakjuoh.protege_mcp.template;

import java.util.ArrayList;
import java.util.List;

/** Shared resource bounds for template decoding, parsing, and compilation. */
public final class TemplateLimits {

    /** Maximum raw template source file size accepted by inspect/compile/preview/digest checks (8 MiB). */
    public static final long MAX_SOURCE_BYTES = 8L * 1024 * 1024;

    /** Maximum number of CSV/TSV records read from a tabular template. */
    public static final int MAX_RECORDS = 100_000;

    /** Maximum number of columns accepted in a tabular template. */
    public static final int MAX_COLUMNS = 1_000;

    /** Maximum total cells across all rows in a tabular template. */
    public static final int MAX_TOTAL_CELLS = 250_000;

    /** Maximum total split values across all cells in a template. */
    public static final int MAX_TOTAL_SPLIT_VALUES = 250_000;

    /** Maximum number of diagnostics retained per parse/compile pass. */
    public static final int MAX_DIAGNOSTICS = 1_000;

    /** Maximum number of compiled operations per compilation request. */
    public static final int MAX_OPERATIONS = 10_000;

    private TemplateLimits() {}

    /** Returns a mutable diagnostic list capped at {@link #MAX_DIAGNOSTICS} entries. */
    public static List<TemplateDiagnostic> newBoundedDiagnostics() {
        return new ArrayList<>(64) {
            @Override
            public boolean add(TemplateDiagnostic diagnostic) {
                if (diagnostic == null || size() >= MAX_DIAGNOSTICS) {
                    return false;
                }
                return super.add(diagnostic);
            }
        };
    }

    /** Appends {@code diagnostic} if {@code diagnostics} has not reached {@link #MAX_DIAGNOSTICS}. */
    public static boolean addDiagnostic(List<TemplateDiagnostic> diagnostics, TemplateDiagnostic diagnostic) {
        if (diagnostics == null || diagnostic == null) {
            return false;
        }
        if (diagnostics.size() >= MAX_DIAGNOSTICS) {
            return false;
        }
        diagnostics.add(diagnostic);
        return true;
    }
}
