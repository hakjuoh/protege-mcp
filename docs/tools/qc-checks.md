---
title: "QC checks & smells"
parent: "Tools"
nav_order: 4
---

# QC checks & smells
{: .no_toc }

A complete reference of **what Protégé MCP's quality-control checks detect**, their default
severities, and how to enable, suppress, or gate them across [`validate_ontology`](context-validation.html#validate_ontology),
[`validate_governance`](context-validation.html#validate_governance), [`run_qc_suite`](quality.html#run_qc_suite),
and [`run_project_qc`](quality.html#run_project_qc).

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## QC stage overview

`run_project_qc` (and `run_qc_suite` with `policy_path`) evaluates the ontology over one isolated,
no-network snapshot. Each stage produces structured findings and a stage verdict (`pass`, `info`,
`warn`, `fail`, or `error`). The overall gate is `error > fail > pass`: a policy/ontology violation
at or above `fail_on` produces `gate=fail`; a missing/errored required stage, unavailable reasoner,
or malformed asset produces `gate=error`.

| Stage | What it detects | Typical finding IDs / verdicts |
| --- | --- | --- |
| `reasoner` | Logical inconsistency and unsatisfiable classes (`C ⊑ owl:Nothing`) using a configuration-equivalent private reasoner. | `inconsistent`, `unsatisfiable_class` (`error`). Warns (non-gating) if SWRL rules exist under a reasoner that ignores them (e.g., ELK). |
| `profile` | Owned OWL 2 profile violations (`DL`, `EL`, `QL`, or `RL`), including ontology-header violations without a backing axiom. Violations inherited from imports are reported separately in `imported_violations` without gating. | `owl_profile` (`error`). |
| `rules` | Bounded non-executing SWRL rule corpus inspection (always included in `run_project_qc`). Passes on an empty corpus; fails closed if SWRL rules are present without an exact reviewed reasoner profile. | `rules.*` (`error` / `warn`). |
| `structural` | The **11 built-in structural checks** below, plus any of the **28 opt-in modeling quality smells** explicitly configured in `validation.structural.severity_overrides` (when not in `disabled`). | See [Built-in structural checks](#built-in-structural-checks) and [Opt-in modeling quality smells](#opt-in-modeling-quality-smells). |
| `governance` | IRI namespace/regex policy, required annotations, import-layering ownership (no logical axioms in the active ontology about imported terms), plus project-policy annotation language/cardinality, definition presence/datatype/placeholder, lifecycle status/replacement, module boundaries, and waiver expiry rules. | `iri_policy`, `required_annotations`, `import_layering`, `governance.*` (`error` / `warn`). |
| `invariants` | Project-defined SPARQL `SELECT`/`ASK` forbidden-pattern checks (`.rq` files or inline `queries[]`, ROBOT `verify` model). | Per-invariant `# id:` at its declared severity (`error` / `warn` / `info`). |
| `shacl` | Closed-world RDF constraint validation against local SHACL shapes graphs (via embedded Apache Jena SHACL). | SHACL `sh:Violation` / `sh:Warning` / `sh:Info`. |
| `cqs` | Regression verification of SPARQL and DL competency questions (`nonEmpty`, `empty`, `count OP N`, `exactRows`) and positive/negative `validation.test_suites`. | Per-CQ ID (`fail` / `error`). |
| `interoperability` | Validated RO-Crate metadata (`ro-crate-metadata.json`) and W3C RDFC-1.0 + SHA-256 root-dataset identity (`policy` mode only). | `interoperability.*` (`error`). |
| `release` *(release gate only)* | Import provenance (`network=deny` rejects non-local closure members), required `owl:versionIRI`, serialization round-trip cleanliness, fingerprint stability, and optional baseline manifest verification. | `imports.remote_backed`, `release.version_iri_missing`, `release.round_trip_failed`, `release.fingerprint_unstable`, `release.lossy_format`, `release.snapshot_changed`, `release.baseline_invalid`, `release.license_unavailable`. |

---

## Built-in structural checks (11)

These 11 checks run by default in [`validate_ontology`](context-validation.html#validate_ontology) and
in the `structural` stage of [`run_qc_suite`](quality.html#run_qc_suite) / [`run_project_qc`](quality.html#run_project_qc).
All check-level warnings emit `"warn"`. Only `warn` and `error` findings affect the `structural`
stage gate (at `fail_on: warn` or `fail_on: error`); `info` findings are surfaced for guidance without
failing the gate unless promoted via `validation.structural.severity_overrides`.

By default (`include_imports=false`), owned-term checks audit only entities declared in the active
ontology (excluding external-host or foreign numeric-ID annotation stubs). Label and definition
properties are resolved using `EntityVocabulary`'s ontology-agnostic 3-tier hierarchy:
1. Loaded `project.yaml` `annotations.labels.properties` / `annotations.definitions.properties`;
2. Ontology-derived semantics (`rdfs:subPropertyOf` chains, annotation-property self-labels such as
   `"definition"` / `"elucidation"` / `"preferred label"`, and neutral local-name cues);
3. Standard W3C/DCMI fallbacks (`rdfs:label`, `skos:prefLabel`, `skos:definition`, `dcterms:description`, `dc:description`, `rdfs:comment`).

| Check ID | Default severity | What it detects |
| --- | --- | --- |
| `missing_label` | `warn` | Non-deprecated owned classes, properties, and individuals with no preferred label annotation (`rdfs:label`, `skos:prefLabel`, or policy/ontology-resolved label property). |
| `missing_definition` | `info` | Non-deprecated owned classes and properties with no definition annotation. |
| `duplicate_label` | `warn` | Identical label literal (same text and language tag) shared by more than one entity in scope. |
| `multiple_labels` | `warn` | A single entity carrying more than one preferred label in the same language (either repeated on the same label property or distinct values across label properties in the same language). |
| `deprecated_in_use` | `warn` | Deprecated entities (`owl:deprecated true` anywhere in the imports closure, including imported upstream terms) still referenced by logical axioms in scope. |
| `undeclared_entity` | `info` | Non-reserved entities referenced in axioms without a corresponding `Declaration` axiom anywhere in the imports closure. |
| `property_missing_domain` | `info` | Non-deprecated owned object or data properties with no asserted `rdfs:domain`. |
| `property_missing_range` | `info` | Non-deprecated owned object or data properties with no asserted `rdfs:range`. |
| `self_subclass` | `warn` | Classes asserted as a direct subclass of themselves (`C subClassOf C`). |
| `subclass_cycle` | `warn` | Strongly connected cycles of `>= 2` classes in the asserted named `SubClassOf` hierarchy (e.g., `A ⊑ B ⊑ A`). |
| `isolated_class` | `info` | Non-deprecated owned classes with no asserted named superclass (other than `owl:Thing`), no asserted subclass, and no other logical axiom usage. |

---

## Opt-in modeling quality smells (28)

Since `0.8.6`, Protégé MCP ships **28 deterministic, ontology-agnostic modeling quality smells**
(`ModelingQualitySmells.SMELL_IDS`). They are **opt-in** so default `validate_ontology` and
`run_project_qc` results stay fast and backward-compatible:

* Run **all 28** in `validate_ontology`: pass `include_quality_smells=true` (pass `with_reasoner=true`
  as well so `redundant_subclass_axiom` also checks inferred entailments). Findings are appended to
  the `checks[]` array and summed into `total_issues`.
* Run **specific smells** in `validate_ontology`: pass their IDs in `checks[]` (e.g.
  `checks: ["circular_definition", "asymmetric_inverse_property"]`).
* Gate **specific smells** in `run_project_qc`: add their IDs to `validation.structural.severity_overrides`
  in `.protege-mcp/project.yaml` (see [Configuring checks in `project.yaml`](#configuring-checks-in-projectyaml)).

### Taxonomy & logical axioms

| Smell ID | Default severity | What it detects |
| --- | --- | --- |
| `redundant_subclass_axiom` | `info` | Asserted `SubClassOf(A, B)` already implied by `EquivalentClasses`, an asserted ancestor chain, or (when `with_reasoner=true`) reasoner entailment. |
| `redundant_restriction_or_equivalence` | `info` | Asserted restriction or conjunct already identical to an asserted superclass's restriction, or a `someValuesFrom C` rendered redundant by `min N C` / `exact N C` (`N >= 1`, excluding `min 0`) on the same/sub-property and same/sub-class filler. |
| `sibling_pattern_asymmetry` | `info` | A sibling class missing an existential (`some`), universal (`only`), or data restriction pattern shared by `>= 60%` of its siblings across `SubClassOf` and `EquivalentClasses`. Reports `present_count`, `sibling_count`, and `coverage_ratio`. |
| `missing_sibling_disjointness` | `info` | Sibling classes under a shared parent that are partially disjoint or lack disjointness axioms (recognizes both `DisjointClasses` and `DisjointUnion`). |
| `universal_without_existential` | `warn` | Defined (`EquivalentClasses`) class carrying `owl:allValuesFrom` (`only`) without a companion existential (`some`, `min >= 1`, `exact >= 1`, `hasValue`, or `hasSelf`) restriction on that property or its sub-properties across the class and its ancestors. |
| `vacuous_axiom` | `info` | Logically vacuous axioms such as `rdfs:domain` / `rdfs:range` set to `owl:Thing` or `rdfs:Literal`, or singleton `DisjointClasses` / `EquivalentClasses`. |
| `punning_usage` | `info` | An owned IRI declared with multiple OWL entity types (e.g., both `OWLClass` and `OWLNamedIndividual`, or class and property). Opt-in so intentional metamodeling is not flagged by default. |

### Properties & characteristics

| Smell ID | Default severity | What it detects |
| --- | --- | --- |
| `top_property_attachment` | `warn` | Owned property attached directly to `owl:topObjectProperty` / `owl:topDataProperty` when sibling properties use non-top parents; also flags unparented owned properties when `>= 60%` of owned properties attach beneath imported upstream super-properties. |
| `asymmetric_inverse_property` | `warn` | Explicitly declared `owl:inverseOf` property pair whose declared `domain` and `range` expressions are structurally asymmetric or one-sided (handles complex anonymous class expressions). |
| `subproperty_domain_range_mismatch` | `warn` | `P1 subPropertyOf P2` where `P1`'s declared domain (or range) is a proper superclass of `P2`'s declared domain (or range) ("crossed" domain/range). |
| `multiple_domain_or_range` | `warn` | Object or data property declaring `>= 2` separate `rdfs:domain` or `rdfs:range` axioms (in OWL, multiple domains/ranges intersect as `A ∩ B` rather than forming a union `A ∪ B`; OOPS! P19). |
| `symmetric_property_domain_range_mismatch` | `warn` | Explicitly declared `SymmetricObjectProperty` whose declared `domain` and `range` are structurally unequal (silently narrowing both to `domain ∩ range`), or a property with direct characteristic contradictions (`Reflexive` + `Irreflexive`, `Symmetric` + `Asymmetric`). |
| `property_characteristic_conflict` | `warn` | Contradictory or non-simple OWL 2 DL object-property characteristic combinations: self-inverse without `Symmetric`, `Symmetric` with a distinct inverse, `Symmetric`+`Asymmetric`, `Reflexive`+`Irreflexive`, `Asymmetric`+`Reflexive`, or `Transitive` combined with `Functional`, `InverseFunctional`, `Asymmetric`, or `Irreflexive`. |
| `unused_property` | `info` | Owned object or data property never referenced outside its declaration, annotations, domain/range, or characteristics. |

### Definitions, labels & annotations

| Smell ID | Default severity | What it detects |
| --- | --- | --- |
| `unformalized_definition_mention` | `warn` | Classes with zero restrictions (`status: "unformalized"`) or `>= 1` restriction (`status: "partially_formalized"`) whose natural-language definition mentions ontology class/property labels absent from their formal axioms. Uses a bounded inverted token index (discloses `truncated: true` if capped). |
| `near_duplicate_concepts` | `warn` | Distinct classes with identical normalized labels/synonyms (`skos:altLabel`, `oboInOwl:hasExactSynonym`), near-typo edit distance, or high token overlap. Uses bounded token/prefix blocking with explicit `truncated` disclosure on large ontologies. |
| `inconsistent_annotation_property` | `warn` | Entities using a definition property outside the loaded `project.yaml` configured definition properties, or diverging from the ontology's dominant definition property when no policy is loaded. |
| `inconsistent_language_tags` | `info` | Mixing language-tagged and untagged literals on the same property, or entities missing the policy-required / dominant BCP-47 language tag (valid multilingualism such as `@en` + `@fr` is not flagged). |
| `duplicate_definition` | `warn` | Distinct owned entities sharing identical normalized textual definitions. |
| `multiple_definitions` | `warn` | A single owned entity carrying `> 1` definition in the same language on a dedicated or policy-declared definition property (ignores general `rdfs:comment` prose unless it is the sole policy-configured definition property). |
| `imported_label_collision` | `warn` | An owned entity duplicating the normalized preferred label of an already-imported upstream class or property in the imports closure. |
| `annotation_whitespace` | `info` | Label or definition literal with leading/trailing whitespace, consecutive internal spaces, or blank/whitespace-only text. |
| `circular_definition` | `warn` | An entity's natural-language definition directly containing the entity's own preferred label as a whole word or phrase. |
| `skos_label_disjointness` | `warn` | W3C SKOS Reference S13 lexical label disjointness violation: reusing the same literal text and language tag across `>= 2` of `skos:prefLabel`, `skos:altLabel`, and `skos:hiddenLabel`. |
| `placeholder_definition` | `warn` | Non-deprecated definable entity carrying a blank or placeholder definition literal (e.g., `TODO`, `TBD`, `N/A`, `${...}`). |

### Lifecycle, imports & metadata hygiene

| Smell ID | Default severity | What it detects |
| --- | --- | --- |
| `dangling_replacement` | `warn` | Replacement pointer (`dcterms:isReplacedBy` or closure-discovered equivalent) targeting itself, a deprecated entity, or (when imports are loaded) an undeclared IRI. |
| `unused_import` | `info` | Direct `owl:imports` module (when the active ontology has logical axioms) whose imports closure contributes zero referenced IRIs. |
| `missing_ontology_metadata` | `info` | Ontology header missing standard FAIR metadata (`owl:versionIRI`, `title`, `description`, or `license`). |

---

## Configuring checks in `project.yaml`

Under `validation.structural` in `.protege-mcp/project.yaml`, you can disable built-in checks,
change their severity (`info`, `warn`, `error`), or **opt into any of the 28 modeling quality smells**
as strict `run_project_qc` gates:

```yaml
validation:
  fail_on: warn
  required_stages: [reasoner, profile, structural, governance]
  structural:
    # Suppress checks that are noisy for your ontology style
    disabled:
      - isolated_class
      - property_missing_domain
    # Override built-in check severities OR opt into modeling quality smells
    severity_overrides:
      missing_definition: warn
      circular_definition: warn
      placeholder_definition: error
      asymmetric_inverse_property: warn
      multiple_domain_or_range: warn
      property_characteristic_conflict: error
      dangling_replacement: error
```

Any `ModelingQualitySmells.SMELL_IDS` key present in `severity_overrides` (and not listed in
`disabled`) is automatically evaluated during `run_project_qc`'s `structural` stage at the
configured severity.

### Layering boundary

Protégé MCP keeps ecosystem-specific constraints out of the universal structural checks:

* **OWL 2 profile limits (EL/QL/RL/DL)** belong in the `profile` stage (`owl_profile`).
* **Closed-world instance, datatype, and unit constraints** belong in the `shacl` stage (`shacl_validate`).
* **Community or metamodeling conventions** (e.g., OBO FP-019 `"obsolete "` label prefixes, IOF semi-formal/FOL annotations, OntoClean/gUFO rules) belong in `project.yaml` SPARQL `invariants` and [policy presets](../project-policy.html).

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
