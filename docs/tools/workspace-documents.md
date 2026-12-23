---
title: "Workspace, metadata & imports"
parent: "Tools"
nav_order: 6
---


# Workspace, metadata & imports
{: .no_toc }

Tools for managing loaded ontology documents, saving and gathering workspace files, editing ontology
headers (IRI/version, prefixes, ontology annotations, `owl:imports`), transferring or merging axioms
across modules, extracting locality modules, inspecting import graphs and framework conflicts, writing
OASIS catalogs, and pinning offline import locks.

Every caller-selected or implicit local path on these tools is authorized against the request-scoped
filesystem capabilities and effective project root. Remote sources require `network:access` plus
`network.default: allow`; import dereference uses the stricter `imports.network` override and host
allowlist. Existing local workspace/catalog mappings remain usable with network denied when their
resolved documents pass project filesystem authorization. Direct `file:` imports are confined and
canonicalized; nested `jar:` document/import sources are refused.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `load_ontology`

Loads an OWL ontology document from a local path or document IRI/URL into the current Protégé workspace and makes the loaded ontology active. Unlike `merge_ontology_document`, this keeps the document as its own loaded ontology instead of copying its contents into the previous active ontology. GitHub blob URLs are converted to `raw.githubusercontent.com` URLs automatically, and the document is fetched off the UI thread so a slow remote fetch does not freeze Protégé. A sibling `catalog-v001.xml` next to a local-file document first resolves its imports to local files (offline), like Protégé's own File ▸ Open.

Missing imports use the backward-compatible `warn` mode by default: parsing succeeds and the missing IRIs are returned. Set `missing_imports=error` for a strict project/release load; any missing import aborts before the parsed ontology is attached to the workspace. File/http documents already loaded in the workspace are reused as resolution hints, while a sibling catalog remains the reproducible project source of truth; untitled in-memory ontologies cannot satisfy a strict document load. `silent` is available only as an explicit interactive choice and continues without returning the missing IRIs. When `network=deny` (or policy denies network) coincides with `missing_imports=warn` or `silent`, remote or redirect-blocked imports from a local document are recorded in `unresolved_import_details` with `reason` (`network_denied` or `redirect_blocked`) alongside `catalog_stub` guidance for `write_catalog` instead of aborting the local load; `missing_imports=error` and `lock_mode=required` stay strictly fail-closed. Pass `reload=true` to refresh an already-open ontology cleanly from disk (with unsaved dirty edits rejected by `dirty_ontology` unless `force=true`), or pass `keep_active=true` to bring an imported document into the workspace without changing your current edit target.

*Mutating (not undoable)* — a load is not an `applyChange` edit, so it does NOT join the shared undo stack and `undo_change` cannot revert it. It is still gated by the read-only / confirm-each-write preference switch.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | no (required unless `reload=true`) | active document | Local file path, `file:` IRI, http(s) document IRI, or GitHub blob URL. May be omitted when `reload=true` to reload the active ontology from its current document. |
| `keep_active` | boolean | no | `false` | Keep the current active ontology instead of switching to the loaded document. Use this to resolve an unresolved import without losing your edit target. |
| `connection_timeout_ms` | integer | no | `15000` | Remote document connection timeout. |
| `missing_imports` | string | no | `warn` | `warn` reports and continues; `error` fails before changing the workspace; `silent` continues without reporting missing IRIs. |
| `network` | string | no | — | Request-level network control, composed most-restrictive-wins with the project policy: `deny` refuses every remote fetch this load would need (the root document and each import) with an explicit error attributed to `request network=deny`; `allow` abstains and never overrides a policy deny, an invalid policy, a missing `network:access` capability, or a restricted no-policy state. |
| `lock_mode` | string | no | `ignore` | Verify the TO-BE-LOADED closure's coordinates and SHA-256 hashes BEFORE the workspace is mutated. The lockfile resolves against the loaded document (beside-document `imports.lock.json`; the policy-declared lockfile when the loaded document is the project's resolved root artifact). `verify` skips cleanly with a note when no lockfile exists; `required` refuses the load in that state. A mismatch refuses the load and changes nothing. |
| `reload` | boolean | no | `false` | When `true` and an ontology matching the loaded `OWLOntologyID` (or document IRI when anonymous) is already open, unload the stale in-memory copy and replace it cleanly from the source document. |
| `force` | boolean | no | `false` | When `true` with `reload=true`, discard unsaved in-memory edits on the reloaded ontology without saving; dirty ontologies fail with `dirty_ontology` otherwise. |

**Returns**

- `loaded_document`: string — the normalized source that was loaded.
- `loaded_ontology`: string — label of the loaded primary ontology (IRI plus optional version, or `(anonymous ontology)`).
- `loaded_axioms`: number — axiom count of the loaded primary ontology.
- `active_ontology`: string — label of the ontology that is active after the load.
- `kept_active`: boolean — whether the prior active ontology was retained as the edit target.
- `reloaded`: boolean — whether an existing loaded ontology was replaced in place (`reload=true`).
- `forced`: boolean — whether `force=true` was supplied.
- `dirty_discarded`: boolean — whether unsaved in-memory edits were discarded during a forced reload.
- `document_iri`: string (optional) — the primary ontology's document IRI, when known.
- `active`: object — counts for the now-active ontology: `{axioms, logical_axioms, direct_imports, ontology_annotations}`.
- `added_ontologies`: number — ontologies moved into the workspace by this load.
- `already_loaded`: number — ontologies in the parsed closure that were already open.
- `workspace_ontologies`: number — total ontologies now in the workspace.
- `missing_imports_mode`: string — effective `warn`, `error`, or `silent` policy (`error` only returns an error result when an import is missing).
- `resolved_imports`: array of import-edge objects identifying every declaration resolved while loading, including source/target ontology and document IRIs, depth, and local/remote source type.
- `unresolved_imports`: array of strings — import IRIs that could not load; empty in explicit `silent` mode.
- `unresolved_import_details`: array of objects (optional) — per-import records `{iri, reason, ...}` for missing (`"missing"`) or blocked (`"network_denied"` / `"redirect_blocked"`) imports when network blocking occurs under `warn`/`silent`.
- `catalog_stub`: object (optional) — generated when remote/redirected imports were blocked under `warn`/`silent`, containing `{tool: "write_catalog", mappings, catalog_xml}` to help create offline local mappings.
- `import_lock_verification`: object (only with `lock_mode=verify|required`) — the pre-load lock comparison: on a match `{valid, path, sha256, entry_count, errors, missing_entries, extra_entries, mismatched_entries, lockfile_source}` (plus `lockfile_note` when `lockfile_source` is `beside_document`, stating that a non-policy-pinned lockfile attests accident-safety, not tamper-evidence); when `verify` found no lockfile, `{verified: false, skipped: true, path?, lockfile_source, note}`.
- `note`: string — reminder that loading is not on the undo stack.

