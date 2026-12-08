# Offline MCP Evaluation Harness

Self-contained, zero-network benchmark suite measuring ontology engineering accuracy, F1, entity error rate (EER), logical inconsistency rate (LIR), project QC pass rate, tool-call counts, and estimated schema/transcript tokens over `protege-mcp-cli serve --transport stdio`.

## Fixtures

All fixtures live under `evaluation/fixtures/` with standalone Apache-2.0 synthetic ontologies, v2 `project.yaml` policies, and RO-Crate metadata:

- **`ontoaxiom/`**: OWL 2 DL dish ontology exercising asserted vs. reasoner-inferred equivalence/allValuesFrom classification (`CheesyPizza`, `VegetarianPizza`), phantom-entity hallucination trapping (`GhostAnchovyPizza`), and inconsistent subsumption rejection.
- **`cq4oe/`**: SAREF-style device/telemetry ontology exercising SPARQL and prefixed Manchester DL (`query_lang="dl"`) competency questions (`run_competency_questions`) plus transitive subsystem and inverse property entailment.
- **`obo_uberon/`**: OBO/Uberon-style anatomical taxonomy modeling `in_taxon` / `never_in_taxon` disjointness constraints, `owl:deprecated` term detection, phantom-term trapping, and deterministic SSSOM candidate ranking (`preview_mapping_triage`).

## Conditions Compared

1. **`raw_owl_baseline`**: Syntactic Turtle/OWLAPI scan without a reasoner, entity grounding tool, deprecation guard, or QC gates.
2. **`mcp_full`**: Structured `protege-mcp-cli serve --transport stdio` negotiated with `_meta.tool_profile = "full"`.
3. **`mcp_authoring`**: Same stdio endpoint negotiated per-session with `_meta.tool_profile = "authoring"`.
4. **`mcp_qc_only`**: Same stdio endpoint negotiated per-session with `_meta.tool_profile = "qc-only"`.

## Running

Via Maven offline verification:

```bash
mvn -o test -pl cli -am -Dtest=OfflineEvaluationHarnessTest -Dsurefire.failIfNoSpecifiedTests=false
```

Or against the shaded executable CLI over spawned stdio subprocesses:

```bash
./evaluation/run-offline-eval.sh --out target/offline-eval-report.json
```
