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
 * Shared Live + Headless MCP tool contracts for SPARQL authoring helpers
 * ({@code sparql_schema}, {@code sparql_validate}).
 */
public interface SparqlAuthoringToolApi {

    @McpTool(
            tool = BuiltInTool.SPARQL_SCHEMA,
            title = "Sparql Schema",
            description = "Discover the queryable vocabulary for AUTHORING a SPARQL query over the "
                    + "active ontology (its imports closure by default — the same graph "
                    + "sparql_query sees). Returns the prefix map (plus a ready-to-paste PREFIX "
                    + "block), and capped, sorted lists of classes, object/data properties (with "
                    + "their domains and ranges), named individuals and datatypes — each with a "
                    + "CURIE and full IRI — and a set of ready-to-run example queries built from "
                    + "the ontology's own terms. Use 'keyword' to focus on a sub-topic. "
                    + "sparql_query auto-prepends these prefixes, so you can use the CURIEs "
                    + "directly. This is asserted structure; for reasoner-derived triples query "
                    + "with include_inferred=true.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SparqlSchemaOutput sparqlSchema(SparqlSchemaInput input);

    @McpTool(
            tool = BuiltInTool.SPARQL_VALIDATE,
            title = "Sparql Validate",
            description = "Check a SPARQL query BEFORE running it (it is parsed, not executed, "
                    + "unless dry_run=true). Reports whether it parses, the query form, the "
                    + "projected variables, and whether sparql_query would accept it ('executable' "
                    + "— a read query with no SERVICE). The ontology's prefixes are auto-prepended "
                    + "just as sparql_query does, so a query that uses declared CURIEs validates "
                    + "without its own PREFIX lines. 'unknown_terms' lists IRIs used in the query "
                    + "(graph patterns, property paths, VALUES, CONSTRUCT template, DESCRIBE "
                    + "targets) that are NOT declared in the ontology — usually a typo or a term "
                    + "from another vocabulary; catch these before running. A syntax error is "
                    + "reported as valid=false with the engine's message, not as a tool error. Set "
                    + "dry_run=true to also run it with a small LIMIT and return a sample.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SparqlValidateOutput sparqlValidate(SparqlValidateInput input);

    // ---- Inputs ----

    record SparqlSchemaInput(
            @Param(description = "Only include classes/properties/individuals whose label or IRI contains this text (case-insensitive).")
            String keyword,

            @Param(description = "Max items per list (default 100).")
            Integer limit,

            @JsonProperty("include_imports")
            @Param(description = "Include terms from the imports closure (default true; sparql_query queries the closure).")
            Boolean includeImports,

            @JsonProperty("include_individuals")
            @Param(description = "Include a sample of named individuals (default true).")
            Boolean includeIndividuals,

            @JsonProperty("include_examples")
            @Param(description = "Include example queries grounded in the ontology's own terms (default true).")
            Boolean includeExamples,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms for gathering the vocabulary (default 120000).")
            Integer timeoutMs) {
    }

    record SparqlValidateInput(
            @Param(required = true, description = "The SPARQL query to check.")
            String query,

            @JsonProperty("dry_run")
            @Param(description = "Also execute the query with a small LIMIT to confirm it runs and return a sample of results (default false).")
            Boolean dryRun,

            @JsonProperty("sample_limit")
            @Param(description = "Rows/triples to return when dry_run=true (default 5).")
            Integer sampleLimit,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget for the dry run in ms (default 120000).")
            Integer timeoutMs) {
    }

    // ---- Outputs ----

    record SparqlActiveOntologyOutput(
            @JsonProperty("ontology_iri")
            @Param(required = true, nullable = true, description = "Active ontology IRI, or null if anonymous.")
            String ontologyIri,

            @JsonProperty("version_iri")
            @Param(required = true, nullable = true, description = "Active ontology version IRI, or null.")
            String versionIri,

            @Param(required = true, description = "Queried vocabulary scope ('imports_closure' or 'active').")
            String scope) {
    }

    record SparqlExampleOutput(
            @Param(required = true, description = "Short title describing the example query.")
            String title,

            @Param(required = true, description = "Ready-to-run SPARQL query text.")
            String query) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SparqlSchemaOutput(
            @JsonProperty("active_ontology")
            @Param(required = true, description = "Active ontology identity and queried scope.")
            SparqlActiveOntologyOutput activeOntology,

            @Param(required = true, description = "Full signature entity counts by category.")
            Map<String, Integer> counts,

            @Param(description = "Keyword-matched entity counts by category when 'keyword' was supplied.")
            Map<String, Integer> matched,

            @Param(required = true, description = "Prefix name to namespace IRI map auto-prepended by sparql_query.")
            Map<String, String> prefixes,

            @JsonProperty("prefix_lines")
            @Param(required = true, description = "Ready-to-paste SPARQL PREFIX declarations.")
            String prefixLines,

            @JsonProperty("named_graphs")
            @Param(description = "Named graph IRIs available for GRAPH ?g queries.")
            List<String> namedGraphs,

            @Param(required = true, description = "Sampled named class references with CURIE, IRI, and display label.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> classes,

            @JsonProperty("object_properties")
            @Param(required = true, description = "Sampled object property references with domains and ranges.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> objectProperties,

            @JsonProperty("data_properties")
            @Param(required = true, description = "Sampled data property references with domains and ranges.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> dataProperties,

            @Param(description = "Sampled named individual references with asserted types.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> individuals,

            @Param(required = true, description = "Sampled custom datatype references.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> datatypes,

            @Param(description = "Ready-to-run example SPARQL queries grounded in this ontology.")
            List<SparqlExampleOutput> examples,

            @Param(description = "Applied keyword filter when supplied.")
            String keyword,

            @Param(description = "Omitted item counts per category when capped by limit.")
            Map<String, Integer> truncated,

            @Param(required = true, description = "Usage and prefix caveat notes.")
            String note) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SparqlValidateOutput(
            @Param(required = true, description = "True when the query parses as valid SPARQL.")
            boolean valid,

            @JsonProperty("query_type")
            @Param(required = true, description = "Parsed SPARQL form (SELECT, ASK, CONSTRUCT, DESCRIBE, UPDATE, or UNKNOWN).")
            String queryType,

            @Param(required = true, description = "True when sparql_query will accept and execute this query.")
            boolean executable,

            @Param(required = true, description = "Projected variable names for SELECT queries.")
            List<String> vars,

            @JsonProperty("uses_service")
            @Param(required = true, description = "True when the query contains a disallowed SERVICE clause.")
            boolean usesService,

            @JsonProperty("parse_error")
            @Param(description = "SPARQL parser error message when valid=false.")
            String parseError,

            @JsonProperty("unknown_terms")
            @Param(required = true, description = "Referenced IRIs not declared as entities in the ontology.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> unknownTerms,

            @Param(required = true, description = "Human-readable list of validation issues.")
            List<String> issues,

            @Param(jsonDepth = 4, description = "Dry-run sample query result when dry_run=true.")
            Map<String, Object> sample,

            @JsonProperty("sample_scope")
            @Param(description = "Graph scope used for dry_run sample evaluation (asserted_only).")
            String sampleScope,

            @JsonProperty("sample_error")
            @Param(description = "Error message if best-effort dry_run execution failed.")
            String sampleError,

            @Param(required = true, description = "Validation scope and dry-run guidance note.")
            String note) {
    }
}
