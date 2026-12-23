---
title: "Editing, change sets & refactoring"
parent: "Tools"
nav_order: 2
---


# Editing, change sets & refactoring
{: .no_toc }

Tools that mint entities, edit axioms, preview and commit revision-pinned change sets, refactor classes
and annotations in bulk, and step Protégé's shared Undo/Redo stack. Every model edit goes through
`OWLModelManager.applyChanges`, so changes appear immediately in the Protégé GUI, obey read-only and
confirm-each-write safety gates, and join the shared **Edit ▸ Undo / Redo** history.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `preview_changes`

Dry-runs a batch of axiom add/remove operations **without applying anything** — the same `operations` array that `apply_changes` accepts. For each operation it reports the rendered axiom, whether it is already present (so an add is a no-op or a remove would actually take effect), and the new entities an add would introduce. Reach for it to turn a natural-language edit request into N concrete changes and show the diff before committing. Each item takes the same operands as `add_axiom`/`remove_axiom` (`axiom_type` + operands) — see the "Axiom types" page for the full `axiom_type` catalog and its operand sets.

*Read-only* — works even in read-only mode; computes new-entity introduction against the imports closure.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `operations` | array | yes | — | Axiom changes to preview; each item is an `add_axiom`/`remove_axiom` operand set (`axiom_type` + operands) plus optional `op` = `add` (default) or `remove` and optional `ontology` (loaded ontology IRI/version). |
| `ontology` | string | no | active | Optional default target ontology IRI/version for operations that omit `operation.ontology`. |
| `strict` | boolean | no | `false` | If true, refuse unrecognized entity references (which would mint a brand-new entity) and ambiguous display-name matches (`ambiguous_entity` with bounded candidate IRIs/labels/ontologies/deprecation flags). |

**Returns**

- `operations`: array of per-op rows, each `{index, op, axiom}` plus, for adds, `already_present` (bool), `new_entities` (array of entity objects), and `effect` (`"would add"` / `"no-op (already present)"`); for removes, `present` (bool) and `effect` (`"would remove"` / `"no-op (not present)"`). A row that fails to build carries `error` instead.
- `summary`: `{operations, adds, removes, no_ops, errors, new_entities}` — the last being the aggregated list of entities all adds would introduce.
- `note`: reminder that nothing was applied.

**Example**

```json
{
  "operations": [
    { "axiom_type": "subclass_of", "sub": "Dog", "super": "Animal" },
    { "op": "remove", "axiom_type": "subclass_of", "sub": "Cat", "super": "Plant" }
  ]
}
```

---

## `apply_changes`

Applies a batch of axiom add/remove operations in ONE call — the same `operations` array as `preview_changes`, each item being an `axiom_type` + operands with an optional `op` = `add` (default) or `remove`. The whole batch commits as a **single undoable transaction**, so one `undo_change` reverts all of it at once. It reports, per operation, what was applied/removed and any new entities introduced, plus a summary. Run `preview_changes` first to dry-run. Because nothing is applied until the batch completes, an operation that references an entity introduced by an *earlier* operation in the same batch must refer to it by full IRI.

*Mutating (undoable)* — honours `strict` (skips any add that would mint a brand-new entity from an unrecognized IRI/name) and reports `new_entities`. Edits the active ontology; new-entity detection is against the imports closure.

**Change-set-verified apply.** Set `verify=report` or `verify=rollback` to run the same isolated
policy/change-set gate used by `preview_change_set`. With a policy, its required interoperability,
reasoner/profile/governance/structural/invariant/CQ/SHACL and import-lock checks apply and the gate
verdict is absolute; without one, the normal change-set defaults apply and `regression` keeps its
released batch-attributed meaning — a `gate=fail` verdict is re-run against the unchanged baseline, and
findings the baseline already produced (a legacy unsatisfiable class, a standing structural warning) are
reported via `baseline_gate` without blocking the batch. Attribution compares complete finding identities
as well as counts, so replacing one standing offender with a different offender at the same count remains
a regression. `gate=error` always stays fail-closed. With no
policy loaded, `rollback` refuses up front when no reasoner is selected (use `verify=report`,
`verify=none`, or select one). `rollback` prevents a regression before live mutation, so it never uses
shared Undo history. `report` returns the same verdict but commits the batch — including under a
loaded-but-invalid policy, whose issues surface as a `gate=error` preflight. The committed delta is
EXACTLY the normalized delta the gate evaluated (a net-zero cancellation batch lands nothing, not even
declaration side effects). Immediately before the single live commit — bounded by the same 120 s hop
budget as `commit_change_set` — the workspace revision, policy digest/path, preflight assets, import
lock, and exact normalized delta are rechecked.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `operations` | array | yes | — | Axiom changes to apply; each item is an `add_axiom`/`remove_axiom` operand set (`axiom_type` + operands) plus optional `op` = `add`/`remove` and optional `ontology`. |
| `ontology` | string | no | active | Optional default target ontology IRI/version for operations that omit `operation.ontology`. |
| `strict` | boolean | no | `false` | If true, fail instead of minting a brand-new entity from an unrecognized absolute IRI / display name. |
| `verify` | string | no | `none` | `none` \| `report` \| `rollback` — run the isolated change-set gate (see above). |
| `timeout_ms` | integer | no | 60000 | Time budget in ms for the isolated preflight gate (1–3600000; fractional or out-of-range values are rejected, never coerced). With a policy it can only tighten the policy's `reasoning.timeout_ms`; it never extends it. Ignored with `verify=none` (no preflight runs). |

**Returns**

- `operations`: array of per-op rows, each `{index, op, axiom}` plus, for adds, `applied` (bool), optional `note` (e.g. `"already present"`) and `new_entities` (array); for removes, `removed` (bool) and optional `note` (`"not present"`). A failed op carries `error` (including a strict-mint refusal).
- `summary`: `{operations, added, removed, no_ops, errors, single_undo, new_entities, affected_ontologies?}` — `single_undo` is true when at least one change was applied; `new_entities` is the aggregated introduced-entity list; `affected_ontologies` appears when non-active ontologies are targeted.
- When a rollback is prevented (or a pre-commit conflict applies nothing), the rows and summary report
  what actually landed — `applied`/`removed` false, `added`/`removed`/`no_ops` 0, `single_undo` false,
  `new_entities` empty — never the simulated predictions; the evaluated delta remains visible in
  `verify.preflight`.
