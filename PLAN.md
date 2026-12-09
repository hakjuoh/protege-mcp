# Protégé MCP Roadmap

> Status: roadmap for deferred future tracks (`M6B`, `M9`, `§5`); `M8C` shipped in 0.8.2, `0.8.3` shipped in 0.8.3, and `§4` shipped in 0.8.4.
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
references, mappings, CQ/SHACL/SPARQL occurrences, and replacement completeness.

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

1. Run the local release gate and produce a verified artifact plus manifest.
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

## 4. Positioning-driven UX, interoperability, and evaluation improvements

While headless agent-only runtimes (such as `open-ontologies`) optimize for standalone execution without
Protégé or the JVM, Protégé MCP's core strength is governed, human-in-the-loop engineering over live
`OWLModelManager` + OWLAPI reasoners + standardized CI/release gates. The tracks below close the remaining
practical gaps without violating section 1 boundaries.

### 4.1 Per-session tool profiles and low-friction onboarding

Extend the 0.8.3 server-wide `tool-profile` (`full`, `authoring`, `qc-only`, `read-only`) so smaller or
general-purpose MCP clients incur lower tool-schema overhead and fewer tool-selection errors:

- Support per-session or per-client `tool-profile` negotiation without requiring a Protégé MCP server restart,
  strictly bounded by the active OAuth / server capability grant, to reduce per-turn tool-schema token and
  latency overhead across both live authoring and headless QC sessions.
- Surface recommended workflow presets in the in-app Ontology Assistant and client connection recipes
  ([`docs/connect/`](docs/connect/index.md)) so clients default to task-appropriate subsets rather than the
  full 110-tool surface.
- Improve Java 17+ / `PROTEGE_JAVA_HOME` startup and bundle-load diagnostics so desktop installation
  failures report actionable remediation rather than silent OSGi load skips.

### 4.2 External-matcher SSSOM alignment triage workflow

Keep automated ontology-matching generation algorithms (such as `open-ontologies`, LogMap, AgentMap, or
OntoAligner) outside `core`, and make Protégé MCP the governed human-in-the-loop adjudication workbench for
their SSSOM outputs:

- Stage externally imported SSSOM candidates separately from accepted governed mappings so unreviewed
  matches cannot silently enter release artifacts.
- Provide a deterministic 1:1 conflict and stable-matching projection preview alongside `validate_mappings`
  cycle, `exactMatch` collision, and entity-existence checks.
- Add a guided `triage_mappings` workflow prompt using bounded `ask_user_choice` review before committing
  accepted mappings under revision CAS.

### 4.3 Reproducible MCP ontology-engineering evaluation harness

Complement [`performance/`](performance/) (latency and memory regression budgets) with a versioned,
offline-capable evaluation harness over `protege-mcp-cli serve --transport stdio`:

- Measure raw-OWL vs. structured-MCP task accuracy/F1, entity error rate (EER), logical inconsistency rate
  (LIR), QC gate pass rate, and tool-schema/call token efficiency across `tool-profile` settings (`full`,
  `authoring`, `qc-only`).
- Run deterministically against repeatable public fixtures (`OntoAxiom`, `CQ4OE`, and OBO/Uberon constraint
  suites) and emit machine-readable JSON summaries without network dependencies.

### 4.4 Deterministic tabular ingestion boundary

Preserve section 1 non-goals (no general RDF triple-store or arbitrary database ETL engine inside Protégé
MCP) while strengthening deterministic ROBOT/OTTR tabular template authoring diagnostics and documenting
clean hand-off recipes with external ABox ETL pipelines.

### 4.5 Empirical workflow, governance, and headless CLI hardening

Close the concrete interoperability, governance, and headless-parity gaps surfaced during post-0.8.3
benchmarking:

- **`iri_policy` vs. external-term `reuse_iri` interoperability**: Reconcile `iri_policy.required_namespaces`
  with policy-approved, evidence-backed `reuse_iri` external terms (`propose_term_reuse` /
  `accept_reuse_proposal`) so reusing authoritative external IRIs does not trigger spurious `iri_policy`
  governance warnings in `run_project_qc`, while continuing to enforce namespace ownership on newly minted
  local terms.
