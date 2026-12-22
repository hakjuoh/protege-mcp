package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.sssom.MintCandidateRecord;
import io.github.hakjuoh.protege_mcp.sssom.MintCandidateStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndexes;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomStoreException;
import io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy;

/**
 * Orchestrates {@code commit_mapping_triage} when accepted mint candidates require OWL term creation
 * alongside canonical SSSOM triage commit, rolling back only newly-introduced ontology axioms if the
 * store commit fails before mutating disk state.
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

        validateMintIdSets(acceptMintIds, rejectMintIds);

        // Verify both expected revisions before mutating the live ontology so stale or fabricated
        // revisions fail closed without ever touching the ontology.
        SssomMappingStore.verifyDualRevisions(store, candidateStore,
                expectedMappingRev, expectedCandidateRev, validation, entities);

        List<MintCandidateRecord> toMint = resolveMintsToApply(store, acceptMintIds);
        MintApplied applied = applyMints(context, toMint, guard);

        try {
            return SssomAlignmentTriageService.commit(
                    store, candidateStore, expectedMappingRev, expectedCandidateRev,
                    acceptIds, rejectIds, rejectReasons, acceptMintIds, rejectMintIds,
                    meta, prefixMap, validation, applied.entities(), guard);
        } catch (IOException | RuntimeException ex) {
            boolean diskOutcomeUnknown = (ex instanceof SssomStoreException se && se.outcomeUnknown())
                    || (ex instanceof IOException && !(ex instanceof SssomStoreException));
            if (diskOutcomeUnknown) {
                throw ex;
            }
            rollbackOrFail(context, applied.introducedAxioms(), ex);
            throw ex;
        }
    }

    private static void validateMintIdSets(List<String> acceptMintIds, List<String> rejectMintIds) {
        Set<String> acceptSet = new LinkedHashSet<>();
        for (String id : acceptMintIds) {
            if (id == null || id.isBlank()) {
                throw new ToolArgException("accept_mint_ids entries must be non-blank.");
            }
            acceptSet.add(id.trim());
        }
        for (String id : rejectMintIds) {
            if (id == null || id.isBlank()) {
                throw new ToolArgException("reject_mint_ids entries must be non-blank.");
            }
            if (acceptSet.contains(id.trim())) {
                throw new ToolArgException(
                        "mint_id cannot appear in both accept_mint_ids and reject_mint_ids: " + id.trim());
            }
        }
    }

    private static List<MintCandidateRecord> resolveMintsToApply(SssomMappingStore store,
            List<String> acceptMintIds) throws IOException {
        List<MintCandidateRecord> staged = MintCandidateStore.read(store.projectRoot());
        Map<String, MintCandidateRecord> byId = new LinkedHashMap<>();
        for (MintCandidateRecord rec : staged) {
            byId.put(rec.mintId(), rec);
        }
        List<MintCandidateRecord> toMint = new ArrayList<>();
        Set<String> seenMintIds = new LinkedHashSet<>();
        Set<String> seenProposedIris = new LinkedHashSet<>();
        for (String rawMid : acceptMintIds) {
            String mid = rawMid.trim();
            if (!seenMintIds.add(mid)) {
                continue;
            }
            MintCandidateRecord rec = byId.get(mid);
            if (rec == null) {
                throw new ToolArgException("Accepted mint_id not found in staged mint_candidates: " + mid);
            }
            if (rec.proposedIri() == null || rec.proposedIri().isBlank()
                    || rec.label() == null || rec.label().isBlank()) {
                throw new ToolArgException("Mint candidate '" + mid + "' requires non-blank proposed_iri and label.");
            }
            String normalizedIri = rec.proposedIri().trim();
            if (!seenProposedIris.add(normalizedIri)) {
                throw ToolArgException.prevented("mint_duplicate_iri",
                        "Multiple accepted mint candidates share the same proposed_iri: " + normalizedIri,
                        Map.of("mint_id", mid, "proposed_iri", normalizedIri));
            }
            toMint.add(rec);
        }
        return toMint;
    }

    private static MintApplied applyMints(ToolContext context, List<MintCandidateRecord> toMint,
            SssomMappingStore.MutationGuard guard) {
        return context.access().compute(mm -> {
            OWLOntology ont = mm.getActiveOntology();
            Set<OWLOntology> closure = ont.getImportsClosure();
            var df = mm.getOWLDataFactory();
            for (MintCandidateRecord rec : toMint) {
                IRI iri = IRI.create(rec.proposedIri().trim());
                if (closure.stream().anyMatch(o -> o.containsEntityInSignature(iri))) {
                    throw ToolArgException.prevented("mint_entity_exists",
                            "The proposed mint IRI already exists in the imports closure: " + iri,
                            Map.of("mint_id", rec.mintId(), "proposed_iri", iri.toString()));
                }
            }

            Set<OWLAxiom> candidateAxioms = new LinkedHashSet<>();
            var defProp = df.getOWLAnnotationProperty(IRI.create(
                    EntityVocabulary.preferredDefinitionProperty(
                            closure, EntityVocabulary.PolicyHints.NONE)));
            for (MintCandidateRecord rec : toMint) {
                var cls = df.getOWLClass(IRI.create(rec.proposedIri().trim()));
                candidateAxioms.add(df.getOWLDeclarationAxiom(cls));
                candidateAxioms.add(df.getOWLAnnotationAssertionAxiom(
                        df.getRDFSLabel(), cls.getIRI(), df.getOWLLiteral(rec.label(), "en")));
                if (rec.parentIri() != null && !rec.parentIri().isBlank()) {
                    var parent = df.getOWLClass(IRI.create(rec.parentIri().trim()));
                    candidateAxioms.add(df.getOWLSubClassOfAxiom(cls, parent));
                }
                if (rec.definition() != null && !rec.definition().isBlank()) {
                    candidateAxioms.add(df.getOWLAnnotationAssertionAxiom(
                            defProp, cls.getIRI(), df.getOWLLiteral(rec.definition(), "en")));
                }
            }

            List<OWLAxiom> introduced = new ArrayList<>();
            List<OWLOntologyChange> changes = new ArrayList<>();
            for (OWLAxiom ax : candidateAxioms) {
                if (!ont.containsAxiom(ax)) {
                    introduced.add(ax);
                    changes.add(new AddAxiom(ont, ax));
                }
            }

            if (!changes.isEmpty()) {
                try {
                    mm.applyChanges(changes);
                } catch (RuntimeException applyEx) {
                    boolean reverted = tryRemoveIntroducedOnModelThread(mm, ont, introduced);
                    if (!reverted) {
                        throw rollbackFailed(applyEx, null);
                    }
                    throw applyEx;
                }
                // The saga's own mint edit changes the closure fingerprint the guard captured; rebase it on
                // this same hop so the stores' guard checks do not reject the saga as an external change.
                if (guard instanceof MappingTools.RebasableGuard rebasable) {
                    rebasable.rebaseTo(ont);
                }
            }
            SssomEntityIndex postMintEntities = SssomEntityIndexes.fromOntologies(ont.getImportsClosure());
            return new MintApplied(List.copyOf(introduced), postMintEntities);
        });
    }

    private static void rollbackOrFail(ToolContext context, List<OWLAxiom> introducedAxioms,
            Throwable cause) {
        if (introducedAxioms.isEmpty()) {
            return;
        }
        try {
            boolean reverted = context.access().compute(mm ->
                    tryRemoveIntroducedOnModelThread(mm, mm.getActiveOntology(), introducedAxioms));
            if (!reverted) {
                throw rollbackFailed(cause, null);
            }
        } catch (RuntimeException rollbackEx) {
            if (rollbackEx instanceof ToolArgException tae && "mint_rollback_failed".equals(tae.code())) {
                throw tae;
            }
            throw rollbackFailed(cause, rollbackEx);
        }
    }

    private static boolean tryRemoveIntroducedOnModelThread(
            org.protege.editor.owl.model.OWLModelManager mm,
            OWLOntology ont,
            List<OWLAxiom> introducedAxioms) {
        List<OWLOntologyChange> undo = new ArrayList<>();
        for (int i = introducedAxioms.size() - 1; i >= 0; i--) {
            OWLAxiom ax = introducedAxioms.get(i);
            if (ont.containsAxiom(ax)) {
                undo.add(new RemoveAxiom(ont, ax));
            }
        }
        if (!undo.isEmpty()) {
            mm.applyChanges(undo);
        }
        for (OWLAxiom ax : introducedAxioms) {
            if (ont.containsAxiom(ax)) {
                return false;
            }
        }
        return true;
    }

    private static ToolArgException rollbackFailed(Throwable cause, Throwable rollbackEx) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("effects_prevented", false);
        details.put("outcome_unknown", true);
        details.put("mutation_outcome_unknown", true);
        details.put("retry_requires_state_check", true);
        if (cause instanceof SssomStoreException se) {
            details.put("cause_code", se.code());
        }
        ToolArgException failure = new ToolArgException("mint_rollback_failed",
                "Mapping triage commit failed and rollback of minted ontology axioms could not be verified.",
                details, false);
        if (rollbackEx != null) {
            failure.initCause(rollbackEx);
        } else if (cause != null) {
            failure.initCause(cause);
        }
        return failure;
    }

    private record MintApplied(List<OWLAxiom> introducedAxioms, SssomEntityIndex entities) {
    }
}
