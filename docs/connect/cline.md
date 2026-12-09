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

## OAuth (Cline CLI — recommended)

Add `protege-mcp` without a bearer token header:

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

In **Cline CLI**, run `cline mcp`, choose **Authorize OAuth**, and select `protege-mcp`. Your
browser opens Protégé's consent page — click **Allow** to connect.

{: .note }
> **Dynamic custom-scheme callbacks:** For security, Protégé MCP intentionally does not support
> dynamic or wildcard custom-scheme `redirect_uri`s (only RFC 8252 loopback callbacks and exact-match
> allowlisted callbacks are accepted). Clients that generate per-server dynamic custom-scheme
> callbacks — such as Cline's VS Code extension (`vscode://saoudrizwan.claude-dev/mcp-auth/callback/<hash>`)
> — should use the **static bearer token** fallback below.

## Static bearer token (VS Code extension / fallback)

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
- **`invalid_redirect_uri` during OAuth** — Protégé MCP rejects dynamic or unallowlisted
  custom-scheme callbacks by design; use the static bearer token fallback above.
- **Connection refused / `401`** — verify the server is running in Protégé's **MCP Server** view
  and that the URL/token are current.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
