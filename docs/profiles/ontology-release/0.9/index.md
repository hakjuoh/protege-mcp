---
title: Ontology Release RO-Crate Profile 0.9
permalink: /profiles/ontology-release/0.9/
nav_exclude: true
---

# Ontology Release RO-Crate Profile 0.9

This document describes the verified release-bundle RO-Crate profile identified by
`https://hakjuoh.github.io/protege-mcp/profiles/ontology-release/0.9` (version `0.9.0`).

It extends the [Ontology Project RO-Crate Profile 0.9](/protege-mcp/profiles/ontology-project/0.9/)
with release-gate requirements:

- Every release crate MUST carry `pmcp:qcStatus: "verified"` with a passing release gate
  (`pmcp:qcGate: "pass"`), `pmcp:semanticFingerprint`, `pmcp:rdfDatasetFingerprint`,
  `pmcp:policySha256`, and a schema.org `AssessAction` (`#qc-action`).
- Attached release reports (`reports/qc.json`, `reports/qc.md`, `reports/qc.xml`,
  `reports/qc.sarif`, optional `reports/diff.json`, and opt-in SSSOM mapping files) MUST be
  listed as `File` Data Entities with `encodingFormat`, `contentSize`, and `wfrun:sha256`.
- A `CreateAction` (`#release-action`) records the release tool (`SoftwareApplication`),
  timestamp (`endTime`), and generated artifacts (`result`).
