# Protégé MCP Post-0.8.4 Roadmap

> Status: roadmap for post-0.8.4 tracks (`0.8.5` CI harness, external presets, zero-new-tool CQ/scoping parity, high-throughput grounding/alignment scaling, modeling assistance, logical annotation synthesis, expanded quality diagnostics, and accessible reasoning debugging (`§6B`); `0.9.0+` new-tool tracks: `M6B`, `M9`, LinkML interoperability, dedicated scoping/suite/coverage tools, cross-framework bridge modules, formal FOL/abduction tools, and Protégé GUI/visualization bridges); `M8C` shipped in 0.8.2, `0.8.3` shipped in 0.8.3, and the `0.8.4` tracks shipped in 0.8.4.
> Shipped behavior belongs in [`CHANGELOG.md`](CHANGELOG.md), the user manual, and [`DESIGN.md`](DESIGN.md).

## 1. Shared product constraints

All future work must preserve these boundaries:

- OWL is the source of logical meaning. SHACL, SPARQL, competency questions, and project policy add
  closed-world or governance requirements; none silently replaces another.
- A write is resolved and checked against an isolated snapshot, then committed only after the live
  workspace revision, policy digest, authorization, and confirmation are rechecked.
- Release-critical inputs and evidence are explicit and reproducible. A required check that cannot run is
  an error, not a pass or an unexplained skip.
- Shared semantics live in `core`; delivery adapters own their environment-specific transaction behavior.
- The desktop product remains loopback-first and single-user by default. Remote multi-user hosting needs a
  separate deployment profile and threat model.
- Credentials are referenced by identifier and stored outside policy, ontology documents, manifests, logs,
  audit exports, and MCP results.
- Large results are bounded, pageable, or artifact-backed. Cancellation never permits a stale result to
  mutate the workspace or become current evidence.

## 2. M6B — Governed term lifecycle

Use the released external-term and mapping contracts to add a policy-defined term lifecycle:

```text
proposed -> reviewed -> approved -> released -> deprecated
                    \-> rejected
```

Provisional tools:

- `get_term_lifecycle`
- `transition_term_status`
- `list_terms_by_status`
- `validate_lifecycle`
- `plan_deprecation_migration`

Every transition records the principal, reason, issue reference, timestamp, prior/new status, and
workspace revision. Illegal transitions fail before mutation. Deprecation planning reports ontology
references, mappings, CQ/SHACL/SPARQL occurrences, and replacement completeness. Policy-mapped maturity
annotations (such as `iof-av:maturity` for IOF/BFO projects) keep pipeline-minted classes
(`mint_local_with_mapping` / batch mint-and-map) at `provisional` by default until an explicit SME
transition promotes them to `released`. Once `M6B` is
implemented, `export_grounding_signals` can also tag or filter signals by governed maturity
(`provisional` silver vs. `released` gold training signals), and `plan_deprecation_migration` can emit
structured invalidation notices for signals referencing deprecated or replaced terms.

Required completion conditions:

- An illegal lifecycle transition changes nothing.
- Project QC detects invalid transitions and deprecated terms that violate replacement or terminal-state
  policy.
- Lifecycle state, policy changes, authorization, audit, migration behavior, and user documentation have
  stable public contracts and compatibility coverage.

## 3. M9 — External platform interoperability

M9 turns the documented manual exchange boundary in
[`docs/commercial-platforms.md`](docs/commercial-platforms.md) into a governed delivery surface. It does
not make Protégé MCP a triple-store server, reproduce a vendor authoring UI, or claim distributed
transactions with another MCP server.

### 3.1 Adapter contracts

Place vendor-neutral contracts outside the ontology-engineering core:

- `TargetCapabilities`: serialization, repository/graph addressing, transaction and optimistic-lock support,
  request limits, import behavior, reasoning/SHACL modes, staging/promotion, read-back, and replace/delete
  semantics.
- `PublishPlan`: immutable release-manifest digest, target identity, base remote revision, operation mode,
  bounded change summary, warnings, and required capabilities.
- `PublishReceipt`: product/profile/API version, target coordinates, principal/request ids, before/after
  remote revision, uploaded digest, read-back verification, and rollback or staging references.
- `TargetProfile`: supported operations and semantic caveats for an exact detected product/API version.
  Unknown versions fail closed for writes.

Provisional tools, subject to a contract ADR:

- `inspect_target`
- `plan_publish`
- `publish_release`
- `verify_publish`
- `pull_snapshot`

Configuration stores endpoint aliases, target coordinates, profile, and secret references. Inspect, plan,
pull, publish, replace, and administration need separate capabilities; the local-admin compatibility profile
does not automatically gain remote-write access.

### 3.2 Governed publication

The first workflow publishes a verified release artifact rather than issuing arbitrary remote triple edits:

1. Run the local release gate and produce a verified artifact plus manifest (including any opt-in
   `0.8.5` SSSOM, grounding-signal, and `reindex-delta.json` hand-off digests).
2. Discover exact target capabilities and version without mutation.
3. Capture the strongest honest remote concurrency token.
4. Produce a bounded plan that exposes replacement, inference inclusion, and serialization loss.
5. Recheck local digests, authorization, confirmation, target-platform approval evidence where applicable,
   endpoint policy, and remote drift.
