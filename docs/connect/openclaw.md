---
title: OpenClaw
parent: Connecting a client
nav_order: 9
---

# OpenClaw
{: .no_toc }

[OpenClaw](https://openclaw.ai/) includes a native Streamable HTTP MCP client with OAuth 2.1 + PKCE
support (using a local loopback callback at `127.0.0.1:8989/oauth/callback`) backed by
`~/.openclaw/openclaw.json`.

## OAuth (recommended)

### Via the CLI

```bash
openclaw mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --transport streamable-http \
  --auth oauth \
  --no-probe

openclaw mcp login protege-mcp
```

`openclaw mcp login` starts a local loopback listener and opens Protégé's browser consent page —
click **Allow** and OpenClaw stores the resulting tokens in its owner-only gateway state database.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

### Via `~/.openclaw/openclaw.json`

You must explicitly set `"transport": "streamable-http"` (omitting it defaults to legacy SSE):

```json5
{
  "mcp": {
    "servers": {
      "protege-mcp": {
        "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
        "transport": "streamable-http",
        "auth": "oauth"
      }
    }
  }
}
```

Then run `openclaw mcp login protege-mcp` (or authenticate from OpenClaw's Control UI).

## Verify

```bash
openclaw mcp list
```

Ask your OpenClaw agent *"Using protege-mcp, what classes are in the active ontology?"* to confirm
tool calls reach Protégé.

## Troubleshooting

- **Probe fails during `openclaw mcp add`** — pass `--no-probe` when adding an OAuth-protected
  server, then run `openclaw mcp login protege-mcp`.
- **Falls back to SSE** — verify `"transport": "streamable-http"` is set.
- **Connection refused / `401`** — confirm Protégé's MCP server is running and re-run
  `openclaw mcp login protege-mcp`.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
