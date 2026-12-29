---
title: "Protégé UI & Assistant"
parent: "Tools"
nav_order: 12
---

# Protégé UI & Assistant
{: .no_toc }

Live Protégé Desktop UI inspection and Ontology Assistant interaction tools. These tools apply only to
the live Protégé Desktop plugin (not the headless CLI): `get_ui_context` is available to both the
in-app Ontology Assistant and external MCP clients connected to Protégé, while `ask_user_choice` is
available exclusively inside Ontology Assistant sessions.

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## `get_ui_context`

Read the current Protégé Desktop UI workspace and panel context, including active/open tabs, visible panels (`showing`, `view_mode` Asserted/Inferred, `pinned`, `synchronizing`), current entity/axiom/object selections, per-entity-type last selections, recent selection history, breadcrumb trail, active entity renderer, hidden annotation IRIs, and workspace/reasoner summary.

*Read-only (no ontology or GUI mutation; exposed to both Ontology Assistant and external MCP clients when connected to Protégé Desktop). Capability: `ontology:read`. Profiles: `read-only`, `authoring`, `full` (not `qc-only`).*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `tab_id` | string | no | — | Optional Protégé workspace tab ID or label whose panels to inspect in `views`. When omitted, inspects the active tab (or `last_non_assistant_tab` when the Ontology Assistant tab is active). |
| `include_all_tabs` | boolean | no | `false` | When `true`, include each open tab's panel list under `open_tabs[].views`. |
| `history_limit` | integer | no | `10` | Maximum number of recent Protégé UI entity selections to return in `recent_selections` (`0`–`25`; `0` omits history entries). |

**Returns**

- `ui_available`: boolean — whether Protégé Desktop's `OWLWorkspace` is attached.
- `active_tab`: object or null — `{id, label, assistant_tab}`.
- `last_non_assistant_tab`: object or null — `{id, label}` of the most recently active non-assistant working tab.
- `inspected_tab_id`: string or null — ID of the tab whose panels are returned in `views`.
- `open_tabs`: array of objects — `{id, label, active, assistant_tab, view_count}` (plus `views` when `include_all_tabs=true`).
- `views`: array of objects — `{id, name, showing, view_mode, pinned, synchronizing}` for each panel in `inspected_tab_id`.
- `selected_entity`: object or null — `{iri, entity_type, label, rendered_name}`.
- `selected_axiom`: object or null — `{axiom_type, manchester, ontology_iri}`.
- `selected_object`: object or null — `{object_type, manchester}`.
- `last_selected_by_type`: object — nullable `{iri, entity_type, label, rendered_name}` entries for `class`, `object_property`, `data_property`, `annotation_property`, `individual`, and `datatype`.
- `recent_selections`: array of objects — most-recent-first `{iri, entity_type, label, rendered_name}` selection history.
- `breadcrumb_trail`: array of objects — `{label, iri, entity_type, relationship}` from Protégé's breadcrumb bar.
- `renderer`: object or null — `{renderer_name, display_mode}` describing how Protégé currently renders entity names.
- `hidden_annotation_iris`: array of strings — annotation property IRIs currently hidden in Protégé's UI.
- `workspace`: object — `{active_ontology_iri, active_ontology_dirty, loaded_ontology_count, dirty_ontology_iris, reasoner: {name, status, classified, in_progress}}`.
- `message`: string — status summary.

---

## `ask_user_choice`

Present a structured multi-option question to the user in the Ontology Assistant and return the selected option or cancellation. Available only during an active interactive Ontology Assistant session; non-interactive MCP clients receive a structured error.

*Read-only.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `question` | string | yes | — | Clear question to present to the user. |
| `options` | array | yes | — | 2 to 10 option objects (`{id, label, description?}`). |
| `allow_custom` | boolean | no | false | Whether the user may enter a custom free-text response. |
| `default_option` | string | no | — | Optional option `id` to highlight as default. |

**Returns**

- `answered`: boolean indicating whether the user selected an option (`true`) or cancelled/timed out (`false`).
- `selected_id`, `selected_label`: selected option id and label (or `null` when not answered).
- `custom_text`: optional custom text when `allow_custom` was used.
- `reason`: optional status reason (`"cancelled"`, `"timeout"`, etc.) when `answered` is `false`.

---

## `list_plugins`

Discover Protégé plugins and OSGi bundles installed in the running framework together with probe status for every registered external plugin bridge (such as the SWRLTab bridge).

*Read-only. Capability: `ontology:read`. Profiles: `qc-only`, `read-only`, `authoring`, `full`.*

**Arguments**

| Name | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `include_system_bundles` | boolean | no | `false` | Include low-level OSGi framework and core platform bundles in `plugins`. |
| `bridge_id` | string | no | — | Optional external plugin bridge identifier to filter `bridges` (e.g. `swrltab`). |

**Returns**

- `osgi_available`: boolean — whether an OSGi `BundleContext` is attached.
- `plugin_count`: integer — number of returned plugin bundles.
- `plugins`: array of bundle objects `{bundle_id, symbolic_name, name, version, state, vendor, protege_plugin, matched_bridges}`.
- `bridge_count`: integer — number of probed external plugin bridges.
- `bridges`: array of probe objects `{bridge_id, display_name, description, status, capabilities, mcp_tools, bundle_symbolic_name, bundle_version, bundle_state, target_plugin, plugin_registry_url, plugins_directory, user_plugins_directory, detail}`.
- `message`: string — status summary.
