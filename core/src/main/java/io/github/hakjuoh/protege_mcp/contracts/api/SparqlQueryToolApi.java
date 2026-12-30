package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for executing SPARQL 1.1 read queries
 * ({@code sparql_query}).
 */
public interface SparqlQueryToolApi {

    @McpTool(
            tool = BuiltInTool.SPARQL_QUERY,
            title = "Sparql Query",
            description = "Run one or more SPARQL 1.1 queries over the active ontology and its "
                    + "imports closure, using an embedded Jena ARQ engine. Pass either 'query' "
                    + "(single query string) or 'queries' (array of up to 64 queries evaluated "
                    + "against one shared parsed RDF snapshot, returning {query_count, results}). "
                    + "Supports the read query forms SELECT, ASK, CONSTRUCT and DESCRIBE; SPARQL "
                    + "UPDATE and SERVICE are rejected (edits go through the write tools; no "
                    + "network access). Prefixes declared in the ontology (plus rdf/rdfs/owl/xsd) "
                    + "are auto-prepended, so queries can use them without their own PREFIX lines. "
                    + "By default queries see the ASSERTED triples; set include_inferred=true to "
                    + "first materialise the active reasoner's inferences (run_reasoner first). "
                    + "'limit' caps the rows (SELECT) or triples (CONSTRUCT/DESCRIBE) returned per "
                    + "query (default 1000).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SparqlQueryOutput sparqlQuery(SparqlQueryInput input);

    record SparqlQueryInput(
            @Param(description = "A single SPARQL 1.1 query (SELECT, ASK, CONSTRUCT, or DESCRIBE). Mutually exclusive with 'queries'.")
            String query,

            @Param(description = "Batch of 1-64 SPARQL 1.1 queries evaluated against a single shared RDF snapshot in one round trip. Mutually exclusive with 'query'.")
            List<String> queries,

            @JsonProperty("include_inferred")
            @Param(description = "Materialise the active reasoner's inferred axioms before querying (default false; requires a classified reasoner).")
            Boolean includeInferred,

            @Param(description = "Max rows (SELECT) or triples (CONSTRUCT/DESCRIBE) to return per query (default 1000).")
            Integer limit,

            @JsonProperty("timeout_ms")
            @Param(description = "Overall time budget in ms, covering both the snapshot/inference step and all query evaluations (default 120000).")
            Integer timeoutMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SparqlQueryOutput(
            @JsonProperty("query_type")
            @Param(description = "SPARQL query form (SELECT, ASK, CONSTRUCT, or DESCRIBE).")
            String queryType,

            @JsonProperty("boolean")
            @Param(description = "Boolean result for ASK queries.")
            Boolean booleanResult,

            @Param(description = "Projected variable names for SELECT queries.")
            List<String> vars,

            @Param(description = "Total rows or triples produced (or lower bound when count_exact=false).")
            Integer count,

            @JsonProperty("count_exact")
            @Param(description = "False when triple deduplication cap was reached and count is a lower bound.")
            Boolean countExact,

            @Param(description = "SELECT result binding rows.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> bindings,

            @Param(description = "Serialized Turtle graph for CONSTRUCT/DESCRIBE queries.")
            String turtle,

            @Param(description = "True when result rows or triples were truncated by limit.")
            Boolean truncated,

            @Param(description = "Number of rows or triples shown when truncated.")
            Integer shown,

            @JsonProperty("query_count")
            @Param(description = "Number of batch queries executed when 'queries' was passed.")
            Integer queryCount,

            @Param(description = "Per-query result objects when 'queries' was passed.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> results,

            @Param(description = "Optional snapshot or inference caveat note.")
            String note) {
    }
}
