---
title: Connecting a client
nav_order: 3
has_children: true
permalink: /connect/
---

# Connecting a client
{: .no_toc }

How the MCP server works, how it is secured, and how to point each kind of client at it.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## The server model

The plugin runs an **embedded HTTP MCP server** inside Protégé. It serves the
[Streamable HTTP transport](https://modelcontextprotocol.io/) at:

```
http://127.0.0.1:8123/mcp
```

- It binds to **loopback (`127.0.0.1`) by default**; the **Bind address** preference can expose
  another interface (see the table below), and the broker's per-window backends stay on loopback
  regardless.
- Every request is guarded by **`Host` and `Origin` validation** (blocking DNS rebinding and
  cross-origin browser requests). On loopback, **no token is required by default** for single-user
  desktops. Shared multi-user machines are not supported; a non-loopback bind enforces the static
  bearer token automatically. See [Authorization](#authorization).
- It operates on the **active ontology** — whatever you have selected in Protégé — and its imports
  closure. Reads and edits flow through Protégé's shared `OWLModelManager`, so edits appear in the GUI
  and join the **Edit ▸ Undo** stack.

### Start and configure the server

**Settings ▸ MCP** is organized into two sub-tabs: **Server** and **Externals**.

#### Server tab

| Group | Setting | Default | Takes effect | Meaning |
| --- | --- | --- | --- | --- |
| **Connection** | **Port** | `8123` | Next start | Listen port (`1`–`65535`). Disabled when ephemeral port is checked. |
| **Connection** | **Use an ephemeral (auto-assigned) port** | off | Next start | Bind an OS-assigned port (stores port `0`). Read the bound URL from the **MCP Server** view. |
| **Connection** | **Bind address** | `127.0.0.1` | Next start | Interface the endpoint binds — presets `127.0.0.1`, `::1`, and `0.0.0.0`, or any interface address. Non-loopback addresses serve plain unencrypted HTTP on your network (Preferences shows a red warning) and automatically enforce static bearer token auth. |
| **Connection** | **Share one MCP endpoint… (broker process)** | on | Next start | Keep the configured port on a shared **broker** so one URL serves every window and instance — see [below](#one-endpoint-for-every-window-and-instance-shared-broker). |
| **Connection** | **Broker idle linger (seconds)** | `15` | Heartbeat (few seconds) | How long the broker outlives the last Protégé instance (`0`–`3600`), so a quick restart reuses the live broker and its port instead of respawning one. |
| **Startup** | **Start the server automatically when a window opens** | on | Next window | Start the MCP server automatically whenever a Protégé window opens. |
| **Safety** | **Read-only mode (block all write tools)** | off | Immediately | Reject every mutating tool; only reads and queries succeed. |
| **Safety** | **Confirm each write with a dialog** | off | Immediately | Pop a confirmation dialog in Protégé before each edit is applied (fails closed). |
| **Safety** | **Allow unrestricted local-admin paths when no project policy is loaded** | on | Immediately | Compatibility switch for caller-selected local paths and document URLs when no `.protege-mcp/project.yaml` policy is loaded. Turn off to require a project policy (`path_mode=policy_required`) — see [Project policy](../project-policy.html). |
| **Safety** | **Tool profile** | `full` | Next start | Filter the advertised and callable MCP tool surface to `full`, `authoring`, `qc-only`, or `read-only` — see [Tool profiles](../tools/#tool-profiles). |
| **Safety** | **Output schema profile** | `full` | Next start | Scale `outputSchema` advertisements in `tools/list` (`full` advertises complete schemas; `compact` caps per-tool `outputSchema` at 4 KiB; `off` omits `outputSchema` from `tools/list`). Server-side output validation always remains active — see [Output schema profiles](../tools/#output-schema-profiles). |

#### Externals tab

| Group | Setting | Meaning |
| --- | --- | --- |
| **Terminology Registries** | Registry origins, aliases, credentials & connection probes | Configure owner-only external ontology registry endpoints (`ols4` and `ontoportal`, including editable BioPortal and AgroPortal presets) and API keys stored under `~/.protege-mcp/providers/` so project policies reference aliases without embedding secrets — see [External terms](../tools/external-terms.html#owner-setup). |

The **MCP Server** view (Window ▸ Views ▸ Miscellaneous views) lets you **start/stop** the server, see
the **bound URL**, **auth mode**, and **bearer token**, **regenerate** the token, and copy a
ready-to-paste connect command.

{: .note }
> If you enable **Use an ephemeral (auto-assigned) port**, read the actual bound URL from the **MCP Server**
> view before configuring a client. For a clean switch of **Port**, **Bind address**, or **shared broker**
> settings, close all Protégé windows and reopen.

### One endpoint for every window and instance (shared broker)

By default the configured port belongs to a small **shared broker** process rather than to any single
Protégé window: the first Protégé instance starts it automatically, every window registers its own
(ephemeral-port) server behind it, and the broker exits by itself once the last Protégé instance
closes (after the configurable **idle linger** — 15 seconds by default). For you this means
`http://127.0.0.1:8123/mcp` **keeps working no matter how many Protégé windows or instances are
open** — no per-window URLs to chase.

- A **new MCP session** is routed to the window most recently connected to the broker (with
  auto-start on, effectively the newest window) and then stays pinned to that window for its
  lifetime.
- `GET /instances` (same auth) lists every window registered with the broker — all open windows
  when auto-start is on; connect a client to `/instances/{id}/mcp` to target a specific one.
- Auth and `Host`/`Origin` validation are identical to standalone mode, and the endpoint stays on
  `127.0.0.1` unless the **Bind address** preference says otherwise. The broker proxy is restricted
  strictly to `/mcp` paths with isolated backend servlets. Control-plane APIs under `/internal/*`
  use mutual HMAC-SHA256 authentication (with replay protection) and AES-256-GCM payload encryption
  keyed from the owner-only directory secret in `~/.protege-mcp/`.
- The broker resolves every accepted request to a versioned authenticated principal and forwards that
  principal only alongside the unguessable per-window broker secret. Client-supplied principal headers are
  stripped.
- The toggle lives in **Settings ▸ MCP** ("Share one MCP endpoint…"). With it off — or when the broker
  cannot be spawned — the plugin falls back to the standalone behavior below.

{: .note }
> **Standalone mode:** if the configured port is already in use when a window's server starts, the
> server binds an **ephemeral port instead of failing**. The **MCP Server** view shows the actual URL.
> The built-in **Ontology Assistant** always talks to its own window's server directly, in both modes.

## Authorization

### Default: single-user loopback (no token required)

When bound to loopback (`127.0.0.1`, `::1`, or `localhost`), Protégé MCP requires **no token by default** —
point your MCP client directly at `http://127.0.0.1:8123/mcp` and start working immediately.

Every request on `/mcp` and `/instances` is still protected by:
- **`Host` header validation** — rejects non-loopback `Host` headers (`403 Forbidden`) to block DNS rebinding.
- **`Origin` header validation** — rejects cross-origin browser requests (`403 Forbidden`) while allowing
  standard CLI/IDE MCP clients (which omit `Origin`) and loopback origins.
- **Fail-closed `Authorization` handling** — if an `Authorization` header *is* sent with an invalid or
  revoked token, the request is rejected with `401` rather than downgraded.

### Per-session workflow presets (no restart required)

You can narrow a client's active MCP tool surface per session without changing the server-wide
setting or restarting Protégé (constrained by the **Settings ▸ MCP** server `Tool profile` ceiling):

- **Query parameter**: append `?tool_profile=authoring`, `?tool_profile=qc-only`, or `?tool_profile=read-only` to your MCP endpoint URL (also selectable from the **MCP Server** view's **Preset** dropdown before clicking **Copy URL** / **Copy connect command**, and built into the **Ontology Assistant** toolbar preset which defaults to `authoring`).
- **HTTP header**: send `X-Protege-Tool-Profile: authoring|qc-only|read-only|full`.
- **MCP `initialize` metadata** (HTTP and headless `stdio`): set `params._meta.tool_profile` or `params.capabilities.experimental["protege-mcp/tool-profile"]`.

**Copy connect command** quotes endpoint URLs that contain shell-special characters, such as the
`?tool_profile=` query of a preset, so zsh passes the URL to `claude mcp add` as a single argument.

All supplied channels must agree and remain within the server `Tool profile` ceiling (requests that
widen, mix incomparable presets like `qc-only` on an `authoring` server, or specify unknown profiles
fail closed).

### Non-loopback binds: static bearer token

Protégé MCP is designed for a single user on their own desktop; other local OS users can reach
`127.0.0.1`, so do not run it on a shared multi-user machine. On a **non-loopback bind address**
(such as `0.0.0.0`), static bearer token authentication is **automatically enforced**.

Read the token from the **MCP Server** view and send it as an HTTP header on every request:

```
Authorization: Bearer <TOKEN>
```

The token is a URL-safe, 256-bit secret generated on first run. **Regenerate** it from the MCP Server
view at any time (this invalidates the old token immediately).

{: .warning }
> Treat the bearer token like a password. A non-loopback **Bind address** serves plain HTTP on your
> network — prefer keeping `127.0.0.1` and using an SSH tunnel (`ssh -L 8123:127.0.0.1:8123 <host>`)
> or a TLS-terminating reverse proxy for remote access.

## Pick your client

Ordered by popularity, with products from the same vendor grouped on a single page. On a single-user
local machine (the default), connect directly to `http://127.0.0.1:8123/mcp` with no token or browser
login required; add `Authorization: Bearer <TOKEN>` only if you enabled loopback bearer-token
enforcement or bound a non-loopback interface.

| Vendor / Client | Products covered | Guide |
| --- | --- | --- |
| **Claude** (Anthropic) | Claude Code (`claude`), Claude Desktop | [Claude](claude.html) |
| **Cursor** | Cursor IDE, Cursor CLI | [Cursor](cursor.html) |
| **VS Code & GitHub Copilot** (Microsoft / GitHub) | VS Code, GitHub Copilot CLI | [VS Code & GitHub Copilot](vs-code.html) |
| **OpenAI Codex** (OpenAI) | Codex CLI (`codex`), Codex app & IDE extension | [OpenAI Codex](codex.html) |
| **Google** | Antigravity (app & `agy` CLI), Gemini CLI (`gemini`) | [Google (Antigravity & Gemini CLI)](google.html) |
| **OpenCode** | OpenCode CLI & desktop app (`opencode`) | [OpenCode](opencode.html) |
| **Windsurf** (Cognition) | Windsurf IDE | [Windsurf](windsurf.html) |
| **Cline** | Cline IDE extension & CLI | [Cline](cline.html) |
| **OpenClaw** | OpenClaw agent gateway (`openclaw`) | [OpenClaw](openclaw.html) |
| **Hermes Agent** (Nous Research) | Hermes Agent (`hermes`) | [Hermes Agent](hermes.html) |
| **Goose** (Block) | Goose desktop app & CLI (`goose`) | [Goose](goose.html) |

{: .tip }
> Prefer to stay inside Protégé entirely? The [**Ontology Assistant**](../ontology-assistant.html) tab
> drives your local `claude` / `codex` / `agy` / `opencode` CLI back into this same server — no client configuration at all.
