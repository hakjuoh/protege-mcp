---
title: OpenClaw
parent: Connecting a client
nav_order: 9
---

# OpenClaw
{: .no_toc }

[OpenClaw](https://openclaw.ai/) includes a native Streamable HTTP MCP client backed by
`~/.openclaw/openclaw.json`.

## Loopback (default)

### Via the CLI

```bash
openclaw mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --transport streamable-http
```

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
        "transport": "streamable-http"
      }
    }
  }
}
```

## With bearer token (non-loopback bind)

If you bound a non-loopback address, pass the static bearer token from Protégé's **MCP Server** view
via `--header "Authorization=Bearer <TOKEN>"` (`key=value` syntax) or in `headers` inside
`~/.openclaw/openclaw.json`.

## Verify

```bash
openclaw mcp list
openclaw mcp probe protege-mcp   # connects and reports tools, resources, and prompts
```

Ask your OpenClaw agent *"Using protege-mcp, what classes are in the active ontology?"* to confirm
tool calls reach Protégé.

## Troubleshooting

- **Falls back to SSE** — verify `"transport": "streamable-http"` is set.
- **Connection refused / `401`** — confirm Protégé's MCP server is running and, if bearer token auth
  is enabled, check that the `Authorization: Bearer <TOKEN>` header matches the **MCP Server** view.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
