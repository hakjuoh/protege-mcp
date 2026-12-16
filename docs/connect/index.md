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
- It **requires authorization on every request** (see [Authorization](#authorization)).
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
| **Connection** | **Bind address** | `127.0.0.1` | Next start | Interface the endpoint binds — presets `127.0.0.1`, `::1`, and `0.0.0.0`, or any interface address. Non-loopback addresses serve plain unencrypted HTTP on your network (Preferences shows a red warning), and OAuth authorization stays **same-machine only** regardless. |
| **Connection** | **Share one MCP endpoint… (broker process)** | on | Next start | Keep the configured port on a shared **broker** so one URL serves every window and instance — see [below](#one-endpoint-for-every-window-and-instance-shared-broker). |
| **Connection** | **Broker idle linger (seconds)** | `15` | Heartbeat (few seconds) | How long the broker outlives the last Protégé instance (`0`–`3600`), so a quick restart reuses the live broker and its port instead of respawning one. |
| **Startup** | **Start the server automatically when a window opens** | on | Next window | Start the MCP server automatically whenever a Protégé window opens. |
| **Safety** | **Read-only mode (block all write tools)** | off | Immediately | Reject every mutating tool; only reads and queries succeed. |
| **Safety** | **Confirm each write with a dialog** | off | Immediately | Pop a confirmation dialog in Protégé before each edit is applied (fails closed). |
| **Safety** | **Require in-Protégé confirmation dialog for OAuth consent** | off | Immediately | Add an out-of-band confirmation dialog in the active Protégé window on top of browser OAuth approval (fails closed when headless or dismissed). Recommended on shared multi-user machines or when untrusted local processes share loopback access. |
| **Safety** | **Allow unrestricted local-admin paths when no project policy is loaded** | on | Immediately | Compatibility switch for caller-selected local paths and document URLs when no `.protege-mcp/project.yaml` policy is loaded. Turn off to require a project policy (`path_mode=policy_required`) — see [Project policy](../project-policy.html). |
| **Safety** | **Tool profile** | `full` | Next start | Filter the advertised and callable MCP tool surface to `full`, `authoring`, `qc-only`, or `read-only` — see [Tool profiles](../tools/#tool-profiles). |

#### Externals tab

| Group | Setting | Meaning |
| --- | --- | --- |
| **Terminology Registries** | Registry origins, aliases, credentials & connection probes | Configure owner-only external ontology registry endpoints (`ols4` and `ontoportal`, including editable BioPortal and AgroPortal presets) and API keys stored under `~/.protege-mcp/providers/` so project policies reference aliases without embedding secrets — see [External terms](../tools/external-terms.html#owner-setup). |

The **MCP Server** view (Window ▸ Views ▸ Miscellaneous views) lets you **start/stop** the server, see
the **bound URL** and **bearer token**, **regenerate** the token, **revoke** OAuth clients, and copy a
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
- Auth is unchanged (bearer token or OAuth) and the endpoint stays on `127.0.0.1` unless the
  **Bind address** preference says otherwise. The broker keeps its OAuth client registrations in
  `~/.protege-mcp/oauth.json`. The broker proxy is restricted strictly to `/mcp` paths with isolated
  backend servlets. Same-OS-user internal management APIs — `GET /internal/clients`,
  `POST /internal/revoke-client` with `client_id`, and `POST /internal/terminate-session` with
  `session_id` — back the **MCP Server** view's Connected-clients table when the broker owns the
  endpoint. They are protected by mutual HMAC-SHA256 authentication (with replay protection) and
  AES-256-GCM payload encryption keyed from the owner-only directory secret, are not MCP client
  endpoints, and never return tokens. Revocation invalidates tokens, drops the client's pinned
  sessions, terminates its
  in-flight and queued proxied requests at the broker (the response reports
  `in_flight_termination=true` and `terminated_in_flight_requests` when any were cut), and confirms
  a commit fence across every registered window so no revoked work can commit once the fence is
  confirmed.
- The broker resolves every accepted bearer token to a versioned authenticated principal and forwards that
  principal only alongside the unguessable per-window broker secret. Client-supplied principal headers are
  stripped. Backend MCP transport context receives the verified identity/capabilities, and session pins reject
  replay from a different OAuth client or grant.
- The toggle lives in **Settings ▸ MCP** ("Share one MCP endpoint…"). With it off — or when the broker
  cannot be spawned — the plugin falls back to the standalone behavior below.

{: .note }
> **Standalone mode:** if the configured port is already in use when a window's server starts, the
> server binds an **ephemeral port instead of failing**. The **MCP Server** view shows the actual URL.
> The built-in **Ontology Assistant** always talks to its own window's server directly, in both modes.

## Authorization

Two auth modes are supported **in parallel** — pick whichever your client makes easiest.

### OAuth (recommended)

OAuth-capable clients (such as Claude Code) need no token to copy:

1. The client connects and receives a `401` with OAuth **discovery metadata**.
2. It **registers dynamically** ([RFC 7591](https://www.rfc-editor.org/rfc/rfc7591)) and opens a
   **browser consent page** (protected by local `Host`, mandatory same-origin `Origin` and Fetch Metadata
   checks, single-use `HttpOnly; SameSite=Strict` consent-cookie CSRF binding, and anti-framing
   `Content-Security-Policy: frame-ancestors 'none'` / `X-Frame-Options: DENY` headers) that discloses
   every resolved capability and offers a read-only downgrade option for high-privilege grants.
3. You click **Allow** in the browser — and you're connected. (If **Require in-Protégé confirmation dialog
   for OAuth consent** is enabled under **Settings ▸ MCP ▸ Server ▸ Safety**, you also confirm the
   out-of-band dialog in the active Protégé window, which fails closed if dismissed or headless.)

The consent page shows the requested OAuth scope. The compatibility scope `mcp` (and a scope omitted by
older clients) keeps the full local-admin profile. A client that explicitly requests `read` receives only
`ontology:read`: it can call ordinary ontology/query tools but cannot curate, administer, release, or read
caller-selected project files. Advanced clients may request one or more exact capability scopes:

| Scope | Authority |
| --- | --- |
| `ontology:read` | Read/query the live ontology. Alias: `read`. |
| `ontology:curate` | Apply or manage curation/change-set operations. |
| `ontology:admin` | Change ontology identity/imports/workspace/reasoner administration. |
| `ontology:release` | Run release gates and preparation. |
| `filesystem:project:read` / `filesystem:project:write` | Read/write project-confined files; required in addition to the tool's ontology capability. |
| `filesystem:external` | Permit an outside-project path only when project policy also opts in. |
| `external-terms:read` | Query only `search_external_terms`, `inspect_external_term`, and `propose_term_reuse`; also requires `ontology:read`, `filesystem:project:read`, and an enabled policy provider whose alias resolves to an exact owner-bound HTTPS origin. It does not imply `network:access`. |
| `network:access` | Permit a network-capable request only when request and project policy also allow it. |
| `server:admin` | Server administration operations. |
| `profile:full`, `profile:authoring`, `profile:qc-only`, `profile:read-only` | Restrict the session's `tool-profile` ceiling (`profile:*` alone implies that profile's baseline capabilities; combine with `mcp` or explicit capabilities as needed). |

Capabilities compose literally: requesting `ontology:read filesystem:project:read` grants both; one does
not silently imply another. Every tool declares its required capabilities centrally and is
checked before its handler runs, identically through the shared broker and a standalone window. The global
Protégé read-only/confirm-write settings, server `Tool profile` ceiling, and project path/network policy remain additional hard ceilings.
Unknown scopes are rejected before consent and token issuance.

### Per-session workflow presets (no restart required)

You can narrow a client's active MCP tool surface per session without changing the server-wide
setting or restarting Protégé (constrained by the active OAuth token and **Settings ▸ MCP** server
`Tool profile` ceiling):

- **Query parameter**: append `?tool_profile=authoring`, `?tool_profile=qc-only`, or `?tool_profile=read-only` to your MCP endpoint URL (also selectable from the **MCP Server** view's **Preset** dropdown before clicking **Copy URL** / **Copy connect command**, and built into the **Ontology Assistant** toolbar preset which defaults to `authoring`).
- **HTTP header**: send `X-Protege-Tool-Profile: authoring|qc-only|read-only|full`.
- **MCP `initialize` metadata** (HTTP and headless `stdio`): set `params._meta.tool_profile` or `params.capabilities.experimental["protege-mcp/tool-profile"]`.

**Copy connect command** quotes endpoint URLs with preset query parameters so zsh treats the URL
as a single argument.

All supplied channels must agree and remain within the server and OAuth `profile:<id>` ceiling
(requests that widen, mix incomparable presets like `qc-only` on an `authoring` server, or specify
unknown profiles fail closed).

This parity requires the current broker protocol. During a mixed-version restart, a broker older than
`0.6.0` cannot forward scoped principal metadata, so its already-authenticated requests temporarily use the
legacy local-admin compatibility profile. Restart or upgrade that broker before relying on a restricted scope.

Registered clients and their tokens are **persisted** — to Protégé's preferences in standalone mode,
to `~/.protege-mcp/oauth.json` when the broker owns the endpoint — so a client that authorized once
keeps working across restarts. Access tokens **expire after 30 days**, and refresh tokens have a bounded
**60-day lifetime** and **90-day absolute grant ceiling**, are **rotated on every use**, and reuse of a
rotated refresh token revokes the entire grant family. The client list **cleans
itself up**: when a client that re-registered under the same name completes authorization, its old
registrations are dropped; a registration that never finishes authorizing disappears after an hour;
and a client silent for 60 days is removed, tokens and all. Revoke a client from the **MCP Server**
view — in standalone mode and, since 0.7.1, when the shared broker owns the endpoint — to force
re-authorization at any time; broker-mode revocation also drops the client's pinned sessions, cuts
its in-flight proxied requests, and fences every window against further revoked work. The
broker persists unacknowledged backend fences in owner-only `revocations.json` and retries them
against unavailable or later-registering windows. Token refresh and RFC 7009 grant revocation are
serialized so refresh cannot recreate a revoked grant. The write-ahead journal is capped at 1,024
entries and 2 MiB; exhaustion or persistence failure leaves the token live and returns a service
failure instead of claiming revocation. Once the empty-registry linger expires, registration is
sealed, OAuth deletion is durably replayed, and the journal is compacted before broker shutdown.
A heartbeat-stale or unregistered process whose OS PID is still alive, and any endpoint removed or replaced
by a heartbeat, stays in a revocation-only quarantine and prevents compaction until the PID exits.
Quarantined endpoints are never eligible for MCP routing, and an internal version-takeover shutdown is
refused while any remain. Aggregate broker registration is capped at 32 processes with 128 windows each;
retired endpoints have a separate 4,096-entry fail-closed bound. The **browser consent step works from this machine only** — a remote peer gets a `403` pointing at the static bearer token — whatever the bind address. By default, approving in the browser completes authorization in one step (protected by a single-use `HttpOnly; SameSite=Strict` consent cookie, mandatory same-origin `Origin` and Fetch Metadata checks, local `Host` validation, and `frame-ancestors 'none'` / `X-Frame-Options: DENY` headers); an optional **Require in-Protégé confirmation dialog for OAuth consent** setting is available under **Settings ▸ MCP** if you also want an in-app confirmation prompt. Endpoints are plain HTTP on loopback
([RFC 8252](https://www.rfc-editor.org/rfc/rfc8252) exempts loopback redirects from HTTPS).

### Static bearer token

Read the token from the **MCP Server** view and send it as an HTTP header on every request:

```
Authorization: Bearer <TOKEN>
```

The token is a URL-safe, 256-bit secret generated on first run. **Regenerate** it from the MCP Server
view at any time (this invalidates the old token).

{: .warning }
> Treat the bearer token like a password. The static token and compatibility `mcp` OAuth scope carry the
> full local-admin profile. A deliberately read-scoped OAuth grant is least-privilege, but is still
> sensitive. A non-loopback **Bind address** makes the endpoint reachable from your network. Prefer OAuth
> where the client supports it.

## Pick your client

Ordered by popularity, with products from the same vendor grouped on a single page. **OAuth** (click
**Authenticate** / run `login` → click **Allow** in the browser) is preferred wherever the client
supports it; static bearer tokens are kept as a fallback.

| Vendor / Client | Products covered | OAuth callback | Guide |
| --- | --- | --- | --- |
| **Claude** (Anthropic) | Claude Code (`claude`), Claude Desktop | Loopback (`claude` / `mcp-remote`) | [Claude](claude.html) |
| **Cursor** | Cursor IDE, Cursor CLI | `cursor://anysphere.cursor-mcp/oauth/callback` (allowlisted) | [Cursor](cursor.html) |
| **VS Code & GitHub Copilot** (Microsoft / GitHub) | VS Code, GitHub Copilot CLI | `https://vscode.dev/redirect` (allowlisted) / loopback | [VS Code & GitHub Copilot](vs-code.html) |
| **OpenAI Codex** (OpenAI) | Codex CLI (`codex`), Codex app & IDE extension | Loopback | [OpenAI Codex](codex.html) |
| **Google** | Antigravity (app & `agy` CLI), Gemini CLI (`gemini`) | `https://antigravity.google/oauth-callback` (allowlisted, copy-paste code) / loopback | [Google (Antigravity & Gemini CLI)](google.html) |
| **OpenCode** | OpenCode CLI & desktop app (`opencode`) | Loopback | [OpenCode](opencode.html) |
| **Windsurf** (Cognition) | Windsurf IDE | Loopback | [Windsurf](windsurf.html) |
| **Cline** | Cline IDE extension & CLI | Loopback (CLI); token fallback for VS Code ext | [Cline](cline.html) |
| **OpenClaw** | OpenClaw agent gateway (`openclaw`) | Loopback (`127.0.0.1:8989/oauth/callback`) | [OpenClaw](openclaw.html) |
| **Hermes Agent** (Nous Research) | Hermes Agent (`hermes`) | Loopback | [Hermes Agent](hermes.html) |
| **Goose** (Block) | Goose desktop app & CLI (`goose`) | Loopback | [Goose](goose.html) |

{: .note }
> **OAuth `redirect_uri` policy:** Protégé MCP automatically allows all RFC 8252 loopback HTTP
> callbacks (`http://localhost:<port>/...`, `http://127.0.0.1:<port>/...`,
> `http://[::1]:<port>/...`) plus an exact-match allowlist for known static non-loopback callbacks
> (`https://antigravity.google/oauth-callback`, `https://vscode.dev/redirect`,
> `https://insiders.vscode.dev/redirect`, `https://claude.ai/api/mcp/auth_callback`,
> `https://claude.com/api/mcp/auth_callback`, and `cursor://anysphere.cursor-mcp/oauth/callback`).
> For security, dynamic, wildcard, or unallowlisted custom-scheme `redirect_uri`s are intentionally
> not supported; any client that uses one (and fails with `invalid_redirect_uri`) should use the
> static bearer token fallback.

{: .tip }
> Prefer to stay inside Protégé entirely? The [**Ontology Assistant**](../ontology-assistant.html) tab
> drives your local `claude` / `codex` / `agy` / `opencode` CLI back into this same server — no client configuration at all.
