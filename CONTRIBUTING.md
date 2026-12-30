<!-- GitHub renders this file on the "Contributing" tab (root beats docs/ in
     GitHub's community-file lookup), so it stays plain GitHub-flavored Markdown.
     Keep it in sync with docs/contributing.md, the Just the Docs version. -->

# Contributing

Thanks for your interest in improving **Protégé MCP**! This guide covers how to build the plugin from
source, run its tests, find your way around the code, and add a tool.

> The full manual — installation, connecting a client, and the complete tool reference — lives at
> **[hakjuoh.github.io/protege-mcp](https://hakjuoh.github.io/protege-mcp/)**.

## Table of contents

- [Build from source](#build-from-source)
- [Run the tests](#run-the-tests)
- [Continuous integration](#continuous-integration)
- [Project layout](#project-layout)
- [How to add a tool](#how-to-add-a-tool)
- [Pull requests](#pull-requests)
- [License](#license)

## Build from source

You need **Git**, **Apache Maven**, and a **JDK 17+** (the build targets `--release 17`):

```bash
git clone https://github.com/hakjuoh/protege-mcp.git
cd protege-mcp
mvn clean package
```

The reactor produces `plugin/target/protege-mcp-<version>.jar` (the OSGi plugin) and
`cli/target/protege-mcp-cli-<version>-all.jar` (the executable headless Java 17 CLI). The CLI embeds OWLAPI
and contains no Protégé editor classes.

To try your build, copy the jar into Protégé's `plugins/` folder (replacing any existing
`protege-mcp-*.jar` / `io.github.hakjuoh.protege-mcp-*.jar`) and restart Protégé on a Java 17+ JVM. See the
[Installation guide](https://hakjuoh.github.io/protege-mcp/installation.html).

## Run the tests

```bash
mvn test
```

The suite covers the tool cores in isolation, and **`ToolPipelineTest`** chains them end-to-end
**headlessly** (load → edit → validate → govern → diff → SPARQL) so a cross-tool regression fails in
CI. A weekly and release-level
[**live integration gate**](https://hakjuoh.github.io/protege-mcp/smoke-test.html) additionally loads the
built OSGi bundle in Protégé 5.6.6 under Xvfb and exercises endpoint authentication, two-window session
pinning, an EDT-backed edit/Undo, and HermiT classification/explanation. The same page retains the short
macOS/Windows packaging checklist for behavior a Linux virtual display cannot establish.
The opt-in [**performance regression suite**](https://hakjuoh.github.io/protege-mcp/performance.html)
measures three versioned ontology sizes and runs on the weekly and release workflows rather than every
pull request.

## Continuous integration

[**CI**](https://github.com/hakjuoh/protege-mcp/actions/workflows/ci.yml) runs `mvn -B clean verify`
on JDK 17 (Temurin) for every push and pull request to `main`. Keep it green: a PR that fails to build
or test will not be merged.

Separately, this project **publishes** a reusable, fork-safe ontology-CI workflow
(`.github/workflows/ontology-ci.yml` + `ontology-annotate.yml`) for downstream ontology projects to
gate their own PRs with the headless CLI. It is not part of this repo's own build; see the
[Ontology CI guide](https://hakjuoh.github.io/protege-mcp/ci.html).

## Project layout

Plugin sources live under `plugin/src/main/java/io/github/hakjuoh/protege_mcp/`; the Protégé-free packages
(`contracts`, `policy`, `core.diff`) live in the core module under `core/src/main/java/`, and the
headless CLI under `cli/src/`:

| Package | Responsibility |
| --- | --- |
| `server` | The embedded HTTP MCP server: lifecycle (`McpServerManager`, `McpServerController`), Jetty host (`EmbeddedHttpServer`), auth and Host/Origin filters (`AccessTokenFilter`, `HostAndOriginFilter`), catalog projection (`CatalogTransportProvider`), and `OntologyAccess` (marshals tool work onto the EDT). |
| `tools` | The tool implementations. Each `*Tools.java` declares `@McpTool`-annotated methods registered into `ToolRegistry`; `ToolCatalog` aggregates all providers (including `UiContextTracker`). |
| `catalog` | `McpCatalog` — scans and fail-fast-validates every `@McpTool`, `@McpPrompt`, and `@McpResource` provider class holding built-in tool, prompt, and resource metadata and JSON Schemas. |
| `prompts` | The guided MCP prompts. `PromptDefinitions` (in `core`) declares `@McpPrompt`-annotated templates; `PromptCatalog` and `PromptRegistry` aggregate and verify them against `McpCatalog`. |
| `resources` | The static MCP resources. `GuideResources` (in `core`) declares `@McpResource`-annotated guide readers; `ResourceCatalog` and `ResourceRegistry` aggregate and verify them against `McpCatalog`. |
| `contracts` (core module) | Versioned project/revision/finding/stage/gate records; matching JSON Schemas are packaged under `core/src/main/resources/schema`. |
| `core` module | Compiles Protégé-free contracts, policy loading, fingerprints, and semantic diff for reuse by adapters; sources under `core/src/main/java/`. |
| `cli` module | Headless executable adapter and shaded-JAR smoke tests. |
| `chat` | The Ontology Assistant back end: the `ChatProvider` SPI, system instructions, and the Claude / Codex / Antigravity / OpenCode CLI providers + event parsers. |
| `ui` | Swing views/panels: `McpServerView`, `McpPreferencesPanel`, `ChatView`, `ChatTab`, `ChatPreferencesPanel`, and `ProjectPolicyEditorPanel`. |
| `config` | `McpConfig` — the settings snapshot backed by Protégé's preferences store. |

The plugin's extension points (views, tabs, preference panels, the editor-kit hook) are declared in
`plugin/src/main/resources/plugin.xml`.

## How to add a tool

1. **Declare the tool identity and annotation.** Add an enum constant to `BuiltInTool` (wire name,
   family, and required capabilities), then annotate the handler method with `@McpTool` (plus typed
   Java `Record` input/output classes using `@Param`, `@Items`, and `@JsonProperty`):
   - `tool` — the `BuiltInTool` identity (stable `snake_case` wire name).
   - `title` and `description` — human-readable title and public behavior description (LLM clients
     rely on this).
   - `readOnly`, `destructive`, `idempotent`, `openWorld` — standard MCP behavior hints.
   - Input and output JSON Schemas are generated automatically from the typed `Record` classes and
     validated fail-fast by `McpCatalog` at startup.
2. **Write the handler.** In the appropriate `*Tools.java` (or a new one), implement the `@McpTool`
   method. For **reads**, run through `ctx.access().compute(...)`; for **writes**, gate with the
   read-only / confirm-write check and apply via `applyChanges` so the edit is GUI-visible and
   undoable. Thrown exceptions cross `ToolRegistry`'s shared guard and become structured MCP errors —
   do not add a per-tool guard. (`ToolSpecs.of` is the raw spec factory with **no** error boundary —
   never register with it directly.)
3. **Register the provider.** A new `*Tools` class must add its `entry(NewTools.class, NewTools::new)`
   registration to the `PROVIDERS` list in
   [`ToolCatalog`](https://github.com/hakjuoh/protege-mcp/blob/main/plugin/src/main/java/io/github/hakjuoh/protege_mcp/tools/ToolCatalog.java),
   which feeds both `McpCatalog` metadata scanning and `ToolCatalog.buildAll(ToolContext)`.
4. **Test it.** Add a unit test for the core, and extend `ToolPipelineTest` if it participates in the
   end-to-end flow.
5. **Document it.** Add the tool to the matching page under
   [Tools](https://hakjuoh.github.io/protege-mcp/tools/) (arguments + returns).

> [!TIP]
> Keep every tool's output **structured JSON**, reference entities by **IRI or name**, and — for
> create/add tools — report **`new_entities`** and honour **`strict`**, matching the existing tools.

## Pull requests

1. Branch from `main`.
2. Make your change, with tests and docs.
3. Open a PR against `main`; make sure **CI is green**.
4. Keep commits focused; describe the *why* in the PR body.

Do not embed mutable VCS references (commit SHAs) in source or docs — use issue/PR numbers or release
versions instead.

## License

By contributing you agree that your contributions are licensed under the project's
[BSD 2-Clause License](LICENSE).
