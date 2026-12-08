# Protégé MCP Post-0.8.2 Roadmap

> Status: roadmap for 0.8.3 and post-0.8.3 tracks (`M8C` shipped in 0.8.2). Shipped behavior belongs in
> [`CHANGELOG.md`](CHANGELOG.md), the user manual, and [`DESIGN.md`](DESIGN.md).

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

## 2. M8C — Deterministic ontology-template compilation (Shipped in 0.8.2)

> **Status**: Completed in version 0.8.2. Delivered `inspect_ontology_template`, `compile_ontology_template`,
> and `preview_ontology_template`, ROBOT 1.9 & OTTR 1.0 parsers and compiler in `core`, change-set integration,
> CLI subcommands (`template inspect`, `template compile`), contract snapshots, ADR 0008, and test suite.

Add reproducible, first-class template ingestion following external terminology expansion. Treat ROBOT
Template and OTTR as distinct formats with separate conformance profiles: ROBOT Template is a tabular
ontology-authoring format, while OTTR defines templates and instances with its own expansion semantics.
Do not describe arbitrary LLM-produced TSV-to-JSON conversion as standards-compatible template execution.

### 2.1 Compilation architecture

- Parse a project-confined template source into a provider-independent intermediate representation with exact
  source, row, column, directive, prefix, datatype, and language-tag provenance.
- Compile that representation into the same normalized ontology changes used by `preview_change_set`,
  `commit_change_set`, and verified `apply_changes`; template support must not create a second mutation path.
- Bind every preview to the template digest, supporting assets, policy digest, workspace revision, format
  profile, and compiler version. Recheck all identities immediately before commit.
- Keep parsing and expansion deterministic and offline-capable. Large compilations are bounded and
  artifact-backed rather than returned as unbounded MCP payloads.
- Report unsupported syntax or semantics explicitly and fail before mutation. Never silently approximate a
  ROBOT directive, OTTR expansion rule, IRI, literal, or axiom.

Provisional tools, subject to a contract ADR:

- `inspect_ontology_template`
- `compile_ontology_template`
- `preview_ontology_template`

Successful preview produces an ordinary immutable change-set reference committed through the existing
`commit_change_set` path. The compiler reports generated entities and axioms, no-ops, collisions, unresolved
references, warnings, and source-located errors without changing the live ontology.

### 2.2 Delivery order

1. Implement a versioned ROBOT Template TSV/CSV profile with checked-in conformance fixtures and precise
   documentation of supported headers, directives, value expansion, quoting, prefixes, and error behavior.
2. Add CLI/headless compilation and deterministic plan export so the same template can be validated in CI
   before a live Protégé commit.
3. Evaluate an established OTTR implementation and publish a contract ADR covering the supported language,
   library/runtime boundary, template-library resolution, type checking, expansion limits, and provenance.
4. Add OTTR only as a named, versioned conformance profile. If full conformance is not feasible, expose an
   explicitly named subset rather than calling it general OTTR support.

### 2.3 Completion conditions

- Identical template bytes, dependencies, policy, and compiler profile produce the same normalized change
  plan and fingerprint across live and headless surfaces.
- Malformed tables, duplicate or missing headers, invalid directives, bad prefixes, invalid datatypes or
  language tags, unresolved references, and expansion-limit violations return bounded source-located errors
  and apply nothing.
- Preview and commit detect template, dependency, policy, authorization, and workspace drift; any conflict
  changes nothing and leaves no partial Undo entry.
- One successful live commit is one Protégé Undo unit and passes the same optional reasoner, profile,
  governance, SHACL, invariant, and competency-question gates as an equivalent manual change set.
- Conformance fixtures compare generated asserted axioms semantically, not by serialization or row order.
- Documentation distinguishes supported ROBOT Template behavior, supported OTTR behavior, extensions, and
  known incompatibilities, with end-to-end examples for both interactive authoring and CI.

## 3. 0.8.3 — Agentic workflow hardening, precision grounding, and evaluation-driven extensions

Empirical evaluation of Protégé MCP `v0.8.2` against 2026 ontology-engineering benchmarks (OntoAxiom axiom-review /
multi-step workflow tasks and Uberon definition/existential-axiom EER/LIR & Talukder ODP remediation) established
strong accuracy, zero-hallucination
grounding, and 100% QC-gate compliance, while exposing six concrete operational friction points and four
literature-backed capability extensions. Version `0.8.3` targets these directly without weakening fail-closed
guarantees.

### 3.1 Precision grounding and validation completeness

1. **Ambiguous label rejection (`ambiguous_entity`) in `strict=true` writes** (`EntityResolver`, `ChangePlanner`,
   `PreviewTools`, `WriteTools`):
   - When a caller passes a display name or label that resolves to `>= 2` distinct entities across the active ontology
     closure (e.g., duplicate `rdfs:label` terms in OBO/Uberon), `strict=true` operations must fail closed with
     `error_code=ambiguous_entity` and a bounded candidate list (`iri`, `label`, `ontology_iri`, `deprecated`)
     instead of picking a winner heuristically.
