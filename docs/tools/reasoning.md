---
title: "Reasoning, abduction & SWRL rules"
parent: "Tools"
nav_order: 3
---


# Reasoning, abduction & SWRL rules
{: .no_toc }

Select and run an installed OWL reasoner, inspect reviewed reasoner capabilities, classify root vs.
derived unsatisfiable classes, answer DL queries, explain entailments and inconsistencies with causal
derivation steps and repair candidates, diagnose missing inferences via isolated counter-model and
what-if abduction, preview and commit bounded inference materialization, author and atomically update
SWRL rules and SQWRL queries (`swrl:Imp` axioms) via text syntax or structured atoms with `dry_run`
validation and inference previews, validate rules against exact reasoner profiles, and execute SWRL
rules, SQWRL queries, and built-in catalog discovery over an optional installed Protégé
`swrltab-plugin` / Drools OSGi bridge.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `list_reasoners`

Lists every reasoner factory installed in Protégé (or bundled in headless CLI/stdio: `HermiT`, `ELK`, and `Structural`), marks the one currently selected, and attaches structured per-reasoner capability summaries (`capabilities`: `profile_status`, `owl_profiles_supported`, `consistency_supported`, `satisfiability_supported`, `property_chains_supported`, `swrl_supported`, `swrl_builtins_supported`, `incremental_reasoning`) from the exact-profile registry so callers can compare installed reasoners against an ontology's OWL 2 profile fit (`validate_ontology(check_profile=true, owl_profile="all")`) before switching. Factories remain separate even when they share a display name, so their ids can still be discovered and used to disambiguate `set_reasoner` before classifying with `run_reasoner`.

*Read-only.*

**Arguments**

None.

**Returns**

- `count`: integer — number of installed/bundled reasoners.
- `reasoners`: array of rows sorted by name (or deterministic registry order in headless mode), each `{name, id, current, capabilities?}` where `current` flags the selected reasoner and `capabilities` reports factual OWL/SWRL support from the built-in capability registry.
- `current_id`: string — the currently selected reasoner factory id; present only when non-null.
- `status`: string — current reasoner status (e.g. `NO_REASONER_FACTORY_CHOSEN`, `REASONER_NOT_INITIALIZED`, `INITIALIZED`, `OUT_OF_SYNC`, `INCONSISTENT`).
- `classified`: boolean — whether the active reasoner currently has classified results.
- `in_progress`: boolean — whether classification is currently running.
- `precomputed_inferences`: string array (optional) — currently configured precomputed inference types from Protégé's reasoner preferences.

If no reasoner plugins are installed, the tool returns an error object `{error}`.

---

## `set_reasoner`

Selects the reasoner Protégé will use, resolving the given reference against the installed reasoners from `list_reasoners`. A full display name (e.g. `HermiT 1.4.3.456`) or factory id matches exactly (case-insensitive) and pins that version; a version-less name — the recommended convention, e.g. `HermiT` — matches when its whitespace tokens appear as a contiguous whole-token, case-insensitive run inside an installed display name, and is accepted only when exactly ONE installed reasoner matches. Partial versions (`HermiT 1.4`) never match. The same resolution rule governs the project policy's `reasoning.reasoner` (including `run_project_qc`'s required-reasoner comparison) and `semantic_diff`'s `reasoner` argument. This only selects; it does not classify — call `run_reasoner` afterwards.

*Mutating (undoable)* — routed through the write path, so it honours the read-only / confirm-each-write preference gates.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `reasoner` | string | yes | — | Reasoner reference (see `list_reasoners`): a factory id or full display name matches exactly (case-insensitive) and pins the version; a version-less name resolves as a whole-token run and must match exactly one installed reasoner. |

**Returns**

- `selected`: object `{name, id}` — the reasoner that was selected.
- `message`: string — a reminder to call `run_reasoner` to classify.

If no installed reasoner matches `reasoner`, the tool returns an error object `{error}` listing the available reasoners; a reference that matches more than one installed reasoner is likewise an error naming every candidate as `name [factory id]`. Use a full display name when that distinguishes the installs, or the factory id when display names collide.

**Example**

```json
{ "reasoner": "HermiT" }
```

---

## `run_reasoner`

Starts/synchronizes or stops the reasoner selected in Protégé. With default `action='start'` (or `'sync'`), runs classification (optionally selecting specific `inference_types` and persisting them with `save_preferences=true`) and blocks off-EDT until completion or timeout. Reports the resulting reasoner status and, when `class_hierarchy` was precomputed, the unsatisfiable-class count (omitted for a subset run that skips it, so no classification runs on the UI thread) — and **warns** when the ontology has SWRL rules the selected reasoner silently ignores (ELK). With `action='stop'`, disposes the active reasoner (and interrupts any in-progress classification) and clears inferred state without changing the selected reasoner factory.

*Read-only.* If no reasoner is selected (for `start`/`sync`), it returns an error object rather than classifying.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `action` | string (`start` \| `sync` \| `stop`) | no | `start` | Reasoner lifecycle action (`stop` disposes the active reasoner and clears inferred state). |
| `inference_types` | string array | no | all | Subset of OWLAPI precomputed inference types (`class_hierarchy`, `object_property_hierarchy`, `data_property_hierarchy`, `class_assertions`, `object_property_assertions`, `data_property_assertions`, `same_individual`, `different_individuals`, `disjoint_classes`). |
| `save_preferences` | boolean | no | `false` | When `true` with `inference_types`, persist the selected precomputed inference types to Protégé's reasoner preferences. This rewrites the user's persisted Protégé preferences, so it requires the `ontology:admin` capability and the read-only / confirm-each-write gates (like `set_reasoner`); nothing is saved when no reasoner is selected. |
| `timeout_ms` | integer | no | `60000` | Max wait in ms. |

**Returns**

On `action='start'` or `'sync'` when started:

- `started`: boolean — `true`.
- `completed`: boolean — whether classification signalled completion within the timeout.
- `reasoner`: string — the current reasoner name.
- `status`: string — the reasoner status.
- `inference_types`: string array — the precomputed inference types used.
- `preferences_saved`: boolean (optional) — `true` when `save_preferences=true` persisted the selection.
- `inconsistent`: boolean — whether the ontology is inconsistent.
- `unsatisfiable_count`: integer — number of unsatisfiable classes; present only when the reasoner produced results and could answer.
- `message`: string — a human-readable summary (timeout note, reasoner, status, inconsistency/unsat details).
- `warning`: string — present only when the ontology (with imports) contains SWRL rules and the selected reasoner is **ELK**, which does not support SWRL and silently IGNORES rules: the results include no rule-derived inferences (use a rule-aware reasoner such as Pellet — or HermiT for rules without built-in atoms — when the rules matter).

On `action='stop'`:

- `stopped`: boolean — `true`.
- `reasoner`: string — the current reasoner name.
- `status`: string — resulting reasoner status after stopping.
- `message`: string — confirmation message.

If classification could not be started (no reasoner selected, or one already running) the result is the shorter `{started: false, message}`. If no reasoner is selected up front, an error object `{error}` is returned instead.

**Example**

```json
{ "timeout_ms": 120000 }
```

---

## `get_reasoner_capabilities`

Reports capabilities for the currently selected reasoner — or any other installed/bundled reasoner passed via the optional `reasoner` argument — without switching the active selection or running classification. The identity includes the factory id/class and class-file SHA-256, a digest and explicit list
of the reviewed runtime package scopes plus their class count, implementation version, configuration-class
SHA-256, complete configuration digest,
semantic configuration digest, configuration profile, buffering mode, and a stable profile key. Profile
selection requires one explicitly reviewed tuple of id, code digest/scopes/count, version, semantic
configuration, and effective buffering mode; matching independent allowlists, a name, or a version is
insufficient. The complete digest still records operational timeout/monitor changes, while
those changes do not falsely erase identical inference capabilities. Only the reviewed HermiT
`1.3.8.431`, OWLAPI structural reasoner `4.5.29`, and ELK `0.5.0` identities receive a `reviewed` profile;
all other versions or non-reviewed/uninspectable semantic configurations remain `unknown`.

