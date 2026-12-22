---
title: "Explore & search"
parent: "Tools"
nav_order: 1
---

# Explore & search
{: .no_toc }

Read-only tools for getting your bearings in the currently loaded ontologies: list what is loaded, inspect the active ontology, summarize its signature and axioms, and find and resolve individual entities and the axioms that reference them.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `list_ontologies`

Lists every ontology currently loaded in the Protégé workspace — the active ontology, its imports closure, and any other loaded ontologies — and marks which one is active, which have **unsaved changes** (dirty), and where each is saved (its document). Reach for it first to see what is available, to confirm which ontology your edits will target, and to check what still needs saving before `save_ontology`.

*Read-only.*

**Arguments**

None.

**Returns**

- `count`: integer — number of loaded ontologies.
- `active`: string — the active ontology's label (its ontology IRI, or `(anonymous ontology)`).
- `dirty_count`: integer — number of loaded ontologies with unsaved changes.
- `ontologies`: array — one row per loaded ontology, each `{id, anonymous, active, dirty, axioms, logical_axioms, document}` where `id` is the ontology label (string), `anonymous`/`active`/`dirty` are booleans (`dirty` = unsaved changes), `axioms`/`logical_axioms` are the total and logical axiom counts, and `document` is the document IRI it was loaded from / saves to.
- `note`: string — a reminder that the active ontology is the target of edits and that `save_ontology` writes the active ontology (`all=true` saves every dirty one).

**Example**

```json
{}
```

## `get_active_ontology`

Reports the details of the active ontology: its IRI and version IRI, axiom counts, direct imports, and whether the plugin is currently write-protected. Use it to confirm the edit target and its read-only state before making changes.

*Read-only.*

**Arguments**

None.

**Returns**

- `ontology_iri`: string or null — the ontology IRI (null if anonymous).
- `version_iri`: string or null — the version IRI (null if none).
- `anonymous`: boolean — whether the ontology ID is anonymous.
- `axioms`: integer — total axiom count.
- `logical_axioms`: integer — logical axiom count.
- `direct_imports`: array of strings — the IRIs of the ontology's direct import declarations.
- `write_protection`: string — either `"read-only (plugin setting)"` or `"writable"`.

**Example**

```json
{}
```

## `summarize_ontology`

Produces a signature-and-axiom overview of the active ontology: counts of entities by type, ontology annotations, import declarations, axiom-type counts, and normalized structural quality metrics (`relational_density`, `documentation_coverage`, and `hierarchy_balance`). Set `include_imports=true` to summarize the whole imports closure instead of just the active ontology. Reach for it to size up an ontology's shape before diving into individual entities. Acts over the imports closure when `include_imports` is set.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_imports` | boolean | no | `false` | Also summarize the imports closure. |
| `include_patterns` | boolean | no | `false` | Extract recurring OWL 2 modeling patterns across `SubClassOf` and `EquivalentClasses` (`restriction_patterns`, `twin_patterns`, `relation_signatures`, and sibling coverage ratios). |
| `include_general_class_axioms` | boolean | no | `false` | Include general class axioms (GCIs) rendered in Manchester syntax (`general_class_axioms`, capped by `limit`). |
| `limit` | integer | no | `80` | Max axiom-type (and GCI) rows to return. |

**Returns**

