package io.github.hakjuoh.protege_mcp.core.prompts;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Shared Protégé-free prompt templates and metadata loaded from the single {@code mcp-catalog.json}
 * resource, consumed by both the live plugin and the headless stdio server.
 */
public final class PromptDefinitions {

    private static final String CATALOG_RESOURCE =
            "/io/github/hakjuoh/protege_mcp/catalog/mcp-catalog.json";

    /**
     * Prompts whose primary workflow executes on the headless stdio surface without requiring
     * live-only Protégé editor, Undo, or commit tools.
     */
    public static final Set<String> HEADLESS_APPLICABLE = Set.of(
            "audit_ontology",
            "author_sparql_query",
            "author_competency_question",
            "triage_mappings",
            "extract_ontology_patterns");

    public record Argument(String name, String description, boolean required) {
    }

    public record Definition(
            String name,
            String description,
            List<Argument> arguments,
            Function<Map<String, Object>, String> renderer) {

        public String render(Map<String, Object> args) {
            return renderer.apply(args);
        }
    }

    private static final Map<String, Function<Map<String, Object>, String>> RENDERERS =
            buildRenderers();
    private static final List<Definition> ALL = loadDefinitions();

    private PromptDefinitions() {
    }

    /** All registered prompts in canonical registration order. */
    public static List<Definition> all() {
        return ALL;
    }

    /** Subset of prompts applicable to the headless stdio server. */
    public static List<Definition> headlessApplicable() {
        return ALL.stream()
                .filter(def -> HEADLESS_APPLICABLE.contains(def.name()))
                .toList();
    }

    private static List<Definition> loadDefinitions() {
        Map<String, PromptMeta> metadata = loadCatalogMetadata();
        List<Definition> definitions = new ArrayList<>(RENDERERS.size());
        for (Map.Entry<String, Function<Map<String, Object>, String>> entry : RENDERERS.entrySet()) {
            PromptMeta meta = metadata.get(entry.getKey());
            if (meta == null) {
                throw new IllegalStateException("Prompt '" + entry.getKey()
                        + "' is missing from " + CATALOG_RESOURCE);
            }
            definitions.add(new Definition(
                    entry.getKey(), meta.description(), meta.arguments(), entry.getValue()));
        }
        return List.copyOf(definitions);
    }

    private static Map<String, PromptMeta> loadCatalogMetadata() {
        InputStream in = PromptDefinitions.class.getResourceAsStream(CATALOG_RESOURCE);
        if (in == null) {
            throw new IllegalStateException("Missing MCP catalog resource: " + CATALOG_RESOURCE);
        }
        try (in) {
            JsonNode root = new ObjectMapper().readTree(in);
            JsonNode promptsNode = root.path("prompts");
            if (!promptsNode.isArray()) {
                throw new IllegalStateException("Catalog prompts section is missing or not an array");
            }
            Map<String, PromptMeta> result = new LinkedHashMap<>();
            for (JsonNode node : promptsNode) {
                String name = node.path("name").asText();
                String description = node.path("description").asText();
                List<Argument> args = new ArrayList<>();
                JsonNode argsNode = node.path("arguments");
                if (argsNode.isArray()) {
                    for (JsonNode arg : argsNode) {
                        args.add(new Argument(
                                arg.path("name").asText(),
                                arg.path("description").asText(),
                                arg.path("required").asBoolean(false)));
                    }
                }
                result.put(name, new PromptMeta(description, List.copyOf(args)));
            }
            return Collections.unmodifiableMap(result);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load prompt metadata from " + CATALOG_RESOURCE, e);
        }
    }

    private record PromptMeta(String description, List<Argument> arguments) {
    }

    private static void add(Map<String, Function<Map<String, Object>, String>> map,
            String name, Function<Map<String, Object>, String> renderer) {
        map.put(name, renderer);
    }

