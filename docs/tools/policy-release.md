---
title: "Project policy, QC gates & release"
parent: "Tools"
nav_order: 7
---


# Project policy, QC gates & release
{: .no_toc }

Discover, scaffold, validate, and update `.protege-mcp/project.yaml` policies, run strict reproducible
multi-stage or ad-hoc QC gates (`run_project_qc`), verify release
readiness (`run_release_gate`), assemble verified release bundles (`prepare_release`, with opt-in
RO-Crate/RDFC interoperability when configured), inspect, author, bridge, validate, and archive any
RO-Crate 1.0–1.3 (`inspect_crate`, `manage_crate`, `validate_crate` — with or without `project.yaml`),
and export redacted audit trails (`export_audit_log`).

Caller-selected filesystem paths require request-scoped project read/write capabilities and are confined
by the effective policy; project and release gates automatically verify module namespace ownership,
import cycles, and loaded import identity conflicts.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `get_project_policy`

Discover, return, and validate the effective project policy. An explicit local `policy_path` wins; otherwise the tool
walks from the active ontology document upward for `.protege-mcp/project.yaml`. It strictly parses YAML,
validates against the policy schema, applies deterministic defaults, and checks installed
required reasoners, CURIEs/regexes, referenced files, workspace bindings, project-root confinement,
and symlink escapes. Policy validation is project-scoped, so switching the active ontology does not
invalidate the policy solely because its IRI differs from `root_ontology`. With the
default preferences, no policy is a compatible interactive state: `policy_loaded=false` and
`path_mode=legacy_local_admin_unrestricted` are reported explicitly (pass `require_policy=true` to treat
an absent policy as `valid=false` with a structured `policy_not_found` error). When **Allow unrestricted
local-admin paths when no project policy is loaded** is disabled in Settings ▸ MCP, the same state
reports `path_mode=policy_required` and every caller-selected path or document URL is refused until a
policy loads (saves and sidecars derived from the already-open document still work). *Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `policy_path` | string | no | discovered | Explicit local `project.yaml`; no URL schemes. |
| `require_policy` | boolean | no | `false` | When `true`, report `valid=false` with `policy_not_found` if no policy is discovered. |

**Returns**

- `policy_loaded`: boolean; whether a file was selected.
- `valid`: boolean; schema, semantic, live-context, and path validation outcome.
- `discovery`: `explicit`, `discovered`, or `none`.
- `path_mode`: `policy_confined` (a policy governs paths), `legacy_local_admin_unrestricted` (no policy, compatibility preference on), or `policy_required` (no policy, compatibility preference off — caller-selected paths refused).
- `active_ontology_iri`: active ontology IRI, or null for an anonymous ontology.
- `policy_path` / `project_root`: resolved local paths when loaded.
- `policy_digest`: SHA-256 over canonical effective policy data (comments/key order do not change it).
- `plugin_version`: the policy's authored plugin version range.
- `policy`: effective policy object with deterministic defaults.
- `resolved_assets`: paths grouped as modules/invariants/SHACL/CQs/release output, optional RO-Crate
  interoperability metadata, and an existing SSSOM `mapping_store` (an absent sidecar is omitted until a
  mapping mutation creates it).
- `errors` / `warnings`: structured `{severity, code, path?, message}` validation issues.

---

## `write_project_policy`

Write, patch, or scaffold a `.protege-mcp/project.yaml` file. Pass exactly one of `yaml` (replace the
complete authored document), `patch` (recursive partial update), or `scaffold=true` (generate a commented,
schema-valid neutral starter policy without requiring RO-Crate metadata). Patch objects merge
recursively, arrays and scalars replace, and `null` removes a field. Only affected top-level sections are
rendered again, so comments, ordering, and bytes everywhere else are preserved. When patch mode finds no
policy, it builds the same neutral starter in memory, applies the patch, and publishes only after the
combined candidate validates. An invalid candidate leaves an existing policy unchanged, or leaves no
generated policy behind on a fresh project. The write is authorized
like every other file-writing tool (read-only mode, the confirm-write gate, the
`filesystem:project:write` capability, and canonical containment under `project_root`). The written
policy is validated immediately and the parsed outcome is returned.

