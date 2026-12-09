# Testing & method-level coverage

Tested source version: **`0.8.4`**.

This document describes the headless unit-test suite added to make the codebase safe to refactor
aggressively. Every pure/decision-making seam that can run without a live Protégé/OSGi/GUI runtime is
now pinned by method-level tests.

## Running the tests

```bash
mvn -o test          # runs the whole JUnit 5 suite (surefire), headless, offline-capable
mvn -o test -Dtest=OAuthStoreTest      # a single class
```

- Framework: **JUnit 5 (Jupiter)** only — no Mockito/AssertJ. Fakes are hand-rolled or built with
  `java.lang.reflect.Proxy`.
- `provided`-scope deps (OWLAPI 4.5.29, Protégé editor 5.6.6, Guava) plus the embedded MCP SDK,
  Jetty 12, Jakarta Servlet 6.1, Apache Jena ARQ and Jackson are all on the test classpath.
- The suite is **deterministic** (verified across repeated runs). OS-specific behaviour (POSIX
  login-shell wrapping, executable-bit semantics) is guarded with JUnit `Assumptions`.
- The plugin's test JVM installs an **in-memory `java.util.prefs` store** (`InMemoryPreferencesFactory`,
  set as `java.util.prefs.PreferencesFactory` by surefire), so every test that goes through Protégé
  `Preferences` is isolated from the real user preference tree: a full `mvn verify` cannot read or write
  the settings a running Protégé owns. Tests take their node from `TestPreferences.cleared()`.

At the time of writing: **4,901 JUnit tests** (4,025 plugin, 90 standalone-CLI,
and 786 core tests), with zero failures/errors and four intentionally skipped tests (three opt-in performance
tests in plugin and one environment-gated test in core), across `tools`, `prompts`, `contracts`, `oauth`,
`server`, `chat`, `config`, the pure helpers of `ui`, the headless CLI, and the extractable `ro_crate`
interoperability package. Coverage is measured by **JaCoCo** (`mvn verify`). The plugin's
`tools`/`server`/`oauth` layers, the core contract and headless service/catalog boundary, and the CLI
headless registry each have explicit regression floors; the EDT/subprocess-bound `ui`/`chat` surfaces are
intentionally not gated. The current whole-module reports are core 81.20% line / 62.15% branch,
plugin 77.39% / 64.54%, and CLI 78.00% / 62.30%.

Historical correction: the `v0.5.0` tag's copy of this page still said 2,044, but that tag's verified
release commit records the actual clean run as **2,488 tests**. The count above comes from the current
Surefire XML reports after a clean build. Seven dependency-free Python contract tests additionally protect
the live-integration MCP/SSE client; the weekly and release workflows run them before launching Protégé.

## Real-ontology CLI validation

The final `0.6.1` shaded CLI was also exercised against immutable checkouts of two public ontology
repositories. Temporary policy-v1/RO-Crate fixtures referenced the repositories' real module documents;
they were kept outside this worktree.

| Repository and commit | Policy/module validation | Asserted diff checks |
| --- | --- | --- |
| IOF ontology `ab98be6174234798a589f825994dd2aeb6fc8027` | `core/Core.rdf` and `supplychain/SupplyChain.rdf`; valid, 0 errors, 0 warnings | Core vs itself: identical, 0/0 entity and axiom changes (2 offline imports per side). Core vs SupplyChain: potentially breaking, +142/-131 entities, +1,396/-1,880 axioms (2/1 offline imports). |
| FIBO `f59157fe156e3d91b1c045222d0a7dc06b7d78a2` | `FND/Relations/Relations.rdf` and `FND/Arrangements/Arrangements.rdf`; valid, 0 errors, 0 warnings | Relations vs itself: identical, 0/0 entity and axiom changes (9 offline imports per side). Relations vs Arrangements: potentially breaking, +6/-42 entities, +12/-124 axioms (9/5 offline imports), with the expected anonymous-individual churn caveat. |

