---
title: "Ontology templates"
parent: "Tools"
nav_order: 12
---

# Ontology templates
{: .no_toc }

Inspect, compile, and preview tabular [ROBOT Templates](https://robot.obolibrary.org/template) (TSV/CSV) and a deterministic, fail-closed OTTR 1.0 subset (stOTTR / tabular instances).

The OTTR profile supports the normalized `ottr:SubClassOf`, `ottr:Type`, and `ottr:Triple` primitives plus simple inline definitions whose bodies contain those primitive calls. Unsupported OTTR features, predicates, optional arguments, and custom template calls are diagnostics; they are never silently approximated or discarded.

The ROBOT profile supports the deterministic subset implemented by this service: `ID`, `LABEL`, `TYPE`, `SC`, `C`, `EC`, `DC`, `A`, `AT`, `AL`, `AI`, `P`, `PD`, `SP`, `EP`, `DP`, `I`, `TI`, and `SPLIT`. ROBOT features that require external label lookup or axiom-annotation/property-characteristic expansion (for example `AP`, `>A`, `DOMAIN`, `RANGE`, `CHARACTERISTIC`, `PROPERTY_TYPE`, `IP`, `SI`, and `DI`) fail with source-located diagnostics until explicitly supported.

Templates translate tabular records into normalized ontology change operations (`add`, `declaration`, `subclass_of`, `annotation_assertion`, `equivalent_classes`, `disjoint_classes`, `object_property_assertion`, `data_property_assertion`, `sub_property_of`, `class_assertion`, etc.).

Change sets created via `preview_ontology_template` are managed by `ChangeSetStore` under `KIND_TEMPLATE`, preflighted through isolated reasoner and validation gates, and committed atomically into Protégé's undo stack via `commit_change_set`.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `inspect_ontology_template`

Inspect and parse a tabular ROBOT or OTTR template file against project prefixes and policy rules.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | yes | — | Path to the template source file (ROBOT TSV/CSV or OTTR stOTTR). |
| `format` | string | no | `"auto"` | Template format profile: `"auto"`, `"robot"`/`"robot-1.9"`, or `"ottr"`/`"ottr-1.0"`. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |

**Returns**

- `source`, `format`, `template_digest`: Source identity and content digest.
- `valid`: Whether the template parsed without syntax or directive errors.
- `row_count`, `column_count`: Dimension metrics of the template.
- `columns`: List of columns with header names and parsed directives.
- `entity_count`: Number of distinct entities referenced or declared.
- `prefix_map`: Effective prefixes used for CURIE resolution.
- `diagnostics`: List of source-located warnings and error findings (bounded at 1,000 entries and 4,096 chars per text field).
- `diagnostics_truncated`: Boolean indicating whether diagnostics were capped or text fields were truncated.

---

## `compile_ontology_template`

Deterministically compile a ROBOT or OTTR template file into normalized change operations.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | yes | — | Path to the template source file. |
| `format` | string | no | `"auto"` | Template format profile: `"auto"`, `"robot"`/`"robot-1.9"`, or `"ottr"`/`"ottr-1.0"`. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |
| `output` | string | no | — | Optional path to write compiled change operations artifact. |
| `dry_run` | boolean | no | `true` | When true, returns compiled operations without writing an output artifact. |
| `limit` | integer | no | `10000` | Maximum number of compiled change operations to return. |

**Returns**

- `source`, `format`, `template_digest`, `compiled`, `compiler_version`: Compilation metadata.
- `row_count`, `entity_count`, `axiom_count`: Dimension metrics.
- `operations`: List of normalized change operations.
- `axiom_type_counts`: Breakdown of generated axiom types.
- `artifact_path`: Path of written artifact when `output` is specified and `dry_run` is false.
- `diagnostics`: List of compilation diagnostics (bounded at 1,000 entries and 4,096 chars per text field).
- `diagnostics_truncated`: Boolean indicating whether diagnostics were capped or text fields were truncated.

---

## `preview_ontology_template`

Compile and preflight a tabular template through isolated reasoner and validation gates, caching a reviewable change set.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | yes | — | Path to the template source file. |
| `format` | string | no | `"auto"` | Template format profile: `"auto"`, `"robot"`/`"robot-1.9"`, or `"ottr"`/`"ottr-1.0"`. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |
| `strict` | boolean | no | `false` | When true, rejects undeclared entity references during change-set planning. |
| `include_impact` | string | no | `"asserted"` | `"asserted"` or `"none"`. |
| `lock_mode` | string | no | `"ignore"` | `"ignore"`, `"verify"`, or `"required"`. |
| `gates` | array of strings | no | configured | Optional preflight gate stages to execute. |
| `timeout_ms` | integer | no | default | Preflight execution timeout in milliseconds. |
| `ttl_seconds` | integer | no | `900` | Change set cache TTL in seconds. |

**Returns**

- `change_set_id`, `base_revision`, `normalized_changes`, `include_impact`, `summary`,
  `preflight`, `committable_reasons`, `expires_at`, `committable`, and the snapshot/policy fields:
  the standard change-set preview envelope. When `include_impact` is `asserted`, `operations` is
  included as well; template provenance is carried in `source`, `format`, `template_digest`, and
  `diagnostics`.
