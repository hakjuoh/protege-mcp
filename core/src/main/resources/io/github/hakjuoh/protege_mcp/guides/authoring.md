# Authoring, Refactoring, Templates & Transactional Edits

Use these tools to create, refactor, annotate, and atomically commit ontology edits through preflighted change sets, templates, patterns, and SWRL rules.

## Formalization, Refactoring & Transactional Edits

#### `create_entity`
- **When to Use:** Use when creating generic or polymorphic entities (Class, ObjectProperty, DataProperty, AnnotationProperty, NamedIndividual) directly without annotations.
- **Related Tools:** `create_terms`, `create_properties`, `preview_change_set`.

#### `create_terms`
- **When to Use:** Use when authoring one or more curated ontology classes/terms with OBO/SKOS/IOF annotations, parents, and optional `preview=true` change-set gating.
- **Related Tools:** `create_properties`, `create_entity`, `preview_change_set`, `commit_change_set`.

#### `create_properties`
- **When to Use:** Use when introducing one or more object, data, or annotation properties with domains, ranges, characteristics, and optional `preview=true` change-set gating.
- **Related Tools:** `create_terms`, `create_entity`, `preview_change_set`, `commit_change_set`.

#### `move_class`
- **When to Use:** Use when restructuring ontology hierarchies or reparenting whole class subtrees.
- **Related Tools:** `delete_entity`, `get_entity_context`, `preview_change_set`, `commit_change_set`.

#### `rename_entities`
- **When to Use:** Use when renaming one or more entities explicitly (`mode="explicit"`, `renames=[{entity, new_iri}]`), via substring/regex (`mode="search_replace"`), or by converting meaningful IRI local names into label annotations and opaque IDs (`mode="iris_to_labels"`).
- **Related Tools:** `deprecate_entity`, `delete_entity`, `set_ontology_id`, `commit_change_set`, `analyze_change_impact`.

#### `refactor_axioms`
- **When to Use:** Use when applying deterministic OWL axiom refactorings: converting pun assertions to annotations, coercing data property values to range, splitting/amalgamating subclass or disjoint-class axioms, or converting qualified min 1 cardinality to `someValuesFrom`.
- **Related Tools:** `transfer_axioms`, `commit_change_set`, `validate_ontology`, `run_reasoner`.

#### `normalize_annotations`
- **When to Use:** Use when bulk-normalizing annotation assertion axioms across `active`, `imports_closure`, or `loaded` ontologies: trimming or collapsing whitespace, standardizing or stripping BCP-47 language tags, or migrating annotations from one property to another.
- **Related Tools:** `refactor_axioms`, `deprecate_entity`, `preview_change_set`, `commit_change_set`.

#### `transfer_axioms`
- **When to Use:** Use when copying, moving, or deleting axioms filtered by axiom type, referenced entities, defined entities, or OWL 2 profile violations across loaded workspace ontologies.
- **Related Tools:** `merge_ontologies`, `extract_module`, `refactor_axioms`, `commit_change_set`.

#### `merge_ontologies`
- **When to Use:** Use when merging multiple already-loaded workspace ontologies into an existing or new ontology in one undoable step (while cleaning up redundant imports to merged sources).
- **Related Tools:** `merge_ontology_document`, `transfer_axioms`, `list_ontologies`, `save_ontology`.

#### `delete_entity`
- **When to Use:** Use when permanently removing an erroneously created entity and all its references.
- **Related Tools:** `deprecate_entity`, `rename_entities`, `preview_change_set`, `commit_change_set`.

#### `deprecate_entity`
- **When to Use:** Use when obsoleting terms in published ontologies following FAIR/OBO deprecation policies.
- **Related Tools:** `rename_entities`, `delete_entity`, `analyze_change_impact`, `commit_change_set`.

#### `list_rules`
- **When to Use:** Use to inspect existing rule-based logic and atom structures in the ontology.
- **Related Tools:** `add_rule`, `remove_rule`, `validate_rules`, `run_reasoner`.

#### `add_rule`
- **When to Use:** Use when domain logic requires Horn-clause rule deductions beyond standard OWL 2 DL axioms.
- **Related Tools:** `list_rules`, `remove_rule`, `validate_rules`, `run_reasoner`.

