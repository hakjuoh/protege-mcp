---
title: OpenAI Codex
parent: Connecting a client
nav_order: 4
---

# OpenAI Codex (CLI, App & IDE Extension)
{: .no_toc }

[OpenAI Codex](https://github.com/openai/codex) — including the **Codex CLI** (`codex`), the
**Codex desktop app**, and the **Codex IDE extension** (VS Code / Cursor) — shares a single TOML
configuration file (`~/.codex/config.toml`, or `.codex/config.toml` per trusted project) and
connects natively over Streamable HTTP with OAuth or bearer tokens.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Codex CLI (`codex`)

### OAuth (recommended)

```bash
# Task-focused authoring preset (recommended for lower tool-schema overhead)
codex mcp add protege-mcp --url "http://127.0.0.1:8123/mcp?tool_profile=authoring"
codex mcp login protege-mcp

# Use ?tool_profile=qc-only or ?tool_profile=read-only (or omit for full) without restarting Protégé.
```

`codex mcp login` opens the browser consent flow — click **Allow** and you're connected.

### Static bearer token

Read the token from Protégé's **MCP Server** view, expose it via an environment variable, then add
the server referencing that variable:

```bash
export PROTEGE_MCP_TOKEN="<TOKEN>"
codex mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --bearer-token-env-var PROTEGE_MCP_TOKEN
```

---

## Codex App & IDE Extension

Because the **Codex desktop app** and **Codex IDE extension** read the same `~/.codex/config.toml`
as the CLI, running the `codex mcp add` commands above configures them automatically.

To configure manually from the app or IDE extension, open **Settings ▸ Open `config.toml`** (or
edit `~/.codex/config.toml` directly) and add:

### OAuth

```toml
[mcp_servers.protege-mcp]
url = "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

Then sign in from the MCP server settings in the app (or run `codex mcp login protege-mcp`).

### Static bearer token

```toml
[mcp_servers.protege-mcp]
url = "http://127.0.0.1:8123/mcp?tool_profile=authoring"
bearer_token_env_var = "PROTEGE_MCP_TOKEN"
```

Ensure `PROTEGE_MCP_TOKEN` is exported in the environment available to Codex.

---

## Verify

```bash
codex mcp list           # shows protege-mcp and its auth status
```

Ask Codex (in the CLI, desktop app, or IDE extension) to *"list the classes in the active ontology
via protege-mcp"* to confirm tool calls reach Protégé.

## Troubleshooting

- **`401 Unauthorized`** — run `codex mcp login protege-mcp` (OAuth), or confirm `PROTEGE_MCP_TOKEN`
  is set in the environment and matches the current token in Protégé.
- **Connection refused** — start the server from Protégé's **MCP Server** view and verify the port.
- **Project `.codex/config.toml` ignored** — Codex loads project-level overrides only in trusted
  directories; use `~/.codex/config.toml` for global availability.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
