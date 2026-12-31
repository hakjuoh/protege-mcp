# Testing & method-level coverage

Tested source version: **`0.9.0`**.

This document describes the headless unit-test suite added to make the codebase safe to refactor
aggressively. Every pure/decision-making seam that can run without a live Protégé/OSGi/GUI runtime is
now pinned by method-level tests.

## Running the tests

```bash
mvn -o test          # runs the whole JUnit 5 suite (surefire), headless, offline-capable
mvn -o test -Dtest=UiContextToolsTest      # a single class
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

At the time of writing: **5,001 JUnit tests** (3,778 plugin, 107 standalone-CLI,
and 1,116 core tests), with zero failures/errors and five intentionally skipped tests (three opt-in performance
tests in plugin and two environment-gated tests in core), across `tools`, `prompts`, `contracts`, `template`,
`server`, `chat`, `config`, the pure helpers of `ui`, the headless CLI, and the extractable `ro_crate`
interoperability package. Coverage is measured by **JaCoCo** (`mvn verify`). The plugin's
`tools`/`server` layers, the core contract and headless service/catalog boundary, and the CLI
headless registry each have explicit regression floors; the EDT/subprocess-bound `ui`/`chat` surfaces are
intentionally not gated.

The count above comes from the current Surefire XML reports after a clean build. Seven dependency-free
Python contract tests additionally protect the live-integration MCP/SSE client; the weekly and release
workflows run them before launching Protégé.

## Real-ontology CLI validation

The shaded CLI is also exercised against immutable checkouts of two public ontology
repositories. Temporary policy/RO-Crate fixtures referenced the repositories' real module documents;
they were kept outside this worktree.

| Repository and commit | Policy/module validation | Asserted diff checks |
| --- | --- | --- |
| IOF ontology `ab98be6174234798a589f825994dd2aeb6fc8027` | `core/Core.rdf` and `supplychain/SupplyChain.rdf`; valid, 0 errors, 0 warnings | Core vs itself: identical, 0/0 entity and axiom changes (2 offline imports per side). Core vs SupplyChain: potentially breaking, +142/-131 entities, +1,396/-1,880 axioms (2/1 offline imports). |
| FIBO `f59157fe156e3d91b1c045222d0a7dc06b7d78a2` | `FND/Relations/Relations.rdf` and `FND/Arrangements/Arrangements.rdf`; valid, 0 errors, 0 warnings | Relations vs itself: identical, 0/0 entity and axiom changes (9 offline imports per side). Relations vs Arrangements: potentially breaking, +6/-42 entities, +12/-124 axioms (9/5 offline imports), with the expected anonymous-individual churn caveat. |

The CLI intentionally satisfies imports with a private empty placeholder for asserted-only diffs and
reports every omitted declaration. These unresolved-import counts therefore verify the offline/no-fetch
boundary rather than indicating an unnoticed partial load.

## Public-contract and policy-schema harnesses

- `PublicContractSnapshotTest` checks that the live MCP tool and prompt surface equals the golden of the
  version under development (`plugin/src/test/resources/contracts/v0.9.0-*.json`). 0.9.0 keeps no backward
  compatibility with earlier releases, so there are no historical baselines. The tool golden combines all MCP
  registration metadata and input schemas with the manual's documented result fields; the prompt golden also
  renders every template with deterministic sentinel arguments. Every tool and prompt must have exactly one
  documentation section. Regenerate the goldens after an intentional change with
  `-Dprotege.contract.snapshot.update=0.9.0 -Dprotege.contract.snapshot.overwrite=true`; an existing golden is
  never rewritten without the overwrite flag. `HeadlessContractSnapshotTest` does the same for the headless
  stdio surface (`core/src/test/resources/contracts/v0.9.0-headless-tools.json`, regenerated with
  `-Dprotege.headless.contract.snapshot.update=true`). Snapshots are canonical LF files on every platform.
- Every tool now advertises an output schema and the shared bounded error envelope (`error`, stable
  `code`, sanitized `message`, bounded `details`, and `retryable`). Legacy untyped tools in `UntypedOutputTools`
  may use the open success schema; every new registration must supply a typed output schema.
  `ToolSchemaValidatorTest` attacks the closed recursive schema dialect, and the live/headless adapters
  validate actual structured results against their precompiled advertised schema. The adapters rebuild
  structured and text content from one immutable canonical snapshot before returning it. Error tests cover
  deep immutability, nesting/size limits, authorization and audit outcome codes, filesystem and secret
  redaction, request-scoped secret canaries, and the retry-safe distinction between a queued EDT body
  that was cancelled and one whose mutation outcome is unknown.
- `ProjectPolicySchemaTest` validates the minimal, general-OWL, and OBO YAML examples against the packaged
  project-policy JSON Schema. Adversarial cases cover unknown/future fields, unsafe project roots, malformed
  identities/IRIs/dates/host allowlists and types, duplicate/unknown stages, invalid timeouts, and missing
  stage assets; RO-Crate gating is covered by the opt-in `interoperability.ro_crate` absent/present cases
  and `validate_catalog`-only import resolution.
- `ContractRecordsTest` round-trips the project/revision/finding/stage/gate records through Jackson and the
  packaged JSON Schema, then attacks missing/skipped/error stages, severity thresholds, duplicate stages,
  unknown/duplicate JSON fields, malformed fingerprints/non-canonical UUIDs, forged gate status/findings/
  counts, optional-stage semantics, and caller collection mutation.
- The project-QC runtime suite (`OntologyFingerprintsTest`, `ProjectPolicyLoaderTest`,
  `InvariantFilesTest`, `ProjectQcToolsTest`, plus strict-suite and multi-file SHACL cases) covers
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

Every regression test must actually distinguish the pre-fix defect rather than only exercising the
intended path. The following rules are therefore part of release readiness, not optional review style:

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

### Verification boundary matrix

Key runtime and contract boundaries are pinned by executable tests rather than review-only claims:

| Boundary | Evidence |
| --- | --- |
| Persisted invariant/CQ/SHACL assets and pass/fail/error aggregation | `ProjectQcToolsTest` plus the asset-backed live smoke flow in `docs/smoke-test.md` |
| Broker-to-backend principal trust | `BrokerWiredTest` and `BackendPrincipalTrustWiredTest` over real HTTP |
| Committed change-set to one-step Undo coupling | `ChangeSetCommitUndoCouplingTest` over Protégé's real `HistoryManager` |
| Governance waiver focus/rule scope and inclusive expiry | `PolicyGovernanceServiceTest` and adapter-level `PolicyGovernanceTest` |
| `run_project_qc` ad-hoc request controls and fail-closed stages | `QcSuiteToolsTest`, including a field-for-field control matrix |
| All 15 MCP prompt handlers | `PromptsTest` renders every registered handler with null, empty, and prompt-specific arguments |
| Reactor-layout release workflow | Release workflow plus the local no-publish CLI/bundle preview below |
| Import cycles and version conflicts | `ImportToolsTest` uses synthetic resolved cycles and two loaded versions |
| Catalog-only local import resolution and workspace drift | `ImportCatalogValidator` via `validate_catalog` / `write_catalog` tests, and `CrateDriftTest` / `ProjectCrateServiceTest` for crate drift |

The tests added to complete this matrix were mutation-checked: removing required-stage scheduling or
catalog containment makes its focused test fail.

The RO-Crate surface is covered by `GeneralRoCrateLifecycleTest` (standalone RO-Crate 1.0–1.3 CRUD,
detached roots, nested directories, offline SHACL profile checks, OWL vocabulary binding, ABox/SPARQL
`CONSTRUCT` projection, and active-ontology term validation), `RoCrateArchivePackagerTest` (deterministic
`.zip` and RFC 8493 BagIt-ZIP packaging and inspection), `SessionQcCacheTest` (in-session QC reuse and
`qc_mode` transitions), `CrateDriftTest` (count/version/hash/digest/QC/annotation drift and bound extra
ontologies), `ProjectCrateServiceTest` (generate/validate/write round-trip and symlink refusal),
`ProjectCrateGeneratorTest` / `CrateMetadataMappingTest` / `RoCrateExtensionValidationTest` (golden
fixtures, SPDX license catalog, FAIR academic metadata, and `ontology-project/0.9` validation),
`CrateToolsTest` (MCP `inspect_crate`, `manage_crate`, `validate_crate`), and `CrateCommandTest`
(CLI `crate inspect|validate|manage|generate`).

The SWRL authoring and OSGi plugin bridge surface is covered by `SwrlRuleTextParserAndBuilderTest`
(SWRL text syntax, `data_range` atoms, all eight SWRLAPI built-in libraries without shadowing declared
properties, built-in entity arguments, SQWRL ring syntax, default prefixes, and unambiguous
`rdfs:label`/`skos:prefLabel` fallback), `SwrlEnhancementsAndPluginBridgeTest` (`update_rule`, `dry_run`
validation and firing preview, `list_plugins`, `run_swrl_rules` with `draft_rules` and OWL 2 RL controls,
`run_sqwrl_query` including `list_queries`, `list_swrl_builtins`, missing-plugin metadata, cache reuse and
invalidation, and Drools warm-up idempotency), and `RuleValidationService` tests.

After `mvn clean verify`, reproduce the release-layout check locally without writing or publishing a
release:

```bash
CLI_JAR=$(find cli/target -maxdepth 1 -name 'protege-mcp-cli-*-all.jar' -print -quit)
java -jar "$CLI_JAR" release --project conformance/fixtures/v1/project.yaml \
  --dry-run --no-network --no-external