6. Upload to staging when supported, read back the asserted snapshot, and compare it semantically.
7. Promote only with a documented target atomic operation; otherwise leave staging for manual promotion.
8. Audit the redacted plan, receipt, and verification result.

A successful HTTP response is transport success, not semantic verification. A target without optimistic
concurrency or atomic promotion is initially create-only or staging-only; never emulate atomic replacement
with delete-then-add.

`pull_snapshot` remains read-only. Applying a remote snapshot to the live Protégé workspace still requires
local grounding, change-set preview, project QC, an exact expected revision, and explicit commit.

### 3.3 Delivery order

1. Repeatable verified file/bundle exchange and read-back fixtures.
2. A vendor-neutral RDF repository profile with create/stage/read-back behavior.
3. Named, versioned product profiles validated in licensed test environments.
4. Native target-platform approval, promote, and rollback integration only where an official maintainable
   API exists.
5. Within the `Externals` sub-tab of the `MCP` Preferences panel (alongside the Terminology Registries section),
   provide a dedicated "Publishing Repositories" (or Remote Knowledge Graphs) section for configuring target
   platforms (GraphDB, Stardog, TopBraid EDG, generic RDF repositories), endpoint URLs, repository/graph
   coordinates, authentication secrets, and test connection probes directly in the GUI.

Product ordering is not an endorsement. Edition, API stability, licensing, and access to an isolated test
environment are go/no-go inputs.

### 3.4 Completion conditions

- Contract tests prove that no adapter can mutate before plan, authorization/confirmation, local digest
  recheck, and remote-drift recheck succeed.
- Each supported profile publishes and reads back a checked-in fixture; every asserted loss is zero or a
  reviewed machine-readable limitation.
- Reasoning and SHACL parity name both exact configurations and remain separate from asserted graph identity.
- Credentials are absent from policy, artifacts, receipts, logs, exceptions, and MCP results, including
  redirect and vendor-error paths.
- Remote drift cannot yield a falsely successful replacement.
- Documentation never claims atomicity, shared authorization, or shared audit with a separate platform MCP
  server.

## 4. Lightweight LinkML ↔ OWL/SSSOM interoperability (deferred)

Support projects that author data models in LinkML YAML alongside OWL ontologies and SSSOM mappings without introducing a mandatory Python/LinkML runtime dependency into the Protégé JVM plugin or attempting lossy OWL-to-LinkML round-trip editing:

- **Read-only JVM LinkML schema inspection**: Parse LinkML YAML schemas with the existing bounded YAML stack to extract `prefixes`, `class_uri`, `slot_uri`, enum `permissible_values.meaning`, and `*_mappings` (`exact_mappings`, `close_mappings`, `broad_mappings`, `narrow_mappings`, `related_mappings`).
- **LinkML ↔ OWL cross-validation**: Verify that URI and `meaning` references in project LinkML schemas resolve to existing, non-deprecated entities in the active OWL ontology and report structured findings.
- **LinkML ↔ SSSOM candidate hand-off**: Extract LinkML schema `*_mappings` into the isolated SSSOM candidate store (`stage_mapping_candidates`) for governed triage, and optionally validate SSSOM custom extension columns against LinkML-compiled JSON Schema artifacts referenced from `project.yaml`.
- **Optional external CLI bridge (opt-in only)**: Where a project explicitly enables local CLI execution in `project.yaml`, allow invoking `linkml-validate` or `gen-owl` out-of-process while keeping the core plugin self-contained on the JVM.

## 5. CI validation harness, multi-format output, parallel suites, and external policy presets (`0.8.5` target)

Grounded in [ADR 0013](docs/adr/0.8.5-test-suites-ci-multi-output-and-external-policy-presets.md), extend the `0.8.4` pipeline integration (`ADR 0012`) to support IOF-scale validation harnesses and extensible domain hygiene presets without breaking existing policies or violating section 1 boundaries:

- **Multi-suite `competency_questions.suites[]` + positive ABox-overlay `validation.test_suites`**:
  - Keep single-object `validation.competency_questions` backward-compatible while adding an optional `suites[]` form for active-closure CQs split by `tier` (`release` | `provisional`) or `domain` (sharing a single HermiT classification).
  - Add a dedicated `test_suites` stage (`validation.test_suites.suites[]`, symmetric to `conflict_suites`) where each suite overlays project-confined ABox fixtures (`data_paths[]`) onto the active TBox closure inside an isolated `OWLOntologyManager` and runs HermiT + SHACL + CQs with `tier`, `graph_mode`, `entailment_cache`, `--obfuscate`, and `domain` rollup summaries.
- **Single-run multi-format CLI output & reusable CI workflow parity**:
  - Add `--output-json`, `--output-junit`, `--output-sarif`, and `--output-markdown` to `protege-mcp-cli validate` so one snapshot/reasoning pass emits all requested report formats atomically.
  - Upgrade `.github/workflows/ontology-ci.yml` (and `ontology-annotate.yml`) to execute a single `validate` pass (eliminating 3× duplicate HermiT runs) and expose `graph_mode`, `obfuscate`, `diff_mode`, and `parallel` inputs.
  - *(Explicit non-goal: cross-repository private ABox mounting and multi-module PR overlay in the generic reusable workflow remain out of scope.)*