The CLI intentionally satisfies imports with a private empty placeholder for asserted-only diffs and
reports every omitted declaration. These unresolved-import counts therefore verify the offline/no-fetch
boundary rather than indicating an unnoticed partial load.

## Public-contract and policy-schema harnesses

- `PublicContractSnapshotTest` pins the immutable 0.5.0 baseline (66 tool registrations and 11
  prompt registrations); the current 117-tool, 14-prompt runtime surface is checked against it, allowing only
  reviewed additive drift. Six later baselines freeze whole surfaces: 0.7.2 with all 85 tools and 11
  prompts before the 0.8 additions, 0.8.0 with 104 tools and 11 prompts, 0.8.1 with all 105 tools and 11
  prompts (adding `write_project_policy`), 0.8.2 with 109 tools and 11 prompts (adding
  `inspect_ontology_template`, `compile_ontology_template`, `preview_ontology_template`, and
  `ask_user_choice`), 0.8.3 with 110 tools and 13 prompts (adding `close_ontology`,
  `author_definition_qc`, and `audit_axioms_aba`), and 0.8.4 with all 117 tools and 14 prompts (adding
  `stage_mapping_candidates`, `preview_mapping_triage`, `commit_mapping_triage`, `update_mapping`,
  `update_mapping_set_metadata`, `extract_mappings_from_ontology`, `export_grounding_signals`, and
  `triage_mappings`), which the live contract must match exactly.
  `HeadlessContractSnapshotTest` separately freezes the eight-tool 0.7.2 stdio golden and verifies
  backwards-compatible typed output/error contracts across the expanded 45-tool stdio surface. The tool goldens combine
  all MCP registration metadata and input schemas with
  the manual's documented result fields; prompt goldens also render every template with deterministic
  sentinel arguments. Compatibility checks allow additive optional surface while rejecting
  removed/changed arguments, new required prompt arguments, dropped result fields, unreviewed descriptions,
  workflow text or metadata, and undocumented registrations. Published baselines cannot be overwritten;
  snapshots are canonical LF files on every platform.
- Every tool now advertises an output schema and the shared bounded error envelope (`error`, stable
  `code`, sanitized `message`, bounded `details`, and `retryable`). Only the exact 0.7.2 tool allowlists
  may use the open legacy success schema; every new registration must supply a typed output schema.
  `ToolSchemaValidatorTest` attacks the closed recursive schema dialect, and the live/headless adapters
  validate actual structured results against their precompiled advertised schema. The adapters rebuild
  structured and text content from one immutable canonical snapshot before returning it. Error tests cover
  deep immutability, nesting/size limits, authorization and audit outcome codes, filesystem and secret
  redaction, request-scoped secret canaries, and the retry-safe distinction between a queued EDT body
  that was cancelled and one whose mutation outcome is unknown.
- `ProjectPolicySchemaTest` validates the minimal, general-OWL, and OBO YAML examples against the packaged
  policy v1 JSON Schema. Adversarial cases cover unknown/future fields, unsafe project roots, malformed
  identities/IRIs/dates/host allowlists and types, duplicate/unknown stages, invalid timeouts, and missing
  lock/stage assets.
- `ContractRecordsTest` round-trips the project/revision/finding/stage/gate records through Jackson and the
  packaged JSON Schema, then attacks missing/skipped/error stages, severity thresholds, duplicate stages,
  unknown/duplicate JSON fields, malformed fingerprints/non-canonical UUIDs, forged gate status/findings/
  counts, optional-stage semantics, and caller collection mutation.
- The 0.6.0 runtime slice adds `OntologyFingerprintsTest`, `ProjectPolicyLoaderTest`,
  `InvariantFilesTest`, and `ProjectQcToolsTest`, plus strict-suite and multi-file SHACL cases. They cover
  canonical save/reload fingerprints, anonymous-individual stability, YAML/path/symlink attacks, persisted
  asset failures, required-inference degradation, reasoner/ontology snapshot races, and the three-way gate.
  `IsolatedValidationSnapshotTest` additionally mutates the live active ontology and an imported ontology after
  capture, proving that profile/structural/governance/invariant/CQ/SHACL stages stay on one private revision,
  imported declarations remain visible to checks without being replayed, closure-only edits change the race
  token, and edits to the private preflight copy cannot leak into Protégé.
