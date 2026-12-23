---
title: Tools
nav_order: 6
has_children: true
permalink: /tools/
---

# Tools
{: .no_toc }

All **134 tools** the MCP server exposes, ordered by everyday ontology-engineering priority. Each
category page documents every tool with its **arguments** and **returns**.
{: .fs-6 .fw-300 }

Version {{ site.version }} exposes **134 live tools, 15 prompts, 4 on-demand guide resources, and 58
headless `stdio` tools** using MCP Java SDK 2.0.1 and the MCP 2025-11-25 tool contract: standard boolean
`ToolAnnotations` classify read-only, destructive, idempotent, and open-world behavior, while each tool and
input-property description carries its exact workflow, argument mapping, and recovery guidance.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Capability overview

| Area | Representative tools | Capabilities |
| --- | --- | --- |
| Exploration & grounding | [`get_ontology_context`](exploration.html#get_ontology_context), [`search_entities`](exploration.html#search_entities), [`get_entity_context`](exploration.html#get_entity_context), [`summarize_ontology`](exploration.html#summarize_ontology) | In-place batch search & context (`queries[]`/`entities[]`), OWL 2 DL & SWRL logical renderings (`fol_style`), visual/inferred neighborhood graphs, and recurring modeling pattern extraction. |
| Editing, change sets & refactoring | [`preview_change_set`](editing.html#preview_change_set), [`commit_change_set`](editing.html#commit_change_set), [`rename_entities`](editing.html#rename_entities), [`refactor_axioms`](editing.html#refactor_axioms), [`normalize_annotations`](editing.html#normalize_annotations), [`undo_change`](editing.html#undo_change) | Revision-pinned preview/commit transactions, single-step Undo/Redo commits, multi-module editing, bulk IRI/annotation normalization, and deprecation logical-reference migration. |
| Reasoning, abduction & SWRL rules | [`run_reasoner`](reasoning.html#run_reasoner), [`get_reasoner_capabilities`](reasoning.html#get_reasoner_capabilities), [`explain_entailment`](reasoning.html#explain_entailment), [`diagnose_missing_inference`](reasoning.html#diagnose_missing_inference), [`materialize_inferences`](reasoning.html#materialize_inferences), [`validate_rules`](reasoning.html#validate_rules) | Root-cause unsatisfiability classification, AST missing-entailment diagnostics, isolated counter-model & what-if repair abduction, preview-first bounded inference materialization, and structured SWRL authoring & non-executing validation. |
| Validation, quality, FOL & diff | [`validate_ontology`](validation-quality.html#validate_ontology), [`audit_modeling_quality`](validation-quality.html#audit_modeling_quality), [`validate_fol_alignment`](validation-quality.html#validate_fol_alignment), [`shacl_validate`](validation-quality.html#shacl_validate), [`semantic_diff`](validation-quality.html#semantic_diff), [`analyze_change_impact`](validation-quality.html#analyze_change_impact) | 11 built-in structural checks + 28 modeling quality smells, governance checks, SHACL validation, infix FOL & CLIF alignment checks, SPARQL invariants, asserted/inferred semantic diff, and change-impact blast radius analysis. |
| SPARQL | [`sparql_schema`](sparql.html#sparql_schema), [`sparql_validate`](sparql.html#sparql_validate), [`sparql_query`](sparql.html#sparql_query) | Embedded Apache Jena ARQ SPARQL 1.1 read queries, schema discovery, and static query validation over isolated snapshots. |
| Workspace, metadata & imports | [`load_ontology`](workspace-documents.html#load_ontology), [`save_ontology`](workspace-documents.html#save_ontology), [`gather_ontologies`](workspace-documents.html#gather_ontologies), [`transfer_axioms`](workspace-documents.html#transfer_axioms), [`merge_ontologies`](workspace-documents.html#merge_ontologies), [`inspect_imports`](workspace-documents.html#inspect_imports), [`write_import_lock`](workspace-documents.html#write_import_lock) | Workspace load/reload/save/close lifecycle, ontology header & prefix editing, cross-ontology axiom transfer/merge, locality module extraction, import-graph & framework-conflict inspection, OASIS catalogs, and offline import locks. |
| Project policy, QC gates, CQs & release | [`run_project_qc`](policy-release.html#run_project_qc), [`prepare_release`](policy-release.html#prepare_release), [`run_competency_questions`](testing-suites.html#run_competency_questions), [`analyze_cq_coverage`](testing-suites.html#analyze_cq_coverage), [`scaffold_abox_fixture`](testing-suites.html#scaffold_abox_fixture), [`add_test_suite`](testing-suites.html#add_test_suite), [`add_conflict_suite`](testing-suites.html#add_conflict_suite) | Semver `plugin_version` policies (`general`/`obo`/`iof`/`iof-202401` presets), structured `policy_effects`, strict multi-stage QC gates, scoped SPARQL/DL CQs, TBox traceability, ABox fixture & test-suite authoring, RO-Crate/RDFC release bundles, and redacted audit export. |
| Ontology templates | [`export_ontology_template`](templates.html#export_ontology_template), [`inspect_ontology_template`](templates.html#inspect_ontology_template), [`preview_ontology_template`](templates.html#preview_ontology_template) | Canonical Pattern IR + pluggable bidirectional **OTTR** (Lutra-conformant expander + bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF library), **ROBOT** (`IP`/`SI`/`DI`/`AP` + emitter), and **Pattern IR** codecs across live and headless MCP (paired with the `extract_ontology_patterns` prompt). |
| SSSOM alignment, bridges & external terms | [`stage_mapping_candidates`](mappings-bridges.html#stage_mapping_candidates), [`preview_mapping_triage`](mappings-bridges.html#preview_mapping_triage), [`commit_mapping_triage`](mappings-bridges.html#commit_mapping_triage), [`simulate_framework_merge`](mappings-bridges.html#simulate_framework_merge), [`compile_bridge_module`](mappings-bridges.html#compile_bridge_module), [`search_external_terms`](external-terms.html#search_external_terms) | Governed SSSOM 1.0 authoring & isolated matcher triage, reasoner-backed conflict checks, incremental `grounding_signals`, standalone cross-framework bridge compilation, and OLS4/OntoPortal term reuse. |
| Protégé UI, Assistant & async jobs | [`get_ui_context`](ui-assistant.html#get_ui_context), [`ask_user_choice`](ui-assistant.html#ask_user_choice), [`start_job`](jobs.html#start_job), [`get_job`](jobs.html#get_job), [`cancel_job`](jobs.html#cancel_job) | Live Protégé Desktop tab/panel/selection/breadcrumb inspection, interactive Ontology Assistant user-choice prompts, and bounded owner-scoped asynchronous jobs. |

---

## Tool profiles

Both the live Protégé MCP server (**Settings ▸ MCP ▸ Tool profile**) and the headless stdio server (`protege-mcp-cli serve --transport stdio --tool-profile <name>`) can filter advertised and callable tools to a named workflow subset. Unknown profile names fail closed on startup:

| Profile | Scope & mutability | Intended use |
| --- | --- | --- |
| `full` *(default)* | Complete registered tool surface (134 live tools; 58 headless stdio tools). | General interactive authoring and administration. |
| `authoring` | Navigation, grounding, safe editing, templates, reasoning, SPARQL, CQ/SHACL/QC, mappings, term reuse, and jobs; omits workspace/import/SWRL/policy-authoring/release tools. | Day-to-day ontology curation with smaller schema overhead. |
| `qc-only` | Strictly non-mutating verification subset: workspace/entity reads, reasoning/validation, SPARQL QC, governance/CQ/SHACL/policy/release-gate/import-lock/catalog/mapping checks, diffs, and job polling. | Automated CI and quality-audit agents. |
| `read-only` | All `qc-only` tools plus stateless `preview_changes`, `get_ui_context`, `list_rules`, external-term read/proposal inspection, and `ask_user_choice` (Ontology Assistant sessions only). | Read-only exploration and review sessions. |

### Output schema profiles

**Settings ▸ MCP ▸ Output schema profile** (`outputSchemaProfile`, applied on next server start) controls how
much `outputSchema` JSON is advertised in `tools/list` without affecting server-side contract validation:

| Value | Wire behavior in `tools/list` | Effect |
| --- | --- | --- |
| `full` *(default)* | Advertises the complete typed `outputSchema` for every tool. | Maximum client-side schema visibility (~2 MB `tools/list` across the full catalog). |
| `compact` | Caps each tool's advertised `outputSchema` at 4 KiB (preserving top-level shape when compact, replacing larger nested schemas with a compact object schema). | Reduces `tools/list` wire size by ~80% while keeping tool names, descriptions, and input schemas intact. |
| `off` | Omits `outputSchema` from `tools/list` advertisements. | Smallest `tools/list` payload (~85% reduction) for context-constrained clients. |

Server-side validation against the full strict output contracts always runs regardless of the selected profile.

---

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
would mint a new one (`search_entities` — `would_mint` / `best_match`) → **preview** a revision-pinned
change set (`preview_change_set`) → **commit atomically** (`commit_change_set` with
`expected_revision`) → **gate** with the project policy, requirements suite, and invariants
(`run_project_qc`, `run_competency_questions`, `verify_ontology`, or `run_qc_suite`).

The top-level [Prompts](../prompts/) guide packages these flows for one-click use in an MCP client.

## Tool index

### [Exploration & grounding](exploration.html)
`list_ontologies` · `get_active_ontology` · `get_ontology_context` · `summarize_ontology` ·
`get_model_revision` · `list_classes` · `search_entities` · `get_entity` · `get_entity_context` ·
`get_axioms_for_entity`

### [Editing, change sets & refactoring](editing.html)
`preview_changes` · `apply_changes` · `preview_change_set` · `commit_change_set` ·
`discard_change_set` · `rebase_change_set` · `undo_change` · `redo_change` · `create_class` ·
`create_entity` · `create_term` · `create_terms` · `create_property` · `create_properties` ·
`add_subclass_of` · `add_annotation` · `set_label` · `add_axiom` · `remove_axiom` · `rename_entity` ·
`rename_entities` · `delete_entity` · `deprecate_entity` · `move_class` · `refactor_axioms` ·
`normalize_annotations`

### [Reasoning, abduction & SWRL rules](reasoning.html)
`list_reasoners` · `set_reasoner` · `run_reasoner` · `get_reasoner_capabilities` ·
`get_unsatisfiable_classes` · `get_inferred_superclasses` · `execute_dl_query` ·
`explain_entailment` · `diagnose_missing_inference` · `get_explanations` · `explain_inconsistency` ·
`materialize_inferences` · `commit_materialization` · `list_rules` · `add_rule` · `remove_rule` ·
`validate_rules`

### [Validation, quality, FOL & diff](validation-quality.html)
`validate_ontology` · `audit_modeling_quality` · `validate_governance` · `shacl_validate` ·
`validate_fol_alignment` · `verify_ontology` · `diff_ontologies` · `semantic_diff` ·
`analyze_change_impact`

### [SPARQL](sparql.html)
`sparql_schema` · `sparql_validate` · `sparql_query`

### [Workspace, metadata & imports](workspace-documents.html)
`load_ontology` · `close_ontology` · `set_active_ontology` · `create_ontology` · `save_ontology` ·
`gather_ontologies` · `merge_ontology_document` · `merge_ontologies` · `transfer_axioms` ·
`extract_module` · `set_ontology_id` · `set_prefix` · `remove_prefix` · `add_ontology_annotation` ·
`remove_ontology_annotation` · `add_import` · `remove_import` · `inspect_imports` ·
`write_import_lock` · `verify_import_lock` · `validate_catalog` · `write_catalog`

### [Project policy, QC gates & release](policy-release.html)
`get_project_policy` · `validate_project_policy` · `write_project_policy_template` ·
`write_project_policy` · `run_project_qc` · `run_qc_suite` · `run_release_gate` · `prepare_release` ·
`export_audit_log`

### [Competency questions & test suites](testing-suites.html)
`list_competency_questions` · `add_competency_question` · `remove_competency_question` ·
`run_competency_questions` · `analyze_cq_coverage` · `scaffold_abox_fixture` · `add_test_suite` ·
`add_conflict_suite`

### [Ontology templates](templates.html)
`export_ontology_template` · `inspect_ontology_template` · `preview_ontology_template`

### [SSSOM mappings & cross-framework bridges](mappings-bridges.html)
`list_mappings` · `add_mapping` · `update_mapping` · `remove_mapping` ·
`update_mapping_set_metadata` · `extract_mappings_from_ontology` · `import_sssom` · `export_sssom` ·
`validate_mappings` · `stage_mapping_candidates` · `preview_mapping_triage` ·
`commit_mapping_triage` · `export_grounding_signals` · `simulate_framework_merge` ·
`preview_bridge_module` · `compile_bridge_module`

### [External terms](external-terms.html)
`search_external_terms` · `inspect_external_term` · `propose_term_reuse` · `accept_reuse_proposal`

### [Protégé UI & Assistant](ui-assistant.html)
`get_ui_context` · `ask_user_choice`

### [Asynchronous jobs](jobs.html)
`start_job` · `get_job` · `cancel_job` · `list_jobs` · `export_job_artifact`

### Cross-cutting reference
- [**QC checks & smells**](qc-checks.html) — every QC stage, all 11 built-in structural checks, all 28
  modeling quality smells, severities, and `project.yaml` gating.
- [**Axiom types**](axiom-types.html) — the structured `axiom_type` operand catalog used by
  `add_axiom`, `remove_axiom`, `preview_changes`, `apply_changes`, `explain_entailment`, and
  `get_explanations`.
- [**Prompts**](../prompts/) — 15 guided workflows that compose the tools into safe, repeatable tasks.
