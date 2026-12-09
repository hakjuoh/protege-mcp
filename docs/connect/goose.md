---
title: Goose
parent: Connecting a client
nav_order: 11
---

# Goose
{: .no_toc }

[Goose](https://block.github.io/goose/) (by Block, desktop app and CLI) connects natively to
Streamable HTTP MCP servers (`type: streamable_http`) and triggers **OAuth 2.1 + PKCE** via a local
loopback listener automatically when the server responds with `401 Unauthorized`.

Configuration file locations:

- **macOS / Linux**: `~/.config/goose/config.yaml`
- **Windows**: `%APPDATA%\Block\goose\config\config.yaml`

## OAuth (recommended)

### Via `goose configure`

```bash
goose configure
```

1. Select **Add Extension** ▸ **Remote Extension (Streamable HTTP)**.
2. Name it `protege-mcp` and set the URI to `http://127.0.0.1:8123/mcp?tool_profile=authoring`.
3. Leave static auth headers empty so Goose triggers OAuth automatically.

### Via `config.yaml`

```yaml
extensions:
  protege-mcp:
    name: "Protégé MCP"
    type: streamable_http
    uri: "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    enabled: true
    timeout: 300
```

When Goose initializes the extension, it opens Protégé's browser consent page — click **Allow** and
Goose caches the OAuth tokens locally.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

## Static bearer token (fallback)

```yaml
extensions:
  protege-mcp:
    name: "Protégé MCP"
    type: streamable_http
    uri: "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    enabled: true
    timeout: 300
    headers:
      Authorization: "Bearer <TOKEN>"
```

## Verify

Start Goose (desktop app or `goose session`) and ask *"Using protege-mcp, what classes are in the
active ontology?"* to confirm tool calls reach Protégé.

## Troubleshooting

- **Extension fails to initialize** — confirm Protégé's MCP server is running in the **MCP Server**
  view and that `type: streamable_http` (with an underscore) is set.
- **`401 Unauthorized`** — complete the browser OAuth prompt or switch to the static bearer token
  fallback.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
