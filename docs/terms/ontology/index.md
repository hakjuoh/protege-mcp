---
title: Ontology RO-Crate Extension Vocabulary
permalink: /terms/ontology/
nav_exclude: true
---

# Ontology RO-Crate Extension Vocabulary

Namespace IRI (version-free): `https://hakjuoh.github.io/protege-mcp/terms/ontology#`
Preferred compact prefix: `pmcp`
JSON-LD context document: [`context.jsonld`](context.jsonld)

| Term | Domain | Range | Description |
| --- | --- | --- | --- |
| `pmcp:axiomCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Total OWL axioms in the ontology module. |
| `pmcp:logicalAxiomCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Logical OWL axioms in the ontology module. |
| `pmcp:signatureEntityCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Distinct OWL signature entities declared in the module. |
| `pmcp:ontologyAnnotationCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Ontology-header annotation assertions. |
| `pmcp:entityTypeCounts` | Ontology `Dataset` | `PropertyValue`[] | References to hoisted entity-type count `PropertyValue` nodes (`name`, `value`). |
| `pmcp:versionIri` | Ontology `Dataset` | IRI string | OWL 2 `owl:versionIRI` of the ontology. |
| `pmcp:directImportCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Count of direct `owl:imports` declarations. |
| `pmcp:imports` | Ontology `Dataset` | Ontology `Dataset` | Direct import target(s) normalized to canonical ontology IRIs. |
| `pmcp:importRole` | Detached `Dataset` | `"root"` \| `"direct"` \| `"transitive"` | Position of an ontology in the imports closure. |
| `pmcp:importDepth` | Detached `Dataset` | `xsd:nonNegativeInteger` | Hop depth from the root ontology in the imports closure. |
| `pmcp:detached` | External `Dataset` | `xsd:boolean` | `true` for external import-closure ontologies without local bundled files. |
| `pmcp:snapshotHash` | Root / Ontology `Dataset` | hex string | Deterministic SHA-256 digest of snapshot counts, annotations, and QC evidence for drift detection. |
| `pmcp:qcStatus` | Ontology `Dataset` | `"not_run"` \| `"verified"` | Explicit Pre-QC / Post-QC state of the snapshot. |
| `pmcp:qcGate` | Ontology `Dataset` | `"pass"` \| `"fail"` \| `"error"` | Overall QC gate outcome when `pmcp:qcStatus` is `"verified"`. |
| `pmcp:qcStages` | Ontology `Dataset` | `PropertyValue`[] | References to hoisted QC stage `PropertyValue` nodes (`name`, `value`, `pmcp:findingCount`, optional `description`). |
| `pmcp:qcStagesRan` | Ontology `Dataset` | `xsd:string`[] | Names of QC stages executed. |
| `pmcp:qcStagesSkipped` | Ontology `Dataset` | `xsd:string`[] | Names of QC stages skipped. |
| `pmcp:qcFindingCount` | Ontology `Dataset` | `xsd:nonNegativeInteger` | Aggregate QC finding count across all stages. |
| `pmcp:findingCount` | Stage `PropertyValue` | `xsd:nonNegativeInteger` | Finding count for one hoisted QC stage. |
| `pmcp:semanticFingerprint` | Ontology `Dataset` | string | Semantic OWL fingerprint bound to the verified QC run. |
| `pmcp:rdfDatasetFingerprint` | Ontology `Dataset` | string | W3C RDFC-1.0 canonical N-Quads SHA-256 digest of the root ontology. |
| `pmcp:policySha256` | Ontology `Dataset` | string | SHA-256 digest of the project policy evaluated during QC. |
| `pmcp:reasoner` | Ontology `Dataset` | string | Name of the OWL reasoner used during QC. |
| `pmcp:releaseStable` | Ontology `Dataset` | `xsd:boolean` | Whether the verified snapshot satisfies release-stability requirements. |