`overwrite=false` (the default for `scaffold=true`) refuses an existing file with
`error_code: policy_exists` and writes nothing.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `yaml` | string | conditional | — | Complete authored policy YAML. Mutually exclusive with `patch` and `scaffold`. |
| `patch` | object | conditional | — | Recursive partial update for any policy field. Mutually exclusive with `yaml` and `scaffold`; scaffolds a starter internally when no policy exists. |
| `scaffold` | boolean | conditional | `false` | When `true`, generate a commented, schema-valid neutral starter `.protege-mcp/project.yaml` (with opt-in `interoperability` commented out). Mutually exclusive with `yaml` and `patch`. |
| `project_id` | string | no | derived | Optional project identifier used when `scaffold=true`. |
| `path` | string | no | `.protege-mcp/project.yaml` beside the document | Explicit project-relative or absolute policy path to write. |
| `overwrite` | boolean | no | `true` (`false` when `scaffold=true`) | Replace an existing file; otherwise an existing target is refused with `policy_exists`. |

**Returns**

- `written`: `true` when the policy landed, `false` on a refusal.
- `path`: the canonical path the policy was written to.
- `project_id`: identifier written when `scaffold=true`.
- `bytes`: the size in bytes of the written file.
- `sha256`: the SHA-256 of the written bytes.
- `policy_loaded`: whether the written policy file was read back.
- `valid`: validation verdict of the written policy.
- `policy_digest`: canonical digest of the effective policy.
- `plugin_version`: its authored plugin version range.
- `errors`: structured validation errors.
- `warnings`: non-fatal validation issues.
- `update_mode`: `replace`, `patch`, or `scaffold`.
- `preserved_existing_content`: `true` when patching an existing policy; `false` for a fresh scaffold or replacement.
- `created_from_template`: `true` when `scaffold=true` or patch mode created a starter internally because no policy existed.
- `root_artifact`: saved ontology artifact path when `scaffold=true`.
- `metadata_path`, `metadata_created`: returned for scaffold and fresh-project patch writes.
- `external_catalog_imports`, `recommended_project_root`: optional catalog-boundary diagnostics when `scaffold=true`.
- `validation_hint`: review guidance when `scaffold=true`.
- `error_code`: `policy_exists` when overwrite is refused, `policy_invalid` when validation rejects
  a candidate, or `policy_changed` when the source changed while a patch was being prepared. None of
  these cases modifies the existing file.
- `note`: an explanation or review reminder.

---

## `run_project_qc`

