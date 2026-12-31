package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class NearDuplicateConceptsSmell implements SmellCheck {

    @Override
    public String id() {
        return "near_duplicate_concepts";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        record LabeledCls(OWLClass cls, String label, String norm, Set<String> tokens) {}
        List<LabeledCls> items = new ArrayList<>();
        Set<IRI> seen = new LinkedHashSet<>();
        boolean truncated = false;
        for (OWLOntology ont : ctx.scope()) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || !seen.add(cls.getIRI())) continue;
                if (items.size() >= SmellHelpers.MAX_INDEXED_CLASSES) {
                    truncated = true;
                    break;
                }
                List<String> candidateLabels = new ArrayList<>();
                String pref = HeadlessEntitySupport.preferredLabel(cls, ctx.closure());
                if (pref != null && !pref.isBlank()) {
                    candidateLabels.add(pref);
                } else {
                    String shortForm = cls.getIRI().getShortForm();
                    if (shortForm != null && !SmellHelpers.OPAQUE_ID_PATTERN.matcher(shortForm).matches()) {
                        candidateLabels.add(shortForm);
                    }
                }
                for (OWLOntology o : ctx.closure()) {
                    for (OWLAnnotationAssertionAxiom ax : o.getAnnotationAssertionAxioms(cls.getIRI())) {
                        if (EntityVocabulary.STANDARD_SYNONYM_PROPERTIES.contains(
                                ax.getProperty().getIRI().toString())
                                && ax.getValue() instanceof OWLLiteral lit
                                && !lit.getLiteral().isBlank()) {
                            candidateLabels.add(lit.getLiteral());
                        }
                    }
                }
                for (String lbl : candidateLabels) {
                    String lower = lbl.toLowerCase(Locale.ROOT).trim();
                    String norm = lower.replaceAll("[^a-z0-9]", "");
                    Set<String> tokens = new LinkedHashSet<>();
                    for (String t : lower.split("[^a-z0-9]+")) {
                        if (!t.isEmpty()) tokens.add(t);
                    }
                    if (!norm.isEmpty()) {
                        items.add(new LabeledCls(cls, lbl, norm, tokens));
                    }
                }
            }
            if (truncated) break;
        }
        Set<String> disjointPairs = SmellHelpers.collectDisjointPairKeys(ctx.closure());
        Set<String> restrictionLinkedPairs = SmellHelpers.collectRestrictionLinkedPairKeys(ctx.closure());
        Map<IRI, Set<IRI>> ancestorCache = new LinkedHashMap<>();
        Map<String, List<Integer>> buckets = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            LabeledCls it = items.get(i);
            String prefix = it.norm().substring(0, Math.min(3, it.norm().length()));
            buckets.computeIfAbsent("p:" + prefix, ignored -> new ArrayList<>()).add(i);
            for (String tok : it.tokens()) {
                if (tok.length() >= 3) {
                    buckets.computeIfAbsent("t:" + tok, ignored -> new ArrayList<>()).add(i);
                }
            }
        }
        Set<String> seenPairs = new LinkedHashSet<>();
        List<Map<String, Object>> examples = new ArrayList<>();
        for (List<Integer> bucket : buckets.values()) {
            if (bucket.size() < 2 || bucket.size() > 200) continue;
            for (int bi = 0; bi < bucket.size() && examples.size() < ctx.cap(); bi++) {
                LabeledCls a = items.get(bucket.get(bi));
                for (int bj = bi + 1; bj < bucket.size() && examples.size() < ctx.cap(); bj++) {
                    LabeledCls b = items.get(bucket.get(bj));
                    String iriA = a.cls().getIRI().toString();
                    String iriB = b.cls().getIRI().toString();
                    if (iriA.equals(iriB)) continue;
                    if (!SmellHelpers.isOwnedClass(a.cls(), ctx.includeImports(), ctx.ownedSig())
                            && !SmellHelpers.isOwnedClass(b.cls(), ctx.includeImports(), ctx.ownedSig())) {
                        continue;
                    }
                    String pairKey = SmellHelpers.canonicalPairKey(iriA, iriB);
                    if (!seenPairs.add(pairKey)) continue;
                    boolean exactNorm = a.norm().equals(b.norm());
                    int dist = (!exactNorm && Math.abs(a.norm().length() - b.norm().length()) <= 2
                            && a.norm().length() >= 6)
                            ? SmellHelpers.levenshtein(a.norm(), b.norm(), 2) : 99;
                    double jaccard = SmellHelpers.jaccard(a.tokens(), b.tokens());
                    boolean isDisjoint = disjointPairs.contains(pairKey);
                    if (!exactNorm && isDisjoint) {
                        continue;
                    }
                    Set<IRI> ancA = ancestorCache.computeIfAbsent(
                            a.cls().getIRI(), k -> SmellHelpers.namedAncestors(a.cls(), ctx.closure()));
                    Set<IRI> ancB = ancestorCache.computeIfAbsent(
                            b.cls().getIRI(), k -> SmellHelpers.namedAncestors(b.cls(), ctx.closure()));
                    boolean isAncestorDescendant = ancA.contains(b.cls().getIRI())
                            || ancB.contains(a.cls().getIRI());
                    boolean isRestrictionLinked = restrictionLinkedPairs.contains(pairKey);
                    if (!exactNorm && dist > 2 && (isAncestorDescendant || isRestrictionLinked)) {
                        continue;
                    }
                    if (exactNorm || dist <= 2 || (jaccard >= 0.75 && a.tokens().size() >= 2)) {
                        List<String> parentsA = SmellHelpers.directNamedParentLabels(a.cls(), ctx.closure());
                        List<String> parentsB = SmellHelpers.directNamedParentLabels(b.cls(), ctx.closure());
                        List<String> rels = new ArrayList<>();
                        if (isDisjoint) rels.add("disjoint");
                        if (isAncestorDescendant) rels.add("ancestor_descendant");
                        if (isRestrictionLinked) rels.add("restriction_linked");
                        if (!Collections.disjoint(parentsA, parentsB)) rels.add("shared_parent");
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("classes", List.of(iriA, iriB));
                        row.put("labels", List.of(a.label(), b.label()));
                        row.put("reason", exactNorm ? "normalized_label_collision"
                                : (dist <= 2 ? "edit_distance_" + dist : "high_token_overlap"));
                        row.put("definitions", List.of(
                                SmellHelpers.compactDefOrEmpty(a.cls(), ctx.closure(), ctx.defProps()),
                                SmellHelpers.compactDefOrEmpty(b.cls(), ctx.closure(), ctx.defProps())));
                        row.put("parents", List.of(parentsA, parentsB));
                        row.put("structural_relations", rels);
                        examples.add(row);
                    }
                }
            }
            if (examples.size() >= ctx.cap()) break;
        }
        return SmellCheck.smellReviewCheck("near_duplicate_concepts", "warn",
                "Distinct classes have identical normalized labels/synonyms, near-typo edit distance, or high token overlap.",
                examples, truncated);
    }
}
