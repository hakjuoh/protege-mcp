---
title: "Competency questions & test suites"
parent: "Tools"
nav_order: 8
---


# Competency questions & test suites
{: .no_toc }

Author and execute ontology requirements as persistent SPARQL and DL competency questions, audit full
TBox traceability coverage, scaffold project-confined ABox fixtures, and register positive
(`validation.test_suites`) and negative (`validation.conflict_suites`) regression suites in
`.protege-mcp/project.yaml`.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `list_competency_questions`

List every competency question found in the project's ROBOT-compatible SPARQL directory (`robot-sparql-dir`,
`*.rq` files), each tagged with its `convention` (and any optional provenance fields `source_doc`,
`stakeholder`, `related_entities`).
Reports `conventions_found` and any `skipped` entries that could not be parsed (malformed input is
isolated, never fatal). *Read-only.*

**Returns**

- `count`: integer, total CQs loaded.
- `conventions_found`: array of convention ids present.
- `competency_questions`: array of CQ objects (each with its `convention`).
- `skipped`: array of `{source, reason}` for entries that could not be loaded.

---

## `add_competency_question`

Add or update (by id) a **competency question** — a SPARQL query or reasoner-evaluated Manchester OWL
DL class expression plus an expected result that `run_competency_questions` later re-checks (a requirement
test for the ontology). CQs are stored as ROBOT-compatible `*.rq` files (`robot-sparql-dir`, requiring a
saved ontology directory) with structured header comments, and the tool echoes the file path written. Gated
by the write-consent preferences.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `query` | string | no | — | Executable SPARQL 1.1 query (`SELECT` or `ASK`) when `query_lang="sparql"`, or a Manchester OWL class expression when `query_lang="dl"` (optional when `status="draft"`). |
| `id` | string | no | `CQ-N` | Stable id within the store (auto-minted if omitted). |
| `text` | string | no | — | The natural-language competency question (recommended). |
| `type` | string | no | — | Optional category, e.g. `Scoping` \| `Validating`. |
| `suite` | string | no | — | Optional logical suite grouping (e.g. `core`, `release`). |
| `status` | string | no | `active` | Lifecycle status: `active` or `draft`. |
| `query_lang` | string | no | `sparql` | Query language: `sparql` (default) or `dl` (reasoner-evaluated Manchester OWL class expression). |
| `include_inferred` | boolean | no | true | Run over inferred triples (`sparql`), or use inferred reasoner evaluation (`dl`). |
| `expected` | string | no | `nonEmpty` | Pass condition: `nonEmpty` \| `empty` \| `count OP N` (`OP` ∈ `>=,<=,==,>,<`). |
| `tags` | array | no | — | Optional tags. |
| `source_doc` | string | no | — | Optional provenance pointer identifying the requirements document or specification section this CQ comes from. |
| `stakeholder` | string | no | — | Optional authoring stakeholder, domain expert, or working group responsible for the requirement. |
| `related_entities` | array | no | — | Optional list of entity IRIs/CURIEs/labels covered by this CQ (for impact and coverage traceability). |
| `convention` | string | no | `robot-sparql-dir` | Storage convention: `robot-sparql-dir`. |

**Returns**

- `added`: object, the stored CQ (`id`, `query`, `query_lang`, `expected`, `convention`, optional `source_doc`, `stakeholder`, `related_entities`, …).
- `convention`: string, the store written to.
- `target`: string, the file path (or "the active ontology (annotations)") written.

**Example**

```json
{ "text": "Does every measurement process have a participant?",
  "query": "SELECT ?p WHERE { ?p a :MeasurementProcess . FILTER NOT EXISTS { ?p :hasParticipant ?x } }",
  "expected": "empty", "type": "Validating" }
```

---

## `remove_competency_question`

Remove a competency question by id. Pass `convention` to disambiguate when the same id exists in more than
one store; otherwise the single store holding it is used. Gated by the write-consent preferences.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `id` | string | yes | — | The competency question id to remove. |
| `convention` | string | no | *(auto)* | Required only when the id exists in several stores. |

**Returns**

- `removed`: boolean.
- `id`: string, the id.
- `convention`: string, the store removed from.

---

## `run_competency_questions`

Re-run the competency-question suite against the active ontology — a **regression check** for curation
edits. Each `sparql` CQ runs over a shared point-in-time snapshot (asserted triples, plus the reasoner's
inferences for CQs with `include_inferred=true` when a classified reasoner is available), while each `dl`
CQ evaluates a Manchester OWL class expression against an active, consistent non-structural OWL reasoner
(failing closed with an `error` when no compatible reasoner is available or the ontology is inconsistent,
never falling back to asserted triples). Filter with `ids` or `convention`; `fail_on=any` makes the
overall `gate` fail if any CQ fails. Mandatory caveats (open-world `empty`, truncated results/inferences)
are surfaced, never silent.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `ids` | array | no | *(all)* | Only run these CQ ids. |
| `convention` | string | no | *(all detected)* | Only run CQs from this convention. |
| `suite` | string | no | — | Only run CQs matching this `suite`. |
| `status` | string | no | — | Filter by lifecycle `status` (`active` or `draft`). |
| `tags` | array | no | — | Only run CQs carrying all of these tags. |
| `include_drafts` | boolean | no | false | Include `draft` CQs when no explicit `status` filter is set. |
| `report_coverage` | boolean | no | false | Compute entity/axiom coverage summary across `related_entities`. |
| `limit` | integer | no | 1000 | Max rows per query. |
| `timeout_ms` | integer | no | 120000 | Per-query time budget. |
| `fail_on` | string | no | `none` | Gate policy: `none` \| `any`. |
| `graph_mode` | string | no | `auto` | Execution mode: `auto` \| `asserted` \| `entailed` \| `both`. |
| `obfuscate` | boolean | no | false | Strip private ABox/instance values while preserving CQ IDs, texts, counts, and verdicts. |

