# Reasoning, Quality Control, FOL Alignment & Test Suites

Use these tools to run OWL reasoners, explain entailments or inconsistencies, audit modeling/governance quality, validate FOL/CLIF definitions (single or batch), run SHACL/CQ coverage, and manage background jobs.

## Reasoning, Diagnostics & Quality Gates

#### `list_reasoners`
- **When to Use:** Use to check available reasoning engines before selecting one for classification or rule execution.
- **Related Tools:** `set_reasoner`, `run_reasoner`, `get_reasoner_capabilities`.

#### `set_reasoner`
- **When to Use:** Use when switching reasoning profiles (e.g. switching to ELK for fast hierarchy computation or HermiT for full OWL 2 DL).
- **Related Tools:** `list_reasoners`, `run_reasoner`, `get_reasoner_capabilities`.

#### `run_reasoner`
- **When to Use:** Use after editing axioms or before querying inferences to compute the inferred class hierarchy.
- **Related Tools:** `get_unsatisfiable_classes`, `get_inferred_relations`, `explain_inconsistency`.

#### `get_reasoner_capabilities`
- **When to Use:** Use to inspect what OWL 2 constructs and rule types the current reasoner can handle.
- **Related Tools:** `list_reasoners`, `set_reasoner`, `validate_rules`, `run_reasoner`.

#### `get_unsatisfiable_classes`
- **When to Use:** Use immediately after running the reasoner to identify logical contradictions in class definitions.
- **Related Tools:** `run_reasoner`, `get_explanations`, `explain_inconsistency`.

#### `get_inferred_relations`
- **When to Use:** Use to inspect inferred superclasses, subclasses, equivalents, disjoints, or instances for a class, property, or individual, and verify that restriction axioms produce expected inferences.
- **Related Tools:** `run_reasoner`, `execute_dl_query`, `get_entity_context`.

#### `execute_dl_query`
- **When to Use:** Use when testing complex conceptual queries or validating inferred subclasses/instances in Manchester syntax.
- **Related Tools:** `run_reasoner`, `get_inferred_relations`, `sparql_query`.

#### `get_explanations`
- **When to Use:** Use to check entailment and obtain minimal justifications, derivation chains, and repair candidates (set `include_justifications=false` for a fast entailment check, or `diagnose_missing=true` when an expected axiom is not entailed).
- **Related Tools:** `get_unsatisfiable_classes`, `diagnose_missing_inference`, `explain_inconsistency`, `preview_change_set`.

#### `explain_inconsistency`
- **When to Use:** Use when `run_reasoner` reports an `INCONSISTENT` ontology and per-class reasoning is blocked.
- **Related Tools:** `run_reasoner`, `get_explanations`, `undo_change`.

#### `validate_ontology`
- **When to Use:** Use during general ontology audits or before staging releases to detect deprecated entity references, missing declarations, missing labels/definitions/domains/ranges, cycle anomalies, OWL 2 profile violations (`check_profile=true`), and 28 modeling quality smells (`include_quality_smells=true`, including `unformalized_definition_mention`, `circular_definition`, `near_duplicate_concepts`, `redundant_subclass_axiom`, `sibling_pattern_asymmetry`, `missing_sibling_disjointness`).
- **Related Tools:** `validate_fol_alignment`, `validate_governance`, `run_project_qc`.

#### `validate_governance`
- **When to Use:** Use to ensure newly added terms conform to project governance (namespaces, required labels/definitions, profile limits).
- **Related Tools:** `validate_ontology`, `run_project_qc`, `get_project_policy`.

#### `run_project_qc`
- **When to Use:** Use as the primary quality gate before saving, committing major changes, or preparing a release. Runs strict policy-backed QC when `.protege-mcp/project.yaml` is present, or ad-hoc multi-stage QC (`stages`, `invariants`, `shacl_shapes`, `owl_profile`, governance checks) when invoked with explicit parameters.
- **Related Tools:** `get_project_policy`, `run_release_gate`, `validate_project_policy`, `validate_ontology`.

#### `shacl_validate`
- **When to Use:** Use when enforcing structural graph constraints, property cardinalities, and value constraints via SHACL shapes files.
- **Related Tools:** `run_project_qc`, `sparql_validate`, `scaffold_abox_fixture`.

#### `materialize_inferences`
- **When to Use:** Use before publishing or exporting to preview inferred triples that can be materialized into assertions.
- **Related Tools:** `commit_materialization`, `run_reasoner`, `get_inferred_relations`.

#### `commit_materialization`
- **When to Use:** Use when explicitly converting inferred knowledge into persistent asserted axioms for downstream triple stores.
- **Related Tools:** `materialize_inferences`, `run_reasoner`, `save_ontology`.

#### `start_job`
- **When to Use:** Use when executing heavy reasoning, large-scale QC, or materialization jobs without blocking the interactive session.
- **Related Tools:** `get_job`, `cancel_job`, `list_jobs`, `export_job_artifact`.

#### `get_job`
- **When to Use:** Use to check whether a background job has completed, failed, or is still running, and inspect its progress.
- **Related Tools:** `start_job`, `list_jobs`, `cancel_job`, `export_job_artifact`.

#### `cancel_job`
- **When to Use:** Use to abort long-running or stuck background tasks gracefully.
- **Related Tools:** `start_job`, `get_job`, `list_jobs`.

#### `list_jobs`
- **When to Use:** Use to review background job history and find job IDs for artifact retrieval.
- **Related Tools:** `start_job`, `get_job`, `cancel_job`.

#### `export_job_artifact`
- **When to Use:** Use to retrieve and save reports or materialized outputs produced by a completed background job.
- **Related Tools:** `start_job`, `get_job`, `list_jobs`.

---

#### `validate_fol_alignment`
- **When to Use:** Use to parse and compare FOL/CLIF definitions (explicit `fol_text` or annotation-stored) against OWL axioms for syntax, primitive/defined connective alignment, free variables, and vocabulary coverage.
- **Related Tools:** `get_entity_context`, `validate_ontology`.

#### `diagnose_missing_inference`
- **When to Use:** Use when an expected axiom is not entailed (`get_explanations` returned `entailed: false`) to test counter-models and rank isolated what-if abduction candidate repairs without mutating the workspace.
- **Related Tools:** `get_explanations`, `preview_change_set`.

#### `analyze_cq_coverage`
- **When to Use:** Use to audit which owned classes and properties are covered by competency questions, SHACL shapes, positive test suites, and negative conflict suites, and to surface uncovered terms, draft CQs, or orphaned `related_entities`.
- **Related Tools:** `list_competency_questions`, `run_competency_questions`, `run_project_qc`.

#### `scaffold_abox_fixture`
- **When to Use:** Use to scaffold a project-confined ABox test fixture from structured individual specifications, verifying TBox references, `AllDifferent` (non-UNA), and isolated reasoner/SHACL checks before writing.
- **Related Tools:** `add_test_suite`, `add_conflict_suite`, `shacl_validate`.

#### `add_test_suite`
- **When to Use:** Use to register a positive ABox regression suite in `project.yaml` (`validation.test_suites`), validating the policy and running an isolated HermiT/SHACL/CQ dry-run before saving.
- **Related Tools:** `scaffold_abox_fixture`, `run_project_qc`, `run_release_gate`.

#### `add_conflict_suite`
- **When to Use:** Use to register a negative ABox integrity suite in `project.yaml` (`validation.conflict_suites`), verifying that the invalid fixture fails reasoner consistency or SHACL validation as expected before saving.
- **Related Tools:** `scaffold_abox_fixture`, `run_project_qc`, `run_release_gate`.
