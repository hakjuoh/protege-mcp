---
title: Prompts
nav_order: 7
permalink: /prompts/
---

# Prompts
{: .no_toc }

MCP *prompts* are reusable, guided ontology workflows you pick in your MCP client (Claude Code, Codex, Antigravity, OpenCode, VS Code, Claude Desktop). Each one expands to a single user message that tells the model which Protégé MCP tools to call and in what safe order — orient with context first, preview destructive edits, confirm before writing, and verify with the reasoner. Prompts are pure templates: they carry no model access and cause no side effects; all real work happens through the tools they instruct.
{: .fs-6 .fw-300 }

All 15 prompts are exposed by the live Protégé MCP server. The headless `stdio` server (`protege-mcp-cli serve --transport stdio`) exposes the five headless-applicable prompts (`audit_ontology`, `author_sparql_query`, `author_competency_question`, `triage_mappings`, and `extract_ontology_patterns`) and excludes prompts whose primary workflow requires live-only editor, Undo, or commit tools. Both servers also expose all four static `protege://guides/*` MCP resources.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `audit_ontology`

Audits the ontology currently open in Protégé for modelling-quality, governance, and logical problems and proposes fixes, without changing anything until you approve. Reach for it when you want a full health check of the active ontology before doing further work.

**Arguments**

None.

**Workflow**

1. Call `get_ontology_context` to orient (size, roots, reasoner state), and `inspect_imports(check_framework_conflicts=true)` when auditing multi-module or multi-framework ontologies.
2. Call `get_project_policy`; when loaded, run `run_project_qc` and treat `gate=error` as an incomplete audit, never a pass/fail policy verdict. With no policy, run an ad-hoc `validate_ontology(include_quality_smells=true)` + `validate_governance` audit and note that it is not a reproducible project gate.
3. If project QC did not already run a current reasoner stage, call `run_reasoner` for logical problems. If it reports the ontology INCONSISTENT, call `explain_inconsistency` to find the contradicting axioms; otherwise call `get_unsatisfiable_classes`.
4. For the most important findings, call `get_entity_context` on the offending terms to understand them before suggesting changes.
5. Summarise the issues by severity and propose concrete fixes with `preview_change_set`. After approval,
   pass its exact id/revision to `commit_change_set`; a revision conflict is reported rather than merged.
   Authoring preflight attributes findings against the unchanged baseline so incremental fixes remain
   committable when they introduce no new regressions (with explicit confirmation when pre-existing
   inconsistency prevents satisfiability verification).

---

## `explain_class`

Explains a single class in plain language — its definition, its neighbourhood in the hierarchy, and what the reasoner infers about it beyond the asserted axioms. Reach for it to understand an unfamiliar or imported term before working with it.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `class` | yes | Class IRI or display name. |

**Workflow**

1. Call `get_entity_context` with `entity` set to the class for its labels, annotations, asserted parents/children/equivalents and disjoints.
2. Call `get_axioms_for_entity` for the exact axioms (`include_imports=true` if it is an imported term).
3. Call `run_reasoner`, then `get_inferred_relations` with `entity` set to the class, to see what is inferred beyond what is asserted.
4. Summarise what the class means, where it sits in the hierarchy, its key restrictions, and anything surprising the reasoner derived.

---

## `add_subclass_safely`

Adds a subclass relationship safely: it confirms both terms exist (to avoid minting a new entity from a typo), previews the change with an isolated gate that — when a reasoner is selected — refuses to commit an edit that breaks satisfiability, then commits the reviewed preview (on servers without change sets it falls back to apply with automatic `verify=rollback`; with no reasoner available the edit is labelled UNVERIFIED). Reach for it when you want to assert `child SubClassOf parent` with full guardrails.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `child` | yes | Subclass — IRI, name, or Manchester class expression. |
| `parent` | yes | Superclass — IRI, name, or Manchester class expression. |

**Workflow**

