---
title: Headless CLI
nav_order: 9
has_children: true
---

# Headless CLI
{: .no_toc }

Version {{ site.version }} ships a separately tested Java 17 artifact,
`protege-mcp-cli-<version>-all.jar`. It embeds OWLAPI, contains no Protégé editor classes, and does not
need a local Maven repository after download. The existing `protege-mcp-<version>.jar` remains the
Protégé OSGi plugin and is not a standalone launcher.
{: .fs-6 .fw-300 }

## Commands

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar --version
java -jar protege-mcp-cli-{{ site.version }}-all.jar --help
java -jar protege-mcp-cli-{{ site.version }}-all.jar validate-policy --project .protege-mcp/project.yaml [--no-network] [--no-external]
java -jar protege-mcp-cli-{{ site.version }}-all.jar validate --project .protege-mcp/project.yaml [--format json|markdown|junit|sarif] [--output-json FILE] [--output-junit FILE] [--output-sarif FILE] [--output-markdown FILE] [--parallel N] [--graph-mode auto|asserted|entailed|both] [--obfuscate] [--no-network] [--no-external]
java -jar protege-mcp-cli-{{ site.version }}-all.jar imports lock --project .protege-mcp/project.yaml [--dry-run] [--output FILE] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar release --project .protege-mcp/project.yaml [--dry-run] [--output DIR] [--baseline MANIFEST] [--created-at UTC] [--include-grounding-signals] [--limit N] [--no-network] [--no-external]
java -jar protege-mcp-cli-{{ site.version }}-all.jar diff --left previous.ttl --right current.ttl [--mode asserted|inferred|both] [--include-imports] [--policy FILE] [--limit N] [--timeout-ms MS] [--check] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar template inspect --source FILE --project FILE [--format auto|robot|ottr|pattern_ir] [--library FILE] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar template compile --source FILE --project FILE [--format auto|robot|ottr|pattern_ir] [--library FILE] [--output FILE] [--limit N] [--dry-run] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar template export --project FILE --format robot|ottr|pattern_ir [--source FILE] [--output FILE] [--dry-run] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar export-grounding-signals --project .protege-mcp/project.yaml [--output FILE] [--dry-run] [--overwrite] [--expected-target-digest SHA] [--format json|jsonl] [--since-sequence N] [--since-export-digest SHA] [--signal-type TYPE] [--reconcile-active] [--no-network]
java -jar protege-mcp-cli-{{ site.version }}-all.jar serve --transport stdio --project .protege-mcp/project.yaml [--capabilities CAP,...] [--tool-profile full|authoring|qc-only|read-only]
```

`validate-policy` prints the resolved path/root, canonical policy digest, `plugin_version` (the authored plugin version range), and structured validation issues as JSON.
It validates syntax, semantic references, and local assets; installed Protégé reasoner
availability is deliberately deferred to the adapter that executes project QC. `--no-external` refuses
even a policy that would otherwise grant external paths, and `--no-network` records the headless runtime's
fixed offline posture in the result.

`validate` captures the policy, root ontology, complete local import closure, and validation assets in an
offline snapshot, then runs the policy's required subset of the same ordered project-QC stages used
by the plugin: interoperability, reasoner, profile, governance, structural, invariants, competency
questions, SHACL, and the `provider_evidence` stage. Provider networking is intentionally unavailable
headlessly, so requiring that stage returns `provider_evidence_unavailable` and `gate=error`. The
shaded executable includes HermiT; its legacy JAutomata runtime is replaced by maintained AutomataLib.
One classification is shared across inference-dependent stages, required missing/malformed assets fail
closed, source drift is rejected, and reports contain project-relative paths. JSON is the default;
Markdown, JUnit, and SARIF are also supported. `--graph-mode` (`auto|asserted|entailed|both`) controls
whether CQs and SHACL evaluate asserted triples, reasoner-entailed triples, or both with inferred-only
deltas (optionally backed by the project-confined AES-256-GCM entailment cache when configured in
`project.yaml`); `--obfuscate` strips private ABox instance IRIs, literal values, raw rows, and local paths
across JSON, JUnit, and SARIF while preserving question IDs, verdicts, and aggregate counts.

The repository continuously executes one versioned ontology project through the plugin and headless
adapters and compares a committed machine-evidence record. It pins stage verdicts, finding identity,
semantic and closure fingerprints, HermiT identity, deterministic full-IRI/CURIE grounding, import-lock
bytes, release identity, and common portable artifact checksums. Surface-specific diagnostics may render
differently, but they cannot change the gate or portable identities.

`imports lock` captures the same offline closure and emits a deterministic version-1 lock candidate for
every resolved local import. `--dry-run` returns the complete candidate without writing. A write uses a
checksum-guarded sibling stage and guarded no-overwrite hard-link publication; replacing a lock preserves a
verified backup.
`--output` must remain within an existing directory under the project root. A policy-declared lock that
does not exist may be bootstrapped from local module/catalog mappings. When updating an existing lock,
its paths may be used only to discover local documents; its old checksums are not trusted and are replaced
with hashes of captured bytes. Imports must be beneath the output file's parent because lock entries cannot
contain absolute paths or `..`; moving `--output` into a child directory may therefore be invalid. An
alternate output does not change `imports.lockfile` in the policy, so later `validate` runs continue to use
the declared path. The command never fetches an import.

`release` captures one offline snapshot and runs the complete project-QC and release-only gates through
the shared headless core. It verifies the version IRI, local import provenance, fingerprint stability,
release-format round trip, optional baseline manifest and every artifact referenced by that baseline.
The resulting bundle contains the verified ontology, JSON/Markdown/JUnit/SARIF reports, optional asserted
baseline diff, RO-Crate metadata, and terminal `manifest.json` with checksums for every preceding artifact.

`--dry-run` computes the complete bundle with the deterministic `PREVIEW` timestamp, returns artifact
checksums plus bounded report/crate previews, and writes nothing. A committing run reads the UTC clock once
unless `--created-at` supplies an explicit reproducibility timestamp. `--output` overrides
`release.output_dir`; both are confined beneath the project root and require an existing parent directory.
Publication stages the entire tree in an owner-only sibling directory, rechecks every project and baseline
source plus the previous output identity, then atomically replaces the directory. A replacement preserves a
checksum-named backup whose project-relative path is returned. Gate failure, source drift, concurrent output
change, staged tampering, or a rename failure cannot expose a partially written bundle. `--baseline` may name
a project-relative manifest, including a manifest inside the directory being replaced; all of its artifact
paths, sizes, and hashes are verified before comparison.

`diff` privately loads both ontology documents and prints the structural/semantic categories shared with `semantic_diff`: headers/imports, entities, rename candidates, annotation changes, asserted axiom groups, conservative compatibility classification, and — with `--mode inferred` or `--mode both` — HermiT inferred subsumption/equivalence/module-ownership/stage deltas. When `--include-imports` is omitted, comparisons are asserted on the root document and never fetch an `owl:imports` target (every declared import is satisfied by one shared private empty placeholder and reported in `left_unresolved_imports` and `right_unresolved_imports`); with `--include-imports`, imports resolve strictly against confined local files without network access.

`--check` turns `diff` into a CI gate: it exits `1` when the compared ontologies differ under the active `--mode` and `0` otherwise. Without `--check`, `diff` always exits `0` regardless of differences.

Under `--format json`, `validate` and `release` emit structured JSON diagnostics on stdout (for example `imports_lock_verification_failed` / `imports_lock_missing` / `imports_lock_stale`) even when import-lock verification fails before normal stage completion.

`template inspect` parses an OTTR (stOTTR or tabular instance sheet, using the Lutra-conformant expander
and bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF standard library), ROBOT TSV/CSV, or Pattern IR template,
resolves prefixes and optional external `--library` definitions, and reports template structure, row/entity
counts, and source-located diagnostic findings.

`template compile` deterministically compiles an OTTR, ROBOT, or Pattern IR template into normalized
ontology change operations (`add`, `declaration`, `subclass_of`, `annotation_assertion`, etc.). When
`--output` is provided and `--dry-run` is not set, writes the operations artifact to disk with atomic safety.

`template export` deterministically serializes a Pattern IR bundle or ontology pattern extraction into
OTTR, ROBOT, or Pattern IR output (supporting cross-format conversion `ROBOT <-> Pattern IR <-> OTTR`).

`export-grounding-signals` exports deterministic, redacted, revision-bound JSON Lines training signals
recorded from mapping triage, reuse proposals, and class minting (`--dry-run` by default, or atomic write
to a project-confined `--output` path with optional `--overwrite` and `--expected-target-digest` CAS).

## Stdio MCP server

`serve --transport stdio` runs the shaded JAR as a standard newline-delimited MCP child process. It exposes
only the project-confined headless operations that share completed core services (**58 tools** under the default
`full` tool profile):

- `get_headless_capabilities`
- `validate_project_policy`
- `get_reasoner_capabilities`
- `validate_rules`
- `materialize_inferences`
- `commit_materialization`
- `list_mappings`
- `add_mapping`
- `update_mapping`
- `remove_mapping`
- `update_mapping_set_metadata`
- `extract_mappings_from_ontology`
- `import_sssom`
- `export_sssom`
- `validate_mappings`
- `stage_mapping_candidates`
- `preview_mapping_triage`
- `commit_mapping_triage`
- `export_ontology_template`
- `inspect_ontology_template`
- `preview_ontology_template`
- `run_project_qc`
- `verify_import_lock`
- `write_import_lock`
- `run_release_gate`
- `prepare_release`
- `export_audit_log`
- `export_grounding_signals`
- `load_ontology` (project-confined session workspace; offline only; supports `reload`, `force`, `missing_imports`, `lock_mode`)
- `get_active_ontology`
- `summarize_ontology`
- `get_ontology_context`
- `search_entities`
- `get_entity`
- `get_entity_context`
- `get_axioms_for_entity`
- `sparql_schema`
- `sparql_validate`
- `sparql_query`
- `run_reasoner`
- `get_unsatisfiable_classes`
- `get_explanations`
- `validate_ontology`
- `semantic_diff`
- `preview_change_set` (isolated private snapshot preview only; live/disk state is never mutated)
- `add_competency_question`
- `list_competency_questions`
- `remove_competency_question`
- `run_competency_questions`
- `analyze_cq_coverage`
- `scaffold_abox_fixture`
- `add_test_suite`
- `add_conflict_suite`
- `validate_fol_alignment`
- `diagnose_missing_inference`
- `simulate_framework_merge`
- `preview_bridge_module`
- `compile_bridge_module`

Call `get_headless_capabilities` to inspect the effective capability profile, active `tool_profile` (negotiated per session via `initialize._meta.tool_profile` or `capabilities.experimental["protege-mcp/tool-profile"]` within `--tool-profile` ceiling), protocol limits,
the supported set, and the exact live Protégé tool names that are unavailable in headless mode. GUI state, Swing widgets,
dialogs, live Protégé window switching, and live Undo/commit tools (`commit_change_set`, `apply_changes`, `save_ontology`,
`close_ontology`, etc.) are never simulated headlessly and remain omitted from `tools/list`.

The stdio server also advertises the MCP **prompts** and **resources** capabilities from the shared core catalog:

- **Prompts (`prompts/list`, `prompts/get`):** exposes the headless-applicable subset of guided workflows —
  `audit_ontology`, `author_sparql_query`, `author_competency_question`, `triage_mappings`, and
  `extract_ontology_patterns` — with identical expansions to the live server. Prompts whose primary workflow
  requires live-only Protégé editor, Undo, or commit tools (such as `add_subclass_safely`,
  `refactor_entity_safely`, `bootstrap_ontology`, `author_swrl_rule`, `author_definition_qc`, and
  `audit_axioms_aba`) are intentionally excluded from headless `prompts/list`.
- **Guide resources (`resources/list`, `resources/read`):** exposes all four static `text/markdown` workflow
  guides (`protege://guides/exploration`, `protege://guides/authoring`, `protege://guides/verification`, and
  `protege://guides/alignment-release`) with the same content as the live server. Note that the guides document
  the full catalog and therefore reference some live-only tools (such as `get_ui_context` and
  `commit_change_set`) that are absent from headless `tools/list`.