*Read-only.* Available in both live Protégé and headless stdio (where HermiT, ELK, and Structural are bundled); headless execution additionally requires `filesystem:project:read` because the exact policy-governed configuration is loaded from the project.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `reasoner` | string | no | current selection | Optional reasoner id or display name (see `list_reasoners`). Inspects that installed/bundled reasoner without changing the active selection. |

**Returns**

- `identity`: exact non-secret reasoner and configuration identity.
  It also exposes timeout, progress-monitor class, fresh-entity policy, and individual-node policy
  separately from the digest. `timeout_ms: -1` is the OWLAPI/HermiT sentinel for no configured
  timeout; `-2` means an unrecognized configuration was deliberately not invoked or reflected.
- `reviewed_code_scopes`, `reviewed_code_class_count`, and `reviewed_code_digest` attest every class,
  including inner classes, in the reviewed reasoner, OWLAPI, and compatibility package scopes. Raw plugin
  and shaded CLI layouts are separate exact tuples. The pinned counts are below the 6,000-class cap
  (HermiT raw 2,635/modular replacement 2,722/shaded 3,118; structural 1,533; ELK modular
  4,848/official Protege bundle 4,871).
  Every HermiT tuple covers the inference-critical Apache Axiom XML/datatype implementation; both
  replacement layouts additionally cover their `net/automatalib/**` implementation.
  Multi-release entries and matching classes in mixed nested OSGi JARs are included as a candidate union,
  so changing either a base class, any versioned variant, or its active multi-release marker changes the
  pinned digest. Only entries in a
  container marked `Multi-Release: true` participate in JVM version selection, and the class-loader
  selected bytes must match the exact active candidate for the running JVM. Each effective
  class-loader resource must match one scanned class digest so split-package overrides fail closed.
  Protege Felix `bundle:` resources are resolved through the framework's trusted local-URL bridge and
  then subjected to the same regular-file, local-JAR, class-byte, and container-size checks; arbitrary
  URL handlers and remote protocols are never opened. `jar:file:` fields are parsed directly and read
  with `JarFile`, so a custom `jar:` handler is never invoked. File authorities and UNC paths are rejected
  before any filesystem probe. The
  scan allows at most 24 MiB of class bytes plus 24 MiB of effective-resource verification, 4 MiB per
  class, 64 MiB of nested-JAR bytes, a 128 MiB outer container, 150,000 entries, and five seconds. Any
  class, byte, entry, time, duplicate, override, or unsupported-location limit discards the entire scan
  as `unknown`; evidence is never truncated and accepted. Successful scans are cached only while every local
  code-source file retains its pinned file key, size, modification time, and bounded SHA-256 container digest.
  Pins are captured before and after the evidence scan and must be identical. OSGi URLs expose no portable
  immutable bundle-generation identity, so OSGi evidence is recomputed instead of cached. `unknown` is retried
  rather than cached forever, and a changed pin evicts the cached entry and fails closed.
- `configuration_digest` records the complete bounded configuration; `semantic_configuration_digest`
  is the exact reviewed inference-semantics key. `configuration_binary_digest` separately attests the
  selected configuration class. ELK worker-count and evictor-builder values are captured in the complete
  digest but excluded from the semantic projection; unsupported-feature and incremental-mode settings
  remain semantic. Both official ELK buffering recommendations are exact reviewed tuples. For
  `configuration_profile: unrecognized`, both configuration digests
  are class-bound failure markers rather than claims of complete object identity, and no reviewed profile
  can match them.
- `capability_digest`: binds the complete vocabulary, statuses, evidence, incompatibilities, and identity.
- `profile_status`, `exact_profile_match`: whether the complete identity has a reviewed profile.
- `owl_capabilities`, `rule_capabilities`, `swrl_atom_capabilities`: complete closed capability rows with
  `supported`, `unsupported`, `unknown`, or `untested` status and evidence.
- `swrl_builtin_capabilities`: every predicate in the closed side-effect-free SWRLB allowlist, with
  exact-profile support evidence. A predicate absent from this allowlist is always unsupported, even if
  it uses the standard `swrlb:` namespace.
- `known_incompatibilities`: bounded reviewed caveats.
- `absence_means_supported`: always `false`; omitted capability evidence never implies support.

The report does not claim that an installed reasoner can execute a particular ontology or rule. Use
`validate_rules` for the rules currently in the project and `run_reasoner` to classify.

---

## `get_unsatisfiable_classes`

Lists the unsatisfiable classes (those the reasoner has found equivalent to `owl:Nothing`), excluding `owl:Nothing` itself. Use it after `run_reasoner` to see which class definitions are contradictory. If the whole ontology is INCONSISTENT, use `explain_inconsistency` instead.

*Read-only.* Requires a reasoner that has produced results.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `classify_root_causes` | boolean | no | `false` | Partition unsatisfiable classes into `root_unsatisfiable` vs `derived_unsatisfiable` with causal `dependency_edges[]`, using justification-based dominance (Kalyanpur/Horridge definition) when a reasoner factory is available within budget, or an SCC-aware structural dependency graph (handling `SubClassOf`, `EquivalentClasses` cycles, nested intersections, `someValuesFrom`/`allValuesFrom`, GCIs, and sub-property `domain`/`range` inheritance) as fallback. |

**Returns**

- `count`: integer — number of unsatisfiable classes.
- `items`: array of entities, each `{iri, display, type}`, sorted by display name.
- `truncated`: integer — number omitted; present only if the list was capped (this tool passes no limit, so effectively absent).
- `coherent`: boolean — `true` when there are no unsatisfiable classes.
- `root_cause_analysis`: object — present when `classify_root_causes=true` and unsatisfiable classes exist: `{root_unsatisfiable, derived_unsatisfiable, dependency_edges, method, root_cycles?, fallback_reason?}`.

If no reasoner is selected, or it has not produced results yet, the tool returns an error object `{error}`. Over an **inconsistent** ontology it returns a pointed error directing to `explain_inconsistency` (an inconsistent ontology entails everything, and reasoners refuse such queries).

---

## `get_inferred_relations`

Reads an inferred relation for a class or individual from the reasoner: superclasses, subclasses, equivalent classes, the types of an individual, or the instances of a class. Reach for it to walk the inferred hierarchy after classification.

*Read-only.* Requires a reasoner that has produced results.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `entity` | string | yes | — | Class IRI/name (or individual for `types`). |
| `relation` | string | no | `superclasses` | One of `superclasses` \| `subclasses` \| `equivalent` \| `types` \| `instances`. Case-insensitive. Unknown values return an argument error. |
| `direct` | boolean | no | `true` | Direct relations only. |

**Returns**

- `count`: integer — number of entities in the result.
- `items`: array of entities, each `{iri, display, type}`, sorted by display name.
- `truncated`: integer — number omitted; present only if capped.
- `relation`: string — the (lower-cased) relation that was computed.
- `entity`: string — the entity reference that was queried (echoed as given).
- `direct`: boolean — whether the query was limited to direct relations.

If no reasoner is selected, or it has not produced results yet, the tool returns an error object `{error}`. Over an **inconsistent** ontology it returns a pointed error directing to `explain_inconsistency`.

**Example**

```json
{ "entity": "Dog", "relation": "superclasses", "direct": true }
```