- **Suite scaling & deterministic parallel execution**:
  - Raise `suites[]` schema bounds (`conflict_suites`, `test_suites`, `competency_questions.suites`) from `64` to `256`.
  - Add bounded parallel suite execution (`--parallel N`, default `1`, capped at `min(processors, 16)`) with isolated per-worker OWLAPI/reasoner state, atomic `entailment_cache` writes, and declaration-ordered deterministic reports.
- **Data-driven, externally loadable policy presets (`PolicyPresetRegistry`)**:
  - Replace hardcoded `general` / `obo` logic in `ProjectPolicyTemplate` with a schema-validated declarative YAML preset registry (`policy-preset-v1.schema.json`).
  - Ship built-in `general.yaml`, `obo.yaml`, and `iof.yaml` presets in `core` (with `iof.yaml` including starter conditional IOF annotation governance invariants: requiring `iof-av:firstOrderLogicDefinition` + `iof-av:semiFormalNaturalLanguageDefinition` on non-primitive defined classes, `iof-av:isPrimitive: true` + `iof-av:primitiveRationale` + `*Axiom` annotations on primitive classes, consistent `rdfs:label` language tags, and definition-property consistency), and dynamically discover external presets from `~/.protege-mcp/policy-presets/*.yaml` and `<project_root>/.protege-mcp/policy-presets/*.yaml` without Java code changes.
  - Drive both `write_project_policy_template(profile=...)` and the Protégé Desktop Project Policy Editor starter selector dynamically from `PolicyPresetRegistry`.
- **Zero-new-tool Scoping & CQ authoring parity (`add_competency_question`, `list_competency_questions`, `run_competency_questions`, headless `stdio`)**:
  - Keep the live MCP tool count unchanged (zero new MCP tools in `0.8.5`); extend existing `add_competency_question` with backward-compatible optional parameters `tier` (`release` | `provisional`, default `release`), `graph_mode` (`auto` | `asserted` | `entailed` | `both`), `suite` (targeting a declared `competency_questions.suites[]` entry), `status` (`active` | `draft`), and structured `expected` (`exactRows` object input in addition to compact strings).
  - Support **draft (unbound) Scoping CQs** (`status: "draft"` or `type: "Scoping"` with `query` omitted) so requirements can be captured (`text`, `source_doc`, `stakeholder`, `related_entities`, `tags`) before TBox classes exist, and later promoted in place by ID once `query` is authored; `run_competency_questions` reports draft CQs explicitly as `status: "draft"` (`provisional` warn/info; `release` fail).
  - Extend `list_competency_questions` and `run_competency_questions` with optional filters (`tags[]`, `tier`, `type`, `suite`/`domain`) and an optional `check_coverage=true` flag on `list_competency_questions` that resolves `related_entities` against the active ontology closure to surface `missing_entities` scoping gaps.
  - Update the existing `author_competency_question` workflow prompt to guide draft-first scoping, gap reporting, and binding with `tier`/`graph_mode`/`exactRows`.
  - Expose the existing live CQ CRUD tools (`list_competency_questions`, `add_competency_question`, `remove_competency_question`) on headless `protege-mcp-cli serve --transport stdio` (expanding headless parity from 45 to 48 tools without introducing any new MCP tool names).

Required completion conditions:

- Existing v1/v2/v3 policies omitting `test_suites` or `competency_questions.suites[]` keep byte-identical normalization and `policy_digest`.
- `protege-mcp-cli validate` with `--output-json` / `--output-junit` / `--output-sarif` executes reasoning once and produces identical verdicts and digests across formats; `--parallel N` produces byte-identical reports to `--parallel 1`.
- Adding a valid external `.yaml` preset file under `~/.protege-mcp/policy-presets/` or `.protege-mcp/policy-presets/` makes it immediately selectable in `write_project_policy_template` and the Project Policy Editor without recompiling; invalid preset files fail closed without affecting other presets.
- Existing `add_competency_question`, `list_competency_questions`, and `run_competency_questions` calls without the new optional parameters retain 100% backward-compatible behavior and report schemas; existing `robot-sparql-dir`, `sidecar-manifest`, and `cq:competencyQuestion` artifacts load unchanged, and the live MCP tool surface adds zero new tools.

## 6. High-throughput grounding, triage scaling, and closed-loop alignment (`0.8.5` target)

Grounded in [ADR 0014](docs/adr/0.8.5-high-throughput-grounding-and-alignment-scaling.md), extend the `0.8.4` grounding and SSSOM triage foundation (`ADR 0011`, `ADR 0012`) to support large-scale document-interpretation and cross-standard alignment pipelines (e.g., CoA grounding and multi-thousand-term standard-to-IOF alignment) without expanding the MCP tool surface unnecessarily or moving ML/OCR/matching engines into `core`:

- **In-place batch extensions on existing grounding & context tools (zero new MCP tools)**:
  - Extend `search_entities` with an optional bounded `queries[]` array (mutually exclusive with single `query`) returning deterministic per-query grounding envelopes (`best_match`, `would_mint`, `reuse_candidate`, `collisions`, bounded `items`) under a shared response budget, plus optional `include_definitions=true` (secondary recall over definitions, examples, and explanatory notes without weakening lexical `would_mint` grounding) and optional `domain`/`range` filters for property reuse lookup.
  - Extend `get_entity_context` with an optional bounded `entities[]` array (mutually exclusive with single `entity`) returning per-entity GraphRAG cards (`include_siblings`, `depth <= 2`, `include_inferred`) under shared `max_nodes`/`max_edges` caps, also integrating the optional `include_logical_renderings` and `include_visual_metadata` projections (`§6B`).
  - Cover external embedding/GraphRAG corpus synchronization first through existing tools (`list_classes` + batched `get_entity_context` / `sparql_query`) rather than adding a dedicated MCP corpus-export tool; defer a read-only `protege-mcp-cli` corpus-export subcommand unless measured large-ontology sync throughput requires it.
- **Large-scale SSSOM triage pagination, filtering, inline context, and structured SME rejection (`preview_mapping_triage`, `commit_mapping_triage`, `triage_mappings`)**:
  - Add revision-bound `cursor` pagination across `recommended_accept`, `conflict_groups`, `deferred`, and `blocked_invalid` so alignments exceeding the per-page conflict cap (e.g., 7,600+ source terms) can be adjudicated without truncation.
  - Add deterministic filters (`min_confidence`, `max_confidence`, `subject_prefix`, `object_prefix`, `predicate_id`, `only_conflicts`) to focus SME review on genuine conflicts and targeted slices.
  - Add an optional `include_entity_context=true` (default `false`, bounded) flag on `preview_mapping_triage` to inline compact candidate-endpoint summaries (`label`, `definition`, `direct_parents`, `sibling_count`, `deprecated`) directly onto `conflict_groups` and their `ask_user_choice_prompt` payloads so SMEs can disambiguate cross-domain homonyms without extra round-trips.
  - Extend `commit_mapping_triage` with an optional `reject_reasons` map (`mapping_id -> {code, note?}`, allowlisted codes: `homonym_cross_domain` | `wrong_bfo_category` | `too_broad` | `too_narrow` | `needs_mint` | `deprecated_target` | `other`) that flows redacted into `GroundingSignalRecord.rejection_reason` for hard-negative retraining.
  - Update the existing `triage_mappings` workflow prompt to guide the 3-way SME adjudication decision (`accept` | `reject` with structured reason | `mint_and_map` via staged unmapped-term proposal).
- **Two-tier ontological & disjointness conflict detection in triage**:
  - **Default ON (lightweight structural tier)**: check entity-type compatibility and asserted ancestor `owl:disjointWith` / `owl:AllDisjointClasses` conflicts (e.g., BFO upper-level category mismatches such as `Quality` vs. `InformationContentEntity`) with zero reasoner overhead, surfacing violations deterministically in `conflict_groups` / `blocked_invalid`.
  - **Opt-in (`semantic_check="reasoner"`, default off)**: evaluate candidate mappings as hypothetical axioms in an isolated `OWLOntologyManager` with the configured reasoner (HermiT) to detect logical unsatisfiability or inconsistency before promotion.
- **Batch mint-and-map staging for unmapped terms**:
  - Support staging unmapped term proposals (`source_label` / `source_id`, `suggested_parent_iri`, `proposed_definition`, `provenance`) alongside SSSOM triage, previewing ontology additions via `preview_change_set` / deterministic templates, and committing local class minting + canonical SSSOM mapping + grounding signals under revision CAS and recoverable saga semantics (extending the `mint_local_with_mapping` contract).
- **Richer closed-loop training signals, incremental export, and reconciliation (`export_grounding_signals`, `protege-mcp-cli export-grounding-signals`)**:
  - Extend `GroundingSignalRecord` (backward-compatible optional fields, omitted when absent) and `GroundingSignalRedactor` to carry contrastive and TBox learning context (`source_mention`, `rejected_candidate_iris`, `confidence_before_review`, `subject_label`, `object_label`, `minted_definition`, `chosen_parent_labels`, plus redacted allowlisted metadata keys `domain`, `sheet_section`, `source_standard`, `rejection_reason`), and populate `minted_label` and `chosen_parents` on `accept_reuse_proposal(mint_local_with_mapping)`.
  - Add optional filtering and incremental watermark parameters (`signal_types[]`, monotonic sequence/`since_sequence`, `since_export_digest`) while keeping default full exports byte-identical.
  - Prevent Undo and post-edit drift from poisoning retraining datasets by emitting compensating signals on `move_class`, `deprecate_entity`, `delete_entity`, and `remove_mapping` (`parent_reassigned`, `term_deprecated`, `signal_retracted`) and supporting opt-in `reconcile_active=true` on `export_grounding_signals` to annotate `still_active` against the live ontology and canonical SSSOM store.