Execute the effective policy as a strict gate. Policy-referenced invariant globs are expanded in sorted,
deduplicated order; multiple SHACL graphs are unioned without using Jena's URL resolver; the configured CQ
convention/path is loaded fail-closed. Every `validation.required_stages` entry must run against the one
captured ontology revision. Every stage reads one private, no-network copy; one configuration-equivalent
private reasoner supplies the logical verdict and any requested inferred query graph.
The bounded non-executing `rules` stage is always included: an empty rule corpus passes, while a non-empty
SWRL corpus fails closed when no exact reviewed reasoner profile is available. Policy configuration decides
which other stages are required; `rules` is automatically required for project-QC gating on both live and
headless surfaces and is never silently omitted from the report.
The policy's required reasoner is compared against the selection captured at the snapshot boundary with
the shared reasoner-reference resolution rule (see `set_reasoner`): a version-less policy name such as
`HermiT` matches the installed `HermiT 1.4.3.456`, while a full display name pins the exact version.
The governance stage also evaluates policy label-language/preferred cardinality, definition
presence/language/datatype/placeholder, lifecycle status/replacement, and waiver rules against that snapshot.
The `structural` stage evaluates the built-in structural checks plus opt-in modeling
quality smells when `validation.structural.include_quality_smells: true` (or `include_quality_smells=true`),
or individual smells configured in `validation.structural.severity_overrides` (and not listed in `disabled`);
see [QC checks & smells](qc-checks.html) for the full catalog of what every QC stage detects.
A live waiver suppresses only its matching rule/focus and remains visible; an expired waiver is itself a finding.
A completed policy violation is `gate=fail`; invalid configuration, wrong/
unavailable reasoner, classification failure/timeout, malformed asset, inference degradation, or a skipped/
errored required stage is `gate=error` and takes precedence over a separate failure. *Read-only.*
The `provider_evidence` stage is recognized by the strict policy workflow on every QC surface.
The external-provider executors serve the explicit external-term tools; they do not make provider evidence an
automatic QC stage. Requiring `provider_evidence` therefore fails closed with
`provider_evidence_unavailable` on the current execution surfaces. It is never scheduled by default.
When invoked with ad-hoc stage arguments (`stages`, `required_stages`, `owl_profile`, `invariants`,
`shacl_shapes`/`shacl_shapes_path`, or inline governance options) and no `policy_path`, `run_project_qc`
executes the same isolated multi-stage QC pipeline without requiring a checked-in `project.yaml`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `policy_path` | string | no | discovered | Explicit local policy path. |
| `stages` | array | no | — | Ad-hoc QC stages (`reasoner`, `profile`, `governance`, `structural`, `invariants`, `cqs`, `shacl`) when running without `policy_path`. |
| `required_stages` | array | no | — | Ad-hoc stages that must complete without skipping. |
| `error_on_missing_required` | boolean | no | false | Treat missing required ad-hoc stages as `gate=error`. |
| `fail_on` | string | no | `error` | Ad-hoc gate severity: `none` \| `warn` \| `error`. |
| `owl_profile` | string | no | `DL` | Ad-hoc OWL 2 profile (`DL`, `EL`, `QL`, `RL`, or `none`/`Full`). |
| `invariants` | array | no | — | Ad-hoc SPARQL invariants (`SELECT`/`ASK` forbidden patterns). |
| `shacl_shapes` / `shacl_shapes_path` | string | no | — | Ad-hoc SHACL shapes graph (inline Turtle or local file path). |
| `required_namespaces` / `iri_pattern` / `required_annotations` / `check_ownership` | mixed | no | — | Inline governance stage controls. |
| `timeout_ms` | integer | no | 120000 | Time budget for ad-hoc isolated stages. |
| `limit` | integer | no | 25 | Samples per stage (0–10000). |
| `graph_mode` | string | no | `auto` | CQ/SHACL graph mode: `auto` \| `asserted` \| `entailed` \| `both`. |
| `obfuscate` | boolean | no | false | Strip private ABox/instance values, literals, and local paths from reports while preserving CQ IDs, texts, counts, and verdicts. |
| `include_quality_smells` | boolean | no | policy (`false`) | Override `validation.structural.include_quality_smells` to evaluate all opt-in deterministic modeling quality smells (honoring `disabled` and `severity_overrides`). |
| `parallel` | integer | no | `1` | Worker concurrency (`1`–`64`, bounded to available CPUs, max `16`) for running independent post-reasoning stages (`invariants`, `cqs`, `shacl`, `test_suites`, `conflict_suites`) and validation suites in parallel with deterministic report ordering. |
| `report_formats` | array | no | `[]` | Optional single-run report renderings attached under `reports` (`json`, `markdown`, `junit`, `sarif`) projected from the same QC result without re-running stages. |

**Returns**

- `gate`: `pass`, `fail`, or `error`.
- `policy_loaded`, `plugin_version`, `policy_digest`, `project_id`, `policy_path`, `project_root`.
- `semantic_fingerprint`: fingerprint of the exact shared ontology snapshot.
- `rdf_dataset_fingerprint`, `rdf_dataset_identity`: W3C RDFC-1.0 + SHA-256 identity of the asserted
  root ontology RDF dataset, plus the selected RO-Crate/profile/canonicalization coordinates. This is
  distinct from the editor/revision-oriented `semantic_fingerprint`.