---

## `execute_dl_query`

Runs a Protégé DL Query: given a Manchester-syntax class expression, returns the reasoner's equivalent classes, subclasses, superclasses, and instances. Reach for it to ask ad-hoc "which classes/individuals satisfy this expression?" questions without adding an axiom. Call `run_reasoner` first.

*Read-only.* Requires a reasoner that has produced results.

> **Complex-expression caveat.** For a **complex (anonymous)** class expression with `direct=false`, some reasoners — notably **ELK** — return an *incomplete* set of sub/superclasses, omitting the **direct** level (Protégé's own DL Query tab shows the same). When that combination is detected under ELK the response carries a `warning`. Set `complete=true` to reconstruct the exhaustive set (the reasoner's direct results unioned with each direct class's transitive descent, which every reasoner computes reliably for named classes), or re-run with `direct=true`, or classify with a DL reasoner such as HermiT.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `query` | string | yes | — | Manchester-syntax class expression, e.g. `"hasOwner some Person"` or `"Animal and (hasOwner some Person)"`. |
| `relation` | string | no | `all` | Limits the result to `equivalent` \| `subclasses` \| `superclasses` \| `instances` \| `all`. Case-insensitive. Unknown values return an argument error. |
| `direct` | boolean | no | `true` | Direct results only for sub/super/instances. |
| `complete` | boolean | no | `false` | For a complex (anonymous) expression with `direct=false`, reconstruct the exhaustive sub/superclass set (direct + named-class descent) instead of the raw reasoner call — working around reasoners (e.g. ELK) that under-report complex-expression queries. |
| `timeout_ms` | integer | no | `60000` | Max wait in ms for the query. |

**Returns**

- `query`: string — the query expression, echoed.
- `direct`: boolean — whether direct-only was requested.
- `equivalent`: entity list `{count, items:[{iri, display, type}...], truncated?}`; present when `relation` is `all` or `equivalent`.
- `superclasses`: entity list; present when `relation` is `all` or `superclasses`.
- `subclasses`: entity list; present when `relation` is `all` or `subclasses`.
- `instances`: entity list; present when `relation` is `all` or `instances`.
- `warning`: string — present when the ELK complex-expression / `direct=false` incompleteness is detected and `complete` was not set.
- `completed`: boolean, `note`: string — present when `complete=true` reconstructed the exhaustive set (which goes beyond a single raw reasoner call and beyond what Protégé's DL Query tab shows for that reasoner).

If no reasoner is selected, or it has not produced results yet, the tool returns an error object `{error}`. Over an **inconsistent** ontology it returns a pointed error directing to `explain_inconsistency` (an inconsistent ontology entails everything, and reasoners refuse such queries).

**Example**

```json
{ "query": "Animal and (hasOwner some Person)", "relation": "instances", "direct": false }
```

---

## `diagnose_missing_inference`

Run isolated what-if abduction and counter-model checks against the configured reasoner when an expected axiom is not entailed.

*Read-only (all probes run on isolated private ontology clones). Capability: `ontology:read`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `axiom_type` | string | yes | — | `subclass_of`, `equivalent_classes`, `class_assertion`, `object_property_assertion`, or `data_property_assertion`. |
| `sub`, `super`, `classes`, `class`, `individual`, `property`, `subject`, `object`, `value`, `datatype`, `lang` | — | conditional | — | Target axiom arguments matching `preview_change_set` / `get_explanations`. |
| `max_candidates` | integer | no | `6` | Maximum candidate repairs to test in isolated reasoners (1–15). |
| `timeout_ms` | integer | no | `60000` | Abduction budget in milliseconds. |

**Returns**

- `target_axiom`: string — Manchester rendering of the target axiom.
- `target_axiom_type`: string — OWL axiom type name.
- `entailed`: boolean — whether the baseline closure already entails the axiom.
- `baseline_consistent`: boolean — whether the baseline closure is consistent.
- `counter_model_exists`: boolean — whether a counter-model witness is satisfiable.
- `counter_model_witness`: object (present when `counter_model_exists=true`) — isolated counter-model witness `{witness_kind, failing_direction?, individual?, witness_condition, negated_target?, entailed_types[]}`.
- `static_diagnosis`: object — structural missing-entailment diagnostics (`diagnosed`, `lacks_equivalent_definition`, `owa_blockers`, `missing_conjuncts`, `property_gaps`, etc.).
- `abduction_candidates`: array — ranked candidate repairs (covering equivalent-class upgrades, missing conjuncts, existential filler subsumption, related individual typing, property domain/range/inverse/sub-property/symmetry/transitivity/chains, and ancestor/direct disjointness) `{kind, added_axioms, axiom_count, achieves_entailment, preserves_consistency, new_unsatisfiable_classes, additional_inferred_superclasses_count}`.
- `tested_candidates`: integer — count of evaluated candidates.
- `truncated`: boolean — whether candidate generation exceeded `max_candidates` or `timeout_ms`.
- `timed_out`: boolean — whether abduction reached its internal timeout budget and returned partial results.
- `review_required`: boolean.

---

## `get_explanations`

Explains WHY a structured axiom is entailed by returning one or more justifications — minimal sets of asserted axioms that together entail it. Minimal justifications are computed for the class/individual/property-assertion/domain-range axiom types listed below; for any other `axiom_type` (e.g. a property-hierarchy or property-characteristic entailment) it falls back to confirming entailment and returning asserted axioms that mention the same entities as structural context (not a minimal justification). To explain why a class `C` is unsatisfiable, use `axiom_type=class_assertion` with `class=C` and any individual, or `subclass_of` with `sub=C`, `super="owl:Nothing"`. The multi-justification search runs over a private copy of the active ontology's imports closure, so it never touches Protégé's undo stack or live model. Requires a reasoner (see `list_reasoners` / `set_reasoner`).

*Read-only.* Requires a selected reasoner.

Axiom types with minimal justifications: `subclass_of`, `equivalent_classes`, `disjoint_classes`, `class_assertion`, `object_property_assertion`, `data_property_assertion`, `negative_object_property_assertion`, `negative_data_property_assertion`, `same_individual`, `different_individuals`, `object_property_domain`, `object_property_range`, `data_property_domain`, `data_property_range`.

**Arguments**

The full axiom schema (see [Axiom types](axiom-types.html)), plus the explanation-search knobs below:

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `axiom_type` | string | yes | — | The axiom type to explain (plus the type-specific operands from the axiom schema). |
| `include_justifications` | boolean | no | `true` | When `false`, perform a fast entailment check (`{axiom, entailed}` + optional `missing_entailment_diagnosis`) without computing minimal justifications. |
| `max` | integer | no | `3` | Maximum number of justifications to compute (`0` = all). Used only for the justification path. |
| `timeout_ms` | integer | no | `60000` | Max wait in ms for the explanation search. |
| `include_derivation_steps` | boolean | no | `false` | Attach a dependency-ordered causal derivation chain (`derivation_steps[]`) with structured `role` tags, `premise_steps[]`, `inference_rule`, and `derived_conclusion` where OWL structural inference rules apply. |
| `include_repair_candidates` | boolean | no | `false` | Compute Reiter HS-Tree minimal hitting-set repair plans (top 10 minimum-cardinality plans across arbitrary justification counts, reporting `minimal_hitting_set` and `search_complete`) ranked with owned active-ontology axioms first and lowest `blast_radius` first. |
| `diagnose_missing` | boolean | no | `false` | When `entailed=false`, attach `missing_entailment_diagnosis`. |

**Returns**

For an explainable `axiom_type` (justification path):

- `axiom`: object `{axiom_type, rendering}` — the axiom being explained.
- `entailed`: boolean — `true` when at least one justification was found.
- `justification_count`: integer — number of justifications returned.
- `justifications`: array of rows, each `{size, axioms}` where `axioms` is an array of `{axiom_type, rendering}` sorted by rendering.
- `derivation_steps`: optional dependency-ordered causal chain (`{step, role, axiom_type, manchester, semi_formal?, premise_steps[], inference_rule?, derived_conclusion?}`) when `include_derivation_steps=true`.
- `repair_candidates`: optional ranked Reiter HS-Tree minimal hitting-set plans (`{axioms[], plan_size, justifications_covered, minimal_hitting_set, search_complete, owned_axioms_only, blast_radius}`) when `include_repair_candidates=true`.
- `missing_entailment_diagnosis`: optional structural missing-entailment diagnostics when `diagnose_missing=true` and `entailed=false`.

For any other `axiom_type` (structural-context fallback):

- `axiom`: object `{axiom_type, rendering}`.
- `entailed`: boolean — whether the reasoner entails the axiom.
- `justification_available`: boolean — always `false` on this path.
- `note`: string — explains that no minimal justification is available for this axiom type.
- `related_axioms`: axiom list `{count, items:[{axiom_type, rendering}...], truncated?}` — asserted logical axioms in the imports closure mentioning the same entities (a structural neighbourhood, not a minimal justification); present only when the axiom is entailed.

The justification path also returns `reasoner_configuration`: selected reasoner/factory/configuration class,
requested timeout/fresh-entity/individual-node policies, selected and actual buffering modes, and configuration comparison fields.
OWLAPI's explanation algorithm requires non-buffering while it removes/restores private axioms; when the
plugin recommends buffering this deliberate override appears as `buffering_caveat`. The exact plugin
configuration object is still passed. Timeout interrupts the explanation engine's hidden private reasoners;
no late result is accepted.

If no reasoner is selected, the tool returns an error object `{error}`. Over an **inconsistent** ontology it returns a pointed error directing to `explain_inconsistency` (an inconsistent ontology entails everything, and reasoners refuse such queries).

**Example**

```json
{ "axiom_type": "subclass_of", "sub": "Dog", "super": "Animal", "max": 3 }
```

Explaining an unsatisfiable class `C`:

```json
{ "axiom_type": "subclass_of", "sub": "C", "super": "owl:Nothing" }
```

---

## `explain_inconsistency`

Explains WHY the ontology is INCONSISTENT: finds a set of asserted logical axioms that together cause the contradiction. The result's `minimal` flag reports whether the set was fully minimized within the time budget (`true` means removing any one of them breaks *this* contradiction; `false` means still jointly inconsistent but reduced-not-minimal). The contraction search runs the selected reasoner over a **private copy** of the active ontology's imports closure, off the UI thread, so the live reasoner state, Protégé's undo stack, and the GUI stay untouched. If the ontology is consistent it says so. Use it after `run_reasoner` reports INCONSISTENT — the other explanation/query tools cannot run over an inconsistent ontology (they return a pointed error directing here).

*Read-only.* Requires a reasoner selected in Protégé. Time-bounded: on expiry the current still-inconsistent axiom set is returned with `minimal=false`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `timeout_ms` | integer | no | `60000` | Time budget in ms for the whole search. On expiry the current still-inconsistent axiom set is returned with `minimal=false`. |
| `include_derivation_steps` | boolean | no | `false` | Include dependency-ordered causal derivation steps (`premise_steps[]`, `inference_rule`, `derived_conclusion`) over the inconsistent axiom set. |
| `include_repair_candidates` | boolean | no | `false` | Include Reiter HS-Tree minimal hitting-set repair plans ranked by owned axioms and lowest `blast_radius`. |

**Returns**

When the ontology is inconsistent:

- `inconsistent`: boolean — `true`.
- `reasoner`: string — the reasoner used for the consistency checks.
- `minimal`: boolean — `true` when the set is genuinely minimal; `false` when the time budget expired first (the listed axioms are still jointly inconsistent but not necessarily all needed).
- `consistency_checks`: integer — how many consistency probes the search ran.
- `axiom_count`: integer — the true size of the jointly inconsistent set (can exceed the rendered `justification` when the budget expired before minimization).
- `justification`: axiom list `{count, items:[{axiom_type, rendering}...], truncated?}` — the jointly inconsistent asserted logical axioms, rendered up to a cap of 100.
- `note`: string — how to read the set. When minimal: removing any one axiom breaks THIS contradiction (others may remain — fix and re-run), and a reasoner that ignores axioms it does not support (e.g. ELK) minimizes only what it sees. On a timeout: re-run with a larger `timeout_ms`, or `extract_module` around the suspect terms and diagnose the smaller module.
- `reasoner_configuration`: the captured plugin configuration/buffering metadata used for every private probe.
- `diagnostics`: object — bounded root-cause summary categorizing conflicting axiom families (e.g. disjointness, functional property, datatype clash).
- `derivation_steps`: optional ordered derivation steps when `include_derivation_steps=true`.
- `repair_candidates`: optional ranked minimal repair candidates when `include_repair_candidates=true`.

When the ontology is consistent: `{inconsistent: false, reasoner, note}` — there is no inconsistency to explain.

If no reasoner is selected, the tool returns an error object `{error}`. If the selected reasoner cannot evaluate the ontology at all (e.g. HermiT rejecting a SWRL built-in atom), the tool returns an error naming the reasoner exception rather than misreporting the ontology as consistent — choose another reasoner via `set_reasoner` and re-run.

**Example**

```json
{ "timeout_ms": 120000 }
```

---

## `materialize_inferences`

Creates a read-only preview with one disposable reasoner over an isolated ontology snapshot. The request
must explicitly name one or more of the six closed categories, a destination, provenance text, and all four
limits. Every category requires `supported` evidence from the exact capability profile. `unsupported`,
`unknown`, and `untested` evidence fails before reasoner creation. An enumeration failure, timeout, or count
or byte overflow discards the complete category and publishes no artifact.

The six categories are `subclass_axioms`, `equivalent_class_axioms`, `class_assertions`,
`property_hierarchy_axioms`, `object_property_assertions`, and `data_property_assertions`. The request limits
cannot exceed project-policy materialization limits or the hard 50,000-axiom/64-MiB bounds.

The result reports requested, supported, produced, and empty categories; complete per-category counts;
asserted collisions; stable content and provenance digests; the complete model/import/mapping/policy/reasoner
identity; and a private artifact id, fingerprint, digest, and expiry. Generated axioms carry a stable
provenance IRI derived from source, closure, exact reasoner, category, and content identities. Preview never
changes the active ontology, selected reasoner, or project files. It does populate the owner-private,
bounded artifact store and may populate validated runtime-evidence caches. Artifacts expire after 30
minutes and are private to the owning live window or stdio session.

Only one private preview may compute or dispose its reasoner at a time per service. A timed-out or cancelled
preview keeps returning `materialization_busy` for later previews until both its worker and bounded disposal
finish; late results are fenced and never published. If the sole cleanup worker cannot accept disposal or
the reasoner never returns from disposal, the service remains fail-closed busy instead of accumulating
undisposed reasoners.

The live adapter accepts `new_ontology`, an explicitly policy-enabled `active_source` destination, and `project_file` (standalone round-trip-verified OWL file export). The headless adapter accepts only a project-confined `project_file`; it rejects every ontology project input as a file destination. Both headless preview and live `project_file` preview support the common 50,000-axiom ceiling. Live `new_ontology` and `active_source` previews require both axiom limits to be at most 500 so their single-broadcast axiom commit remains inside the versioned 100 ms model-thread stall budget (`active_source` is one Undo unit; `new_ontology` ontology creation is not on the Undo stack, so undoing removes only the materialized axioms and leaves the empty ontology loaded, which can be reused on retry or unloaded with `close_ontology`).

**Arguments**

- `categories`: non-empty unique array of the six closed category ids.
- `destination`: `{kind, identifier}`; `identifier` is an ontology IRI for live destinations and a
  project-relative path for `project_file`.
- `provenance`: `{generator, purpose}` bounded provenance text.
- `limits`: `{max_axioms_per_category, max_axioms_total, max_bytes, timeout_ms}`.
- `policy_path`: optional already-authorized live policy path; headless execution is fixed to its startup
  policy.

**Returns**

- `status`, `preview_only`, `complete`, `live_state_changed`: successful private-preview status.
- `requested_categories`, `supported_categories`, `produced_categories`, `skipped_categories`: complete
  category accounting.
- `categories`, `asserted_collision_count`: per-category counts, digests, provenance, and collisions.
- `input_identity`, `provenance`, `destination_plan`, `limits`: immutable commit preconditions.
- `artifact`: owner-local `{artifact_id, artifact_fingerprint, artifact_digest,
  materialization_digest, created_at, expires_at, axiom_count, canonical_bytes}`.

---

## `commit_materialization`

Commits an owner-local preview only after `confirm=true`, artifact digest verification, and a final recheck of
the complete source revision/closure, imports, mapping revision, project policy, exact reasoner configuration,
destination, authorization, and live write preferences. Writing `active_source` additionally requires
`allow_source=true` and policy `allow_source_write: true`.

`collision_mode` is `reject` by default. `merge` retains an existing logical axiom and adds the stable
provenance form; `replace` removes only different-provenance logical forms and preserves unrelated ontology
axioms and metadata. The live adapter applies all axiom changes in one `applyChanges` broadcast. An
`active_source` commit is one Undo unit; creating a new ontology uses Protégé's model-manager lifecycle and
reports `single_undo: false` because ontology creation itself is not an Undo-stack operation. The headless
adapter requires `overwrite=true` and `expected_target_digest` for an existing file, performs verified
Functional Syntax serialization, stages a private sibling, then acquires the authoritative project-local
lock for baseline recheck, backup, and publication. It preserves a verified backup
and installs without replacement rename semantics. The final state machine moves an existing target into an
owner-only private transaction directory, verifies the displaced inode, and publishes or restores only with
an atomic hard-link CREATE_NEW operation. A concurrently recreated target is never overwritten; the private
stage/displaced paths and observed target facts are retained in a
`materialization_guarded_replacement_incomplete` receipt. Providers without same-filesystem hard links fail
closed. Pathname hard-link use additionally requires a stable POSIX ancestor chain with no group/other write
permission. A sticky shared ancestor such as `/tmp` is accepted only above an already protected project
directory; direct shared-directory targets are rejected. It treats other processes/plugins under the same OS
account as trusted; providers without the required POSIX attributes fail closed for project-file commit. Staged content
must support a real file force, while directory-entry force is best effort where the platform exposes it.
The move-to-link interval briefly removes an existing public name. Recovery is mutation, so it runs only under
the same project lock at transaction begin or commit; opening a target never recovers it. Exact-owner `0700`
directories, UUID names, and matching manifests bound trusted evidence. One unambiguous pre-publication orphan
can be restored. Recovery writes its own uncertainty marker before linking and cleanup removes `displaced`
before state markers. Publication-uncertain, recovery-uncertain, or multiple/mixed candidate states retain
evidence and never restore an absent target automatically. Any recovery or cleanup side effect returns
`materialization_workspace_recovery_applied`, reports observed target facts, and requires the caller to retry.
The quota counts only trusted directories. Directory forcing is best effort, so the protocol does not claim
portable power-loss durability.

For `materialization_workspace_recovery_ambiguous`, stop every live and headless writer first. Preserve an
offline copy of the current target and every reported evidence directory. Compare their SHA-256 digests with
the preview, backup, and receipt digests; do not copy a `displaced` file over the target merely because it is
older. After choosing the authoritative target from project history or a verified backup, move the resolved
evidence directories out of the project root while writers remain stopped, then retry the operation. Keep the
offline copy until the retry and project QC both pass.

The canonical project root reserves the authenticated owner-only `.protege-mcp.lock` file (`0600`,
single-link inode carrying the immutable project-root identity) as the single cross-process coordinate.
The root itself must not be group/other writable. The lock file is deleted automatically on close while
still held so idle workspaces remain clean; unknown pre-existing content is preserved byte-for-byte and
refused. Only that authenticated root-level file is excluded from captured asset identities, while nested
same-named user files remain governed. Alternative user homes or adapter state directories therefore
cannot create independent locks for the same project; pathname/inode replacement fails recovery closed.
Recommitting in `reject` or `replace` mode is a `noop` only when every exact axiom/provenance pair already
exists and no alternate-provenance form remains. Explicit `merge` may also be a `noop` when all exact pairs
exist because alternate forms are intentionally retained.
Imported duplicates are not destination-document matches and may be materialized locally.

If backup publication succeeds but destination publication fails, headless execution returns
`materialization_backup_published` with separate `backup_location_current`, `backup_state_known`,
`backup_verified`, `target_state_known`, and optional `target_preserved`/`backup_sha256` evidence. It never
describes an unverified backup as recoverable. `outcome_known=true` means the reported partial side effect is
fully observed; otherwise the adapter adds `outcome_unknown` and requires a state check. A replacement that
applied but failed post-install verification similarly reports the intended target digest without claiming it
is the current digest.

Authorization requires `ontology:admin`, `ontology:curate`, and `filesystem:project:read` because the live
adapter must reauthorize and fingerprint project policy assets. Headless project-file commits additionally
require `filesystem:project:write`; all capabilities are rechecked at execution.

**Arguments**

- `artifact_id`, `artifact_fingerprint`: exact owner-local preview coordinates.
- `confirm`: must be `true`.
- `collision_mode`: `reject` (default), `merge`, or `replace`.
- `allow_source`: live-only additional confirmation for `active_source`.
- `overwrite`, `expected_target_digest`: CAS controls for an existing `project_file` (both live and headless).
- `policy_path`: optional already-authorized live policy path matching the preview.

**Returns**

- `status`, `committed`: `committed` or idempotent `noop` outcome.
- `artifact_id`, `artifact_fingerprint`, `artifact_digest`, `materialization_digest`, `destination`: committed
  artifact identity.
- `added_axioms`, `existing_axioms`, `asserted_collision_count`: destination accounting.
- `single_undo`: true only when the live axiom change was one observable Undo unit.
- `new_revision`: optional live model revision after a committed change.
- `target_digest`: headless verified destination-file digest.

---

## `list_rules`

Lists every SWRL rule and SQWRL query (`swrl:Imp` axiom) in the active ontology as structured body/head atoms plus first-class SWRLTab metadata (`name`, `comment`, `enabled`, `is_sqwrl_query`), raw rule annotations, and a text rendering. Rules are returned in a deterministic order sorted by their rendered string, and variable arguments are emitted as `?<absolute IRI>` so a listed rule round-trips through `add_rule` or `update_rule` unchanged (no namespace hint needed). Reach for this to survey the rules present, grab a stable `index` for `update_rule`/`remove_rule`, filter SWRL vs. SQWRL rules via `kind`, or capture a rule's structured form for replay. Set `include_imports=true` to also pull in rules from the imports closure.

*Read-only.* Can widen to the imports closure via `include_imports`.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_imports` | boolean | no | `false` | Include rules from imported ontologies too. |
| `kind` | string | no | `all` | Filter by rule kind: `all` (default), `swrl` (non-SQWRL rules only), or `sqwrl` (SQWRL queries only). |

**Returns**

- `count`: integer — number of rules returned.
- `rules`: array of rule objects, each `{index, body, head, variables, name?, comment?, enabled, is_sqwrl_query, annotations?, rendering}`, where:
  - `index`: integer — 0-based position in the rendering-sorted order (usable as `update_rule`/`remove_rule`'s `index` when called without `include_imports`).
  - `body` / `head`: arrays of atom objects. Each atom is `{type, ...}`: `class` (`predicate`, `predicate_iri`, `arg1`), `object_property` (`predicate`, `predicate_iri`, `arg1`, `arg2`), `data_property` (`predicate`, `predicate_iri`, `arg1`, `arg2` or `value`+`lang`/`datatype`), `data_range` (`predicate`, `arg1` or `value`+`lang`/`datatype`), `same_as`/`different_from` (`arg1`, `arg2`), and `builtin` (`builtin`, `args` — each a `?variable`, entity/plain-literal string, or `{value, datatype|lang}` object).
  - `variables`: array of strings — the rule's variable IRIs.
  - `name`: string (optional) — rule name from `rdfs:label`.
  - `comment`: string (optional) — rule comment from `rdfs:comment`.
  - `enabled`: boolean — SWRLTab's `swrla:isRuleEnabled` state (defaults to `true` when absent).
  - `is_sqwrl_query`: boolean — `true` when the rule uses `sqwrl:` built-ins.
  - `annotations`: array of annotation objects — present only when the rule has rule-level annotations.
  - `rendering`: string — the axiom's text rendering under the active renderer.

**Example**

```json
{ "include_imports": true, "kind": "swrl" }
```

Trimmed result:

```json
{
  "count": 1,
  "rules": [
    {
      "index": 0,
      "name": "AdultRule",
      "enabled": true,
      "is_sqwrl_query": false,
      "body": [
        { "type": "class", "predicate": "Person", "predicate_iri": "http://ex/Person", "arg1": "?http://ex#x" }
      ],
      "head": [
        { "type": "class", "predicate": "Adult", "predicate_iri": "http://ex/Adult", "arg1": "?http://ex#x" }
      ],
      "variables": ["http://ex#x"],
      "rendering": "Person(?x) -> Adult(?x)"
    }
  ]
}
```

---

## `add_rule`

Adds a SWRL rule or SQWRL query (`swrl:Imp`) to the active ontology from either SWRL text syntax (`rule`, e.g. `Person(?x) ^ hasAge(?x, ?a) ^ swrlb:greaterThanOrEqual(?a, 18) -> Adult(?x)`) or structured `body` and `head` atoms (`class`, `object_property`, `data_property`, `data_range`, `same_as`, `different_from`, `builtin`). Supports all eight SWRLAPI built-in libraries (`swrlb:`, `temporal:`, `sqwrl:`, `swrlm:`, `swrlx:`, `tbox:`, `abox:`, `rbox:`) without shadowing declared ontology properties, built-in entity arguments, SQWRL collection ring syntax (`°`, auto-delegated to SWRLAPI's official `SWRLParser` when installed), default prefixes (`:local`), registered CURIEs, full IRIs, and unambiguous single-quoted `rdfs:label` / `skos:prefLabel` fallback across the imports closure (e.g. `'material entity'(?x)` for opaque-ID ontologies such as OBO/BFO/EMMO).

Supports first-class SWRLTab metadata (`name` → `rdfs:label`, `comment` → `rdfs:comment`, `enabled` → `swrla:isRuleEnabled`) and **`dry_run=true`** for zero-mutation preflight validation (syntax, strict entity resolution, static DL-safety and variable checks, and—when SWRLTab is installed—isolated Drools built-in/arity verification plus pure inferred axiom delta preview). SWRL rules can also be staged atomically inside `preview_change_set` / `apply_changes` using `axiom_type: "swrl_rule"` (see [Axiom types](axiom-types.html)).

*Mutating (undoable) when `dry_run=false`; read-only when `dry_run=true`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `rule` | string | no | — | SWRL rule in text syntax (alternative to structured `body`/`head`). |
| `body` | array of atom objects | no | — | Body atoms (the rule's premise; may be empty). |
| `head` | array of atom objects | no | — | Head atoms (the rule's conclusion; required unless `rule` is given). |
| `variable_namespace` | string | no | `urn:swrl:var#` | Namespace for `?name` variables. `?<absolute IRI>` ignores this. |
| `name` | string | no | — | Convenience rule name stored as `rdfs:label`. |
| `comment` | string | no | — | Convenience rule comment stored as `rdfs:comment`. |
| `enabled` | boolean | no | — | Convenience SWRLTab `swrla:isRuleEnabled` flag (`true`/`false`). |
| `annotations` | array of annotation objects | no | — | Optional rule-level annotations (`rdfs:label`, `dcterms:description`, …). |
| `strict` | boolean | no | `false` | Fail instead of minting new entities for unrecognized IRIs or ambiguous names. |
| `dry_run` | boolean | no | `false` | Validate and preview inference delta without mutating the active ontology. |
| `execute_preview` | boolean | no | `true` | When `dry_run=true` and SWRLTab is installed, run isolated Drools preview. |
| `include_imports` | boolean | no | `true` | Include imported ontologies during `dry_run` execution preview. |
| `limit` | integer | no | `50` | Maximum preview axioms to return when `dry_run=true`. |
| `timeout_ms` | integer | no | `120000` | Execution timeout in milliseconds for `dry_run` preview. |
| `use_swrlapi_parser` | boolean | no | `false` | Parse `rule` text through SWRLTab's official `SWRLParser` (auto-enabled when `rule` contains SQWRL collection operator `°`). |
| `owl2rl_mode` / `owl2rl_tables` / `owl2rl_rules` | string / array | no | `default` | Control SWRLAPI's `OWL2RLEngine` (`default` \| `all` \| `none` \| `tables` \| `rules`) during `dry_run` preview. |
| `external_builtins_dir` | string | no | — | Optional local directory of custom external SWRL built-in JAR libraries. |

**Returns**

- `added`: boolean — `true` if newly added (`false` when already present or `dry_run=true`).
- `already_present`: boolean — `true` if the axiom was already in the ontology.
- `rule`: object — `{body, head, variables, name?, comment?, enabled, is_sqwrl_query, annotations?, rendering}`.
- `new_entities`: array (optional) — newly minted entities when `strict=false`.
- `dry_run`: boolean — present (`true`) when called with `dry_run=true`.
- `validation`: object — present when `dry_run=true` (static DL-safety, variable safety, and reasoner compatibility report).
- `execution_preview`: object — present when `dry_run=true` and `execute_preview=true` (isolated SWRLTab engine validation status and pure `draft_delta_count`/`draft_new_axioms`).

---

## `update_rule`

Atomically updates an existing SWRL rule's atoms (`rule` or `body`/`head`) and/or metadata (`name`, `comment`, `enabled`, `annotations`) in a single undoable transaction. Omit `rule` and `body`/`head` to update metadata only (e.g. toggling `enabled=false` or renaming a rule). Pass `dry_run=true` to validate and preview the isolated inference diff without modifying the ontology.

*Mutating (undoable) when `dry_run=false`; read-only when `dry_run=true`. Capability: `ontology:curate`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `index` | integer | no | — | 0-based index from `list_rules` (without `include_imports`). |
| `label` | string | no | — | Target rule `rdfs:label` to match (intersected with `index` when both given). |
| `match_rule` | string | no | — | Exact existing SWRL rule text syntax identifying the rule to update. |
| `rule` | string | no | — | Replacement SWRL rule text syntax (omit to preserve existing atoms). |
| `body` / `head` | array | no | — | Replacement structured atoms (alternative to `rule`). |
| `variable_namespace` | string | no | `urn:swrl:var#` | Namespace for `?name` variables when replacing atoms. |
| `name` / `comment` / `enabled` | string / boolean | no | — | Convenience metadata overrides (`rdfs:label`, `rdfs:comment`, `swrla:isRuleEnabled`). |
| `annotations` | array | no | — | Replace all annotations on the rule (omit to preserve existing annotations). |
| `strict` | boolean | no | `false` | Reject unrecognized IRIs or ambiguous names instead of minting new entities. |
| `dry_run` | boolean | no | `false` | Validate and preview inference diff without mutating the ontology. |
| `execute_preview` | boolean | no | `true` | Run isolated SWRLTab execution preview when `dry_run=true`. |
| `include_imports` | boolean | no | `true` | Include imported ontologies during `dry_run` preview. |
| `limit` | integer | no | `50` | Maximum preview axioms returned when `dry_run=true`. |
| `timeout_ms` | integer | no | `120000` | Execution timeout in milliseconds for `dry_run` preview. |
| `use_swrlapi_parser` | boolean | no | `false` | Parse replacement `rule` text through SWRLTab's official `SWRLParser` (auto-enabled on SQWRL `°`). |
| `owl2rl_mode` / `owl2rl_tables` / `owl2rl_rules` | string / array | no | `default` | Control SWRLAPI's `OWL2RLEngine` (`default` \| `all` \| `none` \| `tables` \| `rules`) during `dry_run` preview. |
| `external_builtins_dir` | string | no | — | Optional local directory of custom external SWRL built-in JAR libraries. |

**Returns**

- `dry_run`, `updated`, `unchanged`, `previous_rule`, `rule`, optional `new_entities`, optional `validation`, optional `execution_preview`, and `message`.

---

## `remove_rule`

Removes a SWRL rule from the active ontology. Identify the target by `index` (into the same rendering-sorted order `list_rules` returns, called without `include_imports`), by `label` (its `rdfs:label`), by both (treated as an intersection — the indexed rule is removed only if it carries that `label`), by SWRL text syntax (`rule`), or by passing the same structured `body`/`head`/`annotations` you would give `add_rule` to remove that exact rule. Returns an error when no identifier is given, when the exact rule is absent, when `index` is out of range, when `index` and `label` disagree, when `label` matches no rule, or when `label` alone matches multiple rules without `all=true`.

*Mutating (undoable)* — applies through `OWLModelManager`, so it joins the shared undo stack and obeys the read-only / confirm-each-write gates. Acts on the active ontology only.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `rule` | string | no | — | Exact SWRL rule text syntax identifying the rule to remove. |
| `body` | array of atom objects | no | — | Body atoms of the exact rule to remove (with `head`). |
| `head` | array of atom objects | no | — | Head atoms of the exact rule to remove (with `body`). |
| `variable_namespace` | string | no | `urn:swrl:var#` | Namespace for `?name` variables. `?<absolute IRI>` ignores this. |
| `annotations` | array of annotation objects | no | — | Rule-level annotations, matched as part of the exact rule. |
| `index` | integer | no | — | 0-based index into the active ontology's rules in the same rendering-sorted order `list_rules` returns (call `list_rules` without `include_imports`). |
| `label` | string | no | — | Match rule(s) whose `rdfs:label` equals this; when paired with `index`, verifies the indexed rule has this label. |
| `all` | boolean | no | `false` | Opt-in to remove all rules matching `label` when more than one rule carries that label. |

**Returns**

Exact-match path (when `head` is supplied):

- `removed`: integer — number of rules removed (`1` on success).
- `rule`: object — the removed rule as structured JSON.

Index/label path:

- `removed`: integer — number of rules removed.
- `rules`: array of the removed rules as structured JSON objects.

Returns an error object when no identifier is given, when the exact rule is not present, when `index` is out of range, or when no rule has the requested `label`.

**Example**

```json
{ "index": 0 }
```

Or by exact structure:

```json
{
  "body": [ { "type": "class", "predicate": "Person", "arg1": "?x" } ],
  "head": [ { "type": "class", "predicate": "Adult", "arg1": "?x" } ]
}
```

---

## `validate_rules`

Validates the current SWRL rules against the exact selected reasoner profile without executing any rule or
creating a reasoner. It parses every body/head atom, argument, variable, and built-in in an accepted,
preflight-bounded corpus before producing a bounded page. Unknown built-ins, including
filesystem/network/plugin-defined operations, are always `unsupported`. The report deliberately separates
the necessary body-variable binding check from DL-safety: OWLAPI rules do not identify a non-DL predicate
partition, so `dl_safety_status` is exact reasoner-profile engine evidence, not a syntactic proof that a
rule is formally DL-safe.

*Read-only.* Also available through headless stdio, where `filesystem:project:read` is additionally required for
the captured policy and ontology files. The live default includes the imports closure.

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_imports` | boolean | no | `true` | Validate the active ontology's imports closure; false limits capture to the active ontology. |
| `offset` | integer | no | `0` | Zero-based deterministic rule offset, at most 2,000. |
| `limit` | integer | no | `10` | Rule reports to return, from 1 through 10. |
| `snapshot_fingerprint` | SHA-256 string | required when `offset > 0` | none | Fingerprint returned by the first page; later pages fail if the selected source set, full ontology/version IDs, rule corpus, or capability evidence changed. |

**Returns**

- `executed_rules`: always `false`; `parsed_every_atom`: always `true`.
- `compatible`: true only when every rule and required exact-profile capability is supported and every
  variable passes the separate non-built-in body binding check.
- `coverage_complete`: false if any required capability remains `unknown` or `untested`, even when another
  unsupported atom already determines the rule verdict.
- `snapshot_fingerprint`, `fingerprint_stability`, and warnings bind pagination and disclose when anonymous
  identifiers make the token session-only.
- exact rule totals by support state plus `offset`, `returned`, and optional `next_offset`.
- `incompatible_rule_summaries` identifies every incompatible rule in the accepted corpus, including
  rules outside the current ten-row detail page.
- each rule's digest, complete source count plus truncation, support state, engine DL-safety evidence,
  body-variable safety, complete atom/finding counts, bounded samples, and truncation flags.

Capture fails before returning a partial report above 128 source ontologies, 4,096 characters in any
ontology/version identifier, 2,000 rule occurrences or
unique rules, 512 combined body/head atoms in one rule, 256 rule annotations, 20,000 total atoms,
100,000 total arguments, 262,144 characters/4,096 nodes/128 levels in one canonical object,
2,000,000 canonical UTF-8 bytes, or 10 seconds. Rule occurrence count is checked before rule axioms are
copied and checked again afterward. In the live adapter both checks and the copy share one uninterrupted
model-thread hop; headless operates on its already isolated workspace snapshot. The live model-thread hop
walks direct imports under the 128-source cap instead of first materializing an unbounded closure, then
captures the selected plugin recipe, bounded source identities, and immutable
OWLAPI rule axioms; runtime-code/configuration identity, canonicalization, and parsing run afterward, and
the resulting corpus is a detached DTO with no OWLAPI fields. A page contains at most 10 rules, 32 atom samples per rule, and 8
argument/variable samples per atom so headless output remains inside its 8 MiB transport ceiling.

Budget failures use `rule_validation_budget_exceeded`; a missing continuation token uses
`rule_validation_snapshot_required`; a changed token uses retryable `rule_validation_snapshot_changed`.

HermiT `1.3.8.431` supports the reviewed DL-safe rule atom subset but not SWRL built-ins. OWLAPI structural
and ELK `0.5.0` do not execute SWRL. An unknown reasoner remains unknown only for a predicate on the closed
pure SWRLB allowlist; every other predicate fails closed as unsupported.

Dependency or plugin updates deliberately change the attested tuple to `unknown`. Restoring `reviewed`
requires rerunning the real reasoner fixtures and packaged smoke, reviewing every changed runtime scope and
configuration class, then updating the pinned digest/count/version tuple together; a version-only bump is
never sufficient.

---

## `run_swrl_rules`

Executes SWRL rules (including `swrlb:` and extended SWRLAPI built-ins) through an installed rule-engine plugin bridge (such as Protégé's `swrltab-plugin` / Drools) over an isolated ontology snapshot. On live Protégé startup, the bridge asynchronously warms up SWRLAPI/Drools on a low-priority daemon thread, and repeated preview or preview-then-apply runs on unchanged ontology snapshots reuse a revision-keyed execution cache. Defaults to read-only preview (`apply=false`), mirroring SWRLTab's `OWL+SWRL->Drools` + `Run Drools` workflow without modifying the active ontology; pass `draft_rules` to trial-run candidate SWRL rules and inspect the pure inference delta without adding them, or set `apply=true` (without `draft_rules`) to commit newly inferred axioms through Protégé's undoable write path. When `swrltab-plugin` is not installed, returns `bridge_available: false` along with Protégé's configured `plugin_registry_url`, `plugins_directory`, and `user_plugins_directory`.

*Preview is read-only (`ontology:read`); `apply=true` is mutating/undoable and additionally requires `ontology:curate` and the write gates.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_imports` | boolean | no | `true` | Include imported ontologies in the isolated execution snapshot. |
| `apply` | boolean | no | `false` | When `false`, preview inferred axioms only; when `true`, commit newly inferred axioms into the active ontology. |
| `limit` | integer | no | `200` | Maximum inferred axioms to return (`1`–`1000`). |
| `timeout_ms` | integer | no | `120000` | Execution timeout in milliseconds (`100`–`300000`). |
| `draft_rules` | array of strings | no | — | Candidate SWRL rule texts to trial-run on the isolated snapshot without mutating the ontology (`apply=true` is rejected when `draft_rules` is supplied). |
| `strict` | boolean | no | `false` | When evaluating `draft_rules`, reject unrecognized IRIs or ambiguous names. |
| `owl2rl_mode` | string | no | `default` | Control SWRLAPI's `OWL2RLEngine`: `default`, `all`, `none` (pure SWRL inferences only), `tables`, or `rules`. |
| `owl2rl_tables` | array of strings | no | — | Tables to enable when `owl2rl_mode="tables"` (`RuleTable4`..`RuleTable9` or `Table4`..`Table9`). |
| `owl2rl_rules` | array of strings | no | — | Rule names to enable when `owl2rl_mode="rules"` (e.g. `EQ_SYM`, `PRP_TRP`, `CAX_SCO`). |
| `external_builtins_dir` | string | no | — | Local directory containing custom external SWRL built-in JAR libraries (`loadExternalSWRLBuiltInLibraries`). |

**Returns**

- `bridge_available`, `bridge`, `executed`, `preview_only`, `applied`, `applied_count`, `rule_count`, `imported_rule_count`, `total_inferred_count`, `new_inferred_count`, `already_asserted_count`, `injected_axiom_count`, `injected_axioms`, `owl2rl_enabled_rule_count`, `owl2rl_total_rule_count`, `returned_count`, `truncated`, `inferred_axioms`, optional `draft_rule_count`/`draft_delta_count`/`draft_new_axioms`, `elapsed_ms`, `message`.

---

## `list_swrl_builtins`

Lists SWRL and SQWRL built-in predicates registered in the installed rule-engine plugin bridge (`SWRLBuiltInLibraryManager`), including standard `swrlb:`, `temporal:`, `sqwrl:`, `swrlm:`, `swrlx:`, `tbox:`, `abox:`, `rbox:` libraries and any external built-in libraries loaded by SWRLTab. When SWRLTab is not installed, returns `bridge_available: false` with Protégé plugin registry/directory metadata and the standard built-in prefix map.

*Read-only. Capability: `ontology:read`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `prefix` | string | no | — | Filter by built-in library prefix (e.g. `swrlb`, `temporal`, `sqwrl`, `swrlm`, `swrlx`, `tbox`, `abox`, `rbox`). |
| `query` | string | no | — | Case-insensitive substring filter matched against prefixed names and IRIs. |
| `limit` | integer | no | `200` | Maximum built-in entries to return (`1`–`1000`). |
| `timeout_ms` | integer | no | `30000` | Lookup timeout in milliseconds (`100`–`300000`). |
| `external_builtins_dir` | string | no | — | Local directory of custom external SWRL built-in JAR libraries to load before listing. |
| `include_owl2rl` | boolean | no | `false` | Also return SWRLAPI's `OWL2RLEngine` tables (`RuleTable4`..`RuleTable9`) and per-rule support/enabled status under `owl2rl`. |

**Returns**

- `bridge_available`, `bridge`, `total_count`, `filtered_count`, `returned_count`, `truncated`, `prefix_counts`, `standard_prefixes`, `built_ins` (`[{prefixed_name, iri, prefix}]`), optional `owl2rl`, `elapsed_ms`, `message`.

---

## `run_sqwrl_query`

Executes a named or ad-hoc SQWRL query through an installed SQWRL-capable plugin bridge (such as Protégé's `swrltab-plugin` / Drools) over an isolated ontology snapshot, returning structured typed columns and rows.

*Read-only. Capability: `ontology:read`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `query` | string | no | — | Ad-hoc SQWRL query text (e.g. `Person(?p) ^ hasAge(?p, ?a) -> sqwrl:select(?p, ?a)`). Omit to run an existing named query in the ontology. |
| `query_name` | string | no | — | Existing SQWRL query name or label assigned to an ad-hoc `query`. |
| `include_imports` | boolean | no | `true` | Include imported ontologies in the isolated query snapshot. |
| `limit` | integer | no | `100` | Maximum result rows to return (`1`–`1000`). |
| `timeout_ms` | integer | no | `120000` | Execution timeout in milliseconds (`100`–`300000`). |
| `list_queries` | boolean | no | `false` | When `true`, list all stored SQWRL queries in `available_queries` instead of executing one. |
| `owl2rl_mode` / `owl2rl_tables` / `owl2rl_rules` | string / array | no | `default` | Optional `OWL2RLEngine` control for the isolated SQWRL snapshot. |
| `external_builtins_dir` | string | no | — | Optional local directory of custom external SWRL built-in JAR libraries. |

**Returns**

- `bridge_available`: boolean — whether the SWRLTab plugin bridge is installed and usable.
- `bridge`: object — `{bridge_id, status, bundle_symbolic_name, bundle_version, bundle_state, target_plugin, plugin_registry_url, plugins_directory, user_plugins_directory, engine_name, api_calls, detail}`.
- `executed`: boolean — whether the SQWRL query executed.
- `query_name`: string or null — effective query name.
- `columns`: array of strings — result column names.
- `row_count`: integer — total rows produced by the query.
- `returned_rows`: integer — rows included in `rows`.
- `truncated`: boolean — whether `rows` was truncated by `limit`.
- `rows`: array of `{cells: [{column, kind, value, iri?, datatype?, lang?}]}`.
- `available_queries`: array (optional) — present when `list_queries=true`, listing stored SQWRL queries `{name, active, comment, has_collections}`.
- `elapsed_ms`: integer — query execution duration in milliseconds.
- `message`: string — summary message.