**Returns**

- `total` / `passed` / `failed`: integers.
- `gate`: string, `"pass"` or `"fail"` (honours `fail_on`).
- `questions`: array, per-CQ `{id, text?, query_lang, expected, convention, pass, actual_summary, ms, caveats?, source_doc?, stakeholder?, related_entities?}` (or
  `error` when the query could not run).
- `skipped`: array of `{source, reason}` for CQ entries that could not be loaded.
- `coverage`: present when `report_coverage=true`; summary of covered vs uncovered entities.

**Example**

```json
{ "fail_on": "any" }
```

---

## `analyze_cq_coverage`

Compute a bounded traceability matrix and logical TBox/RBox axiom coverage audit across the owned TBox signature (classes, object properties, and data properties) and owned logical TBox/RBox axioms versus competency questions, SHACL shapes, positive test suites, and negative conflict suites.

*Read-only. Capability: `ontology:read` + `filesystem:project:read` (SHACL files and suites are read
project-confined). Profiles: `qc-only`, `read-only`, `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_imports` | boolean | no | `false` | Include imported ontologies when collecting owned TBox entities. |
| `entity_type` | string | no | `"all"` | Filter matrix rows: `all`, `class`, `object_property`, or `data_property`. |
| `only_uncovered` | boolean | no | `false` | When true, return only uncovered entities in `entity_matrix`. |
| `shacl_paths` | array | no | policy SHACL | Optional project-confined SHACL file paths to scan. |
| `policy_path` | string | no | discovered policy | Optional project policy path for locating SHACL shapes and suites. |
| `limit` | integer | no | `100` | Maximum `entity_matrix` rows per page (1–500). |
| `offset` | integer | no | `0` | Zero-based pagination offset for `entity_matrix`. |

**Returns**

- `summary`: aggregate counts and coverage ratios for both entity signature (`total_classes`, `covered_classes`, `class_coverage_ratio`, `property_coverage_ratio`, `total_cqs`, `draft_cq_count`, `shacl_files_scanned`, `test_suites_scanned`, `conflict_suites_scanned`, `orphaned_related_entity_count`) and owned logical TBox/RBox axioms (`total_tbox_axioms`, `covered_tbox_axioms`, `tbox_axiom_coverage_ratio`, `defined_class_axioms_total`/`covered`, `negative_constraint_axioms_total`/`covered`, `schema_axioms_total`/`covered`).
- `axiom_coverage`: `{by_axiom_type: [{axiom_type, total, covered, coverage_ratio}], untested_defined_classes: [{axiom_type, manchester, entities}], untested_negative_constraints: [{axiom_type, manchester, entities}]}` (with `*_truncated` flags when bounded). Defined classes (`EquivalentClasses`) require a positive test suite or active CQ; negative constraints (`DisjointClasses`, `DisjointUnion`, `Functional*`, `InverseFunctional`, `Asymmetric`, `Irreflexive`, `Disjoint*Properties`, `HasKey`, and upper-bound/negation restrictions) require a negative conflict suite or SHACL shape.
- `entity_matrix`: paginated array of `{iri, entity_type, label?, covered, covered_by_cqs, covered_by_shacl, covered_by_test_suites, covered_by_conflict_suites}`.
- `total_matching_entities`, `offset`, `limit`, `truncated`: pagination metadata.
- `uncovered_classes`, `uncovered_properties`: bounded entity reference lists for uncovered TBox terms.
- `draft_cqs`: bounded list of draft or query-less competency questions (`{id, status, text?}`).
- `orphaned_related_entities`: bounded list of unresolved `related_entities` (`{cq_id, reference}`).
- `review_required`: boolean (`true` when any uncovered terms, untested defined classes, untested negative constraints, draft CQs, or orphaned references exist).

---

## `scaffold_abox_fixture`

Scaffold a project-confined ABox fixture ontology from typed individual specifications, validating TBox term references, optionally enforcing `owl:AllDifferent` (non-UNA), running isolated reasoner and SHACL checks, and atomically writing a round-trip verified RDF/OWL file when `dry_run=false` and `confirm=true`.

