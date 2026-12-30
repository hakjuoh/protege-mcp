package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shared input/output contracts for the {@code core}-backed parity tools shared between the live
 * catalog and {@code HeadlessToolCatalog}, providing unified input schemas and strict typed
 * headless output schemas.
 */
public final class HeadlessParityToolSchemas {

    private static final List<String> ORDERED_NAMES = List.of(
            "load_ontology",
            "summarize_ontology",
            "get_ontology_context",
            "search_entities",
            "get_entity",
            "get_entity_context",
            "get_axioms_for_entity",
            "sparql_schema",
            "sparql_validate",
            "sparql_query",
            "list_reasoners",
            "set_reasoner",
            "run_reasoner",
            "get_unsatisfiable_classes",
            "get_explanations",
            "validate_ontology",
            "semantic_diff",
            "preview_change_set",
            "commit_change_set",
            "discard_change_set",
            "rebase_change_set",
            "undo_change",
            "redo_change",
            "save_ontology",
            "list_competency_questions",
            "add_competency_question",
            "remove_competency_question",
            "run_competency_questions");

    public static final Set<String> NAMES = Set.copyOf(ORDERED_NAMES);

    private static final String AXIOM_TYPES_DESC =
            io.github.hakjuoh.protege_mcp.core.owl.StructuredAxiomType.supportedCsv();

    private HeadlessParityToolSchemas() {
    }

