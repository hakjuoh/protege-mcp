---
title: Ontology Project RO-Crate Profile 0.9
permalink: /profiles/ontology-project/0.9/
nav_exclude: true
---

# Ontology Project RO-Crate Profile 0.9

This document is the human-readable profile specification identified by
`https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9` (version `0.9.0`).
A companion machine-readable RO-Crate 1.2 Profile Crate is published alongside this page at
`ro-crate-metadata.json`.

The profile defines a portable, standards-facing RO-Crate convention for OWL ontology projects.
It keeps RO-Crate as the exchange metadata layer while `.protege-mcp/project.yaml` remains a
local execution and quality-control overlay.

The key words MUST, MUST NOT, REQUIRED, SHALL, SHALL NOT, SHOULD, SHOULD NOT, RECOMMENDED, MAY,
and OPTIONAL are interpreted as described by RFC 2119 and RFC 8174.

## Supported RO-Crate versions

An ontology project crate MUST declare one of the following specification contexts and matching
metadata filenames:

| Policy format | JSON-LD context | Descriptor `conformsTo` | Metadata filename | Profile entity `@type` |
| --- | --- | --- | --- | --- |
| `ro-crate-1.0` | `https://w3id.org/ro/crate/1.0/context` | `https://w3id.org/ro/crate/1.0` | `ro-crate-metadata.jsonld` | `CreativeWork` |
| `ro-crate-1.1` | `https://w3id.org/ro/crate/1.1/context` | `https://w3id.org/ro/crate/1.1` | `ro-crate-metadata.json` | `CreativeWork` |
| `ro-crate-1.2` | `https://w3id.org/ro/crate/1.2/context` | `https://w3id.org/ro/crate/1.2` | `ro-crate-metadata.json` | `["CreativeWork", "Profile"]` |
| `ro-crate-1.3` | `https://w3id.org/ro/crate/1.3/context` | `https://w3id.org/ro/crate/1.3` | `ro-crate-metadata.json` | `["CreativeWork", "Profile"]` |

## Required graph

The flattened `@graph` MUST contain:

1. The version-specific metadata descriptor (`ro-crate-metadata.json` or `ro-crate-metadata.jsonld`),
   typed `CreativeWork`, with `about` referencing `./` and `conformsTo` referencing only the base
   RO-Crate specification URI.
2. A root `Dataset` (`@id: "./"`) with `name`, `description`, calendar-valid ISO 8601
   `datePublished`, `identifier` matching `project_id` (RECOMMENDED as a `PropertyValue` entity
   `#project-identifier`, plus optional DOI `PropertyValue`), `conformsTo` referencing
   `https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9` (and any declared
   additional profiles), `mainEntity` referencing the root ontology artifact, and `hasPart`
   listing the root artifact, bound module files, ontology datasets, and any attached project files.
3. A `Profile` contextual entity for every declared profile with `@id`, `name`, and `version`
   (SemVer, `"0.9.0"` for this profile).
4. A `File` entity for the root ontology artifact with `encodingFormat` and `about` referencing
   the root ontology `Dataset` IRI.
5. A `Dataset` entity keyed by the root ontology IRI (or `#ontology` for anonymous ontologies)
   with `conformsTo` referencing `https://www.w3.org/TR/owl2-overview/`.

## Extension vocabulary (`pmcp:`)

Additive ontology metrics, import dependencies, and QC provenance use the version-free terms
namespace `https://hakjuoh.github.io/protege-mcp/terms/ontology#` bound via the compact prefix
`pmcp` alongside `wfrun` (`https://w3id.org/ro/terms/workflow-run#`) and `owl`
(`http://www.w3.org/2002/07/owl#`). See [Ontology RO-Crate Terms](/protege-mcp/terms/ontology/).

- **Ontology metrics**: `pmcp:axiomCount`, `pmcp:logicalAxiomCount`, `pmcp:signatureEntityCount`,
  `pmcp:ontologyAnnotationCount`, `pmcp:entityTypeCounts` (hoisted `PropertyValue` entities with
  `name` and `value`), `pmcp:versionIri`, `pmcp:directImportCount`, `pmcp:imports` (inter-module
  import DAG), `pmcp:snapshotHash`.
- **Detached imports**: external import-closure members carry `pmcp:detached: true`,
  `pmcp:importRole`, and `pmcp:importDepth` without `contentSize` or checksum digests.
- **QC verification**: `pmcp:qcStatus` (`"not_run"` or `"verified"`). When `"verified"`, the
  ontology entity carries `pmcp:qcGate`, `pmcp:qcStages` (hoisted `PropertyValue` entities with
  `name`, `value`, `pmcp:findingCount`, and optional `description`), `pmcp:qcStagesRan`,
  `pmcp:qcStagesSkipped`, `pmcp:qcFindingCount`, `pmcp:semanticFingerprint`,
  `pmcp:rdfDatasetFingerprint`, `pmcp:policySha256`, `pmcp:reasoner`, and `pmcp:releaseStable`,
  accompanied by a schema.org `AssessAction` (`#qc-action`).
- **Attached non-ontology project files**: README, SHACL shapes, competency questions, SSSOM
  mappings, and documentation files MAY be attached as `File` Data Entities with `encodingFormat`,
  `contentSize`, and `wfrun:sha256`.
- **FAIR & scholarly metadata**: standard ontology annotations and policy metadata populate
  `license` (enriched with canonical SPDX `name`, `identifier`, `description` for known open
  licenses), `author`, `contributor`, `publisher`, `maintainer`, `affiliation`, `version`,
  `keywords`, `url`, `contactPoint`, `citation`, `funder`, `funding`, `isBasedOn`, `sameAs`,
  and DOI `PropertyValue` identifiers.
- **Packaging**: crates MAY be packaged as standard RO-Crate `.zip` archives or RFC 8493 BagIt
  RO-Crate `.zip` archives (`data/ro-crate-metadata.json` plus `bagit.txt`, `bag-info.txt`,
  `manifest-sha256.txt`, and `tagmanifest-sha256.txt`).