- **Opt-in release-bundle SSSOM, grounding-signal, and reindex-delta hand-off (`run_release_gate`, `prepare_release`, `protege-mcp-cli release` — zero new MCP tools)**:
  - Add opt-in policy flags (`release.include_mappings`, `release.include_grounding_signals`, `release.emit_reindex_delta`, all default `false` so existing release manifests and bundles remain byte-identical) to package the canonical SSSOM snapshot (`sssom_revision`), redacted `grounding-signals.jsonl` (`export_digest`), and a deterministic `reindex-delta.json` (added/modified/deprecated class IRIs, preferred labels, definitions, and parent IRIs vs. the release baseline) into `release-manifest.json` and RO-Crate metadata for single-bundle downstream embedding/GraphRAG synchronization.
- **Template authoring & industrial registry presets (zero new MCP tools)**:
  - Extend `RobotTemplateParser` / `TemplateCompiler` to support deterministic axiom-level provenance annotations (`>A`, `>AT`, `>AL`, `>AI` — enabling CoA/standard clause provenance directly on generated axioms) and property directives (`DOMAIN`, `RANGE`, `CHARACTERISTIC`) while preserving fail-closed diagnostics for unsupported directives.
  - Add editable `IndustryPortal` and `MatPortal` endpoint presets alongside BioPortal/AgroPortal for the existing `ontoportal` external-terminology profile in **Preferences ▸ MCP ▸ Externals** (no new provider profile or MCP tools).

Required completion conditions:

- Single-item calls to `search_entities` and `get_entity_context` remain 100% backward-compatible; passing both single and batch parameters fails closed.
- `preview_mapping_triage` cursor pagination is bound to `(mapping_revision, candidate_revision)` and never drops or duplicates conflict groups across pages.
- Default structural disjointness checks add no reasoner dependency and preserve deterministic offline behavior; opt-in reasoner checks execute strictly on isolated snapshots without mutating the live workspace.
- Batch mint-and-map enforces the same revision-CAS, confirmation, rollback/receipt recovery, and redaction guarantees as `accept_reuse_proposal(mint_local_with_mapping)` and `commit_mapping_triage`.
- Contrastive, TBox-context, incremental, and reconciled signal fields pass `GroundingSignalRedactor` fail-closed checks so private ABox payloads and secrets never enter exported JSONL; default `export_grounding_signals` calls without new filters remain backward-compatible.
- Release workflows with the new opt-in `release.include_*` / `release.emit_reindex_delta` flags unset produce byte-identical manifests and bundles; when enabled, `reindex-delta.json` and bundled SSSOM/signal digests are deterministic and verified by `run_release_gate`.
- `preview_mapping_triage(include_entity_context=false)` and `commit_mapping_triage` without `reject_reasons` retain 100% backward-compatible responses; unknown `reject_reasons` codes fail closed before mutation.
- ROBOT templates using `>A`/`>AT`/`>AL`/`>AI`, `DOMAIN`, `RANGE`, and `CHARACTERISTIC` compile deterministically, preview through isolated change-set gates, and revert in a single Protégé Undo step.

## 6B. Modeling assistance, logical annotation synthesis, quality diagnostics, and accessible reasoning debugging (`0.8.5` target — zero new MCP tools)

Extend existing exploration, impact, validation, and reasoning tools in place (zero new MCP tools) to address ontology engineering bottlenecks in annotation authoring, reuse/pattern guidance, quality auditing, non-specialist reasoning debugging, cross-framework import checks, and visual-ready graph exports:

- **Deterministic OWL → IOF semi-formal / FOL annotation synthesis (`get_entity_context`, `get_axioms_for_entity`, `author_definition_qc`)**:
  - Add optional `include_logical_renderings=true` (default `false`) on `get_entity_context` and `get_axioms_for_entity` to deterministically translate a class's OWL 2 DL `EquivalentClasses` / `SubClassOf` expressions into draft IOF-style FOL (`∧, ∨, ¬, ∃, ∀, →, ↔` using preferred labels/IRIs), draft semi-formal natural language, and `is_primitive` classification (`false` when defined via `EquivalentClasses`, `true` otherwise) so assistants avoid hallucination when populating `iof-av:*` annotations.
  - Enhance the existing `author_definition_qc` workflow prompt (zero new tools/prompts required) to guide batch IOF annotation authoring (using batched `get_entity_context(entities=[...], include_logical_renderings=true)` + `preview_change_set` / ROBOT templates) and enforce IOF non-primitive vs. primitive rules.