The process is always offline (`network="allow"` fails closed) and confines every caller-supplied document, baseline, and output
path beneath the fixed project root. `write_import_lock`, `prepare_release`, and `export_audit_log` default to `dry_run=true`;
an explicit false value uses the same checksum/drift/atomic-replacement safeguards as their CLI commands. `load_ontology` and
`preview_change_set` operate solely on the in-memory headless session workspace or isolated private snapshots without mutating
on-disk ontology files. The server serializes workspace operations within one session, rejects inbound JSON-RPC lines over
1 MiB and outbound lines over 8 MiB, and writes only protocol messages to stdout. Startup, configuration, and transport failures
go to stderr.

The one-shot `validate` command also runs the same bounded, non-executing SWRL validation over its captured
offline imports closure. JSON includes the bounded detail page plus summaries for every incompatible rule;
Markdown, JUnit, and SARIF include one finding for each such summary in the required `rules` stage. An
incompatible or incompletely covered rule set makes the command exit `1` even when the other project QC stages
pass. A rule-capture budget failure is still emitted in the requested format as `gate=error` and exits `3`.
Changing `reasoning.timeout_ms` changes the complete runtime identity but not the reviewed semantic capability
profile when every inference-relevant setting remains identical.

Stdio authentication is the operating system's child-process boundary. The default local profile contains
the exact capabilities needed by the fifty-eight supported tools, including `server:admin` for the fixed
`export_audit_log` operation, but it has no network or external-filesystem authority. `--capabilities`
can narrow it further with a comma- or whitespace-separated list of exact public scopes, and `--tool-profile`
restricts both `tools/list` and `tools/call` to a named workflow subset (`full` [default], `authoring`,
`qc-only`, or `read-only`; unknown profile identifiers fail closed), for example:

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar serve --transport stdio \
  --project .protege-mcp/project.yaml \
  --capabilities ontology:read,filesystem:project:read \
  --tool-profile qc-only
