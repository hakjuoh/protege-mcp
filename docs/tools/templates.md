---
title: "Ontology templates"
parent: "Tools"
nav_order: 9
---


# Ontology templates
{: .no_toc }

Export, convert, inspect, verify, and preview ontology templates bidirectionally across pluggable formats: **OTTR** (`.stottr`/`.ottr` and tabular instances), **ROBOT Templates** (`.tsv`/`.csv`), and canonical **Pattern IR** (`.yaml`/`.json`).

All three template tools (`export_ontology_template`, `inspect_ontology_template`, `preview_ontology_template`) are exposed identically across both the live Protégé MCP server and the headless `stdio` server.

The **OTTR** codec expands [stOTTR](https://spec.ottr.xyz/stOTTR/0.1/) text (and two-header tabular instances) with [Lutra](https://gitlab.com/ottr/lutra/lutra)-conformant semantics, including bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF standard templates (`o-rdf:*`, `o-rdfs:*`, `o-owl-dec:*`, `rstr:*`, `ax:*`), external `libraries[]`, `@@` template annotations, `@base` relative IRI resolution, and bare signature verification. Expanded RDF is parsed through the OWL API's W3C RDF-to-OWL mapping using read-only vocabulary declarations from the target ontology (so imported object/data properties resolve cleanly without re-declaring them), then converted into normalized OWL 2 change operations. Expansion results are verified against Lutra on a differential test corpus (`conformance/ottr-lutra`).

**Supported OTTR features.** Template definitions, bare signatures, `@@` template annotations, instances (definitions may share a file with instances or be loaded via `libraries[]`), nested template calls, optional (`?`), non-blank (`!`) and default (`= value`) parameters, `none`/`ottr:none`, labelled and anonymous blank nodes (fresh per expansion), list terms (expanded to RDF collections), the `cross`, `zipMin` and `zipMax` expansion modes with `++` list expanders, `@base` relative IRI resolution, typed literals with lexical validation, long strings, and static type checking against the standard OTTR type hierarchy. Common OTTR error codes: `malformed_stottr_syntax`, `unresolved_prefix`, `unresolved_ottr_template`, `unknown_ottr_template`, `unknown_ottr_type`, `ottr_type_mismatch`, `ottr_nonblank_mismatch`, `invalid_ottr_arity`, `invalid_literal_lexical`, `unbound_ottr_variable`, `ottr_expansion_limit_exceeded`.

The **ROBOT** codec supports the deterministic bidirectional subset (`COMPILER_VERSION=0.9.0`): `ID`, `LABEL`, `TYPE`, `CLASS_TYPE`, `SC`, `C`, `EC`, `DC`, `A`, `AT`, `AL`, `AI`, `>A`, `>AT`, `>AL`, `>AI`, `P`, `PD`, `SP`, `EP`, `DP`, `IP`, `DOMAIN`, `RANGE`, `CHARACTERISTIC`, `I`, `TI`, `T`, `SI`, `DI`, `AP`, `IGNORE`, and `SPLIT`. Features requiring non-deterministic label-based lookup (such as `PROPERTY_TYPE`) fail closed with source-located diagnostics.

The **Pattern IR** codec (`pattern_ir`) is the canonical, format-agnostic intermediate representation (`schema_version: 1`) used for LLM pattern synthesis, cross-format conversion (`ROBOT <-> Pattern IR <-> OTTR`), ontology instance extraction, and direct parameterized instantiation (`preview_ontology_template` with `pattern` + `bindings`).

Change sets created via `preview_ontology_template` are managed by `ChangeSetStore` under `KIND_TEMPLATE`, preflighted through isolated reasoner and validation gates, include entity reuse and lexical similarity analysis (`reused_entities`, `minted_entities`, `existing_similar_entities`, `review_required`), and commit atomically into Protégé's undo stack via `commit_change_set`.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `export_ontology_template`

Deterministically emit an ontology template in a requested format (`ottr`, `robot`, or `pattern_ir`) from a canonical Pattern IR (`pattern`), or convert an existing template (`source` or `content`) between formats. Optionally extracts matching instance rows from the active ontology (`extract_instances_from`) and verifies OWL round-trip fidelity (`verify_against_ontology`).

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `format` | string | conditional | — | Single target format codec ID (`"ottr"`, `"robot"`, or `"pattern_ir"`). Provide either `format` or `targets` (not both). If a user has not specified a format, ask which format(s) they want before exporting. |
| `targets` | array | conditional | — | Batch list of target formats (`[{format, output?, instances_output?, options?}]`, up to 8) exported in one call with shared instance extraction; use only when multiple formats are explicitly requested. |
| `pattern` | object | conditional | — | Inline canonical Pattern IR bundle (`id`, `prefixes`, `parameters`, `entities`, `axioms`, `disjoint_groups`, `instances`). Use `{{param}}` for parameter placeholders and `{{@role}}` for entity slot IRIs; each axiom object requires `axiom_type` (e.g. `subclass_of` with `sub`/`super`, `equivalent_classes` with `classes`). Provide exactly one of `pattern`, `source`, or `content`. |
| `source` | string | conditional | — | Project-confined path to an existing template file to convert. |
| `content` | string | conditional | — | Inline template text to convert. |
| `from_format` | string | no | `"auto"` | Source format hint when converting `source` or `content`. |
| `libraries` | array | no | `[]` | Optional external template libraries (project-confined file paths or `{name, content}` inline objects). |
| `extract_instances_from` | object | no | — | Extract matching binding rows from the active ontology (`{entities?, root_class?, include_imports?}`) using structural OWL matching across `SubClassOf`, `EquivalentClasses`, `DisjointClasses`, nested class expressions, and annotations. |
| `options` | object | no | `{}` | Format-specific emitter options (`ottr_library_mode`: `"standard_library"` \| `"self_contained"`, `split_instances`: boolean, `instance_format`: `"stottr"` \| `"tabular"`, `delimiter`: `"tsv"` \| `"csv"`, `serialization`: `"yaml"` \| `"json"`). |
| `verify_against_ontology` | boolean | no | auto | Re-compile the emitted template and diff resulting OWL axioms against the active ontology. Defaults to `true` when `extract_instances_from` is supplied. |
| `output` | string | no | — | Optional project-confined file path to write the emitted template (requires `project:write`; creates missing subdirectories under project root; refuses to overwrite unless `overwrite=true`). |
| `instances_output` | string | no | — | Optional project-confined file path to write split instance data (`split_instances=true`). |
| `overwrite` | boolean | no | `false` | When `true`, atomically replaces existing project-confined destination files instead of failing with `output_exists`. In batch `targets[]` mode, all destinations are pre-validated before any file is written so `output_exists` guarantees `effects_prevented=true`. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |

**Returns**

- `exported`, `format`, `template_digest`, `instances_digest`: Export status, target codec ID (`"multi"` for batch `targets[]`), and SHA-256 digests of emitted template and split instances.
- `exported_count`, `failed_count`: Present in batch `targets[]` mode; counts succeeded and failed target formats (when at least one target succeeds and another is rejected for format capability limits, top-level `exported` is `true` with `review_required: true`).
- `template_text`, `instances_text`: Emitted template text and optional split instance text (OTTR `.stottr`/TSV, ROBOT TSV/CSV, or Pattern IR YAML/JSON).
- `written_paths`: Project-confined output paths written when `output` or `instances_output` are provided.
- `capabilities`: Target codec capability flags.
- `extraction_summary`: Summary of candidate/matched/unmatched/partial ontology entities and `coverage_ratio` when `extract_instances_from` is supplied.
- `verification`: Round-trip OWL fidelity report (`verified_entities`, `matched_axioms`, `missing_in_template_count`, `extra_in_template_count`, `missing_in_template`, `extra_in_template`, `build_errors`, `fidelity_ratio`, `single_entity_verified`, `unverified_sibling_count`, `unverified_siblings`, `review_required`) when `verify_against_ontology` is enabled.
- `unsupported_features`: Features not representable in the target format.
- `diagnostics`, `diagnostics_truncated`, `review_required`: Bounded list of source-located warnings/errors and review flag.
- `results`: Per-target export result objects when batch `targets[]` is supplied.

---

## `inspect_ontology_template`

Inspect, parse, diagnose, extract a canonical Pattern IR from, and optionally verify round-trip OWL fidelity of a ROBOT, OTTR (`.stottr`/`.ottr` or tabular with `libraries`), or Pattern IR template.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | conditional | — | Project-confined path to a template file. Provide exactly one of `source`, `content`, or `pattern`. |
| `content` | string | conditional | — | Inline template text (no `project.yaml` required). |
| `pattern` | object | conditional | — | Inline canonical Pattern IR object. |
| `format` | string | no | `"auto"` | Format codec ID: `"auto"`, `"robot"`, `"ottr"`, or `"pattern_ir"`. |
| `libraries` | array | no | `[]` | Optional external template libraries (project-confined file paths or `{name, content}` inline objects). |
| `verify_against_ontology` | boolean | no | `false` | Compile the template and diff resulting OWL axioms against the active ontology. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |

**Returns**

- `source`, `format`, `template_digest`, `library_digests`: Source identity, resolved codec ID, SHA-256 content digest, and library digests.
- `valid`: Whether the template parsed without syntax or directive errors.
- `row_count`, `column_count`, `columns`: Tabular dimension metrics and parsed column directives (populated for ROBOT TSV/CSV and tabular OTTR; empty for textual stOTTR and Pattern IR).
- `templates`: Parsed template/pattern signatures (`name`, `iri`, `kind`, `description`, `parameter_count`, `parameters` with `name`/`type`/`required`/`optional`/`non_blank`/`multi_valued`/`default`, and `instance_count`) for OTTR and Pattern IR templates.
- `entity_count`, `axiom_count`, `axiom_type_counts`: Generated entity and axiom counts by type.
- `prefix_map`: Effective prefixes used for CURIE resolution.
- `capabilities`: Codec capability flags.
- `verification`: Optional round-trip OWL fidelity report when `verify_against_ontology=true`.
- `diagnostics`, `diagnostics_truncated`: Bounded list of warnings and errors (capped at 1,000 entries and 4,096 chars per text field).

---

## `preview_ontology_template`

Compile and preflight a ROBOT, OTTR, or Pattern IR template (file `source`, inline `content`, or structured `pattern` + `bindings`, with optional `libraries`) through isolated reasoner and validation gates, caching a reviewable `KIND_TEMPLATE` change set.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | conditional | — | Project-confined path to a template file. Provide exactly one of `source`, `content`, or `pattern`. |
| `content` | string | conditional | — | Inline template text (no `project.yaml` required). |
| `pattern` | object | conditional | — | Inline canonical Pattern IR object. |
| `bindings` | object | no | `{}` | Single-instance parameter bindings (`{"param": "value"}`) when instantiating a parameterized Pattern IR or a definition-only OTTR template. |
| `format` | string | no | `"auto"` | Format codec ID: `"auto"`, `"robot"`, `"ottr"`, or `"pattern_ir"`. |
| `libraries` | array | no | `[]` | Optional external template libraries (project-confined file paths or `{name, content}` inline objects). |
| `ontology` | string | no | active | Optional target loaded ontology IRI or label. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an authorized project policy. |
| `strict` | boolean | no | `false` | When true, rejects undeclared entity references during change-set planning. |
| `include_impact` | string | no | `"asserted"` | `"asserted"` or `"none"`. |
| `lock_mode` | string | no | `"ignore"` | `"ignore"`, `"verify"`, or `"required"`. |
| `gates` | array of strings | no | configured | Optional preflight gate stages to execute. |
| `timeout_ms` | integer | no | default | Preflight execution timeout in milliseconds. |
| `ttl_seconds` | integer | no | `900` | Change set cache TTL in seconds. |

**Returns**

- `change_set_id`, `base_revision`, `normalized_changes`, `include_impact`, `summary`,
  `preflight`, `committable_reasons`, `expires_at`, `committable`,
  `requires_inconsistency_confirmation`, and the snapshot/policy fields:
  the standard change-set preview envelope. When `include_impact` is `asserted`, `operations` is
  included as well; template provenance is carried in `source`, `format`, `template_digest`,
  `library_digests`, `compiler_version`, `diagnostics`, and `diagnostics_truncated`, alongside
  entity grounding fields `reused_entities`, `minted_entities`, `existing_similar_entities`, and
  `review_required`.

---

## ROBOT profile reference

### Header and file format

- **Encoding**: Strictly valid UTF-8 (`CodingErrorAction.REPORT`). A single leading UTF-8 BOM (`\uFEFF`) is stripped after computing `template_digest` over the raw bytes.
- **Dialect**: `.tsv`/`.tab` files are parsed as tab-delimited; `.csv` files are parsed as comma-delimited; other extensions auto-detect from the first line.
- **Two-row header**: Row 1 contains human-readable column names; Row 2 contains ROBOT directives. Comment lines starting with `#` (such as `# prefix ex: <http://example.org/>`) may appear before or between rows without shifting logical headers.
- **Value expansion & splitting**: `%` in a directive expression (e.g., `SC %`, `LABEL Prefix: %`, `P ex:partOf some %`) is replaced with each cell value. Add `SPLIT=<delim>` (escaping pipe as `\|` or tab as `\t`, e.g. `SPLIT=\|`) to split multi-valued cells.

### Supported directives

| Directive | Target kind | Meaning |
| --- | --- | --- |
| `ID` | Any | Entity identifier (required column; rows with blank ID and non-`IGNORE` data emit `missing_id_value`) |
| `TYPE` | Any | Entity kind (`class`, `individual`, `object_property`, `data_property`, `annotation_property`, `datatype`, or a class IRI) |
| `CLASS_TYPE` | Class | Axiom aggregation mode (`subclass`, `equivalent`, or `disjoint`) |
| `LABEL[@lang]` | Any | `rdfs:label` annotation assertion (optional `@lang` tag) |
| `A <prop>[@lang\|^^dt]`, `AT <prop>^^<dt>`, `AL <prop>@<lang>`, `AI <prop>` | Any | Annotation assertion (literal, typed, language-tagged, or IRI value) |
| `>A <prop>[@lang\|^^dt]`, `>AT <prop>^^<dt>`, `>AL <prop>@<lang>`, `>AI <prop>` | Preceding axiom | Axiom annotation attached to the immediately preceding non-annotation column's axiom |
| `SC [expr]`, `C [expr]`, `EC [expr]`, `DC [expr]` | Class | `SubClassOf`, class expression, `EquivalentClasses`, `DisjointClasses` |
| `P <prop> [some\|only\|min N\|max N\|exactly N\|value\|Self]` | Class / Individual | Object property restriction on classes or object property assertion on individuals |
| `PD <prop>[^^dt]` | Class / Individual | Data property restriction (`value`) on classes or data property assertion on individuals |
| `SP [expr]`, `EP [expr]`, `DP [expr]`, `IP [expr]` | Property | `SubPropertyOf`, `EquivalentProperties`, `DisjointProperties`, `InverseObjectProperties` |
| `DOMAIN [expr]`, `RANGE [expr]` | Property | Object or data property domain and range axioms |
| `CHARACTERISTIC` | Property | Property characteristics (`functional`, `inverse functional`, `transitive`, `symmetric`, `asymmetric`, `reflexive`, `irreflexive`) |
| `I <prop>`, `TI [expr]`, `T [expr]`, `SI`, `DI` | Individual | Property assertion, class assertion (`rdf:type`), `SameIndividual`, `DifferentIndividuals` |
| `AP` | Any | Annotation pair (`<property> <value>` literal, `@lang`, `^^dt`, `<iri>`, or CURIE; supports `SPLIT=`) |
| `IGNORE` | Any | Ignored column |

### Prefix precedence and diagnostics

- **Prefix precedence** (lowest to highest): built-in standard prefixes (`rdf`, `rdfs`, `owl`, `xsd`, `skos`, `obo`, `oboInOwl`, `dc`, `dcterms`) < active ontology prefixes < project policy `prefixes` < inline `# prefix` / `@prefix` declarations.
- **Common error codes**: `invalid_encoding`, `missing_id_column`, `missing_id_value`, `unresolved_prefix`, `unresolved_datatype`, `invalid_language_syntax`, `invalid_literal_syntax`, `conflicting_entity_type`, `incompatible_directive`, `unsupported_directive`, `unsupported_property_expression`, `unsupported_individual_restriction`.

---

## Bidirectional pattern extraction & authoring workflow

1. **Gather structural evidence** with `get_ontology_context`, `summarize_ontology(include_patterns=true)`, and `get_entity_context(entities=[...], include_logical_renderings=true)`.
2. **Synthesize Pattern IR & export** deterministically to OTTR, ROBOT, or Pattern IR with round-trip verification:
   ```json
   {
     "tool": "export_ontology_template",
     "arguments": {
       "format": "ottr",
       "pattern": { "id": "ex:DevicePattern", "parameters": [...], "entities": [...], "axioms": [...] },
       "extract_instances_from": { "root_class": "ex:Device" },
       "verify_against_ontology": true
     }
   }
   ```
3. **Reuse the template to author new axioms** via `preview_ontology_template` (pass external definitions in `libraries` if needed), inspect `reused_entities`, `minted_entities`, and `existing_similar_entities`, then commit atomically with `commit_change_set`.
   - If a file-backed template or library changes after preview, `commit_change_set` and `rebase_change_set` fail closed with `template_source_conflict`.
   - If only the ontology advances, call `rebase_change_set` to recompile against the refreshed baseline.
   - Undo the entire template batch in a single step via `undo_change`.

---

## Deterministic Tabular Boundary & External ABox ETL Hand-Off

Protégé MCP's built-in template compiler targets **deterministic TBox ontology modules and bounded instance fixtures** (capped at `10,000` compiled change operations per template) where full change-set diff preview, isolated reasoner gates, and Protégé single-step Undo are desirable.

### Additional Static Diagnostics
- **`unsupported_directive`**: Emitted for ROBOT directives requiring non-deterministic lookup outside the built-in subset (such as `PROPERTY_TYPE`).
- **`duplicate_directive_column`**: Emitted when multiple `TYPE` or `CLASS_TYPE` columns appear in one ROBOT header.
- **`duplicate_ottr_parameter`** / **`unused_ottr_parameter`** / **`missing_tabular_ottr_template`**: Catch duplicate parameter names (error), unreferenced template parameters (warning), or blank template IRIs in tabular OTTR.
- **`unused_template_column`**: Warning when a non-`IGNORE` ROBOT data column has blank cells across every row.
- **`single_entity_pattern`** / **`no_matched_entities`**: Warning emitted on `export_ontology_template` (with `review_required: true`) when extraction or round-trip verification matches only 1 entity (accompanied by `single_entity_verified: true` and any `unverified_siblings` sharing its asserted parents) or 0 entities.
- **`abox_etl_recommended`**: Warning emitted when a template carries bulk instance assertions (`>= 200` ABox axioms, or `>= 50` individuals dominating TBox axioms), advising an external ETL pipeline before ontology import.
