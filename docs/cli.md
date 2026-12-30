---
title: Headless CLI
nav_order: 9
has_children: true
---

# Headless CLI
{: .no_toc }

Protégé MCP ships a standalone Java 17 CLI artifact, `protege-mcp-cli-<version>-all.jar`. It embeds
OWLAPI, contains no Protégé editor classes, and requires no local Maven repository after download.
(`protege-mcp-<version>.jar` is the Protégé Desktop OSGi plugin and is not a standalone launcher.)
{: .fs-6 .fw-300 }

## Commands

All commands invoke the shaded executable with:

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar <command> [options]
```

Pass `--version` (or `version`) to print the CLI version, or `--help` (also `-h`, `help`, or `<command> --help`)
to print usage to stdout and exit `0`.

| Command | Purpose |
| --- | --- |
| [`validate-policy`](#validate-policy) | Validate `.protege-mcp/project.yaml` syntax, references, and local assets |
| [`validate`](#validate) | Run the offline project-QC stages and emit JSON, Markdown, JUnit, or SARIF reports |
| [`release`](#release) | Run project-QC and release gates and stage an atomic release bundle with `manifest.json` |
| [`diff`](#diff) | Compute asserted or inferred semantic diffs between two ontologies or release manifests |
| [`template inspect`](#template-inspect) | Parse an stOTTR or ROBOT template and report structure, counts, and diagnostics |
| [`template preview`](#template-preview) | Preflight-check a template against the project ontology without mutating disk |
| [`template compile`](#template-compile) | Compile an stOTTR or ROBOT template into normalized ontology change operations |
| [`template apply`](#template-apply) | Preflight-gate and atomically apply compiled template operations to the ontology |
| [`template export`](#template-export) | Extract ontology patterns or convert templates between stOTTR and ROBOT formats |
| [`crate inspect`](#crate-inspect) | Read any RO-Crate 1.0–1.3 directory, JSON-LD file, `.zip`, or BagIt-ZIP archive |
| [`crate validate`](#crate-validate) | Offline validation of RO-Crate rules, file/BagIt hashes, SHACL shapes, and OWL terms |
| [`crate manage`](#crate-manage) | Create, update, bind OWL vocabularies, preview, and archive any RO-Crate 1.0–1.3 |
| [`crate generate`](#crate-generate) | Project-bound shortcut to generate an `ontology-project/0.9` RO-Crate from `project.yaml` |
| [`serve`](#serve) | Start the offline, project-confined headless MCP server over `stdio` |

---

## `validate-policy`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar validate-policy \
  --project .protege-mcp/project.yaml \
  [--no-network] [--no-external]
```

Validates a project policy file and prints the resolved path/root, canonical `policy_digest`,
`plugin_version` (the authored plugin version range), and structured validation issues as JSON.
It checks YAML syntax, semantic references, and local assets; installed Protégé reasoner availability
is deliberately deferred to the adapter that executes project QC.

| Option | Required | Description |
| --- | --- | --- |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the JSON output. |
| `--no-external` | No | Disables external policy assets before resolution; rejects policies that enable `filesystem.allow_external_paths` with `external_paths_forbidden`. |

---

## `validate`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar validate \
  --project .protege-mcp/project.yaml \
  [--reasoner NAME|ID] \
  [--format json|markdown|junit|sarif] \
  [--output-json FILE] [--output-junit FILE] [--output-sarif FILE] [--output-markdown FILE] \
  [--parallel N] [--graph-mode auto|asserted|entailed|both] [--obfuscate] \
  [--no-network] [--no-external]
