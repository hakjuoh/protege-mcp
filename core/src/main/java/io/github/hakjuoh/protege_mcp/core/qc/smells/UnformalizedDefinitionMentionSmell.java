package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

public final class UnformalizedDefinitionMentionSmell implements SmellCheck {

    @Override
    public String id() {
        return "unformalized_definition_mention";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        record VocabTerm(IRI iri, String labelLower, Set<String> tokens) {}
        List<VocabTerm> vocab = new ArrayList<>();
        Map<String, List<Integer>> tokenIndex = new LinkedHashMap<>();
        Set<IRI> seenVocab = new LinkedHashSet<>();
        boolean truncated = false;
        for (OWLOntology ont : ctx.closure()) {
            for (OWLClass c : ont.getClassesInSignature()) {
                if (c.isBuiltIn() || !seenVocab.add(c.getIRI())) continue;
                if (vocab.size() >= SmellHelpers.MAX_INDEXED_CLASSES) {
                    truncated = true;
                    break;
                }
                String lbl = HeadlessEntitySupport.preferredLabel(c, ctx.closure());
                if (lbl != null && lbl.trim().length() >= 4) {
                    String lower = lbl.trim().toLowerCase(Locale.ROOT);
                    if (!SmellHelpers.STOP_WORDS.contains(lower)) {
                        Set<String> toks = SmellHelpers.significantTokens(lower);
                        if (!toks.isEmpty()) {
                            int idx = vocab.size();
                            vocab.add(new VocabTerm(c.getIRI(), lower, toks));
                            for (String t : toks) {
                                tokenIndex.computeIfAbsent(t, ignored -> new ArrayList<>()).add(idx);
                            }
                        }
                    }
                }
            }
            if (truncated) break;
        }

        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= ctx.cap()) continue;
                if (!SmellHelpers.isOwnedClass(cls, ctx.includeImports(), ctx.ownedSig())) continue;
                String def = SmellHelpers.firstDefinitionText(cls, ctx.closure(), ctx.defProps());
                if (def == null) continue;
                String lower = def.toLowerCase(Locale.ROOT);
                boolean hasRestriction = false;
                Set<IRI> logicalSig = new LinkedHashSet<>();
                for (OWLOntology o : ctx.scope()) {
                    for (var ax : o.getAxioms(cls)) {
                        if (ax.isLogicalAxiom()) {
                            ax.getSignature().forEach(e -> logicalSig.add(e.getIRI()));
                            if (ax instanceof OWLSubClassOfAxiom sc && sc.getSuperClass().isAnonymous()) {
                                hasRestriction = true;
                            } else if (ax instanceof OWLEquivalentClassesAxiom) {
                                hasRestriction = true;
                            }
                        }
                    }
                }
                Set<IRI> ancestors = SmellHelpers.namedAncestors(cls, ctx.closure());
                String ownLabel = HeadlessEntitySupport.preferredLabel(cls, ctx.closure());
                String ownLower = ownLabel == null ? "" : ownLabel.trim().toLowerCase(Locale.ROOT);
                Set<Integer> candidates = new LinkedHashSet<>();
                for (String t : SmellHelpers.significantTokens(lower)) {
                    List<Integer> list = tokenIndex.get(t);
                    if (list != null && list.size() <= 150) {
                        candidates.addAll(list);
                    }
                }
                List<String> mentioned = new ArrayList<>();
                List<Map<String, String>> mentionedEntities = new ArrayList<>();
                for (int idx : candidates) {
                    VocabTerm vt = vocab.get(idx);
                    if (vt.iri().equals(cls.getIRI()) || ancestors.contains(vt.iri())
                            || vt.labelLower().equals(ownLower)) {
                        continue;
                    }
                    if (hasRestriction && logicalSig.contains(vt.iri())) {
                        continue;
                    }
                    if (SmellHelpers.containsWholePhrase(lower, vt.labelLower())) {
                        mentioned.add(vt.labelLower());
                        mentionedEntities.add(Map.of(
                                "iri", vt.iri().toString(),
                                "label", vt.labelLower()));
                        if (mentioned.size() >= 5) break;
                    }
                }
                if (!mentioned.isEmpty()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("class", cls.getIRI().toString());
                    row.put("label", HeadlessEntitySupport.display(cls, ctx.closure()));
                    row.put("status", hasRestriction ? "partially_formalized" : "unformalized");
                    row.put("definition", def);
                    row.put("parents", SmellHelpers.directNamedParentLabels(cls, ctx.closure()));
                    row.put("existing_logical_axioms", SmellHelpers.sampleFormalAxioms(cls, ctx.scope(), ctx.closure(), 8));
                    row.put("mentioned_labels", mentioned);
                    row.put("mentioned_entities", mentionedEntities);
                    examples.add(row);
                }
            }
        }
        return SmellCheck.smellReviewCheck("unformalized_definition_mention", "warn",
                "Natural-language definition mentions ontology terms missing from formal restrictions.",
                examples, truncated);
    }
}