*Dry-run by default (`dry_run=true`); a write requires `dry_run=false`, `confirm=true`, and the
server write-confirmation gate, and is refused in read-only mode. Capability: `ontology:read` +
`filesystem:project:read` + `filesystem:project:write`. Profiles: `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `individuals` | array | yes | — | List of `{id, types?, label?, annotations?, object_properties?, data_properties?}`. |
| `extra_assertions` | array | no | `[]` | Negative property assertions, `same_individual`, or `different_individuals`. |
| `ontology_iri` | string | no | derived | Optional ontology IRI for the generated ABox fixture. |
| `imports_active` | boolean | no | `true` | Add `owl:imports` pointing to the active ontology IRI. |
| `all_different` | boolean | no | `true` | Add `owl:AllDifferent` across all scaffolded individuals. |
| `allow_undeclared` | boolean | no | `false` | Allow referencing TBox classes/properties not declared in the active closure. |
| `format` | string | no | `"turtle"` | `turtle`, `rdf_xml`, `owl_xml`, `manchester`, or `functional`. |
| `shacl_paths` | array | no | policy SHACL | Optional project-confined SHACL files to evaluate against the fixture. |
| `output` | string | conditional | — | Project-confined output path (required when `dry_run=false`). |
| `dry_run` | boolean | no | `true` | Preview serialization and isolated checks without writing to disk. |
| `overwrite` | boolean | no | `false` | Allow overwriting an existing file. |
| `confirm` | boolean | conditional | `false` | Must be `true` when `dry_run=false`. |
| `policy_path` | string | no | discovered policy | Optional project policy path for confinement. |
| `timeout_ms` | integer | no | `30000` | Isolated check budget in milliseconds. |

**Returns**

- `ontology_iri`, `format`, `individual_count`, `axiom_count`, `all_different_applied`, `unresolved_references`, `serialized_preview`, `preview_truncated`, `round_trip_class`, `sha256`, `bytes`, `checks`, `written`, `output_path`, `review_required`.

---

## `add_test_suite`

Register a positive `validation.test_suites` entry in `.protege-mcp/project.yaml`, validating the patched policy against schema rules, optionally running an isolated HermiT/SHACL/CQ dry-run check, and atomically updating `project.yaml` when `dry_run=false` and `confirm=true`.

*Dry-run by default (`dry_run=true`); a write requires `dry_run=false`, `confirm=true`, and the
server write-confirmation gate. Capability: `ontology:admin` + `filesystem:project:read` +
`filesystem:project:write`. Profiles: `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `id` | string | yes | — | Unique test suite id (`^[A-Za-z0-9._-]+$`). |
| `data_paths` | array | yes | — | Project-relative ABox fixture paths. |
| `domain`, `description`, `shacl_paths`, `cq_convention`, `cq_path`, `tier`, `graph_mode`, `private_data` | — | no | — | Standard `validation.test_suites` fields. |
| `overwrite` | boolean | no | `false` | Replace an existing suite with the same `id`. |
| `verify` | boolean | no | `true` | Run an isolated dry-run verification before saving. |
| `require_passing` | boolean | no | `true` | Refuse writing if `verify=true` and verification fails. |
| `dry_run` | boolean | no | `true` | Validate and verify without writing `project.yaml`. |
| `confirm` | boolean | conditional | `false` | Must be `true` when `dry_run=false`. |
| `policy_path` | string | no | discovered policy | Optional explicit project policy path. |
| `timeout_ms` | integer | no | `30000` | Isolated verification budget in milliseconds. |

**Returns**

- `suite_id`, `suite_kind`, `policy_path`, `policy_valid`, `policy_digest`, `written`, `dry_run`, `verified`, `verification_passed`, `verification_verdict`, `verification_details`, `review_required`.

---

## `add_conflict_suite`

Register a negative `validation.conflict_suites` entry in `.protege-mcp/project.yaml`, validating the patched policy, optionally verifying that the invalid fixture triggers the expected reasoner inconsistency or SHACL violation, and atomically updating `project.yaml` when `dry_run=false` and `confirm=true`.

*Dry-run by default (`dry_run=true`); a write requires `dry_run=false`, `confirm=true`, and the
server write-confirmation gate. Capability: `ontology:admin` + `filesystem:project:read` +
`filesystem:project:write`. Profiles: `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `id` | string | yes | — | Unique conflict suite id (`^[A-Za-z0-9._-]+$`). |
| `path` | string | yes | — | Project-relative path to the negative ABox fixture. |
| `expected_failure` | string | yes | — | `inconsistent`, `shacl_violation`, or `either`. |
| `description`, `shacl_paths`, `tier`, `private_data` | — | no | — | Standard `validation.conflict_suites` fields. |
| `overwrite`, `verify`, `require_passing`, `dry_run`, `confirm`, `policy_path`, `timeout_ms` | — | no | — | Same dry-run, verification, and write-gate controls as `add_test_suite`. |

**Returns**

- `suite_id`, `suite_kind`, `policy_path`, `policy_valid`, `policy_digest`, `written`, `dry_run`, `verified`, `verification_passed`, `verification_verdict`, `verification_details`, `review_required`.
