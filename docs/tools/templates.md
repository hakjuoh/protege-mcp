---
title: "Ontology templates"
parent: "Tools"
nav_order: 16
---

# Ontology templates
{: .no_toc }

Inspect, compile, and preview tabular [ROBOT Templates](https://robot.obolibrary.org/template) (TSV/CSV) and a deterministic, fail-closed OTTR 1.0 subset (stOTTR / tabular instances).

The OTTR profile expands [stOTTR](https://spec.ottr.xyz/stOTTR/0.1/) text (and a two-header tabular instance form) to RDF with the semantics of the OTTR reference implementation, [Lutra](https://gitlab.com/ottr/lutra/lutra), then reads that RDF exactly like the same triples in a Turtle ontology file (the W3C RDF-to-OWL mapping as implemented by the OWL API) and converts the resulting axioms to the normalized change operations below. Expansion results are compared with Lutra on a differential test corpus (`conformance/ottr-lutra`).

**Supported OTTR features.** Template definitions and instances (a definition may share a file with instances, which Lutra does not allow), nested template calls, optional (`?`), non-blank (`!`) and default (`= value`) parameters, `none`, labelled and anonymous blank nodes (fresh per expansion), list terms (expanded to RDF collections), the `cross`, `zipMin` and `zipMax` expansion modes with `++` list expanders, typed literals with lexical validation, long strings, and static type checking against the standard OTTR type hierarchy (untyped parameters are `rdfs:Resource`; IRI constants fit any IRI-like type; `none` fits every type). Template names resolve by full IRI after prefix resolution and are case-sensitive; a prefix declared in the document, the project policy, the active ontology or the built-in standard prefixes resolves, which is more lenient than Lutra (it requires every prefix to be declared).

**Built-in templates.** `ottr:Triple` (`http://ns.ottr.xyz/0.4/Triple`), `ottr:NullableTriple`, `ax:SubClassOf` (`http://tpl.ottr.xyz/owl/axiom/0.1/SubClassOf`) and `o-rdf:Type` (`http://tpl.ottr.xyz/rdf/0.1/Type`). Every other template, including the rest of the standard OWL and RDF libraries (`ax:SubObjectSomeValuesFrom`, `rstr:*`, and so on), must be defined in the same document; separate template-library inputs are not supported yet and an unknown template is the diagnostic `unknown_ottr_template`. `ottr:SubClassOf` and `ottr:Type` are not OTTR templates (accepted before 0.9.0) and fail with a hint naming the standard replacements. wOTTR, bOTTR and the standalone tabOTTR formats are not supported.

**How the RDF becomes OWL.** Templates never declare entities implicitly; declare them with `ottr:Triple(?x, rdf:type, owl:Class)` (or `owl:ObjectProperty`, `owl:DatatypeProperty`, `owl:AnnotationProperty`, `rdfs:Datatype`, `owl:NamedIndividual`). As in a Turtle file, a triple whose predicate is not declared as an object or data property becomes an annotation assertion, a restriction or list built from blank nodes becomes the corresponding class expression, and `rdf:type owl:TransitiveProperty` becomes a property characteristic. The conversion never drops anything silently: triples without an OWL meaning (`ottr_unmapped_triples`), blank-node individuals and annotation subjects, nested axiom annotations and axiom kinds without a structured operation (`unsupported_owl_axiom`), malformed OWL structures, and one IRI declared both as two property kinds or as a class and a datatype (`conflicting_entity_type`) all fail compilation. OWL language tags are normalized to lower case by the OWL API (`en-US` becomes `en-us`).

Common OTTR error codes: `malformed_stottr_syntax`, `unresolved_prefix`, `unresolved_ottr_template`, `unknown_ottr_template`, `unknown_ottr_type`, `ottr_type_mismatch`, `ottr_nonblank_mismatch`, `invalid_ottr_arity`, `invalid_literal_lexical`, `unbound_ottr_variable`, `ottr_expansion_limit_exceeded`.

The ROBOT profile supports the deterministic subset implemented by this service (`COMPILER_VERSION=0.9.0`): `ID`, `LABEL`, `TYPE`, `CLASS_TYPE`, `SC`, `C`, `EC`, `DC`, `A`, `AT`, `AL`, `AI`, `>A`, `>AT`, `>AL`, `>AI`, `P`, `PD`, `SP`, `EP`, `DP`, `DOMAIN`, `RANGE`, `CHARACTERISTIC`, `I`, `TI`, `T`, `IGNORE`, and `SPLIT`. ROBOT features that require external label lookup or unsupported property/individual expansions (for example `AP`, `PROPERTY_TYPE`, `IP`, `SI`, and `DI`) fail with source-located diagnostics until explicitly supported.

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

- `source`, `format`, `template_digest`, `compiled`, `compiler_version`, `plan_fingerprint`: Compilation metadata.
- `row_count`, `entity_count`, `axiom_count`: Dimension metrics.
- `operations`, `operations_truncated`: List of normalized change operations (bounded to 200 inline items when written to `output`, with `operations_truncated: true`).
- `axiom_type_counts`: Breakdown of generated axiom types.
- `artifact_path`: Path of written artifact when `output` is specified and `dry_run` is false.
- `diagnostics`: List of compilation diagnostics (bounded at 1,000 entries and 4,096 chars per text field).
- `diagnostics_truncated`: Boolean indicating whether diagnostics were capped or text fields were truncated.

---

## ROBOT 1.9 profile reference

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
| `>A <prop>[@lang\|^^dt]`, `>AT <prop>^^<dt>`, `>AL <prop>@<lang>`, `>AI <prop>` | Preceding axiom | Axiom annotation attached to the immediately preceding non-annotation column's axiom (literal, typed, language-tagged, or IRI value) |
| `SC [expr]`, `C [expr]`, `EC [expr]`, `DC [expr]` | Class | `SubClassOf`, class expression, `EquivalentClasses`, `DisjointClasses` |
| `P <prop> [some\|only\|min N\|max N\|exactly N\|value\|Self]` | Class / Individual | Object property restriction on classes or object property assertion on individuals |
| `PD <prop>[^^dt]` | Class / Individual | Data property restriction (`value`) on classes or data property assertion on individuals |
| `SP [expr]`, `EP [expr]`, `DP [expr]` | Property | `SubPropertyOf`, `EquivalentProperties`, `DisjointProperties` |
| `DOMAIN [expr]`, `RANGE [expr]` | Property | Object or data property domain and range axioms |
| `CHARACTERISTIC` | Property | Property characteristics (`functional`, `inverse functional`, `transitive`, `symmetric`, `asymmetric`, `reflexive`, `irreflexive`) |
| `I <prop>`, `TI [expr]`, `T [expr]` | Individual | Property assertion (literal or IRI) and class assertion (`rdf:type`) |
| `IGNORE` | Any | Ignored column |

### Prefix precedence and diagnostics

- **Prefix precedence** (lowest to highest): built-in standard prefixes (`rdf`, `rdfs`, `owl`, `xsd`, `skos`, `obo`, `oboInOwl`, `dc`, `dcterms`) < active ontology prefixes < project policy `prefixes` < inline `# prefix` / `@prefix` declarations.
- **Common error codes**: `invalid_encoding`, `missing_id_column`, `missing_id_value`, `unresolved_prefix`, `unresolved_datatype`, `invalid_language_syntax`, `invalid_literal_syntax`, `conflicting_entity_type`, `incompatible_directive`, `unsupported_directive`, `unsupported_property_expression`, `unsupported_individual_restriction`.

---

## Interactive authoring workflow

1. **Inspect** the template before planning changes:
   ```json
   { "tool": "inspect_ontology_template", "arguments": { "source": "templates/terms.tsv" } }
   ```
2. **Preview** through isolated preflight gates (creates a `KIND_TEMPLATE` change set):
   ```json
   { "tool": "preview_ontology_template", "arguments": { "source": "templates/terms.tsv", "strict": true } }
   ```
3. **Commit** atomically using the returned `change_set_id` and `base_revision`:
   ```json
   { "tool": "commit_change_set", "arguments": { "change_set_id": "...", "expected_revision": { ... } } }
   ```
   If the template file changed after preview, `commit_change_set` refuses with `template_source_conflict`. If only the ontology advanced, call `rebase_change_set` first.
4. **Undo** the entire template batch in a single step if needed via `undo_change` (or Protégé's **Edit ▸ Undo**).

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
  included as well; template provenance is carried in `source`, `format`, `template_digest`,
  `compiler_version`, and `diagnostics` (plus `diagnostics_truncated`).

---

## Deterministic Tabular Boundary & External ABox ETL Hand-Off

Protégé MCP's built-in template compiler targets **deterministic TBox ontology modules and bounded instance fixtures** (capped at `10,000` compiled change operations per template) where full change-set diff preview, isolated reasoner gates, and Protégé single-step Undo are desirable.

### Additional Static Diagnostics
- **`unsupported_directive`**: Emitted with remediation guidance for ROBOT directives outside the deterministic subset (`AP`, `PROPERTY_TYPE`, `IP`, `SI`, and `DI`).
- **`duplicate_directive_column`**: Emitted when multiple `TYPE` or `CLASS_TYPE` columns appear in one ROBOT header.
- **`duplicate_ottr_parameter`** / **`unused_ottr_parameter`** / **`missing_tabular_ottr_template`**: Catch duplicate parameter names (error), unreferenced template parameters (warning), or blank template IRIs in tabular OTTR.
- **`unused_template_column`**: Warning when a non-`IGNORE` ROBOT data column has blank cells across every row.
- **`abox_etl_recommended`**: Warning emitted when a template carries bulk instance assertions (`>= 200` ABox axioms, or `>= 50` individuals dominating TBox axioms), advising an external ETL pipeline before ontology import.

### Recommended External ABox ETL Hand-Off Recipes

1. **Relational / CSV / JSON / Parquet -> RMLMapper / Morph-KGC -> OWL Import + QC**:
   - Materialize bulk instance RDF/Turtle outside Protégé using your declarative mapping rules (`rmlmapper` or `morph-kgc -c config.ini` generating e.g. `abox/instances.ttl`).
   - Register the generated ABox graph as an offline import in the ontology project (`add_import` + `write_catalog` + `write_import_lock`).
   - Run `run_project_qc`, `shacl_validate`, and `run_release_gate` via `protege-mcp-cli` (or live server) so the TBox/ABox closure is reasoner- and SHACL-verified without flooding the live Undo stack.
2. **Tabular Bulk ABox / Axiom-Annotation Tables -> ROBOT CLI + SSSOM Triage**:
   - When a workflow requires full ROBOT `template` features outside the deterministic subset (label-based lookup, `AP`/`PROPERTY_TYPE`/`IP`/`SI`/`DI`, or `> 10,000` ABox triples), run `robot template --input data.tsv --output module.ofn` offline.
   - If the ETL pipeline also produces cross-ontology candidate matches, stage them separately with `stage_mapping_candidates`, triage via `preview_mapping_triage` + `commit_mapping_triage`, and verify the resulting project via `verify_import_lock` + `run_project_qc`.

---

## `instantiate_design_pattern`

Instantiate a parameterized multi-class ontology design pattern (ODP) into an isolated `ChangeSet` preview (with entity reuse/similarity analysis, reasoner/QC gates, and atomic commit via `commit_change_set`), or extract a reusable pattern definition from `seed_entities` (`action="extract"`).

*Non-mutating preview/extract only — nothing is committed by this tool; commit the returned
`change_set_id` with `commit_change_set`. Capability: `ontology:curate` +
`filesystem:project:read`. Profiles: `authoring`, `full` (not `qc-only` or `read-only`).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `action` | string | no | `"preview"` | `"preview"` (compile and preview a ChangeSet) or `"extract"` (extract a reusable pattern from `seed_entities`). |
| `pattern` | object | conditional | — | Inline declarative pattern `{id?, parameters?, entities, axioms?, disjoint_groups?}`. |
| `pattern_path` | string | conditional | — | Project-confined YAML/JSON pattern file path (alternative to `pattern`). |
| `bindings` | object | no | `{}` | Parameter values substituting `{{param}}` placeholders. |
| `ontology` | string | no | active | Optional target loaded ontology IRI/label. |
| `strict` | boolean | no | `false` | Fail if referenced entities are not declared. |
| `include_impact` | string | no | `"asserted"` | Syntactic impact mode (`none` or `asserted`). |
| `gates`, `policy_path`, `timeout_ms`, `ttl_seconds` | — | no | — | Standard `preview_change_set` preflight options. |
| `seed_entities` | array | conditional | — | For `action="extract"`: 1–20 entity IRIs/labels to extract a pattern from. |
| `depth` | integer | no | `1` | For `action="extract"`: neighborhood depth (`1` or `2`). |

**Returns**

- `action`: `"preview"` or `"extract"`.
- Preview mode: `pattern_id`, `pattern_digest`, `reused_entities`, `minted_entities`, `existing_similar_entities`, `review_required`, plus all standard ChangeSet preview fields (`change_set_id`, `base_revision`, `normalized_changes`, `include_impact`, `operations`, `summary`, `preflight`, `committable_reasons`, `expires_at`, `committable`, `satisfiability_checked`, `satisfiability_note`, `policy_loaded`, `policy_digest`, `preflight_contract_digest`, `snapshot_consistent`, `live_mutated`).
- Extract mode: `extracted_pattern`.
