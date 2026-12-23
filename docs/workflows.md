---
title: Workflows
nav_order: 5
---

# End-to-end workflows
{: .no_toc }

Protégé MCP exposes 112 focused tools so every step stays deterministic, previewable, and auditable.
This guide shows how those tools compose into five common ontology-engineering workflows — whether
you drive them from an external MCP client, the in-app [Ontology Assistant](ontology-assistant.html),
or the built-in [Prompts](prompts/).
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
     `include_quality_smells=true` (all 11 built-in checks + 28 opt-in smells; see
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
   expected `SubClassOf`, `ClassAssertion`, or `EquivalentClasses` axiom with `diagnose_missing=true`.
2. Inspect `missing_entailment_diagnosis`:
   * `lacks_equivalent_definition`: the target superclass is primitive (`SubClassOf` only), so
     classification cannot infer membership from necessary conditions alone.
   * `owa_blockers[]`: open-world constructs (`ObjectAllValuesFrom`, `ObjectComplementOf`,
     `ObjectMaxCardinality`, `DataAllValuesFrom`) that require explicit closure axioms.
   * `missing_conjuncts[]` & `property_gaps[]`: missing conjuncts, missing `owl:inverseOf` /
     `subPropertyOf` links, or domain/range mismatches preventing propagation.

---

## 4. Refactor safely with ChangeSet preview parity

All four high-level refactoring macros — [`rename_entities`](tools/editing.html#rename_entities),
[`delete_entity`](tools/editing.html#delete_entity), [`move_class`](tools/editing.html#move_class),
and [`deprecate_entity`](tools/editing.html#deprecate_entity) — support `preview=true` and return a
cached `ChangeSetStore` token.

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
2. **Tune structural & smell gates**: configure `validation.structural.disabled` and opt into any of
   the 28 modeling quality smells under `validation.structural.severity_overrides` (see
   [QC checks & smells](tools/qc-checks.html#configuring-checks-in-projectyaml)).
3. **Lock local imports**: run [`write_import_lock`](tools/workspace-documents.html#write_import_lock) so
   `imports.lock.json` pins every local dependency by SHA-256.
4. **Run the strict project gate**: call [`run_project_qc`](tools/policy-release.html#run_project_qc) (or
   `protege-mcp-cli validate --project .protege-mcp/project.yaml --output-json qc.json --output-junit qc.junit.xml --output-sarif qc.sarif --no-network --no-external`
   in [Ontology CI](ci.html)). Treat `gate=error` as an incomplete audit, never as a policy pass or fail.
5. **Preview & write the release bundle**: run [`run_release_gate`](tools/policy-release.html#run_release_gate)
   (optionally with `baseline_manifest` for an asserted diff), then call
   [`prepare_release`](tools/policy-release.html#prepare_release) with `dry_run=true` first and `dry_run=false`
   after approval to write the verified ontology serialization, `manifest.json`, multi-format QC
   reports (`json`, `md`, `xml`, `sarif`), and `ro-crate-metadata.json`.