- `fingerprint_stability`, `release_stable`, `fingerprint_warnings`: cross-restart guarantee; anonymous
  individuals explicitly degrade the digest to a same-session token.
- `reasoner`: the reasoner selected at the shared-snapshot boundary.
- `required_stages`, `stages_ran`, `stages_skipped`, `fail_on`, and `stages` (each includes `required` and
  strict `status`). Gating stage details include `identity_digest`, a SHA-256 identity over the complete
  finding set used for baseline attribution even when public examples are capped.
- `details`: normalized gate metadata — `{fail_on, missing_required_stages?}`. A completed reasoner stage's details include `reasoner_configuration` with requested and
  runtime-exposed configuration and caveat fields.
- `findings`: common finding objects with `id`, `source`, `severity`, `message`, `focus_iri`, `axiom`, `path`,
  `rule_id`, `waiver`, and optional validator `details`.
- `artifacts`: checksum artifact references (empty until release/report artifacts are requested).
- `reports`: optional map of format (`json`, `markdown`, `junit`, `sarif`) → rendered report string, present when `report_formats` is requested.
- `snapshot_consistent`: `true` when the complete gate evaluated the single captured revision snapshot.
- `validation_snapshot`: `{mode, same_snapshot, semantic_fingerprint, closure_fingerprint, stages}`. `mode` is
  `isolated`; `stages` names every stage (including `reasoner`) that completed on that copy. A policy or asset
  error detected before capture reports `mode=none`, `same_snapshot=false`, and
  `closure_fingerprint=null`.
- `resolved_assets`: exact policy assets used.
- `surface`: `run_project_qc`.
- `errors`: structured policy/configuration errors when validation cannot start.

---

## `run_release_gate`

Read-only release gate. It runs the full `run_project_qc` gate and then the release-only checks, and
reports exactly what `prepare_release` *would* produce — writing nothing. On top of QC it verifies:
**import provenance** — under `network=deny` (the default) every closure member must be backed by an
authorized local file, otherwise an `imports.remote_backed` error is raised (`network=allow` keeps the
members but records a `network_caveat` instead, and never overrides a policy network deny); the **version
IRI** when `release.require_version_iri` is set; a **verified serialization round trip** in
`release.format` (the same round-trip machinery as `save_ontology verify_round_trip=true`) when
`release.require_clean_round_trip` is set; **fingerprint stability** (a `session_only` fingerprint blocks
a reproducible manifest); and an optional **baseline** comparison (asserted-axiom diff only — inferred
baseline diff is deferred). The gate is `error > fail > pass`. Timestamps read `PREVIEW`, never the wall
clock; `prepare_release` stamps the real `created_at`. *Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `policy_path` | string | no | discovered | Explicit local policy path. |
| `network` | string | no | `deny` | Provenance posture: `deny` (a non-local closure member is an `imports.remote_backed` error) or `allow` (kept as a recorded `network_caveat`). |
| `baseline_manifest` | string | no | none | Path to a prior release `manifest.json` to compare against (asserted diff only). Read with project containment. |
| `limit` | integer | no | 50 | Samples/findings per stage and in the report excerpt (0–10000). |

**Returns**

- `gate`: `pass`, `fail`, or `error` (`error > fail > pass`).
- `semantic_fingerprint`: fingerprint of the exact shared ontology snapshot.
- `required_stages`, `stages`, `findings`: the aggregated core gate — the QC stages plus a synthetic
  required `release` stage carrying the release-specific findings (`imports.remote_backed`,
  `release.version_iri_missing`, `release.round_trip_failed`, `release.fingerprint_unstable`,
  `release.lossy_format`, `release.snapshot_changed`, `release.baseline_invalid`,
  `release.license_unavailable`).
- `network`: the canonical effective request control (`deny|allow`).
- `resolved_imports`: always present — every closure member as `{ontology_iri, version_iri, document,
  source_type, backed_by}`, where `backed_by` is `local_file` for a `file:` document and otherwise the
  source type (`remote`, `memory`, …).
