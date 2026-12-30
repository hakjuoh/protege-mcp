---
title: Windsurf
parent: Connecting a client
nav_order: 7
---

# Windsurf
{: .no_toc }

Windsurf (now transitioning to **Devin Desktop** / **Devin CLI** by Cognition) connects to
Streamable HTTP MCP servers through `mcp_config.json`. Open it from the Cascade panel
(**MCP servers ▸ Configure ▸ View raw config**) or from the Command Palette
(**Windsurf: Configure MCP Servers**):

- **Windsurf (macOS / Linux)**: `~/.codeium/windsurf/mcp_config.json`
- **Windsurf (Windows)**: `%USERPROFILE%\.codeium\windsurf\mcp_config.json`
- **Devin Desktop / CLI (macOS / Linux)**: `~/.config/devin/mcp_config.json` (also reads the legacy
  `~/.codeium/windsurf/mcp_config.json` path)
- **Devin Desktop / CLI (Windows)**: `%APPDATA%\devin\mcp_config.json`

## Loopback (default)

On a single-user local desktop, add `protege-mcp` without a bearer token header (or, with Devin CLI,
run `devin mcp add --scope user protege-mcp --url "http://127.0.0.1:8123/mcp?tool_profile=authoring"`):

```json
{
  "mcpServers": {
    "protege-mcp": {
      "serverUrl": "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    }
  }
}
```

Save `mcp_config.json`, open the Cascade MCP panel, and click **Refresh**.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé. Keeping `?tool_profile=authoring` (87 tools) is
recommended because Cascade enforces a 100-tool active cap across enabled MCP servers.

## With bearer token (non-loopback bind)

If you bound a non-loopback address, read the token
from Protégé's **MCP Server** view, export `PROTEGE_MCP_TOKEN`, and pass it via `headers`:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "serverUrl": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer ${env:PROTEGE_MCP_TOKEN}"
      }
    }
  }
}
```

## Verify

1. Open the Cascade MCP panel and confirm `protege-mcp` is connected with its tools listed.
2. In Cascade, ask *"Using protege-mcp, what classes are in the active ontology?"* to confirm tool
   calls reach Protégé.

## Troubleshooting

- **Server not appearing** — verify `mcp_config.json` is valid JSON, click **Refresh** in the
  Cascade MCP panel, or fully restart Windsurf.
- **`${env:PROTEGE_MCP_TOKEN}` is empty** — Windsurf only inherits environment variables from its
  launching environment; set `PROTEGE_MCP_TOKEN` in your shell profile or start Windsurf from a
  shell where it is exported.
- **Connection refused / `401`** — verify the server is running in Protégé's **MCP Server** view
  and, if bearer token auth is enabled, check that the token matches.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