- `scope`: string — `"imports_closure"` or `"active"`.
- `ontologies`: integer — number of ontologies covered by the scope.
- `axioms`: integer — total axioms in scope.
- `logical_axioms`: integer — logical axioms in scope.
- `ontology_annotations`: integer — count of ontology-level annotations.
- `import_declarations`: integer — count of import declarations.
- `signature_entities`: integer — number of distinct entities the scope's own axioms and ontology
  annotations reference. Loaded-but-out-of-scope imports never count, and neither do the implicit
  datatypes of plain literals (OWLAPI's cached signature reports both).
- `entity_types`: object — a map of entity-type name to count (sorted).
- `axiom_types`: object — a map of axiom-type name to count, capped at `limit` rows.
- `axiom_types_truncated`: integer — present only when the axiom-type map was capped; how many rows were omitted.
- `relational_density`: object — taxonomic vs non-taxonomic axiom breakdown: `{sub_class_of_axioms, named_taxonomic_sub_class_of_axioms, restriction_sub_class_of_axioms, non_taxonomic_logical_axioms, object_property_axioms, data_property_axioms, ratio, non_taxonomic_to_taxonomic_ratio}`.
- `documentation_coverage`: object — label/definition annotation coverage over owned entities: `{owned_entities, definable_entities, preferred_label_count, preferred_label_rate, definition_count, definition_rate}`.
- `hierarchy_balance`: object — asserted named class tree metrics (cycle-safe, zero-safe): `{class_count, root_class_count, leaf_class_count, max_depth, mean_depth, mean_branching_factor, max_branching_factor, isolated_class_count, isolated_class_ratio}`.
- `general_class_axioms_count`: integer — count of unique general class axioms (GCIs) across the selected scope.
- `general_class_axioms`: array — present when `include_general_class_axioms=true`; up to `limit` GCI entries (`{axiom_type, rendering, ontology}`).
- `general_class_axioms_truncated`: integer — present only when `general_class_axioms` was capped by `limit`; how many GCI rows were omitted.
- `modeling_patterns`: object — present when `include_patterns=true`; recurring `restriction_patterns[]` (with `covered_siblings`, `total_siblings`, `coverage_ratio`), graph-derived `twin_patterns[]` (`(ParentA, Property, ParentB)` patterns across `>= 2` subclasses), and `relation_signatures[]` (preserving anonymous complex domain/range class expressions, `inverse_property`, and `characteristics[]`).

**Example**

```json
{ "include_imports": true, "limit": 40 }
```

## `list_classes`

Lists the named classes in the active ontology's signature, each with its display rendering and IRI. Use it for a quick enumeration of the classes actually declared in the active ontology.

**Paginated (0.4.1).** Pass `offset` (0-based) alongside `limit` to page through a signature larger than one
page. The result carries `count` (the total), `offset`, `returned`, `items`, and — when more remain —
`next_offset`; pass a returned `next_offset` straight back as `offset` to page forward. The sort is
**totally ordered** (display, then IRI), so paging never drops or repeats a class across a page boundary.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `limit` | integer | no | `200` | Max classes to return in this page. |
| `offset` | integer | no | `0` | 0-based index of the first class to return (for paging). |

**Returns**

A totally-ordered (display, then IRI) page of the class list:

- `count`: integer — full number of classes found.
- `offset`: integer — the 0-based offset this page started at.
- `returned`: integer — number of classes in `items` for this page.
- `items`: array — each entry `{iri, display, type}`.
- `next_offset`: integer — present only when more classes remain; pass it back as `offset` to fetch the next page.

**Example**

```json
{ "limit": 100, "offset": 100 }
```

## `search_entities`

Searches entities by name or IRI fragment across the loaded ontologies. Filter by `type` (`class`, `object_property`, `data_property`, `annotation_property`, `individual`, `datatype`, or `all`). A plain fragment matches as a substring and `*` acts as a wildcard; an empty or wildcard-only `query` lists the active ontology's own signature (narrowed to `type`; loaded
imports are not listed). One asymmetry: a wildcard `type=datatype` query reads OWLAPI's per-type
accessor and so still lists the implicit datatypes of plain literals (e.g. `xsd:string`), which the
`type=all` listing derives from the document's own content and therefore omits. This is the general-purpose lookup when you know part of a name but not its exact rendering or IRI.

**Grounding- and synonym-aware.** Results are **ranked** across renderer text, IRI/local name, registered
CURIEs, preferred labels, and synonyms, and support multi-token AND queries (any word order), `*` wildcards,
and (with `include_definitions=true`) definitions, comments, and literal annotations. Runtime defaults include `rdfs:label`, SKOS preferred/alternative labels, and OBO
exact/related synonyms; a locally valid `entity_search` policy block can replace those properties and prioritize up to four
preferred and four fallback languages. Matching folds case, whitespace, and diacritics. Every hit explains
its source, matched value/property, language, normalization, score adjustments, collisions, and whether
review is required.

`best_match` is reserved for an exact IRI/renderer/local-name/preferred-label ground. A fallback or synonym
hit is returned separately as `reuse_candidate` and never changes `would_mint`; review it before minting.
If several IRIs share an exact preferred name, no winner is chosen, `mint_blocked_by_collision=true`, and
`would_mint=false`. Full-IRI, Manchester-expression, multi-word, blank, wildcard-only, and normalization-empty
queries are never mint candidates.

