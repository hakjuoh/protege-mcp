---
title: Live smoke test
parent: Contributing
nav_order: 2
---

# Live smoke test (Protégé + MCP)

The unit tests (`mvn test`) cover the tool cores in isolation, and `ToolPipelineTest` chains them
end-to-end **headlessly** (load → edit → validate → govern → diff → SPARQL) so a cross-tool regression
fails in CI. The weekly and release workflows also run `scripts/live-integration/run.sh` under Xvfb
against a checksum-pinned Protégé 5.6.6 distribution and an explicit Java 17+ runtime. That harness
requires the built OSGi bundle to become active before it tests the static-token endpoint, two live
windows and session pinning, an EDT-backed write with exactly one Undo transaction, HermiT
classification and explanation, and final application/broker shutdown. Its JSON result and
runtime logs are uploaded as workflow artifacts.

For full automated test-suite coverage, see [`TESTING.md`](https://github.com/hakjuoh/protege-mcp/blob/main/TESTING.md).
The short checklist below covers platform packaging, visual responsiveness, OAuth consent, and live
desktop interactions that the bounded Linux harness cannot observe directly. Run it against the built
`v{{ site.version }}` jar before publishing a release.

## Automated Linux harness

After building the bundle, run the same gate locally on a Linux host with Xvfb, Python 3, `curl`, and
`unzip`:

```bash
mvn -B -pl plugin -am -DskipTests package
xvfb-run --auto-servernum bash scripts/live-integration/run.sh
```

The Protégé download URL and SHA-256 are fixed in the script. Set `PROTEGE_ARCHIVE` to reuse a local
copy; checksum verification still applies. Evidence is written to `plugin/target/live-integration/`.

## Platform packaging check

For each release candidate on macOS and Windows:

1. Install the native Protégé 5.6.6 package, replace any older copy of the plugin jar, and confirm the
   operating system's signature, quarantine, or SmartScreen flow does not hide or duplicate the jar.
2. Launch with `PROTEGE_JAVA_HOME` pointing to Java 17+, confirm **MCP Server** becomes live, and perform
   one authenticated read, one GUI-visible edit/Undo, and one HermiT classification.
3. Open a second window and instance, confirm session routing stays on its original ontology, then quit
   every instance and confirm the broker and configured port are released.

## Setup

1. `mvn clean package` and copy `plugin/target/protege-mcp-{{ site.version }}.jar` into
   `/Applications/Protégé.app/Contents/plugins/` (replace the older versioned jar — keep exactly one).
2. Launch Protégé on a **Java 17+** JVM (`PROTEGE_JAVA_HOME`), open the **MCP Server** view, and
   **Start** the server. Note the bound URL and bearer token.
3. Point an MCP client at it or open the in-app **Ontology Assistant** tab.

## Release-candidate live flow

Each step should return structured JSON with no error and stay synchronized with the Protégé GUI:

| # | Check | Expect |
| --- | --- | --- |
| 1 | `get_ontology_context` & `summarize_ontology(include_patterns=true)` | Signature counts, imports, prefixes, reasoner state, and `modeling_patterns`. |
| 2 | `validate_ontology(include_quality_smells=true)` & `inspect_imports(check_framework_conflicts=true)` | Built-in checks + 28 opt-in smells in `checks[]`; OWL 2 graph & URI-authority framework analysis. |
| 3 | `preview_change_set` → `analyze_change_impact(change_set_id=..., include_inferred=true)` → `commit_change_set` | Isolated preflight runs cleanly under Felix OSGi (no proxy visibility errors); commit creates one **Edit ▸ Undo** entry and updates the GUI immediately. |
| 4 | Refactoring macro with `preview=true` (`rename_entity`, `delete_entity`, `move_class`, or `deprecate_entity`) | Returns cached `change_set_id`, `base_revision`, `preflight`, and `committable` without mutating; commits atomically via `commit_change_set`. |
| 5 | `run_reasoner`, `get_unsatisfiable_classes(classify_root_causes=true)`, `get_explanations(include_derivation_steps=true, include_repair_candidates=true)` | Reasoner classifies cleanly; root-cause, derivation-step, and minimal hitting-set repair diagnostics return without UI stalls. |
| 6 | `run_project_qc` & `run_release_gate` (on a policy-backed project) | Isolated snapshot runs every required stage (`reasoner`, `profile`, `rules`, `structural`, `governance`, `interoperability`, plus configured `invariants`/`shacl`/`cqs`) and returns a deterministic gate. |
| 7 | Safety gates: toggle **Read-only** and **Confirm each write** in **Settings ▸ MCP** | Read-only refuses writes (`preview=true` still works); confirm-each-write prompts inline in Ontology Assistant or via dialog and respects deny/approve. |
| 8 | Multi-window session pinning & clean shutdown | Second Protégé window does not hijack an existing MCP session; quitting releases the broker and port. |