- `network_caveat`: present only when remote-backed members were downgraded under `network=allow`.
- `version_iri`: the active ontology's version IRI (or `null`).
- `round_trip`: `{clean, format}` (plus `skipped`/`reason`/`error` when the round trip did not run or
  was not exact).
- `baseline`: `{compared, status, …}` — `not_compared` when no baseline was given; otherwise every
  recorded artifact's digest/byte length is verified before the asserted diff, and the diff parses the
  **exact verified bytes** (never a re-read of the path). A requested baseline that is malformed,
  oversized, escaping, missing, or mismatched fails the release gate closed. A compared baseline also
  reports `unresolved_imports` — the baseline document's `owl:imports` that could not resolve under the
  network-denied load (mirrored as `left_document_unresolved_imports` in `reports/diff.json`).
- `manifest_preview`: the would-be `manifest.json` map, or
  `{manifest_available: false, reason}` when the fingerprint is unstable or the serialization failed.
- `reports_preview`: `{markdown (bounded excerpt), formats: [json, markdown, junit, sarif]}`.

---

## `prepare_release`

Produce the release bundle once `run_release_gate` passes. It re-runs the full release gate and, only on
`gate=pass`, computes the verified ontology serialization, the `manifest.json`, the four reports
(`reports/qc.json`, `reports/qc.md`, `reports/qc.xml`, `reports/qc.sarif`), the opt-in RO-Crate
`ro-crate-metadata.json` when the policy declares `interoperability`, `reports/diff.json` when a baseline
is given, and the opt-in policy artifact `release.include_mappings` (copies the canonical SSSOM store)
when enabled in `.protege-mcp/project.yaml`. A gate that does not pass is
refused with structured findings and **no writes**. **Dry run by default:** `dry_run=true` returns the
manifest, reports, and optional crate content inline (bounded) and writes nothing. `dry_run=false` honors
Protégé's **read-only** mode and the **confirm-writes** gate, then writes every artifact atomically into
the output directory via the containment-enforcing artifact store, each with its `sha256` recorded in the
manifest. Output is deterministic except for the declared `created_at`. **No network access is ever
performed.**

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `policy_path` | string | no | discovered | Explicit local policy path. |
| `network` | string | no | `deny` | Provenance posture (see `run_release_gate`). |
| `baseline_manifest` | string | no | none | Prior release `manifest.json` to diff against; written as `reports/diff.json`. |
| `dry_run` | boolean | no | `true` | When `true`, compute and return every artifact inline but write nothing. |
| `created_at` | string | no | — | ISO-8601 UTC timestamp stamped into the manifest and crate. When omitted and `dry_run=false`, the system clock is read once; a dry run uses a `PREVIEW` placeholder. |
| `output_dir` | string | no | policy `release.output_dir` | Release output directory, resolved with project containment — artifacts can never escape it. |
| `limit` | integer | no | 50 | Samples/findings per stage and in the report excerpt (0–10000). |

**Returns**

- `prepared`: `true` on a committed write, `false` on a dry run or a refused gate.
- `dry_run`: echoes the requested mode.
- `gate`: `pass`, `fail`, or `error`; a non-`pass` gate is refused with no writes.
- `network`: the canonical effective request control.
- `output_dir`: the resolved release output directory (committed writes only).
- `created_at`: the timestamp stamped into the manifest and crate (committed writes and dry runs).
- `artifacts`: each artifact as `{path, sha256, bytes}` — the would-be set on a dry run, the written set
  on a commit, empty on a refusal.
- `manifest`, `reports`, `ro_crate`: the manifest map, bounded report content, and RO-Crate content
  returned inline on a dry run.
- `findings`, `stages`: the aggregated release gate findings and stages, surfaced on a refusal.

---

## `inspect_crate`

