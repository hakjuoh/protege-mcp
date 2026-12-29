# Protégé MCP

[![CI](https://github.com/hakjuoh/protege-mcp/actions/workflows/ci.yml/badge.svg)](https://github.com/hakjuoh/protege-mcp/actions/workflows/ci.yml)
[![Release](https://github.com/hakjuoh/protege-mcp/actions/workflows/release.yml/badge.svg)](https://github.com/hakjuoh/protege-mcp/actions/workflows/release.yml)
[![License: BSD-2-Clause](https://img.shields.io/badge/License-BSD%202--Clause-blue.svg)](LICENSE)

**Protégé MCP** is a plugin for **Protégé Desktop** that runs a local **MCP (Model Context Protocol)
server**. It gives MCP-compatible AI tools — such as **Claude Code**, **Codex**, **Antigravity**, and
**OpenCode** — live access to the ontology you have open in Protégé, so they can explore it and make edits
for you. It also ships an in-app **Ontology Assistant** chat that drives your own `claude` / `codex` /
`agy` / `opencode` CLI against the same server.

## 📖 Documentation

| Guide | What's inside |
| --- | --- |
| [Installation](https://hakjuoh.github.io/protege-mcp/installation.html) | Requirements (Java 17+), manual install, and *Check for plugins*. |
| [Connecting a client](https://hakjuoh.github.io/protege-mcp/connect/) | The server model (loopback zero-auth default, Host/Origin protection, optional static bearer token) + recipes for Claude, Cursor, VS Code & Copilot, OpenAI Codex, Google (Antigravity & Gemini CLI), OpenCode, Windsurf, Cline, OpenClaw, Hermes Agent, and Goose. |
| [Ontology Assistant](https://hakjuoh.github.io/protege-mcp/ontology-assistant.html) | The in-Protégé chat: what it is, attachments, privacy, settings. |
| [Tools](https://hakjuoh.github.io/protege-mcp/tools/) | All 118 tools by category. |
| [Prompts](https://hakjuoh.github.io/protege-mcp/prompts/) | The 15 guided workflows available to MCP clients. |
| [Headless CLI](https://hakjuoh.github.io/protege-mcp/cli.html) | Run policy validation, full project QC, parallel test suites, single-run multi-format reports, bidirectional template export/inspect/compile, RO-Crate inspect/manage/validate/generate, releases, diffs, and the 57-tool stdio MCP server without Protégé. |
| [Ontology CI](https://hakjuoh.github.io/protege-mcp/ci.html) | Gate ontology PRs with the reusable, fork-safe workflow: full project QC, parallel suites, JSON/JUnit/SARIF/Markdown evidence, and diff annotations. |
| [Project policy & QC](https://hakjuoh.github.io/protege-mcp/project-policy.html) | Policy discovery and validation, workspace membership, fingerprints, persisted QC assets, examples, and strict gate semantics. |
| [RO-Crate & RDFC](https://hakjuoh.github.io/protege-mcp/interoperability/) | General-purpose RO-Crate 1.0–1.3 authoring, OWL bridging, offline SHACL validation, ZIP/BagIt-ZIP packaging, and W3C RDFC-1.0 dataset identity. |
| [Commercial platforms](https://hakjuoh.github.io/protege-mcp/commercial-platforms.html) | The supported exchange boundary, product-specific caveats, and requirements for future connectors. |
| [Contributing](https://hakjuoh.github.io/protege-mcp/contributing.html) | Build from source, run the tests, and add a tool. |
| [Performance tests](https://hakjuoh.github.io/protege-mcp/performance.html) | Versioned representative fixtures, regression budgets, and the opt-in benchmark command. |
| [Live integration test](https://hakjuoh.github.io/protege-mcp/smoke-test.html) | Automated real-Protégé release gate and the platform packaging checklist. |
| [Versioning & releases](https://hakjuoh.github.io/protege-mcp/versioning.html) · [Changelog](https://hakjuoh.github.io/protege-mcp/changelog.html) | The release scheme and notes for every version. |

## Highlights

- **118 structured tools, 15 guided prompts, and 4 on-demand workflow guides** over the live, active
  ontology (plus **57 headless `stdio` tools**, 5 headless prompts, and 4 guide resources) — explore, inspect Protégé UI panels and selections,
  discover installed Protégé plugins, edit, bulk-refactor, audit modeling quality and FOL alignment, diagnose missing inferences, compile
  cross-framework bridges, author ABox fixtures and verification suites, author/dry-run/execute SWRL rules and SQWRL queries, run SPARQL 1.1 and
  SHACL, export and compile bidirectional templates, author/bridge/validate/archive RO-Crates, triage SSSOM mappings, and reason.
- **Full SWRL/SQWRL authoring & extensible Protégé OSGi plugin bridge** — SWRL text syntax, structured
  atoms (including `data_range`), transactional `swrl_rule` ChangeSets, all eight SWRLAPI built-in
  libraries (`swrlb:`, `temporal:`, `sqwrl:`, `swrlm:`, `swrlx:`, `tbox:`, `abox:`, `rbox:`), SQWRL
  collection ring syntax (`°`), opaque-ID label fallback, atomic `update_rule`, zero-mutation `dry_run`
  preflight and firing previews, and optional OSGi delegation to Protégé's `swrltab-plugin` / Drools
  (`list_plugins`, `run_swrl_rules` with `draft_rules` and OWL 2 RL control, `run_sqwrl_query`,
  `list_swrl_builtins`) with background Drools warm-up and revision-keyed caching.
- **General-purpose RO-Crate 1.0–1.3 & OWL bridge** — standalone and OWL-bridged `inspect_crate`,
  `manage_crate`, and `validate_crate` tools (plus `protege-mcp-cli crate inspect|manage|validate|generate`)
  supporting arbitrary `@context` extensions, multi-profile crates, detached roots, open `@graph` CRUD,
  nested directory trees with SHA-256 digests, offline SHACL profile validation, OWL vocabulary binding,
  ABox/SPARQL `CONSTRUCT` projection, `ontology-project/0.9` & `ontology-release/0.9` profiles with
  version-free `pmcp:` terms and SPDX/FAIR metadata, universal HTML previews, and deterministic `.zip`
  or RFC 8493 BagIt-ZIP archives.
- **Bidirectional ontology templates & pattern extraction** — standard **stOTTR** (`ottr`, Lutra-conformant
  expander verified 71/71 with bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF standard library) and **ROBOT**
  (`robot`, TSV/CSV) codecs across `export_ontology_template`, `inspect_ontology_template`,
  `preview_ontology_template`, the `extract_ontology_patterns` prompt, and
  `protege-mcp-cli template export|inspect|compile`.
- **Protégé menu parity, multi-module editing & UI context** — bulk IRI/entity renaming, axiom
  refactoring, annotation normalization, deprecation reference migration, cross-ontology axiom transfer
  and merge, workspace gathering, reasoner lifecycle/precomputed-inference controls, read-only Protégé
  UI tab/panel/selection/history/breadcrumb inspection (`get_ui_context`), and automatic clickable
  `protege://focus` Markdown entity links in Ontology Assistant transcripts.
- **Ontology-agnostic modeling quality, FOL, abduction & bridges** — 11 built-in structural checks +
  28 deterministic quality smells (`validate_ontology(include_quality_smells=true)`, `run_project_qc`),
  infix FOL & Common Logic (CLIF) alignment (`validate_fol_alignment`), isolated counter-model & what-if
  repair abduction (`diagnose_missing_inference`), cross-framework merge simulation & standalone OWL
  bridge compilation (`simulate_framework_merge`, `preview_bridge_module`, `compile_bridge_module`),
  TBox traceability (`analyze_cq_coverage`), and guided ABox/suite authoring (`scaffold_abox_fixture`,
  `add_test_suite`, `add_conflict_suite`).
- **Governed SSSOM 1.0 alignment & external terminology lookup** — isolated candidate triage
  (`stage_mapping_candidates`, `preview_mapping_triage`, `commit_mapping_triage`) with structural and
  reasoner-backed conflict checks, and read-only OLS4 / OntoPortal discovery (`search_external_terms`,
  `inspect_external_term` across BioPortal, AgroPortal, IndustryPortal, MatPortal, or custom endpoints).
- **Reproducible project policy & QC** — semver `plugin_version` policies with ontology-agnostic starter
  scaffolding and structured `policy_effects`, persisted positive/negative `test_suites`,
  ROBOT-compatible `.rq` SPARQL/DL competency questions, multi-SHACL shapes, parallel CLI validation with
  single-run JSON/JUnit/SARIF/Markdown output, `--graph-mode` and `--obfuscate` reporting, and opt-in
  RO-Crate metadata & W3C RDFC-1.0 dataset identity.
- **Enforced project boundaries & capability gating** — all 118 tools declare capabilities in
  `BuiltInTool`, confine direct paths below the canonical project root, block unapproved remote fetches,
  resolve local imports via OASIS `catalog-v001.xml`, support dynamic per-session `tool-profile` negotiation
  (`full`, `authoring`, `qc-only`, `read-only`) and `OutputSchemaProfile` wire scaling (`full`,
  `compact`, `off`), and record every call to a rotated owner-only audit stream (`export_audit_log`).
- **One endpoint, any number of windows** — a shared **broker** owns the configured port across every
  Protégé window and instance and routes each MCP session to a live window, so one fixed URL
  (`http://127.0.0.1:8123/mcp`) always works.
- **Edits are GUI-visible, previewable, and undoable** — preview-then-commit change sets
  (`preview_change_set` → `commit_change_set`) and `apply_changes verify=report|rollback` gate edits
  against an isolated snapshot before touching the live model; every committed model edit flows through
  Protégé's shared `OWLModelManager` and joins **Edit ▸ Undo**.
- **Safe by default** — binds loopback (`127.0.0.1`) with strict `Host` and `Origin` validation for a
  single user on their own desktop, enforces a **static bearer token** automatically on non-loopback
  binds, and supports server-wide **read-only** mode and **confirm-each-write**.
- **In-app Ontology Assistant** — chat tab and view that drives your existing `claude`, `codex`, `agy`,
  or `opencode` CLI back into the same MCP server with compact system instructions, on-demand guide
  resources, inline write confirmations, `ask_user_choice` cards, and the in-Protégé Project Policy
  Editor; **no API key is stored by Protégé**.

## Requirements

Protégé must run on **Java 17+** — the bundle is Java 17 bytecode and its OSGi manifest requires
`JavaSE 17`, so it will not load on Java 11. If Protégé ships a Java 11 runtime, point it at a 17+ JDK
via the `PROTEGE_JAVA_HOME` environment variable. See
[Installation → Requirements](https://hakjuoh.github.io/protege-mcp/installation.html#requirements).

## Install

1. Download `protege-mcp-<version>.jar` from the
   [latest release](https://github.com/hakjuoh/protege-mcp/releases/latest).
2. Drop it into Protégé's `plugins/` folder (keep only **one** such jar — the bundle is a singleton).
3. Restart Protégé on a Java 17+ JVM.

Prefer automatic discovery and updates? Use Protégé's **File ▸ Check for plugins**. Full instructions,
including per-OS plugin paths, are in the
[Installation guide](https://hakjuoh.github.io/protege-mcp/installation.html).

## Quick start

1. **Settings ▸ MCP** — configure and start the server (default `http://127.0.0.1:8123/mcp`). The **MCP
   Server** view shows the bound URL and bearer token.
2. Either **[connect an MCP client](https://hakjuoh.github.io/protege-mcp/connect/)** (Claude,
   Cursor, VS Code & Copilot, OpenAI Codex, Google Antigravity & Gemini CLI, OpenCode, Windsurf,
   Cline, OpenClaw, Hermes Agent, Goose) or open the **Ontology Assistant** tab and type a request —
   *"What classes are in this ontology?"*, then *"Create a class FooBar under Thing."*

## Building from source

Requires **Git**, **Apache Maven**, and a **JDK 17+**:

```bash
git clone https://github.com/hakjuoh/protege-mcp.git
cd protege-mcp
mvn clean package
```

The reactor produces `plugin/target/protege-mcp-<version>.jar` (the self-contained OSGi plugin) and
`cli/target/protege-mcp-cli-<version>-all.jar` (an executable headless Java 17 CLI). The CLI supports
policy/full-QC validation, OASIS `catalog-v001.xml` import resolution, verified releases, asserted/manifest-backed diff,
and a bounded project-confined MCP server via `serve --transport stdio --project FILE`, all without a
Protégé installation. A fork-safe reusable CI pair applies the base branch's trusted policy to candidate
ontology bytes and preserves JSON/JUnit/SARIF/release-checksum evidence. See [Ontology CI](https://hakjuoh.github.io/protege-mcp/ci.html) and the
[Contributing guide](https://hakjuoh.github.io/protege-mcp/contributing.html) for project layout and how
to add a tool.

## License

The software is licensed under the [BSD 2-Clause License](LICENSE).
