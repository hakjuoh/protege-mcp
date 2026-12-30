---
title: VS Code & GitHub Copilot
parent: Connecting a client
nav_order: 5
---

# VS Code & GitHub Copilot
{: .no_toc }

Connect Microsoft's **Visual Studio Code** (built-in MCP support for GitHub Copilot Agent mode) or
the standalone **GitHub Copilot CLI** over Streamable HTTP.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## VS Code

VS Code's built-in MCP support connects natively over Streamable HTTP. Open the configuration from
the Command Palette:

- **MCP: Open Workspace Folder MCP Configuration** → edits `.vscode/mcp.json` (per-project), or
- **MCP: Open User Configuration** → edits your user-level `mcp.json`, or
- **MCP: Add Server** for a guided flow.

### Loopback (default)

On a single-user local desktop, no token is required — add via the CLI:

```bash
code --add-mcp '{"name":"protege-mcp","type":"http","url":"http://127.0.0.1:8123/mcp?tool_profile=authoring"}'
```

or edit `.vscode/mcp.json` / user `mcp.json`:

```json
{
  "servers": {
    "protege-mcp": {
      "type": "http",
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    }
  }
}
```

Start the server from the inline **Start** CodeLens above `protege-mcp` (or **MCP: List Servers**).

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

### With bearer token (non-loopback bind)

Read the token from Protégé's **MCP Server** view and send it via `headers`:

#### With a token from the environment

Launch VS Code from an environment where `PROTEGE_MCP_TOKEN` is set, then reference it:

```json
{
  "servers": {
    "protege-mcp": {
      "type": "http",
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer ${env:PROTEGE_MCP_TOKEN}"
      }
    }
  }
}
```

#### With a bearer token pasted directly

```json
{
  "servers": {
    "protege-mcp": {
      "type": "http",
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer <TOKEN>"
      }
    }
  }
}
```

---

## GitHub Copilot CLI

GitHub Copilot CLI reads MCP servers from `~/.copilot/mcp-config.json` (global) or `.mcp.json` /
`.github/mcp.json` (project). Unlike VS Code's `"servers"` key, Copilot CLI uses `"mcpServers"` and
requires `"type": "http"`.

Add via the CLI:

```bash
copilot mcp add --transport http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

Or edit `~/.copilot/mcp-config.json` directly with a static bearer token:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "type": "http",
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer <TOKEN>"
      },
      "tools": ["*"]
    }
  }
}
```

---

## Verify

- In **VS Code**, run **MCP: List Servers** from the Command Palette to verify `protege-mcp` is
  running, then open Copilot Chat in **Agent** mode and ask *"Using protege-mcp, what classes are in
  the active ontology?"*
- In **GitHub Copilot CLI**, run `copilot mcp list` / `copilot mcp get protege-mcp` outside a
  session, or `/mcp` inside a session, to confirm `protege-mcp` is connected (workspace `.mcp.json`
  entries are loaded only in trusted folders).

## Troubleshooting

- **Server shows as errored** — verify the server is running (Protégé's **MCP Server** view) and,
  if bearer token auth is enabled, confirm the bearer token is current.
- **`${env:PROTEGE_MCP_TOKEN}` is empty** — VS Code only sees environment variables from the process
  that launched it; set the variable, then start VS Code from that shell (or set it system-wide).
- **Wrong top-level JSON key** — VS Code uses `"servers"`, whereas GitHub Copilot CLI uses
  `"mcpServers"`.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