{: .note }
> The RO-Crate tools (`inspect_crate`, `manage_crate`, `validate_crate`) support **RO-Crate 1.0–1.3**
> (`ro-crate-metadata.jsonld` for 1.0; `ro-crate-metadata.json` for 1.1–1.3; `manage_crate` defaults
> to `1.2` for new crates, while `project.yaml` defaults to `1.1` for broad compatibility) and never
> dereference remote `@context` or profile IRIs (bounded at 4 MiB, 20,000 entities, 100 nesting levels).
> Normative ontology specs: [Ontology Project RO-Crate Profile 0.9](../profiles/ontology-project/0.9/),
> [Ontology Release RO-Crate Profile 0.9](../profiles/ontology-release/0.9/), and the
> [`pmcp:` extension vocabulary](../terms/ontology/).

Inspect an existing RO-Crate from a local directory, metadata JSON/JSONLD file, `.zip`/`.crate.zip`
archive, or RFC 8493 BagIt-ZIP archive. Returns version, root Dataset metadata, detached/non-`./`
root status, `@context` entries, declared profiles, entity type counts, local/directory/remote Data
Entities with existence checks, provenance `Action` summaries, ontology summaries, optional filtered
`@graph` entities, and optional drift against the active ontology. Works with or without
`.protege-mcp/project.yaml`. *Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `crate_path` | string | no | project root / active ontology dir | Path to a crate root directory, metadata file, `.zip`, or BagIt-ZIP archive. |
| `policy_path` | string | no | discovered | Optional local `project.yaml` used only for default crate root resolution. |
| `include_graph` | boolean | no | `false` | Include matching `@graph` entities under `entities` (bounded by `limit`). |
| `entity_ids` | array | no | — | Specific `@id` values to return in full under `entities`. |
| `entity_type` | string | no | — | Optional `@type` filter for returned `entities`. |
| `limit` | integer | no | `100` | Maximum data entities and `@graph` entities returned (1–1000). |

**Returns**

- `found`, `source_type` (`directory`, `metadata_file`, `zip`, `bagit_zip`, or `missing`), `crate_path`, `crate_root`, `metadata_path`.
- `ro_crate_version`, `root_id`, `detached`, `context`, `profiles`, `root`, `main_entities`.
- `entity_count`, `duplicate_id_count`, `missing_id_count`, `entity_type_counts`, `data_entities`, `actions`, `ontologies`.
- `entities`, `entities_truncated` (when requested via `include_graph`, `entity_ids`, or `entity_type`).
- `drift` (emitted only when the crate tracks an ontology snapshot/profile), `warnings`.

---

## `manage_crate`

