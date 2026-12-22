---
title: Tools
nav_order: 6
has_children: true
permalink: /tools/
---

# Tools
{: .no_toc }

All **135 tools** the MCP server exposes, grouped by task. Each category page documents every tool with
its **arguments** and **returns**.
{: .fs-6 .fw-300 }

The live public surface on `develop` (0.9.0, Slices 1–6) is **135 tools, 14 prompts, and 48 headless
`stdio` tools** — the 117-tool 0.8.6 surface plus 18 additional registered tools, including the 0.9.0
UI-focus, FOL-alignment, abduction, bridge, coverage, design-pattern, and test-suite authoring tools
documented below. Version 0.8.6 kept the surface at **117 tools, 14 prompts, and 48 headless `stdio` tools**
while hardening ontology-agnostic modeling, quality, reasoning, and refactoring workflows: full OWL 2 DL
& SWRL logical rendering with `fol_style` (`quantified`/`definition_body`) and `referenced_entities[]`,
`EquivalentClasses` & `twin_patterns[]` pattern extraction, **28 opt-in modeling quality smells** (see
[QC checks & smells](qc-checks.html)) with `validation.structural.severity_overrides` gating in
`run_project_qc`, AST `diagnose_missing` and minimal hitting-set `repair_candidates`, pure OWL 2
graph & URI-authority framework-conflict analysis, inferred visual edges (`relation_kind: "inferred"`),
`ChangeSetStore` preview parity across all four refactoring macros (`rename_entity`, `delete_entity`,
`move_class`, `deprecate_entity` with `strip_logical_axioms` and `label_prefix`), and cleanly split
`iof` / `iof-202401` plus OBO FP-019 policy presets. The server
uses the latest Java MCP SDK and MCP 2025-11-25 tool contract: standard boolean annotations classify
read-only, destructive, idempotent, and open-world behavior, while each tool and input-property
description carries its exact workflow, argument mapping, and recovery guidance.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Key enhancements in 0.8.5 – 0.8.6