```

Capabilities never expand the fixed offline/project confinement. A read profile can validate policy, run QC,
verify a lock, and inspect the surface; lock writes and release operations are rejected before their handlers
run when their declared capabilities are absent.

### Diffing against a release manifest

Either `diff` operand may be a release `manifest.json` (a file whose JSON contains `manifest_version`)
instead of an ontology document:

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar diff --left releases/1.3.0/manifest.json --right ontology.ttl
```

A manifest is resolved to its **primary ontology artifact** — `artifacts[0]`, which a release manifest
always lists first — resolved relative to the manifest's own directory. Before any diff, the CLI:

- re-validates the artifact path for containment: an absolute path, a `..` escape above the manifest
  directory, or a symlink pointing outside it is refused; and
- verifies the artifact's `sha256` against the file on disk.

A path escape, a missing artifact, or a sha256 mismatch is reported as an execution error (exit `3`) so
a tampered or relocated release input is never silently diffed. On success the result gains a
`left_manifest`/`right_manifest` block with `version_iri`, `artifact_path`, and `sha256_verified`. A
plain ontology-file operand is unchanged.

### `--no-network`

The headless CLI performs no network access — project imports resolve only through project-confined local
module, catalog, and lock mappings, while asserted `diff` never dereferences imports. `--no-network` is
accepted on `validate`, `imports lock`, `release`, `diff`, `template inspect`, `template compile`, and
`export-grounding-signals` as a redundant affirmation of `network=deny` and is recorded in the output.

