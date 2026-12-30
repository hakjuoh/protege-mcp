---
title: Ontology Assistant
nav_order: 4
---

# Ontology Assistant
{: .no_toc }

A chat assistant **inside Protégé** that reads and edits your live ontology — conversationally, with no
external client to configure.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## What it is

The **Ontology Assistant** is a chat tab and view built into the plugin.
Instead of calling a model API directly, it **drives a coding-agent CLI you already have installed** —
[Claude Code](https://docs.claude.com/en/docs/claude-code) (`claude`),
[OpenAI Codex](https://github.com/openai/codex) (`codex`),
[Antigravity CLI](https://antigravity.google/docs/cli/overview) (`agy`), or
[OpenCode](https://opencode.ai/docs/) (`opencode`) — and points that CLI back at **this plugin's own MCP server**.

So the assistant reads and edits through **exactly the same tools** an external MCP client uses:

- Changes appear in the Protégé **GUI** immediately and join the **Edit ▸ Undo** stack.
- The **read-only** and **confirm-each-write** gates still apply — the chat cannot escalate past them.
- Each turn uses its own **short-lived, single-turn MCP credential**, attributed to the selected
  provider and an opaque window/chat identity. It is revoked when the turn finishes, is stopped, fails
  to launch, or the view closes; it is never persisted or reused as the manual static admin token, and it
  carries no refresh token — nothing can be exchanged for a fresh one. Its own 30-minute lease is extended
  while the CLI process remains active, so a legitimate long turn keeps working; an orphaned credential
  expires without renewal.
- **No model-provider API key is stored by Protégé.** Each CLI uses its existing login or inherited
  provider environment. OpenCode retains its authentication data and built-in/local providers, but does
  not load the user's global `opencode.json` during a privileged turn; environment-based equivalents
  should be used for custom provider endpoints so unrelated MCP/plugin definitions cannot inherit the
  short-lived Protégé token.
- **Tool contracts, compact instructions, and on-demand guides.** The Assistant injects compact global
  operating principles (`system-instruction.md`) and publishes four on-demand MCP guide resources
  (`protege://guides/exploration`, `protege://guides/authoring`, `protege://guides/verification`,
  `protege://guides/alignment-release`) covering all 118 catalog tools while prioritizing live Protégé MCP
  tools over raw shell commands. Declared ontology entity mentions in assistant replies are automatically
  linkified into clickable `protege://focus` links (while keeping copied Markdown unchanged), and inline
  `ask_user_choice` cards render inside the transcript with wrapped long options. MCP 2025-11-25
  `ToolAnnotations` are loaded from the shared `mcp-catalog.json` source of truth,
  while each tool description and relevant input-property description supplies the exact sequencing,
  argument mapping, safety, and recovery guidance needed by any MCP client. Server-side read-only,
  confirmation, authorization, isolated QC, and revision checks remain authoritative even if a client ignores a hint.

## Prerequisites

- **Install and log in to at least one CLI:**
  - Claude Code — <https://docs.claude.com/en/docs/claude-code> (then `claude` works in your terminal), or
  - Codex — <https://github.com/openai/codex> (`codex login`),
  - Antigravity CLI — <https://antigravity.google/docs/cli/install> (the executable is `agy`; use the
    official Gemini CLI migration workflow if applicable), or
  - OpenCode — <https://opencode.ai/docs/> (configure at least one model provider or local model).
- The **MCP server must be running.** The chat starts it automatically on your first message — unless
  you stopped the server yourself with **Stop** in the **MCP Server** view; an explicit Stop blocks
  every automatic start until you press **Start** again.

Only CLIs that are actually detected on your system are offered as providers.

## Using it

The collapsible **Project Explorer** separates physical project files from logical ontology IRIs. Its
title and icon-only Policy/Create/Sync/Close actions share the same top row as **New chat**, so the
filesystem tree and transcript begin at the same vertical position even when the explorer is narrow. Its
project tree shows every descendant of the directory containing `.protege-mcp` (except narrow OS noise
such as `.DS_Store` and ignored VCS/build directories), including catalogs, metadata, and alternate serializations. Dot-prefixed
directories sort first, then ordinary directories, then files; each group is case-insensitive
alphabetical. Scans are capped at 20,000 entries; a visible notice replaces silently incomplete output
when that defensive limit is reached. Recursive live watching is capped at 10,000 directories and shows
a separate degraded-state notice if exceeded. Filesystem scanning, watching, and workspace ontology loading run off Swing's Event Dispatch Thread (EDT) so large projects keep the UI responsive. Symlinks remain visible but are non-actionable and never
reclassify an outside document as a project ontology. Logical project bindings remain in the policy but
are not duplicated as a separate tree section. **External Ontologies** is split into **File** for saved
local documents (shown by filename with extension) and **Memory** for loaded ontologies without a local
file. An **Unavailable** group appears only when an unresolved import or binding has no loaded ontology.
Loaded ontology rows use the same icon provider as Protégé's active-ontology dropdown; ordinary
files have no textual type marker, every file included in the policy `workspace.files` is bold, and only
the current active ontology uses a theme-aware, contrast-checked color and an accessible active-state
description. Double-click a loaded ontology or its project file to make it active — opening an unloaded local ontology from Project Explorer stays on the **Ontology Assistant** tab, resolves parent-relative `catalog-v001.xml` imports when no policy is loaded, and offers interactive local/remote `owl:imports` resolution when needed. Right-click a
project file to add or remove `workspace` membership, or right-click an external ontology to save it
under the project root. The tree follows recursive filesystem changes and ontology save/load events
without reopening the view. Explorer selections and Protégé's top ontology dropdown both report the new
active ontology in the assistant transcript. Membership actions require a ready, valid policy and are disabled otherwise.
Closing the explorer returns a **Project Explorer** button to the top bar.

Policy status and synchronization live at the top of the explorer. Policy validation is project-scoped:
switching the active ontology to another project member or external import does not invalidate the
policy merely because its IRI differs from the `root_ontology` interoperability entry
point. Clicking the Policy status badge or double-clicking `.protege-mcp/project.yaml` in the explorer
opens the in-Protégé **Project Policy Editor** dialog, which provides **Settings** and **YAML Source**
tabs, **Create Starter** scaffolding, **Validate**,
**Sync Preferences…**, **Reload**, and atomic **Save** — with all disk I/O and validation running off the EDT.

The explorer validates both the portable policy and its owner-local terminology bindings. An active
`external_terms` provider whose alias, profile, or credential no longer exists under **Settings ▸ MCP ▸
Externals** is shown by the Policy warning icon without changing the portable policy digest. Use the
Create icon when no project policy exists, or the Sync icon to preview and atomically synchronize
the policy from saved Preferences. The synchronization button is disabled when the policy already matches
Preferences. Currently, synchronization updates `external_terms.providers`; matching provider restrictions are retained.
Policy sections and comments outside
`external_terms` remain untouched. Comments inside the replaced
`external_terms` section may be reformatted. OntoPortal origins without a credential are listed as skipped
rather than producing an invalid policy. An update is rejected if the policy changed after preview or if it
would invalidate a project-scoped credential.

1. Open the **Ontology Assistant** tab (a top-level tab), or add the **Ontology Assistant** view to any
   tab via **Window ▸ Views**.
2. **Pick a provider** (only installed CLIs appear) — and optionally a
   **model**, a **reasoning effort**, and a **tool preset** (`authoring` [default], `qc-only`,
   `read-only`, or `full`, scoped per turn within the **Settings ▸ MCP** server ceiling without
   restarting). `(default)` in the model or effort picker sends no flag, so the CLI's own configured
   default decides. The model list comes from **Settings ▸ Ontology Assistant ▸ Available models**;
   the effort list shows that CLI's accepted levels, narrowed for Codex when your local Codex
   metadata describes the selected model (or the top-level `model` in `config.toml` when set to
   **(default)** — profiles and undescribed models keep all accepted levels). If a model rejects a
   chosen effort level, the turn fails with the CLI's error and the transcript notes that the effort
   picker requested that value. Selections are remembered per provider. The transcript is one
   continuous conversation across providers: each provider keeps its own native CLI session ID, and
   switching providers hands off any completed turns that session missed (stopped turns or failed
   turns with no answer are omitted so your question is replayed on the next message, while turns
   that recovered and answered do count). Changing the model, effort, or tool preset keeps the
   current session.
3. Type a request and press **Enter** (**Shift+Enter** inserts a newline). Start with a read, then an
   edit:
   - *"What classes are in this ontology?"*
   - *"Create a class FooBar under Thing with label 'Foo Bar'."*
4. Watch the reply **stream** in. Replies render incrementally as **Markdown** while they stream —
   headings, bold/italic, lists, quotes, inline code and code blocks, rich Swing **tables**, and links
   (both `http(s)` URLs and automatically linkified `protege://focus` ontology entity mentions are
   clickable). Tool calls render as clickable, selectable disclosure rows (`▸/▾ ⚙ tool(target) ✓/✗`) that
   expand inline to show a status/duration summary bar and redacted, bounded monospace Input and
   Result/Error details. Colors derive from a theme-aware light/dark palette matching Protégé's active
   Look & Feel, and streaming updates preserve your caret selection and scrolled-up viewport. **Stop**
   cancels mid-turn. **Edit ▸ Undo** reverts any edit it made. Styled rendering is lossy to plain
   select-and-copy, so each reply keeps its **original Markdown**: a small **copy button** under the
   turn's closing reply puts that markup on the clipboard, and a **right-click menu** on the transcript
   offers **Copy** (the selection, as displayed) and **Copy message as Markdown** for any assistant
   message under the pointer.
5. Two checkboxes sit next to **New chat** in the panel:
   - **Confirm each edit** — require a confirmation dialog before any edit applies (this is the MCP
     server's confirm-writes setting, toggled live).
   - **Show reasoning** — ask the CLI for the model's reasoning and show it in the transcript (gray
     italics). Takes effect from your next message. Turning this on passes the provider's own opt-in
     flag; on an older Claude CLI that does not recognize the reasoning or effort flag, untick the
     box, set the effort picker back to **(default)**, and resend (or update the CLI). If a CLI
     warns that it ignored a requested effort value and answered at its own default, the transcript
     quotes that warning as a note after the completed reply; failed or empty turns report the
     failure or missing reply directly instead.

**New chat** clears the shared transcript and all provider session IDs for this view. Conversation
state is currently kept in memory; closing the view or restarting Protégé starts with an empty
transcript rather than silently resuming hidden CLI history. Cross-provider handoff is bounded and
keeps the newest missing turns if an unusually large exchange must be compacted.

### Interactive approvals, scoped grants, and choices

An inline, non-modal docked prompt bar above the chat composer handles interactive prompts during an
Ontology Assistant turn, queuing multiple requests when needed and cancelling pending
prompts on **Stop**, **New chat**, or view close:

- **Confirm Ontology Write** — when **Confirm each edit** is active, write operations present an inline
  confirmation card with **Allow once**, **Allow for this turn**, and **Deny** (failing closed after a
  120-second timeout).
- **Approve Scoped Capability** — when an Assistant turn requests an out-of-scope network host or
  external path, it may ask for an ephemeral, target-scoped grant strictly limited to `network:access`
  (exact lowercased host) or `filesystem:external` (exact canonical path); administrative capabilities
  (`server:admin`, `local:admin`) can never be escalated. Choose **Allow once**, **Allow for this
  session** (30-minute TTL), or **Deny**. Whenever temporary session grants are active, a **Revoke
  temporary grants** button appears above the composer (grants are also cleared on **New chat** or view close).
- **Assistant Question (`ask_user_choice`)** — the assistant can present 2–10 clickable options (with
  optional descriptions and a bold default highlight), an optional custom free-text input, and **Cancel**.

### Attachments and long pastes

The chat input accepts more than plain text:

- **Long pasted text** is compacted in the input as `[Pasted content #N: … chars]`, while the full body
  still reaches the assistant. Large bodies are buffered to a temp file and referenced by path, so a
  paste can never overflow the command line.
- **Files and images** — via the **Attach** button, **drag-and-drop**, or **clipboard paste** — become
  placeholders such as `[Image #1]` or `[File #2: name]`. Codex receives images natively (`--image`);
  OpenCode receives files natively (`--file`); Claude and Antigravity receive narrowly scoped read access.
- Deleting the placeholder before sending removes the attachment (backspace next to a placeholder
  deletes the whole token); a placeholder edited away before **Send** is reported and not sent.

## Privacy & cost

{: .warning }
> The chat sends your prompts, any attachments/pasted content, **and the ontology content the assistant
> reads** to your model provider **via the CLI**. When you switch providers, the conversation turns
> that the newly active provider missed are sent to it as handoff context. This disclosure is also
> available under **Settings ▸ Ontology Assistant ▸ General ▸ Privacy**; sending does not open a modal dialog.

When project-approved terminology access is enabled, the external registry additionally receives the
search text and the requested ontology/language filters. Provider responses return through the local MCP
server and may then be included in the model conversation.

- Each attached file or image is copied into its **own private temp folder**, and only that single-file
  copy is exposed to the CLI — never the rest of its containing folder. The temp copies are deleted when
  the turn finishes.
- OpenCode turns keep its normal authentication data but use an owner-only, empty configuration root,
  disable project configuration and external plugins, and then install only the turn's Protégé MCP
  definition. This prevents an existing local MCP/plugin from inheriting the short-lived turn token.
- **Cost and rate limits** are governed by your CLI's own subscription/account, not by Protégé.
- **Edits obey the MCP preferences** (read-only, confirm-each-write). A **Confirm each edit** checkbox
  in the panel toggles confirmation live.
- Assistant credentials never carry server-admin, external-filesystem, general `network:access`, or
  unrestricted local-admin authority. Per-turn tool access is scoped by the chat toolbar's tool
  preset picker (`authoring` [default], `qc-only`, `read-only`, `full`), bounded by **Settings ▸
  MCP** read-only, confirm-writes, and server tool-profile limits. When a valid project policy
  enables terminology providers bound to exact owner-local HTTPS origins, turns receive only the
  narrow `external-terms:read` permission (never general network access), so read-only chat and
  policy-approved terminology lookup work without widening network scope.

## Settings (Settings ▸ Ontology Assistant)

- **Client tabs** — Claude Code, Codex, Antigravity, and OpenCode have independent tabs, with **General** holding shared
  access and privacy settings. A client name is predefined but editable; changing it only changes the
  label shown in Preferences and the Assistant, not the stable identity that owns its session, model,
  and reasoning settings. This separation is also the foundation for user-created client profiles.
- **CLI path overrides** — each client tab owns its executable path. If Protégé was launched from the
  macOS **Dock/Finder**, it may not inherit your shell `PATH`, so a CLI can fail to resolve. Set an
  explicit path to the `claude`, `codex`, `agy`, or `opencode` executable in that client's tab. Detection updates while the
  field is edited.
- **Available models** — the ordered model catalog the chat's picker offers, kept separately in each
  client tab. The plugin hard-codes no model IDs: until you first save a catalog, it seeds from your
  currently selected model followed by any IDs found in that CLI's local metadata (Claude Code's
  `settings.json` / `settings.local.json`, Codex's `config.toml` and local model cache, skipping
  entries marked unlisted/unavailable and ignoring missing or unreadable files). Antigravity and
  OpenCode keep discovery user-managed so the UI thread never triggers account or provider network
  work. Type an ID and press **Add** (or **Enter**), select a row and press **Update** (or **Enter**),
  delete with **X**, and reorder a selected row with **↑** / **↓**. Edits are staged until you press
  **OK** (**Cancel** discards them); saving updates any open Assistant immediately. A deleted model
  falls back to **(default)**, and saving an empty list leaves only **(default)** (omitting
  `--model` / `-m` so the CLI's own configuration chooses). OpenCode model variants are configured
  in OpenCode itself.
- **General ▸ Assistant access** — summarizes the per-turn credential boundary (no server-admin,
  external-file, general network, or unrestricted local-admin authority) and how the toolbar preset
  picker (`authoring` [default], `qc-only`, `read-only`, `full`) scopes tools per turn under
  **Settings ▸ MCP** hard limits. Terminology lookup uses `external-terms:read` only when the active
  project policy enables a provider whose exact HTTPS origin and credentials match **Settings ▸
  MCP ▸ Externals** (no duplicate `network.allowed_hosts` entry is required).
- **General ▸ Privacy** — a non-blocking summary of what is sent to the selected model provider.

(The **Show reasoning**, **Confirm each edit**, and **tool preset** controls live in the chat panel
itself — not in this settings page.)

## Troubleshooting

- **No providers offered** — no CLI was detected. Install one, or set its explicit path in
  **Settings ▸ Ontology Assistant** (common when Protégé is launched from the Dock/Finder without your
  shell `PATH`).
- **The model picker only offers (default)** — that provider's catalog is empty because you had no
  model selected and its local metadata named none. Add the ids you use under **Settings ▸ Ontology
  Assistant ▸ Available models**. A model that is no longer in the catalog — because you deleted it —
  falls back to **(default)** rather than being sent to the CLI.
- **The reasoning effort I picked was refused, or a note says it was ignored** — supported effort
  levels depend on the model and CLI release. When a CLI rejects the effort value — or warns that it
  ignored it and answered at its own default — the transcript appends a note pointing to the effort
  picker (or to both the model and effort pickers if both share the refused value). Choose one of
  the supported values named in the error, or reset the effort picker to **(default)** so the CLI
  decides. Repeated retry failures are capped so a stuck retry loop cannot bury the transcript.
- **"The CLI exited without an answer and without reporting why"** — the turn ended cleanly and produced
  nothing: no reply, no error from the CLI, no warning to quote. There is nothing to diagnose from the
  transcript, so the message says exactly that instead of leaving a blank exchange. Send the message
  again; if it keeps happening, run that CLI in a terminal with the same message and see what it reports.
  The failed turn is not added to the conversation, so switching providers still asks your question.
- **"Not logged in" / auth errors** — log in or configure providers in the CLI first (`claude`,
  `codex login`, `agy`, or OpenCode's provider setup). The plugin spawns the CLI through a
  non-interactive login shell (`$SHELL -lc`), which sources `~/.zprofile` and `~/.zshenv` for `zsh`
  (macOS default) or `~/.bash_profile` / `~/.profile` for `bash`. Interactive rc files such as
  `~/.zshrc` are not sourced so shell banners cannot corrupt the CLI stream — put API keys and
  version-manager `PATH` exports (such as `nvm`) in `~/.zprofile`/`~/.zshenv` (or `~/.bash_profile`
  for bash) when launching Protégé from the Dock/Finder.
- **Edits don't apply** — check the chat toolbar's tool preset picker (e.g. switch from `read-only`
  or `qc-only` to `authoring` or `full`), MCP **read-only** mode, and any pending
  **confirm-each-write** dialog (Settings ▸ MCP), plus the **Confirm each edit** checkbox in the panel.
- **The chat says the server is stopped** — you stopped it explicitly (**Stop** in the **MCP Server**
  view), which blocks every automatic start, the chat's included. Press **Start** in the view to bring
  it back.