| Area | Enhanced tools | What 0.8.5 – 0.8.6 adds |
| --- | --- | --- |
| Batch grounding & logical renderings | [`search_entities`](explore-search.html#search_entities), [`get_entity_context`](context-validation.html#get_entity_context), [`get_axioms_for_entity`](explore-search.html#get_axioms_for_entity) | In-place batch mode (`queries[]` / `entities[]`), `include_definitions`, `domain`/`range` filters, full OWL 2 DL & SWRL `include_logical_renderings` with `fol_style` (`quantified` \| `definition_body`) and `referenced_entities[]`, and `include_visual_metadata` with `relation_kind: "inferred"` edges. |
| Modeling patterns, smells & impact | [`summarize_ontology`](explore-search.html#summarize_ontology), [`validate_ontology`](context-validation.html#validate_ontology), [`analyze_change_impact`](context-validation.html#analyze_change_impact), [`inspect_imports`](documents.html#inspect_imports) | `include_patterns` (`EquivalentClasses`, `twin_patterns[]`, `coverage_ratio`, anonymous domain/range signatures), `include_quality_smells` (**28 deterministic smells**, see [QC checks & smells](qc-checks.html)), `external_mappings`/`dependent_modules`/`include_inferred` impact attribution, and OWL 2 graph & URI-authority `check_framework_conflicts`. |
| Reasoning debugging | [`get_unsatisfiable_classes`](reasoning.html#get_unsatisfiable_classes), [`get_explanations`](reasoning.html#get_explanations), [`explain_inconsistency`](reasoning.html#explain_inconsistency), [`explain_entailment`](reasoning.html#explain_entailment) | `classify_root_causes` (root vs. derived unsatisfiable classes), AST `diagnose_missing` (`lacks_equivalent_definition`, `owa_blockers[]`, `missing_conjuncts[]`, `property_gaps[]`), causal `include_derivation_steps`, and minimal hitting-set `include_repair_candidates`. |
| Refactoring ChangeSet parity | [`rename_entity`](editing.html#rename_entity), [`delete_entity`](editing.html#delete_entity), [`move_class`](editing.html#move_class), [`deprecate_entity`](editing.html#deprecate_entity) | `preview=true` returning cached `change_set_id`, `base_revision`, `preflight`, and `committable` across all four refactoring macros, plus opt-in `strip_logical_axioms` and `label_prefix` on `deprecate_entity`. |
| SSSOM triage, grounding & release hand-off | [`stage_mapping_candidates`](mappings.html#stage_mapping_candidates), [`preview_mapping_triage`](mappings.html#preview_mapping_triage), [`commit_mapping_triage`](mappings.html#commit_mapping_triage), [`export_grounding_signals`](mappings.html#export_grounding_signals), [`prepare_release`](quality.html#prepare_release) | `mint_candidates` / `mint_and_map` triage, structural disjointness & `semantic_check="reasoner"`, cursor/confidence/prefix filtering, incremental/reconciled `grounding_signals` (`since_sequence`, `since_export_digest`, `reconcile_active`), and opt-in release `reindex-delta.json`. |
| Policy presets, test suites & CQ scoping | [`write_project_policy_template`](quality.html#write_project_policy_template), [`add_competency_question`](quality.html#add_competency_question), [`list_competency_questions`](quality.html#list_competency_questions), [`run_competency_questions`](quality.html#run_competency_questions), [`remove_competency_question`](quality.html#remove_competency_question) | `general`/`obo`/`iof`/`iof-202401` policy presets (with OBO FP-019 starter invariants), `validation.structural.severity_overrides` smell gating, generalized `validation.test_suites` & `competency_questions.suites[]`, CQ `suite`/`status`/`tags`/`check_coverage`, and 48-tool headless `stdio` CQ CRUD parity. |
| Templates & terminology registries | [`inspect_ontology_template`](templates.html#inspect_ontology_template), [`compile_ontology_template`](templates.html#compile_ontology_template), [`preview_ontology_template`](templates.html#preview_ontology_template) | ROBOT `>A`/`>AT`/`>AL`/`>AI`, `DOMAIN`, `RANGE`, and `CHARACTERISTIC` directives (`COMPILER_VERSION=0.8.5`), plus `IndustryPortal` and `MatPortal` OntoPortal UI presets. |

---

## New tools in 0.9.0

The 0.9.0 surface adds **18 tools** to the 117-tool 0.8.6 surface (135 live tools total; 48 headless
`stdio` tools unchanged), including menu-parity, bulk-remediation, deprecation-migration, and
multi-module tools plus the tools below. The 0.9.0 tools are implemented on `develop` and documented
on their category pages.

| Task | New tools | What they add |
| --- | --- | --- |
| Protégé UI focus sync | [`focus_entity_in_ui`](explore-search.html#focus_entity_in_ui) | Read or update the entity/axiom selected in Protégé Desktop. Live-only, assistant-only (`ontology:read`); `read-only` / `authoring` / `full`. |
| FOL alignment & coverage auditing | [`validate_fol_alignment`](quality.html#validate_fol_alignment), [`analyze_cq_coverage`](quality.html#analyze_cq_coverage) | Parse/compare FOL (Unicode/ASCII infix or CLIF) against OWL axioms, and compute a bounded TBox-vs-CQ/SHACL/test-suite traceability matrix. Read-only; `qc-only` / `read-only` / `authoring` / `full`. |
| Reasoning debugging (abduction) | [`diagnose_missing_inference`](reasoning.html#diagnose_missing_inference) | Isolated counter-model and what-if candidate-repair diagnosis when an expected axiom is not entailed. Read-only (isolated clones); `qc-only` / `read-only` / `authoring` / `full`. |
| Cross-framework bridges | [`simulate_framework_merge`](mappings.html#simulate_framework_merge), [`preview_bridge_module`](mappings.html#preview_bridge_module), [`compile_bridge_module`](mappings.html#compile_bridge_module) | Isolated merge simulation, dry-run and confirmed compilation of SSSOM + pattern-to-pattern alignments into standalone bridge OWL modules. `compile_bridge_module` is `full`-only and requires `confirm=true`. |
| Test-suite & fixture authoring | [`scaffold_abox_fixture`](qc-checks.html#scaffold_abox_fixture), [`add_test_suite`](qc-checks.html#add_test_suite), [`add_conflict_suite`](qc-checks.html#add_conflict_suite) | Project-confined ABox fixture scaffolding and positive/negative `project.yaml` suite registration. Dry-run by default; writes require `dry_run=false` and `confirm=true`. |
| Design patterns | [`instantiate_design_pattern`](templates.html#instantiate_design_pattern) | Preview a parameterized multi-class pattern as a gated `ChangeSet`, or extract a reusable pattern from seed entities. `authoring` / `full`. |

---

## New tools in 0.8.4

| Task | New tools | What they add |
| --- | --- | --- |
| External-matcher SSSOM triage | [`stage_mapping_candidates`](mappings.html#stage_mapping_candidates), [`preview_mapping_triage`](mappings.html#preview_mapping_triage), [`commit_mapping_triage`](mappings.html#commit_mapping_triage) | Isolate unvetted matcher rows from canonical mappings and release bundles, compute deterministic 1:1 triage projections and `ask_user_choice_prompt` conflict groups, and promote accepted rows atomically under dual-revision CAS. |
| SSSOM authoring enhancements | [`update_mapping`](mappings.html#update_mapping), [`update_mapping_set_metadata`](mappings.html#update_mapping_set_metadata), [`extract_mappings_from_ontology`](mappings.html#extract_mappings_from_ontology) | Patch individual mapping rows and mapping-set metadata/prefixes under revision CAS, and extract `oboInOwl:hasDbXref` / `skos:*Match` annotations into the isolated candidate sidecar. |
| Grounding & minting signal export | [`export_grounding_signals`](mappings.html#export_grounding_signals) | Export deterministic, redacted, revision-bound JSON Lines training signals recorded from mapping triage, reuse acceptance, and class minting. |

---

## New tool in 0.8.3

| Task | New tool | What it adds |
| --- | --- | --- |
| Workspace lifecycle | [`close_ontology`](documents.html#close_ontology) | Unload an open ontology from the Protégé workspace cleanly, enforcing fail-closed `dirty_ontology` (overridable with `force=true`) and `last_ontology_open` guards. |

---

## Tool profiles

Both the live Protégé MCP server (**Settings ▸ MCP ▸ Tool profile**) and the headless stdio server (`protege-mcp-cli serve --transport stdio --tool-profile <name>`) can filter advertised and callable tools to a named workflow subset. Unknown profile names fail closed on startup:

| Profile | Scope & mutability | Intended use |
| --- | --- | --- |
| `full` *(default)* | Complete registered tool surface (135 live tools; 48 headless stdio tools). | General interactive authoring and administration. |
| `authoring` | Navigation, grounding, safe editing, templates, reasoning, SPARQL, CQ/SHACL/QC, mappings, term reuse, and jobs; omits workspace/import/SWRL/policy-authoring/release tools. | Day-to-day ontology curation with smaller schema overhead. |
| `qc-only` | Strictly non-mutating verification subset: workspace/entity reads, reasoning/validation, SPARQL QC, governance/CQ/SHACL/policy/release-gate/import-lock/catalog/mapping checks, diffs, and job polling. | Automated CI and quality-audit agents. |
| `read-only` | All `qc-only` tools plus stateless `preview_changes`, `list_rules`, external-term read/proposal inspection, and `ask_user_choice`. | Read-only exploration and review sessions. |

---

## New tools in 0.8.2

| Task | New tools | What they add |
| --- | --- | --- |
| Ontology templates | [`inspect_ontology_template`](templates.html#inspect_ontology_template), [`compile_ontology_template`](templates.html#compile_ontology_template), [`preview_ontology_template`](templates.html#preview_ontology_template) | Deterministic ROBOT and OTTR template inspection, offline compilation to normalized change operations, and change-set preview with isolated preflight gating. |
| Interactive assistant | [`ask_user_choice`](context-validation.html#ask_user_choice) | Present a structured multi-option question to the user in an active Ontology Assistant session and return the selected option or cancellation. |

---

## New tool in 0.8.1

| Task | New tool | What it adds |
| --- | --- | --- |
| Project policy & metadata | [`write_project_policy`](quality.html#write_project_policy) | Scaffold a valid commented `.protege-mcp/project.yaml` with RO-Crate metadata, replace complete authored YAML, or recursively patch policy fields while preserving unaffected content and upgrading v1/v2 to v3. |

---

## New tools in 0.8.0

| Task | New tools | What they add |
| --- | --- | --- |
| SSSOM mappings | [`list_mappings`](mappings.html#list_mappings), [`add_mapping`](mappings.html#add_mapping), [`remove_mapping`](mappings.html#remove_mapping), [`import_sssom`](mappings.html#import_sssom), [`export_sssom`](mappings.html#export_sssom), [`validate_mappings`](mappings.html#validate_mappings) | Governed SSSOM 1.0 authoring with deterministic IDs, project validation, revision-bound pagination, compare-and-swap writes, and atomic import/export. |
| External terms | [`search_external_terms`](external-terms.html#search_external_terms), [`inspect_external_term`](external-terms.html#inspect_external_term), [`propose_term_reuse`](external-terms.html#propose_term_reuse), [`accept_reuse_proposal`](external-terms.html#accept_reuse_proposal) | Project-governed OLS4 plus experimental OntoPortal discovery with BioPortal/AgroPortal endpoint presets, immutable revision-bound reuse proposals, and explicit receipt/CAS/saga acceptance. |
| Reasoner and rules | [`get_reasoner_capabilities`](reasoning.html#get_reasoner_capabilities), [`validate_rules`](reasoning.html#validate_rules), [`materialize_inferences`](reasoning.html#materialize_inferences), [`commit_materialization`](reasoning.html#commit_materialization) | Exact capability evidence, non-executing SWRL validation, and preview-first bounded inference publication. |
| Asynchronous jobs | [`start_job`](jobs.html#start_job), [`get_job`](jobs.html#get_job), [`cancel_job`](jobs.html#cancel_job), [`list_jobs`](jobs.html#list_jobs), [`export_job_artifact`](jobs.html#export_job_artifact) | Owner-scoped live jobs with immutable captures, bounded execution, monotonic cancellation, private verified artifacts, and guarded atomic export. |

---

## New tool in 0.7.2

| Task | New tool | What it adds |
| --- | --- | --- |
| Ontology metadata | [`remove_prefix`](metadata-imports.html#remove_prefix) | Remove exactly one prefix name while preserving same-namespace siblings and standard prefixes; like `set_prefix`, the document-format edit is immediate and not undoable. |

## New tool in 0.7.1

| Task | New tool | What it adds |
| --- | --- | --- |
| Audit | [`export_audit_log`](quality.html#export_audit_log) | Deterministically merge the active project's rotated, owner-only streams into one bounded, re-redacted JSONL artifact. Dry-run is the default; a write requires a valid project policy, server administration plus project read/write capabilities, and the normal confirmation gate. |

## New tools in 0.7.0

Version 0.7.0 adds **5 tools** to the 78-tool v0.6.x surface. Existing tool arguments and default
interactive behavior remain compatible.

| Task | New tools | What they add |
| --- | --- | --- |
| Transactional editing | [`rebase_change_set`](editing.html#rebase_change_set) | Deterministically re-resolve a cached preview at the current revision; a changed resolution fails closed for human review. |
| Change review | [`analyze_change_impact`](context-validation.html#analyze_change_impact) | Syntactic impact analysis of a cached change set or asserted diff: affected entities and modules, referencing axioms, downstream terms, foreign re-axiomatization, deprecated terms in use, and validation assets naming changed IRIs. |
| Release | [`run_release_gate`](quality.html#run_release_gate), [`prepare_release`](quality.html#prepare_release) | Run the strict QC gate plus the release-only checks (import provenance, version IRI, verified serialization round trip, fingerprint stability, optional baseline diff) read-only, then produce the manifest, reports, and RO-Crate bundle — dry-run by default, written atomically into the policy output directory on confirmation. |
| Project policy & QC | [`write_project_policy_template`](quality.html#write_project_policy_template) | Scaffold an immediately valid commented `.protege-mcp/project.yaml` from the active ontology. |

## New tools in 0.6.0

Version 0.6.0 adds **12 tools** to the 66-tool v0.5.x surface. Existing tool arguments and default
interactive behavior remain compatible.

| Task | New tools | What they add |
| --- | --- | --- |
| Project policy & QC | [`get_project_policy`](quality.html#get_project_policy), [`validate_project_policy`](quality.html#validate_project_policy), [`run_project_qc`](quality.html#run_project_qc) | Discover a checked-in policy, validate its files and settings, and run its required checks as one reproducible gate. |
| Revisions & release evidence | [`get_model_revision`](context-validation.html#get_model_revision), [`semantic_diff`](context-validation.html#semantic_diff) | Pin the exact workspace revision used by a change and classify asserted changes between ontology artifacts. |
| Transactional editing | [`preview_change_set`](editing.html#preview_change_set), [`commit_change_set`](editing.html#commit_change_set), [`discard_change_set`](editing.html#discard_change_set) | Preview an exact edit against an isolated QC snapshot, commit only if the revision still matches, or discard it. |
| Import integrity | [`inspect_imports`](documents.html#inspect_imports), [`write_import_lock`](documents.html#write_import_lock), [`verify_import_lock`](documents.html#verify_import_lock), [`validate_catalog`](documents.html#validate_catalog) | Inspect the loaded import graph, lock local dependencies by checksum, verify the lock offline, and validate an OASIS catalog. |

The [`save_ontology`](history.html#save_ontology), `load_ontology`, `merge_ontology_document`,
`create_terms`, `create_properties`, and `run_qc_suite` tools also gain optional v0.6.0 behavior; their
existing direct-call defaults are unchanged. See each tool's section for its current arguments and result
contract.

## Conventions

These hold for every tool:

- **MCP-native behavior and guidance.** Every tool publishes complete standard `ToolAnnotations`,
  defined alongside its description and input schema in the single `mcp-catalog.json` source of truth.
  Because those fields are boolean hints rather than procedural instructions, sequencing, exact argument
  names, non-invention rules, and failure recovery live in the model-visible tool description and the
  descriptions of the relevant input-schema properties.
- **Structured JSON output.** Every tool returns a structured JSON object, delivered as MCP
  `structuredContent` and mirrored as a JSON text block — so every client, and a human reading the
  transcript, see the same result.
- **Entities by IRI *or* name.** You may reference an entity by its full IRI or by its display name
  (the active renderer). Where noted, class/data-range operands also accept **Manchester syntax**
  expressions (e.g. `hasPart some Cell`).
- **Edits are GUI-visible and undoable.** Every model edit goes through `OWLModelManager.applyChanges`,
  so it appears in Protégé immediately and joins the shared **Edit ▸ Undo** stack. (Document
  open/save operations use Protégé's own load/save APIs and are **not** undoable.)
- **Safety gates.** Mutating tools obey the **read-only** and **confirm-each-write** preferences
  (Settings ▸ MCP). Every tool also checks the authenticated principal's declared ontology/release/
  filesystem/network capabilities before its handler runs. Read/query tools work in global read-only mode,
  but a caller-selected file still needs its explicit filesystem capability.
- **Minting signal.** Many create/add tools report **`new_entities`** (the entities the call
  introduced) and accept **`strict`** — set it to fail instead of minting a brand-new entity from an
  unrecognized IRI/name (a typo guard).
- **Active ontology + imports.** Tools act on the **active** ontology (the current edit target). Where a
  tool accepts **`include_imports`**, it can widen to the imports closure.

## A typical flow

A safe natural-language editing loop:

**Orient** (`get_ontology_context` / `get_entity_context`) → **ground** a name to an IRI, or confirm it
would mint a new one (`search_entities` — `would_mint` / `best_match`) → **preview** an edit
(`preview_changes`) → **apply & verify in one call** (`apply_changes` with `verify=rollback` prevents a
delta that fails the effective change-set gate) → **gate** with the requirements suite and invariants
(`run_competency_questions`, `verify_ontology`, or the umbrella `run_qc_suite`).

The top-level [Prompts](../prompts/) guide packages these flows for one-click use in an MCP client.

## Tool index

### [Explore & search](explore-search.html)
`list_ontologies` · `get_active_ontology` · `summarize_ontology` · `list_classes` · `search_entities` ·
`get_entity` · `get_axioms_for_entity` · `focus_entity_in_ui`

### [Context & validation](context-validation.html)
`get_ontology_context` · `get_entity_context` · `get_model_revision` · `validate_ontology` ·
`validate_governance` · `diff_ontologies` · `semantic_diff` · `analyze_change_impact` · `ask_user_choice` ·
`audit_modeling_quality`

### [Safe authoring & QC](quality.html)
`get_project_policy` · `validate_project_policy` · `run_project_qc` · `write_project_policy_template` · `write_project_policy` ·
`run_release_gate` · `prepare_release` · `export_audit_log` · `verify_ontology` · `run_qc_suite` · `shacl_validate` · `add_competency_question` ·
`list_competency_questions` · `remove_competency_question` · `run_competency_questions` ·
`validate_fol_alignment` · `analyze_cq_coverage` *(plus `apply_changes verify=` and `search_entities`
grounding — see their category pages)*

### [QC checks & smells](qc-checks.html)
`scaffold_abox_fixture` · `add_test_suite` · `add_conflict_suite` *(suite/fixture authoring; the
remaining QC checks and smells on this page are run through `validate_ontology`, `run_project_qc`,
and `run_qc_suite`)*

### [Editing — entities & axioms](editing.html)
`preview_changes` · `apply_changes` · `preview_change_set` · `commit_change_set` ·
`discard_change_set` · `rebase_change_set` · `create_class` · `create_entity` · `create_term` ·
`create_terms` · `create_property` · `create_properties` · `add_subclass_of` · `add_annotation` · `set_label` · `add_axiom` ·
`remove_axiom` · `rename_entity` · `delete_entity` · `deprecate_entity` · `move_class` ·
`rename_entities` · `refactor_axioms` · `normalize_annotations`

### [Ontology metadata & imports](metadata-imports.html)
`set_ontology_id` · `set_prefix` · `remove_prefix` · `add_import` · `remove_import` · `add_ontology_annotation` ·
`remove_ontology_annotation`

### [Documents](documents.html)
`load_ontology` · `close_ontology` · `set_active_ontology` · `merge_ontology_document` · `create_ontology` ·
`inspect_imports` · `write_import_lock` · `verify_import_lock` · `validate_catalog` ·
`write_catalog` · `extract_module` · `transfer_axioms` · `merge_ontologies` · `compile_bridge_module`

### [Rules (SWRL)](rules.html)
`list_rules`, `add_rule`, `remove_rule`, `validate_rules`

### [Reasoning](reasoning.html)
`get_reasoner_capabilities`, `validate_rules`, `materialize_inferences`, `commit_materialization`, `list_reasoners`, `set_reasoner`, `run_reasoner`, `get_unsatisfiable_classes`,
`get_inferred_superclasses` · `execute_dl_query` · `explain_entailment` · `get_explanations` ·
`explain_inconsistency` · `diagnose_missing_inference`

### [SPARQL](sparql.html)
`sparql_query` · `sparql_schema` · `sparql_validate`

### [History & persistence](history.html)
`undo_change` · `redo_change` · `save_ontology` · `gather_ontologies`

### [SSSOM mappings](mappings.html)
`list_mappings` · `add_mapping` · `update_mapping` · `remove_mapping` · `update_mapping_set_metadata` ·
`extract_mappings_from_ontology` · `import_sssom` · `export_sssom` · `validate_mappings` ·
`stage_mapping_candidates` · `preview_mapping_triage` · `commit_mapping_triage` · `export_grounding_signals` ·
`simulate_framework_merge` · `preview_bridge_module`

### [External terms](external-terms.html)
`search_external_terms` · `inspect_external_term` · `propose_term_reuse` · `accept_reuse_proposal`

### [Asynchronous jobs](jobs.html)
`start_job` · `get_job` · `cancel_job` · `list_jobs` · `export_job_artifact`

### [Ontology templates](templates.html)
`inspect_ontology_template` · `compile_ontology_template` · `preview_ontology_template` ·
`instantiate_design_pattern`

### Cross-cutting reference
- [**Axiom types**](axiom-types.html) — the structured `axiom_type` operand catalog used by
  `add_axiom`, `remove_axiom`, `preview_changes`, `apply_changes`, `explain_entailment`, and
  `get_explanations`.
- [**Prompts**](../prompts/) — 14 guided workflows that compose the tools into safe, repeatable tasks.
