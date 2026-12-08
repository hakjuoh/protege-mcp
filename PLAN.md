# Protégé MCP Roadmap

> Status: roadmap for deferred future tracks (`M6B`, `M9`); `M8C` shipped in 0.8.2, `0.8.3` shipped in 0.8.3, and `§4` shipped in 0.8.4.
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

### 4.6 Completion conditions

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

## 5. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. Governed-lifecycle state representation, transition authority, and audit/provenance model (`M6B`).
2. Minimum remote concurrency primitive for a writable target profile (`M9`).
3. Mapping of ontology/release identity to repository, named graph, and vendor project coordinates (`M9`).
4. Whether the first reverse-flow slice stops at immutable `pull_snapshot` or includes governed local apply (`M9`).
5. Target-platform approval evidence and promote/rollback integration, limited to official maintainable APIs (`M9`).
6. *(Completed in [ADR 0011](docs/adr/0.8.4-per-session-profiles-sssom-triage-and-empirical-hardening.md) / `0.8.4`)* Per-session `tool-profile` negotiation semantics and precedence relative to server-wide defaults and OAuth capability scopes (`§4.1`).
7. *(Completed in [ADR 0011](docs/adr/0.8.4-per-session-profiles-sssom-triage-and-empirical-hardening.md) / `0.8.4`)* Staged vs. accepted SSSOM candidate storage, revision-CAS, and deterministic 1:1 projection tie-breaking rules (`§4.2`).

## 6. Testing and definition of done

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
