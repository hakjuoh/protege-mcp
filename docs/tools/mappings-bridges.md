---
title: "SSSOM mappings & cross-framework bridges"
parent: "Tools"
nav_order: 10
---


# SSSOM mappings & cross-framework bridges
{: .no_toc }

Create, triage, validate, and exchange governed [SSSOM 1.0](https://mapping-commons.github.io/sssom/)
mappings, export incremental `grounding_signals` for downstream matchers, and simulate or compile
standalone cross-framework OWL bridge modules.

A loaded policy fixes the canonical mapping path through `mappings.path`; an explicit `path` may only
repeat that same path. With no loaded policy, the live Protégé server requires an explicit path below the
active ontology document directory and its local-admin compatibility permission. Headless stdio always
requires a valid project policy.

The canonical SSSOM file is a bounded TSV with a YAML comment header. Every write uses a caller-supplied
`expected_mapping_revision`, an inter-process project lock, validation before commit, guarded
no-overwrite hard-link publication, and a verified backup when replacing an existing file. Mapping
revisions are SHA-256 digests of canonical bytes. Read cursors and exports are bound to that revision so
concurrent edits return a conflict instead of mixing pages or exporting stale state.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `list_mappings`

List deterministic mapping rows from the canonical store. An absent store is a valid empty state with
its own revision. Pagination order is canonical and a `cursor` cannot be reused after the store changes.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no policy only | policy `mappings.path` | Canonical mapping-store path. |
| `policy_path` | string | no | discovered policy | Live Protégé only: explicitly select an already-authorized project policy. |
| `limit` | integer (1–200) | no | `50` | Maximum rows returned; the 1 MiB JSON page budget may end a page earlier. |
| `cursor` | string | no | — | Opaque revision-bound continuation cursor. |

**Returns**

- `path`, `exists`, `mapping_revision`, `canonical_bytes`, `record_count`: store identity and size.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: validation summary for this revision.
- `items`: rows with `mapping_id`, `subject_id`, `predicate_id`, `object_id`, and losslessly retained `cells`.
- `returned`: number of rows in this page.
- `next_cursor`: optional cursor for the next page.

**Example**

```json
{ "limit": 50 }
```

---

## `add_mapping`

Validate and add one mapping. If `mapping_id` is absent or empty, the tool derives a stable SHA-256 ID
from the normalized SSSOM identity fields. The first add to an absent store also requires the mapping-set
metadata. The write is rejected if the new document has validation errors.

*Persistence (atomic project-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | — | Revision returned by the latest list/validate/write. |
| `mapping` | string object | yes | — | SSSOM row cells; at least endpoints, predicate, and `mapping_justification` are normally required. |
| `mapping_set_id` | absolute IRI | first add | — | Mapping-set identifier used to initialize an absent store. |
| `license` | absolute IRI | first add | — | Mapping-set license used to initialize an absent store. |
| `prefix_map` | string object | no | — | Initial CURIE prefixes for an absent store. |
| `path`, `policy_path` | string | conditional | — | Path selection as described above. |
| `confirm` | boolean | yes | — | Must be `true`; the live server's configured human confirmation gate still applies. |

**Returns**

- `committed`, `path`, `previous_mapping_revision`, `mapping_revision`, `record_count`, `bytes`: commit result.
- `backup_path`: optional verified backup of the prior canonical store.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: committed-document validation summary.

**Example**

```json
{
  "expected_mapping_revision": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "mapping": {
    "subject_id": "https://example.org/source#A",
    "predicate_id": "skos:exactMatch",
    "object_id": "https://example.org/target#A",
    "mapping_justification": "semapv:ManualMappingCuration"
  },
  "mapping_set_id": "https://example.org/mappings",
  "license": "https://creativecommons.org/licenses/by/4.0/",
  "confirm": true
}
```

---

## `update_mapping`

Patch cells or clear optional columns on one existing mapping row under `expected_mapping_revision` CAS.
If the prior `mapping_id` was content-derived (`sha256:...`) and `patch` does not supply a custom
`mapping_id`, the deterministic ID is regenerated.

*Persistence (atomic project-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | Current canonical-store revision. |
| `mapping_id` | string | yes | Exact stable ID returned by `list_mappings`. |
| `patch` | string object | no | Column-value updates to apply to the row. |
| `clear_columns` | string array | no | Optional columns to clear (required columns cannot be cleared). |
| `path`, `policy_path` | string | conditional | Path selection as described above. |
| `confirm` | boolean | yes | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `previous_mapping_revision`, `mapping_revision`, `record_count`, `bytes`: commit result.
- `updated_mapping_id`: the target row's prior `mapping_id`.
- `backup_path`: optional verified backup of the prior canonical store.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: committed-document validation summary.

---

## `remove_mapping`

Remove exactly one row by its stable `mapping_id`. The expected revision prevents deleting from a state
different from the one the caller reviewed.

*Persistence (atomic project-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | Current canonical-store revision. |
| `mapping_id` | string | yes | Exact stable ID returned by `list_mappings`. |
| `path`, `policy_path` | string | conditional | Path selection as described above. |
| `confirm` | boolean | yes | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `previous_mapping_revision`, `mapping_revision`, `record_count`, `bytes`: commit result.
- `backup_path`: verified prior-store backup.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: committed-document validation summary.

**Example**

```json
{ "expected_mapping_revision": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "mapping_id": "sha256:abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", "confirm": true }
```

---

## `update_mapping_set_metadata`

Update SSSOM mapping-set metadata (`mapping_set_title`, `creator_id`, `extension_definitions`, etc.)
and `prefix_map` entries under `expected_mapping_revision` CAS without re-importing the whole file.

*Persistence (atomic project-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | Current canonical-store revision. |
| `metadata` | object | no | Mapping-set metadata keys to set/update (`curie_map` is forbidden). |
| `remove_metadata_keys` | string array | no | Optional metadata keys to remove (`mapping_set_id` and `license` cannot be removed). |
| `prefix_map` | string object | no | Prefix-to-IRI bindings to add/update (built-in SSSOM prefixes cannot be redefined). |
| `remove_prefixes` | string array | no | Prefix keys to remove from `curie_map`. |
| `path`, `policy_path` | string | conditional | Path selection as described above. |
| `confirm` | boolean | yes | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `previous_mapping_revision`, `mapping_revision`, `record_count`, `bytes`: commit result.
- `metadata`, `prefix_map`: committed mapping-set metadata and prefix map.
- `backup_path`: optional verified backup of the prior canonical store.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: committed-document validation summary.

---

## `extract_mappings_from_ontology`

Extract `oboInOwl:hasDbXref` and `skos:*Match` annotations from the active ontology (or imports closure)
into the isolated SSSOM candidate store (`mapping-candidates.sssom.tsv`) under
`expected_candidate_revision` CAS so extracted matches flow through `preview_mapping_triage` and
`commit_mapping_triage`.

*Persistence (atomic candidate-sidecar mutation; never modifies the canonical store or OWL ontology).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `expected_candidate_revision` | SHA-256 revision | yes | — | Current candidate-store revision. |
| `mode` | `replace` \| `merge` | yes | — | Replace or merge into the staged candidate store. |
| `include_imports` | boolean | no | `false` | Scan the imports closure in addition to the active ontology. |
| `justification` | string | no | `semapv:UnspecifiedMatching` | SEMAPV justification CURIE for extracted rows. |
| `max_mappings` | integer (1–5000) | no | `5000` | Maximum extracted candidate rows. |
| `mapping_set_id`, `license`, `prefix_map` | string / object | no | — | Optional metadata/prefixes for the candidate store. |
| `candidates_path`, `path`, `policy_path` | string | conditional | — | Store path selection. |
| `confirm` | boolean | yes | — | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `previous_candidate_revision`, `candidate_revision`, `record_count`, `bytes`, `mode`: candidate commit result.
- `extracted_count`, `skipped_count`, `truncated`, `unresolved_prefixes`: extraction diagnostics.
- `backup_path`: optional verified backup of the prior candidate store.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: candidate validation summary.

---

## `import_sssom`

Read a project-confined SSSOM 1.0 TSV through a stable, bounded snapshot, validate it, then atomically
`replace` the canonical store or `merge` it by stable mapping ID. Merge preserves canonical metadata,
prefixes, and extension definitions only when they are compatible; conflicts fail without committing.

*Persistence (atomic project-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | Current canonical-store revision. |
| `source` | string | yes | Existing project-confined SSSOM TSV source. |
| `mode` | `replace` or `merge` | yes | Import behavior. |
| `path`, `policy_path` | string | conditional | Path selection as described above. |
| `confirm` | boolean | yes | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `previous_mapping_revision`, `mapping_revision`, `record_count`, `bytes`: commit result.
- `backup_path`: optional verified prior-store backup.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: committed-document validation summary.
- `mode`, `source_records`: applied mode and number of source rows read.

**Example**

```json
{ "expected_mapping_revision": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "source": "imports/review.tsv", "mode": "merge", "confirm": true }
```

---

## `export_sssom`

Atomically export canonical SSSOM bytes to a project-confined destination. Existing files are protected
by default. With `overwrite=true`, provide `expected_target_digest` to prove which target was reviewed.
`spreadsheet_safe=true` prefixes formula-like cells for spreadsheet viewing and therefore reports a
non-lossless export; the canonical store itself is never changed.

*Persistence (atomic destination-file mutation; not an ontology undo step).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | — | Canonical source revision the caller reviewed. |
| `destination` | string | yes | — | Project-confined export target. Its parent must already exist. |
| `overwrite` | boolean | no | `false` | Allow replacement of an existing target. |
| `expected_target_digest` | SHA-256 digest | on overwrite | — | Digest of the reviewed existing target. |
| `spreadsheet_safe` | boolean | no | `false` | Neutralize formula-like cells in the exported copy. |
| `path`, `policy_path` | string | conditional | — | Canonical-store path selection as described above. |
| `confirm` | boolean | yes | — | Must be `true`; normal live confirmation also applies. |

**Returns**

- `committed`, `path`, `mapping_revision`, `sha256`, `bytes`: source revision and exported artifact identity.
- `backup_path`: optional verified backup of an overwritten target.
- `spreadsheet_safe`, `lossless`: export-mode evidence.

**Example**

```json
{ "expected_mapping_revision": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "destination": "exports/mappings.tsv", "confirm": true }
```

---

## `validate_mappings`

Validate the canonical document against SSSOM structure, project predicate/source/license rules,
captured ontology entities, exact-match conflicts, scoped many-to-one rules, and directional cycles.
Findings are deterministically ordered and paged against one mapping revision.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path`, `policy_path` | string | conditional | — | Path selection as described above. |
| `limit` | integer (1–200) | no | `50` | Maximum findings returned. |
| `cursor` | string | no | — | Opaque revision-bound continuation cursor. |

**Returns**

- `path`, `exists`, `mapping_revision`, `canonical_bytes`, `record_count`: store identity and size.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: complete validation summary.
- `findings`: page of `severity`, `code`, optional `mapping_id`/`column`, and `message` objects.
- `returned`: number of findings in this page.
- `next_cursor`: optional cursor for the next page.

**Example**

```json
{ "limit": 100 }
```

---

## `stage_mapping_candidates`

Stage external-matcher SSSOM candidates in an isolated project-confined sidecar (`mappings.candidates_path`, defaulting to `.protege-mcp/mapping-candidates.sssom.tsv` or a sibling alongside custom canonical paths). Invalid rows stay isolated for inspection and never mutate the canonical mapping store or release bundles.

*Persistence (atomic candidate-sidecar mutation gated by `expected_candidate_revision` and `confirm=true`).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `expected_candidate_revision` | SHA-256 revision | yes | — | Candidate-store revision returned by `preview_mapping_triage` or `stage_mapping_candidates`. |
| `source` | string | one of `source` or `records` | — | Project-confined external matcher SSSOM 1.0 TSV source file. |
| `records` | object array (1–5000) | one of `source` or `records` | — | Inline SSSOM candidate row cell objects. |
| `mode` | `replace` \| `merge` | yes | — | Replace or merge the isolated candidate store. |
| `mapping_set_id`, `license`, `prefix_map` | string / object | on empty inline stage | — | Metadata and CURIE prefixes for inline staging. |
| `path`, `candidates_path`, `policy_path` | string | conditional | sibling derived | Custom canonical/candidate paths (no policy only). |
| `confirm` | boolean | yes | — | Must be `true`. |

**Returns**

- `committed`: `true` when the atomic candidate write completed.
- `path`: project-confined candidate store file path.
- `previous_candidate_revision`: SHA-256 revision replaced by this staging operation.
- `candidate_revision`: new SHA-256 revision of the candidate store.
- `record_count`: total rows stored in the candidate store after staging.
- `bytes`: canonical byte length of the candidate store.
- `backup_path`: optional verified backup path when replacing an existing file.
- `mode`: applied staging mode (`replace` or `merge`).
- `source_records`: row count read from `source` or inline `records`.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: isolated validation summary (invalid rows remain isolated here without blocking inspection).

**Example**

```json
{ "expected_candidate_revision": "<rev>", "source": "matcher_candidates.tsv", "mode": "replace", "confirm": true }
```

---

## `preview_mapping_triage`

Read-only deterministic 1:1 triage projection over canonical and staged SSSOM stores. Ranks eligible candidates by confidence, predicate specificity, endpoint deprecation score, canonical triple, `mapping_id`, and canonical row SHA-256, then returns `recommended_accept`, bounded `conflict_groups` (with ready-to-use `ask_user_choice_prompt` payloads), `deferred`, and `blocked_invalid`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path`, `candidates_path`, `policy_path` | string | conditional | — | Path selection as described above. |
| `limit` | integer (1–200) | no | `50` | Maximum items per `recommended_accept`, `deferred`, and `blocked_invalid` list. |
| `max_conflicts` | integer (1–50) | no | `20` | Maximum conflict groups returned. |
| `cursor` | string | no | — | Opaque pagination cursor returned by a previous `preview_mapping_triage` call. |
| `min_confidence` | number (0.0–1.0) | no | — | Filter to candidates with `confidence >= min_confidence`. |
| `max_confidence` | number (0.0–1.0) | no | — | Filter to candidates with `confidence <= max_confidence`. |
| `subject_prefix` | string | no | — | Filter candidates whose `subject_id` starts with this prefix. |
| `object_prefix` | string | no | — | Filter candidates whose `object_id` starts with this prefix. |
| `predicate_id` | string | no | — | Filter candidates matching this exact `predicate_id`. |
| `only_conflicts` | boolean | no | `false` | When `true`, return only candidates participating in conflict groups. |
| `include_entity_context` | boolean | no | `false` | Include local entity labels and definitions alongside candidates. |
| `semantic_check` | string (`structural`\|`reasoner`\|`none`) | no | `none` | Optional semantic validation mode for candidate mappings against the active ontology. |

**Returns**

- `mapping_path`, `candidates_path`: resolved canonical and candidate store paths.
- `mapping_exists`, `candidates_exists`: whether each store exists on disk.
- `mapping_revision`, `candidate_revision`: latest SHA-256 revisions for dual-CAS commits.
- `canonical_valid`, `candidate_valid`: validation status of each store.
- `total_candidates`: total staged rows evaluated.
- `filtered_candidates`: candidate count remaining after confidence/prefix/conflict filters.
- `recommended_accept_count`, `conflict_group_count`, `deferred_count`, `blocked_invalid_count`: projection partition counts.
- `recommended_accept`, `conflict_groups`, `deferred`, `blocked_invalid`: bounded deterministic 1:1 winners, disambiguation groups with `ask_user_choice_prompt`, competing/already-canonical candidates, and fail-closed blocked rows.
- `truncated`: whether any returned list hit `limit` or `max_conflicts`.
- `has_more`, `next_cursor`: pagination state when additional rows remain.
- `semantic_findings`: present when `semantic_check` is `structural` or `reasoner`; bounded list of candidate mapping findings.
- `mint_candidates`: bounded list of staged mint-and-map candidates (returned whenever staged).

**Example**

```json
{ "limit": 50, "max_conflicts": 20, "semantic_check": "structural" }
```

---

## `commit_mapping_triage`

Atomically promote `accept_mapping_ids` into the canonical SSSOM store, apply `accept_mint_ids`/`reject_mint_ids` to staged mint candidates, and discard `reject_mapping_ids` from the candidate store under one `ProjectFileLock` holding both `expected_mapping_revision` and `expected_candidate_revision`. Rejects stale revisions or invalid canonical outcomes before any write, and rolls back canonical writes if the candidate update fails.

*Persistence (atomic dual-store CAS mutation gated by both revisions and `confirm=true`).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `expected_mapping_revision` | SHA-256 revision | yes | — | Latest canonical store revision. |
| `expected_candidate_revision` | SHA-256 revision | yes | — | Latest staged candidate store revision. |
| `accept_mapping_ids` | string array | at least one accept/reject/mint id | `[]` | Staged `mapping_id`s to validate and promote. |
| `reject_mapping_ids` | string array | at least one accept/reject/mint id | `[]` | Staged `mapping_id`s to discard without promoting. |
| `reject_reasons` | object | no | `{}` | Optional map of rejected candidate IDs to rejection rationales. |
| `accept_mint_ids` | string array | at least one accept/reject/mint id | `[]` | Staged mint candidate IDs to accept. |
| `reject_mint_ids` | string array | at least one accept/reject/mint id | `[]` | Staged mint candidate IDs to reject. |
| `mapping_set_id`, `license`, `prefix_map` | string / object | conditional | — | Optional metadata when initializing an absent canonical store. |
| `path`, `candidates_path`, `policy_path` | string | conditional | — | Path selection as described above. |
| `confirm` | boolean | yes | — | Must be `true`. |

**Returns**

- `committed`: `true` when both canonical promotion and candidate dequeue succeeded atomically.
- `mapping_path`, `candidates_path`: updated store paths.
- `previous_mapping_revision`, `mapping_revision`: canonical SHA-256 revisions before and after promotion.
- `previous_candidate_revision`, `candidate_revision`: candidate SHA-256 revisions before and after promotion.
- `promoted_count`, `rejected_count`, `remaining_candidate_count`, `canonical_record_count`: exact mutation and post-commit store counts.
- `minted_count`, `rejected_mint_count`, `accepted_mints`: staged mint candidate counts and accepted mint records when mint decisions are present.
- `mapping_backup_path`, `candidate_backup_path`: optional backup paths when replacing existing files.
- `valid`, `error_count`, `warning_count`, `findings_truncated`: post-commit canonical SSSOM validation summary.

**Example**

```json
{ "expected_mapping_revision": "<map_rev>", "expected_candidate_revision": "<cand_rev>", "accept_mapping_ids": ["ex:m1"], "reject_mapping_ids": ["ex:m2"], "confirm": true }
```

---

## `export_grounding_signals`

Export deterministic, redacted, revision-bound grounding and class-minting training signals (recorded from `commit_mapping_triage`, `accept_reuse_proposal`, `create_terms`, and `commit_change_set`) as JSON Lines. `dry_run=true` is the default.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `output` | string | no | policy path | Optional project-confined JSONL output path. |
| `policy_path` | string | no | discovered | Optional explicit project policy path. |
| `dry_run` | boolean | no | `true` | When `true`, return the JSONL preview without writing. |
| `overwrite` | boolean | no | `false` | Allow overwriting an existing output file. |
| `expected_target_digest` | string | no | — | Required SHA-256 digest when overwriting an existing file. |
| `since_sequence` | integer | no | — | Return only signals with `sequence > since_sequence`. |
| `since_export_digest` | string | no | — | Contrastive delta cursor from a prior export digest. |
| `signal_types` | string array | no | — | Filter exported signals by `signal_type`. |
| `reconcile_active` | boolean | no | `false` | Reconcile signals against currently active ontology entities/mappings and annotate stale entries. |
| `confirm` | boolean | conditional | — | Required `true` when `dry_run=false`. |

**Returns**

- `dry_run`, `written`: booleans indicating preview vs persisted export.
- `source_path`, `output_path`: project-confined store and export paths.
- `record_count`, `bytes`, `export_digest`: deterministic JSONL record count, byte length, and SHA-256 digest.
- `counts_by_type`: map of `signal_type` to record count.
- `jsonl`: deterministic redacted JSON Lines payload.
- `last_sequence`: highest signal sequence number included in the export.

---

## `simulate_framework_merge`

Simulate importing one or more external or workspace ontologies together with the active ontology in an isolated sandbox before mutating the workspace.

*Read-only (no workspace mutation; all probes run on isolated copies). Capability: `ontology:read` +
`filesystem:project:read`. Profiles: `qc-only`, `read-only`, `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `sources` | string array | no | `[]` | Project-confined relative ontology file paths to simulate importing. |
| `loaded_ontologies` | string array | no | `[]` | Already-loaded workspace ontology IRIs/version IRIs to simulate merging. |
| `with_reasoner` | boolean | no | `true` | Run isolated baseline vs. merged reasoner consistency/unsatisfiability check. |
| `timeout_ms` | integer | no | `60000` | Simulation budget in milliseconds. |
| `policy_path` | string | no | discovered | Optional project policy path for project-root confinement. |

**Returns**

- `simulated_sources`: string array — simulated source labels.
- `merged_ontology_count`: integer — total ontologies in the simulated merged closure.
- `framework_conflicts`: object — `ImportGraphAnalysisService` cross-framework hazards and label collisions.
- `shared_iris`: array — IRIs declared in both active and incoming closures with entity types and `punning_conflict` flag.
- `shared_iri_count`: integer.
- `punning_conflicts`: array — IRIs with conflicting OWL entity declarations across frameworks.
- `domain_range_divergences`: array — shared object properties with differing declared domain or range expressions.
- `reasoning`: object — `{checked, baseline_consistent?, merged_consistent?, baseline_unsatisfiable_count?, merged_unsatisfiable_count?, new_unsatisfiable_classes?}`.
- `review_required`: boolean.

---

## `preview_bridge_module`

Dry-run compilation of 1:1 SSSOM mappings and complex Manchester pattern-to-pattern alignments into a standalone OWL bridge module without writing files or mutating source ontologies.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `bridge_ontology_iri` | string | no | `urn:protege-mcp:bridge-preview` | IRI of the standalone bridge ontology module. |
| `bridge_version_iri` | string | no | — | Optional `owl:versionIRI`. |
| `import_iris` | string array | no | `[]` | `owl:imports` IRIs to declare on the bridge module. |
| `context_ontologies` | string array | no | `[]` | Loaded ontology IRIs or project-confined relative paths providing signature context. |
| `use_sssom_store` | boolean | no | `false` | Load 1:1 mappings from the project's canonical SSSOM store. |
| `mappings` | object array | no | `[]` | Inline SSSOM-style mapping rows `{subject_id, predicate_id, object_id, mapping_justification?, confidence?, comment?}`. |
| `alignments` | object array | no | `[]` | Complex Manchester alignments `{kind, lhs, rhs, comment?, source?}`. |
| `exact_match_axiom` | string | no | `equivalent` | Compilation mode for `skos:exactMatch`: `equivalent` \| `subclass` \| `annotation_only`. |
| `with_reasoner` | boolean | no | `true` | Validate the compiled bridge in an isolated combined closure. |
| `timeout_ms` | integer | no | `60000` | Validation reasoner budget in milliseconds (100–300000). |
| `policy_path` | string | no | discovered | Optional project policy path. |

*Read-only: never writes files or mutates source ontologies. Capability: `ontology:read` +
`filesystem:project:read`. Profiles: `qc-only`, `read-only`, `authoring`, `full`.*

**Returns**

- `bridge_ontology_iri`, `bridge_version_iri`, `imports`, `import_layering_ok`, `import_layering_issues`, `axiom_count`, `compiled_axioms`, `compiled_axioms_truncated`, `skipped_mappings`, `skipped_mappings_truncated`, `review_flagged_mappings`, `review_flagged_mappings_truncated`, `validation`, `review_required`.

---

## `compile_bridge_module`

Compile 1:1 SSSOM mappings and complex Manchester pattern-to-pattern alignments into a standalone OWL bridge module file (atomic round-trip verified) without mutating source ontologies.

*Mutating (writes a project-confined ontology file and optionally loads it into the workspace;
requires `confirm=true` plus the server write-confirmation gate; read-only mode refuses the write).
Capability: `ontology:admin` + `filesystem:project:read` + `filesystem:project:write`.
Profile: `full` only.*

**Arguments**

Accepts all `preview_bridge_module` arguments (`bridge_ontology_iri` required) plus:

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `output` | string | yes | — | Project-relative destination file path. |
| `format` | string | no | inferred | Serialization format (`rdf_xml`, `turtle`, `owl_xml`, `manchester`, `functional`, `obo`). |
| `overwrite` | boolean | no | `false` | Allow overwriting an existing file. |
| `load_into_workspace` | boolean | no | `false` | Load the compiled bridge into the live Protégé workspace without switching active ontology. |
| `confirm` | boolean | yes | — | Must be `true` to write the bridge file. |

**Returns**

All `preview_bridge_module` fields plus:

- `output_path`: string — project-relative path written.
- `format`: string — wire serialization format used.
- `sha256`: string — SHA-256 digest of the verified serialized bytes.
- `bytes`: integer — serialized byte length.
- `round_trip_class`: string — verified round-trip class (`byte_for_byte` or `axiom_identical`).
- `loaded_into_workspace`: boolean — whether the compiled bridge was loaded into Protégé.
