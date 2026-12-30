---
title: Cline
parent: Connecting a client
nav_order: 8
---

# Cline (IDE Extension & CLI)
{: .no_toc }

[Cline](https://cline.bot/) connects to Streamable HTTP MCP servers through
`cline_mcp_settings.json`. You **must** set `"type": "streamableHttp"` (camelCase); omitting it or
using `streamable-http` falls back to legacy SSE.

- **VS Code / IDE extension**: open the Cline panel ▸ **MCP Servers** icon ▸ **Configure** ▸
  **Configure MCP Servers**.
- **Cline CLI**: `~/.cline/data/settings/cline_mcp_settings.json` (or `CLINE_MCP_SETTINGS_PATH`).

## Loopback (default)

### Via the Cline CLI

```bash
cline mcp add protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --transport streamableHttp --yes
```

### Via `cline_mcp_settings.json`

On a single-user local desktop, add `protege-mcp` without a bearer token header (works in both the
VS Code / IDE extension and Cline CLI):

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "type": "streamableHttp",
      "disabled": false,
      "autoApprove": []
    }
  }
}
```

## With bearer token (non-loopback bind)

Read the token from Protégé's **MCP Server** view and add it under `headers`:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "type": "streamableHttp",
      "disabled": false,
      "headers": {
        "Authorization": "Bearer <TOKEN>"
      },
      "autoApprove": []
    }
  }
}
```

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

## Verify

1. Open Cline's **MCP Servers** panel and confirm `protege-mcp` shows as connected with its tools
   listed.
2. Ask Cline *"Using protege-mcp, what classes are in the active ontology?"* to confirm tool calls
   reach Protégé.

## Troubleshooting

- **Legacy SSE / connection errors** — ensure `"type": "streamableHttp"` (exact camelCase) is set.
- **Connection refused / `401`** — verify the server is running in Protégé's **MCP Server** view
  and that the URL/token are current.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