- `verify` *(when `verify != none`)*: `{mode, regression, inconsistent, newly_unsatisfiable,
  rolled_back, applied, classification_started, classification_completed, note}` plus
  `verification_path=change_set_preflight`, `gate`, the complete `preflight` result, optional
  `policy_digest`, `prevented_before_apply` for a rejected rollback, or `error_code` if the pinned live
  revision/policy changed before commit (a revision race also sets `concurrent_change=true`).
  `newly_unsatisfiable` is populated from the no-policy baseline comparison; `rolled_back` is always
  false (a failing rollback is *prevented*, never applied-then-undone). Optional companions:
  `reasoner` (the isolated reasoner's name when the stage ran), `was_inconsistent` (the baseline was
  already inconsistent), `classification_failed` (the stage errored, e.g. a timeout — then
  `classification_started=true` but `classification_completed=false`), and `baseline_gate` (the
  unchanged baseline's verdict when attribution ran).

**Example**

```json
{
  "operations": [
    { "axiom_type": "subclass_of", "sub": "Terrier", "super": "Dog" },
    { "axiom_type": "class_assertion", "class": "Dog", "individual": "Rex" }
  ],
  "strict": true,
  "verify": "rollback"
}
```

---

## `preview_change_set`

Normalizes structured axiom operations, applies that exact delta to a private ontology snapshot, and
runs project-policy QC — or, when no policy exists, the default gates: **reasoner** (whenever a
reasoner is selected in Protégé), profile, governance, and structural. Authoring preflight is
regression-gated against the unchanged baseline: edits introducing no new regressions preview as
`committable=true` even when unrelated pre-existing defects exist in the ontology (full
`run_project_qc` / `run_release_gate` still catch every standing defect), while any newly introduced
regression or hard security/infrastructure failure (import integrity, invalid policy, broken reasoner,
missing required stage) blocks the commit. When the ontology is already inconsistent and remains
inconsistent after the edit (so satisfiability cannot be verified), the preview sets
`requires_inconsistency_confirmation=true` and attaches `preflight.inconsistency_explanation` so the
caller can ask the user whether to repair the contradiction first or explicitly proceed. With no
reasoner selected the preview still works and reports `satisfiability_checked=false`. It creates a
memory-only, workspace-scoped preview; the live ontology and Undo history are untouched. Entries
expire after 15 minutes by default and are bounded by per-entry/store size limits: at most 2,000
operations per preview, at most 8,000 normalized changes, and an estimated 2 MiB per cached entry
(oversized requests are refused before the QC pass runs).

*Read-only preview.* Use `commit_change_set` for the guarded live edit.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `operations` | object array | yes | — | Same structured operations accepted by `preview_changes`/`apply_changes`, capped at 2,000 per preview. |
| `ontology` | string | no | active | Optional default target ontology IRI/version for operations that omit `operation.ontology`. |
| `strict` | boolean | no | false | Reject operations that would mint an unrecognized entity or resolve an ambiguous display label (`ambiguous_entity` with bounded candidate metadata). |
| `policy_path` | string | no | discovered | Explicit project policy. |
| `gates` | string array | no | reasoner (when selected), profile, governance, structural | No-policy QC stages. Explicitly listed stages become **required**: a listed stage that cannot run makes the preview uncommittable. |
| `include_impact` | string | no | asserted | `asserted` or `none`; inferred impact is handled by `semantic_diff`. |
| `ttl_seconds` | integer | no | 900 | Lifetime from 1 through 3600 seconds. |
| `lock_mode` | string | no | `ignore` | Request-level import-lock verification for the preflight gate. With `imports.mode: locked` the gate verification always runs regardless. Otherwise `verify` compares the loaded closure against the lockfile resolved with the `verify_import_lock` rules (policy-declared `imports.lockfile`, else beside-active-document `imports.lock.json`), skipping cleanly with a reported note when that default file does not exist; `required` turns exactly that file-absent state into the `imports.lock_missing` error finding (the preview becomes uncommittable). The verification lands in `preflight.import_lock_verification` with a `lockfile_source` label, and the argument is retained for `rebase_change_set` replays. |

**Returns**

- `change_set_id`: the memory-only preview identity.
- `expires_at`: the preview expiry timestamp.
- `base_revision`: complete `{workspace_id, session_revision, semantic_fingerprint, document_fingerprint}` envelope.
- `normalized_changes`: the exact normalized delta size.
- `operations`: the per-operation planning detail.
- `summary`: the planning summary (including its final-set `no_ops` count).
- `preflight`: QC result for the changed snapshot, plus baseline attribution fields (`baseline_gate`, `regression`, `preexisting_failing_stages`, `newly_failing_stages`, and `baseline_inconsistent` / `inconsistency_explanation` when a pre-existing contradiction prevents satisfiability verification) whenever the result-state gate is non-passing.
- `committable`: the commit decision.
- `requires_inconsistency_confirmation`: present (`true`) when a pre-existing ontology inconsistency remains after the edit so `commit_change_set` requires explicit `confirm_preexisting_inconsistency=true`.
- `committable_reasons`: the explanations behind that decision.
- `satisfiability_checked`: whether a reasoner verdict gated this preview.
- `satisfiability_note`: present when `false` — explains that consistency/satisfiability was not
  checked and directs the caller to distinguish no selection, a policy-omitted stage, and reasoner
  execution failure in `preflight` before retrying.
- `include_impact`: the effective impact mode; the `operations` detail array is returned only when
  it is `asserted`.
- `policy_loaded`: whether a project policy governed the preflight.
- `policy_digest`, `preflight_contract_digest`: the policy identity, when one is loaded.
- `snapshot_consistent`: `true` for a valid cached preview.
- `live_mutated`: `false` for a valid cached preview.
- `preview_invalidated`: `true` on a race, with `error_code` (`revision_changed_during_preview`) and
  `current_revision`; no change-set id is cached.

**Example**

```json
{
  "operations": [{"op": "add", "axiom_type": "subclass_of", "sub": "Widget", "super": "Product"}],
  "ttl_seconds": 900
}
```

---

## `commit_change_set`

Commits a committable preview exactly once. Read-only state is checked before any confirmation prompt
and again at apply time. The complete revision envelope (including live prefixes) and the effective
policy with its policy/asset and import-lock digests are revalidated inside the single Protégé
model-thread hop that applies the delta, with the policy verification running last, immediately before
the `applyChanges` broadcast — so the only window a concurrent external rewrite (e.g. a VCS checkout)
could slip through is that final instant, an inherent filesystem race no process can eliminate. The
policy is re-resolved there exactly as the preview resolved it — with the preview's `policy_path`, or
by re-running discovery when none was given — so a policy file created, edited, deleted, or shadowed
by a closer `project.yaml` before that final check refuses the commit. A mismatch returns a conflict
and applies nothing; there is no automatic merge. A successful non-empty delta is sent through one
`applyChanges` broadcast so it remains visible to Protégé and its Undo manager; an all-no-op
commit succeeds while applying nothing and reports `single_broadcast=false` and
`undo_logged=false`.

*Mutating and undoable.* Subject to read-only and confirm-each-write gates.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `change_set_id` | string | yes | — | Id returned by `preview_change_set` or a curation call with `preview=true`. |
| `expected_revision` | object | yes | — | Exact four-field `base_revision` returned by the preview. |
| `confirm_policy_digest` | string | no | — | Optionally pin the caller-observed policy digest. |
| `confirm_preexisting_inconsistency` | boolean | no | false | Pass `true` only after explicit user confirmation to commit a preview marked with `requires_inconsistency_confirmation=true`. |

**Returns**

- `change_set_id`: the committed preview's identity.
- `committed`: final boolean outcome.
- `new_revision`: the complete post-commit revision envelope (success only).
- `normalized_changes`: the previewed delta size.
- `effective_changes`: the changes actually broadcast.
- `single_broadcast`: whether a non-empty delta went through one `applyChanges` call.
- `undo_logged`: whether exactly one Undo entry was logged.
- `undo_depth_before`, `undo_depth_after`: the observed Undo-log depths.
- `undo_log_warning`: present when listeners logged more than one Undo entry for the single
  broadcast — a single Undo may not fully revert the commit.
- `error_code`: on refusal/conflict — `unknown_change_set` (including expired or evicted previews),
  `change_set_in_progress` (another commit of the same preview is in flight; the preview is not
  consumed), `revision_conflict`, `policy_conflict` (the effective policy resolved to a different
  file — created, deleted, or shadowed — since the preview), `policy_digest_conflict`,
  `change_set_not_committable`, `preexisting_inconsistency_confirmation_required`, `read_only`, or
  `write_declined`.
- `base_revision`, `current_revision`: the conflicting revision envelopes, when applicable.
- `pinned_policy_path`, `effective_policy_path`: the policy-conflict paths, when applicable.
- `reasons`: refusal explanations, when applicable.

**Example**

```json
{
  "change_set_id": "018f...",
  "expected_revision": {
    "workspace_id": "d819e905-10e7-4be3-9a21-6a3fb9fa67cb",
    "session_revision": 12,
    "semantic_fingerprint": "sha256:...",
    "document_fingerprint": "sha256:..."
  }
}
```

---

## `discard_change_set`

Removes an uncommitted memory-only preview from this Protégé window. It never changes ontology state.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `change_set_id` | string | yes | — | Preview id to discard. |

**Returns**

- `change_set_id`, `discarded`: requested id and whether a live preview was removed.
- `error_code`: `unknown_change_set` when it was unknown, expired, committed, or currently committing.

**Example**

```json
{ "change_set_id": "018f..." }
```

---

## `rebase_change_set`

Deterministically re-resolves a cached preview against the current ontology revision, for when the
workspace moved on after `preview_change_set` (a `revision_conflict` at commit is the usual trigger).
*Read-only* — the live ontology is never modified. When every original request position re-resolves to
exactly the same axioms, a **new** preview change set is created at the current base revision with a
fresh isolated preflight; the original preview is kept until discarded or expired (discard it after
committing the rebased one). When any referenced name now resolves to a different IRI, an operand newly
fails to resolve, or a minted IRI is not deterministic (auto-generated ID preferences), the rebase fails
closed with `error_code=rebase_conflict` listing the differing positions plus both complete revision
envelopes for human review — a revision mismatch is never auto-merged, and the resolution comparison
runs inside the same captured hop as the plan that would be cached, so a concurrent rename cannot slip
between verification and caching. Previews from `preview_change_set`, `create_terms preview=true`, and
`create_properties preview=true` are all rebasable.

The rebased preview reproduces the original preflight contract exactly: the original request's
`gates`, `timeout_ms`, and `include_impact` are retained with the preview and replayed, so a rebase can
never run a weaker (or spuriously stricter) gate than the preview it replaces.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `change_set_id` | string | yes | — | The cached preview to rebase. |
| `ttl_seconds` | integer | no | 900 | Cache lifetime of the new preview in seconds (1–3600). |

**Returns**

- `change_set_id`, `expires_at`, `base_revision`, `normalized_changes`, `operations`, `summary`,
  `preflight`, `committable`, `committable_reasons`, `satisfiability_checked`, `policy_loaded`,
  `policy_digest`, `preflight_contract_digest`, `snapshot_consistent`, `live_mutated`: on success, the
  full `preview_change_set` result shape for the **new** preview at the current revision.
- `rebased_from`, `resolution_verified`: the original id and `true`, on success and on the
  revision-changed shape below.
- `rebased`: `false` on every non-success shape; success omits it (the new preview's fields answer).
- `error_code`: `rebase_conflict`, `rebase_failed` (with `reason`; the re-plan could not run, for
  example a strict minting refusal after a concurrent delete), `rebase_unsupported`,
  `unknown_change_set`, `change_set_in_progress`, `template_source_conflict` (for `preview_ontology_template`
  change sets when the template source file, format, or compiler version drifted), or
  `revision_changed_during_preview` (resolution verified but the workspace moved again during the preflight;
  nothing was cached).
- `conflicts`, `total_conflicts`, `conflicts_truncated`: on `rebase_conflict`, the differing positions
  as `{position, was, now}` rows (`was`/`now` are `add`/`remove`/`created` entries or `error`; at most
  25 rows, truncation flagged).
- `active_ontology`: on `rebase_conflict`, the active ontology's `iri` and `version_iri` at comparison
  time.
- `base_revision`, `current_revision`: on `rebase_conflict`, the complete original and current
  revision envelopes.

**Example**

```json
{ "change_set_id": "018f...", "ttl_seconds": 900 }
```

---

## `undo_change`

Undo the last change on Protégé's shared undo stack. Reports the net axiom-count change so the caller
can see what the undo did. Fails if there is nothing to undo. Pass `peek=true` to instead REPORT what
the next undo would revert — the transaction's change count and a sample of its axioms — without
undoing anything.

*Mutating (moves the shared history)* — except with `peek=true`, which is a read-only inspection and
works even in read-only mode.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `peek` | boolean | no | `false` | Inspect the next-undo transaction without undoing it (works in read-only mode). |

**Returns**

- `undone`: boolean — always `true` on success.
- `message`: string — human-readable summary.
- `axioms_before`: integer — total axiom count before the undo.
- `axioms_after`: integer — total axiom count after the undo.
- `net_axiom_change`: integer — `axioms_after − axioms_before`.
- `undo_depth`: integer — how many undoable transactions remain on the stack after the undo.
- `can_undo`: boolean — whether more undo steps remain.
- `can_redo`: boolean — whether a redo is now available.
- `dirty`: boolean — Protégé's saved-state flag after the undo.
- `dirty_note`: string — explains that Protégé keeps this flag true until the next save even when
  the undo restored the loaded semantic fingerprint.

With `peek=true` (nothing is undone):

- `peek`: boolean — `true`.
- `can_undo` / `can_redo`: booleans — as above.
- `undo_depth`: integer — how many undoable transactions are on the stack.
- `next_undo`: object — the transaction `undo_change` would revert: `{changes, sample, non_axiom_changes?}`,
  where `changes` is the transaction's total change count, `sample` is up to 20 rows of `{op, axiom}`
  (each listed `add` would be removed and each `remove` re-added), and `non_axiom_changes` counts
  import / ontology-annotation / ontology-id changes (counted, not rendered; present only when non-zero).
  Absent when the stack is empty (the `note` says so).
- `note`: string — how to read the report.

If the undo stack is empty, a plain undo returns an error object: `{ "error": "Nothing to undo." }`
(a peek reports it in `note` instead).

**Example**

```json
{}
```

Inspecting without undoing:

```json
{ "peek": true }
```

---

## `redo_change`

Redo the last undone change on Protégé's shared undo stack (also reports the net axiom-count change).
Fails if there is nothing to redo.

*Mutating (moves the shared history).*

**Arguments**

None.

**Returns**

- `redone`: boolean — always `true` on success.
- `message`: string — human-readable summary.
- `axioms_before`: integer — total axiom count before the redo.
- `axioms_after`: integer — total axiom count after the redo.
- `net_axiom_change`: integer — `axioms_after − axioms_before`.
- `undo_depth`: integer — how many undoable transactions are on the stack after the redo.
- `can_undo`: boolean — whether an undo is available.
- `can_redo`: boolean — whether more redo steps remain.

If there is nothing to redo, returns an error object: `{ "error": "Nothing to redo." }`.

**Example**

```json
{}
```

---

## `create_class`

Creates a named class. Give a full `iri`, or a `namespace` to mint the IRI in (IRI = `namespace` + `name` — useful when terms live in a shared namespace distinct from the ontology IRI), else the IRI is minted from `name` using Protégé's entity-creation settings. An `rdfs:label` (`label` or `name`, tagged with `label_lang`) is added unless `no_label`. Optionally attaches a `parent` superclass.

*Mutating (undoable)* — the declaration, optional label, and optional superclass axiom apply as one undoable transaction. Edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `name` | string | no | — | Short name — the IRI local part when minting, and the default `rdfs:label`. |
| `iri` | string | no | — | Full IRI to use (overrides `namespace`). |
| `namespace` | string | no | — | Namespace to mint the IRI in: IRI becomes `namespace` + `name`. |
| `label` | string | no | `name` | `rdfs:label` text. |
| `label_lang` | string | no | — | Language tag for the `rdfs:label`, e.g. `en-US`. |
| `no_label` | boolean | no | `false` | Do not add any `rdfs:label`. |
| `parent` | string | no | — | Superclass: IRI, name or Manchester class expression. |

**Returns**

- `created`: the created entity as a JSON object (IRI, rendering, type, …).
- `already_existed`: `true` (only when set) — an explicit `iri` named a term already present in the imports closure; the call is then an idempotent re-declaration that adds no second label and no creation-metadata stamp. A different `entity_type` at an existing IRI that would be illegal punning is refused.
- `parent`: the parent operand, present only if one was given.
- `present`: whether the class ended up in the active ontology's signature.

**Example**

```json
{ "name": "Terrier", "parent": "Dog", "label": "Terrier", "label_lang": "en" }
```

---

## `create_entity`

Creates a named entity of a given type: `class`, `object_property`, `data_property`, `annotation_property`, `individual` or `datatype`. IRI handling matches `create_class` — a full `iri`, a `namespace` to mint in (IRI = `namespace` + `name`), or minting from `name`. An `rdfs:label` (`label` or `name`, tagged with `label_lang`) is added unless `no_label`. Use it when you need a non-class entity or want to pick the type explicitly.

*Mutating (undoable)* — declaration plus optional label apply as one undoable transaction. Edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity_type` | string | yes | — | `class` \| `object_property` \| `data_property` \| `annotation_property` \| `individual` \| `datatype`. |
| `name` | string | no | — | Short name — the IRI local part when minting, and the default `rdfs:label`. |
| `iri` | string | no | — | Full IRI to use (overrides `namespace`). |
| `namespace` | string | no | — | Namespace to mint the IRI in: IRI becomes `namespace` + `name`. |
| `label` | string | no | `name` | `rdfs:label` text. |
| `label_lang` | string | no | — | Language tag for the `rdfs:label`, e.g. `en-US`. |
| `no_label` | boolean | no | `false` | Do not add any `rdfs:label`. |

**Returns**

- `created`: the created entity as a JSON object.
- `already_existed`: `true` (only when set) — see `create_class`.

**Example**

```json
{ "entity_type": "object_property", "name": "hasOwner", "namespace": "http://ex.org/pets#" }
```

---

## `create_term`

Creates a class WITH its curation suite in one undoable step (versus `create_class` + several `add_axiom` calls). It mints the class (same `iri`/`namespace`/`label`/`label_lang`/`no_label` options as `create_class`), adds a definition (`definition`, default property `rdfs:comment` — override via `definition_property`, e.g. `skos:definition`), any extra `annotations`, one or more `parents` (each a class name, IRI or Manchester restriction such as `hasPart some Cell`), and optional `equivalent_to` class expressions for a defined class. Reach for it when authoring a fully-annotated term in a single move.

*Mutating (undoable)* — the whole term applies as one undoable transaction; honours `strict` (refuses to mint an unrecognised operand) and reports `new_entities`. New-entity detection is against the imports closure.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `name` | string | no | — | Short name — the IRI local part when minting, and the default label. |
| `iri` | string | no | — | Full IRI to use (overrides `namespace`). |
| `namespace` | string | no | — | Namespace to mint the IRI in: IRI = `namespace` + `name`. |
| `label` | string | no | `name` | `rdfs:label` text. |
| `label_lang` | string | no | — | Language tag for the `rdfs:label`, e.g. `en`. |
| `no_label` | boolean | no | `false` | Do not add any `rdfs:label`. |
| `definition` | string | no | — | Definition text. |
| `definition_property` | string | no | `rdfs:comment` | Annotation property for the definition (e.g. `skos:definition` or a project-specific definition annotation property). |
| `definition_lang` | string | no | — | Language tag for the definition literal. |
| `parents` | array of string | no | — | Superclasses: each a class name, IRI or Manchester class expression. |
| `equivalent_to` | array of string | no | — | Equivalent class expressions for a defined class (each a name, IRI or Manchester class expression). |
| `annotations` | array | no | — | Extra annotations (array of `{property, value | value_iri, lang, datatype}`). |
| `strict` | boolean | no | `false` | If true, fail instead of minting an unrecognised operand. |

**Returns**

- `created`: the created class as a JSON object.
- `new_entities`: array of entities the operands introduced (present only when non-empty).
- `applied`: number of changes committed.

**Example**

```json
{
  "name": "WorkingDog",
  "label": "working dog",
  "definition": "A dog trained to perform tasks.",
  "definition_property": "skos:definition",
  "parents": ["Dog", "hasRole some WorkRole"]
}
```

---

## `create_terms`

The batch form of `create_term`: creates many classes, each with its full curation suite, in ONE undoable transaction (one `undo_change` reverts every term). Each item in `terms` takes the same fields as `create_term` (`name` or a full `iri`, plus `iri`/`namespace`/`label`/`label_lang`/`no_label`/`definition`/`definition_property`/`definition_lang`/`parents`/`equivalent_to`/`annotations`); the top-level `namespace` and `definition_property` act as **defaults** applied to any term that omits its own. Reach for it to intake a set of related terms in a single move. Because nothing lands in the ontology until the whole batch commits, a term that references another term from the same batch must refer to it **by full IRI**.

*Mutating (undoable)* — the whole batch applies as one undoable transaction; honours `strict` (refuses to mint an unrecognised operand) and reports `new_entities`. New-entity detection is against the imports closure. **Atomic**: a malformed term (or a duplicate IRI within the batch) aborts the whole batch with an indexed error, applying nothing. Optionally set `verify=report|rollback` to run the **reasoner-verified apply**: the batch applies live, the selected reasoner re-classifies, and a regression (a newly unsatisfiable class or newly inconsistent ontology) is flagged; `rollback` then reverts the whole batch as one Undo entry — unlike `apply_changes`, whose verify modes use the isolated change-set gate and prevent a failing batch *before* it applies. For the gated, apply-nothing-on-failure workflow here, use `preview=true` + `commit_change_set`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `terms` | array | yes | — | Terms to create; each item mirrors `create_term`'s fields (`name` or a full `iri`, plus `iri`/`namespace`/`label`/`label_lang`/`no_label`/`definition`/`definition_property`/`definition_lang`/`parents`/`equivalent_to`/`annotations`). Change-set previews accept at most 2,000 items, at most 8,000 normalized changes, and an estimated 2 MiB per cached entry. |
| `namespace` | string | no | — | Default namespace to mint IRIs in, applied to any term that omits its own `namespace`. |
| `definition_property` | string | no | `rdfs:comment` | Default definition annotation property, applied to any term that omits its own `definition_property`. |
| `strict` | boolean | no | `false` | If true, fail instead of minting an unrecognised operand (aborts the whole batch). |
| `verify` | string | no | `none` | `none` \| `report` \| `rollback` — reasoner-verify the batch (flag a newly unsatisfiable class or newly inconsistent ontology; `rollback` undoes the whole batch on a regression). Requires a reasoner selected in Protégé; `rollback` additionally refuses up front (applying nothing) when no pre-apply baseline classification can be established. |
| `timeout_ms` | integer | no | 60000 | Max wait in ms for each classification the verify pass runs (1 on a warm reasoner, 2 on a cold one); 1–3600000, fractional or out-of-range values are rejected on the verify/preview paths, ignored with `verify=none` and no preview. With `preview=true` it is the isolated preflight budget instead (omitted default: the policy's `reasoning.timeout_ms`, 120000 without one). |
| `preview` | boolean | no | false | Build a policy-QC change set instead of editing live. Cannot be combined with `verify`. |
| `policy_path` | string | no | discovered | Explicit project policy used when `preview=true`. |
| `gates` | string array | no | reasoner (when selected), profile, governance, structural | No-policy preview stages, as in `preview_change_set` — e.g. to preview in an ontology whose pre-existing unsatisfiable classes would fail the default reasoner stage. Explicitly listed stages become **required**. |
| `ttl_seconds` | integer | no | 900 | Preview lifetime, 1 through 3600 seconds. |
| `include_impact` | string | no | asserted | `asserted` or `none` for the preview. |
| `make_siblings_disjoint` | boolean | no | `false` | Assert pairwise `DisjointClasses` axioms among newly created classes in this batch that share a named superclass (or root). |

**Returns**

- `created`: array of the created classes as JSON objects, in batch order; a term whose IRI
  already existed carries `already_existed: true`.
- `count`: number of terms in the batch.
- `applied`: number of changes that actually landed.
- `disjoint_groups_added`: integer (present only when `make_siblings_disjoint=true`) — number of sibling `DisjointClasses` axioms added.
- `no_ops`: changes duplicated within the batch, already asserted, or cancelled — skipped, present
  only when non-zero.
- `new_entities`: array of entities the operands introduced (present only when non-empty).
- `verify` *(when `verify != none`)*: `{mode, regression, inconsistent, newly_unsatisfiable, rolled_back, applied, classification_started, classification_completed, reasoner, concurrent_change?, was_inconsistent?, note}` — the reasoner-verified-apply shape. Unlike `apply_changes`' change-set gate, there is no `verification_path`/`gate`/`preflight`, and `rolled_back=true` is possible (the batch applied and was then undone as one entry).
- With `preview=true`, returns the same shape as preview_change_set — `change_set_id`: preview id;
  `base_revision`: revision envelope; `expires_at`: expiry; `summary`: normalized counts (including
  `no_ops`); `preflight`: the gate; `committable`: the decision — and does not return live `created` rows.

**Example**

```json
{
  "namespace": "http://ex.org/pets#",
  "definition_property": "skos:definition",
  "terms": [
    { "name": "WorkingDog", "label": "working dog", "definition": "A dog trained to perform tasks.", "parents": ["Dog"] },
    { "name": "GuideDog", "label": "guide dog", "parents": ["http://ex.org/pets#WorkingDog"] }
  ]
}
```

---

## `create_property`

Creates an object or data property WITH its axioms in one undoable step. It mints the property (`property_type` `object`/`data`, default `object`; same `iri`/`namespace`/`label`/`label_lang`/`no_label` options), and optionally adds a `definition`, extra `annotations`, a `domain` (class expression), a `range` (a class expression for object; a datatype / Manchester data range such as `xsd:integer[>= 0]` for data), `super_properties`, `characteristics` (object: `functional`, `inverse_functional`, `transitive`, `symmetric`, `asymmetric`, `reflexive`, `irreflexive`; data: `functional`) and an `inverse_of` (object only). Reach for it to declare a fully-specified property in one call.

*Mutating (undoable)* — applies as one undoable transaction; honours `strict` (refuses to mint an unrecognised operand) and reports `new_entities`. New-entity detection is against the imports closure. Note: `inverse_of` on a data property is an error.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `name` | string | no | — | Short name — the IRI local part when minting, and the default label. |
| `property_type` | string | no | `object` | `object` \| `data`. |
| `iri` | string | no | — | Full IRI to use (overrides `namespace`). |
| `namespace` | string | no | — | Namespace to mint the IRI in: IRI = `namespace` + `name`. |
| `label` | string | no | `name` | `rdfs:label` text. |
| `label_lang` | string | no | — | Language tag for the `rdfs:label`. |
| `no_label` | boolean | no | `false` | Do not add any `rdfs:label`. |
| `definition` | string | no | — | Definition text. |
| `definition_property` | string | no | `rdfs:comment` | Annotation property for the definition. |
| `definition_lang` | string | no | — | Language tag for the definition literal. |
| `domain` | string | no | — | Domain class expression (name, IRI or Manchester). |
| `range` | string | no | — | Range: a class expression (object) or a datatype / Manchester data range (data). |
| `super_properties` | array of string | no | — | Super-properties this is a subproperty of. |
| `characteristics` | array of string | no | — | Property characteristics to assert. |
| `inverse_of` | string | no | — | Inverse object property (object properties only). |
| `annotations` | array | no | — | Extra annotations (array of `{property, value | value_iri, lang, datatype}`). |
| `strict` | boolean | no | `false` | If true, fail instead of minting an unrecognised operand. |

**Returns**

- `created`: the created property as a JSON object.
- `new_entities`: array of entities the operands introduced (present only when non-empty).
- `applied`: number of changes committed.

**Example**

```json
{
  "name": "hasParent",
  "property_type": "object",
  "domain": "Person",
  "range": "Person",
  "characteristics": ["transitive", "irreflexive"],
  "inverse_of": "hasChild"
}
```

---

## `create_properties`

Creates MANY object/data properties in ONE undoable transaction — the array form of `create_property` (mirroring how `create_terms` is the array form of `create_term`). `properties` is an array; each item takes the same fields as `create_property` (only `name` is required). Top-level `namespace`, `definition_property` and `property_type` are **defaults** applied to any item that omits its own. Reach for it when intake hands you a batch of properties (e.g. a domain's relation vocabulary) so they land — and undo — as one unit.

*Mutating (undoable)* — the whole batch is a SINGLE undoable change (one `undo_change` reverts every property) and is **atomic**: a malformed item (or a duplicate IRI within the batch) aborts the whole batch with an indexed error, applying nothing. `strict=true` refuses the batch if any operand would be minted as a new, empty entity. To reference another property in the SAME batch (e.g. as `inverse_of` / `super_properties`), give it an explicit `iri`/`namespace` and reference its full IRI (nothing is in the ontology until the batch commits). Optionally set `verify=report|rollback` to run the **reasoner-verified apply**: the batch applies live, the selected reasoner re-classifies, and a regression (a newly unsatisfiable class or newly inconsistent ontology) is flagged; `rollback` then reverts the whole batch as one Undo entry — unlike `apply_changes`, whose verify modes use the isolated change-set gate and prevent a failing batch *before* it applies. For the gated, apply-nothing-on-failure workflow here, use `preview=true` + `commit_change_set`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `properties` | array | yes | — | The properties to create; each item is a `create_property` field set (only `name` is required). Change-set previews accept at most 2,000 items, at most 8,000 normalized changes, and an estimated 2 MiB per cached entry. |
| `namespace` | string | no | — | Default namespace for any item that gives neither its own `iri` nor `namespace`. |
| `definition_property` | string | no | — | Default definition annotation property for any item that omits its own. |
| `property_type` | string | no | `object` | Default `property_type` (`object`\|`data`) for any item that omits its own. |
| `strict` | boolean | no | `false` | If true, fail the whole batch instead of minting an unrecognised operand. |
| `verify` | string | no | `none` | `none` \| `report` \| `rollback` — reasoner-verify the batch (flag a newly unsatisfiable class or newly inconsistent ontology; `rollback` undoes the whole batch on a regression). Requires a reasoner selected in Protégé; `rollback` additionally refuses up front (applying nothing) when no pre-apply baseline classification can be established. |
| `timeout_ms` | integer | no | 60000 | Max wait in ms for each classification the verify pass runs (1 on a warm reasoner, 2 on a cold one); 1–3600000, fractional or out-of-range values are rejected on the verify/preview paths, ignored with `verify=none` and no preview. With `preview=true` it is the isolated preflight budget instead (omitted default: the policy's `reasoning.timeout_ms`, 120000 without one). |
| `preview` | boolean | no | false | Build a policy-QC change set instead of editing live. Cannot be combined with `verify`. |
| `policy_path` | string | no | discovered | Explicit project policy used when `preview=true`. |
| `gates` | string array | no | reasoner (when selected), profile, governance, structural | No-policy preview stages, as in `preview_change_set` — e.g. to preview in an ontology whose pre-existing unsatisfiable classes would fail the default reasoner stage. Explicitly listed stages become **required**. |
| `ttl_seconds` | integer | no | 900 | Preview lifetime, 1 through 3600 seconds. |
| `include_impact` | string | no | asserted | `asserted` or `none` for the preview. |

**Returns**

- `created`: array of the created properties as JSON objects; a property whose IRI already
  existed carries `already_existed: true`.
- `count`: number of properties in the batch.
- `new_entities`: array of entities the operands introduced (present only when non-empty).
- `applied`: number of changes that actually landed.
- `no_ops`: changes duplicated within the batch, already asserted, or cancelled — skipped, present
  only when non-zero.
- `verify` *(when `verify != none`)*: `{mode, regression, inconsistent, newly_unsatisfiable, rolled_back, applied, classification_started, classification_completed, reasoner, concurrent_change?, was_inconsistent?, note}` — the reasoner-verified-apply shape. Unlike `apply_changes`' change-set gate, there is no `verification_path`/`gate`/`preflight`, and `rolled_back=true` is possible (the batch applied and was then undone as one entry).
- With `preview=true`, returns the same shape as preview_change_set — `change_set_id`: preview id;
  `base_revision`: revision envelope; `expires_at`: expiry; `summary`: normalized counts (including
  `no_ops`); `preflight`: the gate; `committable`: the decision — and applies nothing live.

**Example**

```json
{
  "namespace": "https://example.org/ont/",
  "definition_property": "skos:definition",
  "properties": [
    {"name": "hasPart", "characteristics": ["transitive"], "definition": "x has part y."},
    {"name": "partOf", "inverse_of": "https://example.org/ont/hasPart", "definition": "x is part of y."},
    {"name": "hasWeight", "property_type": "data", "range": "xsd:decimal[>= 0]"}
  ]
}
```

---

## `add_subclass_of`

Asserts that `child` is a subclass of `parent`. Each may be a class name, a full IRI, or a Manchester-syntax class expression (e.g. `hasOwner some Person`). A focused shortcut for the most common axiom; for anything else reach for `add_axiom`.

*Mutating (undoable)* — honours `strict` and reports `new_entities` (entities introduced as a side effect). New-entity detection is against the imports closure; edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `child` | string | yes | — | Subclass: IRI, name or class expression. |
| `parent` | string | yes | — | Superclass: IRI, name or class expression. |
| `strict` | boolean | no | `false` | If true, fail instead of minting a brand-new entity from an unrecognized IRI/name. |

**Returns**

- `applied`: whether the axiom is now present.
- `axiom`: the resulting axiom as a JSON object.
- `new_entities`: array of introduced entities (present only when non-empty).
- `already_present`: `true` (only when set) — the axiom was already asserted, so nothing new was added and the call recorded no undo entry.
- `note`: present when the add had no effect or the axiom was already present (an already-present add does not create an undo entry, so `undo_change` would revert an earlier edit).

**Example**

```json
{ "child": "Puppy", "parent": "Dog" }
```

---

## `add_annotation`

Adds an annotation assertion to an entity (default property `rdfs:label`). The value is a literal (optionally typed with `datatype` or tagged with `lang`) or, with `value_iri`, an IRI. Pass `annotations` to attach axiom annotations (a reified `owl:Axiom`). For a non-entity subject or full OWL 2 symmetry, use `add_axiom` with `axiom_type=annotation_assertion`.

*Mutating (undoable)* — honours `strict` and reports `new_entities`. New-entity detection is against the imports closure; edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Target subject: entity IRI/name or any absolute IRI. |
| `property` | string | no | `rdfs:label` | Annotation property: `rdfs:label`, `rdfs:comment`, or an IRI/name. |
| `value` | string | no | — | Literal text value (omit if `value_iri` is given). |
| `value_iri` | string | no | — | IRI-valued annotation: an entity name/IRI or absolute IRI (alternative to `value`). |
| `lang` | string | no | — | Language tag for a literal value, e.g. `en`. |
| `datatype` | string | no | — | Datatype IRI/name for a typed literal value. |
| `annotations` | array | no | — | Axiom annotations on this assertion (array of `{property, value | value_iri, lang, datatype}`). |
| `strict` | boolean | no | `false` | If true, fail instead of minting a brand-new entity from an unrecognized IRI/name. |

**Returns**

- `applied`: whether the annotation axiom is now present.
- `axiom`: the resulting axiom as a JSON object.
- `new_entities`: array of introduced entities (present only when non-empty).
- `already_present`: `true` (only when set) — the axiom was already asserted; no undo entry was recorded.
- `note`: present when the add had no effect or the axiom was already present.

**Example**

```json
{ "entity": "Dog", "property": "rdfs:comment", "value": "A domestic canine.", "lang": "en" }
```

---

## `set_label`

Sets (upserts) an entity's `rdfs:label`: removes any existing `rdfs:label` on the entity in the SAME language and adds the new one. Use it to fix a label without hand-removing the old axiom — `rename_entity` changes the IRI, not the label. Only labels matching the given `lang` (or all untagged labels when `lang` is omitted) are replaced.

*Mutating (undoable)* — the removals plus the new label apply as one undoable transaction. Edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Target entity: IRI or display name. |
| `value` | string | yes | — | New `rdfs:label` text. |
| `lang` | string | no | — | Language tag, e.g. `en-US`. Only labels in the same language are replaced. |

**Returns**

- `entity`: the subject IRI (string).
- `label`: the new label text.
- `lang`: the language tag, present only if one was given.
- `removed_previous`: number of prior same-language labels removed.

**Example**

```json
{ "entity": "Dog", "value": "domestic dog", "lang": "en" }
```

---

## `add_axiom`

Adds a structured axiom selected by `axiom_type`, supplying the operands the chosen type needs (e.g. sub/super, `classes[]`, class/individual, property/subject/object, property/subject/value with optional `lang`/`datatype`, property/domain, property/range). Any class operand may be a named class, a full IRI, or a Manchester-syntax class expression such as `Animal and (hasOwner some Person)` — so defined classes and restrictions are expressible via `equivalent_classes` / `subclass_of`. The set of valid `axiom_type` values and their exact operand sets are documented on the dedicated "Axiom types" page rather than reproduced here.

*Mutating (undoable)* — honours `strict` and reports `new_entities` (entities introduced as a side effect). New-entity detection is against the imports closure; edits the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `axiom_type` | string | yes | — | The axiom kind to build; see the "Axiom types" page for the full catalog. |
| *(operands)* | varies | varies | — | Type-specific operands (e.g. `sub`/`super`, `classes`, `class`/`individual`, `property`/`subject`/`object`/`value`, `domain`, `range`). See "Axiom types". |
| `strict` | boolean | no | `false` | If true, fail instead of minting a brand-new entity from an unrecognized IRI/name. |

**Returns**

- `applied`: whether the axiom is now present.
- `axiom`: the resulting axiom as a JSON object.
- `new_entities`: array of introduced entities (present only when non-empty).
- `already_present`: `true` (only when set) — the axiom was already asserted, so nothing new was added and the call recorded no undo entry.
- `note`: present when the add had no effect or the axiom was already present (an already-present add does not create an undo entry, so `undo_change` would revert an earlier edit).

**Example**

```json
{ "axiom_type": "equivalent_classes", "classes": ["Parent", "Person and (hasChild some Person)"] }
```

---

## `remove_axiom`

Removes a structured axiom — the same `axiom_type` + operands as `add_axiom`. It builds the axiom and, if the active ontology asserts it, removes it; otherwise it returns an error saying the axiom is not present. See the "Axiom types" page for the operand catalog.

*Mutating (undoable)* — edits the active ontology. Returns an error object (`{ "error": ... }`) when the axiom is not present in the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `axiom_type` | string | yes | — | The axiom kind to build (same as `add_axiom`); see the "Axiom types" page. |
| *(operands)* | varies | varies | — | Type-specific operands matching the chosen `axiom_type`. See "Axiom types". |

**Returns**

- `removed`: whether the axiom is now gone.
- `axiom`: the targeted axiom as a JSON object.
- On failure, an error object whose message names the axiom not present in the active ontology.

**Example**

```json
{ "axiom_type": "subclass_of", "sub": "Puppy", "super": "Dog" }
```

---

## `rename_entity`

Changes an entity's IRI throughout the active ontology (or across `imports_closure` / all `loaded` ontologies via `scope`) — every axiom and annotation that references the old IRI is rewritten to the new one. If the IRI is punned across several entity types, all of them are renamed. The `new_iri` must be a full absolute IRI. Use it to repoint references, not to change a display label (see `set_label` for that). Pass `preview=true` to only REPORT what the rename would rewrite, without changing anything.

*Mutating (undoable)* — operates on the active ontology by default (or `imports_closure` / `loaded` when `scope` is set); with `preview=true` it is a read-only dry-run that works even in read-only mode. Returns an error object if the entity is not found, `new_iri` is not absolute, the IRI is unchanged, or the old IRI is not referenced.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Entity to rename: an IRI or display name. |
| `new_iri` | string | yes | — | New full IRI for the entity. |
| `scope` | string | no | `active` | Which ontologies to rewrite: `active`, `imports_closure`, or `loaded`. |
| `preview` | boolean | no | `false` | Dry-run: report the rewrite without applying anything (works in read-only mode). |

**Returns**

- `renamed`: `true`.
- `old_iri`: the previous IRI (string).
- `new_iri`: the new IRI (string).
- `changes`: number of ontology changes applied.
- `scope`: target scope (present when non-`active`).
- `affected_ontologies`: array of affected ontology labels (present when non-`active`).

With `preview=true` (nothing is changed; the change list is the same either way, so the preview is exactly what an apply would do):

- `preview`: `true`.
- `old_iri` / `new_iri` / `scope` / `affected_ontologies`: as above.
- `changes`: number of ontology changes the rename would apply.
- `new_iri_already_in_signature`: boolean — `true` when the new IRI already occurs in the imports closure's signature, so renaming would **merge** the two entities.
- `rewritten_axioms_sample`: array of up to 20 axiom objects — how referencing axioms would read after the rename.
- `change_set_id`, `base_revision`, `preflight`, `committable`: cached `ChangeSetStore` preview token and revision envelope so callers can inspect `analyze_change_impact(change_set_id=..., include_inferred=true)` and commit atomically via `commit_change_set`.
- `note`: reminder that nothing was changed (and a merge warning when the new IRI collides).

**Example**

```json
{ "entity": "Dog", "new_iri": "http://ex.org/pets#Canine" }
```

---

## `rename_entities`

Batch-renames multiple entities across the active ontology, its imports closure, or all loaded ontologies. Supports two modes: `search_replace` (substring or regex IRI rewriting) and `iris_to_labels` (converting meaningful IRI local names into label annotations and minting sequential or UUID opaque IRIs). Pass `preview=true` to inspect mappings, collisions, and a committable `change_set_id` without mutating.

*Mutating (undoable)* — applies all renames and generated label axioms in one undoable transaction.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `mode` | string | no | `search_replace` | `search_replace` or `iris_to_labels`. |
| `scope` | string | no | `active` | `active`, `imports_closure`, or `loaded`. |
| `entity_types` | array | no | all | Filter by `class`, `object_property`, `data_property`, `annotation_property`, `individual`, `datatype`. |
| `namespace_filter` | string | no | — | Only process entities whose IRI starts with this prefix. |
| `find` | string | no | — | `search_replace`: literal substring or regex pattern to match. |
| `replace` | string | no | `""` | `search_replace`: replacement text (supports `$1..$N` when `regex=true`). |
| `regex` | boolean | no | `false` | `search_replace`: treat `find` as a Java regular expression. |
| `match_target` | string | no | `iri` | `search_replace`: match against full `iri` or `local_name` only. |
| `id_prefix` | string | no | — | `iris_to_labels`: base IRI namespace for minted opaque IDs. |
| `id_prefix_token` | string | no | `""` | `iris_to_labels`: optional token before generated IDs (e.g. `ONT_`). |
| `id_generator` | string | no | `sequential` | `iris_to_labels`: `sequential` or `uuid`. |
| `id_start` | integer | no | `1` | `iris_to_labels`: starting counter for sequential IDs. |
| `id_digits` | integer | no | `7` | `iris_to_labels`: zero-padded width for sequential IDs. |
| `label_property` | string | no | `rdfs:label` | `iris_to_labels`: annotation property for extracted labels. |
| `lang` | string | no | — | `iris_to_labels`: optional BCP-47 language tag for generated labels. |
| `word_separator` | string | no | `space` | `iris_to_labels`: split camelCase/`_`/`-` into `space`-separated words or keep `raw`. |
| `skip_if_labeled` | boolean | no | `false` | `iris_to_labels`: skip adding a label when `label_property` is already present. |
| `include_already_opaque` | boolean | no | `false` | `iris_to_labels`: also re-mint entities whose local names already look like opaque IDs. |
| `preview` | boolean | no | `false` | Dry-run with isolated preflight and `ChangeSetStore` caching. |
| `include_impact` / `gates` / `timeout_ms` / `ttl_seconds` / `policy_path` | mixed | no | — | Standard `ChangeSet` preview options when `preview=true`. |

**Returns**

- `preview`: boolean.
- `mode`: effective mode (`search_replace` or `iris_to_labels`).
- `scope`: effective scope.
- `renamed_entities`: number of distinct entity IRIs renamed.
- `changes`: number of ontology changes.
- `skipped`: number of entities skipped (e.g. already opaque).
- `collisions`: array of collision warnings.
- `affected_ontologies`: array of affected ontology labels.
- `mappings_sample`: array of up to 20 `{old_iri, new_iri, label}` objects.
- `note`: summary note.
- When `preview=true`: also includes `change_set_id`, `base_revision`, `normalized_changes`, `include_impact`, `operations`, `summary`, `preflight`, `committable_reasons`, `expires_at`, `committable`, `satisfiability_checked`, `policy_loaded`, `snapshot_consistent`, `live_mutated`.

---

## `delete_entity`

Deletes an entity from the active ontology: removes its declaration and every axiom that references it. If the IRI is punned across several entity types, all are removed unless `entity_type` narrows it to one. Reach for it to fully retract a term; contrast with `deprecate_entity`, which keeps the term. Pass `preview=true` to only REPORT the blast radius — every axiom the delete would remove — without changing anything.

*Mutating (undoable)* — operates on the active ontology only; with `preview=true` it is a read-only dry-run that works even in read-only mode. Returns an error object if no matching entity is found, or if the target is not referenced in the active ontology.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Entity to delete: an IRI or display name. |
| `entity_type` | string | no | — | `class` \| `object_property` \| `data_property` \| `annotation_property` \| `individual` \| `datatype` (narrows a punned IRI). |
| `scope` | string | no | `active` | Which ontologies to delete from: `active`, `imports_closure`, or `loaded`. |
| `preview` | boolean | no | `false` | Dry-run: report what would be removed without applying anything (works in read-only mode). |

**Returns**

- `deleted`: array of the removed entities as JSON objects.
- `removed_axioms`: number of axioms removed.
- `scope`: target scope (present when non-`active`).
- `affected_ontologies`: array of affected ontology labels (present when non-`active`).

With `preview=true` (nothing is deleted; the change list is the same either way, so the previewed blast radius is exactly what an apply would remove):

- `preview`: `true`.
- `would_delete`: array of the targeted entities as JSON objects.
- `scope` / `affected_ontologies`: target scope and affected ontology labels.
- `removed_axioms`: number of axioms the delete would remove.
- `removed_axioms_sample`: array of up to 20 axiom objects — a sample of the axioms that would be removed.
- `change_set_id`, `base_revision`, `preflight`, `committable`: cached `ChangeSetStore` preview token and revision envelope for `analyze_change_impact` / `commit_change_set`.
- `note`: reminder that nothing was deleted.

**Example**

```json
{ "entity": "Dog", "entity_type": "class" }
```

---

## `deprecate_entity`

Deprecates a term using the standard obsolescence pattern in one undoable step: asserts `owl:deprecated true`, and — when `replaced_by` is given — a replacement pointer (auto-resolved from the ontology closure's declared replacement property, falling back to `dcterms:isReplacedBy`; override with `replaced_by_property`) to the replacement term, plus any extra `annotations` (e.g. a `skos:changeNote`). By default the term and its axioms are kept and existing usages are NOT rewritten; pass `strip_logical_axioms=true` to also remove logical axioms referencing the deprecated entity (so obsoleted terms leave the active reasoned hierarchy and satisfy `deprecated_in_use`), and `label_prefix` (e.g. `"obsolete "`) to prepend a prefix to existing preferred labels when not already prefixed. Pass `preview=true` for a read-only `ChangeSetStore` dry-run returning `change_set_id`, `base_revision`, `preflight`, and `committable`. Re-deprecating with the same annotations is a no-op.

*Mutating (undoable)* — each annotation is added only if not already present; edits the active ontology (`preview=true` is read-only and works in read-only mode). Returns an error object if the entity is not found.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Term to deprecate: an IRI or display name. |
| `replaced_by` | string | no | — | Replacement term: an IRI or display name. |
| `replaced_by_property` | string | no | closure-resolved or `dcterms:isReplacedBy` | Annotation property for the replacement pointer. |
| `annotations` | array | no | — | Extra annotations to add (e.g. a change note; array of `{property, value \| value_iri, lang, datatype}`). |
| `strip_logical_axioms` | boolean | no | `false` | Also remove logical axioms referencing the deprecated entity so it leaves the active reasoned hierarchy. |
| `migrate_references` | boolean | no | `false` | Rewrite logical axiom references to `replaced_by` (auto-discovered from existing replacement annotations if omitted) while keeping declaration and obsolescence metadata. Cannot combine with `strip_logical_axioms=true`. |
| `copy_annotations` | boolean | no | `false` | Copy non-deprecation annotations from the deprecated entity to `replaced_by` (Protégé `Merge into entity...` parity), skipping `owl:deprecated`, `replaced_by_property`, duplicates, and conflicting primary labels when `replaced_by` already has one. |
| `scope` | string | no | `active` | Scope for `strip_logical_axioms`, `migrate_references`, or `copy_annotations`: `active`, `imports_closure`, or `loaded`. |
| `label_prefix` | string | no | — | Optional prefix (e.g. `"obsolete "`) to prepend to existing preferred labels if not already prefixed. |
| `preview` | boolean | no | `false` | Dry-run in isolated ChangeSet preflight and return `change_set_id`, `base_revision`, `preflight`, and `committable` without mutating. |

**Returns**

- `deprecated`: the deprecated entity as a JSON object.
- `replaced_by`: the replacement IRI string, present only if one was given or discovered.
- `applied`: number of changes committed.
- `scope` / `migrated_references` / `copied_annotations` / `affected_ontologies`: present when `migrate_references=true`, `copy_annotations=true`, or non-`active` `scope` is used.
- `note`: present only when the term was already deprecated with the requested annotations (with `applied` 0).

With `preview=true`: returns `preview: true`, `change_set_id`, `base_revision`, `preflight`, `committable`, and the planned change summary without mutating the active ontology.

**Example**

```json
{ "entity": "OldDog", "replaced_by": "Dog", "strip_logical_axioms": true, "label_prefix": "obsolete ", "preview": true }
```

---

## `move_class`

Reparents a class — its subtree follows automatically, since subclasses point at it. It removes the class's asserted NAMED superclass axioms and asserts `SubClassOf(class, new_parent)`. Anonymous restriction superclasses are left untouched, and an existing named parent equal to `new_parent` is kept. Pass `keep_other_parents=true` to ADD the new parent without removing the existing ones; omit `new_parent` to detach the class to a root. Pass `preview=true` for a read-only `ChangeSetStore` dry-run returning `change_set_id`, `base_revision`, `preflight`, and `committable`.

*Mutating (undoable)* — applies as one undoable transaction; edits the active ontology (`preview=true` is read-only and works in read-only mode). Returns an error object if `new_parent` is omitted while `keep_other_parents=true` (nothing to do).

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Class to move: an IRI or display name. |
| `new_parent` | string | no | — | New superclass: a class name, IRI or Manchester class expression (omit to detach to a root). |
| `keep_other_parents` | boolean | no | `false` | Add `new_parent` without removing existing named superclasses (default: replace them). |
| `strict` | boolean | no | `false` | Fail instead of minting a brand-new class from an unrecognized `new_parent` IRI/name (guards against typos). Minted classes are always reported as `new_entities`. |
| `preview` | boolean | no | `false` | Dry-run in isolated ChangeSet preflight and return `change_set_id`, `base_revision`, `preflight`, and `committable` without mutating. |

**Returns**

- `moved`: the moved class as a JSON object.
- `new_parent`: the rendered new parent, present only when one was given.
- `removed_parents`: number of prior named superclass axioms removed.
- `applied`: number of changes committed.
- `new_entities`: array of entities a not-yet-declared `new_parent` introduced (present only when non-empty).
- `note`: present only when there was no change (with `removed_parents`/`applied` 0).

`entity` must be an existing class (an unknown IRI is refused instead of being minted and "moved").

With `preview=true`: returns `preview: true`, `change_set_id`, `base_revision`, `preflight`, `committable`, and the planned change summary without mutating the active ontology.

**Example**

```json
{ "entity": "Terrier", "new_parent": "WorkingDog", "keep_other_parents": false }
```

---

## `refactor_axioms`

Applies deterministic OWL axiom refactorings across the active ontology, its imports closure, or all loaded ontologies: `convert_pun_assertions_to_annotations`, `coerce_data_property_values`, `split_subclass_axioms`, `amalgamate_subclass_axioms`, `split_disjoint_classes`, `amalgamate_disjoint_classes`, `convert_min1_to_some`, `convert_to_primitive`, `convert_to_defined`, `add_covering_axiom`, or `remove_disjoint_axioms`. Pass `preview=true` to inspect the exact delta and obtain a committable `change_set_id`.

*Mutating (undoable)* — applies all axiom rewrites in one undoable transaction.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `operation` | string | yes | — | `convert_pun_assertions_to_annotations`, `coerce_data_property_values`, `split_subclass_axioms`, `amalgamate_subclass_axioms`, `split_disjoint_classes`, `amalgamate_disjoint_classes`, `convert_min1_to_some`, `convert_to_primitive`, `convert_to_defined`, `add_covering_axiom`, or `remove_disjoint_axioms`. |
| `scope` | string | no | `active` | `active`, `imports_closure`, or `loaded`. |
| `entities` | array | no | all | Target entity IRIs/names. Required for `convert_to_primitive`, `convert_to_defined`, and `add_covering_axiom`; for `remove_disjoint_axioms`, pass parent class(es) to remove local subclass disjoints or omit to remove all disjoint axioms; optional filter for all other operations. |
| `preview` | boolean | no | `false` | Dry-run with isolated preflight and `ChangeSetStore` caching. |
| `include_impact` / `gates` / `timeout_ms` / `ttl_seconds` / `policy_path` | mixed | no | — | Standard `ChangeSet` preview options when `preview=true`. |

**Returns**

- `preview`: boolean.
- `operation`: operation name.
- `scope`: effective scope.
- `changes`: total ontology changes.
- `axioms_removed`: count of removed axioms.
- `axioms_added`: count of added axioms.
- `affected_ontologies`: array of affected ontology labels.
- `warnings`: array of non-fatal warnings (e.g. retained property declarations still used elsewhere).
- `removed_axioms_sample` / `added_axioms_sample`: arrays of up to 20 `{axiom_type, rendering}` summaries.
- `note`: summary note.
- When `preview=true`: also includes the standard `ChangeSetStore` preview envelope (`change_set_id`, `base_revision`, `preflight`, `committable`, etc.).

---

## `normalize_annotations`

Deterministically normalizes annotation assertion axioms in bulk across the active ontology, its imports closure, or all loaded ontologies: trim or collapse literal whitespace, standardize or strip BCP-47 language tags, and migrate annotations from one property to another while preserving axiom annotations. Pass `preview=true` to inspect the exact delta and obtain a committable `change_set_id`.

*Mutating (undoable)* — applies all annotation rewrites (and any needed target `Declaration(AnnotationProperty)` axioms) in one undoable transaction.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `scope` | string | no | `active` | `active`, `imports_closure`, or `loaded`. |
| `properties` | array | no | all | Annotation property IRIs/names to filter. |
| `entities` | array | no | all | Subject entity IRIs/names to filter. |
| `lang_filter` | string | no | — | Literal language filter: BCP-47 tag (e.g. `en`) or `none`/empty for untagged literals. |
| `trim_whitespace` | boolean | no | `false` | Trim leading/trailing whitespace on text annotation literals. |
| `collapse_whitespace` | boolean | no | `false` | Trim and collapse internal whitespace runs to single spaces on text literals. |
| `set_lang` | string | no | — | Standardize text literals to this BCP-47 language tag. |
| `overwrite_lang` | boolean | no | `false` | When `set_lang` is set, overwrite differing existing language tags instead of only tagging untagged literals. |
| `strip_lang` | boolean | no | `false` | Remove language tags from text literals. |
| `from_property` | string | no | — | Source annotation property IRI/name to migrate from (requires `to_property`). |
| `to_property` | string | no | — | Target annotation property IRI/name to migrate to (requires `from_property`). |
| `preview` | boolean | no | `false` | Dry-run with isolated preflight and `ChangeSetStore` caching. |
| `include_impact` / `gates` / `timeout_ms` / `ttl_seconds` / `policy_path` | mixed | no | — | Standard `ChangeSet` preview options when `preview=true`. |

**Returns**

- `preview`: boolean.
- `scope`: effective scope.
- `normalized_axioms`: count of annotation assertion axioms rewritten.
- `changes`: total ontology changes.
- `axioms_removed`: count of removed axioms.
- `axioms_added`: count of added axioms.
- `affected_ontologies`: array of affected ontology labels.
- `warnings`: array of non-fatal warnings.
- `removed_axioms_sample` / `added_axioms_sample`: arrays of up to 20 `{axiom_type, rendering}` summaries.
- `note`: summary note.
- When `preview=true`: also includes the standard `ChangeSetStore` preview envelope (`change_set_id`, `base_revision`, `preflight`, `committable`, etc.).