```

Captures the policy, root ontology, complete local import closure, and validation assets in an
offline snapshot, then runs the policy's required subset of the same ordered project-QC stages used
by the plugin: interoperability, reasoner, profile, governance, structural, invariants, competency
questions, SHACL, and `provider_evidence`. Provider networking is intentionally unavailable
headlessly, so requiring that stage returns `provider_evidence_unavailable` and `gate=error`. One
classification is shared across inference-dependent stages, required missing/malformed assets fail
closed, source drift is rejected, and reports contain project-relative paths.

`validate` also runs bounded, non-executing SWRL validation over its captured offline imports closure.
JSON includes the bounded detail page plus summaries for every incompatible rule; Markdown, JUnit, and
SARIF include one finding for each such summary in the required `rules` stage. An incompatible or
incompletely covered rule set exits `1` even when the other project-QC stages pass; a rule-capture
budget failure is emitted in the requested format as `gate=error` and exits `3`. Changing
`reasoning.timeout_ms` changes the complete runtime identity but not the reviewed semantic capability
profile when every inference-relevant setting remains identical.

The repository continuously executes one versioned ontology project through both the plugin and
headless adapters and compares a committed machine-evidence record, pinning stage verdicts, finding
identity, semantic and closure fingerprints, HermiT identity, deterministic full-IRI/CURIE grounding,
release identity, and common portable artifact checksums.

| Option | Required | Description |
| --- | --- | --- |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--reasoner NAME\|ID` | No | Bundled reasoner to use (`HermiT` 1.3.8.431 with AutomataLib, `ELK` 0.5.0, or `Structural` 4.5.29, by name or factory ID). Defaults to `reasoning.reasoner` in the policy or HermiT. |
| `--format FMT` | No | Report format written to stdout: `json` (default), `markdown`, `junit`, or `sarif`. When any `--output-*` flag is given without `--format`, stdout is omitted. |
| `--output-json FILE` | No | Atomically write the JSON report to `FILE` (parent directory must exist; symlinks/directories/duplicates are rejected). |
| `--output-junit FILE` | No | Atomically write the JUnit XML report to `FILE`. |
| `--output-sarif FILE` | No | Atomically write the SARIF 2.1.0 report to `FILE`. |
| `--output-markdown FILE` | No | Atomically write the Markdown report to `FILE`. |
| `--parallel N` | No | Max concurrent workers (`1`–`64`, default `1`) for independent post-reasoning stages. |
| `--graph-mode MODE` | No | Controls whether CQs and SHACL evaluate `asserted` triples, reasoner-`entailed` triples, `both` (with inferred-only deltas), or `auto` (default). |
| `--obfuscate` | No | Strip private ABox instance IRIs, literal values, raw rows, and local paths across JSON, JUnit, and SARIF while preserving IDs, verdicts, and aggregate counts. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |
| `--no-external` | No | Redundant affirmation of fixed project-root confinement, recorded in the output. |

---

## `release`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar release \
  --project .protege-mcp/project.yaml \
  [--reasoner NAME|ID] [--dry-run] [--output DIR] [--baseline MANIFEST] \
  [--created-at UTC] [--limit N] [--no-network] [--no-external]
```

Captures one offline snapshot and runs the complete project-QC and release-only gates through the
shared headless core. It verifies the version IRI, local import provenance, fingerprint stability,
release-format round trip, optional baseline manifest, and every artifact referenced by that baseline.
The resulting bundle contains the verified ontology, JSON/Markdown/JUnit/SARIF reports, optional
asserted baseline diff, opt-in RO-Crate metadata (when the policy declares `interoperability`), and
a terminal `manifest.json` with SHA-256 checksums for every preceding artifact.

Publication stages the entire tree in an owner-only sibling directory, rechecks every project and
baseline source plus the previous output identity, then atomically replaces the directory while
preserving a checksum-named backup whose project-relative path is returned. Gate failure, source
drift, concurrent output change, staged tampering, or a rename failure cannot expose a partially
written bundle.

| Option | Required | Description |
| --- | --- | --- |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--reasoner NAME\|ID` | No | Bundled reasoner (`HermiT`, `ELK`, or `Structural`). Defaults to policy `reasoning.reasoner` or HermiT. |
| `--dry-run` | No | Compute the full bundle using the deterministic `PREVIEW` timestamp and return artifact checksums and bounded previews without writing to disk. |
| `--output DIR` | No | Override `release.output_dir`. Must stay confined beneath the project root and have an existing parent directory. |
| `--baseline MANIFEST` | No | Project-relative baseline `manifest.json` (including one inside the directory being replaced); all referenced artifact paths, byte lengths, and SHA-256 hashes are verified before comparison. |
| `--created-at UTC` | No | Explicit UTC timestamp for reproducible release output (defaults to reading the UTC clock once). |
| `--limit N` | No | Maximum entries included in bounded baseline diff / preview outputs (default: `100`). |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |
| `--no-external` | No | Redundant affirmation of fixed project-root confinement, recorded in the output. |

---

## `diff`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar diff \
  --left previous.ttl --right current.ttl \
  [--mode asserted|inferred|both] [--reasoner NAME|ID] [--include-imports] \
  [--policy FILE] [--limit N] [--timeout-ms MS] [--check] [--no-network]
