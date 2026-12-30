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
- **When to Use:** Use when copying, moving, deleting, or slicing/projecting axioms filtered by axiom type/exclusion, annotation properties/language, class-expression structure (`named_only`, `anonymous_only`, `gci_only`, `no_anonymous`), subject entity types, referenced or defined entities, or OWL 2 profile violations across loaded workspace ontologies, with optional `invert`, `strip_axiom_annotations`, `include_declarations`, `copy_prefixes`, `copy_ontology_annotations`, and `copy_imports`.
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
- **When to Use:** Use to inspect existing rule-based logic, atom structures, and SWRLTab metadata (`name`, `comment`, `enabled`) in the ontology.
- **Related Tools:** `add_rule`, `update_rule`, `remove_rule`, `validate_rules`, `run_swrl_rules`, `run_reasoner`.

#### `add_rule`
- **When to Use:** Use when domain logic requires Horn-clause rule deductions beyond standard OWL 2 DL axioms. Supports both SWRL text syntax (`rule`) and structured `body`/`head` atoms, convenience `name`/`comment`/`enabled` metadata, and `dry_run=true` for zero-mutation preflight validation and isolated Drools firing preview.
- **Related Tools:** `list_rules`, `update_rule`, `remove_rule`, `list_swrl_builtins`, `validate_rules`, `run_swrl_rules`.

#### `update_rule`
- **When to Use:** Use to atomically revise an existing SWRL rule's atoms and/or metadata (`name`, `comment`, `enabled`, `annotations`) in a single undoable transaction, with optional `dry_run=true` validation and inference diff preview.
- **Related Tools:** `list_rules`, `add_rule`, `remove_rule`, `run_swrl_rules`, `undo_change`.

#### `remove_rule`
- **When to Use:** Use when deleting invalid or obsolete SWRL rules.
- **Related Tools:** `list_rules`, `add_rule`, `update_rule`, `validate_rules`.

#### `validate_rules`
- **When to Use:** Use to validate existing SWRL rules against the exact selected reasoner profile to prevent reasoner crashes or ignored rule executions.
- **Related Tools:** `list_rules`, `add_rule`, `update_rule`, `get_reasoner_capabilities`, `run_reasoner`, `run_swrl_rules`.

#### `list_swrl_builtins`
- **When to Use:** Use when authoring SWRL rules or SQWRL queries to inspect exact built-in names supported by the installed rule-engine plugin bridge (`swrlb:`, `temporal:`, `sqwrl:`, `swrlm:`, `swrlx:`, `tbox:`, `abox:`, `rbox:`).
- **Related Tools:** `list_plugins`, `add_rule`, `update_rule`, `run_swrl_rules`, `run_sqwrl_query`.

#### `run_swrl_rules`
- **When to Use:** Use when an installed rule-engine plugin (such as SWRLTab / Drools) is available and you want to preview or apply SWRL rule inferences (including `swrlb:` and extended built-ins) over an isolated snapshot, or trial-run candidate `draft_rules` to inspect their pure inference delta.
- **Related Tools:** `list_plugins`, `list_swrl_builtins`, `list_rules`, `add_rule`, `update_rule`, `validate_rules`, `run_sqwrl_query`.

#### `run_sqwrl_query`
- **When to Use:** Use when an installed SQWRL-capable plugin (such as SWRLTab / Drools) is available and you want to execute named or ad-hoc SQWRL queries over an isolated snapshot.
- **Related Tools:** `list_plugins`, `list_swrl_builtins`, `run_swrl_rules`, `list_rules`, `sparql_query`.

#### `apply_changes`
- **When to Use:** Use when applying reviewed axiom additions/removals directly to the live ontology as one undoable transaction with optional post-apply verification and rollback.
- **Related Tools:** `preview_change_set`, `commit_change_set`, `undo_change`, `redo_change`.

#### `preview_change_set`
- **When to Use:** Use as the standard, safe editing workflow for any axiom addition, removal, or annotation change before committing.
- **Related Tools:** `commit_change_set`, `rebase_change_set`, `discard_change_set`, `get_model_revision`.

#### `export_ontology_template`
- **When to Use:** Use to deterministically emit a reusable ontology template (`ottr` or `robot`) from a structured pattern definition (`pattern`), convert between stOTTR and ROBOT template formats (`source` or `content`), optionally extract matching instance rows from the active ontology, and verify OWL round-trip fidelity before writing or returning the template. If the user did not specify a target format, ask which format(s) they prefer (via `ask_user_choice` when available, otherwise in chat) instead of exporting both formats by default.
- **Pattern Syntax:** Use `{{param}}` for parameter placeholders and `{{@role}}` for entity slot IRIs; each entry in `axioms` must specify `axiom_type` and its structured fields (e.g., `{axiom_type: "subclass_of", sub: "{{@entity}}", super: "..."}` or `{axiom_type: "equivalent_classes", classes: ["{{@entity}}", "..."]}`).
- **Related Tools:** `inspect_ontology_template`, `preview_ontology_template`, `summarize_ontology`, `get_entity_context`, `ask_user_choice`.

#### `inspect_ontology_template`
- **When to Use:** Use when inspecting, diagnosing, or verifying round-trip OWL fidelity of a ROBOT (`.tsv`/`.csv`) or stOTTR (`.stottr`/`.ottr`, with optional `libraries`) template before authoring.
- **Related Tools:** `export_ontology_template`, `preview_ontology_template`, `search_entities`.

#### `preview_ontology_template`
- **When to Use:** Use when instantiating or compiling a ROBOT or stOTTR template (file `source` or inline `content`, with optional `libraries`) into an atomic change set with entity reuse analysis, isolated preflight gating, and reasoner verification before live commit.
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