- `IsolatedReasonerSpecTest` and `IsolatedReasonerQcTest` pin the isolated-reasoner parity boundary: exact plugin
  configuration-object identity, buffering-mode dispatch, default-overload injection, runtime policy caveats,
  malformed plugin metadata, no live classification/query access, import-spanning unsatisfiability, adversarial
  post-capture mutation, shared inferred materialization, and timeout interruption/stale-result rejection.

The direct aligned Jackson dependencies intentionally precede Protégé's provided jars in `pom.xml`.
Protégé's OSGi jar contains an old private `JsonFactory`; OSGi isolates it at runtime, but Surefire is a
flat classpath. This order prevents a split-version test JVM when the real JSON Schema validator runs.

## Regression-fix evidence and release convergence

Repeated review of the 0.7.1 materialization and audit-retention fixes exposed a process failure: a
passing regression test sometimes exercised only the intended branch and did not distinguish the
pre-fix behavior. The following rules are therefore part of release readiness, not optional review
style:

1. A fix receives the same static, contract, and adversarial review as the code that introduced the
   defect.
2. Every regression test must be shown to fail against the pre-fix code or an equivalent targeted
   mutant, then pass with the fix. A test that stays green across the defect is not evidence.
3. When replacing library behavior, first inventory the observable contract (including ordering,
   duplicate handling, exception isolation, bounds, and annotations) and map each item to a test.
4. Tagging requires two clean, methodologically different passes: static/contract review and executable
   failure-or-mutation evidence. A timeout or an unexecuted live check is recorded as missing evidence,
   never treated as a pass.

The invariant suites added after that postmortem use differential reference behavior and destructive-
operation decision tables. Representative historical defects are periodically reintroduced in a
throwaway worktree to confirm that the suites turn red.

### 0.6.0 evaluation follow-up matrix

The later 0.6.0 evaluation backlog is closed by executable evidence rather than a review-only claim:

| Boundary | Evidence |
| --- | --- |
| Persisted invariant/CQ/SHACL assets and pass/fail/error aggregation | `ProjectQcToolsTest` plus the asset-backed live smoke flow in `docs/smoke-test.md` |
| Broker-to-backend principal trust | `BrokerWiredTest` and `BackendPrincipalTrustWiredTest` over real HTTP |
| Committed change-set to one-step Undo coupling | `ChangeSetCommitUndoCouplingTest` over Protégé's real `HistoryManager` |
| Governance waiver focus/rule scope and inclusive expiry | `PolicyGovernanceServiceTest` and adapter-level `PolicyGovernanceTest` |
| Legacy `run_qc_suite` request controls and fail-closed stages | `QcSuiteToolsTest`, including a field-for-field control matrix |
| All 11 MCP prompt handlers | `PromptsTest` renders every registered handler with null, empty, and prompt-specific arguments |
| Reactor-layout release workflow | The successful `v0.7.1` Release workflow plus the local no-publish CLI/bundle preview below |
| Import cycles and version conflicts | `ImportToolsTest` uses synthetic resolved cycles and two loaded versions |
| Import-lock tamper and workspace drift | `ImportLockToolsTest`, `ImportLockLoadedContentAttestationTest`, and `ProjectQcLockModeTest` |

The two tests added to complete this matrix were mutation-checked: removing required-stage scheduling or
the lock hash comparison makes its focused test fail.

After `mvn clean verify`, reproduce the release-layout check locally without writing or publishing a
release:

```bash
CLI_JAR=$(find cli/target -maxdepth 1 -name 'protege-mcp-cli-*-all.jar' -print -quit)
java -jar "$CLI_JAR" release --project conformance/fixtures/v1/project.yaml \
  --dry-run --no-network --no-external
```

A pass reports `dry_run=true`, `created_at=PREVIEW`, `gate=pass`, and virtual release artifacts while
leaving the configured output directory absent.

