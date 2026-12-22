# Protégé MCP Post-0.8.6 Roadmap

> Status: roadmap for remaining `0.9.0+` ontology-authoring tracks inside Protégé; `M8C` shipped in 0.8.2, `0.8.3` shipped in 0.8.3, `0.8.4` shipped in 0.8.4, `0.8.5` (ADRs 0013–0015) shipped in 0.8.5, `0.8.6` (ADR 0016) shipped in 0.8.6, and `0.9.0` Slices 1–6 plus bidirectional templates & authoring tracks (ADRs 0017–0022: Protégé menu parity, bulk annotation remediation, deprecation reference migration, multi-module editing, `ToolFamily`/`OutputSchemaProfile` scaling, UI workspace/panel context `get_ui_context` + clickable Markdown entity focus links, FOL alignment `validate_fol_alignment`, isolated abduction `diagnose_missing_inference`, cross-framework bridge tools `simulate_framework_merge`, `preview_bridge_module`, `compile_bridge_module`, suite/ABox/coverage tools `add_test_suite`, `add_conflict_suite`, `scaffold_abox_fixture`, `analyze_cq_coverage`, `audit_modeling_quality`, and bidirectional OTTR/ROBOT/Pattern IR templates `export_ontology_template`, `inspect_ontology_template`, `preview_ontology_template`) are implemented on `develop`.
> Shipped behavior belongs in [`CHANGELOG.md`](CHANGELOG.md), the user manual, and [`DESIGN.md`](DESIGN.md).

## 1. Shared product constraints

All future work must preserve these boundaries:

- OWL is the source of logical meaning. SHACL, SPARQL, competency questions, and project policy add
  closed-world or governance requirements; none silently replaces another.
- A write is resolved and checked against an isolated snapshot, then committed only after the live
  workspace revision, policy digest, authorization, and confirmation are rechecked.
- Release-critical inputs and evidence are explicit and reproducible. A required check that cannot run is
  an error, not a pass or an unexplained skip.
- Shared semantics live in `core`; delivery adapters own their environment-specific transaction behavior.
- The desktop product remains loopback-first and single-user by default. Remote multi-user hosting needs a
  separate deployment profile and threat model.
- Credentials are referenced by identifier and stored outside policy, ontology documents, manifests, logs,
  audit exports, and MCP results.
- Large results are bounded, pageable, or artifact-backed. Cancellation never permits a stale result to
  mutate the workspace or become current evidence.

## 2. Ontology Authoring, Debugging, Coverage, and Protégé UI Tools (shipped in `0.9.0` Slices 1–6)

Shipped and registered on `develop` (135 live tools total, up from 117 in 0.8.6; 48 headless
`stdio` tools unchanged), documented on the [`docs/tools/`](docs/tools/index.md) category pages.
All preserve full backward compatibility with `0.8.x` policies, CQ stores, and tool contracts:

- **Dedicated positive/negative suite & ABox fixture authoring tools**:
  - Tools: `add_test_suite`, `add_conflict_suite`, `scaffold_abox_fixture`.
  - Guided, project-confined creation of sample positive/negative ABox fixtures (e.g., CoA lot instances) paired with atomic `project.yaml` suite registration (`validation.test_suites` / `validation.conflict_suites`) and immediate dry-run verification against HermiT and SHACL.
- **Ontology-wide requirements & coverage auditing tool**:
  - Tool: `analyze_cq_coverage`.
  - Bounded traceability matrix across the full TBox signature (classes, properties, and key restrictions) versus CQs, SHACL shapes, and `test_suites`/`conflict_suites`, surfacing untested newly minted classes, unimplemented `draft` CQs, and orphaned `related_entities`.
