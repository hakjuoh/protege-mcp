# Exploration, Grounding, SPARQL & Competency Questions

Use these tools to orient in the active ontology, ground entity names to exact IRIs, inspect axioms/neighborhoods, inspect live Protégé Desktop UI panel/selection state, and manage SPARQL queries or competency questions.

## Orientation, Grounding & UI Context

#### `search_entities`
- **When to Use:** Use first whenever you need to resolve an unknown entity name, label, or CamelCase local name to its exact IRI before calling lookup or edit tools (`get_entity_context`, `get_axioms_for_entity`), and before minting any new class or property to check collision scores (`would_mint`, `best_match`).
- **Related Tools:** `get_entity`, `get_entity_context`, `list_classes`, `create_class`.

#### `get_entity`
- **When to Use:** Use to inspect a single class, property, individual, or datatype when you have its IRI or name.
- **Related Tools:** `search_entities`, `get_entity_context`, `get_axioms_for_entity`.

#### `get_entity_context`
- **When to Use:** Use when analyzing the blast radius, hierarchy position, or usage of a term before refactoring or axiomatizing.
- **Related Tools:** `get_entity`, `get_axioms_for_entity`, `get_inferred_superclasses`, `analyze_change_impact`.

#### `get_axioms_for_entity`
- **When to Use:** Use when reviewing the exact logical definitions, restrictions, and annotations asserting or mentioning a term.
- **Related Tools:** `get_entity_context`, `add_axiom`, `remove_axiom`, `get_explanations`.

#### `list_classes`
- **When to Use:** Use when exploring the class taxonomy or browsing classes under `owl:Thing` or specific branch roots.
- **Related Tools:** `search_entities`, `get_ontology_context`, `summarize_ontology`, `create_class`.

#### `summarize_ontology`
- **When to Use:** Use when orienting yourself in an ontology or generating high-level metrics for reporting.
- **Related Tools:** `get_ontology_context`, `list_ontologies`, `validate_ontology`.

#### `get_ontology_context`
- **When to Use:** Use as the initial orientation step in almost every workflow before reading or editing.
- **Related Tools:** `summarize_ontology`, `get_active_ontology`, `get_model_revision`, `list_ontologies`.

#### `list_ontologies`
- **When to Use:** Use when multiple ontologies or import modules are loaded in the editor to inspect loaded targets.
- **Related Tools:** `get_active_ontology`, `set_active_ontology`, `get_ontology_context`.

#### `get_active_ontology`
- **When to Use:** Use to check which ontology will receive changes before executing write operations.
- **Related Tools:** `set_active_ontology`, `list_ontologies`, `get_ontology_context`.

#### `set_active_ontology`
- **When to Use:** Use when working across modular ontologies to change the target of subsequent tool operations.
- **Related Tools:** `list_ontologies`, `get_active_ontology`, `get_ontology_context`.

#### `get_model_revision`
- **When to Use:** Use before previewing or committing transactional change sets to detect concurrent workspace mutations.
- **Related Tools:** `preview_change_set`, `commit_change_set`, `rebase_change_set`.

---

#### `get_ui_context`
- **When to Use:** Use when the user refers to what they are currently viewing or selecting in Protégé Desktop (e.g., active/last working tab, open panels and Asserted/Inferred view modes, selected entity/axiom/object, per-type last selections, recent selection history, breadcrumb trail, or active renderer).
- **Related Tools:** `get_entity_context`, `get_axioms_for_entity`, `get_ontology_context`, `search_entities`.

## SPARQL & Competency Questions

#### `list_competency_questions`
- **When to Use:** Use when discovering existing CQ requirements, reviewing the active test suite, or before adding or removing CQs.
- **Related Tools:** `add_competency_question`, `remove_competency_question`, `run_competency_questions`, `run_project_qc`.

#### `add_competency_question`
- **When to Use:** Use when turning a domain requirement into an executable, persisted regression test with expected results.
- **Related Tools:** `sparql_schema`, `sparql_validate`, `list_competency_questions`, `run_competency_questions`.

#### `remove_competency_question`
- **When to Use:** Use when deprecating, deleting, or refactoring an obsolete or superseded competency question.
- **Related Tools:** `list_competency_questions`, `add_competency_question`, `run_competency_questions`.

#### `run_competency_questions`
- **When to Use:** Use when verifying requirement satisfaction, testing after ontology edits, or running regression test suites.
- **Related Tools:** `list_competency_questions`, `run_reasoner`, `run_qc_suite`, `run_project_qc`.

#### `sparql_schema`
- **When to Use:** Use before authoring SPARQL queries or competency questions to discover exact IRIs and valid predicate signatures.
- **Related Tools:** `sparql_validate`, `sparql_query`, `add_competency_question`, `search_entities`.

#### `sparql_validate`
- **When to Use:** Use after drafting a SPARQL query and before storing it as a CQ or running broad query executions.
- **Related Tools:** `sparql_schema`, `sparql_query`, `add_competency_question`.

#### `sparql_query`
- **When to Use:** Use when querying ontology data, inspecting graph patterns, or verifying query results interactively.
- **Related Tools:** `sparql_schema`, `sparql_validate`, `run_reasoner`, `run_competency_questions`.

---
