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
| [Tools](https://hakjuoh.github.io/protege-mcp/tools/) | All 117 tools by category. |
| [Prompts](https://hakjuoh.github.io/protege-mcp/prompts/) | The 14 guided workflows available to MCP clients. |
| [Headless CLI](https://hakjuoh.github.io/protege-mcp/cli.html) | Run policy validation, full project QC, parallel test suites, single-run multi-format reports, releases, diffs, and the 48-tool stdio MCP server without Protégé. |
| [Ontology CI](https://hakjuoh.github.io/protege-mcp/ci.html) | Gate ontology PRs with the reusable, fork-safe workflow: full project QC, parallel suites, JSON/JUnit/SARIF/Markdown evidence, and diff annotations. |
| [Project policy & QC](https://hakjuoh.github.io/protege-mcp/project-policy.html) | Policy v1/v2/v3 discovery and validation, `general`/`obo`/`iof` presets, workspace membership, fingerprints, persisted QC assets, examples, and strict gate semantics. |
| [RO-Crate & RDFC](https://hakjuoh.github.io/protege-mcp/interoperability/) | Package portable project metadata and produce a canonical RDF dataset identity. |
| [Commercial platforms](https://hakjuoh.github.io/protege-mcp/commercial-platforms.html) | The supported exchange boundary, product-specific caveats, and requirements for future connectors. |
| [Contributing](https://hakjuoh.github.io/protege-mcp/contributing.html) | Build from source, run the tests, and add a tool. |
| [Performance tests](https://hakjuoh.github.io/protege-mcp/performance.html) | Versioned representative fixtures, regression budgets, and the opt-in benchmark command. |
| [Live integration test](https://hakjuoh.github.io/protege-mcp/smoke-test.html) | Automated real-Protégé release gate and the platform packaging checklist. |
| [Versioning & releases](https://hakjuoh.github.io/protege-mcp/versioning.html) · [Changelog](https://hakjuoh.github.io/protege-mcp/changelog.html) | The release scheme and notes for every version. |

## Highlights

- **117 structured tools + 14 guided prompts** over the live, active ontology — explore, edit, curate,
  govern, extract modules, run SWRL rules, SPARQL and SHACL, compile templates, triage SSSOM candidates, and reason.
- **0.8.5 release capabilities** — policy preset registry (`general`, `obo`, `iof`), generalized positive &
  negative `validation.test_suites` (up to 256 suites), `competency_questions.suites[]`, `--parallel N`, and
  single-run multi-format CLI output (`--output-json`, `--output-junit`, `--output-sarif`, `--output-markdown`)
  with updated reusable CI workflows; CQ scoping/lifecycle (`suite`, `status`, `tags`, `check_coverage`) and
  **48-tool** headless stdio parity (`add_competency_question`, `list_competency_questions`,
  `remove_competency_question`); in-place batch `search_entities` (`queries[]`, `include_definitions`, `domain`,
  `range`) and `get_entity_context` (`entities[]`, `include_logical_renderings`, `include_visual_metadata`) with
  Manchester/semi-formal/FOL renderings; modeling pattern extraction (`summarize_ontology` `include_patterns`),
  8 deterministic modeling-quality smells (`validate_ontology` `include_quality_smells`), root-cause / derivation
  / repair-candidate reasoning diagnostics, upper-ontology framework-conflict detection (`inspect_imports`
  `check_framework_conflicts`), and `external_mappings` / `dependent_modules` / `include_inferred` impact analysis;
  reasoner-backed SSSOM conflict detection + `mint_and_map` triage, incremental/reconciled `grounding_signals`,
  release-bundle `reindex-delta.json` hand-off, ROBOT `>A`/`>AT`/`>AL`/`>AI`/`DOMAIN`/`RANGE`/`CHARACTERISTIC`
  template directives, and `IndustryPortal`/`MatPortal` OntoPortal presets.
- **0.8.4 release capabilities** — isolated external-matcher SSSOM triage (`stage_mapping_candidates`,
  `preview_mapping_triage`, `commit_mapping_triage`, `triage_mappings` prompt) and authoring enhancements
  (`update_mapping`, `update_mapping_set_metadata`, `extract_mappings_from_ontology`) with offline schema-drift
  verification; dynamic per-session `tool-profile` negotiation without restarts (`?tool_profile=`,
  `X-Protege-Tool-Profile`, `initialize._meta.tool_profile`) plus UI task presets
  and Java 17+ / OSGi startup diagnostics; 45-tool headless stdio parity (`semantic_diff`, SSSOM triage &
  authoring, `run_competency_questions`, `export_grounding_signals`); negative `conflict_suites`, dual
  `graph_mode` + AES-256-GCM entailment caching, `--obfuscate` QC/CQ reporting, GraphRAG `get_entity_context`
  (`include_siblings`, `depth=2`), and `protege-mcp-cli diff --mode` / `validate --graph-mode --obfuscate`;
  template ABox ETL boundary diagnostics; and an offline stdio evaluation suite + `alignment_pipeline` fixture under `evaluation/`.
- **0.8.3 release capabilities** — `close_ontology` & `load_ontology(reload=true, force=...)` workspace
  lifecycle controls, selectable MCP tool profiles (`full`, `authoring`, `qc-only`, `read-only`), 36-tool
  headless stdio parity (`serve --transport stdio --tool-profile`), `validate_ontology` profile/guidance/batch
  hints, `summarize_ontology` structural quality metrics, reasoner-backed `query_lang="dl"` CQs with
  provenance fields, and `author_definition_qc` / `audit_axioms_aba` workflow prompts.
- **0.8.2 release capabilities** — deterministic ROBOT (1.9 TSV/CSV) and OTTR (1.0 stOTTR/tabular subset)
  template inspection, compilation, and change-set preview; interactive Ontology Assistant approvals,
  target-scoped temporary grants, and `ask_user_choice` prompts; and an in-Protégé Project Policy Editor.
- **0.8.0 release capabilities** — governed SSSOM mappings, external-term reuse proposals, exact reasoner
  capability reports, preview-first inference materialization, and bounded asynchronous jobs.
- **Enforced project boundaries** (`0.6.1`) — direct paths are confined to the canonical project root
  with request-scoped filesystem capabilities, policy network/import controls block unapproved fetches,
  locked-import checksums are automatic gates, and verified rollback rejects a failing delta before it
  reaches the live ontology.
- **Capability-gated execution** — all 117 tools declare and enforce ontology, release, filesystem, network,
  and server capabilities from the propagated principal. Built-in Ontology Assistant turns receive short-lived,
  least-privilege ephemeral credentials bounded to the turn's read/write/external-term settings.
- **Attributable local operations** — every authorized, denied, successful, and failed tool call is
  written to a rotated owner-only stream without tokens, prompts, attachments, or ontology content;
  `export_audit_log` produces an explicitly confirmed, project-contained review artifact.
- **One endpoint, any number of windows** (`0.5.0`) — a shared **broker** owns the configured port
  across every Protégé window and instance and routes each MCP session to a live window, so one fixed
  URL (`http://127.0.0.1:8123/mcp`) always works.
- **Safe, testable authoring** (`0.4.0`, strengthened in `0.6.1`) — `apply_changes
  verify=report|rollback` runs the isolated project/change-set gate before commit; a re-runnable
  **competency-question suite** and SPARQL **invariants** (`verify_ontology`) catch regressions; a single
  **`run_qc_suite`** gate rolls up reasoner + profile + structural + invariants + CQ checks; and
  `search_entities` ranks policy-configured RDFS/SKOS/OBO preferred labels and synonyms, explains each
  match/collision, and keeps fuzzy/synonym reuse review-only so an assistant grounds a term before minting.
- **Reproducible project QC** (`0.6.0`) — discover and validate a checked-in policy, fingerprint the active
  ontology and loaded imports, resolve persisted invariant/CQ/multi-SHACL assets inside a confined project
  root, and run reasoner/profile/structural/governance/invariant/CQ/SHACL checks over one isolated snapshot
  with distinct `pass` / policy `fail` / execution `error` outcomes. The selected reasoner's exact Protégé
  configuration is preserved without classifying or mutating the live reasoner.
- **Portable project identity** (`0.6.0`) — validate RO-Crate 1.0–1.3 metadata and report a W3C
  RDFC-1.0 + SHA-256 identity for the asserted root RDF dataset, separately from the editor revision
  fingerprint and imported-artifact checksums.
- **Import integrity inspection** (`0.6.0`) — inspect deterministic direct/transitive import graphs,
  missing documents, cycles, source locations, and version conflicts; document loads keep the compatible
  warning default and support strict `missing_imports=error` for project/release workflows.
- **Edits are GUI-visible and undoable** — every edit goes through Protégé's shared `OWLModelManager`,
  so it appears in the editor immediately and joins the **Edit ▸ Undo** stack.
- **Safe by default** — a local server bound to loopback (`127.0.0.1`) with `Host` and `Origin` validation
  (DNS-rebinding and cross-origin browser protection), an opt-in **static bearer token** for shared
  multi-user machines (automatically enforced on non-loopback binds), plus optional **read-only** mode
  and **confirm-each-write**.
- **In-app Ontology Assistant** — chat that drives your existing `claude`, `codex`, `agy`, or `opencode` CLI
  back into the server with one short-lived, attributable credential per turn instead of the static admin token;
  **no API key is stored by Protégé**.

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
policy/full-QC validation, deterministic import locks, verified releases, asserted/manifest-backed diff,
and a bounded project-confined MCP server via `serve --transport stdio --project FILE`, all without a
Protégé installation. A fork-safe reusable CI pair applies the base branch's trusted policy to candidate
ontology bytes and preserves JSON/JUnit/SARIF/release-checksum evidence. See [Ontology CI](https://hakjuoh.github.io/protege-mcp/ci.html) and the
[Contributing guide](https://hakjuoh.github.io/protege-mcp/contributing.html) for project layout and how
to add a tool.

## License

The software is licensed under the [BSD 2-Clause License](LICENSE).
