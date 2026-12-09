---
title: Cursor
parent: Connecting a client
nav_order: 2
---

# Cursor
{: .no_toc }

Connect **Cursor IDE** (and Cursor's agent CLI) natively over Streamable HTTP. Both read from the
same `mcp.json` configuration files:

- **Global (all projects)**: `~/.cursor/mcp.json`
- **Project-scoped**: `.cursor/mcp.json` in your repository root

You can also open this file from **Settings (Cmd/Ctrl + ,) ▸ Tools & MCP ▸ New MCP Server**.

## OAuth (recommended)

Cursor supports OAuth against Protégé MCP out of the box (`cursor://anysphere.cursor-mcp/oauth/callback`
is allowlisted by the server):

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    }
  }
}
```

Save the file, enable `protege-mcp` under **Settings ▸ Tools & MCP**, and click **Connect** (or
**Needs login**). A browser consent page opens — click **Allow** to finish connecting.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

## Static bearer token

Read the token from Protégé's **MCP Server** view and pass it in `headers`:

### With a token from the environment (recommended)

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer ${env:PROTEGE_MCP_TOKEN}"
      }
    }
  }
}
```

### With a bearer token pasted directly

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "headers": {
        "Authorization": "Bearer <TOKEN>"
      }
    }
  }
}
```

## Verify

1. Open **Settings ▸ Tools & MCP** and confirm `protege-mcp` shows a green status indicator with its
   tools listed.
2. In Cursor Agent chat, ask *"Using protege-mcp, what classes are in the active ontology?"* to
   confirm tool calls reach Protégé.

## Troubleshooting

- **OAuth callback does not return to Cursor** — ensure Protégé's MCP server is running on loopback
  (`127.0.0.1`) and click **Reconnect** in **Settings ▸ Tools & MCP**, or fall back to the static
  bearer token.
- **`${env:PROTEGE_MCP_TOKEN}` is empty** — Cursor only inherits environment variables from the
  process that launched it; export `PROTEGE_MCP_TOKEN` and start Cursor from that shell, or set it
  in your login profile.
- **Connection refused / `401`** — verify the server is running in Protégé's **MCP Server** view
  and that the URL/token are current.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
