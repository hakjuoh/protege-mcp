---
title: RO-Crate & RDFC
nav_order: 10
has_children: true
permalink: /interoperability/
---

# RO-Crate and RDFC interoperability
{: .no_toc }

Protégé MCP provides **general-purpose RO-Crate 1.0–1.3 authoring, inspection, offline validation,
and archive packaging** (`inspect_crate`, `manage_crate`, `validate_crate`, plus `protege-mcp-cli crate`),
an **OWL ↔ RO-Crate bridge** (vocabulary binding, ontology packaging overlays, ABox/SPARQL
`CONSTRUCT` projection, and active-ontology term checks), and **opt-in project policy + W3C
RDFC-1.0 dataset identity** for governed ontology releases.
{: .fs-6 .fw-300 }

## Table of contents
{: .no_toc .text-delta }

1. TOC
{:toc}

---

## Architecture overview

Protégé MCP separates portable standards-based packaging from its local project policy overlay:

| Layer | Role | Requires `project.yaml`? |
| --- | --- | --- |
| **General RO-Crate 1.0–1.3** | Author, iteratively update, inspect, validate (including offline SHACL profile shapes), preview (`ro-crate-preview.html`), and package (`.zip` or RFC 8493 `bagit-zip`) any RO-Crate — WorkflowHub/WRROC, DataPLANT ARC/ISA, Five Safes, OME-Zarr, LDaCA/OCFL, detached crates, or custom community profiles. | **No** |
| **OWL ↔ RO-Crate bridge** | Bind declared OWL prefixes/terms into `@context`, project OWL ABox individuals or SPARQL `CONSTRUCT` subgraphs into `@graph`, validate `@graph` terms against the active ontology, or apply the Ontology Project/Release packaging overlay (`pmcp:` metrics, imports DAG, scholarly metadata, and QC evidence). | **Optional** (enables `qc_mode="run"` and policy fallbacks) |
| **Opt-in Project Policy & RDFC-1.0** | `.protege-mcp/project.yaml` execution overlay declaring the [Ontology Project RO-Crate Profile 0.9](../profiles/ontology-project/0.9/), required QC stages, release bundles ([Ontology Release RO-Crate Profile 0.9](../profiles/ontology-release/0.9/)), and W3C RDFC-1.0 + SHA-256 root-dataset identity. | **Yes** (opt-in via `interoperability`) |

RO-Crate metadata is portable and readable by any RO-Crate-aware tool without understanding
`.protege-mcp/project.yaml`. Conversely, the RDFC-1.0 digest identifies the asserted root RDF
dataset; it does not replace RO-Crate metadata or file checksums.

---

## General-purpose RO-Crate management (standalone or OWL-bridged)

Three orthogonal MCP tools — available on both the live Protégé server and the headless `stdio`
server — cover the full RO-Crate lifecycle with or without `.protege-mcp/project.yaml`:

