---
title: Hermes Agent
parent: Connecting a client
nav_order: 10
---

# Hermes Agent
{: .no_toc }

[Hermes Agent](https://hermesagent.com/) (by Nous Research) connects natively to Streamable HTTP
MCP servers.

## Loopback (default)

### Via the CLI

```bash
hermes mcp add protege-mcp \
  --url "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

### Via `~/.hermes/config.yaml`

```yaml
mcp_servers:
  protege-mcp:
    url: "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

After editing `~/.hermes/config.yaml`, run `/reload mcp` inside an active Hermes session.

## With bearer token (shared multi-user machine or non-loopback bind)

If you enabled **Require bearer token on loopback** or bound a non-loopback address, export
`PROTEGE_MCP_TOKEN` and reference it in `~/.hermes/config.yaml`:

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

- **`401 Unauthorized`** — if bearer token auth is enabled, verify `PROTEGE_MCP_TOKEN` matches the
  **MCP Server** view.
- **Config edits not picked up** — run `/reload mcp` in your Hermes session or restart Hermes.
- **Connection refused** — start the server from Protégé's **MCP Server** view and confirm the port.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
