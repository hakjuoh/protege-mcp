# Protégé MCP Post-0.8.6 Roadmap

> Status: roadmap for post-0.8.6 tracks (`0.9.0+` new-tool tracks: `M6B`, `M9`, LinkML interoperability, dedicated scoping/suite/coverage tools, cross-framework bridge modules, formal FOL/abduction tools, bulk remediation & Protégé Refactor parity, and Protégé GUI/visualization bridges); `M8C` shipped in 0.8.2, `0.8.3` shipped in 0.8.3, `0.8.4` shipped in 0.8.4, `M6B` remains post-0.8.6, `0.8.5` (ADRs 0013–0015) shipped in 0.8.5, and `0.8.6` (ADR 0016) shipped in 0.8.6.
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

## 5. Dedicated Scoping, Authoring, Triage UI, and Coverage Tools (`0.9.0` target — new MCP tools & SME UI)

Any capability requiring **new MCP tools** or dedicated Protégé Desktop adjudication UI beyond the `0.8.6` zero-new-tool boundary is deferred to `0.9.0` alongside `M6B` (§2) and `M9` (§3), preserving full backward compatibility with all `0.8.x` policies, CQ stores, and tool contracts (`0.8.6` provides the hardened ontology-agnostic core, logical renderings, quality smells, minimal hitting-set debugging, framework-conflict classifier, and refactoring change-set parity that `0.9.0` builds on):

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
- **Multi-module editing, bulk annotation remediation, and Protégé Refactor menu parity**:
  - Address the three remaining practical QC-remediation constraints beyond single-axiom/single-module edits:
    1. Multi-module refactoring scope across loaded imports (extending `rename_entity`, `delete_entity`, and `apply_changes` beyond the active ontology, plus updating `owl:imports` references across loaded modules on `set_ontology_id`).
    2. Deterministic bulk annotation normalization (batch whitespace cleanup, language-tag standardization, and annotation property migration without 1-by-1 `remove_axiom` + `add_axiom` LLM assembly).
    3. Dedicated `deprecated_in_use` logical-reference migration (rewriting logical axiom references to the `replaced_by` target while preserving the deprecated entity declaration and metadata).
  - Add deterministic Protégé `Refactor` menu parity macros (under `ChangeSet` preview/commit): `rename_multiple_entities` (pattern/prefix/namespace batch rename), `convert_iris_to_labels`, `convert_pun_assertions_to_annotations`, `coerce_data_property_values`, `split_subclass_axioms`, `amalgamate_subclass_axioms`, `split_disjoint_classes`, `amalgamate_disjoint_classes`, `convert_min1_to_some`, filtered axiom copy/move across loaded ontologies, and in-memory multi-ontology merge.

Required completion conditions:

- All `0.8.x` CQ stores (`robot-sparql-dir`, `sidecar-manifest`, `ontology-annotations`), `project.yaml` v1/v2/v3 schemas, and existing CQ/QC tools remain 100% backward-compatible.
- Every new `0.9.0` tool declares least-privilege OAuth capabilities, enforces project-root confinement, and passes the compatibility snapshot harness.

## 6. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. Governed-lifecycle state representation, transition authority, and audit/provenance model (`M6B`, `§2`).
2. Minimum remote concurrency primitive for a writable target profile (`M9`, `§3`).
3. Mapping of ontology/release identity to repository, named graph, and vendor project coordinates (`M9`, `§3`).
4. Whether the first reverse-flow slice stops at immutable `pull_snapshot` or includes governed local apply (`M9`, `§3`).
5. Target-platform approval evidence and promote/rollback integration, limited to official maintainable APIs (`M9`, `§3`).
6. Lightweight LinkML ↔ OWL/SSSOM interoperability ADR: read-only LinkML YAML inspection scope, OWL cross-validation findings, SSSOM extension JSON Schema binding, and opt-in external CLI bridge boundaries (`§4`).
7. Dedicated `0.9.0` scoping, suite/fixture/pattern authoring, Batch Mapping Triage UI, full TBox coverage auditing, cross-framework bridge modules, formal FOL/abduction tools, bulk remediation & Protégé Refactor menu parity, and Protégé GUI/visualization bridges ADR (`add_test_suite`, `add_conflict_suite`, `scaffold_abox_fixture`, `analyze_cq_coverage`, `instantiate_design_pattern`, `preview_bridge_module`, `compile_bridge_module`, `simulate_framework_merge`, `validate_fol_alignment`, `diagnose_missing_inference`, `focus_entity_in_ui`, bulk/Refactor macros, Swing Batch Mapping Triage View) and its integration contracts with `M6B` and `M9` (`§5`).

## 7. Testing and definition of done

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