On invalid input (unreadable source, parse failure) the call fails with an error object of the form `{error: "..."}`. A `lock_mode` mismatch — or `lock_mode=required` with no lockfile — refuses the load the same way, before anything is attached to the workspace.

**Example**

```json
{
  "source": "https://example.org/ontologies/upper.owl",
  "keep_active": true,
  "connection_timeout_ms": 30000,
  "missing_imports": "error"
}
```

---

## `close_ontology`

Unloads a loaded ontology from the Protégé workspace cleanly without restarting Protégé. Targets the active ontology unless `ontology_iri` is supplied. Dirty-state, import-dependency, and last-ontology guards apply fail-closed: unsaved edits fail with `dirty_ontology` unless `force=true`, closing an ontology imported by another loaded ontology fails with `ontology_imported` unless `force_imported=true`, and closing the sole remaining open ontology fails with `last_ontology_open` (use `load_ontology(reload=true)` instead to refresh a single open ontology in place).

*Mutating (not undoable)* — closing an ontology is a workspace lifecycle change and does not join the shared undo stack (`undo_change` cannot revert it); gated by the read-only / confirm-each-write preferences.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `ontology_iri` | string | no | active ontology | Ontology IRI or version IRI of the loaded ontology to close (see `list_ontologies`). |
| `force` | boolean | no | `false` | When `true`, discard unsaved in-memory edits without saving. |
| `force_imported` | boolean | no | `false` | When `true`, unload the ontology even if another loaded ontology imports it (leaving that importer's closure unresolved). |

**Returns**

- `closed`: boolean — `true` when the ontology was unloaded.
- `closed_ontology_iri`: string — label/IRI of the closed ontology.
- `active_ontology_iri`: string — label/IRI of the active ontology remaining in the workspace.
- `remaining_count`: integer — number of loaded ontologies remaining in the workspace.
- `was_active`: boolean — whether the closed ontology had been the active edit target.
- `forced`: boolean — whether `force=true` was supplied.
- `dirty_discarded`: boolean — whether unsaved in-memory edits were discarded (`dirty && force`).
- `affected_importers`: string array (optional) — loaded ontologies whose imports closure depended on the closed ontology when `force_imported=true`.
- `warning`: string (optional) — warning when unloading an imported ontology leaves an importer's closure unresolved.
- `note`: string — reminder that closing is not on the undo stack.

If `ontology_iri` does not match any open ontology (`not_found`), the target has unsaved edits without `force=true` (`dirty_ontology`), another loaded ontology imports it without `force_imported=true` (`ontology_imported`), or only one ontology is open (`last_ontology_open`), a structured error is returned before changing workspace state.

**Example**

```json
{
  "ontology_iri": "https://example.org/scratch-module",
  "force": false
}
```

---

## `set_active_ontology`

Selects which already-loaded ontology is the ACTIVE edit target (every edit tool writes to the active ontology), resolving by ontology IRI or version IRI (see `list_ontologies`). Unlike `load_ontology` it loads or fetches nothing — it just switches focus among ontologies already in the workspace, for example back to your module after `load_ontology` brought an imported ontology into the workspace.

*Mutating (not undoable)* — switches the active-ontology focus and fires an active-ontology-changed event; not an `applyChange` edit, so it is not on the undo stack.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `ontology_iri` | string | yes | — | Ontology IRI or version IRI of a loaded ontology (see `list_ontologies`). |

**Returns**

- `active_ontology`: string — label of the ontology now active.
- `changed`: boolean — whether the active ontology actually changed (false if it was already active).
- `axioms`: number — axiom count of the target ontology.
- `logical_axioms`: number — logical-axiom count of the target ontology.
- `direct_imports`: number — number of direct import declarations on the target ontology.

If no loaded ontology matches the reference, an error object `{error: "No loaded ontology matches '...'. See list_ontologies ..."}` is returned.

**Example**

```json
{
  "ontology_iri": "https://example.org/mymodule"
}
```

---

## `create_ontology`

Creates a brand-new empty ontology in the workspace and makes it the active edit target (so `preview_change_set` / `apply_changes` / `create_*` write into it). Give its `ontology_iri` and optionally a `version_iri`. Pass `path` to bind it to a file now (so an argument-less `save_ontology` writes there, and `write_catalog` has a folder); otherwise it stays untitled until you `save_ontology` with a path. Use this to start a new module before adding imports/axioms — `set_ontology_id` changes an existing ontology's id, whereas this mints a new one.

*Mutating (not undoable)* — creating an ontology is not on the undo stack (`undo_change` cannot revert it). It is gated by the read-only / confirm-each-write switch.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `ontology_iri` | string | yes | — | IRI of the new ontology. |
| `version_iri` | string | no | — | Optional version IRI. |
| `path` | string | no | — | Optional file path to bind the new ontology to (e.g. `/tmp/mymodule/MyModule.rdf`). |
| `keep_active` | boolean | no | `false` | Keep the current active ontology instead of switching to the new one. |

**Returns**

- `created_ontology`: string — label of the newly minted ontology (IRI plus optional version).
- `active_ontology`: string — label of the ontology that is active after the call.
- `kept_active`: boolean — whether the prior active ontology was retained as the edit target.
- `document_iri`: string (optional) — the bound document IRI, present only when a `path` was given.
- `workspace_ontologies`: number — total ontologies now in the workspace.
- `note`: string — reminder that the new ontology is not on the undo stack.

If the new id collides with a loaded ontology, or the target directory cannot be created, an error object `{error: "..."}` is returned.

**Example**

```json
{
  "ontology_iri": "https://example.org/mymodule",
  "version_iri": "https://example.org/mymodule/1.0.0",
  "path": "/tmp/mymodule/MyModule.rdf"
}
```

---

## `save_ontology`

Save the active ontology to disk. With no arguments it writes to the ontology's existing document; a
never-saved (untitled) ontology has no file yet, so pass `path` to choose one (save-as). The
serialization format is inferred from the file extension (`.ttl` / `.turtle`, `.owl` / `.rdf` / `.xml`,
`.omn`, `.ofn` / `.fss`, `.owx`, `.obo` — anything else is an **error**, not a silent fallback); a path
without an extension keeps the ontology's current format. After a save-as, the ontology is bound to
that file, so later argument-less saves go to the same place. Pass `all=true` to instead save EVERY
ontology with unsaved changes to its own existing document (`list_ontologies` shows which are dirty).

A discovered project policy that is loaded but **invalid** normally refuses every explicit-path write
until it validates — a fail-closed state that would otherwise make it impossible to create the very
`root_artifact` the policy declares. Passing `policy_bootstrap=true` (with an explicit `path`) authorizes
exactly that save the same way as the documented `write_import_lock` lockfile bootstrap: the write stays
capability-checked, is confined to the invalid policy's canonical `project_root`, and
`filesystem.allow_external_paths` is deliberately NOT honored while the policy is invalid. Without the
flag, the fail-closed refusal names `policy_bootstrap=true` as the way to create a policy-referenced
artifact at an explicit path inside the project root.

*Persistence (writes a file; not an undoable model change).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no | — | File path to save to (save-as), e.g. `/tmp/pets.ttl`. Omit to write to the existing document. |
| `format` | string | no | inferred | Explicit serialization format (`rdf_xml`, `turtle`, `owl_xml`, `manchester`, `functional`, `obo`). Overrides file-extension inference. |
| `all` | boolean | no | `false` | Save every dirty ontology to its existing document instead of just the active one. Cannot be combined with `path` or `format`; ontologies without a file are reported as skipped. |
| `verify_round_trip` | boolean | no | `false` | Serialize beside the target, isolated-reload without fetching imports, and compare ontology id, direct imports, ontology annotations, normalized axioms, and axiom annotations before replacement. Anonymous individuals are unsupported because their blank-node ids change on reload. |
| `atomic` | boolean | no | `false` | Require atomic replacement; implies `verify_round_trip`. |
| `backup` | boolean | no | `false` | Preserve an existing target as `<path>.bak`; implies `verify_round_trip`. |
| `on_lossy` | string (`warn` \| `fail`) | no | `warn` | How to handle a target format that cannot represent the ontology without loss. `warn` still saves and adds `lossy_format_warning` (and, for OBO, `obo_compatibility`) to the result; `fail` refuses before writing with `error_code=lossy_format_refused` and leaves the target unchanged. Applies to a single-ontology save (ignored with `all=true`). |
| `policy_bootstrap` | boolean | no | `false` | Requires an explicit `path`. While the DISCOVERED project policy is loaded but invalid (e.g. its declared `root_artifact` does not exist yet), authorizes this explicit-path save like the documented import-lock bootstrap: capability-checked and confined to the invalid policy's canonical `project_root`, with `filesystem.allow_external_paths` deliberately not honored. With a valid or absent policy, normal authorization applies unchanged (the result then reports `policy_bootstrap.used=false` with a `reason`). |

**Returns**

- `saved`: boolean — `true` on success (or array of `{ontology, path}` rows when `all=true`).
- `path`: string — the absolute path written.
- `format`: string — the serialization format used (the format class's simple name); present only on a save-as.
- `lossy_format_warning`: object — present when the chosen format cannot represent the ontology without loss; carries `format`, `reasons`, and a `recommendation`. Only genuinely lossy targets are flagged (an OBO term carrying more than one single-valued frame tag — name/comment/definition, which the OBO writer rejects). Turtle, RDF/XML, Functional, OWL/XML, and Manchester are treated as lossless (each round-trips OWL 2 DL content in this OWLAPI build; OBO preserves general axioms, SWRL, keys, and datatype definitions via its `owl-axioms:` escape hatch).
- `obo_compatibility`: object — present on an OBO save; reports `compatible`, bounded `issues` (each `kind`/`focus_iri`/`detail`), and exact `counts`.
- `policy_bootstrap`: object — optional; present only when the `policy_bootstrap` flag was passed. On a bootstrap-authorized save: `used: true` plus `policy_path`, `policy_errors` (the invalid policy's distinct error codes), `contained_root`, and a `note` explaining the containment and pointing to `validate_project_policy` once the referenced assets exist. When the bootstrap was requested but not needed: `used: false` with a `reason` (the effective policy was valid, or none was loaded).

With verified save (`verify_round_trip`, `atomic`, or `backup`):

The reload never dereferences the import closure; every direct import declaration is still compared exactly.
Unannotated declarations that the serializer materializes for entities already used by this document are
normalized on both sides, including built-in Manchester frames and RDF 1.1-equivalent plain-string datatypes.
Unrelated declarations and annotated declarations remain exact comparison inputs. An ontology containing an
anonymous individual is rejected before any temporary or target artifact is written; use a plain unverified
save or replace the blank node with a named individual.

- `verified`: boolean round-trip verdict.
- `bytes`: artifact size.
- `sha256`: artifact digest.
- `round_trip`: exact comparison details for ontology id, imports, ontology annotations, and annotated axioms.
  Its `round_trip_class` sub-field records the reproducibility strength of the verified round trip:
  `byte_for_byte` (re-serializing the reloaded artifact reproduces the written bytes) or `axiom_identical`
  (normalized asserted axioms/id/imports/annotations match but the bytes are not reproducible). The
  reserved value `logically_equivalent` requires a reasoner and is never emitted.
- `atomic`: whether atomic installation was used.
- `backup_path`: the retained backup, when requested.
- `revision`: the new complete model revision envelope after successful installation.
- `error_code`: `revision_conflict` when a concurrent edit intervened, or `lossy_format_refused` when
  `on_lossy=fail` and the chosen format would lose content (both returned with `saved=false`); the prior
  target remains untouched.
- `base_revision`, `current_revision`: the conflicting revision envelopes on that refusal.

With `all=true`:

- `saved`: array — one `{ontology, path}` row per dirty ontology written to its existing document.
- `skipped`: array — one `{ontology, reason}` row per dirty ontology that could not be saved (no file
  document to save to — e.g. never saved, or loaded straight from the web — or a failed save; one
  failure does not abort the rest).
- `message`: string — e.g. `"2 of 3 modified ontologies saved."`, or that nothing had unsaved changes.

Returns an error object if the ontology has never been saved and no `path` was given, if the target
directory cannot be created, if the `path` extension is unrecognized, if `all` is combined with
`path`, or if `policy_bootstrap=true` is passed without an explicit `path`.

**Example**

```json
{ "path": "/tmp/pets.ttl" }
```

Saving every modified ontology:

```json
{ "all": true }
```

Verified atomic save with backup:

```json
{ "path": "/workspace/release.ttl", "verify_round_trip": true, "atomic": true, "backup": true }
```

---

## `gather_ontologies`

Gather copies of the active ontology's imports closure (or all loaded ontologies via `scope='loaded'`) into one directory with an offline `catalog-v001.xml` (`write_catalog=true` by default) without rebinding the live workspace's document IRIs.

*Persistence (writes files; not an undoable model change).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `gather_dir` | string | yes | — | Directory path to write the gathered ontology copies and `catalog-v001.xml` into. |
| `scope` | string (`imports_closure` \| `loaded`) | no | `imports_closure` | Ontology scope to gather. |
| `format` | string | no | current/inferred | Optional explicit target serialization format (`rdf_xml`, `turtle`, `owl_xml`, `manchester`, `functional`, `obo`). |
| `write_catalog` | boolean | no | `true` | Write `catalog-v001.xml` inside `gather_dir`. |
| `on_lossy` | string (`warn` \| `fail`) | no | `warn` | How to handle a target format that cannot represent an ontology without loss (`fail` refuses before writing). |

**Returns**

- `gathered`: boolean — `true` on success.
- `gather_dir`: string — canonical directory path where ontologies were gathered.
- `scope`: string — effective scope (`imports_closure` or `loaded`).
- `ontology_count`: integer — number of ontologies gathered.
- `saved`: array — `{ontology, path, format, ...}` rows for each gathered file.
- `catalog`: string (optional) — path to the generated `catalog-v001.xml` when `write_catalog=true`.
- `catalog_entry_count`: integer — number of catalog entries written.
- `skipped`: array — ontology labels skipped (if any).

---

## `merge_ontology_document`

Loads an OWL ontology document from a local path or document IRI/URL and copies its axioms, direct import declarations, and ontology annotations into the active ontology. This preserves axiom annotations and axiom types that are not exposed by the structured axiom builder, which makes it the right tool for pulling an existing document's full content into the ontology you are editing. GitHub blob URLs are converted to `raw.githubusercontent.com` URLs automatically. Pass `preview=true` to fetch and parse the document but only REPORT what the merge would do, without changing anything.

*Mutating (undoable)* — the merge is applied via `applyChanges`, so it appears immediately in the GUI and joins the shared undo stack; it obeys the read-only / confirm-each-write gate. With `replace_active=true` it first removes all of the active ontology's axioms, imports, and ontology annotations. With `preview=true` nothing is applied (a read-only dry-run that works even in read-only mode; the document is still fetched and parsed).

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source` | string | yes | — | Local file path, `file:` IRI, http(s) document IRI, or GitHub blob URL. |
| `replace_active` | boolean | no | `false` | Remove active ontology axioms/imports/ontology annotations first. |
| `copy_ontology_id` | boolean | no | value of `replace_active` | Copy source ontology IRI/version to the active ontology. |
| `preview` | boolean | no | `false` | Dry-run: report what the merge would copy/remove without applying anything (works in read-only mode). |
| `connection_timeout_ms` | integer | no | `15000` | Remote document connection timeout. |
| `missing_imports` | string | no | `warn` | `warn` reports and continues; `error` fails before changing the active ontology; `silent` continues without reporting missing IRIs. |
| `network` | string | no | — | Request-level network control, composed most-restrictive-wins with the project policy: `deny` refuses every remote fetch this merge would need (the source document and each import) with an explicit error attributed to `request network=deny`; `allow` abstains and never overrides a policy deny, an invalid policy, a missing `network:access` capability, or a restricted no-policy state. |
| `lock_mode` | string | no | `ignore` | Verify the parsed document's closure coordinates and SHA-256 hashes BEFORE anything is merged. The lockfile resolves against the loaded document (beside-document `imports.lock.json`; the policy-declared lockfile when the document is the project's resolved root artifact). `verify` skips cleanly with a note when no lockfile exists; `required` refuses the merge in that state. A mismatch refuses the merge and changes nothing. |

**Returns**

- `merged_document`: string — the normalized source that was merged.
- `source_ontology`: string — label of the source ontology (IRI plus optional version).
- `replace_active`: boolean — echo of whether the active ontology was cleared first.
- `removed`: object (only present when `replace_active` is true) — `{axioms, imports, ontology_annotations}` counts removed.
- `copied`: object — `{axioms, imports, ontology_annotations, ontology_id}`, where `ontology_id` is a boolean noting whether the source id was copied.
- `skipped_ontology_id`: string (optional) — present when the id copy was skipped because of a collision; the collision message.
- `missing_imports_mode`: string — effective `warn`, `error`, or `silent` policy.
- `resolved_imports`: array of import-edge objects identifying the imports actually resolved while parsing the source document.
- `unresolved_imports`: array of strings — import IRIs that could not load; empty in explicit `silent` mode.
- `import_lock_verification`: object (only with `lock_mode=verify|required`) — the pre-merge lock comparison with its `lockfile_source` label (`policy_declared` or `beside_document`, the latter with a `lockfile_note` stating the verification attests accident-safety, not tamper-evidence); when `verify` found no lockfile, a `{verified: false, skipped: true, ...}` note. A mismatch, or `required` with no lockfile, refuses the merge with an error before anything is applied.
- `active`: object — counts for the active ontology after the merge: `{axioms, logical_axioms, direct_imports, ontology_annotations}`.

With `preview=true` (nothing is applied):

- `preview`: `true`, plus `merged_document` / `source_ontology` / `replace_active` / `skipped_ontology_id` / `unresolved_imports` as above.
- `would_copy`: object — the `{axioms, imports, ontology_annotations, ontology_id}` counts the merge would copy (in place of `copied`).
- `would_remove`: object (only when `replace_active` is true) — the `{axioms, imports, ontology_annotations}` counts that would be removed first (in place of `removed`).
- `already_present_axioms`: integer (plain merge only) — how many of the document's axioms the active ontology already asserts (those adds would be no-ops).
- `total_changes`: integer — total ontology changes the merge would apply.
- `note`: reminder that nothing was changed and the merge would apply as one undoable change.

On an unreadable source or parse failure the call fails with an error object `{error: "..."}`.

**Example**

```json
{
  "source": "/tmp/ontology/upper.owl",
  "replace_active": false,
  "copy_ontology_id": false
}
```

---

## `merge_ontologies`

Merges multiple already-loaded workspace ontologies into an existing target ontology (`target_ontology`) or a newly created ontology (`new_ontology_iri`) in a single undoable step. Copies axioms, optional ontology annotations, and external `owl:imports` declarations while optionally removing redundant `owl:imports` pointing to merged sources.

*Mutating (undoable)* — applies all merge changes in one undoable transaction.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `source_ontologies` | array | yes | — | Loaded source ontology IRIs/version IRIs to merge. |
| `target_ontology` | string | no | — | Existing loaded target ontology IRI/version IRI. |
| `new_ontology_iri` | string | no | — | Create a new target ontology with this IRI. |
| `new_version_iri` | string | no | — | Optional version IRI for the newly created target ontology. |
| `keep_active` | boolean | no | `false` | Keep the previous active ontology selected when creating a new target ontology. |
| `copy_ontology_annotations` | boolean | no | `true` | Copy ontology header annotations from sources. |
| `copy_imports` | boolean | no | `true` | Copy non-merged `owl:imports` declarations from sources. |
| `remove_merged_imports` | boolean | no | `true` | Remove `owl:imports` on the target pointing to merged source IRIs. |
| `preview` | boolean | no | `false` | Dry-run: report counts and samples without mutating. |

**Returns**

- `preview`: boolean.
- `merged`: boolean (`true` on apply, `false` on preview).
- `source_ontologies`: array of merged source ontology labels.
- `target_ontology`: target ontology label.
- `created_new_ontology`: boolean.
- `axioms_added` / `annotations_added` / `imports_added` / `imports_removed` / `changes`: exact counts.
- `axioms_sample`: array of up to 20 `{axiom_type, rendering}` summaries.
- `note`: summary note.

---

## `transfer_axioms`

Copies, moves, or deletes axioms selected by axiom type (`axiom_types`), referenced entities (`referenced_entities`), defined entities (`defined_entities`), or OWL 2 profile violations (`profile_violations`) across loaded workspace ontologies (or into a newly created ontology via `new_ontology_iri`). Pass `preview=true` for a read-only dry-run (and a committable `change_set_id` when targeting existing ontologies or deleting).

*Mutating (undoable)* — applies all axiom additions/removals in one undoable transaction (creating a new target ontology when `new_ontology_iri` is set is not on the undo stack).

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `action` | string | yes | — | `copy`, `move`, or `delete`. |
| `source_ontologies` | array | no | active | Loaded source ontology IRIs/version IRIs. |
| `target_ontology` | string | no | — | Existing loaded target ontology IRI/version IRI (`copy`/`move`). |
| `new_ontology_iri` | string | no | — | Create a new target ontology with this IRI (`copy`/`move`). |
| `new_version_iri` | string | no | — | Optional version IRI for the newly created target ontology. |
| `keep_active` | boolean | no | `false` | Keep the previous active ontology selected when creating a new target ontology. |
| `axiom_types` | array | no | — | Axiom type names (e.g. `SubClassOf`, `AnnotationAssertion`) or groups (`logical`, `tbox`, `abox`, `rbox`, `annotations`). |
| `referenced_entities` | array | no | — | Match axioms referencing any of these entities. |
| `defined_entities` | array | no | — | Match axioms defining any of these entities. |
| `profile_violations` | string | no | — | Match axioms violating `OWL2_EL`, `OWL2_QL`, `OWL2_RL`, or `OWL2_DL`. |
| `include_all` | boolean | no | `false` | Explicitly allow matching all axioms when no filter is given. |
| `preview` | boolean | no | `false` | Dry-run (with `ChangeSetStore` caching when `new_ontology_iri` is omitted). |

**Returns**

- `preview`: boolean.
- `action`: `copy`, `move`, or `delete`.
- `source_ontologies`: array of matched source ontology labels.
- `target_ontology`: target ontology label (or `null` for `delete`).
- `created_new_ontology`: boolean.
- `matched_axioms` / `axioms_removed` / `axioms_added` / `changes`: exact counts.
- `axioms_sample`: array of up to 20 `{axiom_type, rendering}` summaries.
- `note`: summary note.
- When `preview=true` and `new_ontology_iri` is omitted: also includes the standard `ChangeSetStore` preview envelope.

---

## `extract_module`

Extracts a signature-based **locality module** from the loaded ontologies — the interactive analogue of `robot extract`, using the OWL API's `SyntacticLocalityModuleExtractor`. Give a seed `signature` (entity names or full IRIs; a punned IRI brings every sense) and a `module_type`: **STAR** (default — the smallest, "nested" module, both directions), **BOT** (⊥ — what the seeds *use*: their superclasses and definitions), or **TOP** (⊤ — what *uses* the seeds: their subtree). It runs over `source` = `imports_closure` (default) or `active`. By default the extracted module is loaded as a NEW ontology in the workspace (name it with `iri`); pass `path` to instead save it to a file (the serialisation format is chosen from the extension). The STAR fixpoint runs off the UI thread — only seed resolution and the closure snapshot happen on the model thread, bounded by `timeout_ms`.

*Mutating (not undoable)* — extraction is not an `applyChange` edit, so it does NOT join the shared undo stack. Both delivery modes are gated as writes: the read-only and confirm-each-write preferences apply to loading the module into the workspace AND to exporting it to a file.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `signature` | array of string | yes | — | Seed entity names or full IRIs (a punned IRI brings every sense). |
| `module_type` | string | no | `STAR` | `STAR` (smallest, both directions) \| `BOT` (⊥ — what the seeds use) \| `TOP` (⊤ — what uses the seeds). |
| `source` | string | no | `imports_closure` | `imports_closure` \| `active` — which graph to extract from. |
| `iri` | string | no | — | IRI to name the extracted module ontology. |
| `path` | string | no | — | File to save the module to (format from the extension). Omit to load it as a new workspace ontology instead. |
| `timeout_ms` | integer | no | `60000` | Time budget in ms bounding the on-model-thread phases (seed resolution + closure snapshot). |

**Returns**

- `module`: object — `{iri, anonymous}` describing the extracted module ontology.
- `module_type`: string — the module type used (`STAR` / `BOT` / `TOP`).
- `source`: string — the graph extracted from (`imports_closure` / `active`).
- `seeds`: object — `{requested, resolved, unresolved}`: the counts of signature entries requested, resolved to entities, and left unresolved.
- `axioms`: integer — number of axioms in the extracted module.
- `entities`: integer — number of entities in the module's signature.
- When loaded into the workspace: `loaded`: `"workspace"` and `note` — a reminder that the load is not on the undo stack.
- When saved to a file: `saved`: `true`, `path`: string — the absolute file written, and `format`: string — the serialisation format used.

On an unreadable signature (no seed resolves), a save failure, or a timeout, the call fails with an error object `{error: "..."}`.

**Example**

```json
{
  "signature": ["Widget", "https://example.org/ont/Product"],
  "module_type": "STAR",
  "source": "imports_closure",
  "iri": "https://example.org/modules/product-module"
}
```

---

## `set_ontology_id`

Sets the active ontology's IRI and, optionally, its version IRI. Reach for this when you are stamping a fresh ontology with its permanent identifier or cutting a new version IRI. Optionally set `update_entity_iris=true` to cascade the base IRI change to entities whose IRIs start with the old ontology IRI base, and `update_imports=true` to update `owl:imports` declarations in other loaded ontologies that point to the old ontology/version IRI. If the requested id is already bound to a *different* ontology loaded in Protégé (for example one of its imports), the call returns an error instead of throwing a rename exception.

*Mutating (undoable)* — applied through `OWLModelManager.applyChanges`, so it is GUI-visible and joins the undo stack; gated by the read-only/confirm-each-write preferences. With `preview=true`, runs as a read-only dry-run.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `ontology_iri` | string | yes | — | New ontology IRI. |
| `version_iri` | string | no | — | Optional version IRI. |
| `update_entity_iris` | boolean | no | `false` | Rename entities whose IRIs start with the old ontology IRI base. |
| `update_imports` | boolean | no | `false` | Update `owl:imports` declarations in other loaded ontologies pointing to the old ontology/version IRI. |
| `scope` | string | no | `active` | When `update_entity_iris=true`, scan `active`, `imports_closure`, or `loaded`. |
| `preview` | boolean | no | `false` | Dry-run: report the ontology ID change, entity renames, and import updates without applying anything. |

**Returns**

- `ontology_iri`: string — the new ontology IRI (or `null` if anonymous).
- `version_iri`: string — the new version IRI; present only when a version was set.
- `message`: string — human-readable confirmation, e.g. `Set ontology id to <iri> version <iri>.`
- When `update_entity_iris=true` or `update_imports=true` (or `preview=true`): also returns `entity_renames`, `updated_imports`, `changes`, `affected_ontologies` (and `preview`, `old_ontology_iri`, `entity_renames_sample`, `note` when `preview=true`).

On an id collision, an error object is returned instead: `{ "error": "Ontology id ... is already in use by another ontology loaded in Protégé ..." }`.

**Example**

```json
{
  "ontology_iri": "https://example.org/ont/demo",
  "version_iri": "https://example.org/ont/demo/1.0.0"
}
```

---

## `set_prefix`

Registers or updates a prefix in the active ontology's prefix map (for example binding `ex-av` → `https://example.org/ont/annotation/`) so that CURIEs like `ex-av:maturity` render and parse and the document serializes with the prefix. The prefix map lives in the ontology's document format, so this changes no axioms.

*Mutating (not undoable)* — it edits the document format's prefix map directly and is **not** on the undo stack. Still gated by the read-only/confirm-each-write preferences. Errors if the active ontology's document format has no prefix map.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `prefix` | string | yes | — | Prefix name, with or without a trailing `':'` (e.g. `'ex-av'` or `'ex-av:'`); use `':'` for the default namespace. |
| `namespace` | string | yes | — | Namespace IRI the prefix expands to. |

**Returns**

- `prefix`: string — the normalized prefix name (always ends with `':'`).
- `namespace`: string — the namespace the prefix now expands to.
- `prefixes`: object — the full prefix-name → namespace map after the change.

On failure, an error object is returned: `{ "error": "The active ontology's document format has no prefix map (format: ...)." }`.

**Example**

```json
{
  "prefix": "ex-av",
  "namespace": "https://example.org/ont/annotation/"
}
```

---

## `remove_prefix`

Removes a prefix binding from the active ontology's prefix map — for example deleting a mistyped `ex-av` binding that `set_prefix` can otherwise only overwrite, not delete. This changes no axioms (entities keep their full IRIs), but CURIEs using the prefix stop rendering and parsing and the document serializes without it. The standard `rdf`/`rdfs`/`owl`/`xsd`/`xml` prefixes and every other binding are preserved.

*Mutating (not undoable)* — it edits the document format's prefix map directly and is **not** on the undo stack; re-add the binding with `set_prefix` to restore it. Still gated by the read-only/confirm-each-write preferences. Errors if the active ontology's document format has no prefix map or the prefix is not registered.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `prefix` | string | yes | — | Prefix name to remove, with or without a trailing `':'` (e.g. `'ex-av'` or `'ex-av:'`); use `':'` for the default namespace. |

**Returns**

- `removed`: boolean — `true` when the binding was removed.
- `prefix`: string — the normalized prefix name (always ends with `':'`).
- `namespace`: string — the namespace the removed prefix had expanded to.
- `prefixes`: object — the full prefix-name → namespace map after the removal.
- `note`: string — reminder that the change is not undoable and that CURIEs using the prefix no longer parse or render.

On failure, an error object is returned: `{ "error": "Prefix not registered in the active ontology's prefix map: <prefix>" }` (or the no-prefix-map error when the format has none).

**Example**

```json
{
  "prefix": "ex-av"
}
```

---

## `add_ontology_annotation`

Adds an ontology-level annotation such as `dcterms:title` or `owl:versionInfo` to the active ontology. The value is a literal (optionally typed with `datatype` or tagged with `lang`) or, with `value_iri`, an IRI. Nested annotations on the annotation itself are supported via `annotations`.

*Mutating (undoable)* — applied through `OWLModelManager.applyChange` (GUI-visible, undoable); gated by the read-only/confirm-each-write preferences. Acts on the active ontology only.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `property` | string | no | `rdfs:label` | Annotation property: `'rdfs:label'`, `'rdfs:comment'`, or an IRI/name. |
| `value` | string | no | — | Literal text value (omit if `value_iri` is given). |
| `value_iri` | string | no | — | IRI-valued annotation: an entity name/IRI or absolute IRI. |
| `lang` | string | no | — | Optional language tag for a literal value, e.g. `'en'`. |
| `datatype` | string | no | — | Optional datatype IRI/name for a typed literal value. |
| `annotations` | array | no | — | Optional nested annotations on this annotation. |

**Returns**

- `added`: boolean — `true` if the annotation was newly added (`false` if it was already present).
- `annotation`: object — the resulting annotation rendered as JSON (property plus literal/IRI value and any nested annotations).
- `already_present`: boolean — whether the ontology already carried this annotation.

**Example**

```json
{
  "property": "dcterms:title",
  "value": "Demo Ontology",
  "lang": "en"
}
```

---

## `remove_ontology_annotation`

Removes an ontology-level annotation from the active ontology. Takes the same arguments as `add_ontology_annotation`; the annotation is reconstructed from those arguments and must match one already present, or the call errors.

*Mutating (undoable)* — applied through `OWLModelManager.applyChange` (GUI-visible, undoable); gated by the read-only/confirm-each-write preferences. Acts on the active ontology only.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `property` | string | no | `rdfs:label` | Annotation property: `'rdfs:label'`, `'rdfs:comment'`, or an IRI/name. |
| `value` | string | no | — | Literal text value (omit if `value_iri` is given). |
| `value_iri` | string | no | — | IRI-valued annotation: an entity name/IRI or absolute IRI. |
| `lang` | string | no | — | Optional language tag for a literal value, e.g. `'en'`. |
| `datatype` | string | no | — | Optional datatype IRI/name for a typed literal value. |
| `annotations` | array | no | — | Optional nested annotations on this annotation. |

**Returns**

- `removed`: boolean — `true` when the annotation was removed.
- `annotation`: object — the removed annotation rendered as JSON.

If no matching annotation exists, an error object is returned: `{ "error": "Ontology annotation not present: <property> = <value>" }`.

**Example**

```json
{
  "property": "dcterms:title",
  "value": "Demo Ontology",
  "lang": "en"
}
```

---

## `add_import`

Adds an `owl:imports` declaration to the active ontology. The result's `resolved` flag reports whether the imported document actually loaded into the workspace — an unresolved import is a dangling declaration whose terms stay invisible to lookups and reasoning until it is loaded. Pass `document` (a path/URL/IRI) to resolve the import immediately by loading that document *without* changing your active edit target.

*Mutating (undoable)* — the declaration is applied through `OWLModelManager.applyChange` (GUI-visible, undoable) and gated by the read-only/confirm-each-write preferences. If `document` is supplied and the declaration did not already resolve, the document is loaded (keeping the active ontology unchanged).

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `iri` | string | yes | — | Imported ontology IRI. |
| `document` | string | no | — | Optional path/URL/IRI of the import's document to load now so the import resolves (keeps the active ontology unchanged). |
| `connection_timeout_ms` | integer | no | `15000` | Document connection timeout when `document` is given. |
| `network` | string | no | — | Request-level network control for loading `document`, composed most-restrictive-wins with the project policy: `deny` refuses every remote fetch with an explicit error attributed to `request network=deny`; `allow` abstains and never overrides a policy deny, an invalid policy, a missing `network:access` capability, or a restricted no-policy state. |

**Returns**

- `added`: boolean — `true` if the declaration was newly added (`false` if it was already present).
- `iri`: string — the imported ontology IRI.
- `already_present`: boolean — whether the declaration was already on the ontology.
- `resolved`: boolean — whether the imported document is loaded in the workspace.
- `document`: string — echoed only when `document` was supplied.
- `note`: string — present only when unresolved; explains that imported terms will not appear in lookups/reasoning until loaded, and suggests passing `document`, using `load_ontology` with `keep_active=true`, or adding a catalog mapping.

If the write is denied or the document fails to load, an error object is returned.

**Example**

```json
{
  "iri": "https://example.org/ontologies/upper",
  "document": "https://example.org/ontologies/upper.owl"
}
```

---

## `remove_import`

Removes an `owl:imports` declaration from the active ontology. Use it to drop an import you no longer depend on. Errors if the declaration is not present on the active ontology.

*Mutating (undoable)* — applied through `OWLModelManager.applyChange` (GUI-visible, undoable); gated by the read-only/confirm-each-write preferences. Acts on the active ontology only.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `iri` | string | yes | — | Imported ontology IRI to remove. |

**Returns**

- `removed`: boolean — `true` when the declaration was removed.
- `iri`: string — the imported ontology IRI that was removed.

If the import is not present, an error object is returned: `{ "error": "Import not present in the active ontology: <iri>" }`.

**Example**

```json
{
  "iri": "https://example.org/ontologies/upper"
}
```

---

## `inspect_imports`

Inspects the active ontology's complete, currently loaded import graph without fetching documents or changing the workspace. It distinguishes direct from transitive declarations, records what each declaration resolves to, classifies target documents as local/remote/memory/other, and reports missing imports, strongly connected import-cycle components, multiple loaded versions of one logical ontology IRI, reused version IRIs, and reused document IRIs. Rows are deterministically ordered so repeated inspection of unchanged state produces stable JSON.

`import_integrity_ok` is an import-integrity signal, not a complete release verdict: it is `false` when an import is missing or the loaded graph has an identity/version/document conflict. `missing_imports_clear` and `conflicts_clear` expose those two conditions separately. Cycles remain visible but do not by themselves make the aggregate false. Use `run_project_qc` for the complete policy gate.

*Read-only.* Inspects the active ontology and already-loaded imports; it never performs network or filesystem I/O.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `check_framework_conflicts` | boolean | no | false | Run ontology-agnostic OWL 2 graph & URI-authority analysis to detect competing upper-ontology hierarchies, ontology version divergence, inline cross-module re-axiomatization, and cross-namespace label collisions. |

**Returns**

- `root`: object — the active ontology descriptor `{ref, ontology_iri, version_iri, document_iri, source_type, anonymous, depth, role}`.
- `summary`: object — counts for ontologies, declarations, direct/transitive/resolved/missing imports, local/remote documents, cycles, and conflicts.
- `ontologies`: array — deterministic root/direct/transitive ontology descriptors.
- `imports`: array — every import declaration edge, including source coordinates, `import_iri`, `direct`, `depth`, `resolved`, and resolved target coordinates/source type when available.
- `resolved_imports`: array — the resolved subset of `imports`.
- `missing_imports`: array — the unresolved subset of `imports`.
- `cycles`: array — strongly connected cyclic components as `{ontologies, size, self_loop}`.
- `conflicts`: array — identity conflicts as `{type, field, value, ontologies}`; types are `multiple_versions`, `version_iri_collision`, and `document_iri_collision`.
- `missing_imports_clear`: boolean — true when every declaration resolves.
- `conflicts_clear`: boolean — true when no loaded identity/version/document conflict is present.
- `import_integrity_ok`: boolean — true only when both preceding conditions are true.
- `framework_conflicts`: present when `check_framework_conflicts=true`; object `{frameworks_detected, upper_frameworks_detected, auxiliary_standards_detected, cross_framework_hazards, label_collisions, clean}`. Uses pure OWL 2 hierarchy structure and RFC 3986 URI-authority normalization (no hardcoded ontology lists): annotation-only vocabularies appear informatively in `auxiliary_standards_detected`, while genuine hazards in `cross_framework_hazards` are typed as `upper_ontology_version_conflict`, `incompatible_upper_frameworks`, or `inline_cross_framework_reaxiomatization`.

**Example**

```json
{}
```

---

## `write_import_lock`

Writes a deterministic `imports.lock.json` for every currently resolved local import in the active
ontology's loaded closure. Entries are sorted and record logical/version IRI, a lock-relative document
path, SHA-256, and direct/transitive status. Missing, remote, or conflicted imports fail closed. The
lock file is replaced atomically.

Without `path` the policy decides the target — and it must decide cleanly: a policy that fails to load
or validate (including a bad explicit `policy_path`), or one whose declared `imports.lockfile` does not
resolve to a file (e.g. it does not exist yet), is refused with an error instead of silently writing
beside the active document. To bootstrap a declared lockfile, pass `path` pointing at the declared
location (or create an empty placeholder file there). Only a policy that declares no lockfile — or no
policy at all — defaults to `imports.lock.json` beside the active document.

*Filesystem mutation, not undoable.* Subject to read-only and confirm-each-write gates.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no | policy `imports.lockfile`; beside active document only when the policy declares none | Target lock path. Without it, an unloadable/invalid policy or an unresolved declared lockfile refuses (fail closed). |
| `policy_path` | string | no | discovered | Explicit project policy. A path that fails to load refuses lock-path defaulting rather than falling back. |

**Returns**

- `written`: whether the lock was installed.
- `valid`: integrity outcome (present on a refused capture).
- `path`: the target lock path.
- `entry_count`: locked import count.
- `sha256`: digest of the written lock.
- `lock`: the lock content (`{version: 1, imports: [...]}`).
- `errors`: capture failures; the target is not replaced.
- `error_code`: on a refused installation — `revision_conflict` (a concurrent workspace edit
  between capture and install) or `policy_conflict` (the effective policy or lock target changed).
  Nothing is written.
- `base_revision`, `current_revision`: the conflicting envelopes on a `revision_conflict`.
- `message`: the explanation on a `policy_conflict`.

**Example**

```json
{ "path": "/workspace/imports.lock.json" }
```

---

## `verify_import_lock`

Verifies a version-1 import lock without fetching anything. It strictly parses duplicate/unknown fields,
confines documents below the lock directory, recomputes every loaded local artifact checksum, and compares
the complete deterministic import coordinate set.

The default lock path follows the same fail-closed rule as `write_import_lock`: without `path`, a policy
that fails to load or validate, or whose declared `imports.lockfile` does not resolve to a file, is
refused with an error — verification never silently targets a different file than the one the policy
declares. Only a policy that declares no lockfile (or no policy at all) verifies `imports.lock.json`
beside the active document.

*Read-only and no-network.*

When the effective policy uses `imports.mode: locked`, this same content comparison runs automatically
inside `run_project_qc` and `preview_change_set`/verified `apply_changes`; an explicit call remains useful
for diagnostics and CI-style standalone inspection.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no | policy `imports.lockfile`; beside active document only when the policy declares none | Lock to verify. Without it, an unloadable/invalid policy or an unresolved declared lockfile refuses (fail closed). |
| `policy_path` | string | no | discovered | Explicit project policy. A path that fails to load refuses lock-path defaulting rather than falling back. |

**Returns**

- `valid`, `path`, `entry_count`: aggregate result and lock identity.
- `sha256`: digest of the lock file when readable.
- `errors`: parse, resolution, or hashing errors.
- `missing_entries`, `extra_entries`, `mismatched_entries`: deterministic coordinate-key lists.

**Example**

```json
{ "policy_path": "/workspace/.protege-mcp/project.yaml" }
```

---

## `validate_catalog`

Parses an OASIS `catalog-v001.xml` with DTD/schema/external-entity access disabled. It reports malformed,
duplicate, remote, and missing local URI mappings and can require every direct active import declaration
to have a catalog entry.

`<uri>` targets are resolved honoring `xml:base` per the OASIS spec — the nearest base on the entry, its
enclosing `<group>`, or the catalog root, each relative base resolved against the next outer one and
ultimately against the catalog file's URI — matching how Protégé itself resolves the catalog when loading.
`<nextCatalog>` delegations are reported in `next_catalogs` but never followed (no chained parsing). With
`compare_imports`, an import that has no local mapping while delegations exist is reported in
`delegated_imports` (unverified) instead of failing as unmapped; without any delegation it remains a hard
`unmapped_imports` failure.

*Read-only and no-network.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no | beside active document | Catalog file. |
| `compare_imports` | boolean | no | false | Require active import declarations to be mapped. |

**Returns**

- `valid`: aggregate result.
- `catalog`: absolute catalog path.
- `entries`: array `{name, uri, status}` where status is `local_ok`, `local_missing`, `remote_forbidden`, or `invalid_uri`.
- `next_catalogs`: resolved `<nextCatalog>` targets — reported, never followed.
- `errors`: parse/mapping failures.
- `unmapped_imports`: active declarations absent from the catalog (no delegation present).
- `delegated_imports`: with `compare_imports`, declarations unmapped locally while `next_catalogs` exist — possibly mapped down the chain, not verified here.

**Example**

```json
{ "path": "/workspace/catalog-v001.xml", "compare_imports": true }
```

---

## `write_catalog`

Writes an OASIS `catalog-v001.xml` next to the active ontology that maps each imported ontology IRI (and version IRI) to the local file it loaded from, so the module re-opens in Protégé with imports resolved offline. This is the piece that lets a tool-reconstructed multi-module ontology be re-opened with its imports resolving offline — catalog files live outside the OWL axiom model, so no other tool can produce them. By default the catalog is written in the folder of the active ontology's saved document and covers its whole imports closure; pass `path` to choose a target folder or file, and `direct_imports_only=true` to map just the directly-imported ontologies. Imports that are unresolved or not backed by a local file are reported as skipped.

*Mutating (not undoable)* — this is a filesystem write, not an `applyChange`; it is gated by the same read-only / confirm-each-write switch as the other write tools but is NOT on the undo stack.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `path` | string | no | active ontology's document folder (file `catalog-v001.xml`) | Target folder, or a catalog file path. |
| `direct_imports_only` | boolean | no | `false` | Map only directly-imported ontologies instead of the full imports closure. |

**Returns**

- `catalog`: string — absolute path of the catalog file that was written.
- `entries`: array of per-mapping rows, each `{name, uri}` (the mapped IRI and the relative local-file URI).
- `entry_count`: number — number of entries written.
- `skipped`: array of skip rows, each `{import, reason}` (the import IRI and why it was skipped, e.g. unresolved or no local file document).

If no catalog folder can be determined (the active ontology has no saved file document and no `path` was given), or the folder cannot be created, or the save fails, an error object `{error: "..."}` is returned.

**Example**

```json
{
  "path": "/tmp/mymodule/",
  "direct_imports_only": false
}
```