- **Modeling assistance, local pattern discovery, and pre-commit inferred/mapping/module impact (`summarize_ontology`, `analyze_change_impact`, `model_domain`)**:
  - Add optional `include_patterns=true` (default `false`) on `summarize_ontology` to extract bounded recurring local modeling patterns (e.g., frequent `(Parent, Property, Filler)` restriction templates, twin-class pairs such as `Algorithm` ↔ `EncodedAlgorithm` via `prescribedBy`, and sibling restriction coverage matrices).
  - Extend `analyze_change_impact` in place:
    - Wire `external_mappings` (replacing the current `{available: false}` placeholder) to scan the project's canonical SSSOM store (`mappings.path`) for mappings referencing `directly_affected` IRIs.
    - Add optional `include_inferred=true` (default `false`) for `change_set_id` inputs to execute the isolated `inferred-diff-v1` engine against the cached change set vs. the active baseline, surfacing proven pre-commit logical impact (new/lost subsumptions, equivalences, newly unsatisfiable classes, consistency transitions).
    - Add optional project-confined `dependent_modules[]` (or policy-declared `modules[]` scan) so `analyze_change_impact` reports referencing axioms and potential breakage across downstream workspace modules.
  - Update the existing `model_domain` prompt to check reusability and established patterns first (`search_entities(include_definitions=true)` + `summarize_ontology(include_patterns=true)`), present modeling alternatives via `ask_user_choice`, and verify pre-commit impact via `analyze_change_impact(include_inferred=true)`.
- **Expanded modeling-quality diagnostics & NL↔OWL discrepancy auditing (`validate_ontology`, `audit_ontology`, `audit_axioms_aba`)**:
  - Add opt-in structural/modeling-smell check IDs to `validate_ontology` (callable explicitly via `checks[]` or `include_quality_smells=true`, default `false` so existing default check counts remain 100% backward-compatible):
    - `redundant_subclass_axiom` (asserted `C SubClassOf P` already syntactically entailed by `C EquivalentTo (P and ...)`, plus optional reasoner-entailed redundant asserted superclasses when `with_reasoner=true`),
    - `inconsistent_annotation_property` (alternate definition properties such as `dcterms:description` used alongside a dominant/policy definition property such as `iof-av:naturalLanguageDefinition`),
    - `inconsistent_language_tags` (mixed presence/absence or mismatched BCP-47 tags on `rdfs:label` / definition annotations),
    - `sibling_pattern_asymmetry` (outlier sibling classes omitting restriction or equivalence patterns shared by a majority of siblings under the same parent),
    - `missing_sibling_disjointness` (partially disjoint sibling groups or unpartitioned sibling clusters),
    - `top_property_attachment` (owned properties declared directly under `owl:topObjectProperty`/`owl:topDataProperty` in upper-ontology projects where sibling properties attach beneath BFO/IOF/RO relations),
    - `near_duplicate_concepts` (bounded lexical/token-overlap/edit-distance detector across owned labels, synonyms, and definitions for typos and overlapping concept candidates),
    - `unformalized_definition_mention` (deterministic shortlist flagging classes whose natural-language definition mentions existing ontology class/property labels while the class carries zero property restrictions).
  - Upgrade the existing `audit_ontology` and `audit_axioms_aba` prompts to pair these checks with `get_entity_context(entities=[...], include_logical_renderings=true)` for structured natural-language-definition vs. formal-axiom discrepancy reviews.
- **Accessible reasoning & debugging diagnostics (`get_unsatisfiable_classes`, `explain_entailment`, `get_explanations`, `explain_inconsistency`, `find_and_fix_unsatisfiable`)**:
  - Add optional `classify_root_causes=true` (default `false`) on `get_unsatisfiable_classes` to partition unsatisfiable classes into `root_unsatisfiable` vs. `derived_unsatisfiable` casualties.
  - Add optional `diagnose_missing=true` (default `false`) on `explain_entailment` (and `get_explanations`) when `entailed=false` to emit bounded structural non-entailment diagnostics: target lacking `EquivalentClasses` (necessary-only `SubClassOf`), Open-World Assumption (OWA) blockers (`ObjectAllValuesFrom`, `ObjectComplementOf`, `ObjectMaxCardinality`), unfulfilled existential conjuncts (`missing_conjuncts[]`), and missing inverse/sub-property links or domain/range mismatches.
  - Add optional `include_derivation_steps=true` and `include_repair_candidates=true` (both default `false`) on `get_explanations` and `explain_inconsistency` to emit ordered, label-resolved derivation skeletons (grouping axioms by logical role: subclass chain, domain/range inference, existential propagation, disjointness clash) and bounded minimal hitting-set repair candidates ranked by blast radius and ownership (preferring owned axioms over imported axioms).
  - Update the existing `find_and_fix_unsatisfiable` prompt to leverage root-cause partitioning, derivation steps, and ranked repair candidates to explain contradictions in plain domain language.
- **Cross-framework import hazard checks & visual-ready graph metadata (`inspect_imports`, `get_entity_context`)**:
  - Add optional `check_framework_conflicts=true` (default `false`) on `inspect_imports` to surface cross-framework import hazards (e.g., mixed BFO 2.0 vs. BFO 2020 IRI schemes, overlapping upper-ontology namespaces, and foreign re-axiomatization across imported namespaces).
  - Add optional `include_visual_metadata=true` (default `false`) on `get_entity_context` to annotate `nodes[]` (upper-level category/branch tag, label, primitive/defined status, deprecation) and `edges[]` (`asserted` | `inferred` | `disjoint` | `restriction`) so external or collaborative visualizers can render color-coded diagrams directly without extra round-trips.

Required completion conditions:

- All existing tool calls omitting the new optional flags retain 100% backward-compatible response shapes and default `validate_ontology` check sets; live MCP tool count stays unchanged (zero new MCP tools).
- Deterministic OWL-to-FOL / semi-formal projections, quality smells, non-entailment diagnostics, root-cause partitioning, and hitting-set rankings are bounded, deterministic, offline-capable, and never mutate the live workspace or live reasoner state.
- `analyze_change_impact(include_inferred=true)` runs strictly on an isolated snapshot, respects timeout budgets, and fails closed on reasoner errors rather than reporting zero impact.

## 7. Dedicated Scoping, Authoring, Triage UI, and Coverage Tools (`0.9.0` target — new MCP tools & SME UI)

Any capability requiring **new MCP tools** or dedicated Protégé Desktop adjudication UI beyond the `0.8.5` zero-new-tool boundary is deferred to `0.9.0` alongside `M6B` (§2) and `M9` (§3), preserving full backward compatibility with all `0.8.x` policies, CQ stores, and tool contracts:

- **Dedicated positive/negative suite & ABox fixture authoring tools**:
  - Provisional tools: `add_test_suite`, `add_conflict_suite`, `scaffold_abox_fixture`.
  - Provide guided, project-confined creation of sample positive/negative ABox fixtures (e.g., CoA lot instances) paired with atomic `project.yaml` suite registration (`validation.test_suites` / `validation.conflict_suites`) and immediate dry-run verification against HermiT and SHACL.
- **Ontology-wide requirements & coverage auditing tool**:
  - Provisional tool: `analyze_cq_coverage`.
  - Compute a bounded traceability matrix across the full TBox signature (classes, properties, and key restrictions) versus CQs, SHACL shapes, and `test_suites`/`conflict_suites`, surfacing untested newly minted classes, unimplemented `draft` CQs, and orphaned `related_entities`.
- **Guided multi-class design-pattern authoring**:
  - Provisional tool: `instantiate_design_pattern` (backed by project/built-in OTTR/ROBOT pattern libraries, including extracting and registering project-local ODP libraries from recurring ontology patterns).
  - Author recurring BFO/IOF multi-class patterns (e.g., `Quality` + `MeasuredValueExpression` + `Requirement` + `Role` with required `iof-av` annotations for CoA analytes) in one schema-validated step, previewed as a `KIND_TEMPLATE` change set through isolated reasoner/SHACL gates and committed as a single Undo transaction.
- **Protégé Desktop Batch Mapping Triage View (SME review UI)**:
  - Add a dedicated Swing table view in Protégé Desktop backed by the core `preview_mapping_triage`, `commit_mapping_triage`, and batch mint-and-map services so domain experts can adjudicate hundreds of alignment conflicts (e.g., Allotrope/QIF/MTConnect → IOF) without 1-by-1 chat prompts: filterable by conflict group/confidence/prefix, side-by-side source provenance vs. target OWL definition/parents/siblings, and bulk `Accept` / `Reject (with reason)` / `Defer` / `Mint & Map` actions under dual-revision CAS.
- **CQ & suite lifecycle integration with `M6B` (§2)**:
  - Align CQ/suite maturity (`draft -> provisional -> release -> deprecated`) with `M6B` term lifecycle transitions so `plan_deprecation_migration` automatically surfaces impacted CQs, SHACL shapes, and `test_suites`/`conflict_suites`.
- **Private ABox & remote triplestore CQ verification with `M9` (§3)**:
  - Couple `pull_snapshot` and `verify_publish` with governed `test_suites` verification so projects can validate CQs against private ABox repositories or published remote knowledge graphs (GraphDB, Stardog, TopBraid EDG) without relaxing local confinement.