2. **OWL 2 profile visibility in `validate_ontology`** (`ValidationTools`, `QcSuiteTools`):
   - Add an optional `check_profile` (`boolean`, default `false`) parameter and optional `owl_profile` (`DL`, `EL`,
     `QL`, `RL`; defaults to active policy or `DL`) to `validate_ontology` so callers can inspect bounded OWL 2
     profile violations alongside the 11 structural checks in a single call.
   - Include a structured `recommended_next_step` pointer to `run_project_qc` (when a project policy exists) or
     `run_qc_suite` so structural `total_issues == 0` is never mistaken for full profile/reasoner/governance pass.
3. **Offline import redirect ergonomics** (`OntologyDocumentLoader`, `OntologyNetworkSupport`, `CatalogTools`):
   - Preserve fail-closed SSRF and redirect blocking by default. When `network="deny"` is combined with
     `missing_imports="warn"` or `"silent"`, record blocked remote/redirected imports in `unresolved_imports` with an
     explicit `reason` (`network_denied` or `redirect_blocked`) instead of aborting the root document load.
   - Keep `missing_imports="error"` and `lock_mode="required"` strictly fail-closed. Whenever a load fails due to
     blocked imports, return the complete deduplicated list of blocked import IRIs and a ready-to-use `write_catalog`
     stub recommendation in one response.

### 3.2 Agentic throughput, batching UX, and workspace lifecycle

4. **Batch remediation scaffolds and MCP tool profiles** (`ValidationTools`, `ToolCatalog`, `ToolRegistry`,
   `HeadlessToolRegistry`):
   - When `validate_ontology` detects high-volume mechanical findings (e.g., `undeclared_entity`, `missing_label`,
     `self_subclass`), include grouped counts and a bounded, non-mutating `batch_remediation_hint` encouraging
     `create_terms` / `create_properties` / `apply_changes` batch calls (20–50 operations) rather than per-entity calls.
   - Add selectable MCP tool profiles (`full` [default], `authoring`, `qc-only`, `read-only`) configurable via server
     settings and `protege-mcp-cli serve --tool-profile <name>` to cut per-turn JSON schema token overhead for
     task-scoped agents.
5. **Explicit document reload and workspace unload** (`OntologyDocumentTools`, `OntologyDocumentLoader`):
   - Add `reload` (`boolean`, default `false`) and `force` (`boolean`, default `false`) to `load_ontology` so
     loading a document with the same `(ontologyIRI, versionIRI)` as an already-open ontology can explicitly refresh
     from disk (refusing when the in-memory ontology has unsaved dirty edits unless `force=true`).
   - Add provisional tool `close_ontology` (subject to a contract check) to unload a specified or active ontology
     from the workspace cleanly, refusing to discard unsaved dirty edits unless `force=true`.
6. **Concurrent audit-logger resilience** (`WorkspaceAudit`, `AuditTools`):
   - Serialize audit-log append and rotation writes under an owner lock with bounded internal retry/backpressure so
     concurrent read batches (e.g., parallel `sparql_query` calls) never fail spuriously with
     `audit_failed_before_execution`, while preserving fail-closed rejection on genuine disk or permission errors.

### 3.3 Headless CLI parity for automated agentic and benchmark workflows

7. **Core read, grounding, SPARQL, reasoner, and preview tools in `protege-mcp-cli serve --transport stdio`**
   (`HeadlessToolRegistry`, `HeadlessStdioServer`):
   - Expose shared `core`-backed implementations of `load_ontology`, `get_active_ontology`, `summarize_ontology`,
     `get_ontology_context`, `search_entities`, `get_entity`, `get_entity_context`, `get_axioms_for_entity`,
     `sparql_schema`, `sparql_validate`, `sparql_query`, `run_reasoner`, `get_unsatisfiable_classes`,
     `get_explanations`, `preview_change_set`, and `validate_ontology` over a project-confined `OWLOntologyManager`.
   - Preserve `--no-network`, fail-closed policy enforcement, bounded outputs, and exact JSON schema parity with the
     live Protégé plugin so CI agents and evaluation harnesses can run full closed-loop workflows headlessly.

### 3.4 Evaluation- and literature-driven extensions

8. **`author_definition_qc` built-in MCP prompt** (definition authoring & logical-axiom alignment; *Feng et al.*, `arXiv:2611.12095`):
   - Add an MCP prompt codifying the zero-EER/zero-LIR closed-loop authoring workflow: `get_entity_context` →
     `search_entities` (grounding implied classes/properties) → draft definition + existential axioms →
     `preview_change_set(strict=true, gates=["reasoner"])` → `get_explanations` repair loop → `commit_change_set`.
