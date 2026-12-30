---
title: Resources
nav_order: 6
permalink: /resources/
---

# Resources
{: .no_toc }

MCP *resources* are read-only, URI-addressed documents that AI clients discover via `resources/list`
and fetch on demand via `resources/read`. Protégé MCP publishes **static `text/markdown` workflow
guide resources** (`protege-mcp://guides/*`) so clients can load detailed tool-selection guidance
for a domain only when needed — keeping base system instructions compact without bloating every
turn's context window.
{: .fs-6 .fw-300 }

These resources are exposed by both the live Protégé MCP server and the headless `stdio` server
(`protege-mcp-cli serve --transport stdio`) with identical content, and are also indexed in MCP
`initialize.instructions` and the in-app [Ontology Assistant](../ontology-assistant.html). For
one-click guided workflows, see [Prompts](../prompts/); for human-readable end-to-end recipes, see
[Workflows](../workflows.html).

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Resource catalog

| Resource URI | Name | MIME type | Headless `stdio` | Covers |
| --- | --- | --- | --- | --- |
| [`protege-mcp://guides/exploration`](#protege-mcpguidesexploration) | `exploration-guide` | `text/markdown` | Yes | Ontology orientation, IRI grounding, entity context, UI focus, SPARQL queries, and competency questions. |
| [`protege-mcp://guides/authoring`](#protege-mcpguidesauthoring) | `authoring-guide` | `text/markdown` | Yes | Entity/axiom authoring, refactoring, annotation normalization, templates, design patterns, SWRL rules, and transactional change sets. |
| [`protege-mcp://guides/verification`](#protege-mcpguidesverification) | `verification-guide` | `text/markdown` | Yes | OWL reasoners, explanations, missing-inference diagnosis, modeling/governance QC, FOL/CLIF alignment, SHACL, CQ coverage, test suites, and background jobs. |
| [`protege-mcp://guides/alignment-release`](#protege-mcpguidesalignment-release) | `alignment-release-guide` | `text/markdown` | Yes | External vocabulary reuse, SSSOM mappings, bridge modules, imports/catalogs, project policy, diffs, saving, and release gates. |

{: .note }
These guides document the full live tool catalog. When connected to the headless `stdio` server,
live-only Protégé Desktop UI and plugin-bridge tools mentioned in a guide (such as `get_ui_context`,
`ask_user_choice`, `create_entity`, or `run_swrl_rules`) are absent from headless `tools/list`; call
`get_headless_capabilities` to inspect the active headless surface.

---

## How clients use MCP resources

1. **Compact server instructions (`initialize.instructions`).** On connection, both servers advertise
   the short core operating rules together with the URI-and-scope index table of the guide resources.
2. **Discovery (`resources/list`).** Clients can enumerate every available resource URI, canonical
   name, human-readable title, description, and MIME type (`text/markdown`).
3. **On-demand loading (`resources/read`).** When a task enters a specific domain (for example,
   authoring SWRL rules, debugging unsatisfiable classes, or preparing an RO-Crate release), the
   client fetches the matching guide URI to get concise *"When to Use"* and *"Related Tools"*
   selection guidance for every tool in that area.

---

## `protege-mcp://guides/exploration`

**Exploration, Grounding, SPARQL & Competency Questions** (`exploration-guide`)

Detailed tool-selection guide for orienting in the active ontology, grounding entity names to exact
IRIs, inspecting asserted axioms and live Protégé UI focus, and managing SPARQL queries or
competency questions.

- **Tool reference:** [Exploration & grounding](../tools/exploration.html),
  [SPARQL](../tools/sparql.html),
  [Competency questions & test suites](../tools/testing-suites.html),
  [Protégé UI & Assistant](../tools/ui-assistant.html).

---

## `protege-mcp://guides/authoring`

**Authoring, Refactoring, Templates & Transactional Edits** (`authoring-guide`)

Detailed tool-selection guide for creating, refactoring, annotating, and atomically committing
ontology edits through preflighted change sets, bidirectional templates, SWRL/SQWRL rules, and
interactive disambiguation.

- **Tool reference:** [Editing, change sets & refactoring](../tools/editing.html),
  [Ontology templates](../tools/templates.html),
  [Reasoning, abduction & SWRL rules](../tools/reasoning.html).

---

## `protege-mcp://guides/verification`

**Reasoning, Quality Control, FOL Alignment & Test Suites** (`verification-guide`)

Detailed tool-selection guide for running OWL reasoners, explaining entailments or inconsistencies,
diagnosing missing inferences, auditing modeling/governance quality, validating FOL/CLIF
definitions, checking SHACL and CQ coverage, scaffolding test suites, and running async jobs.

- **Tool reference:** [Reasoning, abduction & SWRL rules](../tools/reasoning.html),
  [Validation, quality, FOL & diff](../tools/validation-quality.html),
  [QC checks & smells](../tools/qc-checks.html),
  [Asynchronous jobs](../tools/jobs.html).

---

## `protege-mcp://guides/alignment-release`

**Vocabulary Reuse, SSSOM Alignment, Imports, Policy & Release** (`alignment-release-guide`)

Detailed tool-selection guide for reusing external terms, managing SSSOM 1.0 mappings and
cross-framework bridge modules, controlling imports and catalogs, managing project policy and
semantic diffs, and packaging RO-Crate or release bundles.

- **Tool reference:** [External terms](../tools/external-terms.html),
  [SSSOM mappings & cross-framework bridges](../tools/mappings-bridges.html),
  [Workspace, metadata & imports](../tools/workspace-documents.html),
  [Project policy, QC gates & release](../tools/policy-release.html).
