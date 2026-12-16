---
title: Goose
parent: Connecting a client
nav_order: 11
---

# Goose
{: .no_toc }

[Goose](https://block.github.io/goose/) (by Block, desktop app and CLI) connects natively to
Streamable HTTP MCP servers (`type: streamable_http`).

Configuration file locations:

- **macOS / Linux**: `~/.config/goose/config.yaml`
- **Windows**: `%APPDATA%\Block\goose\config\config.yaml`

## Loopback (default)

### Via `goose configure`

```bash
goose configure
```

1. Select **Add Extension** ▸ **Remote Extension (Streamable HTTP)**.
2. Name it `protege-mcp` and set the URI to `http://127.0.0.1:8123/mcp?tool_profile=authoring`.
3. Leave auth headers empty on a single-user local desktop.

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

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

## With bearer token (shared multi-user machine or non-loopback bind)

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
- **`401 Unauthorized`** — if bearer token auth is enabled, verify the `Authorization: Bearer <TOKEN>`
  header matches Protégé's **MCP Server** view.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
