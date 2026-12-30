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
so the client can *explore it and make edits for you* through [**structured tools**](tools/),
[**guided prompts**](prompts/), and [**on-demand MCP guide resources**](resources/).

Two ways to use it:

<div class="code-example" markdown="1">

**1. As an MCP server for an external client.**
Point any Streamable HTTP MCP client at `http://127.0.0.1:8123/mcp` to read and edit your live
ontology — see [**Connecting a client**](connect/) for setup guides.

**2. As an in-app assistant.**
The built-in [**Ontology Assistant**](ontology-assistant.html) chat tab drives a local coding-agent CLI
you already have back into the same MCP server — so you get a conversational editor *inside Protégé*,
with no separate client to run.

</div>

Everything an AI client does flows through Protégé's own model manager, so:

- **Edits appear in the GUI immediately** and join the shared **Edit ▸ Undo** stack.
- **Safety gates apply to every write** — a **read-only** mode and a **confirm-each-write** prompt you
  control from **Settings ▸ MCP**.
- **The server is local and protected** — it binds to `127.0.0.1` by default with `Host` and `Origin`
  validation (no token needed on a single-user desktop), plus a static bearer token that is
  enforced automatically on non-loopback binds.

## Why use it?

Protégé MCP pairs conversational authoring with deterministic OWL reasoning, validation, packaging,
and safety controls — all inside your existing Protégé workflow:

| Capability | What you can do | Docs |
| --- | --- | --- |
| **Natural-language authoring** | Turn plain-language requests into previewable, atomic OWL axiom edits, bulk annotations, and safe refactorings — reflected live in Protégé with single-keystroke Undo/Redo. | [Editing](tools/editing.html), [Workflows](workflows.html) |
| **Reasoning & debugging** | Run reasoners, explain entailments and inconsistencies with causal derivation steps and minimal hitting-set repair plans, classify root vs. derived unsatisfiable classes, and diagnose missing inferences via counter-models and what-if DL abduction. | [Reasoning](tools/reasoning.html) |
| **SPARQL, FOL & cross-framework bridges** | Run read-only offline SPARQL 1.1 queries (`SELECT`/`ASK`/`CONSTRUCT`/`DESCRIBE`, with named and inferred graphs), verify infix FOL and Common Logic (CLIF) alignment against OWL, simulate framework merges, and compile standalone OWL bridge modules. | [SPARQL](tools/sparql.html), [Validation](tools/validation-quality.html), [Bridges](tools/mappings-bridges.html) |
| **SWRL rules & SQWRL queries** | Author, validate, and atomically update SWRL rules (text or structured atoms, all 8 SWRLAPI built-in libraries, opaque-ID labels), dry-run inference deltas, and execute rules or SQWRL queries through Protégé's SWRLTab/Drools plugin. | [Reasoning](tools/reasoning.html) |
| **Grounding, mappings & external terms** | Batch-ground entities with full OWL 2 DL / SWRL renderings and inferred neighborhood graphs, govern SSSOM 1.0 mappings with conflict checks and isolated triage, look up terms via OLS4 or OntoPortal registries, preview bounded materialization, and run cancellable async jobs. | [Exploration](tools/exploration.html), [Mappings](tools/mappings-bridges.html), [External terms](tools/external-terms.html) |
| **Quality checks & project governance** | Audit modeling patterns, built-in structural checks, and opt-in quality smells; enforce `project.yaml` policies (OWL 2 profile, IRI, annotations, module ownership); scaffold ABox fixtures and test suites; audit TBox coverage; and run parallel CQs/SHACL/suites with JSON, JUnit, SARIF, and Markdown reports. | [QC checks](tools/qc-checks.html), [Project policy](project-policy.html) |
| **Bidirectional templates** | Inspect, preview, compile, apply, and export **stOTTR** (with bundled offline `tpl.ottr.xyz` library) and **ROBOT** templates through preflight gates and atomic Undo/Redo in Protégé, headless `stdio`, and the standalone CLI. | [Templates](tools/templates.html), [CLI](cli.html) |
| **RO-Crate packaging & releases** | Author, validate (offline SHACL + OWL checks), and package standalone or OWL-bridged RO-Crate 1.0–1.3 bundles as `.zip` or RFC 8493 BagIt-ZIP archives with portable W3C RDFC-1.0 canonical identity. | [Policy & release](tools/policy-release.html), [CI](ci.html) |
| **Protégé UI integration** | Inspect live tabs, `Asserted`/`Inferred` panels, selections, and breadcrumbs; click linkified entity mentions in Ontology Assistant transcripts to jump straight to them in Protégé; edit `project.yaml` in-app; and answer inline confirmations and choice prompts. | [UI & Assistant](tools/ui-assistant.html), [Ontology Assistant](ontology-assistant.html) |
| **Safety, boundaries & privacy** | Gate every write with read-only mode, confirm-each-write prompts, canonical project-root path scoping, opt-in network policy, and OASIS `catalog-v001.xml` offline resolution — with no LLM API keys stored in Protégé (reuses your existing CLI login). | [Connecting](connect/), [Ontology Assistant](ontology-assistant.html) |