    private static Map<String, Function<Map<String, Object>, String>> buildRenderers() {
        Map<String, Function<Map<String, Object>, String>> map = new LinkedHashMap<>();
        add(map, "audit_ontology",
                args -> ""
                        + "Audit the ontology currently open in Protégé and propose fixes.\n\n"
                        + "1. Call get_ontology_context to orient yourself (size, roots, reasoner state), and "
                        + "inspect_imports(check_framework_conflicts=true) when auditing multi-module or "
                        + "multi-framework ontologies.\n"
                        + "2. Call get_project_policy. If policy_loaded=true, call run_project_qc and "
                        + "treat gate=error as an incomplete audit (never as a policy failure or pass). "
                        + "If no policy is present, call validate_ontology(include_quality_smells=true) and "
                        + "validate_governance (plus validate_fol_alignment if the ontology stores FOL/CLIF "
                        + "definitions), and state that this is an ad-hoc interactive audit rather than a "
                        + "reproducible policy-backed gate.\n"
                        + "3. If project QC did not already run a current reasoner stage, call run_reasoner "
                        + "for logical problems. If it reports the ontology "
                        + "INCONSISTENT, call explain_inconsistency to find the contradicting axioms; "
                        + "otherwise call get_unsatisfiable_classes.\n"
                        + "4. For the most important findings, call get_entity_context on the offending "
                        + "terms to understand them before suggesting changes.\n"
                        + "5. Summarise the issues by severity and propose concrete fixes. Use "
                        + "preview_change_set to normalize the exact axioms and run isolated QC "
                        + "without touching the live ontology or Undo stack. Authoring preflight "
                        + "attributes findings against the unchanged baseline so incremental fixes "
                        + "and edits to clean regions remain committable when they introduce no new "
                        + "regressions, while full project/release gates (run_project_qc, "
                        + "run_release_gate) continue to enforce the entire ontology. If a preview "
                        + "reports requires_inconsistency_confirmation=true because a pre-existing "
                        + "contradiction prevents satisfiability verification, show the conflicting "
                        + "axioms from preflight.inconsistency_explanation and ask whether to repair "
                        + "the contradiction first or proceed with confirm_preexisting_inconsistency=true. "
                        + "DO NOT modify anything until I approve. When committing a committable "
                        + "change set, call commit_change_set with its change_set_id and, as "
                        + "expected_revision, its complete base_revision; report any revision_conflict "
                        + "instead of auto-merging.");

        add(map, "explain_class",
                args -> {
                    String cls = str(args, "class", "the class");
                    return ""
                            + "Explain the class \"" + cls + "\" in the active ontology, in plain language.\n\n"
                            + "1. Call get_entity_context with entity=\"" + cls + "\" for its labels, "
                            + "annotations, asserted parents/children/equivalents and disjoints.\n"
                            + "2. Call get_axioms_for_entity for the exact axioms (include_imports=true if "
                            + "it is an imported term).\n"
                            + "3. Call run_reasoner, then get_inferred_relations with entity=\"" + cls
                            + "\" to see what is inferred beyond what is asserted.\n"
                            + "4. Summarise: what the class means, where it sits in the hierarchy, its "
                            + "key restrictions, and anything surprising the reasoner derived.";
                });

        add(map, "add_subclass_safely",
                args -> {
                    String child = str(args, "child", "the child class");
                    String parent = str(args, "parent", "the parent class");
                    return ""
                            + "Assert that \"" + child + "\" is a subclass of \"" + parent + "\", safely.\n\n"
                            + "1. Confirm both terms with get_entity (or search_entities if a name is "
                            + "ambiguous) — resolve to exact IRIs and avoid creating an unintended new "
                            + "entity from a typo.\n"
                            + "2. Call preview_change_set with one operation {op:add, "
                            + "axiom_type:subclass_of, sub:\"" + child + "\", super:\"" + parent
                            + "\"}. Show its normalized delta, base_revision, preflight gate, committable "
                            + "flag, and any new entities. Authoring preflight attributes findings against "
                            + "the unchanged baseline, so clean edits remain committable unless they "
                            + "introduce a regression or error; if requires_inconsistency_confirmation=true, "
                            + "show preflight.inconsistency_explanation and ask whether to repair the "
                            + "pre-existing contradiction first or proceed with "
                            + "confirm_preexisting_inconsistency=true.\n"
                            + "3. After I approve, call commit_change_set with that change_set_id and, as "
                            + "expected_revision, the complete base_revision. Report committed, "
                            + "undo_logged, new_revision, or a "
                            + "revision_conflict; never rebuild or auto-merge a stale preview.\n"
                            + "4. If satisfiability_checked=false, inspect policy_loaded and the preflight "
                            + "reasoner row before retrying. With no policy, or when policy requires a "
                            + "reasoner but reports none/wrong selection, use list_reasoners/set_reasoner "
                            + "and create a fresh preview; fix a reported reasoner error first. If a loaded "
                            + "policy intentionally omits the reasoner stage, selecting a reasoner alone "
                            + "will not add it: disclose that the gate did not check satisfiability and ask "
                            + "whether to update the policy/include the stage or explicitly approve the "
                            + "reviewed change set and commit it as UNVERIFIED. Do the latter as well if no "
                            + "reasoner is available. Only when the change-set tools are unavailable, use "
                            + "apply_changes with verify=\"rollback\" as the direct fallback, after the "
                            + "same UNVERIFIED disclosure when no verdict is possible.";
                });

        add(map, "find_and_fix_unsatisfiable",
                args -> ""
                        + "Diagnose and fix unsatisfiable classes in the active ontology.\n\n"
                        + "1. Call run_reasoner, then get_unsatisfiable_classes(classify_root_causes=true). If the "
                        + "ontology is wholly INCONSISTENT the per-class tools refuse to run — call "
                        + "explain_inconsistency instead for a set of contradicting axioms (its 'minimal' "
                        + "flag reports whether the set was fully minimised; undo_change with peek=true shows "
                        + "whether the LAST edit is the likely culprit).\n"
                        + "2. For each root unsatisfiable class C, call get_explanations (axiom_type=subclass_of, "
                        + "sub=C, super=\"owl:Nothing\", include_derivation_steps=true, "
                        + "include_repair_candidates=true) to get minimal justifications, derivation chains, "
                        + "and blast-radius-ranked minimal hitting-set repair candidates. For unexpected "
                        + "missing inferences, call get_explanations(include_justifications=false, "
                        + "diagnose_missing=true) or diagnose_missing_inference to inspect OWA blockers, "
                        + "missing conjuncts, counter-models, and ranked what-if abduction repairs.\n"
                        + "3. For terms in the justifications, call get_entity_context to understand them.\n"
                        + "4. Propose the smallest set of axiom removals/changes that restores "
                        + "satisfiability. Stage the fix with preview_change_set (op:remove / op:add) "
                        + "so I can inspect the normalized delta and isolated reasoner preflight without "
                        + "mutating the live ontology, and only after I approve call commit_change_set "
                        + "with its change_set_id and complete base_revision as expected_revision (ONE "
                        + "undoable transaction). If the change-set tools are unavailable, apply the "
                        + "batch with apply_changes(verify=\"report\") and then re-synchronize with "
                        + "run_reasoner before confirming with get_unsatisfiable_classes. After "
                        + "committing, run run_reasoner and get_unsatisfiable_classes to confirm "
                        + "satisfiability is restored; a single undo_change reverts the whole batch if needed.");

        add(map, "author_sparql_query",
                args -> {
                    String question = str(args, "question", "the question");
                    return ""
                            + "Write and run a SPARQL query over the ontology open in Protégé to answer: "
                            + question + "\n\n"
                            + "1. Call sparql_schema (pass keyword= a key term from the question to focus "
                            + "it) to get the prefixes and the exact classes, properties (with their "
                            + "domains/ranges) and individuals you can use — note the CURIEs and the "
                            + "example queries.\n"
                            + "2. Draft a SELECT/ASK/CONSTRUCT/DESCRIBE query using ONLY those CURIEs/IRIs "
                            + "(do not invent term names). The ontology's prefixes are auto-prepended, so "
                            + "you can use the CURIEs without PREFIX lines.\n"
                            + "3. Call sparql_validate on the draft. Fix anything in unknown_terms (a typo "
                            + "or wrong vocabulary) and any parse_error until executable=true; set "
                            + "dry_run=true to also run it with a small LIMIT against asserted triples "
                            + "only (note that dry_run ignores reasoner inferences, so an empty dry-run "
                            + "sample is expected for inference-dependent queries).\n"
                            + "4. Run it with sparql_query. If you need triples the reasoner derives "
                            + "(e.g. inferred types or subclasses), set include_inferred=true (run_reasoner "
                            + "first). Refine the pattern and repeat if the results are empty or too broad.\n"
                            + "5. Summarise the answer, and show the final query you used.";
                });

        add(map, "model_domain",
                args -> {
                    String desc = str(args, "description", "the described domain");
                    return ""
                            + "Help me model this in the active ontology: " + desc + "\n\n"
                            + "1. Call get_ontology_context and summarize_ontology(include_patterns=true) to see "
                            + "what already exists and which recurring restriction_patterns, twin_patterns, and "
                            + "relation_signatures the ontology uses (reuse terms, match the naming and IRI style, "
                            + "don't duplicate).\n"
                            + "2. Propose a small set of classes, properties (with domains/ranges) and any "
                            + "individuals. Explain the modelling choices.\n"
                            + "3. Order dependent batches so strict previews resolve against existing terms: "
                            + "first preview the new classes as a create_terms batch (name/label/definition/"
                            + "parents per item) with preview=true and strict=true, showing its complete "
                            + "base_revision and isolated preflight gate without mutating the ontology. "
                            + "4. After I approve the classes, commit that preview with commit_change_set "
                            + "(passing its exact base_revision as expected_revision). Against the new "
                            + "revision where those classes now exist, preview the new properties as a "
                            + "create_properties batch (domain/range/characteristics per item, preview=true, "
                            + "strict=true) and any remaining axioms with preview_change_set (note: previewing "
                            + "properties that reference uncommitted classes up front requires full IRIs and "
                            + "strict=false). After I approve each batch, commit it with commit_change_set "
                            + "using its exact base_revision, refreshing later previews after each commit and "
                            + "reporting conflicts instead of auto-merging. On a server without change sets, "
                            + "use the direct batch/apply_changes workflow and run_project_qc afterwards. "
                            + "Work in small, reviewable batches.";
                });

        add(map, "author_competency_question",
                args -> {
                    String question = str(args, "question", "the requirement");
                    String expected = str(args, "expected", "");
                    return ""
                            + "Turn this requirement into an executable competency question for the active "
                            + "ontology: " + question + "\n\n"
                            + "1. Call list_competency_questions (with check_coverage=true, or "
                            + "analyze_cq_coverage for a full owned-entity coverage audit) to see the existing "
                            + "CQ ids, tiers, and suites in the project's ROBOT-compatible SPARQL directory "
                            + "(robot-sparql-dir *.rq files). "
                            + "For a Scoping requirement before ontology terms exist, you can record a draft CQ "
                            + "directly via add_competency_question(type='Scoping', status='draft', text=...).\n"
                            + "2. Call sparql_schema (keyword= a key term from the question) to get the "
                            + "exact classes/properties and CURIEs. Use ONLY those — do not invent term "
                            + "names.\n"
                            + "3. Draft a SELECT or ASK query that answers the question (include explicit PREFIX "
                            + "declarations for standalone portability — add_competency_question also embeds any "
                            + "missing active-ontology PREFIX declarations the query uses when saving), and choose "
                            + "the pass condition: "
                            + (expected.isEmpty()
                                    ? "nonEmpty | empty | 'count OP N' — pick the one under which a "
                                            + "silent regression would FAIL the suite"
                                    : expected)
                            + ".\n"
                            + "4. Call sparql_validate on the draft; fix anything in unknown_terms and any "
                            + "parse_error until executable=true.\n"
                            + "5. Show me the query, the expected condition, tier/suite/domain metadata, and the target store. After I "
                            + "approve, call add_competency_question with the query, text=\"" + question
                            + "\" and the expected condition (omit 'convention' to follow the existing "
                            + "store; set tier='provisional' for exploratory checks or 'release' for blocking gates; "
                            + "note include_inferred DEFAULTS TO TRUE — set include_inferred=false "
                            + "unless the check should also hold over reasoner-derived triples).\n"
                            + "6. Call run_competency_questions with ids=[the new id] to confirm it passes "
                            + "NOW (an include_inferred CQ needs a classified reasoner — run_reasoner "
                            + "first). If it fails, either refine the query or report the real ontology "
                            + "gap it exposed.";
                });

        add(map, "author_swrl_rule",
                args -> {
                    String rule = str(args, "rule", "the described rule");
                    return ""
                            + "Author this as a SWRL rule in the active ontology: " + rule + "\n\n"
                            + "1. Resolve every class, property, datatype, and individual the rule mentions "
                            + "with search_entities / get_entity and collect their exact IRIs or registered "
                            + "CURIEs (note: opaque-ID ontologies such as OBO/BFO/EMMO also accept single-quoted "
                            + "rdfs:label or skos:prefLabel names in SWRL text syntax, e.g. 'material entity'(?x), "
                            + "while passing an unrecognized IRI mints a new entity unless strict=true is set).\n"
                            + "2. Call list_rules to match the existing rules' style, variable namespace, and "
                            + "metadata conventions (name/rdfs:label, comment/rdfs:comment, enabled/swrla:isRuleEnabled), "
                            + "and avoid duplicating an existing rule.\n"
                            + "3. If the rule needs built-ins (swrlb:, temporal:, swrlm:, swrlx:, sqwrl:, tbox:, "
                            + "abox:, rbox:), call list_swrl_builtins (with optional prefix/query filter) to verify "
                            + "exact built-in names supported by the installed rule-engine bridge.\n"
                            + "4. Draft the rule in SWRL text syntax ('rule', e.g. \"Person(?x) ^ hasAge(?x, ?a) ^ "
                            + "swrlb:greaterThanOrEqual(?a, 18) -> Adult(?x)\") or structured body/head atoms "
                            + "(class, object_property, data_property, data_range, same_as, different_from, builtin) "
                            + "with 'name', 'comment', and 'enabled' (or 'annotations'). Call add_rule with "
                            + "dry_run=true and strict=true (or run_swrl_rules with draft_rules=[...]) to validate "
                            + "syntax, strict entity resolution, DL-safety, built-in arity, and preview the pure "
                            + "inferred axiom delta on an isolated snapshot without mutating the ontology.\n"
                            + "5. Check execution compatibility: if the rule uses built-ins, verify SWRLTab bridge "
                            + "availability via the dry_run execution_preview (or list_plugins); for DL reasoners "
                            + "check list_reasoners and get_reasoner_capabilities (ELK ignores SWRL rules and "
                            + "HermiT rejects swrlb: built-ins — propose set_reasoner if switching DL reasoners "
                            + "helps). Show me the validated rule, any warnings/errors, and the dry-run "
                            + "inference preview before writing.\n"
                            + "6. After I approve, call add_rule (with strict=true) — or update_rule when revising "
                            + "an existing rule atomically — then confirm the live inference via run_swrl_rules "
                            + "(preview apply=false, or apply=true if requested) or run_reasoner + "
                            + "get_inferred_relations / sparql_query(include_inferred=true). If nothing fires, "
                            + "explain why (no matching ABox individuals, rule disabled, built-in/reasoner gap, or "
                            + "mismatched predicates) instead of reporting success.";
                });

        add(map, "refactor_entity_safely",
                args -> {
                    String entity = str(args, "entity", "the term");
                    String goal = str(args, "goal", "the intended change");
                    return ""
                            + "Refactor \"" + entity + "\" in the active ontology. Intended goal: " + goal
                            + ". Choose the SAFE operation and preview before touching anything.\n\n"
                            + "1. Call get_entity_context and get_axioms_for_entity for \"" + entity + "\" "
                            + "to establish the blast radius (how much references it).\n"
                            + "2. Pick the right tool and confirm the semantics with me FIRST:\n"
                            + "   - fix/change an IRI -> rename_entities with mode=\"explicit\" and "
                            + "renames=[{entity, new_iri}] (rewrites every reference; if new_iri already "
                            + "exists in the signature the two entities MERGE — sometimes intended, often not),\n"
                            + "   - retire a published term -> deprecate_entity (keeps the term and optionally "
                            + "strips logical axioms via strip_logical_axioms=true, adds owl:deprecated plus an "
                            + "optional replaced_by pointer and label_prefix such as 'obsolete '; usages are NOT rewritten),\n"
                            + "   - remove a mistake entirely -> delete_entity (removes its declaration "
                            + "and EVERY axiom that references it),\n"
                            + "   - reparent a class -> move_class (replaces its asserted named parents "
                            + "unless keep_other_parents=true; the subtree follows).\n"
                            + "3. Prefer the change-set workflow for any exact axiom add/remove portion: "
                            + "preview_change_set, then commit_change_set with the complete base_revision "
                            + "as expected_revision. "
                            + "All four refactoring macros (rename_entities, delete_entity, move_class, "
                            + "deprecate_entity) support preview=true — show me the change_set_id, "
                            + "base_revision, preflight, committable flag, change count, sample axioms, "
                            + "and (rename) collisions, and run "
                            + "analyze_change_impact(change_set_id=..., include_inferred=true) when needed "
                            + "before committing with commit_change_set (passing the complete base_revision as "
                            + "expected_revision). Note: if delete_entity(preview=true) returns no "
                            + "change_set_id (because ontology-level annotations reference the entity and "
                            + "cannot enter a gated change set), show the preview counts/changes, obtain "
                            + "explicit approval, apply directly, and verify afterwards with run_reasoner "
                            + "and validate_ontology.\n"
                            + "4. Apply/commit ONLY after I approve. Each is a single undo transaction — "
                            + "undo_change with peek=true shows what an undo would revert.\n"
                            + "5. Verify: run_reasoner and get_unsatisfiable_classes; for a broad change "
                            + "also validate_ontology. Report exactly what changed.";
                });

        add(map, "bootstrap_ontology",
                args -> {
                    String iri = str(args, "ontology_iri", "the new ontology IRI");
                    String path = str(args, "path", "");
                    return ""
                            + "Set up a new ontology module " + iri + ", ready for authoring.\n\n"
                            + "1. Confirm the plan with me first: ontology IRI (+ version IRI?), the term "
                            + "namespace, the file location"
                            + (path.isEmpty() ? "" : " (" + path + ")")
                            + ", and which upstream ontologies to import.\n"
                            + "2. Call create_ontology with ontology_iri=\"" + iri + "\""
                            + (path.isEmpty()
                                    ? " (pass 'path' too if a file location is agreed — binding a path now"
                                    : " and path=\"" + path + "\" (binding the path now")
                            + " means an argument-less save_ontology works and write_catalog has a "
                            + "folder). It becomes the active edit target; note it is NOT undoable.\n"
                            + "3. Call set_prefix for the term namespace (and each upstream namespace) so "
                            + "CURIEs render/parse and the saved file is readable.\n"
                            + "4. Add metadata with add_ontology_annotation (e.g. dcterms:title, "
                            + "rdfs:comment, owl:versionInfo). The well-known dcterms/dc/skos/foaf/prov "
                            + "prefixes resolve out of the box; set_prefix any OTHER vocabulary first "
                            + "(or pass full IRIs) — an unregistered prefix is rejected.\n"
                            + "5. For each upstream ontology call add_import with its IRI, passing "
                            + "'document' (a path/URL) so the import resolves NOW — then check the "
                            + "result's 'resolved' flag: an unresolved import's terms stay INVISIBLE to "
                            + "lookups and reasoning until its document is loaded.\n"
                            + "6. Call save_ontology (pass 'path' here if the ontology is still untitled "
                            + "— an argument-less save has nowhere to write), then write_catalog so the "
                            + "local imports re-open offline in Protégé.\n"
                            + "7. Verify with get_ontology_context (imports resolved, prefixes right), and "
                            + "once the first terms exist run validate_governance with "
                            + "required_namespaces=[the term namespace] to catch IRIs minted outside it.";
                });

        add(map, "release_readiness_check",
                args -> {
                    String profile = str(args, "profile", "DL");
                    String ns = str(args, "namespace", "");
                    return ""
                            + "Run a release-readiness check on the active ontology and tell me whether it "
                            + "is safe to ship.\n\n"
                            + "1. Call get_ontology_context, and list_ontologies to see which loaded "
                            + "ontologies have unsaved changes.\n"
                            + "2. Call get_project_policy. If policy_loaded=true, call run_project_qc and "
                            + "run_release_gate (which verifies import lock, version IRI rules, round-trip "
                            + "serialization, and baseline diffs without mutating disk). A required stage "
                            + "that is skipped, errors, uses the wrong reasoner, or lacks its persisted "
                            + "asset must yield gate=error and a DO-NOT-SHIP verdict.\n"
                            + "3. Only when no policy exists, run ad-hoc release checks: call run_reasoner, "
                            + "then run_project_qc with stages=[\"reasoner\",\"profile\",\"governance\","
                            + "\"structural\",\"cqs\"] and owl_profile=\"" + profile + "\", "
                            + "required_stages set to the same list, and error_on_missing_required=true. "
                            + "Do not waive a missing CQ/SHACL/invariant stage merely because its backing "
                            + "data is absent.\n"
                            + "4. In that no-policy fallback, call validate_governance with owl_profile=\""
                            + profile + "\", "
                            + "required_annotations=[\"label\",\"definition\"]"
                            + (ns.isEmpty()
                                    ? " and, if the project has a required term namespace, "
                                            + "required_namespaces=[that namespace]"
                                    : " and required_namespaces=[\"" + ns + "\"]")
                            + " — report policy violations per check (profile leaks, wrong-namespace "
                            + "IRIs, missing annotations, import-layering).\n"
                            + "5. If the active ontology has a saved document, call semantic_diff with "
                            + "right_document= that file (mode=\"asserted\" or \"both\") to summarise "
                            + "axiom-level and inferred changes since the last save (check ontology-level "
                            + "annotations, owl:imports declarations, and ontology/version IRI changes "
                            + "separately via get_ontology_context).\n"
                            + "6. Summarise every gate and finding by severity and give a clear ship / "
                            + "do-not-ship verdict. DO NOT save or publish anything until I approve; after "
                            + "approval, call save_ontology (all=true if several ontologies are dirty), "
                            + "write_catalog when there are locally-loaded imports, and prepare_release "
                            + "when cutting a formal release bundle.";
                });

        add(map, "author_definition_qc",
                args -> {
                    String entity = str(args, "entity", "");
                    String genus = str(args, "genus", "");
                    String diff = str(args, "differentiae", "");
                    String ns = str(args, "namespace", "");
                    String targetProse = entity.isEmpty() ? "the target class or property" : entity;
                    String entityStep1 = entity.isEmpty()
                            ? "First ask me which class or property to define (or confirm the target term "
                                    + "from context) before inspecting it. Then inspect the existing neighbourhood "
                                    + "and annotation conventions: call get_ontology_context, "
                                    + "get_entity_context(entity=<target>, include_logical_renderings=true, "
                                    + "fol_style=\"definition_body\"), and get_axioms_for_entity"
                            : "Inspect the existing neighbourhood and annotation conventions: call "
                                    + "get_ontology_context, get_entity_context(entity=\"" + entity + "\", "
                                    + "include_logical_renderings=true, fol_style=\"definition_body\"), and get_axioms_for_entity";
                    return ""
                            + "Author a grounded Aristotelian (genus + differentia) textual definition "
                            + "and matching OWL formalization for " + targetProse + ", then verify with QC.\n\n"
                            + "1. " + entityStep1
                            + (genus.isEmpty() ? "." : ", plus get_entity_context on genus \"" + genus + "\".")
                            + " Also call get_project_policy to check required definition annotation "
                            + "properties (such as skos:definition, dcterms:description, or project-declared "
                            + "definition/logic annotations derived from logical_renderings) and label conventions.\n"
                            + "2. Check sibling subclasses under "
                            + (genus.isEmpty() ? "the parent genus class" : "\"" + genus + "\"")
                            + " so the distinguishing differentia"
                            + (diff.isEmpty() ? "" : " (" + diff + ")")
                            + " cleanly differentiates " + (entity.isEmpty() ? "the target term" : "\"" + entity + "\"")
                            + " from siblings without circular "
                            + "phrasing, disjunctive catch-alls, or negative-only definitions.\n"
                            + "3. Draft one crisp definition of the form \"A <genus> that <differentiae>.\" "
                            + "alongside minimal candidate OWL axioms (SubClassOf / EquivalentClasses "
                            + "restrictions using declared vocabulary; search_entities first if unsure), and "
                            + "check the drafted text yourself against circular phrasing and unformalized "
                            + "term mentions before proposing it.\n"
                            + "4. Dry-run and check alignment BEFORE writing: put BOTH the drafted definition "
                            + "annotation (annotation_assertion) and the candidate OWL axioms into "
                            + "preview_change_set(strict=true) using the default preflight gates (do not "
                            + "narrow gates=[\"reasoner\"] alone, which skips profile, governance, and "
                            + "structural checks). Note that get_explanations "
                            + "and explain_inconsistency inspect only the LIVE ontology, not an uncommitted "
                            + "preview snapshot: if the preview reports a new unsatisfiable class or "
                            + "inconsistency, diagnose and repair the candidate axioms using the live axioms "
                            + "of the involved classes (get_axioms_for_entity / get_explanations on live "
                            + "entailments) and re-preview until clean.\n"
                            + "5. Present the candidate definition, axioms, and preview gate results clearly; "
                            + "wait for confirmation before applying with commit_change_set (or, if change-set "
                            + "tools are unavailable, apply_changes with verify=\"rollback\"). "
                            + "After committing, run post-commit verification on the live ontology: "
                            + "validate_ontology(include_quality_smells=true) (checking circular_definition "
                            + "and unformalized_definition_mention), validate_fol_alignment (if an FOL/CLIF "
                            + "definition was authored or stored), validate_governance"
                            + (ns.isEmpty() ? " (passing required_annotations=[\"label\",\"definition\"]), "
                                    : " with required_namespaces=[\"" + ns + "\"] and "
                                            + "required_annotations=[\"label\",\"definition\"], ")
                            + "and run_competency_questions if CQs cover this term.";
                });

        add(map, "audit_axioms_aba",
                args -> {
                    String focus = str(args, "focus", "the active ontology");
                    String scope = str(args, "scope", "active");
                    return ""
                            + "Run a guided Axiom-by-Axiom (AbA) review around " + focus
                            + " (scope=" + scope + ") to surface missing constraints and high-risk "
                            + "axioms before committing.\n\n"
                            + "1. Inspect active ontology vocabulary and structure: call "
                            + "get_ontology_context, summarize_ontology, sparql_schema, and "
                            + "validate_ontology (check_profile=true, include_quality_smells=true). If a "
                            + "specific entity or module is targeted (\"" + focus + "\"), also call "
                            + "get_entity_context and get_axioms_for_entity.\n"
                            + "2. Systematically audit axiom gaps axiom-by-axiom (AbA): check sibling "
                            + "disjoint_classes mutual-exclusivity gaps, missing or over-broad object/data "
                            + "property domain and range axioms, missing sub_object_property_of hierarchy "
                            + "links, quality smells (asymmetric_inverse_property, multiple_domain_or_range, "
                            + "subproperty_domain_range_mismatch, punning_usage), and high-risk quantifier or "
                            + "equivalence over-commitments ('some' vs 'only', broad EquivalentClasses).\n"
                            + "3. Verify candidate entailments and potential conflicts with execute_dl_query "
                            + "and get_explanations, and put ambiguous domain choices to the user via "
                            + "ask_user_choice (when running inside the Protégé Ontology Assistant; for "
                            + "external MCP clients where ask_user_choice is unavailable, present the "
                            + "options directly in chat and wait for the user's reply instead of "
                            + "auto-selecting default_option).\n"
                            + "4. Dry-run candidate axioms in bounded batches via "
                            + "preview_change_set (strict=true, gates=[\"reasoner\"]). Note that "
                            + "get_explanations and explain_inconsistency inspect only the LIVE ontology "
                            + "(not an uncommitted preview snapshot): if a preview introduces an "
                            + "unsatisfiable class or inconsistency, diagnose the conflict from the "
                            + "candidate axioms together with live axioms/justifications of the involved "
                            + "classes, adjust the batch, and re-preview until clean.\n"
                            + "5. DO NOT modify anything until I approve: present each batch's normalized "
                            + "delta and reasoner gate result and wait for my approval. Only after I approve "
                            + "commit that batch via commit_change_set, passing the preview's complete "
                            + "base_revision as expected_revision.";
                });

        add(map, "triage_mappings",
                args -> {
                    String source = str(args, "source", "<staged candidate store or source TSV>");
                    String mode = str(args, "mode", "replace");
                    return "Triage external SSSOM alignment candidates into the governed canonical "
                            + "mapping store without auto-promoting ambiguous or conflicting hits.\n\n"
                            + "1. Inspect current revisions first by calling preview_mapping_triage "
                            + "(which returns mapping_revision and candidate_revision without writing).\n"
                            + "2. If staging a new external matcher TSV or record batch (source=\"" + source
                            + "\"), call stage_mapping_candidates(expected_candidate_revision, source/records, "
                            + "mode=\"" + mode + "\", confirm=true); invalid rows stay isolated in "
                            + "the candidate sidecar and never mutate the canonical store.\n"
                            + "3. Run preview_mapping_triage (use cursor, min_confidence, subject_prefix, "
                            + "only_conflicts, include_entity_context=true, and semantic_check='reasoner' for "
                            + "large or high-risk batches) to examine recommended_accept (UNCONTESTED "
                            + "hits only), conflict_groups, semantic_findings, deferred, and blocked_invalid.\n"
                            + "4. For each competing conflict group in conflict_groups (or ambiguous tie), "
                            + "present its ask_user_choice_prompt options via ask_user_choice (inside the "
                            + "Protégé Ontology Assistant) or, for external MCP clients where "
                            + "ask_user_choice is unavailable, present the options directly in chat and "
                            + "wait for the curator's reply so the curator selects a winner or defers the "
                            + "group. A group's default_option is only a suggestion: it is NOT in "
                            + "recommended_accept and must never be auto-selected.\n"
                            + "5. Promote accepted mapping_ids and discard rejected ids "
                            + "(with optional reject_reasons) in one atomic dual-CAS call using "
                            + "commit_mapping_triage(expected_mapping_revision, expected_candidate_revision, "
                            + "accept_mapping_ids, reject_mapping_ids, confirm=true), then verify with "
                            + "validate_mappings. accept_mapping_ids = recommended_accept ids PLUS only "
                            + "the candidate the curator explicitly chose in each conflict group; never add "
                            + "a group member the curator deferred or did not choose.";
                });

        add(map, "extract_ontology_patterns",
                args -> {
                    String targetFormat = str(args, "format", "");
                    String focus = str(args, "focus", "the active ontology");
                    boolean formatSpecified = !targetFormat.isBlank();
                    String header = formatSpecified
                            ? "Extract reusable modeling patterns from " + focus
                                    + " and export them deterministically in '" + targetFormat + "' format.\n\n"
                            : "Extract reusable modeling patterns from " + focus
                                    + " and export them deterministically in the template format(s) chosen by the user.\n\n";
                    String exportStep = formatSpecified
                            ? "4. Call export_ontology_template(pattern=..., format=\"" + targetFormat
                                    + "\", extract_instances_from={...}, verify_against_ontology=true) so the server "
                                    + "deterministically extracts exact existing entity bindings once, emits strict "
                                    + "target syntax, and verifies round-trip OWL fidelity against the active ontology.\n"
                            : "4. Because no target format was specified, present the discovered patterns and ask the "
                                    + "user which supported format(s) to export — 'ottr' (stOTTR/Lutra-compatible, "
                                    + "full OWL expressivity including nested expressions), 'robot' (ROBOT TSV/CSV, "
                                    + "spreadsheet-friendly tabular authoring), or both — using ask_user_choice (inside the Protégé "
                                    + "Ontology Assistant; for external MCP clients where ask_user_choice is unavailable, "
                                    + "ask in chat) before writing files. Then call export_ontology_template with only "
                                    + "the user's chosen format (or targets=[...] if they chose both), "
                                    + "extract_instances_from={...}, and verify_against_ontology=true.\n";
                    String pathConvention = "   When writing files to disk without an explicit user path, "
                            + "organize exports by format under templates/<format>/ (e.g. "
                            + "templates/ottr/<pattern>.stottr + <pattern>-instances.stottr, "
                            + "templates/robot/<pattern>.tsv) "
                            + "using consistent kebab-case filenames.\n";
                    return header
                            + "1. Gather structural evidence: call get_ontology_context (for prefixes, roots, "
                            + "and properties) and summarize_ontology(include_patterns=true) to inspect "
                            + "restriction_patterns, variable_filler_patterns, composite_class_profiles, "
                            + "twin_patterns, and relation_signatures.\n"
                            + "2. Inspect exemplar entities in batches using get_entity_context(entities=[...], "
                            + "include_logical_renderings=true, include_siblings=true) to examine exact "
                            + "asserted OWL axioms and annotation profiles.\n"
                            + "3. Synthesize one or more canonical Pattern IR definitions (id, prefixes, "
                            + "typed parameters, entity slots, axioms, disjoint_groups), choosing meaningful "
                            + "parameter names and distinguishing fixed vocabulary from variable slots.\n"
                            + exportStep
                            + pathConvention
                            + "5. Review verification.missing_in_template, verification.extra_in_template, "
                            + "verification.single_entity_verified, verification.unverified_siblings, and "
                            + "extraction_summary (coverage_ratio, unmatched_sample, partial_sample); "
                            + "refine the Pattern IR until fidelity_ratio and entity coverage are acceptable "
                            + "(avoiding single-entity overfitting when sibling classes share the parent), "
                            + "then reuse the exported template (with libraries when using OTTR) via "
                            + "preview_ontology_template + commit_change_set to author new axioms.";
                });

        return Collections.unmodifiableMap(map);
    }

    public static String str(Map<String, Object> args, String key, String fallback) {
        if (args == null) {
            return fallback;
        }
        Object v = args.get(key);
        if (v == null) {
            return fallback;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? fallback : s;
    }
}
