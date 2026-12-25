---
title: Ontology project RO-Crate profile v1
permalink: /profiles/project-v1/
nav_exclude: true
---

# Ontology project RO-Crate profile v1

This document is the persistent human-readable profile description identified by
`https://hakjuoh.github.io/protege-mcp/profiles/project-v1/`.

The profile defines a small, standards-facing ontology project identity. It does not make
`.protege-mcp/project.yaml` an exchange standard: RO-Crate is the portable metadata layer, while
`project.yaml` remains a Protégé MCP execution and quality-control overlay.

The key words MUST, MUST NOT, REQUIRED, SHALL, SHALL NOT, SHOULD, SHOULD NOT, RECOMMENDED, MAY, and
OPTIONAL are interpreted as described by RFC 2119 and RFC 8174.

## Supported RO-Crate versions

An attached crate MUST declare exactly one of these policy format identifiers and use the matching
Recommendation context, specification identifier, and metadata filename:

| Policy format | JSON-LD context | Descriptor `conformsTo` | Metadata filename | Profile entity type |
| --- | --- | --- | --- | --- |
| `ro-crate-1.0` | `https://w3id.org/ro/crate/1.0/context` | `https://w3id.org/ro/crate/1.0` | `ro-crate-metadata.jsonld` | `CreativeWork` |
| `ro-crate-1.1` | `https://w3id.org/ro/crate/1.1/context` | `https://w3id.org/ro/crate/1.1` | `ro-crate-metadata.json` | `CreativeWork` |
| `ro-crate-1.2` | `https://w3id.org/ro/crate/1.2/context` | `https://w3id.org/ro/crate/1.2` | `ro-crate-metadata.json` | includes `Profile` |
| `ro-crate-1.3` | `https://w3id.org/ro/crate/1.3/context` | `https://w3id.org/ro/crate/1.3` | `ro-crate-metadata.json` | includes `Profile` |

RO-Crate 1.1 is the broad-compatibility default because it is the newest complete version shared by
the reviewed Java and Python library support matrices. This is a compatibility decision, not a claim
of measured market share. A consumer MAY infer 1.2 or 1.3 from exactly one recognized normative
`@context` when no version was requested explicitly; ambiguous or absent signals fall back to 1.1.
Versions 1.0 and 1.1 predate the formal
RO-Crate Profile model introduced in 1.2; they use the shared `dct:conformsTo` relationship and a
`CreativeWork` contextual entity as a compatibility representation. Consumers MUST NOT silently
rewrite one version as another.

## Required graph

The flattened `@graph` MUST contain:

1. the version-specific metadata descriptor, typed `CreativeWork`, whose `about` references `./` and
   whose `conformsTo` references the selected RO-Crate specification;
2. a root entity with `@id: ./`, typed `Dataset`, with a human-readable `name` and `description`, a
   `datePublished` value that is one calendar-valid ISO 8601 date string (year, year-month, day, or
   day-plus-time forms with strict range resolution; week, ordinal, and basic formats are not
   accepted by this profile), an `identifier` equal to `project_id`, and `conformsTo` referencing
   this profile plus every declared additional profile — `description` and `datePublished` are
   root-entity MUSTs in every supported Recommendation, and the profile enforces them because the
   descriptor asserts specification conformance. `license` is SHOULD-level in this profile: when a
   license is known it MUST be a contextual-entity reference or a textual statement, but a crate
   with no known license MUST omit the property rather than invent one;
3. one contextual entity for every declared profile, with an absolute `@id` and a `name`; its type
   follows the version table above;
4. `mainEntity` and `hasPart` references from the root to the root ontology artifact;
5. a root-artifact entity typed `File`, with `encodingFormat` and `about` referencing the root
   ontology IRI; and