#### `remove_rule`
- **When to Use:** Use when deleting or replacing invalid or obsolete SWRL rules.
- **Related Tools:** `list_rules`, `add_rule`, `validate_rules`.

#### `validate_rules`
- **When to Use:** Use before adding SWRL rules to prevent reasoner crashes or ignored rule executions.
- **Related Tools:** `list_rules`, `add_rule`, `get_reasoner_capabilities`, `run_reasoner`.

#### `apply_changes`
- **When to Use:** Use when applying reviewed axiom additions/removals directly to the live ontology as one undoable transaction with optional post-apply verification and rollback.
- **Related Tools:** `preview_change_set`, `commit_change_set`, `undo_change`, `redo_change`.

#### `preview_change_set`
- **When to Use:** Use as the standard, safe editing workflow for any axiom addition, removal, or annotation change before committing.
- **Related Tools:** `commit_change_set`, `rebase_change_set`, `discard_change_set`, `get_model_revision`.

#### `export_ontology_template`
- **When to Use:** Use to deterministically emit a reusable ontology template (`ottr`, `robot`, or `pattern_ir`) from a canonical Pattern IR (`pattern`), convert between template formats (`source` or `content`), optionally extract matching instance rows from the active ontology, and verify OWL round-trip fidelity before writing or returning the template. If the user did not specify a target format, ask which format(s) they prefer (via `ask_user_choice` when available, otherwise in chat) instead of exporting all formats by default.
- **Pattern IR Syntax:** Use `{{param}}` for parameter placeholders and `{{@role}}` for entity slot IRIs; each entry in `axioms` must specify `axiom_type` and its structured fields (e.g., `{axiom_type: "subclass_of", sub: "{{@entity}}", super: "..."}` or `{axiom_type: "equivalent_classes", classes: ["{{@entity}}", "..."]}`).
- **Related Tools:** `inspect_ontology_template`, `preview_ontology_template`, `summarize_ontology`, `get_entity_context`, `ask_user_choice`.

#### `inspect_ontology_template`
- **When to Use:** Use when inspecting, diagnosing, extracting a canonical Pattern IR from, or verifying round-trip OWL fidelity of a ROBOT, OTTR (`.stottr`/`.ottr` or tabular with `libraries`), or Pattern IR template before authoring.
- **Related Tools:** `export_ontology_template`, `preview_ontology_template`, `search_entities`.

#### `preview_ontology_template`
- **When to Use:** Use when instantiating or compiling a ROBOT, OTTR, or Pattern IR template (file `source`, inline `content`, or structured `pattern` + `bindings`, with optional `libraries`) into an atomic change set with entity reuse analysis, isolated preflight gating, and reasoner verification before live commit.
- **Related Tools:** `export_ontology_template`, `inspect_ontology_template`, `commit_change_set`, `rebase_change_set`.

#### `commit_change_set`
- **When to Use:** Use after human approval of a staged change set to atomically commit the edit.
- **Related Tools:** `preview_change_set`, `rebase_change_set`, `discard_change_set`, `undo_change`.

#### `rebase_change_set`
- **When to Use:** Use when a commit failed due to revision drift and needs to be refreshed against the new baseline.
- **Related Tools:** `preview_change_set`, `commit_change_set`, `discard_change_set`.

#### `discard_change_set`
- **When to Use:** Use when a user rejects a proposed change set or abandons an edit path.
- **Related Tools:** `preview_change_set`, `commit_change_set`, `rebase_change_set`.

#### `undo_change`
- **When to Use:** Use when backing out accidental or failing edits executed during the session.
- **Related Tools:** `redo_change`, `apply_changes`, `commit_change_set`.

#### `redo_change`
- **When to Use:** Use to restore an edit that was previously undone.
- **Related Tools:** `undo_change`, `apply_changes`.

---

#### `ask_user_choice`
- **When to Use:** Use in an interactive Ontology Assistant session when user disambiguation or a structured multi-option decision is needed before proceeding.
- **Related Tools:** `preview_change_set`, `commit_change_set`.