Create, iteratively update, enrich from OWL ontologies, preview, persist, and optionally package any
RO-Crate 1.0–1.3 archive (plain `.zip` or RFC 8493 `bagit-zip`) independently of `project.yaml`.
Supports arbitrary `@context` extensions (external URLs, prefix maps, inline terms), multiple
declared profiles, arbitrary `mainEntity` and root `@id`/types (including detached/OCFL/ARK crates),
open `@graph` entity upsert/remove CRUD, local files and recursive nested directory `Dataset` trees
with per-path role metadata and SHA-256 digests, remote Data Entities, OWL vocabulary → `@context`
binding (`bind_ontology_vocabulary`), optional Ontology Project/Release packaging overlay
(`ontology_overlay`, with `qc_mode` session QC reuse/run/skip), and OWL ABox or SPARQL `CONSTRUCT`
→ `@graph` projection (`project_abox`). Preview by default (`write=false`); `write=true` atomically
persists metadata and universal `ro-crate-preview.html` (and optional archive) after self-validation.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `crate_path` | string | no | project root / active ontology dir | Crate root directory (or metadata file path). Works without `project.yaml`. |
| `policy_path` | string | no | discovered | Optional local `project.yaml` overlay for defaults and QC when `ontology_overlay` is used. |
| `mode` | string | no | `upsert` | `upsert` updates an existing crate in place (or creates a new one); `replace` starts fresh. |
| `ro_crate_version` | string | no | existing / `1.2` | RO-Crate version: `1.0`, `1.1`, `1.2`, or `1.3`. |
| `root_id` | string | no | `./` | Root Dataset `@id` (supports detached `arcp://`, `ark:`, `https://` roots). |
| `root_types` | array | no | `["Dataset"]` | Root Dataset `@type` list (always retains `Dataset`). |
| `created_at` | string | no | today (UTC) | ISO-8601 date/timestamp stamped as `datePublished`. |
| `add_contexts` / `remove_contexts` | array | no | — | External context URLs or inline JSON-LD prefix/term mapping objects to add or remove. |
| `profiles` / `replace_profiles` | array / boolean | no | — | Profile specs (`{id, name?, version?, description?, types?}`) for root `conformsTo`. |
| `main_entity` | string \| null | no | omitted | Root `mainEntity` `@id`, or `null` to clear. |
| `root_properties` | object | no | — | Arbitrary JSON-LD properties merged onto root `Dataset` (`null` removes a key). |
| `upsert_entities` / `merge_entities` | array / boolean | no | `[]` / `true` | Open `@graph` entities to insert/update (`merge_entities=false` replaces by `@id`). |
| `remove_entities` / `prune_references` | array / boolean | no | `[]` / `true` | Entity `@id`s to remove (optionally pruning references in `hasPart`/`mentions`/`mainEntity`). |
| `attach_paths` | array | no | `[]` | Local files, nested directories (`recursive: true`), or remote URI Data Entities with optional per-path metadata. |
| `bind_ontology_vocabulary` | boolean \| object | no | — | Bind declared prefixes (and optionally local class/property terms) from the active OWL ontology into `@context`. |
| `ontology_overlay` | boolean \| object | no | — | Apply the Ontology Project/Release overlay (`pmcp:` metrics, header metadata, bound modules, QC `AssessAction`). |
| `project_abox` | object | no | — | Project OWL ABox individuals (`individuals`, `class_iri`, or `sparql_construct`) into `@graph` entities. |
| `write` / `write_preview` | boolean | no | `false` / `true` | Persist metadata and universal `ro-crate-preview.html` after self-validation. |
| `archive_path` / `archive_format` | string | no | — / `zip` | Optional crate-relative `.zip`/`.crate.zip` output (`zip` or `bagit-zip`). |

**Execution precedence & bridging options**

`manage_crate` applies operations in deterministic order — `@context`/`bind_ontology_vocabulary` → `profiles` → `ontology_overlay` → `project_abox` → `upsert_entities` → `attach_paths` → `root_properties`/`main_entity` — so explicit caller values always override derived ontology defaults.

- `ontology_overlay` accepts `true` or `{enabled?, root_artifact?, profile?: "project"|"release"|"none", set_main_entity?, qc_mode?: "auto"|"run"|"skip", description?, module_descriptions?, override_descriptions?, metadata?: {title, description, version, license, creator, publisher, maintainer, keywords, url, contact_point, doi, citation, funder, is_based_on, same_as}}`. `metadata` supplies fallbacks only when the corresponding annotation is absent from the active OWL header; use `root_properties` or `upsert_entities` to override existing header values.
- `bind_ontology_vocabulary` accepts `true` or `{prefixes?, include_imports?, include_terms?, term_limit?}`.
- `project_abox` accepts `{individuals?, class_iri?, sparql_construct?, include_imports?, link_to_root?: "mentions"|"hasPart"|"none", limit?}`.
- `attach_paths` accepts plain crate-relative path strings, remote URIs, or `{path, types?, name?, description?, encoding_format?, additional_type?, about?, conforms_to?, properties?, recursive?, include_in_has_part?, parent_dataset_id?}`. Local files automatically receive `contentSize` and `wfrun:sha256`.

**Returns**

