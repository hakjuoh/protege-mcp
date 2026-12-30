---
title: Workflows
nav_order: 7
---

# End-to-end workflows
{: .no_toc }

Protégé MCP exposes focused, composable tools so every step stays deterministic, previewable, and
auditable. This guide walks through end-to-end ontology-engineering recipes — whether you drive them
from an external MCP client, the in-app [Ontology Assistant](ontology-assistant.html), or the built-in
[Prompts](prompts/). (For the on-demand MCP guide resources that AI clients load via `resources/read`,
see [Resources](resources/).)
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## 1. Orient & audit an unfamiliar ontology

Use this sequence when opening a new or multi-module ontology to map its structure, recurring design
patterns, import hazards, and modeling quality issues before making any edits.

1. **Snapshot the workspace**: call [`get_ontology_context`](tools/exploration.html#get_ontology_context)
   for signature counts, root classes, prefixes, imports, and reasoner state (and
   [`get_ui_context`](tools/ui-assistant.html#get_ui_context) when you want to inspect the user's
   currently active tab, visible panels, and selected entity in Protégé Desktop).
2. **Extract recurring patterns**: call [`summarize_ontology`](tools/exploration.html#summarize_ontology)
   with `include_patterns=true` to inspect `restriction_patterns[]` (with sibling `coverage_ratio`),
   graph-derived `twin_patterns[]`, and `relation_signatures[]` (including complex domain/range
   expressions, inverses, and property characteristics).
3. **Check import & framework integrity**: call [`inspect_imports`](tools/workspace-documents.html#inspect_imports)
   with `check_framework_conflicts=true` to detect missing imports, cycles, version divergence
   (`upper_ontology_version_conflict`), competing upper hierarchies (`incompatible_upper_frameworks`),
   inline cross-module re-axiomatization, and cross-namespace `label_collisions`.
4. **Run structural + smell QC**:
   * If a project policy exists (`get_project_policy` → `policy_loaded=true`), run
     [`run_project_qc`](tools/policy-release.html#run_project_qc) for the strict reproducible gate.
   * Otherwise, run [`validate_ontology`](tools/validation-quality.html#validate_ontology) with
     `include_quality_smells=true` (built-in structural checks plus opt-in smells; see
     [QC checks & smells](tools/qc-checks.html)) alongside
     [`validate_governance`](tools/validation-quality.html#validate_governance).

---

## 2. Author a grounded definition & OWL formalization

Use this loop when adding or formalizing a term so natural-language definitions stay aligned with
formal OWL 2 axioms and project annotation conventions.

1. **Ground existing terms**: call [`search_entities`](tools/exploration.html#search_entities)
   (with `queries[]` for batch lookup and `include_definitions=true`) so you reuse existing classes
   and properties instead of duplicating them.
2. **Inspect the neighbourhood & formal rendering**: call
   [`get_entity_context`](tools/exploration.html#get_entity_context) with
   `include_logical_renderings=true`, `fol_style="definition_body"`, and `include_siblings=true`
   (plus `include_inferred=true` and `include_visual_metadata=true` when reviewing inferred edges).
3. **Preview the change set**: pass the candidate axioms and annotations to
   [`preview_change_set`](tools/editing.html#preview_change_set) with `strict=true` and
   `gates=["reasoner"]` (or `create_terms(preview=true)` / `create_properties(preview=true)` for new
   entities). Nothing touches the live ontology or Undo stack yet.
4. **Verify definition hygiene**: run `validate_ontology` with targeted smells such as
   `checks=["circular_definition", "unformalized_definition_mention", "placeholder_definition"]`
   and confirm `validate_governance`.
5. **Commit atomically**: after review, call [`commit_change_set`](tools/editing.html#commit_change_set)
   with the preview's `change_set_id` and exact `base_revision` as `expected_revision`.

---

## 3. Debug unsatisfiable classes & missing entailments

Use this workflow when classification flags contradictions or when an expected inference fails to appear.

### Fixing unsatisfiable classes or inconsistency

1. Call [`run_reasoner`](tools/reasoning.html#run_reasoner).
   * If the ontology is **inconsistent**, call
     [`explain_inconsistency`](tools/reasoning.html#explain_inconsistency) with
     `include_derivation_steps=true` and `include_repair_candidates=true`.
   * If the ontology is **consistent** but has unsatisfiable classes, call
     [`get_unsatisfiable_classes`](tools/reasoning.html#get_unsatisfiable_classes) with
     `classify_root_causes=true` to separate `root_unsatisfiable` classes from `derived_unsatisfiable`
     ones along `dependency_edges[]`.
2. For each root unsatisfiable class `C`, call [`get_explanations`](tools/reasoning.html#get_explanations)
   with `axiom_type="subclass_of"`, `sub=C`, `super="owl:Nothing"`, `include_derivation_steps=true`,
   and `include_repair_candidates=true`. Review the causal `derivation_steps[]` and minimal hitting-set
   `repair_candidates[]` (owned active-ontology axioms and lowest `blast_radius` ranked first).
3. Preview the smallest repair via `preview_change_set` (`op="remove"` / replacement axiom), confirm
   the isolated reasoner gate passes, and commit via `commit_change_set`.

### Diagnosing a missing inference

1. Call [`get_explanations`](tools/reasoning.html#get_explanations) (with `include_justifications=false, diagnose_missing=true`) or [`diagnose_missing_inference`](tools/reasoning.html#diagnose_missing_inference) on the
   expected `SubClassOf`, `ClassAssertion`, or `EquivalentClasses` axiom.
2. Inspect `missing_entailment_diagnosis` (from `get_explanations`) or `static_diagnosis`,
   `counter_model_witness`, and `abduction_candidates` (from `diagnose_missing_inference`):
   * `lacks_equivalent_definition`: the target superclass is primitive (`SubClassOf` only), so
     classification cannot infer membership from necessary conditions alone.
   * `owa_blockers[]`: open-world constructs (`ObjectAllValuesFrom`, `ObjectComplementOf`,
     `ObjectMaxCardinality`, `DataAllValuesFrom`) that require explicit closure axioms.
   * `missing_conjuncts[]` & `property_gaps[]`: missing conjuncts, missing `owl:inverseOf` /
     `subPropertyOf` links, or domain/range mismatches preventing propagation.

---

## 4. Refactor safely with change-set previews

All four high-level refactoring macros — [`rename_entities`](tools/editing.html#rename_entities),
[`delete_entity`](tools/editing.html#delete_entity), [`move_class`](tools/editing.html#move_class),
and [`deprecate_entity`](tools/editing.html#deprecate_entity) — support `preview=true` and return a
cached change-set preview token.

1. **Inspect current usages**: call `get_entity_context` and `get_axioms_for_entity` to gauge blast radius.
2. **Dry-run the macro**:
   * **Retiring a term**: `deprecate_entity(entity=..., replaced_by=..., strip_logical_axioms=true, label_prefix="obsolete ", preview=true)`
     marks `owl:deprecated true`, adds a replacement pointer, removes logical axioms so the term exits
     the active reasoned hierarchy (satisfying `deprecated_in_use`), and prefixes preferred labels.
   * **Renaming / merging**: `rename_entities(mode="explicit", renames=[{entity: ..., new_iri: ...}], preview=true)` — check
     `collisions` to confirm whether an entity merge is intended.
   * **Reparenting / deleting**: `move_class(..., preview=true)` or `delete_entity(..., preview=true)`.
3. **Analyze downstream & inferred impact**: pass the returned `change_set_id` to
   [`analyze_change_impact`](tools/validation-quality.html#analyze_change_impact) with
   `include_inferred=true` (and `policy_path` when available) to inspect `referencing_axioms`,
   `dependent_modules`, `external_mappings`, `validation_references`, and `inferred_impact`.
4. **Commit or discard**: call `commit_change_set(change_set_id=..., expected_revision=base_revision)`
   after approval (one atomic Undo transaction), or `discard_change_set` to cancel.

---

## 5. Enforce policy QC & cut a reproducible release

Use this pipeline to move from ad-hoc checks to a version-controlled, CI-enforced release gate.

1. **Scaffold a project policy**: call
   [`write_project_policy`](tools/policy-release.html#write_project_policy) with `scaffold=true`
   to generate a clean, ontology-agnostic `.protege-mcp/project.yaml` starter.
2. **Tune structural & smell gates**: configure `validation.structural.disabled` and opt into
   modeling quality smells under `validation.structural.severity_overrides` (see
   [QC checks & smells](tools/qc-checks.html#configuring-checks-in-projectyaml)).
3. **Run the strict project gate**: call [`run_project_qc`](tools/policy-release.html#run_project_qc) (or
   `protege-mcp-cli validate --project .protege-mcp/project.yaml --output-json qc.json --output-junit qc.junit.xml --output-sarif qc.sarif --no-network --no-external`
   in [Ontology CI](ci.html)). Treat `gate=error` as an incomplete audit, never as a policy pass or fail.
4. **Preview & write the release bundle**: run [`run_release_gate`](tools/policy-release.html#run_release_gate)
   (optionally with `baseline_manifest` for an asserted diff), then call
   [`prepare_release`](tools/policy-release.html#prepare_release) with `dry_run=true` first and `dry_run=false`
   after approval to write the verified ontology serialization, `manifest.json`, multi-format QC
   reports (`json`, `md`, `xml`, `sarif`), and opt-in `ro-crate-metadata.json` (when configured).

---

## 6. Author, dry-run & execute SWRL rules and SQWRL queries

Use this workflow to author SWRL rules or SQWRL queries safely across opaque-ID or readable-IRI
ontologies, preview exact inferences without mutating the active ontology, and execute rules via an
optional installed Protégé `swrltab-plugin` / Drools bridge.

1. **Ground entities & inspect existing rules**: call
   [`search_entities`](tools/exploration.html#search_entities) to resolve exact IRIs/CURIEs (or
   unambiguous single-quoted `rdfs:label` / `skos:prefLabel` display names for OBO/BFO/EMMO
   ontologies) and [`list_rules`](tools/reasoning.html#list_rules) (`kind="all"|"swrl"|"sqwrl"`) to
   check existing rules, variable namespaces, and SWRLTab metadata (`name`, `comment`, `enabled`).
2. **Verify bridge & built-ins**: call [`list_plugins`](tools/ui-assistant.html#list_plugins)
   (`bridge_id="swrltab"`) and [`list_swrl_builtins`](tools/reasoning.html#list_swrl_builtins) (with
   optional `prefix` across `swrlb`, `temporal`, `sqwrl`, `swrlm`, `swrlx`, `tbox`, `abox`, `rbox`,
   and `include_owl2rl=true` when tuning OWL 2 RL rules) to confirm supported built-in predicates.
3. **Dry-run before writing**: draft the rule in SWRL text syntax (`rule`) or structured `body`/`head`
   atoms (including `data_range` and SQWRL ring syntax `°`) and call
   [`add_rule`](tools/reasoning.html#add_rule) with `dry_run=true` and `strict=true` — or trial-run
   multiple candidates at once via [`run_swrl_rules`](tools/reasoning.html#run_swrl_rules) with
   `draft_rules=[...]` and optional `owl2rl_mode="none"|"default"|"tables"|"rules"`. Review static
   DL-safety/variable checks and the isolated `draft_new_axioms` delta.
4. **Commit or atomically revise**: after approval, call `add_rule` (`strict=true`) with `name`,
   `comment`, and `enabled` — or stage `axiom_type="swrl_rule"` inside `preview_change_set` /
   `commit_change_set` alongside other OWL axioms. Use [`update_rule`](tools/reasoning.html#update_rule)
   (also supporting `dry_run=true`) to revise atoms or toggle `enabled` in one undoable transaction.
5. **Run & query**: verify live inferences with [`run_swrl_rules`](tools/reasoning.html#run_swrl_rules)
   (`apply=false` to preview, `apply=true` to commit through Protégé's undoable write path) or query
   tabular results with [`run_sqwrl_query`](tools/reasoning.html#run_sqwrl_query) (`list_queries=true`
   to discover stored queries, or pass an ad-hoc `query`). For DL reasoner compatibility without
   SWRLTab, verify with [`validate_rules`](tools/reasoning.html#validate_rules) and `run_reasoner`.

---

## 7. Author, bridge, validate & package an RO-Crate

Use this workflow to build either a standalone community RO-Crate (WorkflowHub/WRROC, DataPLANT
ARC/ISA, Five Safes, OME-Zarr, detached crates) or an OWL-bridged ontology RO-Crate — with or
without `.protege-mcp/project.yaml`.

1. **Inspect any existing crate**: call [`inspect_crate`](tools/policy-release.html#inspect_crate) on
   a directory, `ro-crate-metadata.json`, `.zip`, or RFC 8493 BagIt-ZIP archive to inspect `@context`,
   declared profiles, Data Entities, ontology summaries, and drift.
2. **Compose & preview with `manage_crate`**: call [`manage_crate`](tools/policy-release.html#manage_crate)
   with `write=false` (the default preview):
   * Add community `@context` entries, `profiles`, `main_entity`, detached `root_id`, open `@graph`
     `upsert_entities`, and local files/recursive directories/remote URIs via `attach_paths`.
   * Bridge the active OWL ontology when needed: `bind_ontology_vocabulary` (prefixes/terms into
     `@context`), `ontology_overlay` (`pmcp:` metrics, imports DAG, scholarly/SPDX metadata, and
     `qc_mode="auto"|"run"|"skip"` with session QC reuse), and `project_abox` (individuals,
     `class_iri`, or offline `sparql_construct` → `@graph`).
3. **Validate offline across layers**: call [`validate_crate`](tools/policy-release.html#validate_crate)
   (or `protege-mcp-cli crate validate --path ./my-crate`) to verify base RO-Crate 1.0–1.3 rules,
   local file existence & SHA-256 / BagIt manifests, optional offline SHACL profile shapes
   (`shacl_shapes` / `shacl_shapes_path`), active OWL term declarations (`check_ontology_terms=true`),
   and optional `ontology-project/0.9` conformance (`check_project_profile=true`).
4. **Persist & archive**: re-run `manage_crate` with `write=true` (and optional `archive_path` +
   `archive_format="zip"|"bagit-zip"`) to atomically write `ro-crate-metadata.json`, the universal
   `ro-crate-preview.html`, and the deterministic archive after self-validation.

See [Project policy contracts](project-policy.html#standards-interoperability-contract) for the opt-in
`interoperability` policy schema and W3C RDFC-1.0 vs. `semantic_fingerprint` contract, and the normative
[Ontology Project 0.9](profiles/ontology-project/0.9/), [Ontology Release 0.9](profiles/ontology-release/0.9/),
and [`pmcp:` vocabulary](terms/ontology/) specs.