- **Guided multi-class design-pattern authoring**:
  - Tool: `instantiate_design_pattern` (backed by project/built-in OTTR/ROBOT pattern libraries, including extracting and registering project-local ODP libraries from recurring ontology patterns).
  - Author recurring BFO/IOF multi-class patterns (e.g., `Quality` + `MeasuredValueExpression` + `Requirement` + `Role` with required `iof-av` annotations for CoA analytes) in one schema-validated step, previewed as a `KIND_TEMPLATE` change set through isolated reasoner/SHACL gates and committed as a single Undo transaction.
- **Cross-framework complex alignment & bridge-module authoring**:
  - Tools: `preview_bridge_module`, `compile_bridge_module`, `simulate_framework_merge`.
  - Compile both 1:1 SSSOM mappings and complex pattern-to-pattern alignments (e.g., Allotrope `qudt:QuantityValue` ↔ IOF `MeasuredValueExpression` + `Quality`) into standalone bridge OWL modules without violating `import_layering`, simulate importing two frameworks together in an isolated sandbox before mutating the workspace, and integrate with external alignment pipelines (e.g., Will Sobel's tooling via SSSOM / headless `stdio`).
- **Formal FOL alignment, full abduction, and detailed proof-tree tools**:
  - Tools: `validate_fol_alignment`, `diagnose_missing_inference`.
  - Parse and verify round-trip equivalence between OWL axioms and IOF FOL / Common Logic annotations (including BFO temporal-argument checks), and compute isolated counter-models, what-if axiom-completion repairs, and detailed inference proof trees.
- **Protégé GUI workspace context & interactive visual-component bridge**:
  - Live-only tool: `get_ui_context` (implemented; replaces `focus_entity_in_ui`, with click-to-focus handled by automatic `protege://focus` Markdown links in Ontology Assistant) + standardized visualization view contracts.
  - Read active/open tabs, visible panels (`showing`, `Asserted`/`Inferred` `view_mode`, `pinned`, `synchronizing`), selected entity/axiom/object, per-type last selections, recent selection history, breadcrumb trail, and active renderer directly from Protégé Desktop, and expose stable JSON graph contracts for pattern exploration, asserted-vs-inferred diff, justification trees, and 3-column cross-framework alignment views (enabling integration with collaborative visual components).
Required completion conditions:

- All `0.8.x` CQ stores (`robot-sparql-dir`, `sidecar-manifest`, `ontology-annotations`), and existing CQ/QC tools remain 100% backward-compatible. `project.yaml` is the deliberate exception: 0.9.0 drops the integer v1/v2/v3 versions for a plugin version range (`plugin_version: ">=0.9.0"`).
- Every new `0.9.0` tool declares least-privilege OAuth capabilities, enforces project-root confinement, and passes the compatibility snapshot harness.

## 3. Decisions required before future implementation

The `0.9.0` tracks in §2 are decided by ADRs 0017–0022 (`docs/adr/0.9.0-*.md`). Before any further deferred track begins, create its applicable ADR first.

## 4. Testing and definition of done

- Unit and property tests cover state machines, canonical fingerprints, authorization, redaction, bounds,
  ordering, and fail-closed aggregation.
- Cross-component tests use the same fixtures through shared core contracts and every applicable provider or
  delivery adapter.
- Template conformance tests cover deterministic compilation, source-located diagnostics, semantic axiom
  equality, expansion bounds, preview/commit drift, and failure-atomic Undo behavior.
- Filesystem and network tests cover guarded publication, symlinks, redirects, DNS/address changes,
  timeouts, retries, checksum mismatch, oversized bodies, and secret-bearing errors.
- Public tool, prompt, policy, and result changes pass the compatibility snapshot harness.
- The ordinary `mvn clean verify` path remains offline-capable.
- Every regression fix demonstrates pre-fix-red or an equivalent targeted mutant.
- Public contracts, policy/schema changes, failure semantics, and migration behavior are documented.
- Mutations are revision-safe, failure-atomic, and protected against cancellation or revocation races.
- Results and artifacts are deterministic where promised and bounded everywhere.
- User documentation, architecture documentation, and changelog are updated in the same change.
- `mvn clean verify`, version consistency, performance gates, and applicable live integration checks pass.