- **Definition literal datatype handling (`annotation.definition.datatype`)**: Accept valid language-tagged
  definitions (e.g., `rdfs:comment "..."@en`, which OWLAPI Turtle parsing can represent as `rdf:PlainLiteral`
  when `annotations.definitions.required_languages` is unset) alongside plain `xsd:string` literals, aligning
  runtime behavior with the rule's own diagnostic guidance.
- **Headless `semantic_diff` parity (`stdio` and CLI)**: Expose `semantic_diff` (`asserted`, `inferred`,
  `both`) on `protege-mcp-cli serve --transport stdio` (including `qc-only` and `full` profiles under
  project-root confinement) and support `--mode asserted|inferred|both` in `protege-mcp-cli diff` so CI and
  headless agents can detect subtle inferred subsumption drift directly.
- **Structured JSON error contract on CLI import-lock failures**: Ensure `protege-mcp-cli validate --format
  json` and `release` always emit structured machine-readable JSON findings/errors rather than raw non-JSON
  text when `imports.lock.json` verification fails closed.
- **Project-policy prefix resolution in `query_lang="dl"` CQs**: Bind `project.yaml` `prefixes:` and
  ontology prefix declarations into the Manchester OWL class-expression parser (`HeadlessEntitySupport` /
  `HeadlessDlQueryService`) so `query_lang="dl"` competency questions resolve declared CURIEs as well as local
  short forms.

### 4.6 SSSOM conformance verification and authoring enhancements (implemented in 0.8.4)

Strengthen the independent BSD-2-Clause SSSOM 1.0 TSV implementation with automated interoperability verification and complete authoring ergonomics:

- **CI SSSOM conformance and differential verification**:
  - Add an offline schema-drift test in `mvn clean verify` that checks `SssomValidator` vocabularies (standard slots, base predicates, justifications, entity types, and built-in prefixes) against checked-in official SSSOM 1.0 LinkML schema metadata.
  - Add a CI-only external-oracle conformance and round-trip suite invoking `sssom-py` (and optionally `sssom-java` CLI) strictly as out-of-process verification oracles—never linked, shaded, or bundled at runtime—to verify bidirectional compatibility (`protege-mcp` canonical TSV passes external validation; external SSSOM 1.0 fixtures round-trip losslessly through `import_sssom` and `export_sssom`) and clean separation between SSSOM 1.0 spec violations and `project.yaml` policy findings.
- **SSSOM authoring tool enhancements**:
  - Add revision-checked row editing (`update_mapping`) and mapping-set metadata editing (`prefix_map`, `extension_definitions`, `mapping_set_title`, `creator_id`, etc.) without requiring remove-then-add or full-file re-import.
  - Add ontology-to-SSSOM extraction (e.g., from `oboInOwl:hasDbXref` and `skos:*Match` annotations in the active ontology) into the isolated candidate store (`stage_mapping_candidates`) so extracted mappings flow through `preview_mapping_triage` and `commit_mapping_triage` rather than bypassing governance.

### 4.7 End-to-end document and alignment pipeline integration (implemented in 0.8.4)

Close the remaining grounding, validation-harness, privacy, and closed-loop feedback gaps so external document-interpretation and cross-domain ontology alignment pipelines can integrate end-to-end across both live Protégé MCP and headless `protege-mcp-cli` without violating section 1 boundaries (keeping OCR, embeddings, LLM orchestration, and bulk ABox storage outside `core`):

- **Negative (`conflict`) integrity test suites**:
  - Support declaring negative/conflict data fixture suites in `project.yaml` (e.g., invalid ABox/data instances layered over the active ontology and imports closure) alongside `release` (build-gating) vs. `provisional` (warn-only) suite severities.
  - Execute each conflict suite against an isolated snapshot in `run_project_qc` and `protege-mcp-cli validate`; a conflict suite **passes only when** the configured reasoner (e.g., HermiT) detects logical inconsistency or SHACL reports a conformance violation, and **fails** if bad data is silently accepted.
