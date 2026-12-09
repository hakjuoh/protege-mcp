---
title: Google (Antigravity & Gemini CLI)
parent: Connecting a client
nav_order: 5
---

# Google (Antigravity & Gemini CLI)
{: .no_toc }

Connect Google's **Antigravity** (desktop app & `agy` CLI) or **Gemini CLI** (`gemini`) over
Streamable HTTP with OAuth.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Google Antigravity (App & `agy` CLI)

**Antigravity** (both `Antigravity.app` and the `agy` CLI) stores its MCP server list in
`~/.gemini/config/mcp_config.json` and supports Streamable HTTP with OAuth
(`https://antigravity.google/oauth-callback` is allowlisted by Protégé MCP).

### OAuth (recommended)

Add the server without a bearer token header — either via `agy mcp add` (flags must appear **before**
the server name):

```bash
agy mcp add --type http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

or directly in `~/.gemini/config/mcp_config.json`:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "disabled": false,
      "serverUrl": "http://127.0.0.1:8123/mcp?tool_profile=authoring"
    }
  }
}
```

Then authenticate in Antigravity:

1. Open Antigravity's MCP server panel and click **Authenticate** next to `protege-mcp`.
2. Your browser opens Protégé's consent page — click **Allow**.
3. The browser redirects to `https://antigravity.google/oauth-callback`, which displays an
   **authorization code**.
4. Copy that code, paste it back into Antigravity's authentication prompt, and confirm to finish
   connecting.

Append `?tool_profile=qc-only` or `?tool_profile=read-only` (or omit the query parameter for `full`)
to switch presets without restarting Protégé.

### Static bearer token (fallback)

If you prefer a static token from Protégé's **MCP Server** view:

```bash
agy mcp add --type http \
  --header "Authorization: Bearer <TOKEN>" \
  protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

### Verify

```bash
agy mcp list             # shows protege-mcp (http, enabled)
```

In Antigravity, ask *"Using protege-mcp, what is the active ontology?"* — it should call
`get_active_ontology` / `get_ontology_context`.

---

## Gemini CLI (`gemini`)

[Gemini CLI](https://github.com/google-gemini/gemini-cli) connects natively over Streamable HTTP and
stores user-level MCP configuration in `~/.gemini/settings.json` (or `.gemini/settings.json` per
project).

### OAuth (recommended)

```bash
# User-wide (-s user) or project-local (-s project, default)
gemini mcp add -s user -t http protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

When Gemini CLI connects, it starts a local loopback listener and opens Protégé's browser consent
page — click **Allow** to connect.

### Static bearer token (fallback)

```bash
gemini mcp add -s user -t http \
  -H "Authorization: Bearer <TOKEN>" \
  protege-mcp "http://127.0.0.1:8123/mcp?tool_profile=authoring"
```

This writes the following entry to `~/.gemini/settings.json`:

```json
{
  "mcpServers": {
    "protege-mcp": {
      "url": "http://127.0.0.1:8123/mcp?tool_profile=authoring",
      "type": "http",
      "headers": {
        "Authorization": "Bearer <TOKEN>"
      }
    }
  }
}
```

### Verify

```bash
gemini mcp list          # lists configured MCP servers and connection state
```

---

## Troubleshooting

- **Flags rejected by `agy mcp add`** — place `--type` and `--header` **before** `protege-mcp`;
  `agy mcp add` rejects flags placed after the server name.
- **Antigravity stays unauthenticated after clicking Allow** — make sure you copy the authorization
  code shown on the `antigravity.google/oauth-callback` page and paste it back into Antigravity.
- **`401 Unauthorized`** — re-run OAuth authentication or confirm the bearer token matches Protégé's
  **MCP Server** view.
- **Connection refused** — verify the MCP server is running in Protégé and the port matches.
- **Edits rejected** — check for **read-only** mode or a pending **confirm-each-write** dialog in
  Protégé (Settings ▸ MCP).