9. **Relational density and documentation coverage metrics** (`summarize_ontology` / `validate_ontology`;
   structural quality & documentation coverage assessment; *WiseOWL*, `arXiv:2604.12025`):
   - Extend `summarize_ontology` (and optionally `validate_ontology` summary blocks) with bounded structural
     observability metrics over owned entities: non-taxonomic vs. `subClassOf` axiom ratio, preferred-label and
     definition coverage rates, and lightweight hierarchy-balance statistics (max/mean depth, branching factor, and
     isolated-class ratio).
10. **`audit_axioms_aba` built-in MCP prompt** (axiom completeness & Axiom-by-Axiom auditing; *OntoAxiom*, `arXiv:2512.05594`):
    - Add a guided Axiom-by-Axiom (AbA) review prompt for systematically auditing sibling `disjoint_classes`, property
      `domain`/`range`, and `sub_object_property_of` gaps using `sparql_schema` +
      `preview_change_set(strict=true, gates=["reasoner"])`.
11. **CQ provenance metadata and `query_lang: "dl"` execution** (`CompetencyQuestion`, `CqRunner`, `docs/cq.md`;
    CQ provenance traceability & DL query verification; *CQ4OE*, `arXiv:2609.26029`):
    - Extend `cq:competencyQuestion` (and `sidecar-manifest` / `robot-sparql-dir` metadata) with optional,
      backwards-compatible provenance fields (`source_doc`, `stakeholder`, `related_entities`).
    - Implement the reserved `query_lang: "dl"` reasoner-backed execution path in `CqRunner` /
      `run_competency_questions` (failing closed with an explicit error when no compatible reasoner is selected).

### 3.5 Delivery order

1. **Phase 1 — Core safety & reliability**: `ambiguous_entity` rejection in `strict=true`, concurrent audit-logger
   serialization, and `network="deny"` + `missing_imports="warn"` / `"silent"` redirect reporting.
2. **Phase 2 — Workflow throughput & workspace lifecycle**: `validate_ontology` `check_profile` + batch remediation
   hints, `load_ontology(reload=true)` + `close_ontology`, and selectable MCP tool profiles (`full`, `authoring`,
   `qc-only`, `read-only`).
3. **Phase 3 — Headless CLI parity**: expose the 16 `core`-backed read/grounding/SPARQL/reasoner/preview tools in
   `protege-mcp-cli serve --transport stdio` with snapshot contract parity.
4. **Phase 4 — Literature-driven extensions**: `author_definition_qc` and `audit_axioms_aba` prompts,
   `summarize_ontology` relational/documentation metrics, and CQ provenance + `query_lang: "dl"`.

### 3.6 Completion conditions

- `strict=true` operations reject duplicate-label matches with `ambiguous_entity` and apply nothing.
- `validate_ontology(check_profile=true)` reports OWL 2 profile violations and surfaces `recommended_next_step`.
- `load_ontology(network="deny", missing_imports="warn")` opens the root document with explicit blocked-import reasons
  while `missing_imports="error"` and `lock_mode="required"` still fail closed.
- `load_ontology(reload=true)` and `close_ontology` refuse to drop dirty edits unless `force=true`, leaving the Undo
  stack and workspace consistent.
- Concurrent read/query stress tests complete with zero transient `audit_failed_before_execution` errors.
- Tool profiles (`authoring`, `qc-only`, `read-only`) expose exact documented tool subsets in both live and headless
  servers, passing compatibility snapshot checks.
- `protege-mcp-cli serve --transport stdio` executes end-to-end offline grounding, SPARQL, reasoner, and
  `preview_change_set` workflows without Protégé Desktop GUI.
- `cq:competencyQuestion` preserves backwards compatibility for existing literals while round-tripping optional
  provenance fields and executing `query_lang: "dl"` queries against a live/headless reasoner.

## 4. M6B — Governed term lifecycle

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

## 5. M9 — External platform interoperability

M9 turns the documented manual exchange boundary in
[`docs/commercial-platforms.md`](docs/commercial-platforms.md) into a governed delivery surface. It does
not make Protégé MCP a triple-store server, reproduce a vendor authoring UI, or claim distributed
transactions with another MCP server.

### 5.1 Adapter contracts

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

### 5.2 Governed publication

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

### 5.3 Delivery order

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

### 5.4 Completion conditions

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

## 6. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. `0.8.3` tool-profile subset definitions (`authoring`, `qc-only`, `read-only`), `close_ontology` / `reload`
   dirty-state semantics, and headless `stdio` session/preview-mutation boundaries.
2. Governed-lifecycle state representation, transition authority, and audit/provenance model (`M6B`).
3. Minimum remote concurrency primitive for a writable target profile (`M9`).
4. Mapping of ontology/release identity to repository, named graph, and vendor project coordinates (`M9`).
5. Whether the first reverse-flow slice stops at immutable `pull_snapshot` or includes governed local apply (`M9`).
6. Target-platform approval evidence and promote/rollback integration, limited to official maintainable APIs (`M9`).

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
