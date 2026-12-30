package io.github.hakjuoh.protege_mcp.contracts.schema;

/**
 * Reusable Jackson {@link com.fasterxml.jackson.annotation.JsonView} marker hierarchy for
 * contextual schema projections.
 *
 * <p>Components without {@code @JsonView} are always included. Components annotated with
 * {@code @JsonView(V.class)} are included when the active view passed to
 * {@link RecordSchemaGenerator} is assignable to {@code V}.
 */
public interface SchemaViews {

    /** Baseline projection shared across all runtimes. */
    interface Base {}

    /** Projection for environments where callers may supply per-call policy paths. */
    interface DynamicPolicy extends Base {}
}