- **Dual asserted-and-entailed (reasoned) CQ & integrity execution with encrypted entailment cache**:
  - Add a `graph_mode="asserted"|"entailed"|"both"` evaluation mode to `run_competency_questions`, `run_project_qc`, and `protege-mcp-cli validate` so every CQ and integrity suite can be evaluated over both the asserted graph and the reasoner-entailed graph in one deterministic pass, reporting asserted counts, entailed counts, inferred-only deltas, and release vs. provisional gate outcomes without mutating the live reasoner.
  - Support an opt-in, project-confined, AES-256-GCM encrypted entailment cache keyed by canonical ontology + fixture + reasoner-configuration digests (with key material supplied strictly via external secret/env reference, never stored in policy, artifacts, or logs) so repeated CI and pipeline runs over large ontology suites avoid redundant full classifications.
- **Privacy-preserving obfuscated QC & CQ reporting**:
  - Add an `obfuscate=true` / `--obfuscate` reporting mode to `run_project_qc`, `run_competency_questions`, and `protege-mcp-cli validate` (across JSON, JUnit, and SARIF outputs) that strips all ABox instance IRIs, measured literal values, raw SPARQL result rows, and private fixture paths—emitting only suite/question identifiers, question text, pass/fail/warn verdicts, and aggregate row/violation counts—so private member data repositories can validate public ontologies without leaking IP or confidential data.
- **Domain-aware GraphRAG neighbourhood context (`get_entity_context` expansion)**:
  - Extend `get_entity_context` (in both live Protégé MCP and headless `stdio`) with bounded, opt-in `include_siblings` (peer direct subclasses of each asserted superclass), bounded multi-hop `depth` (`1` default, max `2` with strict deterministic node/edge caps), and optional `include_inferred` parent/equivalent hints.
  - Ensure external embedding + System 1/System 2 grounding pipelines can fetch a candidate term's full OWL neighbourhood, definitions, annotations, and sibling terms in a single bounded call to prevent cross-domain homonym conflation and improve parent selection when minting new classes.
- **Closed-loop grounding & minting training-signal export**:
  - Add a structured, revision-bound adjudication/minting signal export (e.g., `export_grounding_signals` / CLI subcommand producing deterministic JSONL linked to SSSOM revisions and ontology change-set digests) capturing confirmed matches, rejected/competing candidates from `commit_mapping_triage`, accepted reuse proposals (`accept_reuse_proposal`), and newly minted classes with their chosen parents from `create_term` / `commit_change_set`—strictly redacted of credentials and private ABox payloads—so external domain models and embeddings can retrain on every human-confirmed decision.
- **Full-pipeline headless & live parity and integration fixture**:
  - Expose all five capabilities consistently across live Protégé MCP, `protege-mcp-cli serve --transport stdio`, and `protege-mcp-cli` subcommands, backed by a checked-in offline representative fixture demonstrating the complete alignment pipeline loop (tabular/OTTR ABox hand-off → GraphRAG neighbourhood grounding → SSSOM conflict triage & governed class minting → dual asserted/entailed CQ + SHACL + negative conflict suites with obfuscated reporting → training-signal export).

### 4.8 Completion conditions

- Per-session `tool-profile` negotiation never widens OAuth or server-wide capability grants; unknown profile
  names fail closed.
- Staged SSSOM candidates never mutate accepted governed mappings or release manifests until explicit
  revision-checked commit.
- The evaluation harness runs offline against checked-in fixtures and produces deterministic machine-readable
  summaries.
- Evidence-backed `reuse_iri` external terms pass `iri_policy` without spurious warnings, language-tagged
  definitions (`rdf:PlainLiteral` / `rdf:langString`) are accepted alongside `xsd:string`, headless `stdio`
  and `protege-mcp-cli diff` support `inferred`/`both` `semantic_diff`, CLI import-lock failures emit valid
  JSON under `--format json`, and `query_lang="dl"` resolves policy-declared CURIE prefixes.
- Offline SSSOM schema-drift tests pass in `mvn clean verify`, and the CI-only external-oracle conformance
  suite verifies bidirectional SSSOM 1.0 TSV interoperability with zero GPL-3.0 runtime linkage.
- `update_mapping`, mapping-set metadata updates, and ontology-to-SSSOM candidate extraction enforce the same
  revision-CAS, project-lock, validation, and confirmation guarantees as existing mapping tools.
- Negative (`conflict`) suites fail closed when invalid data is accepted, distinguish `release` gates from
  `provisional` warnings, and never mutate the live workspace or active ontology.
