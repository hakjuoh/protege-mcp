package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import io.github.hakjuoh.protege_mcp.sssom.MintCandidateRecord;
import io.github.hakjuoh.protege_mcp.sssom.MintCandidateStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;
import io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy;

/**
 * Orchestrates {@code commit_mapping_triage} when accepted mint candidates require OWL term creation
 * plus canonical SSSOM record insertion, rolling back applied ontology changes if the commit fails.
 */
final class MappingMintSaga {

    private MappingMintSaga() {
    }

    static Map<String, Object> commit(
            ToolContext context,
            SssomValidationPolicy validation,
            SssomEntityIndex entities,
            SssomMappingStore store,
            SssomMappingStore candidateStore,
            Map<String, Object> args,
            SssomMappingStore.MutationGuard guard) throws IOException {
        String expectedMappingRev = Tools.reqString(args, "expected_mapping_revision");
        String expectedCandidateRev = Tools.reqString(args, "expected_candidate_revision");
        List<String> acceptIds = MappingTools.stringList(args.get("accept_mapping_ids"), "accept_mapping_ids");
        List<String> rejectIds = MappingTools.stringList(args.get("reject_mapping_ids"), "reject_mapping_ids");
        Map<String, String> rejectReasons = MappingTools.parseRejectReasons(args.get("reject_reasons"));
        List<String> acceptMintIds = MappingTools.stringList(args.get("accept_mint_ids"), "accept_mint_ids");
        List<String> rejectMintIds = MappingTools.stringList(args.get("reject_mint_ids"), "reject_mint_ids");
        Map<String, Object> meta = MappingTools.initialMetadata(args);
        Map<String, String> prefixMap = MappingTools.stringMap(args.get("prefix_map"), "prefix_map");

        if (acceptMintIds.isEmpty()) {
            return SssomAlignmentTriageService.commit(store, candidateStore,
                    expectedMappingRev, expectedCandidateRev, acceptIds, rejectIds,
                    rejectReasons, acceptMintIds, rejectMintIds, meta, prefixMap,
                    validation, entities, guard);
        }

        // Verify both expected revisions before mutating the live ontology so stale or fabricated
        // revisions fail closed without ever touching the ontology.
        SssomMappingStore.verifyDualRevisions(store, candidateStore,
                expectedMappingRev, expectedCandidateRev, validation, entities);

        List<MintCandidateRecord> staged = MintCandidateStore.read(store.projectRoot());
        Map<String, MintCandidateRecord> byId = new LinkedHashMap<>();
        for (var rec : staged) {
            byId.put(rec.mintId(), rec);
        }
        List<MintCandidateRecord> toMint = new ArrayList<>();
        for (String mid : acceptMintIds) {
            var rec = byId.get(mid);
            if (rec == null) {
                throw new ToolArgException("Accepted mint_id not found in staged mint_candidates: " + mid);
            }
            if (rec.proposedIri() == null || rec.proposedIri().isBlank()
                    || rec.label() == null || rec.label().isBlank()) {
                throw new ToolArgException("Mint candidate '" + mid + "' requires non-blank proposed_iri and label.");
            }
            toMint.add(rec);
        }

        List<OWLOntologyChange> appliedChanges = context.access().compute(mm -> {
            var ont = mm.getActiveOntology();
            var df = mm.getOWLDataFactory();
            List<OWLOntologyChange> changes = new ArrayList<>();
            var defProp = df.getOWLAnnotationProperty(IRI.create(
                    io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.preferredDefinitionProperty(
                            ont.getImportsClosure(),
                            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE)));
            for (var rec : toMint) {
                var cls = df.getOWLClass(IRI.create(rec.proposedIri()));
                changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(cls)));
                changes.add(new AddAxiom(ont,
                        df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), cls.getIRI(),
                                df.getOWLLiteral(rec.label(), "en"))));
                if (rec.parentIri() != null && !rec.parentIri().isBlank()) {
                    var parent = df.getOWLClass(IRI.create(rec.parentIri()));
                    changes.add(new AddAxiom(ont, df.getOWLSubClassOfAxiom(cls, parent)));
                }
                if (rec.definition() != null && !rec.definition().isBlank()) {
                    changes.add(new AddAxiom(ont,
                            df.getOWLAnnotationAssertionAxiom(defProp, cls.getIRI(),
                                    df.getOWLLiteral(rec.definition(), "en"))));
                }
            }
            if (!changes.isEmpty()) {
                mm.applyChanges(changes);
                // The saga's own mint edit changes the closure fingerprint the guard captured; rebase it on
                // this same hop so the stores' guard checks do not reject the saga as an external change.
                if (guard instanceof MappingTools.RebasableGuard rebasable) {
                    rebasable.rebaseTo(ont);
                }
            }
            return changes;
        });

        try {
            Map<String, Object> commitResult = SssomAlignmentTriageService.commit(
                    store, candidateStore, expectedMappingRev, expectedCandidateRev,
                    acceptIds, rejectIds, rejectReasons, acceptMintIds, rejectMintIds,
                    meta, prefixMap, validation, entities, guard);

            String curMapRev = String.valueOf(commitResult.get("mapping_revision"));
            for (var rec : toMint) {
                if (rec.subjectId() != null && !rec.subjectId().isBlank()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("subject_id", rec.subjectId());
                    row.put("predicate_id", rec.predicateId() != null ? rec.predicateId() : "skos:exactMatch");
                    row.put("object_id", rec.proposedIri());
                    row.put("mapping_justification", "semapv:ManualMappingCuration");
                    Map<String, Object> added = SssomToolService.add(
                            store, curMapRev, row, meta, prefixMap,
                            validation, entities, guard);
                    curMapRev = String.valueOf(added.get("mapping_revision"));
                    commitResult.put("mapping_revision", curMapRev);
                    commitResult.put("canonical_record_count", added.get("record_count"));
                }
            }
            return commitResult;
        } catch (IOException | RuntimeException ex) {
            if (!appliedChanges.isEmpty()) {
                try {
                    context.access().compute(mm -> {
                        List<OWLOntologyChange> undo = new ArrayList<>();
                        for (int i = appliedChanges.size() - 1; i >= 0; i--) {
                            undo.add(appliedChanges.get(i).reverseChange());
                        }
                        mm.applyChanges(undo);
                        return null;
                    });
                } catch (RuntimeException ignored) {
                    // Best-effort saga rollback.
                }
            }
            throw ex;
        }
    }
}