- **Cross-framework complex alignment & bridge-module authoring**:
  - Provisional tools: `preview_bridge_module`, `compile_bridge_module`, `simulate_framework_merge`.
  - Compile both 1:1 SSSOM mappings and complex pattern-to-pattern alignments (e.g., Allotrope `qudt:QuantityValue` ↔ IOF `MeasuredValueExpression` + `Quality`) into standalone bridge OWL modules without violating `import_layering`, simulate importing two frameworks together in an isolated sandbox before mutating the workspace, and integrate with external alignment pipelines (e.g., Will Sobel's tooling via SSSOM / headless `stdio`).
- **Formal FOL alignment, full abduction, and detailed proof-tree tools**:
  - Provisional tools: `validate_fol_alignment`, `diagnose_missing_inference`.
  - Parse and verify round-trip equivalence between OWL axioms and IOF FOL / Common Logic annotations (including BFO temporal-argument checks), and compute isolated counter-models, what-if axiom-completion repairs, and detailed inference proof trees.
- **Protégé GUI navigation sync & interactive visual-component bridge**:
  - Provisional live-only tool: `focus_entity_in_ui` + standardized visualization view contracts.
  - Select/highlight discussed entities and justification axioms directly inside Protégé Desktop, and expose stable JSON graph contracts for pattern exploration, asserted-vs-inferred diff, justification trees, and 3-column cross-framework alignment views (enabling integration with collaborative visual components).
- **Change-set parity for high-level refactoring macros**:
  - Extend `move_class`, `deprecate_entity`, `rename_entity`, and `delete_entity` to emit previewable, revision-checked `ChangeSet` entries that flow through `analyze_change_impact` and `commit_change_set`.

Required completion conditions:

- All `0.8.x` CQ stores (`robot-sparql-dir`, `sidecar-manifest`, `ontology-annotations`), `project.yaml` v1/v2/v3 schemas, and existing CQ/QC tools remain 100% backward-compatible.
- Every new `0.9.0` tool declares least-privilege OAuth capabilities, enforces project-root confinement, and passes the compatibility snapshot harness.

## 8. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. Governed-lifecycle state representation, transition authority, and audit/provenance model (`M6B`).
2. Minimum remote concurrency primitive for a writable target profile (`M9`).
3. Mapping of ontology/release identity to repository, named graph, and vendor project coordinates (`M9`).
4. Whether the first reverse-flow slice stops at immutable `pull_snapshot` or includes governed local apply (`M9`).
5. Target-platform approval evidence and promote/rollback integration, limited to official maintainable APIs (`M9`).
6. Lightweight LinkML ↔ OWL/SSSOM interoperability ADR: read-only LinkML YAML inspection scope, OWL cross-validation findings, SSSOM extension JSON Schema binding, and opt-in external CLI bridge boundaries (`§4`).
7. *(Drafted in [ADR 0013](docs/adr/0.8.5-test-suites-ci-multi-output-and-external-policy-presets.md) / `0.8.5` target)* Positive ABox-overlay `test_suites` vs. active-closure `competency_questions.suites[]` semantics, single-run multi-format CLI/CI output, deterministic `--parallel N` suite execution, external YAML `PolicyPresetRegistry` schema and precedence, and zero-new-tool CQ/scoping authoring parity (`§5`).
8. *(Drafted in [ADR 0014](docs/adr/0.8.5-high-throughput-grounding-and-alignment-scaling.md) / `0.8.5` target)* High-throughput grounding & alignment scaling ADR: in-place batch bounds for `search_entities`/`get_entity_context`, `preview_mapping_triage` cursor/filter/`include_entity_context` contract, `commit_mapping_triage` structured `reject_reasons`, two-tier structural vs. opt-in reasoner disjointness checks, batch mint-and-map saga semantics, contrastive/incremental/reconciled `grounding_signals` redaction rules, opt-in release-bundle SSSOM/signal/`reindex-delta.json` hand-off, ROBOT `>A`/`DOMAIN`/`RANGE`/`CHARACTERISTIC` directives, and `IndustryPortal`/`MatPortal` OntoPortal presets (`§6`).
9. *(Drafted in [ADR 0015](docs/adr/0.8.5-modeling-assistance-quality-and-debugging.md) / `0.8.5` target)* Deterministic OWL-to-FOL/semi-formal rendering bounds, `summarize_ontology(include_patterns=true)` pattern extraction, `analyze_change_impact` SSSOM/inferred/dependent-module extensions, `validate_ontology` opt-in quality-smell checks, non-entailment diagnostics, root-cause/hitting-set debugging projections, `inspect_imports(check_framework_conflicts=true)`, and `get_entity_context(include_visual_metadata=true)` (`§6B`).
10. Dedicated `0.9.0` scoping, suite/fixture/pattern authoring, Batch Mapping Triage UI, full TBox coverage auditing, cross-framework bridge modules, formal FOL/abduction tools, Protégé GUI/visualization bridges, and refactoring change-set parity ADR (`add_test_suite`, `add_conflict_suite`, `scaffold_abox_fixture`, `analyze_cq_coverage`, `instantiate_design_pattern`, `preview_bridge_module`, `compile_bridge_module`, `simulate_framework_merge`, `validate_fol_alignment`, `diagnose_missing_inference`, `focus_entity_in_ui`, Swing Batch Mapping Triage View) and its integration contracts with `M6B` and `M9` (`§7`).

## 9. Testing and definition of done

- Unit and property tests cover state machines, canonical fingerprints, authorization, redaction, bounds,
  ordering, and fail-closed aggregation.
- Cross-component tests use the same fixtures through shared core contracts and every applicable provider or
  delivery adapter.
- Template conformance tests cover deterministic compilation, source-located diagnostics, semantic axiom
  equality, expansion bounds, preview/commit drift, and failure-atomic Undo behavior.
- Filesystem and network tests cover guarded publication, symlinks, redirects, DNS/address changes,
  timeouts, retries, checksum mismatch, oversized bodies, secret-bearing errors, and remote drift.
- Public tool, prompt, policy, and result changes pass the compatibility snapshot harness.
- The ordinary `mvn clean verify` path remains offline-capable.
- Every regression fix demonstrates pre-fix-red or an equivalent targeted mutant.
- Public contracts, policy/schema changes, failure semantics, and migration behavior are documented.
- Mutations are revision-safe, failure-atomic, and protected against cancellation or revocation races.
- Results and artifacts are deterministic where promised and bounded everywhere.
- User documentation, architecture documentation, and changelog are updated in the same change.
- `mvn clean verify`, version consistency, performance gates, and applicable live integration checks pass.