1. Confirm both terms with `get_entity` (or `search_entities` if a name is ambiguous) — resolve to exact IRIs and avoid creating an unintended new entity from a typo.
2. Call `preview_change_set` with `{op:add, axiom_type:subclass_of, sub:child, super:parent}` and show its normalized delta, complete base revision, and isolated preflight gate.
3. After approval, call `commit_change_set` with the exact id/revision. Report its Undo/new-revision result or a conflict; never rebuild a stale preview automatically.
4. If `satisfiability_checked=false`, inspect `policy_loaded` and the preflight reasoner row before retrying. With no policy, or when policy requires a reasoner but reports none/wrong selection, use `list_reasoners`/`set_reasoner` and create a fresh preview; fix a reported reasoner error first. If a loaded policy intentionally omits the reasoner stage, selecting a reasoner alone will not add it: disclose that satisfiability was not checked and ask whether to update/include the policy stage or explicitly approve committing the reviewed change set as **UNVERIFIED**. Use the same explicit approval when no reasoner is available. Only on a server without change-set tools fall back to `apply_changes verify=rollback`.

---

## `find_and_fix_unsatisfiable`

Finds unsatisfiable classes, explains why each one is unsatisfiable using minimal justifications, and proposes the smallest set of changes to restore satisfiability — including the wholly-inconsistent case, where it switches to `explain_inconsistency`. Reach for it to debug logical contradictions in the active ontology.

**Arguments**

None.

**Workflow**