- **[`inspect_crate`](../tools/policy-release.html#inspect_crate)** — strictly read-only inspection
  of a local directory, metadata file (`ro-crate-metadata.json` / `.jsonld`), `.zip` / `.crate.zip`
  archive, or RFC 8493 BagIt-ZIP archive. Reports RO-Crate version, root `Dataset` metadata,
  detached/non-`./` root status, `@context` entries, declared profiles, entity type counts,
  local/directory/remote Data Entities with existence checks, provenance `Action` records, ontology
  summaries, optional filtered `@graph` entities, and drift against the active ontology when an
  ontology snapshot is tracked.
- **[`manage_crate`](../tools/policy-release.html#manage_crate)** — preview-first (`write=false` by
  default) authoring, iterative `upsert` or `replace` updates, OWL bridging, atomic persistence of
  metadata + universal `ro-crate-preview.html`, and optional deterministic `.zip` or RFC 8493
  `bagit-zip` archive packaging. Supports:
  - RO-Crate **1.0, 1.1, 1.2, and 1.3** (defaults to preserving an existing crate's version, or
    **`1.2`** for new general crates);
  - arbitrary `@context` extensions (external context URLs, prefix maps, inline terms);
  - multiple declared profiles (`conformsTo` + contextual `Profile` / `CreativeWork` entities);
  - arbitrary `mainEntity` and root `@id` / `@type` lists (including detached `arcp://`, `ark:`,
    OCFL, and URI-rooted crates);
  - open `@graph` entity CRUD (`upsert_entities`, `merge_entities`, `remove_entities`,
    `prune_references`);
  - local files, recursive nested directory `Dataset` trees (`attach_paths` with `recursive: true`,
    per-path role metadata, `contentSize`, and streaming SHA-256 via `wfrun:sha256`), and remote
    URI Data Entities.
- **[`validate_crate`](../tools/policy-release.html#validate_crate)** — strictly read-only offline
  validation across five composable layers:
  1. Base RO-Crate 1.0–1.3 specification and reference integrity;
  2. Local file/directory existence, SHA-256 digest verification, and BagIt manifest verification
     (gracefully skipping remote URI entities);
  3. Optional **SHACL profile validation** (`shacl_shapes` / `shacl_shapes_path`) over the crate's
     offline-expanded RDF graph for any community or custom profile;
  4. Optional **active OWL ontology term verification** (`check_ontology_terms=true`) checking that
     `@graph` types and properties in active ontology namespaces are declared;
  5. Optional strict **Ontology Project RO-Crate Profile 0.9** validation
     (`check_project_profile=true`) against `project.yaml`.

### OWL ↔ RO-Crate bridging

When an OWL ontology is loaded, `manage_crate` composes three optional bridges in a deterministic
execution order so explicit caller overrides always win:

```text
@context / bind_ontology_vocabulary
  -> profiles
  -> ontology_overlay
  -> project_abox
  -> upsert_entities
  -> attach_paths
  -> root_properties / main_entity
```

- **`bind_ontology_vocabulary`** — binds declared prefixes (and optionally local class/property
  terms) from the active OWL ontology (and optionally its imports closure) into `@context`, paired
  with `validate_crate(check_ontology_terms=true)`.
- **`ontology_overlay`** — applies the Ontology Project or Release packaging overlay from the active
  ontology, with or without `project.yaml`:
  - emits version-free `pmcp:` (`https://hakjuoh.github.io/protege-mcp/terms/ontology#`) ontology
    metrics, hoisted `PropertyValue` entity-type counts, streaming-hashed bound module `File`
    entities, canonical `pmcp:imports` DAG edges, `#ontology` IDs for anonymous ontologies, and
    detached external import entries;
  - maps rich FAIR & scholarly metadata from ontology annotations (`dcterms:`, `dc:`, `owl:`,
    `foaf:`, `schema:`, `rdfs:`, `skos:`) and optional policy/caller fallbacks — including canonical
    SPDX license enrichment for recognized open licenses, `author`, `contributor`, `publisher`,
    `maintainer`, `affiliation`, `version`, `keywords`, `url`, `contactPoint`, `citation`, `funder`,
    `funding`, `isBasedOn`, `sameAs`, and `PropertyValue` project/DOI identifiers;
  - tracks explicit QC lifecycle state via `pmcp:qcStatus` (`"not_run"` or `"verified"`) and an
    `AssessAction` (`#qc-action`) with hoisted stage summaries, reusing fresh in-session QC results
    automatically (`qc_mode`: `auto` | `run` | `skip`) and surfacing structured `metadata_gaps` and
    `qc_decision_required` when a decision is needed;
  - preserves on-disk authored descriptions and keeps RO-Crate metadata editing strictly separated
    from OWL ontology edits.
- **`project_abox`** — projects OWL ABox named individuals (by explicit `individuals` IRI list,
  `class_iri`, or offline `sparql_construct` query) into flattened RO-Crate `@graph` entities linked
  from the root Dataset via `mentions`, `hasPart`, or `none`.

### CLI commands

The headless CLI exposes the full general-purpose RO-Crate surface plus the ontology-project
shortcut:

```bash
# Inspect any directory, metadata file, .zip, or RFC 8493 BagIt-ZIP crate
protege-mcp-cli crate inspect --path ./my-crate [--ontology ontology.ttl] [--include-graph]

# Validate offline across base rules, file SHA-256/BagIt, SHACL profile, OWL terms, and project profile
protege-mcp-cli crate validate --path ./my-crate \
  [--shacl profile-shapes.ttl] [--ontology ontology.ttl --check-ontology-terms] \
  [--project .protege-mcp/project.yaml --check-project-profile]

# Create/update, attach files/directories, bind OWL vocab/overlay, preview, write, and archive
protege-mcp-cli crate manage --path ./my-crate \
  --ontology ontology.ttl --bind-vocab --overlay \
  --attach README.md --attach-recursive data/ \
  --write --archive dist/my-crate.zip --archive-format bagit-zip

# Ontology-project shortcut bound to .protege-mcp/project.yaml (requires interoperability.ro_crate: true)
protege-mcp-cli crate generate --project .protege-mcp/project.yaml --ontology ontology.ttl \
  [--qc skip|run] [--attach README.md] [--archive dist/project.zip --archive-format zip] --write
```

---

## Supported RO-Crate versions

| Policy format | Required context | Metadata filename | Profile entity `@type` |
| --- | --- | --- | --- |
| `ro-crate-1.0` | `https://w3id.org/ro/crate/1.0/context` | `ro-crate-metadata.jsonld` | `CreativeWork` |
| `ro-crate-1.1` | `https://w3id.org/ro/crate/1.1/context` | `ro-crate-metadata.json` | `CreativeWork` |
| `ro-crate-1.2` | `https://w3id.org/ro/crate/1.2/context` | `ro-crate-metadata.json` | `["CreativeWork", "Profile"]` |
| `ro-crate-1.3` | `https://w3id.org/ro/crate/1.3/context` | `ro-crate-metadata.json` | `["CreativeWork", "Profile"]` |

- **General `manage_crate`**: preserves an existing crate's declared version and defaults to
  **`1.2`** for brand-new crates.
- **Project policy (`project.yaml`)**: uses **`ro-crate-1.1`** as the broad-compatibility default
  when `metadata.format` and `metadata.path` are omitted, while retaining an unambiguous `1.2` or
  `1.3` context already present on disk. Protégé MCP never silently upgrades or downgrades a crate
  from one declared version to another.

Normative profile and vocabulary specifications:

- [Ontology Project RO-Crate Profile 0.9](../profiles/ontology-project/0.9/) (with companion Profile Crate)
- [Ontology Release RO-Crate Profile 0.9](../profiles/ontology-release/0.9/) (with companion Profile Crate)
- [Ontology RO-Crate Extension Vocabulary (`pmcp:`)](../terms/ontology/) (`https://hakjuoh.github.io/protege-mcp/terms/ontology#`)

---

## Opt-in ontology project policy layout

Projects that do not need policy-governed RO-Crate or RDFC gates can omit the `interoperability`
block completely (and still use `inspect_crate`, `manage_crate`, and `validate_crate` standalone).
When opted in, a minimal governed project keeps policy, crate metadata, and ontology artifact under
one project root:

```text
my-ontology/
├── .protege-mcp/
│   └── project.yaml
├── ontology.ttl
├── ro-crate-metadata.json
└── ro-crate-preview.html
```

Example policy configuration:

```yaml
plugin_version: ">=0.9.0"
project_id: example-ontology
root_ontology: https://example.org/ontology
project_root: .

interoperability:
  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
  ro_crate: true  # explicit opt-in: emit ro-crate-metadata.json + ro-crate-preview.html
  additional_profiles: []
  attached_files: [README.md]
  root_artifact: ontology.ttl
  metadata:
    path: ro-crate-metadata.json
    format: ro-crate-1.1
    # Optional scholarly/FAIR fallbacks used only when ontology annotations are absent:
    # license, creator, publisher, maintainer, version, keywords, url, contact_point,
    # doi, citation, funder, is_based_on, same_as
  canonicalization:
    algorithm: RDFC-1.0
    hash: SHA-256
    scope: root-ontology
    timeout_ms: 120000

filesystem:
  allow_external_paths: false
network:
  default: deny
  allowed_hosts: []

reasoning:
  reasoner: HermiT
  owl_profile: DL
  required: true
  timeout_ms: 120000

imports:
  fail_on_missing: true
  network: deny

validation:
  required_stages: [interoperability, reasoner, profile, governance, structural]
  fail_on: warning
```

Paths are resolved from the effective project root, not from the process working directory. Protégé
MCP rejects URL-shaped paths, traversal, and symlink escapes unless the local administrator has
explicitly enabled the external-path compatibility profile.

### Minimal project-profile RO-Crate metadata

For the policy above, a minimal conforming RO-Crate 1.1 descriptor is:

```json
{
  "@context": [
    "https://w3id.org/ro/crate/1.1/context",
    {
      "pmcp": "https://hakjuoh.github.io/protege-mcp/terms/ontology#",
      "wfrun": "https://w3id.org/ro/terms/workflow-run#",
      "owl": "http://www.w3.org/2002/07/owl#"
    }
  ],
  "@graph": [
    {
      "@id": "ro-crate-metadata.json",
      "@type": "CreativeWork",
      "about": {"@id": "./"},
      "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}
    },
    {
      "@id": "./",
      "@type": "Dataset",
      "name": "Example ontology project",
      "description": "An ontology project packaged for reproducible validation.",
      "datePublished": "2026-07-16",
      "license": {"@id": "https://spdx.org/licenses/BSD-2-Clause.html"},
      "identifier": {"@id": "#project-identifier"},
      "conformsTo": {
        "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"
      },
      "mainEntity": {"@id": "ontology.ttl"},
      "hasPart": [{"@id": "ontology.ttl"}, {"@id": "https://example.org/ontology"}]
    },
    {
      "@id": "#project-identifier",
      "@type": "PropertyValue",
      "propertyID": "project_id",
      "value": "example-ontology"
    },
    {
      "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
      "@type": "CreativeWork",
      "name": "Ontology Project RO-Crate Profile 0.9",
      "version": "0.9.0"
    },
    {
      "@id": "ontology.ttl",
      "@type": "File",
      "encodingFormat": "text/turtle",
      "about": {"@id": "https://example.org/ontology"}
    },
    {
      "@id": "https://example.org/ontology",
      "@type": "Dataset",
      "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}
    }
  ]
}
```

Both direct text `identifier` values and `PropertyValue` entities (`#project-identifier`, plus
optional DOI `PropertyValue` entities) are accepted by the validator. The root `identifier` must
match `project_id`, and `mainEntity` / ontology `Dataset` IRI must agree with `root_artifact` and
`root_ontology`.

License is **SHOULD**-level across RO-Crate 1.0–1.3: when no license is declared on the ontology or
in policy fallbacks, the crate omits `license` and emits a non-blocking structured `license_missing`
warning (`code`, `severity`, `message`) rather than fabricating one. When a recognized open-license
URI is present, Protégé MCP enriches the contextual `CreativeWork` entity with its canonical SPDX
identifier, title, and description.

`ro-crate-preview.html` is emitted as a contextual `CreativeWork` entity (`about: {"@id": "./"}`)
linked from the provenance `CreateAction` rather than as a `File` in root `hasPart`.

---

## Validate and run the interoperability gate

1. [`get_project_policy`](../tools/policy-release.html#get_project_policy) shows the discovered
   policy, effective defaults, resolved crate/root-artifact paths, and validation messages. Pass
   `require_policy=true` to require a valid policy and validate its RO-Crate metadata without
   running ontology QC.
2. [`run_project_qc`](../tools/policy-release.html#run_project_qc) runs the required
   `interoperability` stage on the same isolated snapshot as the other stages and caches the
   verified result in session state for reuse by `manage_crate(ontology_overlay=...)`.
3. [`prepare_release`](../tools/policy-release.html#prepare_release) emits a verified release crate
   conforming to [Ontology Release RO-Crate Profile 0.9](../profiles/ontology-release/0.9/) when
   `interoperability.ro_crate: true` is configured.

A successful project-QC result includes:

- `rdf_dataset_fingerprint`: `sha256:<lowercase hex>` over RDFC-1.0 canonical N-Quads;
- `rdf_dataset_identity`: the canonicalization, hash, scope, RO-Crate version, and profile
  coordinates;
- `semantic_fingerprint`: Protégé MCP's separate OWL/editor revision identity;
- an `interoperability` stage with `status=pass`.

An invalid/missing crate, a canonicalization timeout, or a dataset that cannot be rendered
losslessly makes the required stage an execution `error`; it cannot become a false pass.

---

## What the RDFC digest covers

The `root-ontology` scope includes:

- ontology and version IRIs;
- ontology annotations;
- asserted axioms, including axiom annotations;
- direct `owl:imports` coordinates.

It excludes the contents of imported ontologies; use OASIS `catalog-v001.xml` mappings
(`validate_catalog` / `write_catalog`) and release manifests to track local dependency files.

RDFC-1.0 canonicalizes the RDF dataset before hashing, so triple/quad order and parser-assigned
blank-node identifiers do not affect the result. Protégé MCP verifies the serialized dataset before
hashing and fails closed when the host RDF renderer would omit an asserted anonymous-individual
structure.

Do not compare `rdf_dataset_fingerprint` with `semantic_fingerprint`: they intentionally use
different contracts. The former is the standards-facing RDF dataset identity; the latter is the
editor-aware revision token used by transactional previews and optimistic concurrency.

---

## Offline and bounded validation

RO-Crate validation and JSON-LD → RDF expansion never dereference remote `@context` URLs, profiles,
imports, or arbitrary entity IRIs. Metadata is bounded at 4 MiB, 20,000 graph entities, and 100 JSON
nesting levels, with duplicate JSON keys rejected. Canonicalization is bounded by the policy timeout
(120 seconds by default).

Protégé MCP validates and packages this exchange boundary (including `.zip` and RFC 8493 BagIt-ZIP
archives) but does not ship a vendor-specific repository connector. Move the ontology file, RO-Crate
archive/metadata, policy, and verified import artifacts through the file/API workflow supported by
the receiving system. See [Commercial platform interoperability](../commercial-platforms.html) for
the current product profiles, non-goals, and connector requirements.
