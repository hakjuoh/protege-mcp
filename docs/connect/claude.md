---
title: Claude
parent: Connecting a client
nav_order: 1
---

# Claude (Claude Code & Claude Desktop)
{: .no_toc }

Connect Anthropic's **Claude Code** (`claude` CLI and IDE extensions) or **Claude Desktop** to the
local Protégé MCP server.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Claude Code (`claude`)

[Claude Code](https://docs.claude.com/en/docs/claude-code) connects natively over Streamable HTTP
with no token required on loopback by default.

### Loopback (default)

```bash
# Task-focused authoring preset (recommended for ontology editing, lower schema token overhead)
claude mcp add --transport http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"

# Or QC-only / read-only / full presets without restarting Protégé:
# claude mcp add --transport http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=qc-only"
# claude mcp add --transport http protege-mcp http://127.0.0.1:8123/mcp
```

Pass `-s user` to register the server across all projects, or `-s project` to write a shared
`.mcp.json` in the current repository.

### With bearer token (shared multi-user machine or non-loopback bind)

If you enabled **Require bearer token on loopback** in **Settings ▸ MCP** or bound a non-loopback
address, read the token from Protégé's **MCP Server** view and pass it via `--header`:

```bash
claude mcp add --transport http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --header "Authorization: Bearer <TOKEN>"
```

### Verify

```bash
claude mcp list          # shows protege-mcp and its status
```

Then, in a Claude Code session, ask *"Using protege-mcp, what classes are in the active ontology?"*
— it should call `list_classes` / `get_ontology_context`.

---

## Claude Desktop

Claude Desktop loads local MCP servers from `claude_desktop_config.json` over **stdio**, so it
connects to this local HTTP server through the
[`mcp-remote`](https://www.npmjs.com/package/mcp-remote) bridge (requires **Node.js / `npx`**).

Open **Settings ▸ Developer ▸ Edit Config**, edit `claude_desktop_config.json`, save, and **restart**
Claude Desktop.

- **macOS**: `~/Library/Application Support/Claude/claude_desktop_config.json`
- **Windows**: `%APPDATA%\Claude\claude_desktop_config.json`

### Loopback (default)

Omit `--header` on a single-user local desktop:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://127.0.0.1:8123/mcp?tool_profile=authoring"
      ]
    }
  }
}
```

When Claude Desktop starts the server, `mcp-remote` connects directly; no browser sign-in is involved.

### With bearer token (shared multi-user machine or non-loopback bind)

If you enabled **Require bearer token on loopback** or bound a non-loopback address, read the token
from Protégé's **MCP Server** view and pass it via `--header` (using an environment variable keeps
the token out of `args`):

```json
{
  "mcpServers": {
    "protege-mcp": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://127.0.0.1:8123/mcp?tool_profile=authoring",
        "--header",
        "Authorization:Bearer ${PROTEGE_MCP_TOKEN}"
      ],
      "env": {
        "PROTEGE_MCP_TOKEN": "<TOKEN>"
      }
    }
  }
}
```

---

## Troubleshooting

- **`401 Unauthorized`** — if bearer token auth is enabled, check that the bearer token matches the
  current token in Protégé's **MCP Server** view (regenerating the token invalidates the old one).
- **Connection refused** — the MCP server is not running, or the port differs. Start it from the
  **MCP Server** view and confirm the URL/port there.
- **`npx` not found (Claude Desktop)** — install Node.js so `npx` is on `PATH`, then fully restart
  Claude Desktop.
- **Server not appearing (Claude Desktop)** — check for JSON syntax errors in
  `claude_desktop_config.json`, then fully quit and reopen Claude Desktop.
- **Edits rejected** — Protégé is in **read-only** mode (Settings ▸ MCP), or a **confirm-each-write**
  dialog is waiting in Protégé.