**Paginated (0.4.1).** Pass `offset` (0-based) alongside `limit` to page through a large result set. The
result carries `count` (the total), `offset`, `returned`, `items`, and — when more remain — `next_offset`;
pass a returned `next_offset` straight back as `offset` to page forward. The ranking (score, then display,
then IRI — a stable tiebreak) is a **total order**, so paging never drops or repeats a hit across a page
boundary. The grounding fields (`best_match` / `would_mint`) reflect the whole result set, not just the page.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `query` | string | no | — | Search text (use `*` as a wildcard; provide `query` or `queries`). |
| `queries` | string array | no | — | Batch list of up to 256 search queries (at least one of `query` or `queries`). |
| `type` | string | no | `all` | Entity type filter. |
| `include_definitions` | boolean | no | `false` | Include entity definition annotations in each hit. |
| `domain` | string | no | — | Property domain filter. Accepts an IRI, a registered CURIE such as `ex:Person`, or a name fragment. |
| `range` | string | no | — | Property range filter. Accepts an IRI, a registered CURIE such as `xsd:string`, or a name fragment. |
| `limit` | integer | no | `50` | Max results in this page. |
| `offset` | integer | no | `0` | 0-based index of the first match to return (for paging). |

**Returns**

A totally-ordered, **ranked** page (by `score`, then display, then IRI — a stable tiebreak) plus the grounding
fields and echoed query:

- `count`: integer — full number of matches.
- `offset`: integer — the 0-based offset this page started at.
- `returned`: integer — number of matches in `items` for this page.
- `items`: array — each entry includes `iri`, `display`, `type`, `score`, `match_type`, `match_source`,
  `matched_value`, nullable `matched_property`/`language`, `normalization`, `score_explanation`, `collision`,
  optional `collision_iris`, and `needs_review`.
- `next_offset`: integer — present only when more matches remain; pass it back as `offset` to fetch the next page.
- `would_mint`: boolean — true when a single-term query resolves to no existing entity.
- `best_match`: string or null — the IRI the query grounds to.
- `mint_blocked_by_collision`: boolean — true when distinct IRIs share an exact preferred name.
- `reuse_candidate`: object or null — the highest review-only approximate/synonym candidate.
- `collisions`: array — exact normalized-name collisions for the submitted query.
- `lexical_policy`: object — effective preferred/synonym property IRIs and language priorities.
- `lexical_match_count` / `lexical_candidates_truncated`: integers — present when more than 1,000 lexical
  candidates matched; report the total and how many were omitted before full rendering/ranking.
- `query`: string — the query as submitted.
- `type`: string — the effective type filter (`"all"` when none was given).
- `results`: array — per-query search result envelopes when `queries` batch mode is used.

**Example**

```json
{ "query": "neuron", "type": "class", "limit": 25, "offset": 0 }
```

## `get_entity`

Looks up an entity by IRI or display name and returns its type(s), IRI, and rendering. Because an IRI can be "punned" across several entity types (e.g. a class and an individual sharing an IRI), the result can hold more than one match. Use it to resolve a reference to concrete entities and see how it renders.

*Read-only.* Returns an error object if no entity matches.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Entity IRI or display name. |

**Returns**

- `query`: string — the reference as submitted.
- `count`: integer — number of matching entities.
- `matches`: array — each entry `{iri, display, type}`.
- `note`: string — present only when `count > 1`; states that the IRI is punned across several entity types.

If nothing matches, the tool returns an error object of the form `{ "error": "No entity found for '<ref>'." }`.

**Example**

```json
{ "entity": "Person" }
```

## `get_axioms_for_entity`

Returns the axioms that reference a given entity. By default it searches only the active ontology; set `include_imports=true` to also pull in axioms from the imports closure — useful for seeing an imported term's declared domain/range and class restrictions. Reach for it to understand how an entity is actually used.

