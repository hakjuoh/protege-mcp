---
title: Home
layout: home
nav_order: 1
description: "Protégé MCP — a Protégé Desktop plugin that runs a local MCP server and an in-app Ontology Assistant."
permalink: /
---

# Protégé MCP
{: .fs-9 }

Give AI tools live, gated access to the ontology you have open in **Protégé Desktop** — and chat with
an assistant that edits it for you, without ever leaving Protégé.
{: .fs-6 .fw-300 }

[Get started](installation.html){: .btn .btn-primary .fs-5 .mb-4 .mb-md-0 .mr-2 }
[View on GitHub](https://github.com/hakjuoh/protege-mcp){: .btn .fs-5 .mb-4 .mb-md-0 }

---

## What is Protégé MCP?

**Protégé MCP** is a plugin for [Protégé Desktop](https://protege.stanford.edu/) that runs a local
**MCP ([Model Context Protocol](https://modelcontextprotocol.io/)) server** inside Protégé. It exposes
the **live, active ontology** — the one you have open in the editor — to any MCP-compatible AI client,
so the client can *explore it and make edits for you* through **118 structured tools**, **15 guided
prompts**, and **4 on-demand workflow guide resources**.

Two ways to use it:

<div class="code-example" markdown="1">

**1. As an MCP server for an external client.**
Point [Claude](connect/claude.html) (Code & Desktop), [Codex](connect/codex.html),
[Antigravity & Gemini CLI](connect/antigravity.html), [Cursor](connect/cursor.html),
[VS Code & GitHub Copilot](connect/vs-code.html), [OpenCode](connect/opencode.html),
[Cline](connect/cline.html), [OpenClaw](connect/openclaw.html),
[Hermes Agent](connect/hermes.html), or [Goose](connect/goose.html) at
`http://127.0.0.1:8123/mcp` and it can read and edit your ontology.

**2. As an in-app assistant.**
The built-in [**Ontology Assistant**](ontology-assistant.html) chat tab drives a coding-agent CLI you
already have (Claude Code, Codex, Antigravity, or OpenCode) back into the same MCP server — so you get a conversational editor
*inside Protégé*, with no separate client to run.

</div>

Everything an AI client does flows through Protégé's own model manager, so:

- **Edits appear in the GUI immediately** and join the shared **Edit ▸ Undo** stack.
- **Safety gates apply to every write** — a **read-only** mode and a **confirm-each-write** prompt you
  control from **Settings ▸ MCP**.
- **The server is local and protected** — it binds to `127.0.0.1` by default with `Host` and `Origin`
  validation (no token needed on a single-user desktop), plus a static bearer token that is
  enforced automatically on non-loopback binds.

## Why use it?

- **Author faster in natural language.** "Create a class *Widget* under *Product* with a
  definition and label," or "find every class with no definition and propose fixes" — the assistant
  turns that into concrete, previewable axiom changes.
- **Stay in control.** Preview edits before they apply, gate or confirm every write, and undo anything
  with one keystroke. The AI can never escalate past the gates you set.
- **Reason, debug, and verify formally.** Run the reasoner, explain entailments and inconsistencies with
  causal derivation steps (`premise_steps` and derived intermediate conclusions) and Reiter HS-Tree
  minimal hitting-set repair plans, classify root vs. derived unsatisfiable classes (justification-based
  with SCC-aware structural fallback), diagnose missing inferences with isolated counter-model witnesses
  and what-if DL abduction (`diagnose_missing_inference`), verify infix FOL and Common Logic (CLIF)
  alignment against OWL (translating the OWL 2 DL fragment for reasoner equivalence/entailment checks and
  flagging beyond-OWL formulas via `validate_fol_alignment`), simulate cross-framework merges and compile
  standalone OWL bridge modules (`simulate_framework_merge`, `preview_bridge_module`,
  `compile_bridge_module`), and run read-only offline **SPARQL 1.1** queries
  (`SELECT`/`ASK`/`CONSTRUCT`/`DESCRIBE`, with per-ontology named graphs and `urn:protege-mcp:inferred`)
  over the active ontology and its imports — all through tools.
- **Reuse, ground, and materialize with evidence.** Batch-ground terms (`search_entities` `queries[]`,
  `get_entity_context` `entities[]` with full OWL 2 DL & SWRL logical renderings, `fol_style`, and inferred
  visual edges), govern SSSOM 1.0 mappings with reasoner-backed conflict checks and isolated triage,
  inspect OLS4 or experimental OntoPortal terms through BioPortal, AgroPortal, IndustryPortal, MatPortal,
  or custom compatible endpoints, validate SWRL rules against reviewed exact reasoner profiles, preview bounded
  inferences, and run cancellable owner-scoped jobs where the live plugin supports them.
- **Govern your project.** Audit modelling patterns (`SubClassOf`, `EquivalentClasses`, `twin_patterns[]`,
  `variable_filler_patterns`, `composite_class_profiles`), **11 built-in structural checks + 28 opt-in
  deterministic quality smells** via `validate_ontology(include_quality_smells=true)` and `run_project_qc` (see
  [QC checks & smells](tools/qc-checks.html)), and **project-governance policy** (`plugin_version: ">=0.9.0"`,
  ontology-agnostic scaffolding; OWL 2 profile conformance, IRI policy, required annotations,
  module ownership / import layering, structured `policy_effects`, and
  `validation.structural.include_quality_smells` / `disabled` / `severity_overrides` parity), scaffold ABox
  fixtures and positive/negative test suites (`scaffold_abox_fixture`, `add_test_suite`, `add_conflict_suite`),
  audit TBox signature and logical axiom coverage (`analyze_cq_coverage`), run invariants, scoped CQs, SHACL,
  and persisted suites in parallel with single-run JSON/JUnit/SARIF/Markdown output, and distinguish a
  validation failure from a check that could not run.
- **Enforce project boundaries.** Policy-relative paths stay below the canonical project root, remote
  documents/imports require explicit network policy and capability, and OASIS `catalog-v001.xml`
  mappings keep local import closures reproducible offline.
- **Author, dry-run & execute SWRL rules and SQWRL queries.** Write SWRL rules in text syntax or
  structured atoms (including `data_range`, `swrl_rule` ChangeSets, all eight SWRLAPI built-in
  libraries, SQWRL ring syntax `°`, and single-quoted labels for opaque-ID ontologies), validate rules
  statically or update them atomically with `update_rule`, and—when Protégé's `swrltab-plugin` /
  Drools is installed—preview pure inference deltas (`dry_run=true`, `draft_rules`) and delegate rule
  execution, SQWRL queries, and built-in discovery through the extensible OSGi plugin bridge
  (`list_plugins`, `run_swrl_rules`, `run_sqwrl_query`, `list_swrl_builtins`).
- **Package any RO-Crate 1.0–1.3 and compute portable RDFC identity.** Author, inspect, validate
  (including offline SHACL profile shapes and OWL term checks), and package standalone or OWL-bridged
  RO-Crates (`inspect_crate`, `manage_crate`, `validate_crate`) as `.zip` or RFC 8493 BagIt-ZIP
  archives — with or without `.protege-mcp/project.yaml` — and opt into `interoperability` for
  `ontology-project/0.9` / `ontology-release/0.9` profiles and W3C RDFC-1.0 root-dataset identity.
- **Author and export bidirectional ontology templates.** Export, inspect, and preview **stOTTR** (Lutra-conformant expander with bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF library) and **ROBOT** templates (`export_ontology_template`, `inspect_ontology_template`, `preview_ontology_template` + `extract_ontology_patterns` prompt) through the same isolated preflight gates and atomic commits with Undo/Redo in both Protégé and headless `stdio` sessions, plus one-shot `inspect`/`preview`/`compile`/`apply`/`export` commands in the standalone CLI.
- **Inspect Protégé UI context and navigate with one click.** Read active/open/last-working tabs, visible panels (`Asserted`/`Inferred`), current & recent selections, and breadcrumb trails with `get_ui_context`, click automatically linkified entity mentions in Ontology Assistant transcripts to jump straight to them in Protégé, edit `.protege-mcp/project.yaml` in the Project Policy Editor, and respond to inline write confirmations and `ask_user_choice` prompts.
- **No LLM API key stored by Protégé.** The Ontology Assistant reuses your existing CLI login — no AI
  provider key is kept in the plugin (optional OntoPortal registry API keys, if configured, stay in
  an owner-only local store).

## Quick start

1. [**Install**](installation.html) the plugin (drop the jar into Protégé's `plugins/` folder, or use
   *File ▸ Check for plugins*). Protégé must run on **Java 17+**.
2. Open the **MCP Server** view, start the server, and note the URL (`http://127.0.0.1:8123/mcp`).
3. Either [**connect an external client**](connect/) or open the [**Ontology Assistant**](ontology-assistant.html)
   tab and type a request.

## Documentation map

| Section | What's inside |
| --- | --- |
| [Installation](installation.html) | Requirements (Java 17+), manual install, and *Check for plugins*. |
| [Connecting a client](connect/) | The server model (loopback zero-auth default, Host/Origin protection, optional static bearer token) and recipes for Claude, Codex, Antigravity & Gemini CLI, Cursor, VS Code & Copilot, OpenCode, Cline, OpenClaw, Hermes Agent, and Goose. |
| [Ontology Assistant](ontology-assistant.html) | The in-Protégé chat: what it is, how it works, attachments, privacy, and settings. |
| [Workflows](workflows.html) | End-to-end recipes for auditing, grounded definition authoring, reasoner debugging, safe refactoring, policy-gated releases, SWRL/SQWRL rules, and RO-Crate packaging. |
| [Tools](tools/) | All 118 tools by category. |
| [QC checks & smells](tools/qc-checks.html) | Complete catalog of every QC stage, 11 built-in structural checks, 28 modeling quality smells, severities, and `project.yaml` gating. |
| [Prompts](prompts/) | The 15 guided workflows available to MCP clients. |
| [Headless CLI](cli.html) | Run policy validation, full project QC, parallel test suites, single-run multi-format reports, bidirectional template inspect/preview/compile/apply/export, RO-Crate inspect/manage/validate/generate, releases, semantic diffs, and the 65-tool stdio MCP server (with bundled HermiT, ELK, and Structural reasoners) without Protégé. |
| [Ontology CI](ci.html) | Gate your own ontology repository's PRs with the reusable, fork-safe workflow: full project QC with parallel suites, JSON/JUnit/SARIF/Markdown evidence, a dry-run release preview, and semantic diff annotations. |
| [Project policy & QC](project-policy.html) | Policy discovery and validation, workspace membership, positive/negative test suites, SSSOM/provider/job/materialization controls, fingerprints, persisted QC assets, examples, and strict gate semantics. |
| [RO-Crate & RDFC](interoperability/) | General-purpose RO-Crate 1.0–1.3 authoring, OWL bridging, offline SHACL validation, ZIP/BagIt-ZIP packaging, and W3C RDFC-1.0 dataset identity. |
| [Commercial platforms](commercial-platforms.html) | The supported exchange boundary, product-specific caveats, and requirements for future connectors. |
| [Contributing](contributing.html) | Build from source, run the tests, project layout, and how to add a tool. |
| [Performance tests](performance.html) | Versioned representative fixtures, regression budgets, and the opt-in benchmark command. |
| [Live integration test](smoke-test.html) | Automated real-Protégé release gate and the platform packaging checklist. |
| [Versioning & releases](versioning.html) | The SemVer + Keep-a-Changelog scheme and how releases are cut. |
| [Changelog](changelog.html) | Release notes for every version. |

---

*Protégé MCP is licensed under the [BSD 2-Clause License](https://github.com/hakjuoh/protege-mcp/blob/main/LICENSE).*
