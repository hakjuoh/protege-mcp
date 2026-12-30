---
title: OpenCode
parent: Connecting a client
nav_order: 6
---

# OpenCode
{: .no_toc }

[OpenCode](https://opencode.ai/docs/) (CLI and desktop app) connects natively to Streamable HTTP
servers as `"type": "remote"`.

## Loopback (default)

On a single-user local desktop, no token is required:

```bash
opencode mcp add protege-mcp --url "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

## With bearer token (non-loopback bind)

### Via the CLI

Note that `opencode mcp add --header` uses **`KEY=VALUE`** syntax:

```bash
opencode mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --header "Authorization=Bearer <TOKEN>"
```

### Via `opencode.json` (with environment variable)

Edit `~/.config/opencode/opencode.json` (or `opencode.jsonc`, which `opencode mcp add` writes by
default) for global setup, or `opencode.json` in your project root:

```json
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "protege-mcp": {
      "type": "remote",
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "enabled": true,
      "oauth": false,
      "headers": {
        "Authorization": "Bearer {env:PROTEGE_MCP_TOKEN}"
      }
    }
  }
}
```

Export `PROTEGE_MCP_TOKEN="<TOKEN>"` in your shell before starting `opencode`.

## Verify

```bash
opencode mcp list        # shows protege-mcp and its status
```

Inside an OpenCode session, ask *"Using protege-mcp, what classes are in the active ontology?"* to
confirm tool calls reach Protégé.

## Troubleshooting

- **Header flag rejected** — `opencode mcp add --header` expects `KEY=VALUE` (with `=`, e.g.
  `Authorization=Bearer <TOKEN>`), not `Key: Value`.
- **Connection refused / `401`** — confirm Protégé's MCP server is running and the URL/token match
  the **MCP Server** view.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