### `--no-external`

`validate-policy --no-external` applies an untrusted-CI filesystem constraint: external policy assets are
disabled before resolution, and a policy that enables `filesystem.allow_external_paths` receives an
`external_paths_forbidden` validation error. Headless `validate` and `release` are unconditionally
project-confined — their workspace capture enforces the same constraint with or without the flag, so a
policy granting external paths always yields the structured `external_paths_forbidden` result — and their
`--no-external` flags are recorded affirmations of that fixed posture. The authored policy/digest is
not rewritten. The reusable PR workflow always supplies the flag.

## Exit codes

- `0` — the command/gate passed. `--help` (also `-h`/`help`) and `--version` print to **stdout** and
  exit `0`.
- `1` — a validation/release gate failed: a clean, loaded, but non-passing result. `validate-policy`
  and `validate` return `1` for a policy that loaded and was fully evaluated (a canonical
  `policy_digest` was computed) but whose verdict is invalid, and `diff --check` returns `1` when the
  ontologies differ.
- `2` — a configuration or usage error: an unknown command or flag, a missing/unparseable/oversized
  policy that never reached evaluation, or a report format that is not available headlessly.
- `3` — an execution or infrastructure error: a document/workspace that could not be loaded, a required
  release stage that could not execute, source drift, unavailable verified release bytes, or a release
  manifest that failed integrity (path escape, missing artifact, or sha256 mismatch).

In `validate-policy` and `validate`, an invalid-but-loaded policy maps to exit `1` (with `policy_loaded: true`
and a canonical `policy_digest`), whereas a policy that could not be loaded or parsed exits `2` (with
`policy_loaded: false`, e.g., `policy_not_found`, `yaml_invalid`). `--help` prints usage to stdout and
exits `0`, and every JSON document ends with a trailing newline.

Release assets include SHA-256 sidecars, the project license, third-party notices, and a headless-compliance
bundle containing the GPL/LGPL texts, HermiT corresponding source JAR, and relinking instructions required
for the reasoner-bearing executable.

## Continuous integration

To gate pull requests in your own ontology repository with these commands, use the reusable
GitHub Actions workflow described on the [Ontology CI](ci.html) page. It downloads and verifies this
CLI with a fork-safe two-workflow architecture, validates the candidate policy, runs trusted full
project QC and a dry-run release preview, publishes the JSON/JUnit/SARIF evidence, reports the
asserted semantic diff, and annotates the PR.
