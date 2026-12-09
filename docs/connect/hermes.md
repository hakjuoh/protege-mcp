---
title: Hermes Agent
parent: Connecting a client
nav_order: 10
---

# Hermes Agent
{: .no_toc }

[Hermes Agent](https://hermesagent.com/) (by Nous Research) supports Streamable HTTP MCP servers
with **OAuth 2.1 + PKCE and Dynamic Client Registration** via a local loopback listener, storing
tokens under `~/.hermes/mcp-tokens/`.

## OAuth (recommended)

### Via the CLI

```bash
hermes mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring" \
  --auth oauth

hermes mcp login protege-mcp
```

`hermes mcp login` opens Protégé's browser consent page — click **Allow** and Hermes persists and
refreshes the OAuth tokens automatically.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

### Via `~/.hermes/config.yaml`

```yaml
mcp_servers:
  protege-mcp:
    url: "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    auth: "oauth"
```

After editing `~/.hermes/config.yaml`, run `/reload mcp` inside an active Hermes session (or
`hermes mcp login protege-mcp`).

## Static bearer token (fallback)

If you need a static bearer token instead of OAuth, export `PROTEGE_MCP_TOKEN` and reference it in
`~/.hermes/config.yaml`:

```yaml
mcp_servers:
  protege-mcp:
    url: "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    headers:
      Authorization: "Bearer ${PROTEGE_MCP_TOKEN}"
```

## Verify

In a Hermes session, ask *"Using protege-mcp, what classes are in the active ontology?"* to confirm
tool calls reach Protégé.

## Troubleshooting

- **`401 Unauthorized`** — run `hermes mcp login protege-mcp` to refresh or redo OAuth consent.
- **Config edits not picked up** — run `/reload mcp` in your Hermes session or restart Hermes.
- **Connection refused** — start the server from Protégé's **MCP Server** view and confirm the port.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