## God-class decomposition (Phase 3, 2026-07-01)

With the safety net in place, the three god-classes were decomposed **behavior-preservingly** using an
*extract-class + keep-a-thin-delegating-facade* pattern (public entry points and call-sites unchanged, so
the whole suite stays green after every step):

- **`Tools` (754 → 383 LOC)** → focused classes in `io.github.hakjuoh.protege_mcp.tools`: `ToolArgs`,
  `ToolResults`, `EntityResolver`, `EntityRendering`, `EntityJson`, `AnnotationBuilder`. `Tools` keeps
  one-line delegators plus the nested `Tools.Json` type. (The `ToolSchemas` / `Tools.SchemaBuilder`
  schema helpers extracted here were later retired entirely when tool metadata — descriptions and input
  schemas — moved into the shared `mcp-catalog.json` resource resolved by `McpCatalog`.)
- **`ToolCatalog`** → the hardcoded 16-provider list became a single package-private `PROVIDERS` list
  iterated by `buildAll`; `ToolCatalogTest`'s two duplicated lists now iterate that same source of truth.
- **`ChatView`** → pure logic extracted to headless classes in `io.github.hakjuoh.protege_mcp.chat`:
  `AttachmentFileManager` (scratch-dir lifecycle), `ChatComposer` (placeholder matching /
  active-attachment filtering), `ChatModels` (provider→model-pref-key + model-label normalization). The
  Swing class delegates. New direct tests: `AttachmentFileManagerTest`, `ChatComposerTest`, `ChatModelsTest`.
  The `ChatSendController` turn/threading state machine (Phase 12) was **deferred** — it is EDT/threading
  bound and not headless-coverable today.

## The `FakeModelManager` harness

`plugin/src/test/java/io/github/hakjuoh/protege_mcp/tools/FakeModelManager.java` is a `Proxy`-based test double for
`org.protege.editor.owl.model.OWLModelManager`, backed by a real in-memory `OWLOntology`. It
implements only what the pure tool cores actually call — data factory, active ontology, a
signature-backed entity finder, and short-form rendering — and **throws
`UnsupportedOperationException` for everything else** (expression-checker factory, reasoner manager,
workspace). Tests that need a deliberate Protégé “None” selection opt into a purpose-built wrapper
with a reasoner manager but no current factory. This lets the many `mm`-taking tool helpers be tested for their full-IRI / declared-entity
operand paths (e.g. all ~38 `Axioms` axiom types), while any stray dependence on the live runtime
fails loudly instead of silently NPE-ing.

```java
OWLModelManager mm = FakeModelManager.empty();     // fresh empty ontology
OWLModelManager mm = FakeModelManager.over(ont);   // over a hand-built ontology
```

It is package-private to `io.github.hakjuoh.protege_mcp.tools`, so only tests in that package can use it.

## Seams extracted for testability

The following were previously gated behind a live Protégé/GUI runtime. Each got a **behavior-preserving
seam** (a package-private overload / injected collaborator / extracted pure helper) so its decision
logic is now exercised headless. Public entry points are unchanged; production wiring still uses the
real collaborator.