1. Call `run_reasoner`, then `get_unsatisfiable_classes(classify_root_causes=true)`. If the ontology is wholly INCONSISTENT the per-class tools refuse to run — call `explain_inconsistency` instead for a set of contradicting axioms (its `minimal` flag reports whether the set was fully minimised; `undo_change` with `peek=true` shows whether the last edit is the likely culprit).
2. For each root unsatisfiable class C, call `get_explanations` (`axiom_type=subclass_of`, `sub=C`, `super="owl:Nothing"`, `include_derivation_steps=true`, `include_repair_candidates=true`) to get minimal justifications, derivation chains, and blast-radius-ranked minimal hitting-set repair candidates. For unexpected missing inferences, call `get_explanations(include_justifications=false, diagnose_missing=true)` or `diagnose_missing_inference` to inspect OWA blockers, missing conjuncts, counter-models, and ranked what-if abduction repairs.
3. For terms in the justifications, call `get_entity_context` to understand them.
4. Propose the smallest set of axiom removals/changes that restores satisfiability; stage the fix with `preview_change_set` (`op:remove` / `op:add`) and, only after you approve, commit atomically via `commit_change_set` (passing the preview's complete `base_revision` as `expected_revision`). On servers without change-set tools, apply with `apply_changes(verify="report")` and re-synchronize with `run_reasoner` before confirming with `get_unsatisfiable_classes`; a single `undo_change` reverts the whole batch if needed.

---

## `author_sparql_query`

Authors a SPARQL query that answers a plain-language question: it discovers the available vocabulary, drafts a query using only real terms, validates it, and runs it — refining until the results are right. Reach for it to query the active ontology without hand-writing prefixes or guessing CURIEs.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `question` | yes | The question to answer in plain words. |

**Workflow**

1. Call `sparql_schema` (pass `keyword=` a key term from the question to focus it) to get the prefixes and the exact classes, properties (with their domains/ranges) and individuals to use — note the CURIEs and example queries.
2. Draft a SELECT/ASK/CONSTRUCT/DESCRIBE query using ONLY those CURIEs/IRIs (do not invent term names); the ontology's prefixes are auto-prepended, so CURIEs work without PREFIX lines.
3. Call `sparql_validate` on the draft; fix anything in `unknown_terms` (a typo or wrong vocabulary) and any `parse_error` until `executable=true`, and set `dry_run=true` to also run it with a small LIMIT and sanity-check sample results.
4. Run it with `sparql_query`; if you need triples the reasoner derives (e.g. inferred types or subclasses), set `include_inferred=true` (run `run_reasoner` first). Refine the pattern and repeat if results are empty or too broad.
5. Summarise the answer and show the final query used.

---

## `model_domain`

Models a described domain incrementally: it proposes a small set of terms that fit what already exists, shows the exact batches before applying, applies them atomically with verification, and gates the result with the QC suite. Reach for it to grow the active ontology in small, reviewable batches from a plain-language description.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `description` | yes | What to model (the domain in plain words). |

**Workflow**

1. Call `get_ontology_context` and `summarize_ontology(include_patterns=true)` to see what already exists and which recurring `restriction_patterns`, `twin_patterns`, and `relation_signatures` the ontology uses (reuse terms, match the naming and IRI style, don't duplicate).
2. Propose a small set of classes, properties (with domains/ranges) and any individuals, explaining the modelling choices.
3. Preview classes with `create_terms preview=true`, properties with `create_properties preview=true`, and remaining axioms with `preview_change_set`; show each complete base revision and preflight gate.
4. After approval, commit each reviewed preview with `commit_change_set`, refreshing later previews after every commit. Servers without change sets fall back to direct batches/`apply_changes`, followed by `run_project_qc`.

---

## `author_competency_question`

Turns a plain-language requirement into a stored, executable competency question: it discovers the vocabulary, drafts and validates the query, stores it following the project's existing convention, and runs it once to confirm. Reach for it to grow the CQ regression suite one requirement at a time.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `question` | yes | The requirement/competency question in plain words. |
| `expected` | no | Pass condition: `nonEmpty` (default) \| `empty` \| `count OP N`. |

**Workflow**

1. Call `list_competency_questions` (with `check_coverage=true`, or `analyze_cq_coverage` for a full owned-entity coverage audit) to see the existing CQ ids, tiers, and suites in the project's ROBOT-compatible SPARQL directory (`robot-sparql-dir`, `*.rq` files).
2. Call `sparql_schema` (`keyword=` a key term from the question) to get the exact classes/properties and CURIEs; use only those.
3. Draft a SELECT or ASK query that answers the question, and choose the pass condition — the one under which a silent regression would FAIL the suite.
4. Call `sparql_validate` on the draft; fix anything in `unknown_terms` and any `parse_error` until `executable=true`.
5. Show the query, the expected condition, tier/suite/domain metadata, and the target store; after you approve, call `add_competency_question` with the query, `text=` the requirement and the expected condition (omit `convention` to follow the existing store; set `tier='provisional'` for exploratory checks or `'release'` for blocking gates; note `include_inferred` **defaults to true** — set `include_inferred=false` unless the check should also hold over reasoner-derived triples).
6. Call `run_competency_questions` with `ids=[the new id]` to confirm it passes now (an `include_inferred` CQ needs a classified reasoner — `run_reasoner` first). If it fails, either refine the query or report the real ontology gap it exposed.

---

## `author_swrl_rule`

Authors a SWRL rule from a plain-language description with full multi-ecosystem entity resolution, built-in catalog verification, zero-mutation `dry_run` preflight & firing preview, atomic updates, and execution-engine compatibility checks (SWRLTab/Drools bridge vs. DL reasoners such as HermiT and ELK). Reach for it to add or refine a rule that is validated and verified to fire instead of failing or becoming a silent no-op.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `rule` | yes | The rule to express, in plain words (if X then Y). |

**Workflow**

1. Resolve every class, property, datatype, and individual the rule mentions with `search_entities` / `get_entity` and collect their exact IRIs or registered CURIEs (opaque-ID ontologies such as OBO/BFO/EMMO also accept unambiguous single-quoted `rdfs:label` or `skos:prefLabel` names in SWRL text syntax, e.g. `'material entity'(?x)`, while `strict=true` prevents unintended entity minting).
2. Call `list_rules` to match the existing rules' style, variable namespace, and SWRLTab metadata conventions (`name`/`rdfs:label`, `comment`/`rdfs:comment`, `enabled`/`swrla:isRuleEnabled`), and avoid duplicating an existing rule.
3. If the rule needs built-ins (`swrlb:`, `temporal:`, `swrlm:`, `swrlx:`, `sqwrl:`, `tbox:`, `abox:`, `rbox:`), call `list_swrl_builtins` (with optional `prefix`/`query` filter) to verify exact built-in names supported by the installed rule-engine bridge.
4. Draft the rule in SWRL text syntax (`rule`, e.g. `Person(?x) ^ hasAge(?x, ?a) ^ swrlb:greaterThanOrEqual(?a, 18) -> Adult(?x)`) or structured `body`/`head` atoms (`class`, `object_property`, `data_property`, `data_range`, `same_as`, `different_from`, `builtin`) with `name`, `comment`, and `enabled` (or `annotations`). Call `add_rule` with `dry_run=true` and `strict=true` (or `run_swrl_rules` with `draft_rules=[...]`) to validate syntax, strict entity resolution, DL-safety, built-in arity, and preview the pure inferred axiom delta on an isolated snapshot without mutating the ontology.
5. Check execution compatibility: if the rule uses built-ins, verify SWRLTab bridge availability via the `dry_run` `execution_preview` (or `list_plugins`); for DL reasoners check `list_reasoners` and `get_reasoner_capabilities` (ELK ignores SWRL rules and HermiT rejects `swrlb:` built-ins — propose `set_reasoner` if switching DL reasoners helps). Show the validated rule, any warnings/errors, and the dry-run inference preview before writing.
6. After you approve, call `add_rule` (`strict=true`) — or `update_rule` when revising an existing rule atomically — then confirm live inference via `run_swrl_rules` (preview `apply=false`, or `apply=true` if requested) or `run_reasoner` + `get_inferred_relations` / `sparql_query(include_inferred=true)`. If nothing fires, explain why (no matching ABox individuals, rule disabled, built-in/reasoner gap, or mismatched predicates) instead of reporting success.

---

## `refactor_entity_safely`

Renames, deprecates, deletes or moves a term the safe way: blast radius first, the right tool for the intent (rename rewrites references, deprecate keeps them, delete removes them, move reparents), dry-run previews, your confirmation, then verification. Reach for it before any high-blast-radius change to a term.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `entity` | yes | The term to refactor: IRI or display name. |
| `goal` | yes | What to achieve: rename \| deprecate \| delete \| move (plain words are fine). |

**Workflow**

1. Call `get_entity_context` and `get_axioms_for_entity` to establish the blast radius (how much references the term).
2. Pick the right tool and confirm the semantics first: `rename_entities` (`mode="explicit"`, `renames=[{entity, new_iri}]`) rewrites every reference (if `new_iri` already exists in the signature the two entities MERGE); `deprecate_entity` keeps the term and optionally strips logical axioms via `strip_logical_axioms=true`, adds `owl:deprecated` plus an optional `replaced_by` pointer and `label_prefix` (such as `"obsolete "`); `delete_entity` removes its declaration and every referencing axiom; `move_class` replaces its asserted named parents (unless `keep_other_parents=true`) and the subtree follows.
3. Prefer `preview_change_set`/`commit_change_set` for exact axiom add/remove portions. All four refactoring macros (`rename_entities`, `delete_entity`, `move_class`, `deprecate_entity`) support `preview=true`, returning `change_set_id`, `base_revision`, `preflight`, `committable`, change counts, sample axioms, and (for rename) `collisions`; run `analyze_change_impact(change_set_id=..., include_inferred=true)` when needed before committing via `commit_change_set`.
4. Apply only after you approve; each operation is a single undo transaction, and `undo_change` with `peek=true` shows what an undo would revert.
5. Verify with `run_reasoner` and `get_unsatisfiable_classes` (plus `validate_ontology` for a broad change), and report exactly what changed.

---

## `bootstrap_ontology`

Starts a new ontology module correctly: creates it bound to a file, sets prefixes and metadata, adds imports that actually resolve, saves, and writes the catalog so the module re-opens offline. Reach for it to begin a new module without the classic dangling-import and missing-catalog mistakes.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `ontology_iri` | yes | IRI of the new ontology. |
| `path` | no | File path to bind the ontology to (optional but recommended). |

**Workflow**

1. Confirm the plan first: ontology IRI (+ version IRI?), the term namespace, the file location, and which upstream ontologies to import.
2. Call `create_ontology` with the `ontology_iri` (and `path` — binding a path now means an argument-less `save_ontology` works and `write_catalog` has a folder). It becomes the active edit target; note it is not undoable.
3. Call `set_prefix` for the term namespace (and each upstream namespace) so CURIEs render/parse and the saved file is readable.
4. Add metadata with `add_ontology_annotation` (e.g. `dcterms:title`, `rdfs:comment`, `owl:versionInfo`).
5. For each upstream ontology call `add_import` with its IRI, passing `document` (a path/URL) so the import resolves now — then check the result's `resolved` flag: an unresolved import's terms stay invisible to lookups and reasoning until its document is loaded.
6. Call `save_ontology` (passing `path` here if the ontology is still untitled — an argument-less save has nowhere to write), then `write_catalog` so the local imports re-open offline in Protégé.
7. Verify with `get_ontology_context` (imports resolved, prefixes right), and once the first terms exist run `validate_governance` with `required_namespaces=[the term namespace]` to catch IRIs minted outside it.

---

## `release_readiness_check`

Runs the full quality gate over the active ontology — reasoner, OWL 2 profile, structural checks, competency questions, governance policy, and a diff against the last saved document — and only saves the artifacts after your approval. Reach for it before shipping a version.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `profile` | no | OWL 2 profile the project must stay in: DL (default), EL, QL or RL. |
| `namespace` | no | The project's required term namespace, for the governance IRI policy. |

**Workflow**

1. Call `get_ontology_context`, and `list_ontologies` to see which loaded ontologies have unsaved changes.
2. Call `get_project_policy`; if loaded, call `run_project_qc` and `run_release_gate`. Any required stage that skips/errors, uses the wrong reasoner, or lacks an asset makes `gate=error` and the verdict DO NOT SHIP.
3. Only when no policy exists, call `run_reasoner`, then `run_project_qc` with `stages=["reasoner","profile","governance","structural","cqs"]`, the project's `owl_profile`, the same `required_stages`, and `error_on_missing_required=true`; do not waive missing backing data as a benign skip.
4. In that no-policy fallback, call `validate_governance` with the project's `owl_profile`, `required_annotations=["label","definition"]` and (when known) `required_namespaces` — policy violations are reported per check.
5. If the active ontology has a saved document, call `semantic_diff` with `right_document=` that file (`mode="asserted"` or `"both"`) to summarise axiom-level and inferred changes since the last save.
6. Summarise every gate and finding by severity with a clear ship / do-not-ship verdict. Nothing is saved or published until you approve; after approval, call `save_ontology` (`all=true` if several ontologies are dirty), `write_catalog` when there are locally-loaded imports, and `prepare_release` when cutting a formal release bundle.

---

## `author_definition_qc`

Drafts a non-circular Aristotelian (genus + differentia) definition paired with matching OWL class axioms, and verifies both together with `preview_change_set(strict=true)` using the default preflight gates, live-ontology diagnosis on any preview conflict, and post-commit governance, QC, and competency-question checks.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `entity` | no | Target class or property IRI or display name (optional). |
| `genus` | no | Parent genus class or super-property (optional). |
| `differentiae` | no | Distinguishing features in plain words (optional). |
| `namespace` | no | Required project term namespace for governance checks (optional). |

**Workflow**

1. Call `get_ontology_context`, `get_entity_context(entity, include_logical_renderings=true, fol_style="definition_body")` on the target `entity` (and `genus` if given), `get_axioms_for_entity`, and `get_project_policy` to check required definition annotation properties (e.g. `skos:definition`, `dcterms:description`, or project-declared definition/logic annotations derived from `logical_renderings`) and label conventions.
2. Inspect sibling subclasses under the parent genus class so the distinguishing differentiae separate the target from siblings without circularity, disjunctive catch-alls, or negative-only phrasing.
3. Draft `"A <genus> that <differentiae>."` alongside minimal candidate OWL axioms (`SubClassOf` / `EquivalentClasses` restrictions grounded via `search_entities`).
4. Dry-run and check alignment before writing by putting **both** the drafted definition annotation (`annotation_assertion`) and the candidate OWL axioms into `preview_change_set(strict=true)` using the default preflight gates (do not narrow to `gates=["reasoner"]` alone, which skips profile, governance, and structural checks). Because `get_explanations` and `explain_inconsistency` inspect only the live ontology rather than an uncommitted preview snapshot, diagnose and repair any preview-reported unsatisfiable class or inconsistency using the live axioms of the involved classes (`get_axioms_for_entity` / `get_explanations` on live entailments) and re-preview until clean.
5. Present the candidate definition, candidate axioms, and preview gate results clearly and wait for approval before applying with `commit_change_set` (or, if change-set tools are unavailable, `apply_changes` with `verify="rollback"`). After committing, run post-commit verification on the live ontology: `validate_ontology(include_quality_smells=true)` (checking `circular_definition` and `unformalized_definition_mention`), `validate_fol_alignment` (when FOL/CLIF definitions are authored or stored), `validate_governance` (`required_annotations=["label","definition"]` plus optional `required_namespaces`), and `run_competency_questions` when CQs cover the term.

---

## `audit_axioms_aba`

Runs a guided Axiom-by-Axiom (AbA) review of sibling `disjoint_classes`, property `domain`/`range`, `sub_object_property_of` gaps, and high-risk axioms using `sparql_schema` and `preview_change_set(strict=true, gates=["reasoner"])`.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `focus` | no | Target entity, axiom group, or module focus (optional). |
| `scope` | no | Inspection scope hint: `active` (default) or `imports_closure`. |

**Workflow**

1. Gather vocabulary and diagnostics with `get_ontology_context`, `summarize_ontology`, `sparql_schema`, and `validate_ontology` (`check_profile=true`, `include_quality_smells=true`), plus `get_entity_context` and `get_axioms_for_entity` when a specific focus term or module is targeted.
2. Audit axiom gaps axiom-by-axiom (AbA): sibling `disjoint_classes` mutual-exclusivity gaps, missing or over-broad object/data property `domain` and `range` axioms, missing `sub_object_property_of` hierarchy links, quality smells (`asymmetric_inverse_property`, `multiple_domain_or_range`, `subproperty_domain_range_mismatch`, `punning_usage`), and high-risk quantifier or equivalence over-commitments (`some` vs `only`, broad `EquivalentClasses`).
3. Verify candidate entailments and potential conflicts via `execute_dl_query` and `get_explanations`, and put ambiguous domain choices to the user via `ask_user_choice`.
4. Dry-run candidate axioms in bounded batches with `preview_change_set(strict=true, gates=["reasoner"])`, repairing any reasoner findings with `get_explanations`.
5. Present each batch's normalized delta and reasoner gate result and wait for approval; only then commit via `commit_change_set`, passing the preview's complete `base_revision` as `expected_revision`.

---

## `triage_mappings`

Stages external matcher SSSOM candidates in an isolated sidecar, previews deterministic 1:1 recommendations and bounded conflict groups, disambiguates competing alignments via `ask_user_choice`, and promotes approved alignments atomically under dual-revision CAS (`commit_mapping_triage`).

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `source` | no | Project-confined external matcher SSSOM 1.0 TSV path to stage. |
| `mode` | no | Staging mode hint when `source` is provided: `replace` (default) or `merge`. |

**Workflow**

1. Call `preview_mapping_triage` to obtain current `mapping_revision` and `candidate_revision`.
2. When staging a matcher output file or record batch, call `stage_mapping_candidates(expected_candidate_revision, source/records, mode, confirm=true)`; invalid rows remain isolated without mutating canonical mappings.
3. Run `preview_mapping_triage` (use `cursor`, `min_confidence`, `subject_prefix`, `only_conflicts`, `include_entity_context=true`, and `semantic_check="reasoner"` for large or high-risk batches) to inspect `recommended_accept`, `conflict_groups`, `semantic_findings`, `deferred`, and `blocked_invalid`.
4. Use `ask_user_choice` with each conflict group's `ask_user_choice_prompt` to select a winner or defer ambiguous hits.
5. Call `commit_mapping_triage(expected_mapping_revision, expected_candidate_revision, accept_mapping_ids, reject_mapping_ids, confirm=true)` (including `reject_reasons` when applicable) followed by `validate_mappings`.

---

## `extract_ontology_patterns`

Extracts reusable modeling patterns from the active ontology by combining LLM semantic synthesis with deterministic template export (`ottr` or `robot`), ontology instance matching, and round-trip OWL verification.

**Arguments**

| Name | Required | Description |
| --- | --- | --- |
| `format` | no | Target template format codec ID: `ottr` (default) or `robot`. |
| `focus` | no | Target class hierarchy, module, or entity group to extract patterns from (optional). |

**Workflow**

1. Gather structural evidence with `get_ontology_context` and `summarize_ontology(include_patterns=true)` to inspect `restriction_patterns`, `variable_filler_patterns`, `composite_class_profiles`, `twin_patterns`, and `relation_signatures`.
2. Inspect exemplar entities in batches using `get_entity_context(entities=[...], include_logical_renderings=true, include_siblings=true)` for exact asserted OWL axioms and annotations.
3. Synthesize one or more inline structured pattern definitions (`id`, `prefixes`, `parameters`, `entities`, `axioms`, `disjoint_groups`, `instances`).
4. Call `export_ontology_template(pattern=..., format=..., extract_instances_from={...}, verify_against_ontology=true)` to deterministically extract matching instance rows, emit strict target syntax, and verify round-trip OWL fidelity. When writing files without an explicit user path, organize exports by format under `templates/<format>/` (e.g., `templates/ottr/`, `templates/robot/`).
5. Inspect `verification.missing_in_template` and `verification.extra_in_template`, refine the pattern definition until fidelity is acceptable, and reuse the exported template via `preview_ontology_template` + `commit_change_set`.