- `valid`, `ro_crate_version`, `root_id`, `detached`, `crate_root`, `metadata_path`, `profiles`.
- `entity_count`, `attached_count`, `metadata`, `file_integrity`.
- `bound_prefixes`, `bound_terms`, `projected_entity_count`, `projected_entity_ids`, `projection_truncated`.
- `snapshot_hash`, `qc_status`, `qc_source`, `qc_decision_required`, `review_required`, `qc_cache_state`, `available_qc_modes`.
- `metadata_gaps`, `validation_issues`, `warnings`.
- `wrote`, `written`, `archive`, `archive_preview`.

---

## `validate_crate`

Validate a RO-Crate (directory, metadata JSON/JSONLD file, `.zip`, or BagIt-ZIP archive) offline
across composable layers: base RO-Crate 1.0–1.3 rules, local file/directory existence and SHA-256
digest verification (skipping remote URI entities), optional SHACL profile validation over the
offline-expanded RDF graph for any community or custom profile, optional active OWL ontology term
declaration checks, and optional Ontology Project profile validation. *Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `crate_path` | string | no | project root / active ontology dir | Path to a crate directory, metadata file, `.zip`, or BagIt-ZIP archive. |
| `policy_path` | string | no | discovered | Optional local `project.yaml` for default resolution or project profile check. |
| `ro_crate_version` | string | no | auto-detected | Optional expected RO-Crate version override (`1.0`, `1.1`, `1.2`, or `1.3`). |
| `strict_files` | boolean | no | `true` | Check local File/Dataset existence and SHA-256 checksums. |
| `shacl_shapes` / `shacl_shapes_path` | string | no | — | Inline or local SHACL shapes for offline profile validation over expanded RDF. |
| `check_ontology_terms` / `include_ontology_imports` | boolean | no | `false` / `true` | Verify `@graph` types/properties in active OWL ontology namespaces are declared. |
| `check_project_profile` | boolean | no | `false` | Also run strict Ontology Project RO-Crate Profile validation against `project.yaml`. |
| `limit` | integer | no | `50` | Maximum SHACL findings to return (1–1000). |

**Returns**

- `valid`, `source_type`, `crate_path`, `ro_crate_version`, `root_id`, `detached`, `profiles`.
- `base_validation`, `file_integrity`, `shacl_validation`, `ontology_validation`, `project_profile_validation`.
- `warnings`, `review_required`.

---

## `export_audit_log`

Explicitly export the active project's local audit history. Runtime events remain in separate owner-only
JSON Lines streams below `~/.protege-mcp/audit/<project-hash>/`; the tool reads those streams under the
project lock, validates their envelopes and permissions, re-redacts every event, sorts deterministically by
timestamp/workspace/sequence/event ID, and writes one project-contained JSONL artifact. Events carry the
authenticated client/provider and effective capabilities, operation and target, gate/change summary,
change-set or policy confirmation references, and a committed release's manifest link. They do **not**
carry bearer tokens, raw credentials, prompts, attachments, arbitrary request bodies, or ontology content.

The export is bounded to 16 MiB of source data, 1,000 streams, and 20,000 events. A non-regular, symlinked,
malformed, duplicate-key, trailing-token, oversized, or non-owner-only source is refused. Dry-run is the
default and writes nothing. A committed export requires a valid discovered policy, `server:admin`,
`filesystem:project:read`, and `filesystem:project:write`, then applies the live read-only and
confirm-each-write gates. The output is restricted to the dedicated
`.protege-mcp/audit-export*.jsonl` namespace, so it cannot overwrite an ontology, policy, lock, or release
artifact, and uses the same containment-enforcing atomic writer as release evidence.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `dry_run` | boolean | no | `true` | Report the intended output without writing. Pass `false` to export after confirmation. |
| `output` | string | no | `.protege-mcp/audit-export.jsonl` | Dedicated project-relative `.protege-mcp/audit-export*.jsonl` file. Absolute paths, escapes, and other filenames are refused. |

**Returns**

- `exported`: `true` only after the artifact is written.
- `dry_run`: echoes the requested mode.
- `path`: intended path on a dry run, canonical written path on a commit.
- `sha256`, `bytes`: written artifact digest and size (committed export only).
- `event_count`, `source_count`: merged event and stream counts (committed export only).