| Class | Seam added | Test |
| --- | --- | --- |
| `OntologyAccess` | package-private `EdtGateway` interface + `OntologyAccess(kit, timeout, EdtGateway)` ctor — the EDT fast-path / async / timeout / post-timeout-cancellation / exception logic is now driven by an injected gateway | `OntologyAccessSeamTest` |
| `McpConfig` | package-private `load(Preferences)` / `regenerateToken(Preferences)` — defaults + blank-token minting tested against a `Proxy` `Preferences` | `McpConfigSeamTest` |
| `CliSupport` | package-private `resolveLoginShell(String)` + `loginShellWrap(cmd, osName, shellEnv)` — OS branch, shell fallback and argv quoting are now env-independent | `CliSupportSeamTest` |
| `ReasonerTools` | reasoner-injected cores `unsatisfiableClasses/inferredRelation/explainEntailment/dlQuery` (+ `structuralExplanation`/`relatedAssertedAxioms` made package-private) — driven by an OWL API `StructuralReasoner` | `ReasonerToolsSeamTest` |
| `ValidationTools` | reasoner-injected `reasonerVerdict(mm, reasoner, limit)` | `ValidationToolsReasonerSeamTest` |
| `SparqlTools` | reasoner-injected `snapshot(mm, reasoner, includeInferred)` — inferred-axiom materialisation tested with a `StructuralReasoner` | `SparqlToolsSeamTest` |
| `IsolatedValidationSnapshot` | one private loaded-closure copy + explicit-closure structural/governance/SPARQL seams; read-only captured-rendering adapter avoids live Protégé access off the EDT | `IsolatedValidationSnapshotTest` |
| `ui` pure logic | extracted `ServerViewText` (mask / date / connect-command) and `ChatText` (usage formatting / pasted-text heuristic / image classification); the Swing classes delegate | `ServerViewTextTest`, `ChatTextTest` |
| `Tools.tryManchesterClassExpression` | widened to package-private — the OWL API (full-IRI) Manchester path is covered; bare-name resolution still needs Protégé's expression checker | `ManchesterClassExpressionSeamTest` |

## Outside the headless unit suite (integration territory)

The weekly and release workflows run the built bundle in Protégé 5.6.6 under Xvfb. That gate covers
bundle activation, authenticated HTTP MCP, two live windows and session pinning, an EDT-backed write plus
one-step Undo, HermiT classification/explanation, and application/broker shutdown. The remaining
boundaries below are either covered only at that release level or remain visual/manual:

- `McpServerHook.initialise/dispose` — OSGi `EditorKitHook` background start/stop/promote thread
  coordination; exercised by the live harness rather than seamed into unit tests.
- `EmbeddedClassificationWaiter.runAndWait` with a *live* classification (`classifyAsynchronously`) —
  exercised with HermiT by the live harness; the waiter's coordination logic is also tested via the
  EDT-gateway seam with proxy managers.
- `ReasonerTools.get_explanations` for the *explainable* axiom types — the clarkparsia justification
  search is exercised with a two-axiom HermiT justification by the live harness; edge cases remain in
  the headless reasoner and structural-fallback tests.
- `ui/*` component wiring (`ChatView`/`McpServerView`/panels) — Swing/AWT construction throws
  `HeadlessException`; only the extracted pure helpers are unit-tested.

## Suspected production issues — resolved (2026-07-01)

The three latent issues the characterization tests surfaced were reviewed and resolved:

1. **`OAuthStore.isValidAccessToken` honoured an orphaned token** (the `return true` sat *outside* the
   `if (c != null)` guard). **Fixed — fail-closed:** a token is now valid only while its owning client
   record exists (the `return true` moved inside the guard). This aligns with the revoke/evict design
   (both drop a client together with its tokens) and, since a token never outlives its client in normal
   operation, never affects legitimate flows — it only rejects tokens from corrupted persisted state.
   Pinned by `isValidAccessTokenFalseWhenClientMissing`.
2. **`OAuthStore.client(null)` / `consumeAuthCode(null)` / `refresh(null)` threw `NullPointerException`.**
   **Fixed — null-guarded** to return `null`, matching each method's documented "unknown → null"
   contract. Reachable via a malformed `POST /oauth/token` (omitting `code` / `refresh_token`), which
   now yields a clean `invalid_grant` 400 instead of a 500.
3. **`OAuthMetadataServlet` on a null request URI.** **Not a bug** — `HttpServletRequest.getRequestURI()`
   is non-null by the servlet contract for any served request, so this is unreachable through Jetty;
   production left unchanged.

Non-bugs worth knowing (plan guesses that were wrong; tests assert the real behaviour): the MCP SDK
builders throw `IllegalArgumentException` (not `NPE`) on null/empty name; `ToolCatalog.buildAll(null)`
does **not** NPE (lambdas defer the dereference); `ChatView.enqueue` does **not** no-op on empty text
(the guard lives in `append`).