    public static String description(String name) {
        return switch (name) {
            case "load_ontology" -> "Load an OWL ontology document from a project-confined local path "
                    + "into the headless stdio session workspace (or omit 'source' with reload=true "
                    + "to reload the active ontology; always offline; supports reload, force "
                    + "dirty-state protection, and missing_imports).";
            case "summarize_ontology" ->
                    "Summarize the active ontology: signature counts, ontology annotations, imports "
                            + "and axiom-type counts, plus relational density, documentation "
                            + "coverage, hierarchy balance metrics, and general class axiom count. "
                            + "Set include_imports=true to summarize the imports closure or "
                            + "include_general_class_axioms=true to list GCIs.";
            case "get_ontology_context" ->
                    "Orientation overview of the active ontology in one call: id, signature counts, "
                            + "imports, ontology annotations, asserted root classes, sampled "
                            + "properties, reasoner state, and prefixes.";
            case "search_entities" ->
                    "Search entities by name/IRI fragment across the loaded ontologies with lexical "
                            + "ranking and pagination.";
            case "get_entity" ->
                    "Look up an entity by IRI or display name; returns its type(s), IRI and "
                            + "rendering (pun-aware).";
            case "get_entity_context" ->
                    "An entity card for one term: its type(s), annotations, deprecation status, and "
                            + "asserted neighbourhood.";
            case "get_axioms_for_entity" ->
                    "Axioms that reference the given entity, paginated over active ontology, "
                            + "imports closure, or all loaded ontologies (with optional source "
                            + "ontology attribution).";
            case "sparql_schema" ->
                    "Discover the queryable vocabulary for authoring a SPARQL query over the active "
                            + "ontology or its imports closure.";
            case "sparql_validate" ->
                    "Check a SPARQL query before running it: syntax, query form, projected "
                            + "variables, executability, unknown_terms, and optional dry_run sample.";
            case "sparql_query" ->
                    "Run one or more SPARQL 1.1 read queries (SELECT, ASK, CONSTRUCT, DESCRIBE) "
                            + "over the active closure (or materialized inferences with "
                            + "include_inferred=true). Pass either 'query' or 'queries'.";
            case "list_reasoners" ->
                    "List every bundled headless OWL reasoner (e.g. HermiT, ELK, Structural), "
                            + "mark the currently selected one, and report structured OWL/SWRL "
                            + "capability summaries alongside live session reasoner status.";
            case "set_reasoner" ->
                    "Select the active headless reasoner for this session by name or factory id "
                            + "(see list_reasoners). Clears any stale classification state; call "
                            + "run_reasoner afterwards to classify.";
            case "run_reasoner" ->
                    "Start/synchronize or stop the active headless OWL reasoner (with optional "
                            + "selective inference_types and session preference persistence).";
            case "get_unsatisfiable_classes" ->
                    "List unsatisfiable (equivalent to owl:Nothing) classes from the classified "
                            + "headless reasoner.";
            case "get_explanations" ->
                    "Explain why a structured axiom is entailed with minimal justifications (or "
                            + "structural context for unsupported axiom types).";
            case "validate_ontology" ->
                    "Audit the active ontology for modelling-quality issues, optional 28 modeling "
                            + "quality smells (include_quality_smells, e.g. unformalized_definition_mention, "
                            + "circular_definition, near_duplicate_concepts, redundant_subclass_axiom, "
                            + "sibling_pattern_asymmetry, missing_sibling_disjointness), optional OWL 2 "
                            + "profile conformance (check_profile/owl_profile), recommended_next_step, and "
                            + "batch_remediation_hint.";
            case "semantic_diff" ->
                    "Classify an asserted, inferred, or combined semantic diff between two ontologies "
                            + "(loaded session ontologies or a project-confined right_document), with "
                            + "optional policy module_ownership and stage_deltas in inferred/both mode.";
            case "preview_change_set" ->
                    "Normalize structured operations, apply them only to an isolated private "
                            + "snapshot, compute asserted impact, and run policy/default preflight "
                            + "QC without mutating session state or disk artifacts; caches the "
                            + "preview for commit_change_set, rebase_change_set, or discard_change_set.";
            case "commit_change_set" ->
                    "Atomically commit an earlier committable preview (from preview_change_set or "
                            + "preview_ontology_template) into the headless session workspace and "
                            + "push one atomic transaction onto the session Undo stack. Validates "
                            + "expected_revision, policy digest, and pinned template source digests.";
            case "discard_change_set" ->
                    "Explicitly remove an uncommitted cached preview from the headless session "
                            + "without mutating any ontology state.";
            case "rebase_change_set" ->
                    "Deterministically re-resolve a cached preview against the current session "
                            + "revision and re-run isolated preflight gates, failing closed with "
                            + "rebase_conflict or template_source_conflict on drift.";
            case "undo_change" ->
                    "Undo the last committed atomic change-set transaction on the headless session "
                            + "Undo stack, or pass peek=true to inspect the next undo without mutating.";
            case "redo_change" ->
                    "Redo the last undone atomic change-set transaction on the headless session "
                            + "Redo stack.";
            case "save_ontology" ->
                    "Save the active (or all dirty) session ontology to a project-confined path "
                            + "with optional format conversion, lossy-format checks, verified "
                            + "round-trip serialization, .bak backup, and atomic replacement.";
            case "list_competency_questions" ->
                    "List every competency question found in the project's ROBOT-compatible SPARQL "
                            + "directory (robot-sparql-dir *.rq files), with optional filters and coverage checks.";
            case "add_competency_question" ->
                    "Add or update (by id) a competency question as a ROBOT-compatible .rq file in "
                            + "robot-sparql-dir under the project root (supports Scoping/draft CQs "
                            + "without an executable query).";
            case "remove_competency_question" ->
                    "Remove a competency question by id from robot-sparql-dir.";
            case "run_competency_questions" ->
                    "Execute configured competency questions from robot-sparql-dir over asserted, "
                            + "entailed, or both graphs with optional report obfuscation.";
            default -> throw new IllegalArgumentException("Unknown parity tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        return switch (name) {
            case "load_ontology" -> object(Map.ofEntries(
                    Map.entry("source", str("Project-confined local path or file: IRI (optional when reload=true).")),
                    Map.entry("keep_active", bool("Keep current active ontology unchanged (default false).")),
                    Map.entry("connection_timeout_ms", integer("Connection timeout in ms (default 15000).")),
                    Map.entry("missing_imports", enumStr(
                            "Missing-import policy: warn (default; report and continue), "
                                    + "error (fail without changing session state), or silent.",
                            List.of("warn", "error", "silent"))),
                    Map.entry("network", enumStr("Network control (always deny in stdio).",
                            List.of("deny", "allow"))),
                    Map.entry("reload", bool("Reload if already open (default false).")),
                    Map.entry("force", bool("Discard unsaved dirty edits when reloading (default false)."))),
                    List.of());
            case "summarize_ontology" -> object(Map.of(
                    "include_imports", bool("Also summarize imports closure (default false)."),
                    "limit", integer("Max axiom-type rows (default 80)."),
                    "include_patterns", bool("Extract recurring restriction patterns and relation signatures (default false)."),
                    "include_general_class_axioms", bool("Include general class axioms (GCIs) rendered in Manchester syntax (default false).")),
                    List.of());
            case "get_ontology_context" -> object(Map.of(
                    "limit", integer("Max items per sampled list (default 50).")),
                    List.of());
            case "search_entities" -> object(Map.of(
                    "query", Map.of("type", "string", "description", "Search text ('*' wildcard)."),
                    "queries", Map.of("type", "array", "items", Map.of("type", "string"),
                            "minItems", 1, "maxItems", 256,
                            "description", "Batch queries (1..256; mutually exclusive with 'query')."),
                    "type", str("Entity type filter (default 'all')."),
                    "limit", integer("Max results per page (default 50)."),
                    "offset", integer("0-based starting offset (default 0)."),
                    "include_definitions", bool("Include compact definition snippets on hits (default false)."),
                    "domain", str("Filter properties by asserted domain IRI/label."),
                    "range", str("Filter properties by asserted range IRI/label.")),
                    List.of());
            case "get_entity" -> object(Map.of(
                    "entity", str("Entity IRI or display name.")),
                    List.of("entity"));
            case "get_entity_context" -> object(Map.ofEntries(
                    Map.entry("entity", str("Entity IRI or display name.")),
                    Map.entry("entities", Map.of("type", "array", "items", Map.of("type", "string"),
                            "minItems", 1, "maxItems", 64,
                            "description", "Batch entities (1..64; mutually exclusive with 'entity').")),
                    Map.entry("include_imports", bool("Include imports closure (default true).")),
                    Map.entry("limit", Map.of("type", "integer", "minimum", 0,
                            "description", "Max items per neighbourhood list (default 50).")),
                    Map.entry("include_siblings", bool("Include sibling classes sharing an asserted parent (default false).")),
                    Map.entry("depth", Map.of("type", "integer", "minimum", 1, "maximum", 2,
                            "description", "Neighbourhood BFS depth: 1 (default) or 2.")),
                    Map.entry("max_nodes", Map.of("type", "integer", "minimum", 1, "maximum", 200,
                            "description", "Max nodes in depth=2 neighbourhood (default 64, max 200).")),
                    Map.entry("max_edges", Map.of("type", "integer", "minimum", 1, "maximum", 500,
                            "description", "Max edges in depth=2 neighbourhood (default 128, max 500).")),
                    Map.entry("include_inferred", bool("Include bounded inferred parents/equivalents when classified.")),
                    Map.entry("include_visual_metadata", bool("Include hierarchy_depth, child_count, property edges, and cluster_roots (default false).")),
                    Map.entry("include_logical_renderings", bool("Include deterministic Manchester, semi-formal, and FOL axiom renderings (default false).")),
                    Map.entry("fol_style", enumStr("FOL style when include_logical_renderings=true: quantified (default) or definition_body.",
                            List.of("quantified", "definition_body")))),
                    List.of());
            case "get_axioms_for_entity" -> object(Map.of(
                    "entity", str("Entity IRI or display name."),
                    "include_imports", bool("Also search imports closure (default false)."),
                    "scope", enumStr("Optional ontology scope: active, imports_closure, or loaded.",
                            List.of("active", "imports_closure", "loaded")),
                    "include_ontology_source", bool("Tag each axiom with its source 'ontology' and include 'by_ontology' counts (default false)."),
                    "limit", integer("Max axioms per page (default 100)."),
                    "offset", integer("0-based starting offset (default 0)."),
                    "include_logical_renderings", bool("Include deterministic Manchester, semi-formal, and FOL renderings (default false)."),
                    "fol_style", enumStr("FOL style when include_logical_renderings=true: quantified (default) or definition_body.",
                            List.of("quantified", "definition_body"))),
                    List.of("entity"));
            case "sparql_schema" -> object(Map.of(
                    "keyword", str("Case-insensitive label/IRI filter."),
                    "limit", integer("Max items per list (default 100)."),
                    "include_imports", bool("Include imports closure (default true)."),
                    "include_individuals", bool("Include named individuals (default true)."),
                    "include_examples", bool("Include example queries (default true)."),
                    "timeout_ms", integer("Time budget in ms (default 120000).")),
                    List.of());
            case "sparql_validate" -> object(Map.of(
                    "query", Map.of("type", "string", "description", "The SPARQL query to check."),
                    "dry_run", bool("Also run with a small LIMIT (default false)."),
                    "sample_limit", integer("Rows/triples for dry_run (default 5)."),
                    "timeout_ms", integer("Time budget in ms (default 120000).")),
                    List.of("query"));
            case "sparql_query" -> object(Map.of(
                    "query", Map.of("type", "string",
                            "description", "A single SPARQL 1.1 query (SELECT, ASK, CONSTRUCT, or DESCRIBE). Mutually exclusive with 'queries'."),
                    "queries", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Batch of 1-64 SPARQL 1.1 queries evaluated against a single shared RDF snapshot. Mutually exclusive with 'query'."),
                    "include_inferred", bool("Query materialized reasoner inferences (default false)."),
                    "limit", integer("Max rows/triples per query (default 1000)."),
                    "timeout_ms", integer("Overall time budget in ms (default 120000).")),
                    List.of());
            case "list_reasoners" -> object(Map.of(), List.of());
            case "set_reasoner" -> object(Map.of(
                    "reasoner", str("Reasoner name or factory id (see list_reasoners), e.g. 'HermiT', 'ELK', or 'Structural'.")),
                    List.of("reasoner"));
            case "run_reasoner" -> object(Map.of(
                    "action", enumStr("Reasoner action: start (default), sync, or stop.",
                            List.of("start", "sync", "stop")),
                    "inference_types", Map.of("type", "array",
                            "items", enumStr("OWLAPI precomputed inference type.",
                                    List.of("class_hierarchy", "object_property_hierarchy",
                                            "data_property_hierarchy", "class_assertions",
                                            "object_property_assertions", "data_property_assertions",
                                            "same_individual", "different_individuals",
                                            "disjoint_classes")),
                            "minItems", 1,
                            "description", "Optional subset of OWLAPI precomputed inference types."),
                    "save_preferences", bool("Persist inference_types for subsequent runs in this session (default false)."),
                    "timeout_ms", integer("Max wait in ms (default 60000).")),
                    List.of());
            case "get_unsatisfiable_classes" -> object(Map.of(
                    "classify_root_causes", bool("Partition unsatisfiable classes into root vs derived causes (default false).")),
                    List.of());
            case "get_explanations" -> explanationInput();
            case "validate_ontology" -> object(Map.of(
                    "include_imports", bool("Audit imports closure too (default false)."),
                    "checks", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Subset of structural or modeling-quality smell check ids."),
                    "include_quality_smells", bool("Also run the 28 opt-in modeling quality smell checks (default false), "
                            + "including unformalized_definition_mention (definition terms missing from OWL axioms), "
                            + "circular_definition, near_duplicate_concepts, redundant_subclass_axiom, "
                            + "redundant_restriction_or_equivalence, sibling_pattern_asymmetry, "
                            + "missing_sibling_disjointness, asymmetric_inverse_property, "
                            + "universal_without_existential, vacuous_axiom, unused_property, "
                            + "top_property_attachment, and annotation/metadata consistency checks."),
                    "with_reasoner", bool("Include classified reasoner verdict (default false)."),
                    "check_profile", bool("Also check OWL 2 profile conformance (default false)."),
                    "owl_profile", str("Target OWL 2 profile (DL, EL, QL, RL, or 'all' to evaluate all four decidable profiles)."),
                    "limit", integer("Max offenders/examples per check (default 25)."),
                    "timeout_ms", integer("Time budget in ms (default 60000).")),
                    List.of());
            case "semantic_diff" -> object(Map.of(
                    "left", str("Loaded ontology IRI/version (default active)."),
                    "right", str("Loaded ontology IRI/version to compare."),
                    "right_document", str("Project-confined local/file document to load privately."),
                    "include_imports", bool("Include each side's loaded imports closure (default false)."),
                    "mode", enumStr("asserted (default), inferred, or both.",
                            List.of("asserted", "inferred", "both")),
                    "reasoner", str("Reasoner name or id for mode=inferred|both (e.g. HermiT, ELK, Structural)."),
                    "timeout_ms", integer("Inferred diff budget in ms (default 120000)."),
                    "policy_path", str("Project-confined policy file for mode=inferred|both deltas."),
                    "limit", integer("Maximum samples per category (default 50)."),
                    "network", enumStr("Network control (always deny in stdio).",
                            List.of("deny", "allow"))),
                    List.of());
            case "preview_change_set" -> object(Map.ofEntries(
                    Map.entry("operations", Map.of("type", "array", "items", operationInput(),
                            "description", "Structured axiom change operations to preview.")),
                    Map.entry("ontology", str("Optional default target ontology IRI/version (defaults to active ontology).")),
                    Map.entry("strict", bool("Reject ambiguous display names or unknown terms (default false).")),
                    Map.entry("policy_path", str("Optional fixed project policy path.")),
                    Map.entry("gates", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Optional no-policy QC stages.")),
                    Map.entry("timeout_ms", Map.of("type", "integer", "minimum", 1, "maximum", 3_600_000,
                            "description", "Preflight time budget in ms.")),
                    Map.entry("include_impact", str("asserted (default) or none.")),
                    Map.entry("ttl_seconds", Map.of("type", "integer", "minimum", 1, "maximum", 3_600,
                            "description", "Preview lifetime in seconds (default 900)."))),
                    List.of("operations"));
            case "commit_change_set" -> object(Map.ofEntries(
                    Map.entry("change_set_id", str("Preview id returned by preview_change_set or preview_ontology_template.")),
                    Map.entry("confirm_policy_digest", str("Optional policy digest pinned by the caller.")),
                    Map.entry("confirm_preexisting_inconsistency",
                            bool("Set true only after explicit confirmation when preview returned requires_inconsistency_confirmation=true.")),
                    Map.entry("expected_revision", revisionInputSchema())),
                    List.of("change_set_id", "expected_revision"));
            case "discard_change_set" -> object(Map.of(
                    "change_set_id", str("Preview id returned by preview_change_set or preview_ontology_template.")),
                    List.of("change_set_id"));
            case "rebase_change_set" -> object(Map.of(
                    "change_set_id", str("Cached preview id to rebase against the current session revision."),
                    "ttl_seconds", Map.of("type", "integer", "minimum", 1, "maximum", 3_600,
                            "description", "Cache lifetime of the new rebased preview in seconds (1-3600, default 900).")),
                    List.of("change_set_id"));
            case "undo_change" -> object(Map.of(
                    "peek", bool("Inspect the next-undo transaction without undoing it (default false).")),
                    List.of());
            case "redo_change" -> object(Map.of(), List.of());
            case "save_ontology" -> object(Map.ofEntries(
                    Map.entry("path", str("Optional project-confined file path to save to (save-as).")),
                    Map.entry("format", enumStr("Optional explicit serialization format.",
                            List.of("rdf_xml", "turtle", "owl_xml", "manchester", "functional", "obo"))),
                    Map.entry("all", bool("Save every dirty ontology to its existing project document (default false).")),
                    Map.entry("verify_round_trip", bool("Reload and verify normalized identity before replacing the target (default false).")),
                    Map.entry("atomic", bool("Require atomic target replacement; implies verify_round_trip.")),
                    Map.entry("backup", bool("Copy an existing target to <path>.bak before replacement; implies verify_round_trip.")),
                    Map.entry("on_lossy", enumStr("How to handle lossy serialization formats: warn (default) or fail.",
                            List.of("warn", "fail"))),
                    Map.entry("policy_bootstrap", bool("Live Protégé invalid-policy bootstrap option (requires explicit path; headless sessions always run under a valid pinned policy)."))),
                    List.of());
            case "list_competency_questions" -> object(Map.of(
                    "tags", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Filter to CQs containing all of these tags."),
                    "tier", enumStr("Filter by tier: release or provisional.",
                            List.of("release", "provisional")),
                    "type", str("Filter by type (e.g. Scoping, Validating)."),
                    "suite", str("Filter by suite id."),
                    "domain", str("Filter by domain tag."),
                    "status", enumStr("Filter by status: active, draft, or retired.",
                            List.of("active", "draft", "retired")),
                    "check_coverage", bool("Report domain/suite coverage summary (default false).")),
                    List.of());
            case "add_competency_question" -> object(Map.ofEntries(
                    Map.entry("id", str("Stable id within the store (optional; an auto CQ-N is minted if omitted).")),
                    Map.entry("query", str("Executable SPARQL 1.1 query (SELECT/ASK) or Manchester OWL expression. Optional when status='draft' or type='Scoping'.")),
                    Map.entry("text", str("The natural-language competency question (recommended).")),
                    Map.entry("type", str("Optional category, e.g. Scoping | Validating.")),
                    Map.entry("status", enumStr("Lifecycle status: active (default), draft, or retired.",
                            List.of("active", "draft", "retired"))),
                    Map.entry("tier", enumStr("Gate tier: release (default) or provisional.",
                            List.of("release", "provisional"))),
                    Map.entry("graph_mode", enumStr("Default evaluation graph: auto, asserted, entailed, or both.",
                            List.of("auto", "asserted", "entailed", "both"))),
                    Map.entry("suite", str("Optional suite id (e.g. from validation.competency_questions.suites).")),
                    Map.entry("domain", str("Optional domain name or subject area tag.")),
                    Map.entry("query_lang", enumStr("Query language: 'sparql' (default) or 'dl'.",
                            List.of("sparql", "dl"))),
                    Map.entry("include_inferred", bool("Also run over inferred triples (default true).")),
                    Map.entry("expected", Map.of("anyOf", List.of(strType(), openJsonObject()),
                            "description", "Pass condition: nonEmpty (default) | empty | 'count OP N' | structured exactRows object.")),
                    Map.entry("tags", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Optional tags.")),
                    Map.entry("source_doc", str("Optional provenance reference.")),
                    Map.entry("stakeholder", str("Optional stakeholder or requesting role.")),
                    Map.entry("related_entities", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Optional list of related entity IRIs or labels.")),
                    Map.entry("convention", enumStr("Target store: robot-sparql-dir.",
                            List.of("robot-sparql-dir")))),
                    List.of());
            case "remove_competency_question" -> object(Map.of(
                    "id", str("The competency question id to remove."),
                    "convention", enumStr("Optional store convention (robot-sparql-dir).",
                            List.of("robot-sparql-dir"))),
                    List.of("id"));
            case "run_competency_questions" -> object(Map.ofEntries(
                    Map.entry("ids", Map.of("type", "array", "items", Map.of("type", "string"),
                            "maxItems", 1000,
                            "description", "Optional subset of competency question ids to run.")),
                    Map.entry("convention", enumStr("Optional CQ source convention (robot-sparql-dir).",
                            List.of("robot-sparql-dir"))),
                    Map.entry("tags", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Filter to CQs containing all of these tags.")),
                    Map.entry("tier", enumStr("Filter by tier: release or provisional.",
                            List.of("release", "provisional"))),
                    Map.entry("type", str("Filter by type (e.g. Scoping, Validating).")),
                    Map.entry("suite", str("Filter by suite id.")),
                    Map.entry("domain", str("Filter by domain.")),
                    Map.entry("limit", integer("Maximum rows per CQ (default 1000).")),
                    Map.entry("timeout_ms", integer("Per-query time budget in ms (default 120000).")),
                    Map.entry("fail_on", enumStr("Gate failure mode: none (default) or any.",
                            List.of("none", "any"))),
                    Map.entry("graph_mode", enumStr("Evaluation graph: auto (default), asserted, entailed, or both.",
                            List.of("auto", "asserted", "entailed", "both"))),
                    Map.entry("obfuscate", bool("Strip private ABox IRIs, literal values, and paths from report."))),
                    List.of());
            default -> throw new IllegalArgumentException("Unknown parity tool: " + name);
        };
    }

    public static Map<String, Object> output(String name) {
        return switch (name) {
            case "load_ontology" -> object(Map.ofEntries(
                    Map.entry("loaded_document", str("Loaded source path/IRI.")),
                    Map.entry("loaded_ontology", str("Loaded ontology label/IRI.")),
                    Map.entry("loaded_axioms", intType()),
                    Map.entry("active_ontology", str("Active ontology label/IRI.")),
                    Map.entry("kept_active", boolType()),
                    Map.entry("reloaded", boolType()),
                    Map.entry("forced", boolType()),
                    Map.entry("dirty_discarded", boolType()),
                    Map.entry("document_iri", nullableStr()),
                    Map.entry("active", object(Map.of(
                            "axioms", intType(),
                            "logical_axioms", intType(),
                            "direct_imports", intType(),
                            "ontology_annotations", intType()),
                            List.of("axioms", "logical_axioms", "direct_imports",
                                    "ontology_annotations"))),
                    Map.entry("added_ontologies", intType()),
                    Map.entry("already_loaded", intType()),
                    Map.entry("workspace_ontologies", intType()),
                    Map.entry("missing_imports_mode", strType()),
                    Map.entry("resolved_imports", arr(strType())),
                    Map.entry("unresolved_imports", arr(strType())),
                    Map.entry("unresolved_import_details", arr(object(Map.of(
                            "iri", strType(),
                            "reason", strType(),
                            "detail", strType()),
                            List.of("iri", "reason", "detail")))),
                    Map.entry("catalog_stub", openJsonObject()),
                    Map.entry("note", strType())),
                    List.of("loaded_document", "loaded_ontology", "loaded_axioms",
                            "active_ontology", "kept_active", "reloaded", "forced",
                            "dirty_discarded", "active", "added_ontologies", "already_loaded",
                            "workspace_ontologies", "missing_imports_mode", "resolved_imports",
                            "unresolved_imports", "note"));
            case "summarize_ontology" -> object(Map.ofEntries(
                    Map.entry("scope", strType()),
                    Map.entry("ontologies", intType()),
                    Map.entry("axioms", intType()),
                    Map.entry("logical_axioms", intType()),
                    Map.entry("ontology_annotations", intType()),
                    Map.entry("import_declarations", intType()),
                    Map.entry("signature_entities", intType()),
                    Map.entry("entity_types", intMap()),
                    Map.entry("axiom_types", intMap()),
                    Map.entry("axiom_types_truncated", intType()),
                    Map.entry("relational_density", object(Map.of(
                            "sub_class_of_axioms", intType(),
                            "named_taxonomic_sub_class_of_axioms", intType(),
                            "restriction_sub_class_of_axioms", intType(),
                            "non_taxonomic_logical_axioms", intType(),
                            "object_property_axioms", intType(),
                            "data_property_axioms", intType(),
                            "ratio", numType(),
                            "non_taxonomic_to_taxonomic_ratio", numType()),
                            List.of("sub_class_of_axioms", "named_taxonomic_sub_class_of_axioms",
                                    "restriction_sub_class_of_axioms",
                                    "non_taxonomic_logical_axioms", "object_property_axioms",
                                    "data_property_axioms", "ratio",
                                    "non_taxonomic_to_taxonomic_ratio"))),
                    Map.entry("documentation_coverage", object(Map.of(
                            "owned_entities", intType(),
                            "definable_entities", intType(),
                            "preferred_label_count", intType(),
                            "preferred_label_rate", numType(),
                            "definition_count", intType(),
                            "definition_rate", numType()),
                            List.of("owned_entities", "definable_entities",
                                    "preferred_label_count", "preferred_label_rate",
                                    "definition_count", "definition_rate"))),
                    Map.entry("hierarchy_balance", object(Map.of(
                            "class_count", intType(),
                            "root_class_count", intType(),
                            "leaf_class_count", intType(),
                            "max_depth", intType(),
                            "mean_depth", numType(),
                            "mean_branching_factor", numType(),
                            "max_branching_factor", intType(),
                            "isolated_class_count", intType(),
                            "isolated_class_ratio", numType()),
                            List.of("class_count", "root_class_count", "leaf_class_count",
                                    "max_depth", "mean_depth", "mean_branching_factor",
                                    "max_branching_factor", "isolated_class_count",
                                    "isolated_class_ratio"))),
                    Map.entry("modeling_patterns", openJsonObject()),
                    Map.entry("general_class_axioms_count", intType()),
                    Map.entry("general_class_axioms", arr(object(Map.of(
                            "axiom_type", strType(),
                            "rendering", strType(),
                            "ontology", strType()),
                            List.of("axiom_type", "rendering", "ontology")))),
                    Map.entry("general_class_axioms_truncated", intType())),
                    List.of("scope", "ontologies", "axioms", "logical_axioms",
                            "ontology_annotations", "import_declarations", "signature_entities",
                            "entity_types", "axiom_types", "relational_density",
                            "documentation_coverage", "hierarchy_balance",
                            "general_class_axioms_count"));
            case "get_ontology_context" -> object(Map.ofEntries(
                    Map.entry("active_ontology", object(Map.of(
                            "ontology_iri", nullableStr(),
                            "version_iri", nullableStr(),
                            "anonymous", boolType(),
                            "document_path", nullableStr(),
                            "saved_to_disk", boolType()),
                            List.of("ontology_iri", "version_iri", "anonymous",
                                    "document_path", "saved_to_disk"))),
                    Map.entry("counts", intMap()),
                    Map.entry("imports", arr(strType())),
                    Map.entry("ontology_annotations", arr(annotationSchema())),
                    Map.entry("root_classes", entityListSchema()),
                    Map.entry("object_properties", entityListSchema()),
                    Map.entry("data_properties", entityListSchema()),
                    Map.entry("reasoner", openJsonObject()),
                    Map.entry("prefixes", strMap()),
                    Map.entry("write_protection", strType()),
                    Map.entry("note", strType())),
                    List.of("active_ontology", "counts", "imports", "ontology_annotations",
                            "root_classes", "object_properties", "data_properties",
                            "reasoner", "prefixes", "write_protection", "note"));
            case "search_entities" -> object(Map.ofEntries(
                    Map.entry("query", strType()),
                    Map.entry("type", strType()),
                    Map.entry("count", intType()),
                    Map.entry("offset", intType()),
                    Map.entry("returned", intType()),
                    Map.entry("items", arr(openJsonObject())),
                    Map.entry("next_offset", intType()),
                    Map.entry("would_mint", boolType()),
                    Map.entry("best_match", nullableStr()),
                    Map.entry("mint_blocked_by_collision", boolType()),
                    Map.entry("results", arr(openJsonObject())),
                    Map.entry("query_count", intType()),
                    Map.entry("total_matches", intType())),
                    List.of());
            case "get_entity" -> object(Map.of(
                    "query", strType(),
                    "count", intType(),
                    "matches", arr(entityJsonSchema()),
                    "note", strType()),
                    List.of("query", "count", "matches"));
            case "get_entity_context" -> object(Map.of(
                    "query", strType(),
                    "count", intType(),
                    "include_imports", boolType(),
                    "entities", arr(openJsonObject()),
                    "not_found", arr(strType())),
                    List.of("count", "include_imports", "entities"));
            case "get_axioms_for_entity" -> object(Map.of(
                    "entity", entityJsonSchema(),
                    "include_imports", boolType(),
                    "scope", strType(),
                    "by_ontology", intMap(),
                    "is_primitive", boolType(),
                    "axioms", object(Map.of(
                            "count", intType(),
                            "offset", intType(),
                            "returned", intType(),
                            "items", arr(object(Map.of(
                                    "axiom_type", strType(),
                                    "rendering", strType(),
                                    "ontology", strType(),
                                    "logical_rendering", openJsonObject()),
                                    List.of("axiom_type", "rendering"))),
                            "next_offset", intType()),
                            List.of("count", "offset", "returned", "items")),
                    "logical_renderings", arr(openJsonObject())),
                    List.of("entity", "include_imports", "axioms"));
            case "sparql_schema" -> object(Map.ofEntries(
                    Map.entry("active_ontology", object(Map.of(
                            "ontology_iri", nullableStr(),
                            "version_iri", nullableStr(),
                            "scope", strType()),
                            List.of("ontology_iri", "version_iri", "scope"))),
                    Map.entry("counts", intMap()),
                    Map.entry("matched", intMap()),
                    Map.entry("prefixes", strMap()),
                    Map.entry("prefix_lines", strType()),
                    Map.entry("named_graphs", arr(strType())),
                    Map.entry("classes", arr(openJsonObject())),
                    Map.entry("object_properties", arr(openJsonObject())),
                    Map.entry("data_properties", arr(openJsonObject())),
                    Map.entry("individuals", arr(openJsonObject())),
                    Map.entry("datatypes", arr(openJsonObject())),
                    Map.entry("examples", arr(object(Map.of(
                            "title", strType(),
                            "query", strType()), List.of("title", "query")))),
                    Map.entry("truncated", intMap()),
                    Map.entry("note", strType())),
                    List.of("active_ontology", "counts", "prefixes", "prefix_lines",
                            "classes", "object_properties", "data_properties",
                            "datatypes", "note"));
            case "sparql_validate" -> object(Map.ofEntries(
                    Map.entry("valid", boolType()),
                    Map.entry("query_type", strType()),
                    Map.entry("executable", boolType()),
                    Map.entry("vars", arr(strType())),
                    Map.entry("uses_service", boolType()),
                    Map.entry("parse_error", strType()),
                    Map.entry("unknown_terms", arr(openJsonObject())),
                    Map.entry("issues", arr(strType())),
                    Map.entry("sample", openJsonObject()),
                    Map.entry("sample_error", strType()),
                    Map.entry("note", strType())),
                    List.of("valid", "query_type", "executable", "vars", "uses_service",
                            "unknown_terms", "issues", "note"));
            case "sparql_query" -> object(Map.ofEntries(
                    Map.entry("query_type", strType()),
                    Map.entry("boolean", boolType()),
                    Map.entry("vars", arr(strType())),
                    Map.entry("count", intType()),
                    Map.entry("bindings", arr(openJsonObject())),
                    Map.entry("turtle", strType()),
                    Map.entry("truncated", boolType()),
                    Map.entry("shown", intType()),
                    Map.entry("query_count", intType()),
                    Map.entry("results", arr(openJsonObject())),
                    Map.entry("note", strType())),
                    List.of());
            case "run_reasoner" -> object(Map.ofEntries(
                    Map.entry("started", boolType()),
                    Map.entry("completed", boolType()),
                    Map.entry("stopped", boolType()),
                    Map.entry("classification_failed", boolType()),
                    Map.entry("reasoner", strType()),
                    Map.entry("status", strType()),
                    Map.entry("inference_types", arr(strType())),
                    Map.entry("preferences_saved", boolType()),
                    Map.entry("inconsistent", boolType()),
                    Map.entry("unsatisfiable_count", intType()),
                    Map.entry("message", strType()),
                    Map.entry("warning", strType())),
                    List.of("reasoner", "status", "message"));
            case "get_unsatisfiable_classes" -> object(Map.of(
                    "count", intType(),
                    "items", arr(entityJsonSchema()),
                    "truncated", intType(),
                    "coherent", boolType(),
                    "root_cause_analysis", openJsonObject()),
                    List.of("count", "items", "coherent"));
            case "get_explanations" -> object(Map.of(
                    "axiom", axiomJsonSchema(),
                    "entailed", boolType(),
                    "justification_count", intType(),
                    "justifications", arr(object(Map.of(
                            "size", intType(),
                            "axioms", arr(axiomJsonSchema()),
                            "derivation_steps", arr(openJsonObject())),
                            List.of("size", "axioms"))),
                    "justification_available", boolType(),
                    "related_axioms", openJsonObject(),
                    "missing_entailment_diagnosis", openJsonObject(),
                    "repair_candidates", arr(openJsonObject()),
                    "note", strType()),
                    List.of("axiom", "entailed"));
            case "list_reasoners" -> object(Map.of(
                    "count", intType(),
                    "reasoners", arr(object(Map.of(
                            "name", strType(),
                            "id", strType(),
                            "current", boolType(),
                            "capabilities", openJsonObject()),
                            List.of("name", "id", "current"))),
                    "current_id", nullableStr(),
                    "status", strType(),
                    "classified", boolType(),
                    "in_progress", boolType(),
                    "precomputed_inferences", arr(strType())),
                    List.of("count", "reasoners", "current_id", "status"));
            case "set_reasoner" -> object(Map.of(
                    "previous_id", nullableStr(),
                    "previous_name", nullableStr(),
                    "current_id", strType(),
                    "current_name", strType(),
                    "status", strType(),
                    "message", strType()),
                    List.of("current_id", "current_name", "status", "message"));
            case "validate_ontology" -> object(Map.ofEntries(
                    Map.entry("scope", strType()),
                    Map.entry("total_issues", intType()),
                    Map.entry("checks", arr(openJsonObject())),
                    Map.entry("reasoner", openJsonObject()),
                    Map.entry("profile", openJsonObject()),
                    Map.entry("profiles", openJsonObject()),
                    Map.entry("conforming_profiles", arr(strType())),
                    Map.entry("owned_conforming_profiles", arr(strType())),
                    Map.entry("recommended_next_step", object(Map.of(
                            "tool", strType(),
                            "policy_present", boolType(),
                            "policy_valid", boolType(),
                            "reason", strType()),
                            List.of("tool", "policy_present", "reason"))),
                    Map.entry("batch_remediation_hint", openJsonObject()),
                    Map.entry(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD,
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.outputSchema()),
                    Map.entry("reasoner_note", strType())),
                    List.of("scope", "total_issues", "checks", "recommended_next_step",
                            "reasoner_note"));
            case "semantic_diff" -> semanticDiffOutput();
            case "preview_change_set" -> object(Map.ofEntries(
                    Map.entry("change_set_id", strType()),
                    Map.entry("committable", boolType()),
                    Map.entry("expires_at", strType()),
                    Map.entry("ttl_seconds", intType()),
                    Map.entry("active_ontology", object(Map.of(
                            "iri", nullableStr(),
                            "version_iri", nullableStr()),
                            List.of("iri", "version_iri"))),
                    Map.entry("base_revision", object(Map.of(
                            "workspace_id", strType(),
                            "session_revision", intType(),
                            "semantic_fingerprint", strType(),
                            "document_fingerprint", strType()),
                            List.of("workspace_id", "session_revision",
                                    "semantic_fingerprint", "document_fingerprint"))),
                    Map.entry("normalized_changes", intType()),
                    Map.entry("include_impact", strType()),
                    Map.entry("operations", arr(object(Map.of(
                            "index", intType(),
                            "op", strType(),
                            "axiom", axiomJsonSchema(),
                            "effect", strType()),
                            List.of("index", "op", "axiom", "effect")))),
                    Map.entry("impact", impactSchema()),
                    Map.entry("summary", object(Map.of(
                            "requested_operations", intType(),
                            "normalized_changes", intType(),
                            "adds", intType(),
                            "removes", intType(),
                            "no_ops", intType(),
                            "errors", intType()),
                            List.of("requested_operations", "normalized_changes",
                                    "adds", "removes", "no_ops", "errors"))),
                    Map.entry("preflight", preflightSchema()),
                    Map.entry("committable_reasons", arr(strType())),
                    Map.entry("requires_inconsistency_confirmation", boolType()),
                    Map.entry("satisfiability_checked", boolType()),
                    Map.entry("satisfiability_note", strType()),
                    Map.entry("policy_loaded", boolType()),
                    Map.entry("policy_digest", strType()),
                    Map.entry("preflight_contract_digest", strType()),
                    Map.entry("snapshot_consistent", boolType()),
                    Map.entry("live_mutated", boolType())),
                    List.of("change_set_id", "committable", "expires_at",
                            "base_revision", "normalized_changes", "include_impact",
                            "summary", "preflight", "committable_reasons",
                            "satisfiability_checked", "policy_loaded",
                            "snapshot_consistent", "live_mutated"));
            case "commit_change_set" -> object(Map.ofEntries(
                    Map.entry("change_set_id", strType()),
                    Map.entry("committed", boolType()),
                    Map.entry("applied_changes", intType()),
                    Map.entry("added_axioms", intType()),
                    Map.entry("removed_axioms", intType()),
                    Map.entry("base_revision", revisionOutputSchema()),
                    Map.entry("new_revision", revisionOutputSchema()),
                    Map.entry("undo_depth", intType()),
                    Map.entry("can_undo", boolType()),
                    Map.entry("can_redo", boolType()),
                    Map.entry("dirty", boolType())),
                    List.of("change_set_id", "committed", "applied_changes",
                            "base_revision", "new_revision", "undo_depth",
                            "can_undo", "can_redo", "dirty"));
            case "discard_change_set" -> object(Map.of(
                    "change_set_id", strType(),
                    "discarded", boolType(),
                    "error_code", strType()),
                    List.of("change_set_id", "discarded"));
            case "rebase_change_set" -> object(Map.ofEntries(
                    Map.entry("change_set_id", strType()),
                    Map.entry("rebased", boolType()),
                    Map.entry("previous_change_set_id", strType()),
                    Map.entry("resolution_verified", boolType()),
                    Map.entry("error_code", strType()),
                    Map.entry("reason", strType()),
                    Map.entry("conflicts", arr(object(Map.of(
                            "position", intType(),
                            "was", nullableStr(),
                            "now", nullableStr()),
                            List.of("position", "was", "now")))),
                    Map.entry("total_conflicts", intType()),
                    Map.entry("conflicts_truncated", boolType()),
                    Map.entry("committable", boolType()),
                    Map.entry("expires_at", strType()),
                    Map.entry("ttl_seconds", intType()),
                    Map.entry("active_ontology", object(Map.of(
                            "iri", nullableStr(),
                            "version_iri", nullableStr()),
                            List.of("iri", "version_iri"))),
                    Map.entry("base_revision", revisionOutputSchema()),
                    Map.entry("current_revision", revisionOutputSchema()),
                    Map.entry("normalized_changes", intType()),
                    Map.entry("include_impact", strType()),
                    Map.entry("operations", arr(object(Map.of(
                            "index", intType(),
                            "op", strType(),
                            "axiom", axiomJsonSchema(),
                            "effect", strType()),
                            List.of("index", "op", "axiom", "effect")))),
                    Map.entry("impact", impactSchema()),
                    Map.entry("summary", object(Map.of(
                            "requested_operations", intType(),
                            "normalized_changes", intType(),
                            "adds", intType(),
                            "removes", intType(),
                            "no_ops", intType(),
                            "errors", intType()),
                            List.of("requested_operations", "normalized_changes",
                                    "adds", "removes", "no_ops", "errors"))),
                    Map.entry("preflight", preflightSchema()),
                    Map.entry("committable_reasons", arr(strType())),
                    Map.entry("requires_inconsistency_confirmation", boolType()),
                    Map.entry("satisfiability_checked", boolType()),
                    Map.entry("satisfiability_note", strType()),
                    Map.entry("policy_loaded", boolType()),
                    Map.entry("policy_digest", strType()),
                    Map.entry("snapshot_consistent", boolType()),
                    Map.entry("live_mutated", boolType())),
                    List.of("change_set_id", "rebased", "base_revision"));
            case "undo_change" -> object(Map.ofEntries(
                    Map.entry("peek", boolType()),
                    Map.entry("undone", boolType()),
                    Map.entry("message", strType()),
                    Map.entry("axioms_before", intType()),
                    Map.entry("axioms_after", intType()),
                    Map.entry("net_axiom_change", intType()),
                    Map.entry("undo_depth", intType()),
                    Map.entry("can_undo", boolType()),
                    Map.entry("can_redo", boolType()),
                    Map.entry("dirty", boolType()),
                    Map.entry("new_revision", revisionOutputSchema()),
                    Map.entry("next_undo", openJsonObject())),
                    List.of("undo_depth", "can_undo", "can_redo"));
            case "redo_change" -> object(Map.ofEntries(
                    Map.entry("redone", boolType()),
                    Map.entry("message", strType()),
                    Map.entry("axioms_before", intType()),
                    Map.entry("axioms_after", intType()),
                    Map.entry("net_axiom_change", intType()),
                    Map.entry("undo_depth", intType()),
                    Map.entry("can_undo", boolType()),
                    Map.entry("can_redo", boolType()),
                    Map.entry("dirty", boolType()),
                    Map.entry("new_revision", revisionOutputSchema())),
                    List.of("redone", "message", "axioms_before", "axioms_after",
                            "net_axiom_change", "undo_depth", "can_undo", "can_redo",
                            "dirty", "new_revision"));
            case "save_ontology" -> object(Map.ofEntries(
                    Map.entry("saved", boolType()),
                    Map.entry("all", boolType()),
                    Map.entry("saved_count", intType()),
                    Map.entry("saved_ontologies", arr(openJsonObject())),
                    Map.entry("skipped", arr(strType())),
                    Map.entry("path", strType()),
                    Map.entry("format", strType()),
                    Map.entry("bytes", intType()),
                    Map.entry("sha256", strType()),
                    Map.entry("verified_round_trip", boolType()),
                    Map.entry("round_trip_class", strType()),
                    Map.entry("backup_path", strType()),
                    Map.entry("lossy_format_warning", openJsonObject()),
                    Map.entry("obo_compatibility", openJsonObject()),
                    Map.entry("dirty", boolType()),
                    Map.entry("new_revision", revisionOutputSchema())),
                    List.of("saved", "dirty", "new_revision"));
            case "list_competency_questions" -> object(Map.of(
                    "count", intType(),
                    "conventions_found", arr(strType()),
                    "competency_questions", arr(openJsonObject()),
                    "skipped", arr(openJsonObject()),
                    "coverage_summary", openJsonObject()),
                    List.of("count", "conventions_found", "competency_questions", "skipped"));
            case "add_competency_question" -> object(Map.of(
                    "id", strType(),
                    "created", boolType(),
                    "convention", strType(),
                    "status", strType(),
                    "tier", strType(),
                    "path", strType()),
                    List.of("id", "created", "convention"));
            case "remove_competency_question" -> object(Map.of(
                    "removed", boolType(),
                    "id", strType(),
                    "convention", strType()),
                    List.of("removed", "id", "convention"));
            case "run_competency_questions" -> object(Map.ofEntries(
                    Map.entry("obfuscated", boolType()),
                    Map.entry("questions", arr(openJsonObject())),
                    Map.entry("total", intType()),
                    Map.entry("passed", intType()),
                    Map.entry("failed", intType()),
                    Map.entry("release_failed", intType()),
                    Map.entry("provisional_failed", intType()),
                    Map.entry("draft_count", intType()),
                    Map.entry("graph_mode", str("Evaluation graph mode.")),
                    Map.entry("gate", str("pass or fail."))),
                    List.of("questions", "total", "passed", "failed", "gate"));
            default -> throw new IllegalArgumentException("Unknown parity tool: " + name);
        };
    }

    private static Map<String, Object> semanticDiffOutput() {
        Map<String, Object> axiomRow = object(Map.of(
                "axiom", strType(),
                "affected_iris", arr(strType())),
                List.of("axiom", "affected_iris"));
        Map<String, Object> axiomDelta = object(Map.of(
                "count", intType(),
                "groups", Map.of("type", "object", "additionalProperties", arr(axiomRow)),
                "truncated", boolType()),
                List.of("count", "groups", "truncated"));
        Map<String, Object> assertedAxioms = object(Map.of(
                "added", axiomDelta,
                "removed", axiomDelta),
                List.of("added", "removed"));
        Map<String, Object> inferredSection = object(Map.ofEntries(
                Map.entry("entailment_set", strType()),
                Map.entry("excluded_categories", arr(strType())),
                Map.entry("consistency", openJsonObject()),
                Map.entry("categories_suppressed", boolType()),
                Map.entry("errored_categories", arr(strType())),
                Map.entry("satisfiability", openJsonObject()),
                Map.entry("subsumption", openJsonObject()),
                Map.entry("equivalence", openJsonObject()),
                Map.entry("types", openJsonObject()),
                Map.entry("disjointness", openJsonObject()),
                Map.entry("error", strType())),
                List.of("entailment_set"));
        Map<String, Object> stageDeltaMap = Map.of(
                "type", "object",
                "additionalProperties", jsonValue(4));
        return object(Map.ofEntries(
                Map.entry("mode", strType()),
                Map.entry("include_imports", boolType()),
                Map.entry("right_document_unresolved_imports", Map.of("anyOf", List.of(
                        arr(strType()), Map.of("type", "null")))),
                Map.entry("ontology_id", openJsonObject()),
                Map.entry("imports", openJsonObject()),
                Map.entry("ontology_annotations", openJsonObject()),
                Map.entry("entities", openJsonObject()),
                Map.entry("rename_candidates", arr(openJsonObject())),
                Map.entry("annotation_changes", arr(openJsonObject())),
                Map.entry("asserted_axioms", assertedAxioms),
                Map.entry("identical", boolType()),
                Map.entry("inferred", inferredSection),
                Map.entry("reasoner", openJsonObject()),
                Map.entry("module_ownership", openJsonObject()),
                Map.entry("stage_deltas", stageDeltaMap),
                Map.entry("compatibility", openJsonObject())),
                List.of("mode", "include_imports", "compatibility"));
    }

    private static Map<String, Object> explanationInput() {
        Map<String, Object> props = new LinkedHashMap<>(axiomOperandProps());
        props.put("max", integer("Maximum number of justifications to compute (default 3; 0 = all)."));
        props.put("include_justifications", bool("Compute minimal justifications (default true). Set false for a fast entailment check without justification search."));
        props.put("timeout_ms", integer("Max wait in ms for the explanation search (default 60000)."));
        props.put("diagnose_missing", bool("When entailed=false, diagnose missing restrictions and open-world gaps (default false)."));
        props.put("include_derivation_steps", bool("Include ordered derivation steps per justification (default false)."));
        props.put("include_repair_candidates", bool("Include blast-radius-ranked minimal repair candidates (default false)."));
        return object(props, List.of("axiom_type"));
    }

    private static Map<String, Object> operationInput() {
        Map<String, Object> props = new LinkedHashMap<>(axiomOperandProps());
        props.put("op", str("add (default) or remove."));
        props.put("ontology", str("Optional target ontology IRI/version for this operation."));
        return object(props, List.of("axiom_type"));
    }

    private static Map<String, Object> axiomOperandProps() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("axiom_type", str(AXIOM_TYPES_DESC));
        props.put("sub", str("subclass_of: subclass — name, IRI or Manchester class expression"));
        props.put("super", str("subclass_of: superclass — name, IRI or Manchester class expression"));
        props.put("classes", arr(strType()));
        props.put("class", str("class_assertion / disjoint_union / has_key: class expression"));
        props.put("individual", str("class_assertion: individual IRI/name"));
        props.put("individuals", arr(strType()));
        props.put("property", str("property IRI/name"));
        props.put("properties", arr(strType()));
        props.put("super_property", str("super property IRI/name"));
        props.put("chain", arr(strType()));
        props.put("inverse_property", str("inverse object property IRI/name"));
        props.put("subject", str("subject IRI/name"));
        props.put("object", str("object individual IRI/name"));
        props.put("value", str("literal value"));
        props.put("value_iri", str("IRI-valued annotation"));
        props.put("lang", str("optional language tag"));
        props.put("datatype", str("optional datatype IRI/name"));
        props.put("entity", str("declaration: entity IRI/name"));
        props.put("entity_type", str("declaration: entity type"));
        props.put("domain", str("domain class expression or IRI"));
        props.put("range", str("range class expression, data range, or IRI"));
        props.put("rule", str("swrl_rule: SWRL rule in text syntax, e.g. \"Person(?x) ^ hasAge(?x, ?a) -> Adult(?x)\" (alternative to structured body/head)"));
        props.put("body", arr(openJsonObject()));
        props.put("head", arr(openJsonObject()));
        props.put("variable_namespace", str("swrl_rule: namespace for ?name variables (default urn:swrl:var#)"));
        props.put("annotations", arr(object(Map.of(
                "property", strType(),
                "value", strType(),
                "value_iri", strType(),
                "lang", strType(),
                "datatype", strType()), List.of())));
        return props;
    }

    private static Map<String, Object> entityJsonSchema() {
        return object(Map.of(
                "iri", strType(),
                "display", strType(),
                "type", strType()),
                List.of("iri", "display", "type"));
    }

    private static Map<String, Object> entityListSchema() {
        return object(Map.of(
                "count", intType(),
                "items", arr(entityJsonSchema()),
                "truncated", intType()),
                List.of("count", "items"));
    }

    private static Map<String, Object> axiomJsonSchema() {
        return object(Map.of(
                "axiom_type", strType(),
                "rendering", strType()),
                List.of("axiom_type", "rendering"));
    }

    private static Map<String, Object> annotationSchema() {
        return object(Map.of(
                "property", strType(),
                "property_iri", strType(),
                "value", strType(),
                "value_iri", strType(),
                "lang", strType(),
                "datatype", strType()),
                List.of("property", "property_iri"));
    }

    private static Map<String, Object> impactSchema() {
        return object(Map.of(
                "added_count", intType(),
                "removed_count", intType(),
                "directly_affected", openJsonObject(),
                "referencing_axioms", openJsonObject(),
                "downstream", openJsonObject(),
                "foreign_reaxiomatization_count", intType(),
                "deprecated_terms_count", intType()),
                List.of("added_count", "removed_count", "directly_affected",
                        "referencing_axioms", "downstream"));
    }

    private static Map<String, Object> preflightSchema() {
        Map<String, Object> stageSchema = object(Map.ofEntries(
                Map.entry("stage", strType()),
                Map.entry("ran", boolType()),
                Map.entry("verdict", strType()),
                Map.entry("error", boolType()),
                Map.entry("reason", nullableStr()),
                Map.entry("required", boolType()),
                Map.entry("status", strType()),
                Map.entry("message", nullableStr()),
                Map.entry("findings", arr(openJsonObject())),
                Map.entry("details", openJsonObject())),
                List.of("stage", "ran", "required", "status", "findings", "details"));
        return object(Map.ofEntries(
                Map.entry("gate", strType()),
                Map.entry("baseline_gate", nullableStr()),
                Map.entry("regression", boolType()),
                Map.entry("preexisting_failing_stages", arr(strType())),
                Map.entry("newly_failing_stages", arr(strType())),
                Map.entry("baseline_inconsistent", boolType()),
                Map.entry("inconsistency_explanation", openJsonObject()),
                Map.entry("policy_loaded", boolType()),
                Map.entry("plugin_version", nullableStr()),
                Map.entry("policy_digest", nullableStr()),
                Map.entry("semantic_fingerprint", strType()),
                Map.entry("rdf_dataset_fingerprint", strType()),
                Map.entry("rdf_dataset_identity", openJsonObject()),
                Map.entry("fingerprint_stability", strType()),
                Map.entry("release_stable", boolType()),
                Map.entry("fingerprint_warnings", arr(strType())),
                Map.entry("reasoner", nullableStr()),
                Map.entry("required_stages", arr(strType())),
                Map.entry("stages_ran", intType()),
                Map.entry("stages_skipped", intType()),
                Map.entry("fail_on", strType()),
                Map.entry("stages", arr(stageSchema)),
                Map.entry("findings", arr(openJsonObject())),
                Map.entry("artifacts", arr(openJsonObject())),
                Map.entry(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD,
                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.outputSchema()),
                Map.entry("graph_mode", nullableStr()),
                Map.entry("snapshot_consistent", boolType()),
                Map.entry("validation_snapshot", openJsonObject()),
                Map.entry("details", openJsonObject())),
                List.of("gate", "policy_loaded", "semantic_fingerprint", "stages", "findings"));
    }

    private static Map<String, Object> revisionInputSchema() {
        return object(Map.of(
                "workspace_id", str("Per-backend workspace UUID."),
                "session_revision", integer("Monotonic workspace event counter."),
                "semantic_fingerprint", str("Canonical semantic SHA-256."),
                "document_fingerprint", str("Canonical document SHA-256.")),
                List.of("workspace_id", "session_revision",
                        "semantic_fingerprint", "document_fingerprint"));
    }

    private static Map<String, Object> revisionOutputSchema() {
        return object(Map.of(
                "workspace_id", strType(),
                "session_revision", intType(),
                "semantic_fingerprint", strType(),
                "document_fingerprint", strType()),
                List.of("workspace_id", "session_revision",
                        "semantic_fingerprint", "document_fingerprint"));
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        if (!required.isEmpty()) {
            schema.put("required", List.copyOf(required));
        }
        schema.put("additionalProperties", false);
        return ImmutableJson.map(schema);
    }

    private static final Map<String, Object> OPEN_JSON_OBJECT = buildOpenJsonObject(4);

    private static Map<String, Object> openJsonObject() {
        return OPEN_JSON_OBJECT;
    }

    private static Map<String, Object> buildOpenJsonObject(int depth) {
        return ImmutableJson.map(Map.of(
                "type", "object",
                "additionalProperties", jsonValue(depth)));
    }

    private static Map<String, Object> jsonValue(int depth) {
        List<Map<String, Object>> variants = new ArrayList<>();
        variants.add(strType());
        variants.add(intType());
        variants.add(numType());
        variants.add(boolType());
        variants.add(Map.of("type", "null"));
        if (depth > 0) {
            Map<String, Object> nested = jsonValue(depth - 1);
            variants.add(Map.of("type", "object", "additionalProperties", nested));
            variants.add(Map.of("type", "array", "items", nested));
        }
        return Map.of("anyOf", List.copyOf(variants));
    }

    private static Map<String, Object> strMap() {
        return Map.of("type", "object", "additionalProperties", strType());
    }

    private static Map<String, Object> intMap() {
        return Map.of("type", "object", "additionalProperties", intType());
    }

    private static Map<String, Object> nullableStr() {
        return Map.of("anyOf", List.of(strType(), Map.of("type", "null")));
    }

    private static Map<String, Object> strType() {
        return Map.of("type", "string");
    }

    private static Map<String, Object> str(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> enumStr(String description, List<String> values) {
        return Map.of("type", "string", "description", description, "enum", values);
    }

    private static Map<String, Object> boolType() {
        return Map.of("type", "boolean");
    }

    private static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    private static Map<String, Object> intType() {
        return Map.of("type", "integer");
    }

    private static Map<String, Object> integer(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> numType() {
        return Map.of("type", "number");
    }

    public static List<String> toolNames() {
        return ORDERED_NAMES;
    }

    private static Map<String, Object> arr(Map<String, Object> items) {
        return Map.of("type", "array", "items", items);
    }
}