## Quick start

1. [**Install**](installation.html) the plugin (drop the jar into Protégé's `plugins/` folder, or use
   *File ▸ Check for plugins*). Protégé must run on **Java 17+**.
2. Open the **MCP Server** view, start the server, and note the URL (`http://127.0.0.1:8123/mcp`).
3. Either [**connect an external client**](connect/) or open the [**Ontology Assistant**](ontology-assistant.html)
   tab and type a request.

## Documentation map

| Section | What's inside |
| --- | --- |
| [**Installation**](installation.html) | Java 17+ requirement, manual JAR install, startup diagnostics, and verification. |
| ↳ [Install via Check for plugins](check-for-plugins.html) | Official plugin registry setup for installing and updating directly inside Protégé. |
| [**Connecting a client**](connect/) | Streamable HTTP server model, loopback zero-auth & Host/Origin protection, shared multi-window broker, `Settings ▸ MCP`, and setup guides for supported MCP clients. |
| [**Tools**](tools/) | Complete tool reference by category, `outputSchema` profiles, and shared conventions. |
| ↳ [QC checks & smells](tools/qc-checks.html) | Complete catalog of every QC stage, built-in structural checks, opt-in modeling quality smells, severities, and `project.yaml` gating. |
| ↳ [Axiom types](tools/axiom-types.html) | Shared `axiom_type` operand vocabulary, Manchester class/data-range expressions, and reified `owl:Axiom` annotations used by editing and reasoning tools. |
| [**Prompts**](prompts/) | Guided MCP workflows exposed by the live and headless `stdio` servers. |
| [**Resources**](resources/) | On-demand MCP guide resources exposed by both the live and headless `stdio` servers. |
| [**Workflows**](workflows.html) | End-to-end ontology-engineering recipes covering auditing, grounded definitions, reasoner debugging, refactoring, policy-gated releases, SWRL/SQWRL rules, and RO-Crate packaging. |
| [**Ontology Assistant**](ontology-assistant.html) | In-Protégé chat driving your local coding-agent CLI, clickable entity links, inline write confirmations & `ask_user_choice`, attachments, privacy, and settings. |
| [**Headless CLI**](cli.html) | Standalone Java 17 CLI (`protege-mcp-cli`) for offline policy validation, QC, releases, diffs, templates, RO-Crates, and the headless `stdio` MCP server with bundled reasoners. |
| ↳ [Ontology CI](ci.html) | Reusable fork-safe GitHub Actions workflow for PRs: candidate policy checks, trusted base-workspace QC, JSON/JUnit/SARIF reports, dry-run release preview, and semantic diff annotations. |
| ↳ [Rebuilding with a modified HermiT](headless-relinking.html) | Instructions for relinking the shaded CLI executable against a modified LGPL HermiT build. |
| [**Project policy contracts**](project-policy.html) | `.protege-mcp/project.yaml` schema, semver `plugin_version` ranges, workspace/document bindings, QC & test suites, SSSOM/providers/jobs/materialization controls, RO-Crate 1.0–1.3 & W3C RDFC-1.0 contracts, and strict gate semantics. |
| ↳ [Commercial platform interoperability](commercial-platforms.html) | Supported portable exchange boundary, product-specific caveats, and requirements for external platform connectors. |
| [**Troubleshooting**](troubleshooting.html) | Log-based diagnosis when the plugin doesn't appear (Java 11 vs. Java 17+), OSGi resolution errors, port conflicts, and server startup issues. |
| [**Versioning & releases**](versioning.html) | SemVer + Keep-a-Changelog scheme, single-source version metadata, and how releases are cut. |
| [**Contributing**](contributing.html) | Build from source, run the test suites, project layout, and how to add a tool. |
| ↳ [Live smoke test](smoke-test.html) | Automated Xvfb real-Protégé release gate harness and the desktop platform packaging checklist. |
| ↳ [Performance regression tests](performance.html) | Versioned representative fixtures, materialization scale ceilings, regression budgets, and benchmark commands. |
| [**Changelog**](changelog.html) | Release notes for every version. |

---

*Protégé MCP is licensed under the [BSD 2-Clause License](https://github.com/hakjuoh/protege-mcp/blob/main/LICENSE).*