```

Privately loads both ontology documents and prints the structural/semantic categories shared with
`semantic_diff`: headers/imports, entities, rename candidates, annotation changes, asserted axiom
groups, conservative compatibility classification, and — with `--mode inferred` or `--mode both` —
inferred subsumption, equivalence, module-ownership, and stage deltas from the selected bundled
reasoner.

| Option | Required | Description |
| --- | --- | --- |
| `--left FILE` | Yes | Baseline ontology document or release `manifest.json`. |
| `--right FILE` | Yes | Candidate ontology document or release `manifest.json`. |
| `--mode MODE` | No | Diff scope: `asserted` (default), `inferred`, or `both`. |
| `--reasoner NAME\|ID` | No | Bundled reasoner for `--mode inferred` or `both` (defaults to policy `reasoning.reasoner` or HermiT). |
| `--include-imports` | No | Resolve `owl:imports` against a sibling `catalog-v001.xml` and local files confined to each operand's directory (offline only). When omitted, imports use an empty placeholder and are reported in `left_unresolved_imports` / `right_unresolved_imports`. |
| `--policy FILE` | No | Project policy used for module-ownership and stage-delta checks. Only valid with `--mode inferred` or `--mode both`. |
| `--limit N` | No | Maximum items returned per diff category (`0`–`10000`, default: `100`). |
| `--timeout-ms MS` | No | Reasoner timeout in milliseconds (`1`–`3600000`, default: `120000`). |
| `--check` | No | CI gate mode: exit `1` when the ontologies differ under the active `--mode`, or `0` otherwise. Without `--check`, `diff` exits `0` regardless of differences. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

**Diffing against a release manifest:** Either `--left` or `--right` may be a release `manifest.json`
(a `.json` file containing `manifest_version`) instead of an ontology document:

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar diff \
  --left releases/1.3.0/manifest.json --right ontology.ttl
```

A manifest is resolved to its primary ontology artifact (`artifacts[0]`), relative to the manifest's
directory. Before diffing, the CLI rejects absolute paths, `..` escapes, or out-of-tree symlinks, and
verifies both the recorded byte length and SHA-256 hash against the exact bytes parsed (exiting `3` on
any integrity failure). On success, the output includes a `left_manifest`/`right_manifest` block with
`version_iri`, `artifact_path`, `sha256_verified`, and `bytes_verified`.

---

## `template inspect`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar template inspect \
  --source FILE --project FILE \
  [--format auto|robot|ottr] [--library FILE] [--verify] [--no-network]
```

Parses an stOTTR (using the Lutra-conformant expander and bundled offline `tpl.ottr.xyz` OWL/RDFS/RDF
standard library) or ROBOT TSV/CSV template, resolves prefixes and optional external library
definitions, and reports template structure, row/entity counts, optional round-trip verification
against the project ontology, and source-located diagnostic findings.

| Option | Required | Description |
| --- | --- | --- |
| `--source FILE` | Yes | Template file path confined beneath the project root. |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--format FMT` | No | Template syntax: `auto` (default), `robot`, or `ottr`. |
| `--library FILE` | No | Comma-separated external stOTTR template library file(s) confined beneath the project root. |
| `--verify` | No | Capture the project ontology and run round-trip / entity-reference verification against it. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

---

## `template preview`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar template preview \
  --source FILE --project FILE \
  [--reasoner NAME|ID] [--format auto|robot|ottr] [--library FILE] \
  [--gates LIST] [--strict] [--timeout-ms MS] [--no-network]
```

Compiles an stOTTR or ROBOT template against the project ontology and runs the same isolated preflight
gates (`reasoner`, `profile`, `governance`, `structural`) and entity-reuse analysis as
`preview_ontology_template` without mutating disk files. Exits `0` when `committable=true` and `1`
otherwise.

| Option | Required | Description |
| --- | --- | --- |
| `--source FILE` | Yes | Template file path confined beneath the project root. |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--reasoner NAME\|ID` | No | Bundled reasoner for preflight checks (`HermiT`, `ELK`, or `Structural`). Defaults to policy `reasoning.reasoner` or HermiT. |
| `--format FMT` | No | Template syntax: `auto` (default), `robot`, or `ottr`. |
| `--library FILE` | No | Comma-separated external stOTTR template library file(s) confined beneath the project root. |
| `--gates LIST` | No | Comma-separated preflight gates to run (e.g., `reasoner,profile,governance,structural`). |
| `--strict` | No | Treat preflight warnings as blocking (`committable=false`). |
| `--timeout-ms MS` | No | Preflight reasoner timeout in milliseconds (`1`–`3600000`). |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

---

## `template compile`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar template compile \
  --source FILE --project FILE \
  [--format auto|robot|ottr] [--library FILE] [--output FILE] \
  [--limit N] [--dry-run] [--no-network]