6. an entity whose `@id` is the root ontology IRI, typed `Dataset`, whose `conformsTo` references the
   [OWL 2 overview](https://www.w3.org/TR/owl2-overview/).

Additional crate entities and properties MAY be supplied. In the flattened form this profile
validates, every `@graph` entry MUST be a JSON object with a non-empty `@id` that is unique within
the crate and a non-empty `@type`. The profile's portable core intentionally does not require
Protégé MCP validation assets, import locks, release output, or credentials to be listed. A more
specific profile MAY add those requirements.

## Context and storage rules

The metadata document MUST be stored under the selected version's metadata filename from the table
above; validation checks the on-disk name, not only the descriptor entity. `@context` is either a
single string or an array of exactly two entries — the selected Recommendation context string
followed by one inline prefix-map object — and no other supported Recommendation context may
appear beside it, so an offline consumer can never be ambiguous about which specification governs
the crate. A second string context, more than two entries, or an inline object that defines terms
(object/array values or non-namespace strings) is rejected, because it could silently redefine
core RO-Crate terms that offline validation cannot re-resolve. The inline object may bind only
new prefix names (no `:`, not a core RO-Crate term, not a duplicate) to absolute namespace IRIs
ending in `#` or `/`. Generated crates always use the array form with the single fixed prefix
map `{"pmcp": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1#", "wfrun":
"https://w3id.org/ro/terms/workflow-run#", "owl": "http://www.w3.org/2002/07/owl#"}` (see
[Ontology-content extension](#ontology-content-extension-additive-optional)).

## Ontology-content extension (additive, optional)

The profile also defines an additive ontology-content extension for crates generated from live
ontology state. Every extension term is OPTIONAL: identity-only crates remain valid, and
consumers that only understand the required graph above ignore extension properties. Terms use
compact `pmcp:` keys bound by the `@context` prefix map (`pmcp` →
`https://hakjuoh.github.io/protege-mcp/profiles/project-v1#`), and file digests use
`wfrun:sha256` / version information uses `owl:versionInfo`. Full-IRI property keys MUST NOT
appear in `@graph`: external validators reject them as unexpected compaction keys, and the
profile validator rejects them outright. The names below are given in compact form.

The ontology `Dataset` entity (keyed by ontology IRI) MAY carry `versionIri`, `axiomCount`,
`logicalAxiomCount`, `signatureEntityCount`, `ontologyAnnotationCount`, `entityTypeCounts`
(an array of `{"@id"}` references to hoisted `PropertyValue` entities, one per entity type:
`@id` is `<base>#entity-type-count-<Type>` where `<base>` is the parent `@id` up to its
first `#`, with `name` and a non-negative integer `value` literal — the context-mapped
`schema.org/value` term; source iteration order is preserved), `directImportCount`, and
`imports` (an array of `{"@id"}` references to directly imported ontology `Dataset` entities,
resolving OWL 2 `owl:versionIRI` imports to canonical bound/closure ontology IRIs). Bound
multi-ontology workspace documents (`workspace.ontologies`) are emitted as `File` entities
(with `contentSize`, `wfrun:sha256`, and `about` referencing their ontology `Dataset`) and
listed in root `hasPart` without any artificial module-count cap beyond OS file-access limits.
Import-closure members not bound locally MAY appear as detached `Dataset` entities keyed by
their ontology IRI, marked `detached: true`, with `importRole` (`root`, `direct`, or
`transitive`) and `importDepth`; detached entities carry IRI coordinates only, never
`contentSize` or checksum digests. Attached (bundled) files keep their digests and sizes.

The root ontology entity MAY carry `qcStatus` (`"not_run"` or `"verified"`). When QC has not
been executed, `qcStatus` is `"not_run"` and no verdict/evidence properties appear. When QC
evidence is supplied, `qcStatus` is `"verified"`, the ontology entity carries `qcGate`,
`qcStages` (an array of `{"@id"}` references to hoisted `PropertyValue` stage entities, one per
stage in original order: `@id` is `<base>#qc-stage-<N>` where `<base>` is the parent `@id` up
to its first `#`, with 0-based `N`, carrying `name` (stage name), `value` (`pass`, `fail`,
`error`, or `skipped`), a non-negative integer `pmcp:findingCount`, and optional `description`), `qcStagesRan`, `qcStagesSkipped`, `qcFindingCount`, `semanticFingerprint`,
`rdfDatasetFingerprint`, `policySha256`, `reasoner`, and `releaseStable`, and `@graph` includes
a standard schema.org `AssessAction` (`#qc-action`) linking `instrument` (`protege-mcp`),
`object` (the root ontology entity), `actionStatus` (`CompletedActionStatus` or
`FailedActionStatus`), and `result` (the hoisted stage `PropertyValue` entities). Absent QC
input MUST NOT fabricate verdicts. A `CreateAction` provenance record MAY name the generator as
`instrument`, carry an `agent` reusing creator contextual entities, and link the ontology
entity and bound files as `result`. A generated crate embeds a `snapshotHash` on the root and
ontology entities so drift against live state can be detected without reparsing the ontology.

Annotation mapping: `dcterms:title`/`dc:title`/`rdfs:label` populate `name`,
`dcterms:description`/`dc:description`/`dcterms:abstract`/`rdfs:comment` populate `description`
(with BCP-47 `en`/`en-*` language preference), `dcterms:license`/`dc:license` populate `license`
(a contextual `CreativeWork` entity when it is an IRI or an absolute-IRI literal, enriched with
canonical SPDX `name`/`identifier`/`description` for recognized standard license URIs and raw
`name` only for unknown IRIs; otherwise a plain string), `dcterms:creator`/`dc:creator`,
`dcterms:contributor`/`dc:contributor`, and `dcterms:publisher`/`dc:publisher` populate
`Person`/`Organization` contextual entities (with `url` set on HTTP(S) `Organization` IRIs),
`owl:versionInfo` (or `owl:versionIRI`) populates root `version` and ontology `owl:versionInfo`,
`dcat:keyword`/`schema:keywords`/`dcterms:subject`/`dc:subject` populate root `keywords`,
`foaf:homepage`/`schema:url`/`doap:homepage` populate root `url`, and
`dcat:contactPoint`/`schema:contactPoint`/`foaf:mbox`/`vcard:hasEmail` populate a `ContactPoint`
contextual entity referenced by `contactPoint`. Precedence is read-only ontology annotations
over policy values over caller-supplied RO-Crate descriptions (unless
`override_descriptions=true`) over preserved non-fallback descriptions in an existing on-disk
crate; RO-Crate description authoring never modifies ontology or policy files.
`ro-crate-preview.html` is generated from the same snapshot as the metadata and emitted as a
`CreativeWork` **Contextual Entity** (`about` `./`, keeping `encodingFormat`/`contentSize`/
`wfrun:sha256` for digest tracking) linked from the `CreateAction` provenance record's `result`
— deliberately not a `File` Data Entity and not listed in root `hasPart`, so neither the
RECOMMENDED-against preview listing nor an orphan-File failure applies. The preview file itself
is still written next to the metadata.

When no license is known, every crate-producing path (`generate_project_crate`,
`crate generate`, `prepare_release`, `run_release_gate`, and `write_project_policy`
bootstrap) reports a non-blocking structured `license_missing` warning (`code`,
`severity`, `message`), noting that no license was found in `dcterms:license` or
`interoperability.metadata.license` and that stricter external validators require a
root license.

> **Breaking change in 0.9.0:** crates generated before 0.9.0 carried `entityTypeCounts` and
> `qcStages` inline (objects/row arrays) and hoisted entities used bare `count`/`findingCount`
> keys. The profile validator now rejects those pre-0.9.0 shapes (no dual-shape tolerance) —
> regenerate with `generate_project_crate` (or `crate generate`); crates are regenerable
> artifacts, not stored data. Full-IRI property keys (e.g.
> `https://hakjuoh.github.io/protege-mcp/profiles/project-v1#axiomCount`) are likewise
> rejected; only the compact `pmcp:`/`wfrun:`/`owl:` forms bound by the `@context` prefix
> map are valid.

Generation is opt-in: crates are produced only when `interoperability.ro_crate: true` in the
project policy. Entry points are the `generate_project_crate` MCP tool, the
`crate generate` CLI command, and release bundles (`prepare_release`). The release crate is
a separate profile (`https://hakjuoh.github.io/protege-mcp/crate/release/1.0`) whose
`conformsTo` sits on the root entity; the descriptor lists only the RO-Crate specification.

## RDF dataset identity

The interoperable identity contract is W3C RDFC-1.0 canonicalization followed by SHA-256. Its scope is
`root-ontology`: ontology and version IRIs, ontology annotations, asserted axioms (including axiom
annotations), and direct `owl:imports` coordinates are included; imported ontology content is excluded.
The canonical N-Quads byte sequence — the canonical quads in Unicode code point order, each terminated
by a line feed — is hashed and reported as `sha256:<lowercase hex>`. The implementation is pinned to
the official W3C rdf-canon test vectors, including code point (not UTF-16) ordering of quads whose
first difference is a supplementary character.

This digest identifies the RDF dataset and is intended for cross-application comparison. It is distinct
from Protégé MCP fingerprint v2, which remains an OWL/editor revision and optimistic-concurrency token.
Consumers MUST NOT substitute either value for the other.

A producer MUST NOT publish a digest for a dataset its RDF rendering cannot serialize losslessly. The
host OWL RDF renderer silently drops rootless anonymous-individual structures (unanchored reference
cycles, anonymous inverse-property pairs, negative assertions among unanchored anonymous individuals,
self-referential anonymous type expressions, sameAs/differentFrom-linked anonymous cycles, anonymous
annotation cycles), so this implementation verifies
the serialized dataset directly — every property and annotation assertion must appear under its
predicate — and the required QC stage fails closed instead of reporting a digest that ignores part of
the dataset. Structures the renderer emits faithfully (anchored cycles, self-loops, trees, diamonds)
keep fingerprinting.

Known upstream limitation: Titanium 2.0.0 assigns blank-node labels from internal hashes whose inputs
are sorted in UTF-16 code unit order. When two quads mentioning the same blank node first differ at a
supplementary character, the assigned labels can deviate from a fully conformant RDFC-1.0
implementation even though the emitted quad ordering itself is code point conformant. Within one
toolchain the digest remains deterministic.

## Validation and security

Validation is offline and bounded: metadata is limited to 4 MiB, 20,000 graph entities, 100 levels of
JSON nesting, strict duplicate-key rejection, and the configured canonicalization deadline (120 seconds
by default). Validation MUST NOT dereference contexts, profiles, imports, or arbitrary entity IRIs.

The implementation lives in the dependency-clean `ro_crate` package of the core module. Its public API
has no Protégé, OWLAPI, MCP, or project-policy imports (pinned by a seam test) so it can be extracted to
an independent Git project without changing the profile contract.
