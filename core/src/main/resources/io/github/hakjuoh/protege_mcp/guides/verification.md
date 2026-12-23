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
- **Related Tools:** `get_unsatisfiable_classes`, `get_inferred_superclasses`, `explain_inconsistency`.

#### `get_reasoner_capabilities`
- **When to Use:** Use to inspect what OWL 2 constructs and rule types the current reasoner can handle.
- **Related Tools:** `list_reasoners`, `set_reasoner`, `validate_rules`, `run_reasoner`.

#### `get_unsatisfiable_classes`
- **When to Use:** Use immediately after running the reasoner to identify logical contradictions in class definitions.
- **Related Tools:** `run_reasoner`, `get_explanations`, `explain_inconsistency`.

#### `get_inferred_superclasses`
- **When to Use:** Use to inspect entailments, classification results, or verify that restriction axioms produce expected inferences.
- **Related Tools:** `run_reasoner`, `execute_dl_query`, `get_entity_context`.

#### `execute_dl_query`
- **When to Use:** Use when testing complex conceptual queries or validating inferred subclasses/instances in Manchester syntax.
- **Related Tools:** `run_reasoner`, `get_inferred_superclasses`, `sparql_query`.

#### `get_explanations`
- **When to Use:** Use to diagnose exactly why a class is unsatisfiable or why an unexpected subclass inference occurred.
- **Related Tools:** `get_unsatisfiable_classes`, `explain_entailment`, `explain_inconsistency`, `remove_axiom`.

#### `explain_entailment`
- **When to Use:** Use when debugging logical deductions or validating formal lemmas in knowledge bases.
- **Related Tools:** `get_explanations`, `explain_inconsistency`, `run_reasoner`.

#### `explain_inconsistency`
- **When to Use:** Use when `run_reasoner` reports an `INCONSISTENT` ontology and per-class reasoning is blocked.
- **Related Tools:** `run_reasoner`, `get_explanations`, `explain_entailment`, `undo_change`.

#### `validate_ontology`
- **When to Use:** Use during general ontology audits or before staging releases to detect deprecated entity references, missing declarations, missing labels/definitions/domains/ranges, and cycle anomalies (or with `include_quality_smells=true` to combine with modeling quality smells).
- **Related Tools:** `audit_modeling_quality`, `validate_governance`, `verify_ontology`, `run_qc_suite`, `run_project_qc`.

#### `audit_modeling_quality`
- **When to Use:** Use to audit the active ontology for 28 ontology-agnostic modeling quality smells — including definition-vs-OWL gaps (`unformalized_definition_mention`), `circular_definition`, `near_duplicate_concepts`, `redundant_subclass_axiom`, `redundant_restriction_or_equivalence`, `sibling_pattern_asymmetry`, `missing_sibling_disjointness`, `asymmetric_inverse_property`, `vacuous_axiom`, and `unused_property`. Returns summary counts first followed by structured evidence for review.
- **Related Tools:** `validate_ontology`, `validate_fol_alignment`, `validate_governance`, `run_project_qc`.

#### `validate_governance`
- **When to Use:** Use to ensure newly added terms conform to project governance (namespaces, required labels/definitions, profile limits).
- **Related Tools:** `validate_ontology`, `run_project_qc`, `get_project_policy`.

#### `verify_ontology`
- **When to Use:** Use when executing custom SPARQL-based domain invariant checks against the active ontology.
- **Related Tools:** `run_competency_questions`, `run_qc_suite`, `shacl_validate`.

#### `run_project_qc`
- **When to Use:** Use as the primary quality gate before saving, committing major changes, or preparing a release.
- **Related Tools:** `run_qc_suite`, `get_project_policy`, `run_release_gate`, `validate_project_policy`.

#### `run_qc_suite`
- **When to Use:** Use when running flexible multi-stage quality audits (`reasoner`, `profile`, `governance`, `structural`, `cqs`) on ontologies without a checked-in project policy.
- **Related Tools:** `run_project_qc`, `validate_ontology`, `validate_governance`, `run_competency_questions`.

#### `shacl_validate`
- **When to Use:** Use when enforcing structural graph constraints, property cardinalities, and value constraints via SHACL shapes files.
- **Related Tools:** `run_project_qc`, `verify_ontology`, `sparql_validate`.

#### `materialize_inferences`
- **When to Use:** Use before publishing or exporting to preview inferred triples that can be materialized into assertions.
- **Related Tools:** `commit_materialization`, `run_reasoner`, `get_inferred_superclasses`.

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
- **When to Use:** Use when an expected axiom is not entailed (`explain_entailment` returned `false`) to test counter-models and rank isolated what-if abduction candidate repairs without mutating the workspace.
- **Related Tools:** `explain_entailment`, `get_explanations`, `preview_change_set`.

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