```

A pass reports `dry_run=true`, `created_at=PREVIEW`, `gate=pass`, and virtual release artifacts while
leaving the configured output directory absent.

## Testable architecture & extracted helpers

Core tool and UI logic is factored into focused, headless-testable helpers behind thin facades so most
behavior can be unit-tested without launching a Protégé GUI runtime:

- **`Tools` helpers** (`io.github.hakjuoh.protege_mcp.tools`): `ToolArgs`, `ToolResults`,
  `EntityResolver`, `EntityRendering`, `EntityJson`, and `AnnotationBuilder` keep argument parsing,
  entity resolution, rendering, and JSON serialization modular; tool metadata (descriptions, standard
  `ToolAnnotations`, and input schemas) lives in `mcp-catalog.json` resolved by `McpCatalog`.
- **`ToolCatalog`**: registers all tool providers from a single package-private `PROVIDERS` list shared
  with `ToolCatalogTest`.
- **Chat helpers** (`io.github.hakjuoh.protege_mcp.chat`): `AttachmentFileManager` (scratch-dir
  lifecycle), `ChatComposer` (placeholder matching and active-attachment filtering), `ChatModels`
  (provider/model preference mapping and label normalization), and `ChatText` / `ServerViewText` hold
  pure logic delegated to by the Swing views (`ChatView`, `McpServerView`).

## The `FakeModelManager` harness

`plugin/src/test/java/io/github/hakjuoh/protege_mcp/tools/FakeModelManager.java` is a `Proxy`-based test double for
`org.protege.editor.owl.model.OWLModelManager`, backed by a real in-memory `OWLOntology`. It
implements only what the pure tool cores actually call — data factory, active ontology, a
signature-backed entity finder, and short-form rendering — and **throws
`UnsupportedOperationException` for everything else** (expression-checker factory, reasoner manager,
workspace). Tests that need a deliberate Protégé “None” selection opt into a purpose-built wrapper
with a reasoner manager but no current factory. This lets the many `mm`-taking tool helpers be tested for their full-IRI / declared-entity
operand paths (e.g. all 39 `Axioms` axiom types, including `swrl_rule`), while any stray dependence on the live runtime
fails loudly instead of silently NPE-ing.

```java
OWLModelManager mm = FakeModelManager.empty();     // fresh empty ontology
OWLModelManager mm = FakeModelManager.over(ont);   // over a hand-built ontology
```

It is package-private to `io.github.hakjuoh.protege_mcp.tools`, so only tests in that package can use it.

## Headless test seams

Components that normally interact with a live Protégé/GUI runtime expose package-private seams
(overloads, injected collaborators, or pure helpers) so their decision logic is exercised headlessly
while production wiring uses the real collaborators:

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

## Contract invariants verified by characterization tests

The MCP SDK builders throw `IllegalArgumentException` (not `NPE`) on null/empty name;
`ToolCatalog.buildAll(null)` does **not** NPE (lambdas defer the dereference); `ChatView.enqueue` does
**not** no-op on empty text (the guard lives in `append`).