- Dual `asserted` + `entailed` CQ/integrity runs produce deterministic per-graph counts and deltas; encrypted
  entailment caches use authenticated AES-256-GCM with external key references, invalidate on ontology/fixture/
  reasoner-config digest drift, and never write plaintext secrets or unencrypted private entailments to disk.
- Obfuscated QC/CQ reports (JSON, JUnit, SARIF) are verified by automated tests to contain zero private ABox
  instance IRIs, literal values, result rows, or private file paths while preserving question text, verdicts,
  and counts.
- `get_entity_context` sibling and multi-hop (`depth=2`) expansions enforce strict deterministic ordering and
  node/edge bounds across both live and headless `stdio` transports.
- Grounding/minting training-signal exports are deterministic, revision-bound, redacted of credentials/private
  ABox data, and verified end-to-end against the offline representative alignment-pipeline fixture.

## 5. Lightweight LinkML ↔ OWL/SSSOM interoperability (deferred)

Support projects that author data models in LinkML YAML alongside OWL ontologies and SSSOM mappings without introducing a mandatory Python/LinkML runtime dependency into the Protégé JVM plugin or attempting lossy OWL-to-LinkML round-trip editing:

- **Read-only JVM LinkML schema inspection**: Parse LinkML YAML schemas with the existing bounded YAML stack to extract `prefixes`, `class_uri`, `slot_uri`, enum `permissible_values.meaning`, and `*_mappings` (`exact_mappings`, `close_mappings`, `broad_mappings`, `narrow_mappings`, `related_mappings`).
- **LinkML ↔ OWL cross-validation**: Verify that URI and `meaning` references in project LinkML schemas resolve to existing, non-deprecated entities in the active OWL ontology and report structured findings.
- **LinkML ↔ SSSOM candidate hand-off**: Extract LinkML schema `*_mappings` into the isolated SSSOM candidate store (`stage_mapping_candidates`) for governed triage, and optionally validate SSSOM custom extension columns against LinkML-compiled JSON Schema artifacts referenced from `project.yaml`.
- **Optional external CLI bridge (opt-in only)**: Where a project explicitly enables local CLI execution in `project.yaml`, allow invoking `linkml-validate` or `gen-owl` out-of-process while keeping the core plugin self-contained on the JVM.

## 6. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. Governed-lifecycle state representation, transition authority, and audit/provenance model (`M6B`).
2. Minimum remote concurrency primitive for a writable target profile (`M9`).
3. Mapping of ontology/release identity to repository, named graph, and vendor project coordinates (`M9`).
4. Whether the first reverse-flow slice stops at immutable `pull_snapshot` or includes governed local apply (`M9`).
5. Target-platform approval evidence and promote/rollback integration, limited to official maintainable APIs (`M9`).
6. *(Completed in [ADR 0011](docs/adr/0.8.4-per-session-profiles-sssom-triage-and-empirical-hardening.md) / `0.8.4`)* Per-session `tool-profile` negotiation semantics and precedence relative to server-wide defaults and OAuth capability scopes (`§4.1`).
7. *(Completed in [ADR 0011](docs/adr/0.8.4-per-session-profiles-sssom-triage-and-empirical-hardening.md) / `0.8.4`)* Staged vs. accepted SSSOM candidate storage, revision-CAS, and deterministic 1:1 projection tie-breaking rules (`§4.2`).
8. Lightweight LinkML ↔ OWL/SSSOM interoperability ADR: read-only LinkML YAML inspection scope, OWL cross-validation findings, SSSOM extension JSON Schema binding, and opt-in external CLI bridge boundaries (`§5`).
9. *(Completed in [ADR 0012](docs/adr/0.8.4-sssom-conformance-and-pipeline-integration.md) / `0.8.4`)* End-to-end document & alignment pipeline integration ADR (`§4.7`): `project.yaml` schema for negative `conflict` suites and `release`/`provisional` severities, dual `asserted`/`entailed` CQ evaluation and AES-256-GCM entailment-cache key/invalidation contract, obfuscated report redaction guarantees, `get_entity_context` sibling/k-hop bounds, and grounding/minting training-signal export schema.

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
