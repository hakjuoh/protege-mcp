# Protégé MCP Post-0.9.0 Roadmap

> Status: roadmap for deferred post-`0.9.0` tracks inside Protégé; `0.8.2`–`0.8.6` (ADRs 0010–0016) and `0.9.0` (ADRs 0017–0022: Protégé Refactor/File/Tools/Reasoner/Edit menu parity, bulk annotation remediation, deprecation reference migration, multi-module editing, `ToolFamily`/`OutputSchemaProfile` scaling, read-only UI workspace/panel context `get_ui_context` + clickable Markdown entity focus links, dedicated modeling-quality audit `audit_modeling_quality`, FOL/CLIF alignment `validate_fol_alignment`, isolated abduction `diagnose_missing_inference`, cross-framework bridges `simulate_framework_merge`/`preview_bridge_module`/`compile_bridge_module`, TBox coverage `analyze_cq_coverage`, ABox/suite authoring `scaffold_abox_fixture`/`add_test_suite`/`add_conflict_suite`, bidirectional OTTR/ROBOT/Pattern IR templates `export_ontology_template`/`inspect_ontology_template`/`preview_ontology_template` + `extract_ontology_patterns`, semver `plugin_version` project policies, structured `policy_effects`, and loopback-first single-user desktop access) are implemented on `develop`.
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

## 2. Deferred post-0.9.0 tracks

Remaining ontology-authoring and integration tracks beyond `0.9.0`:

- **Standardized visualization view contracts**:
  - Expose stable, bounded JSON graph contracts on top of `get_ui_context` and existing inspection/diff/reasoning/bridge services for pattern exploration, asserted-vs-inferred diff, justification trees, and 3-column cross-framework alignment views (enabling integration with collaborative visual components).
- **Additional bidirectional template format codecs**:
  - Extend the `TemplateFormatCodec` SPI (ADR 0022) beyond the built-in `ottr`, `robot`, and `pattern_ir` codecs (for example DOSDP or LinkML) with full round-trip semantic conformance verification.

Required completion conditions:

- New tools or schema extensions follow the `0.9.0+` semver `plugin_version` policy contract, declare least-privilege capabilities in `BuiltInTool`, enforce project-root confinement, and pass the compatibility snapshot harness.

## 3. Decisions required before future implementation

Before a deferred track begins, create its applicable ADRs:

1. Standardized visualization view JSON contracts ADR (pattern exploration, asserted-vs-inferred diff, justification trees, and 3-column alignment views) (`§2`).
2. Format-specific bidirectional `TemplateFormatCodec` ADRs before adding any new built-in template codec (`§2`).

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