**Paginated (0.4.1).** Pass `offset` (0-based) alongside `limit` to page through an entity's referencing
axioms rather than getting a single truncated blob. The `axioms` block carries `count` (the total),
`offset`, `returned`, `items`, and — when more remain — `next_offset`; pass a returned `next_offset` back as
`offset` to page forward. The sort is **totally ordered** (by rendering, then the axiom's own natural order),
so paging never drops or repeats an axiom across a page boundary.

*Read-only.* Acts over the imports closure when `include_imports` is set. Returns an error object if no entity matches.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Entity IRI or display name. |
| `include_imports` | boolean | no | `false` | Also search the imports closure. |
| `scope` | string (`active` \| `imports_closure` \| `loaded`) | no | `active` (or `imports_closure` if `include_imports=true`) | Ontology scope to search. `loaded` searches every ontology open in the workspace. |
| `include_ontology_source` | boolean | no | `false` | Tag each returned axiom with its source `ontology` label and include `by_ontology` counts. |
| `limit` | integer | no | `100` | Max axioms to return in this page. |
| `offset` | integer | no | `0` | 0-based index of the first axiom to return (for paging). |
| `include_logical_renderings` | boolean | no | `false` | Include deterministic Manchester, semi-formal English, and FOL renderings (plus `referenced_entities[]`) on each returned logical axiom. |
| `fol_style` | string | no | `quantified` | FOL rendering style when `include_logical_renderings=true`: `quantified` (default) or `definition_body` (free-variable body form). |

**Returns**

- `entity`: object — the resolved entity as `{iri, display, type}`.
- `include_imports`: boolean — the effective scope flag.
- `scope`: string (optional) — effective scope (`active`, `imports_closure`, or `loaded`) when `scope='loaded'` or `include_ontology_source=true`.
- `by_ontology`: object (optional) — ordered map of `{ontology_label: referencing_axiom_count}` when `scope='loaded'` or `include_ontology_source=true`.
- `axioms`: object — a totally-ordered (by rendering, then the axiom's natural order) page `{count, offset, returned, items, next_offset?}`, where each `items` entry is `{axiom_type, rendering}` (plus `ontology` when `include_ontology_source=true` and `logical_rendering`: `{manchester, semi_formal, fol, referenced_entities, ...}` when `include_logical_renderings=true`), `returned` is the page size, and `next_offset` (present only when more remain) is passed back as `offset` to fetch the next page.
- `logical_renderings`: array (only when `include_logical_renderings=true`) — the `logical_rendering` objects of this page's logical axioms, in page order, so it follows `offset`/`limit` (it is not a separate capped list).
- `is_primitive`: boolean (classes only, when `include_logical_renderings=true`).

If the entity cannot be resolved, the tool returns an error object of the form `{ "error": "No entity found for '<ref>'." }`.

**Example**

```json
{ "entity": "hasOwner", "include_imports": true, "limit": 50, "offset": 0 }
```

---

## `get_ui_context`

Read the current Protégé Desktop UI workspace and panel context, including active/open tabs, visible panels (`showing`, `view_mode` Asserted/Inferred, `pinned`, `synchronizing`), current entity/axiom/object selections, per-entity-type last selections, recent selection history, breadcrumb trail, active entity renderer, hidden annotation IRIs, and workspace/reasoner summary.

*Read-only (no ontology or GUI mutation; exposed to both Ontology Assistant and external MCP clients when connected to Protégé Desktop). Capability: `ontology:read`. Profiles: `read-only`, `authoring`, `full` (not `qc-only`).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `tab_id` | string | no | — | Optional Protégé workspace tab ID or label whose panels to inspect in `views`. When omitted, inspects the active tab (or `last_non_assistant_tab` when the Ontology Assistant tab is active). |
| `include_all_tabs` | boolean | no | `false` | When `true`, include each open tab's panel list under `open_tabs[].views`. |
| `history_limit` | integer | no | `10` | Maximum number of recent Protégé UI entity selections to return in `recent_selections` (`0`–`25`; `0` omits history entries). |

**Returns**

- `ui_available`: boolean — whether Protégé Desktop's `OWLWorkspace` is attached.
- `active_tab`: object or null — `{id, label, assistant_tab}`.
- `last_non_assistant_tab`: object or null — `{id, label}` of the most recently active non-assistant working tab.
- `inspected_tab_id`: string or null — ID of the tab whose panels are returned in `views`.
- `open_tabs`: array of objects — `{id, label, active, assistant_tab, view_count}` (plus `views` when `include_all_tabs=true`).
- `views`: array of objects — `{id, name, showing, view_mode, pinned, synchronizing}` for each panel in `inspected_tab_id`.
- `selected_entity`: object or null — `{iri, entity_type, label, rendered_name}`.
- `selected_axiom`: object or null — `{axiom_type, manchester, ontology_iri}`.
- `selected_object`: object or null — `{object_type, manchester}`.
- `last_selected_by_type`: object — nullable `{iri, entity_type, label, rendered_name}` entries for `class`, `object_property`, `data_property`, `annotation_property`, `individual`, and `datatype`.
- `recent_selections`: array of objects — most-recent-first `{iri, entity_type, label, rendered_name}` selection history.
- `breadcrumb_trail`: array of objects — `{label, iri, entity_type, relationship}` from Protégé's breadcrumb bar.
- `renderer`: object or null — `{renderer_name, display_mode}` describing how Protégé currently renders entity names.
- `hidden_annotation_iris`: array of strings — annotation property IRIs currently hidden in Protégé's UI.
- `workspace`: object — `{active_ontology_iri, active_ontology_dirty, loaded_ontology_count, dirty_ontology_iris, reasoner: {name, status, classified, in_progress}}`.
- `message`: string — status summary.

