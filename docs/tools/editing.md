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

## `apply_changes`

Applies a batch of axiom add/remove operations in ONE call — each item being an `axiom_type` + operands with an optional `op` = `add` (default) or `remove`. The whole batch commits as a **single undoable transaction**, so one `undo_change` reverts all of it at once. It reports, per operation, what was applied/removed and any new entities introduced, plus a summary. Use `preview_change_set` + `commit_change_set` for the staged, revision-pinned workflow. Because nothing is applied until the batch completes, an operation that references an entity introduced by an *earlier* operation in the same batch must refer to it by full IRI.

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
| `operations` | array | yes | — | Axiom changes to apply; each item is a structured axiom operand set (`axiom_type` + operands; see [Axiom types](axiom-types.html)) plus optional `op` = `add`/`remove` and optional `ontology`. |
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
| `operations` | object array | yes | — | Same structured operations accepted by `apply_changes`, capped at 2,000 per preview. |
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

## `create_entity`

Creates a named entity of a given type: `class`, `object_property`, `data_property`, `annotation_property`, `individual` or `datatype`. Give a full `iri`, or a `namespace` to mint the IRI in (IRI = `namespace` + `name`), else the IRI is minted from `name`. An `rdfs:label` (`label` or `name`, tagged with `label_lang`) is added unless `no_label`. Use `create_terms` or `create_properties` when authoring curated terms/properties with annotations, parents, or domains/ranges.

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
- `already_existed`: `true` (only when set) — an explicit `iri` named a term already present in the imports closure.

**Example**

```json
{ "entity_type": "object_property", "name": "hasOwner", "namespace": "http://ex.org/pets#" }
```

---

## `create_terms`

Creates one or more curated classes, each with its full annotation and axiom suite, in ONE undoable transaction (one `undo_change` reverts every term). Each item in `terms` accepts `name` or a full `iri`, plus `namespace`, `label`, `label_lang`, `no_label`, `definition`, `definition_property`, `definition_lang`, `parents`, `equivalent_to`, and `annotations`; the top-level `namespace` and `definition_property` act as **defaults** applied to any term that omits its own. Reach for it to author a single curated term or intake a batch of related terms in a single move. Because nothing lands in the ontology until the whole batch commits, a term that references another term from the same batch must refer to it **by full IRI**.

*Mutating (undoable)* — the whole batch applies as one undoable transaction; honours `strict` (refuses to mint an unrecognised operand) and reports `new_entities`. New-entity detection is against the imports closure. **Atomic**: a malformed term (or a duplicate IRI within the batch) aborts the whole batch with an indexed error, applying nothing. Optionally set `verify=report|rollback` to run the **reasoner-verified apply**: the batch applies live, the selected reasoner re-classifies, and a regression (a newly unsatisfiable class or newly inconsistent ontology) is flagged; `rollback` then reverts the whole batch as one Undo entry — unlike `apply_changes`, whose verify modes use the isolated change-set gate and prevent a failing batch *before* it applies. For the gated, apply-nothing-on-failure workflow here, use `preview=true` + `commit_change_set`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `terms` | array | yes | — | Terms to create; each item accepts `name` or a full `iri`, plus `namespace`, `label`, `label_lang`, `no_label`, `definition`, `definition_property`, `definition_lang`, `parents`, `equivalent_to`, and `annotations`. Change-set previews accept at most 2,000 items, at most 8,000 normalized changes, and an estimated 2 MiB per cached entry. |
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

## `create_properties`

Creates one or more object or data properties in ONE undoable transaction. `properties` is an array; each item accepts `name` (or full `iri`), `property_type` (`object`\|`data`), `namespace`, `label`, `label_lang`, `no_label`, `definition`, `definition_property`, `definition_lang`, `domain`, `range`, `super_properties`, `characteristics`, `inverse_of` (object properties only), and `annotations`. Top-level `namespace`, `definition_property`, and `property_type` are **defaults** applied to any item that omits its own. Reach for it when introducing a single property or a batch of domain relations so they land — and undo — as one unit.

*Mutating (undoable)* — the whole batch is a SINGLE undoable change (one `undo_change` reverts every property) and is **atomic**: a malformed item (or a duplicate IRI within the batch) aborts the whole batch with an indexed error, applying nothing. `strict=true` refuses the batch if any operand would be minted as a new, empty entity. To reference another property in the SAME batch (e.g. as `inverse_of` / `super_properties`), give it an explicit `iri`/`namespace` and reference its full IRI (nothing is in the ontology until the batch commits). Optionally set `verify=report|rollback` to run the **reasoner-verified apply**: the batch applies live, the selected reasoner re-classifies, and a regression (a newly unsatisfiable class or newly inconsistent ontology) is flagged; `rollback` then reverts the whole batch as one Undo entry — unlike `apply_changes`, whose verify modes use the isolated change-set gate and prevent a failing batch *before* it applies. For the gated, apply-nothing-on-failure workflow here, use `preview=true` + `commit_change_set`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `properties` | array | yes | — | The properties to create; each item accepts `name` (or `iri`) plus optional `property_type`, `namespace`, `label`, `definition`, `domain`, `range`, `super_properties`, `characteristics`, `inverse_of`, and `annotations`. Change-set previews accept at most 2,000 items, at most 8,000 normalized changes, and an estimated 2 MiB per cached entry. |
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

## `rename_entities`

Renames one or more entities across the active ontology, its imports closure, or all loaded ontologies. Supports three modes: `explicit` (renaming specific `{entity, new_iri}` pairs via `renames[]`), `search_replace` (substring or regex IRI rewriting), and `iris_to_labels` (converting meaningful IRI local names into label annotations and minting sequential or UUID opaque IRIs). Pass `preview=true` to inspect mappings, collisions, and a committable `change_set_id` without mutating.

*Mutating (undoable)* — applies all renames and generated label axioms in one undoable transaction.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `mode` | string | no | `explicit` (when `renames` is set) or `search_replace` | `explicit`, `search_replace`, or `iris_to_labels`. |
| `renames` | array | no | — | `explicit`: array of `{entity, new_iri}` pairs (1–2000). |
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
