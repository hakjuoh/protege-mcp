package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;
import java.util.regex.Pattern;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

/** Shared helpers for the modeling quality smell checks. */
final class SmellHelpers {

    private SmellHelpers() {
    }

    static final int MAX_INDEXED_CLASSES = 5000;
    static final Pattern OPAQUE_ID_PATTERN = Pattern.compile(
            "^[A-Za-z]{1,12}[_-]?[0-9a-fA-F]{3,}(?:[_-][0-9a-fA-F]{3,})*$");
    static final Pattern EQ_DEF_PATTERN = Pattern.compile("=\\s*def\\.?");
    static final Pattern PARENTHETICAL_EXAMPLE_START = Pattern.compile(
            "\\((?:examples?\\s*:|e\\.g\\.?[,\\s])");

    static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "into", "onto",
            "upon", "each", "every", "some", "only", "none", "more", "less", "than",
            "such", "when", "where", "which", "whose", "within", "without", "between",
            "about", "over", "under", "used", "using", "have", "has", "been", "being",
            "are", "was", "were", "entity", "thing", "class", "type", "kind");

    static String compactDefOrEmpty(OWLClass cls, Set<OWLOntology> closure,
            Set<String> defProps) {
        String def = firstDefinitionText(cls, closure, defProps);
        return def == null ? "" : def;
    }

    static List<String> sampleFormalAxioms(OWLClass cls, Set<OWLOntology> scope,
            Set<OWLOntology> closure, int max) {
        List<String> axioms = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                String rendered = HeadlessEntitySupport.renderObject(ax, closure)
                        .replaceAll("\\s+", " ").trim();
                if (seen.add(rendered)) {
                    axioms.add(rendered);
                    if (axioms.size() >= max) return axioms;
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getEquivalentClassesAxioms(cls)) {
                String rendered = HeadlessEntitySupport.renderObject(ax, closure)
                        .replaceAll("\\s+", " ").trim();
                if (seen.add(rendered)) {
                    axioms.add(rendered);
                    if (axioms.size() >= max) return axioms;
                }
            }
        }
        return axioms;
    }

    static boolean declaredIn(OWLEntity entity, Set<OWLOntology> onts) {
        for (OWLOntology o : onts) {
            if (o.containsEntityInSignature(entity)) {
                return true;
            }
        }
        return false;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = 0;
        for (String t : a) {
            if (b.contains(t)) inter++;
        }
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    static int levenshtein(String s, String t, int maxDist) {
        int n = s.length();
        int m = t.length();
        if (Math.abs(n - m) > maxDist) return maxDist + 1;
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            int rowMin = curr[0];
            for (int j = 1; j <= m; j++) {
                int cost = s.charAt(i - 1) == t.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, curr[j]);
            }
            if (rowMin > maxDist) return maxDist + 1;
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    static List<OWLClassExpression> conjuncts(OWLClassExpression expr) {
        if (expr instanceof OWLObjectIntersectionOf inter) {
            return inter.getOperandsAsList();
        }
        return List.of(expr);
    }

    static Map<IRI, Set<IRI>> collectSubObjectProperties(Set<OWLOntology> closure) {
        Map<IRI, Set<IRI>> children = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (!ax.getSubProperty().isAnonymous() && !ax.getSuperProperty().isAnonymous()) {
                    children.computeIfAbsent(ax.getSuperProperty().asOWLObjectProperty().getIRI(),
                                    ignored -> new LinkedHashSet<>())
                            .add(ax.getSubProperty().asOWLObjectProperty().getIRI());
                }
            }
        }
        return children;
    }

    static Map<IRI, Set<IRI>> collectSubDataProperties(Set<OWLOntology> closure) {
        Map<IRI, Set<IRI>> children = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLSubDataPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_DATA_PROPERTY)) {
                if (!ax.getSubProperty().isAnonymous() && !ax.getSuperProperty().isAnonymous()) {
                    children.computeIfAbsent(ax.getSuperProperty().asOWLDataProperty().getIRI(),
                                    ignored -> new LinkedHashSet<>())
                            .add(ax.getSubProperty().asOWLDataProperty().getIRI());
                }
            }
        }
        return children;
    }

    static boolean hasPropertyOrSub(IRI rootProp, Set<IRI> candidates,
            Map<IRI, Set<IRI>> subProps) {
        if (candidates.contains(rootProp)) return true;
        Set<IRI> visited = new LinkedHashSet<>();
        Deque<IRI> q = new ArrayDeque<>();
        visited.add(rootProp);
        q.add(rootProp);
        while (!q.isEmpty()) {
            IRI cur = q.poll();
            for (IRI child : subProps.getOrDefault(cur, Set.of())) {
                if (candidates.contains(child)) return true;
                if (visited.add(child)) q.add(child);
            }
        }
        return false;
    }

    static Set<IRI> collectDeclaredIris(Set<OWLOntology> ontologies) {
        Set<IRI> declared = new LinkedHashSet<>();
        for (OWLOntology ont : ontologies) {
            for (var ax : ont.getAxioms(AxiomType.DECLARATION)) {
                OWLEntity e = ax.getEntity();
                if (!e.isBuiltIn() && !EntityVocabulary.isReserved(e)) {
                    declared.add(e.getIRI());
                }
            }
        }
        return declared;
    }

    static String firstDefinitionText(OWLClass cls, Set<OWLOntology> closure,
            Set<String> defProps) {
        String compact = HeadlessEntitySupport.compactDefinition(cls, closure);
        if (compact != null) return compact;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(cls.getIRI())) {
                if (EntityVocabulary.isDefinitionProperty(ax.getProperty(), defProps)
                        && ax.getValue() instanceof OWLLiteral lit
                        && !lit.getLiteral().isBlank()) {
                    return lit.getLiteral().trim();
                }
            }
        }
        return null;
    }

    static Set<IRI> namedAncestors(OWLClass cls, Set<OWLOntology> closure) {
        Set<IRI> visited = new LinkedHashSet<>();
        Deque<OWLClass> q = new ArrayDeque<>();
        q.add(cls);
        while (!q.isEmpty()) {
            OWLClass cur = q.poll();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cur, closure)) {
                if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                    OWLClass p = sup.asOWLClass();
                    if (visited.add(p.getIRI())) {
                        q.add(p);
                    }
                }
            }
        }
        return visited;
    }

    static Set<String> significantTokens(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String tok : text.split("[^a-z0-9]+")) {
            if (tok.length() >= 3 && !STOP_WORDS.contains(tok)) {
                out.add(tok);
            }
        }
        return out;
    }

    static boolean containsWholePhrase(String haystack, String phrase) {
        Pattern pat = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(phrase) + "(?![a-z0-9])");
        return pat.matcher(haystack).find();
    }

    static boolean isOwnedClass(OWLClass cls, boolean includeImports, OwnedSignature ownedSig) {
        return includeImports || ownedSig == null || ownedSig.ownedClasses.contains(cls);
    }

    static String canonicalPairKey(String iriA, String iriB) {
        return iriA.compareTo(iriB) <= 0 ? iriA + "|" + iriB : iriB + "|" + iriA;
    }

    static Set<String> collectDisjointPairKeys(Set<OWLOntology> closure) {
        Set<String> pairs = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLDisjointClassesAxiom ax : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
                addDisjointOperandPairs(ax.getClassExpressions(), pairs);
            }
            for (OWLDisjointUnionAxiom ax : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                addDisjointOperandPairs(ax.getClassExpressions(), pairs);
            }
        }
        return pairs;
    }

    static void addDisjointOperandPairs(Set<OWLClassExpression> exprs, Set<String> pairs) {
        if (exprs.size() > 32) return;
        List<String> iris = new ArrayList<>();
        for (OWLClassExpression ce : exprs) {
            if (!ce.isAnonymous() && !ce.asOWLClass().isOWLThing() && !ce.asOWLClass().isOWLNothing()) {
                iris.add(ce.asOWLClass().getIRI().toString());
            }
        }
        for (int i = 0; i < iris.size(); i++) {
            for (int j = i + 1; j < iris.size(); j++) {
                pairs.add(canonicalPairKey(iris.get(i), iris.get(j)));
            }
        }
    }

    static Set<String> collectRestrictionLinkedPairKeys(Set<OWLOntology> closure) {
        Set<String> pairs = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && ax.getSuperClass().isAnonymous()) {
                    addRestrictionLinks(ax.getSubClass().asOWLClass(), ax.getSuperClass(), pairs);
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClass> named = new ArrayList<>();
                List<OWLClassExpression> anon = new ArrayList<>();
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        named.add(ce.asOWLClass());
                    } else {
                        anon.add(ce);
                    }
                }
                for (OWLClass subj : named) {
                    for (OWLClassExpression ce : anon) {
                        addRestrictionLinks(subj, ce, pairs);
                    }
                }
            }
        }
        return pairs;
    }

    static void addRestrictionLinks(OWLClass subj, OWLClassExpression expr, Set<String> pairs) {
        if (subj.isBuiltIn()) return;
        String subjIri = subj.getIRI().toString();
        for (OWLClassExpression conj : expr.asConjunctSet()) {
            if (!conj.isAnonymous()) continue;
            for (OWLClass ref : conj.getClassesInSignature()) {
                if (!ref.isBuiltIn() && !ref.equals(subj)) {
                    pairs.add(canonicalPairKey(subjIri, ref.getIRI().toString()));
                }
            }
        }
    }

    static List<String> directNamedParentLabels(OWLClass cls, Set<OWLOntology> closure) {
        Set<String> labels = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
            if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing() && !sup.asOWLClass().isOWLNothing()) {
                labels.add(HeadlessEntitySupport.display(sup.asOWLClass(), closure));
            }
        }
        return labels.stream().limit(10).toList();
    }
}