```

Deterministically compiles an stOTTR or ROBOT template into normalized ontology change operations
(`add`, `declaration`, `subclass_of`, `annotation_assertion`, etc.) and prints the compilation result
as JSON.

| Option | Required | Description |
| --- | --- | --- |
| `--source FILE` | Yes | Template file path confined beneath the project root. |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--format FMT` | No | Template syntax: `auto` (default), `robot`, or `ottr`. |
| `--library FILE` | No | Comma-separated external stOTTR template library file(s) confined beneath the project root. |
| `--output FILE` | No | Project-confined file path to write the compiled operations JSON artifact atomically. Omitting `--output` implies dry-run. |
| `--limit N` | No | Maximum compiled operations returned in the JSON response (`1`–`10000`, default: `10000`). |
| `--dry-run` | No | Compile and return preview JSON without writing `--output` to disk. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

---

## `template apply`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar template apply \
  --source FILE --project FILE \
  [--reasoner NAME|ID] [--format auto|robot|ottr] [--library FILE] \
  [--gates LIST] [--strict] [--timeout-ms MS] \
  [--output FILE] [--ontology-format FMT] [--backup] [--dry-run] [--no-network]
```

Runs the same isolated preflight gates as `template preview` and, only when `committable=true` and
`--dry-run` is not set, commits the compiled operations and atomically writes the updated ontology
after verified round-trip serialization (failing closed on lossy formats). If any preflight gate
fails, it exits `1` with `effects_prevented=true` and leaves the ontology untouched.

| Option | Required | Description |
| --- | --- | --- |
| `--source FILE` | Yes | Template file path confined beneath the project root. |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--reasoner NAME\|ID` | No | Bundled reasoner for preflight checks (`HermiT`, `ELK`, or `Structural`). Defaults to policy `reasoning.reasoner` or HermiT. |
| `--format FMT` | No | Template syntax: `auto` (default), `robot`, or `ottr`. |
| `--library FILE` | No | Comma-separated external stOTTR template library file(s) confined beneath the project root. |
| `--gates LIST` | No | Comma-separated preflight gates to run (e.g., `reasoner,profile,governance,structural`). |
| `--strict` | No | Treat preflight warnings as blocking (`committable=false`). |
| `--timeout-ms MS` | No | Preflight reasoner timeout in milliseconds (`1`–`3600000`). |
| `--output FILE` | No | Project-confined path to write the updated ontology (defaults to the project's root ontology path). |
| `--ontology-format FMT` | No | Target OWL serialization format when saving (defaults to the ontology's current format). |
| `--backup` | No | Save a `.bak` backup before atomically replacing the ontology file. |
| `--dry-run` | No | Run preflight gates and report whether the template is committable without modifying disk files. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

---

## `template export`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar template export \
  --project FILE --format robot|ottr --source FILE \
  [--from-format auto] [--library FILE] \
  [--root-class IRI] [--entities LIST] [--include-imports] [--verify] \
  [--split-instances] [--delimiter tsv|csv] [--ottr-library-mode MODE] \
  [--output FILE] [--instances-output FILE] [--overwrite] [--no-network]
```

Deterministically serializes a parsed template or ontology pattern extraction into stOTTR (`ottr`) or
ROBOT (`robot`) output, supporting cross-format conversion (`ROBOT <-> stOTTR`).

| Option | Required | Description |
| --- | --- | --- |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--format FMT` | Yes | Target output format: `robot` or `ottr`. |
| `--source FILE` | Yes | Input template or ontology file path confined beneath the project root. |
| `--from-format FMT` | No | Input template format for cross-format conversion (default: `auto`). |
| `--library FILE` | No | Comma-separated external stOTTR template library file(s) confined beneath the project root. |
| `--root-class IRI` | No | Extract a class-hierarchy pattern rooted at `IRI` from the project ontology. |
| `--entities LIST` | No | Comma-separated entity IRIs/CURIEs to extract from the project ontology. |
| `--include-imports` | No | Include imported ontologies during pattern extraction (`--root-class` / `--entities`). |
| `--verify` | No | Verify round-trip fidelity of the exported template against the project ontology (enabled automatically for extraction). |
| `--split-instances` | No | Emit stOTTR template signatures/definitions separately from instance calls. |
| `--delimiter DELIM` | No | Column delimiter for ROBOT table output: `tsv` or `csv`. |
| `--ottr-library-mode MODE` | No | Controls how stOTTR library definitions are emitted in the exported output. |
| `--output FILE` | No | Project-confined file path to write the exported template. |
| `--instances-output FILE` | No | Project-confined file path for split stOTTR instances when `--split-instances` is enabled. |
| `--overwrite` | No | Allow overwriting existing files at `--output` / `--instances-output`. |
| `--no-network` | No | Redundant affirmation of offline mode (`network=deny`), recorded in the output. |

---

## `crate inspect`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar crate inspect \
  --path DIR_OR_ARCHIVE \
  [--ontology FILE] [--include-graph] [--entity-id ID]... [--entity-type TYPE] [--limit N]
```

Reads any local RO-Crate 1.0–1.3 directory, metadata JSON/JSON-LD file, `.zip`/`.crate.zip`, or
RFC 8493 BagIt-ZIP archive without requiring `.protege-mcp/project.yaml`. Prints its RO-Crate version,
root metadata, declared profiles, Data Entities, provenance actions, ontology summaries, optional
filtered `@graph` entities, and optional drift against an OWL ontology.

| Option | Required | Description |
| --- | --- | --- |
| `--path DIR_OR_ARCHIVE` | Yes | Local crate directory, metadata JSON/JSON-LD file, `.zip`/`.crate.zip`, or BagIt-ZIP archive. |
| `--ontology FILE` | No | Local OWL ontology file used to detect metadata drift against the crate. |
| `--include-graph` | No | Include `@graph` entities in the JSON output. |
| `--entity-id ID` | No | Filter `@graph` output to specific entity `@id` values (repeatable). |
| `--entity-type TYPE` | No | Filter `@graph` output to entities matching a JSON-LD `@type`. |
| `--limit N` | No | Maximum `@graph` entities returned (default: `100`). |

---

## `crate validate`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar crate validate \
  --path DIR_OR_ARCHIVE \
  [--version 1.0|1.1|1.2|1.3] [--no-strict-files] [--shacl FILE] \
  [--ontology FILE] [--check-ontology-terms] \
  [--project FILE] [--check-project-profile] [--limit N]
```

Validates any RO-Crate 1.0–1.3 offline across composable layers without requiring
`.protege-mcp/project.yaml`: base RO-Crate rules, local file/SHA-256 and BagIt manifest integrity,
optional SHACL profile shapes, optional OWL term declarations, and optional Ontology Project Profile
0.9 checks. Exits `0` when `valid=true` and `1` otherwise.

| Option | Required | Description |
| --- | --- | --- |
| `--path DIR_OR_ARCHIVE` | Yes | Local crate directory, metadata JSON/JSON-LD file, `.zip`/`.crate.zip`, or BagIt-ZIP archive. |
| `--version VER` | No | RO-Crate specification version (`1.0`, `1.1`, `1.2`, or `1.3`); auto-detected if omitted. |
| `--no-strict-files` | No | Disable strict local file existence, SHA-256 digest, and BagIt manifest checks. |
| `--shacl FILE` | No | Offline SHACL shapes file for custom profile validation. |
| `--ontology FILE` | No | Local OWL ontology file used for ontology term verification. |
| `--check-ontology-terms` | No | Verify that ontology terms referenced in the crate are declared in `--ontology`. |
| `--project FILE` | No | Optional `.protege-mcp/project.yaml` for project-profile validation. |
| `--check-project-profile` | No | Enforce Ontology Project Profile 0.9 rules against `--project`. |
| `--limit N` | No | Maximum validation findings returned (default: `50`). |

---

## `crate manage`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar crate manage \
  --path DIR [--mode upsert|replace] [--version 1.0|1.1|1.2|1.3] \
  [--root-id ID] [--name TEXT] [--description TEXT] [--license VALUE] \
  [--main-entity ID] [--created-at UTC] [--profile URI]... [--context VALUE]... \
  [--attach PATH]... [--attach-recursive DIR]... \
  [--ontology FILE] [--bind-vocab] [--overlay] [--overlay-profile project|release|none] \
  [--root-artifact PATH] [--project FILE] \
  [--write] [--no-preview] [--archive FILE] [--archive-format zip|bagit-zip]
```

Creates or iteratively updates any RO-Crate 1.0–1.3 without requiring `.protege-mcp/project.yaml`,
previewing the resulting metadata and validation report by default and persisting atomically when
`--write` is passed.

| Option | Required | Description |
| --- | --- | --- |
| `--path DIR` | Yes | Target crate directory. |
| `--mode MODE` | No | `upsert` (default, merge updates into existing metadata) or `replace` (rebuild metadata from scratch). |
| `--version VER` | No | Target RO-Crate version: `1.0`, `1.1`, `1.2`, or `1.3`. |
| `--root-id ID` | No | Custom root dataset `@id` (e.g., detached, ARCP, or ARK identifier). |
| `--name TEXT` | No | Root dataset `name`. |
| `--description TEXT` | No | Root dataset `description`. |
| `--license VALUE` | No | Root dataset `license` URL or identifier. |
| `--main-entity ID` | No | Root dataset `mainEntity` `@id`. |
| `--created-at UTC` | No | Explicit UTC timestamp for `datePublished` and provenance actions. |
| `--profile URI` | No | Profile URI to add to `conformsTo` (repeatable). |
| `--context VALUE` | No | Additional JSON-LD `@context` URL or inline mapping (repeatable). |
| `--attach PATH` | No | Attach a local file as a Data Entity with digests (repeatable). |
| `--attach-recursive DIR` | No | Recursively attach all files under `DIR` as Data Entities (repeatable). |
| `--ontology FILE` | No | Local OWL ontology file for vocabulary binding or overlay metadata. |
| `--bind-vocab` | No | Bind OWL ontology terms from `--ontology` into the crate metadata. |
| `--overlay` | No | Apply an Ontology Project/Release metadata overlay. |
| `--overlay-profile PROFILE` | No | Overlay profile when `--overlay` is set: `project` (default), `release`, or `none`. |
| `--root-artifact PATH` | No | Relative path of the primary ontology artifact inside the crate. |
| `--project FILE` | No | Optional `.protege-mcp/project.yaml` supplying project overlay metadata. |
| `--write` | No | Atomically write `ro-crate-metadata.json` (and `ro-crate-preview.html`) to disk; omitted means preview-only. |
| `--no-preview` | No | Skip generating `ro-crate-preview.html` when `--write` is set. |
| `--archive FILE` | No | Package the crate into a deterministic archive file. |
| `--archive-format FMT` | No | Archive format for `--archive`: `zip` or RFC 8493 `bagit-zip`. |

---

## `crate generate`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar crate generate \
  --project FILE --ontology FILE \
  [--reasoner NAME|ID] [--created-at UTC] [--description TEXT] \
  [--attach FILE]... [--qc skip|run] \
  [--archive FILE] [--archive-format zip|bagit-zip] \
  [--write] [--no-network] [--no-external]
```

Ontology-project shortcut bound to `.protege-mcp/project.yaml` (requiring
`interoperability.ro_crate: true`): generates an `ontology-project/0.9` RO-Crate preview from the
loaded ontology and fixed policy, optionally runs project QC, reports drift against any existing
crate, and persists `ro-crate-metadata.json` and `ro-crate-preview.html` after self-validation when
`--write` is set.

| Option | Required | Description |
| --- | --- | --- |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml` (must enable `interoperability.ro_crate: true`). |
| `--ontology FILE` | Yes | Local OWL ontology file to describe in the crate. |
| `--reasoner NAME\|ID` | No | Bundled reasoner used when `--qc run` is selected (defaults to policy `reasoning.reasoner` or HermiT). |
| `--created-at UTC` | No | Explicit UTC timestamp for reproducible crate metadata. |
| `--description TEXT` | No | Override the root dataset `description`. |
| `--attach FILE` | No | Attach additional local project file(s) as Data Entities (repeatable). |
| `--qc MODE` | No | `skip` (default) or `run` to execute headless project QC and embed its verdict in the crate. |
| `--archive FILE` | No | Project-confined output path for a packaged archive (previewed unless `--write` is set). |
| `--archive-format FMT` | No | Archive format for `--archive`: `zip` or RFC 8493 `bagit-zip`. |
| `--write` | No | Persist `ro-crate-metadata.json`, `ro-crate-preview.html`, and any `--archive` after self-validation. |
| `--no-network` | No | Require `--ontology` to be a regular local file and record offline posture. |
| `--no-external` | No | Require `--ontology` to be a regular local file and record confined posture. |

---

## `serve`

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar serve \
  --transport stdio --project .protege-mcp/project.yaml \
  [--reasoner NAME|ID] [--capabilities CAP,...] [--output-schema full|compact|off]
```

Runs the shaded JAR as an offline, project-confined newline-delimited MCP server over `stdio`,
exposing the project-confined headless subset of tools, prompts, and guide resources. See
[Stdio MCP server](#stdio-mcp-server) below for the supported tool list, capability scopes, and transport
limits.

| Option | Required | Description |
| --- | --- | --- |
| `--transport stdio` | Yes | Transport protocol (only `stdio` is supported; always offline and project-confined). |
| `--project FILE` | Yes | Path to `.protege-mcp/project.yaml`. |
| `--reasoner NAME\|ID` | No | Initial bundled reasoner (`HermiT`, `ELK`, or `Structural`). Defaults to policy `reasoning.reasoner` or HermiT; switchable live via `set_reasoner`. |
| `--capabilities CAP,...` | No | Comma- or whitespace-separated list of exact public capability scopes narrowing the default headless profile. |
| `--output-schema MODE` | No | Controls MCP tool `outputSchema` emission: `full`, `compact`, or `off` (defaults to `PROTEGE_MCP_OUTPUT_SCHEMA` env var or `full`). |

---

## Shared confinement flags

### `--no-network`

The headless CLI performs no network access — project imports resolve only through project-confined local
module and catalog mappings, while asserted `diff` never dereferences imports. `--no-network` is
accepted on `validate-policy`, `validate`, `release`, `diff`, `crate generate`, `template inspect`,
`template preview`, `template compile`, `template apply`, and `template export` as a redundant
affirmation of `network=deny` and is recorded in the output.

### `--no-external`

`validate-policy --no-external` applies an untrusted-CI filesystem constraint: external policy assets are
disabled before resolution, and a policy that enables `filesystem.allow_external_paths` receives an
`external_paths_forbidden` validation error. Headless `validate` and `release` are unconditionally
project-confined — their workspace capture enforces the same constraint with or without the flag, so a
policy granting external paths always yields the structured `external_paths_forbidden` result — and their
`--no-external` flags are recorded affirmations of that fixed posture. The authored policy/digest is
not rewritten. The reusable PR workflow always supplies the flag.

## Stdio MCP server

`serve --transport stdio` runs the shaded JAR as a standard newline-delimited MCP child process. It exposes
only the project-confined headless operations that share completed core services, with bundled
**HermiT 1.3.8.431**, **ELK 0.5.0**, and **OWLAPI Structural 4.5.29** selectable via `--reasoner`,
`project.yaml` `reasoning.reasoner`, or live session `set_reasoner`:

- `get_headless_capabilities`
- `get_project_policy`
- `get_reasoner_capabilities`
- `validate_rules`
- `materialize_inferences`
- `commit_materialization`
- `list_mappings`
- `add_mapping`
- `update_mapping`
- `remove_mapping`
- `update_mapping_set_metadata`
- `extract_mappings_from_ontology`
- `import_sssom`
- `export_sssom`
- `validate_mappings`
- `stage_mapping_candidates`
- `preview_mapping_triage`
- `commit_mapping_triage`
- `export_ontology_template`
- `inspect_ontology_template`
- `preview_ontology_template`
- `run_project_qc`
- `run_release_gate`
- `prepare_release`
- `export_audit_log`
- `inspect_crate` (read-only RO-Crate inspection from directory, metadata file, `.zip`, or BagIt-ZIP)
- `manage_crate` (general-purpose RO-Crate creation, iterative CRUD, OWL bridge, preview, persistence, and `.zip`/`bagit-zip` archiving)
- `validate_crate` (offline RO-Crate base spec, file/SHA-256 integrity, optional SHACL profile, and optional OWL ontology term validation)
- `load_ontology` (project-confined session workspace; offline only; supports `reload`, `force`, `missing_imports`)
- `summarize_ontology`
- `get_ontology_context`
- `search_entities`
- `get_entity`
- `get_entity_context`
- `get_axioms_for_entity`
- `sparql_schema`
- `sparql_validate`
- `sparql_query`
- `list_reasoners` (list bundled HermiT, ELK, and Structural reasoners with structured OWL/SWRL capability summaries)
- `set_reasoner` (switch the active headless session reasoner by name or factory id)
- `run_reasoner`
- `get_unsatisfiable_classes`
- `get_explanations`
- `validate_ontology`
- `semantic_diff`
- `preview_change_set` (isolated private snapshot preview cached for commit, rebase, or discard)
- `commit_change_set` (atomic session commit with revision CAS, template drift detection, and session Undo push)
- `discard_change_set` (discard an uncommitted cached preview)
- `rebase_change_set` (deterministic re-resolution and fresh preflight against the current session revision)
- `undo_change` (atomic session Undo, or `peek=true` to inspect without mutating)
- `redo_change` (atomic session Redo)
- `save_ontology` (project-confined ontology save with format selection, lossy-format checks, optional verified round-trip, `.bak` backup, and atomic replacement)
- `add_competency_question`
- `list_competency_questions`
- `remove_competency_question`
- `run_competency_questions`
- `analyze_cq_coverage`
- `scaffold_abox_fixture`
- `add_test_suite`
- `add_conflict_suite`
- `validate_fol_alignment`
- `diagnose_missing_inference`
- `simulate_framework_merge`
- `preview_bridge_module`
- `compile_bridge_module`

Call `get_headless_capabilities` to inspect the effective capability profile, protocol limits,
the supported set, and the exact live Protégé tool names that are unavailable in headless mode. GUI state, Swing widgets,
dialogs, live Protégé window switching, and live-only direct editing/admin tools (`create_entity`, `apply_changes`,
`close_ontology`, etc.) are never simulated headlessly and remain omitted from `tools/list`.

The stdio server also advertises the MCP **prompts** and **resources** capabilities from the shared core catalog:

- **[Prompts](prompts/) (`prompts/list`, `prompts/get`):** exposes the headless-applicable subset of
  guided workflows (`audit_ontology`, `author_sparql_query`, `author_competency_question`,
  `triage_mappings`, and `extract_ontology_patterns`) with identical expansions to the live server,
  and excludes prompts whose primary workflow requires live-only authoring, refactoring, SWRLTab, or
  interactive UI tools.
- **[Guide resources](resources/) (`resources/list`, `resources/read`):** exposes the same static
  `text/markdown` workflow guides as the live server. Note that the guides document the full live
  catalog and therefore reference some live-only tools (such as `get_ui_context` and `create_entity`)
  that are absent from headless `tools/list`.

The process is always offline (`network="allow"` fails closed) and confines every caller-supplied document, baseline, and output
path beneath the fixed project root. `prepare_release` and `export_audit_log` default to `dry_run=true`;
an explicit false value uses the same checksum/drift/atomic-replacement safeguards as their CLI commands. `load_ontology`,
`preview_change_set`, `commit_change_set`, `rebase_change_set`, `undo_change`, and `redo_change` operate on the in-memory
headless session workspace or isolated private snapshots without mutating on-disk ontology files until `save_ontology`
is called explicitly (confined beneath the canonical project root). The server serializes workspace operations within one session, rejects inbound JSON-RPC lines over
1 MiB and outbound lines over 8 MiB, and writes only protocol messages to stdout. Startup, configuration, and transport failures
go to stderr.

Stdio authentication is the operating system's child-process boundary. The default local profile contains
the exact capabilities needed by the supported headless tools, including `server:admin` for the fixed
`export_audit_log` operation, but it has no network or external-filesystem authority. `--capabilities`
can narrow it further with a comma- or whitespace-separated list of exact public scopes, for example:

```bash
java -jar protege-mcp-cli-{{ site.version }}-all.jar serve --transport stdio \
  --project .protege-mcp/project.yaml \
  --capabilities ontology:read,filesystem:project:read
```

Capabilities never expand the fixed offline/project confinement. A read profile can validate policy, run QC,
and inspect the surface; release and materialization writes are rejected before their handlers
run when their declared capabilities are absent.

## Exit codes

- `0` — the command/gate passed. `--help` (also `-h`/`help`) and `--version` print to **stdout** and
  exit `0`.
- `1` — a validation/release gate failed: a clean, loaded, but non-passing result. `validate-policy`
  and `validate` return `1` for a policy that loaded and was fully evaluated (a canonical
  `policy_digest` was computed) but whose verdict is invalid, and `diff --check` returns `1` when the
  ontologies differ.
- `2` — a configuration or usage error: an unknown command or flag, a missing/unparseable/oversized
  policy that never reached evaluation, or a report format that is not available headlessly.
- `3` — an execution or infrastructure error: a document/workspace that could not be loaded, a required
  release stage that could not execute, source drift, unavailable verified release bytes, or a release
  manifest that failed integrity (path escape, missing artifact, or sha256 mismatch).

In `validate-policy` and `validate`, an invalid-but-loaded policy maps to exit `1` (with `policy_loaded: true`
and a canonical `policy_digest`), whereas a policy that could not be loaded or parsed exits `2` (with
`policy_loaded: false`, e.g., `policy_not_found`, `yaml_invalid`). `--help` prints usage to stdout and
exits `0`, and every JSON document ends with a trailing newline.

Release assets include SHA-256 sidecars, the project license, third-party notices, and a headless-compliance
bundle containing the GPL/LGPL texts, HermiT corresponding source JAR, and relinking instructions required
for the reasoner-bearing executable.

## Continuous integration

To gate pull requests in your own ontology repository with these commands, use the reusable
GitHub Actions workflow described on the [Ontology CI](ci.html) page. It downloads and verifies this
CLI with a fork-safe two-workflow architecture, validates the candidate policy, runs trusted full
project QC and a dry-run release preview, publishes the JSON/JUnit/SARIF evidence, reports the
asserted semantic diff, and annotates the PR.
