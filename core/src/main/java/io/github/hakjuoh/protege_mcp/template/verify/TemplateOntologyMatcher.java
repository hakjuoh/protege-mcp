package io.github.hakjuoh.protege_mcp.template.verify;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectHasValue;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectInverseOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectUnionOf;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternAnnotation;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;
import io.github.hakjuoh.protege_mcp.template.ir.TemplateClassExpr;

/**
 * Deterministically extracts exact parameter binding rows ({@code instances}) from an active OWL
 * ontology for a {@link PatternBundle} schema and candidate entity set using structural OWL class
 * expression unification across {@code SubClassOf}, {@code EquivalentClasses},
 * {@code DisjointClasses}, and annotation assertions.
 */
public final class TemplateOntologyMatcher {

    private static final int MAX_EXTRACTED_ROWS = 10_000;
    private static final int MAX_MATCH_RESULTS = 64;
    private static final Pattern SINGLE_PLACEHOLDER = Pattern.compile("^\\{\\{\\s*([^}]+?)\\s*\\}\\}$");

    public record ExtractionResult(
            List<Map<String, Object>> instances,
            List<String> matchedEntities,
            List<String> unmatchedEntities,
            List<Map<String, Object>> partialMatches
    ) {
        public int candidateCount() {
            return matchedEntities.size() + unmatchedEntities.size() + partialMatches.size();
        }

        public double coverageRatio() {
            int candidates = candidateCount();
            if (candidates == 0) {
                return 0.0;
            }
            return Math.round(((double) matchedEntities.size() / candidates) * 10_000.0) / 10_000.0;
        }

        public Map<String, Object> summaryMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("extracted_instances", instances.size());
            m.put("candidate_entities", candidateCount());
            m.put("matched_entities", matchedEntities.size());
            m.put("unmatched_entities", unmatchedEntities.size());
            m.put("partial_matches", partialMatches.size());
            m.put("coverage_ratio", coverageRatio());
            if (!unmatchedEntities.isEmpty()) {
                m.put("unmatched_sample", unmatchedEntities.stream().limit(20).toList());
            }
            if (!partialMatches.isEmpty()) {
                m.put("partial_sample", partialMatches.stream().limit(20).toList());
            }
            return m;
        }
    }

    private TemplateOntologyMatcher() {
    }

    public static ExtractionResult extractInstances(
            OWLOntology active,
            PatternBundle bundle,
            Map<String, String> prefixes,
            List<String> explicitEntities,
            String rootClassRef,
            boolean includeImports) {
        if (active == null || bundle == null || bundle.entities().isEmpty()) {
            return new ExtractionResult(List.of(), List.of(), List.of(), List.of());
        }
        Map<String, String> mergedPrefixes = new LinkedHashMap<>();
        if (prefixes != null) mergedPrefixes.putAll(prefixes);
        mergedPrefixes.putAll(bundle.prefixes());

        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        PatternEntitySlot primarySlot = bundle.entities().get(0);
        String slotToken = "{{@" + primarySlot.role() + "}}";
        Map<String, PatternParam> paramDefs = new LinkedHashMap<>();
        for (PatternParam p : bundle.parameters()) {
            paramDefs.put(p.name(), p);
        }

        List<OWLEntity> candidates = collectCandidates(active, scope, primarySlot.entityType(),
                explicitEntities, rootClassRef, mergedPrefixes);

        List<Map<String, Object>> instances = new ArrayList<>();
        List<String> matched = new ArrayList<>();
        List<String> unmatched = new ArrayList<>();
        List<Map<String, Object>> partials = new ArrayList<>();

        for (OWLEntity entity : candidates) {
            if (instances.size() >= MAX_EXTRACTED_ROWS) {
                break;
            }
            String iri = entity.getIRI().toString();
            Map<String, Object> row = new LinkedHashMap<>();
            String idParam = extractSingleParam(primarySlot.iri());
            if (idParam != null) {
                row.put(idParam, iri);
            }

            // Label extraction
            if (primarySlot.label() != null) {
                String lp = extractSingleParam(primarySlot.label());
                if (lp != null) {
                    List<String> labels = extractAnnotations(scope, entity.getIRI(),
                            "http://www.w3.org/2000/01/rdf-schema#label", primarySlot.labelLang(), false);
                    if (!labels.isEmpty()) {
                        row.put(lp, isMulti(paramDefs, lp) ? labels : labels.get(0));
                    }
                }
            }

            // Slot annotations extraction
            for (PatternAnnotation ann : primarySlot.annotations()) {
                String propIri = resolveIri(ann.property(), mergedPrefixes);
                boolean isIri = ann.valueIri() != null;
                String vp = extractSingleParam(isIri ? ann.valueIri() : ann.value());
                if (vp == null || propIri == null) continue;
                List<String> vals = extractAnnotations(scope, entity.getIRI(), propIri, ann.lang(), isIri);
                if (!vals.isEmpty()) {
                    row.put(vp, isMulti(paramDefs, vp) ? vals : vals.get(0));
                }
            }

            // Axiom extraction on primary entity
            boolean fixedConstraintsSatisfied = true;
            if (entity.isOWLClass()) {
                OWLClass cls = entity.asOWLClass();
                for (Map<String, Object> ax : bundle.axioms()) {
                    String axType = String.valueOf(ax.getOrDefault("axiom_type", "")).trim().toLowerCase(Locale.ROOT);
                    if ("subclass_of".equals(axType) && matchesSlot(ax.get("sub"), slotToken, primarySlot)) {
                        String supRaw = str(ax.get("super"));
                        if (supRaw == null) continue;
                        if (!extractSubClassBinding(scope, cls, supRaw, iri, mergedPrefixes, paramDefs, row)) {
                            fixedConstraintsSatisfied = false;
                        }
                    } else if ("equivalent_classes".equals(axType)) {
                        String other = otherBinarySlotOperand(ax.get("classes"), slotToken, primarySlot);
                        if (other != null && !extractEquivalentClassBinding(
                                scope, cls, other, iri, mergedPrefixes, paramDefs, row)) {
                            fixedConstraintsSatisfied = false;
                        }
                    } else if ("disjoint_classes".equals(axType)) {
                        String other = otherBinarySlotOperand(ax.get("classes"), slotToken, primarySlot);
                        if (other != null && !extractDisjointClassBinding(
                                scope, cls, other, iri, mergedPrefixes, paramDefs, row)) {
                            fixedConstraintsSatisfied = false;
                        }
                    } else if ("annotation_assertion".equals(axType)
                            && matchesSlot(ax.get("subject"), slotToken, primarySlot)) {
                        String propIri = resolveIri(str(ax.get("property")), mergedPrefixes);
                        boolean isIri = ax.get("value_iri") != null;
                        String vp = extractSingleParam(isIri ? str(ax.get("value_iri")) : str(ax.get("value")));
                        if (vp != null && propIri != null) {
                            List<String> vals = extractAnnotations(scope, entity.getIRI(), propIri,
                                    str(ax.get("lang")), isIri);
                            if (!vals.isEmpty()) {
                                row.put(vp, isMulti(paramDefs, vp) ? vals : vals.get(0));
                            }
                        }
                    }
                }
            }

            if (!fixedConstraintsSatisfied) {
                unmatched.add(iri);
                continue;
            }

            List<String> missingRequired = new ArrayList<>();
            for (PatternParam p : bundle.parameters()) {
                if (p.required() && p.defaultValue() == null && !row.containsKey(p.name())) {
                    missingRequired.add(p.name());
                }
            }
            if (missingRequired.isEmpty()) {
                instances.add(row);
                matched.add(iri);
            } else if (row.size() > (idParam != null ? 1 : 0)) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("entity", iri);
                pm.put("missing_required_parameters", missingRequired);
                partials.add(pm);
            } else {
                unmatched.add(iri);
            }
        }

        return new ExtractionResult(instances, matched, unmatched, partials);
    }

    private static boolean extractSubClassBinding(
            Set<OWLOntology> scope,
            OWLClass cls,
            String supRaw,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, PatternParam> paramDefs,
            Map<String, Object> row) {
        TemplateClassExpr template = TemplateClassExpr.parse(supRaw);
        if (template == null) {
            return true;
        }
        List<OWLClassExpression> candidates = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                OWLClassExpression sup = ax.getSuperClass();
                candidates.add(sup);
                // Allow a single non-intersection template (e.g. a restriction or parent) to match
                // a conjunct inside a conjunctive SubClassOf axiom.
                if (!(template instanceof TemplateClassExpr.Intersection) && sup instanceof OWLObjectIntersectionOf) {
                    for (OWLClassExpression c : sup.asConjunctSet()) {
                        candidates.add(c);
                    }
                }
            }
        }
        return matchAndRecord(template, candidates, selfIri, prefixes, paramDefs, row);
    }

    private static boolean extractEquivalentClassBinding(
            Set<OWLOntology> scope,
            OWLClass cls,
            String otherRaw,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, PatternParam> paramDefs,
            Map<String, Object> row) {
        TemplateClassExpr template = TemplateClassExpr.parse(otherRaw);
        if (template == null) {
            return true;
        }
        List<OWLClassExpression> candidates = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLEquivalentClassesAxiom ax : ont.getEquivalentClassesAxioms(cls)) {
                for (OWLClassExpression expr : ax.getClassExpressions()) {
                    if (!expr.equals(cls)) {
                        candidates.add(expr);
                    }
                }
            }
        }
        return matchAndRecord(template, candidates, selfIri, prefixes, paramDefs, row);
    }

    private static boolean extractDisjointClassBinding(
            Set<OWLOntology> scope,
            OWLClass cls,
            String otherRaw,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, PatternParam> paramDefs,
            Map<String, Object> row) {
        TemplateClassExpr template = TemplateClassExpr.parse(otherRaw);
        if (template == null) {
            return true;
        }
        List<OWLClassExpression> candidates = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLDisjointClassesAxiom ax : ont.getDisjointClassesAxioms(cls)) {
                for (OWLClassExpression expr : ax.getClassExpressions()) {
                    if (!expr.equals(cls)) {
                        candidates.add(expr);
                    }
                }
            }
        }
        return matchAndRecord(template, candidates, selfIri, prefixes, paramDefs, row);
    }

    private static boolean matchAndRecord(
            TemplateClassExpr template,
            List<OWLClassExpression> candidates,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, PatternParam> paramDefs,
            Map<String, Object> row) {
        Map<String, String> seed = singleValuedBindings(row);
        List<Map<String, String>> allMatches = new ArrayList<>();
        for (OWLClassExpression expr : candidates) {
            List<Map<String, String>> matched = matchExpr(template, expr, selfIri, prefixes, seed);
            for (Map<String, String> m : matched) {
                allMatches.add(m);
                if (allMatches.size() >= MAX_MATCH_RESULTS) {
                    break;
                }
            }
            if (allMatches.size() >= MAX_MATCH_RESULTS) {
                break;
            }
        }
        if (allMatches.isEmpty()) {
            return !template.hasPlaceholders() ? false : true;
        }
        // Record extracted parameter bindings (multi-valued params aggregate all distinct matches).
        Map<String, LinkedHashSet<String>> collected = new LinkedHashMap<>();
        for (Map<String, String> m : allMatches) {
            for (Map.Entry<String, String> e : m.entrySet()) {
                collected.computeIfAbsent(e.getKey(), ignored -> new LinkedHashSet<>()).add(e.getValue());
            }
        }
        for (Map.Entry<String, LinkedHashSet<String>> e : collected.entrySet()) {
            String param = e.getKey();
            if (row.containsKey(param) && !isMulti(paramDefs, param)) {
                continue;
            }
            List<String> values = new ArrayList<>(e.getValue());
            if (!values.isEmpty()) {
                row.put(param, isMulti(paramDefs, param) ? values : values.get(0));
            }
        }
        return true;
    }

    private static List<Map<String, String>> matchExpr(
            TemplateClassExpr template,
            OWLClassExpression actual,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, String> current) {
        if (template instanceof TemplateClassExpr.NamedClass nc) {
            String expectedIri = resolveIri(nc.rawRef(), prefixes);
            if (expectedIri == null || actual.isAnonymous()) {
                return List.of();
            }
            return expectedIri.equals(actual.asOWLClass().getIRI().toString())
                    ? List.of(current) : List.of();
        }
        if (template instanceof TemplateClassExpr.SlotRef) {
            if (actual.isAnonymous()) return List.of();
            return selfIri.equals(actual.asOWLClass().getIRI().toString())
                    ? List.of(current) : List.of();
        }
        if (template instanceof TemplateClassExpr.VarClass vc) {
            if (actual.isAnonymous() || actual.asOWLClass().isOWLThing()) {
                return List.of();
            }
            return bind(current, vc.paramName(), actual.asOWLClass().getIRI().toString());
        }
        if (template instanceof TemplateClassExpr.Complement comp) {
            if (!(actual instanceof OWLObjectComplementOf oc)) return List.of();
            return matchExpr(comp.operand(), oc.getOperand(), selfIri, prefixes, current);
        }
        if (template instanceof TemplateClassExpr.ObjRestriction r) {
            OWLObjectPropertyExpression actualProp;
            OWLClassExpression actualFiller;
            if (r.quantifier() == TemplateClassExpr.Quantifier.SOME && actual instanceof OWLObjectSomeValuesFrom sv) {
                actualProp = sv.getProperty();
                actualFiller = sv.getFiller();
            } else if (r.quantifier() == TemplateClassExpr.Quantifier.ONLY && actual instanceof OWLObjectAllValuesFrom av) {
                actualProp = av.getProperty();
                actualFiller = av.getFiller();
            } else if (r.quantifier() == TemplateClassExpr.Quantifier.MIN && actual instanceof OWLObjectMinCardinality mc
                    && mc.getCardinality() == r.cardinality()) {
                actualProp = mc.getProperty();
                actualFiller = mc.getFiller();
            } else if (r.quantifier() == TemplateClassExpr.Quantifier.MAX && actual instanceof OWLObjectMaxCardinality mc
                    && mc.getCardinality() == r.cardinality()) {
                actualProp = mc.getProperty();
                actualFiller = mc.getFiller();
            } else if (r.quantifier() == TemplateClassExpr.Quantifier.EXACTLY && actual instanceof OWLObjectExactCardinality ec
                    && ec.getCardinality() == r.cardinality()) {
                actualProp = ec.getProperty();
                actualFiller = ec.getFiller();
            } else {
                return List.of();
            }
            List<Map<String, String>> afterProp = matchProperty(r.property(), actualProp, prefixes, current);
            if (afterProp.isEmpty()) return List.of();
            List<Map<String, String>> out = new ArrayList<>();
            for (Map<String, String> b : afterProp) {
                out.addAll(matchExpr(r.filler(), actualFiller, selfIri, prefixes, b));
            }
            return out;
        }
        if (template instanceof TemplateClassExpr.ObjHasValue hv) {
            if (!(actual instanceof OWLObjectHasValue ahv) || ahv.getFiller().isAnonymous()) {
                return List.of();
            }
            List<Map<String, String>> afterProp = matchProperty(hv.property(), ahv.getProperty(), prefixes, current);
            if (afterProp.isEmpty()) return List.of();
            String actualIndIri = ahv.getFiller().asOWLNamedIndividual().getIRI().toString();
            List<Map<String, String>> out = new ArrayList<>();
            for (Map<String, String> b : afterProp) {
                if (hv.individual() instanceof TemplateClassExpr.TermRef.VarTerm vt) {
                    out.addAll(bind(b, vt.paramName(), actualIndIri));
                } else if (hv.individual() instanceof TemplateClassExpr.TermRef.NamedTerm nt) {
                    String expected = resolveIri(nt.rawRef(), prefixes);
                    if (expected != null && expected.equals(actualIndIri)) {
                        out.add(b);
                    }
                }
            }
            return out;
        }
        if (template instanceof TemplateClassExpr.Intersection inter) {
            if (!(actual instanceof OWLObjectIntersectionOf oi)) return List.of();
            List<OWLClassExpression> actualOps = new ArrayList<>(oi.asConjunctSet());
            List<TemplateClassExpr> templateOps = flattenIntersection(inter);
            return matchCommutativeOperands(templateOps, actualOps, selfIri, prefixes, current);
        }
        if (template instanceof TemplateClassExpr.Union u) {
            if (!(actual instanceof OWLObjectUnionOf ou)) return List.of();
            List<OWLClassExpression> actualOps = new ArrayList<>(ou.asDisjunctSet());
            List<TemplateClassExpr> templateOps = flattenUnion(u);
            return matchCommutativeOperands(templateOps, actualOps, selfIri, prefixes, current);
        }
        return List.of();
    }

    private static List<TemplateClassExpr> flattenIntersection(TemplateClassExpr.Intersection inter) {
        List<TemplateClassExpr> out = new ArrayList<>();
        for (TemplateClassExpr op : inter.operands()) {
            if (op instanceof TemplateClassExpr.Intersection nested) {
                out.addAll(flattenIntersection(nested));
            } else {
                out.add(op);
            }
        }
        return out;
    }

    private static List<TemplateClassExpr> flattenUnion(TemplateClassExpr.Union union) {
        List<TemplateClassExpr> out = new ArrayList<>();
        for (TemplateClassExpr op : union.operands()) {
            if (op instanceof TemplateClassExpr.Union nested) {
                out.addAll(flattenUnion(nested));
            } else {
                out.add(op);
            }
        }
        return out;
    }

    private static List<Map<String, String>> matchCommutativeOperands(
            List<TemplateClassExpr> templateOps,
            List<OWLClassExpression> actualOps,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, String> current) {
        if (templateOps.size() != actualOps.size()) {
            return List.of();
        }
        // Order fixed operands before placeholder-bearing operands to prune backtracking early.
        List<TemplateClassExpr> ordered = new ArrayList<>(templateOps);
        ordered.sort((a, b) -> Boolean.compare(a.hasPlaceholders(), b.hasPlaceholders()));
        boolean[] used = new boolean[actualOps.size()];
        List<Map<String, String>> results = new ArrayList<>();
        backtrackOperands(ordered, 0, actualOps, used, selfIri, prefixes, current, results);
        return results;
    }

    private static void backtrackOperands(
            List<TemplateClassExpr> templateOps,
            int index,
            List<OWLClassExpression> actualOps,
            boolean[] used,
            String selfIri,
            Map<String, String> prefixes,
            Map<String, String> current,
            List<Map<String, String>> results) {
        if (results.size() >= MAX_MATCH_RESULTS) {
            return;
        }
        if (index == templateOps.size()) {
            results.add(current);
            return;
        }
        TemplateClassExpr expected = templateOps.get(index);
        for (int i = 0; i < actualOps.size(); i++) {
            if (used[i]) continue;
            List<Map<String, String>> matched = matchExpr(expected, actualOps.get(i), selfIri, prefixes, current);
            if (!matched.isEmpty()) {
                used[i] = true;
                for (Map<String, String> nextBindings : matched) {
                    backtrackOperands(templateOps, index + 1, actualOps, used, selfIri, prefixes,
                            nextBindings, results);
                    if (results.size() >= MAX_MATCH_RESULTS) break;
                }
                used[i] = false;
            }
        }
    }

    private static List<Map<String, String>> matchProperty(
            TemplateClassExpr.PropRef expected,
            OWLObjectPropertyExpression actual,
            Map<String, String> prefixes,
            Map<String, String> current) {
        if (expected instanceof TemplateClassExpr.PropRef.InverseProp inv) {
            if (!(actual instanceof OWLObjectInverseOf ainv)) return List.of();
            return matchProperty(inv.inner(), ainv.getInverse(), prefixes, current);
        }
        if (actual.isAnonymous()) {
            return List.of();
        }
        String actualIri = actual.asOWLObjectProperty().getIRI().toString();
        if (expected instanceof TemplateClassExpr.PropRef.VarProp vp) {
            return bind(current, vp.paramName(), actualIri);
        }
        if (expected instanceof TemplateClassExpr.PropRef.NamedProp np) {
            String expectedIri = resolveIri(np.rawRef(), prefixes);
            return (expectedIri != null && expectedIri.equals(actualIri)) ? List.of(current) : List.of();
        }
        return List.of();
    }

    private static List<Map<String, String>> bind(Map<String, String> current, String param, String value) {
        String existing = current.get(param);
        if (existing != null) {
            return existing.equals(value) ? List.of(current) : List.of();
        }
        Map<String, String> next = new LinkedHashMap<>(current);
        next.put(param, value);
        return List.of(next);
    }

    private static Map<String, String> singleValuedBindings(Map<String, Object> row) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getValue() instanceof String s && !s.isBlank()) {
                out.put(e.getKey(), s);
            }
        }
        return out;
    }

    private static String otherBinarySlotOperand(Object rawClasses, String slotToken, PatternEntitySlot slot) {
        if (!(rawClasses instanceof List<?> list) || list.size() != 2) {
            return null;
        }
        Object first = list.get(0);
        Object second = list.get(1);
        if (matchesSlot(first, slotToken, slot)) {
            return str(second);
        }
        if (matchesSlot(second, slotToken, slot)) {
            return str(first);
        }
        return null;
    }

    private static List<String> extractAnnotations(
            Set<OWLOntology> scope, IRI subjectIri, String propIri, String expectedLang, boolean expectIri) {
        List<String> out = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(subjectIri)) {
                if (!propIri.equals(ax.getProperty().getIRI().toString())) {
                    continue;
                }
                OWLAnnotationValue val = ax.getValue();
                if (expectIri) {
                    if (val instanceof IRI i && !out.contains(i.toString())) {
                        out.add(i.toString());
                    }
                } else if (val instanceof OWLLiteral lit) {
                    if (expectedLang != null && !expectedLang.isBlank()) {
                        if (!lit.hasLang() || !expectedLang.equalsIgnoreCase(lit.getLang())) {
                            continue;
                        }
                    }
                    String lex = lit.getLiteral();
                    if (!out.contains(lex)) out.add(lex);
                }
            }
        }
        return out;
    }

    private static List<OWLEntity> collectCandidates(
            OWLOntology active,
            Set<OWLOntology> scope,
            String entityType,
            List<String> explicitEntities,
            String rootClassRef,
            Map<String, String> prefixes) {
        List<OWLEntity> out = new ArrayList<>();
        Set<OWLEntity> seen = new LinkedHashSet<>();

        if (explicitEntities != null && !explicitEntities.isEmpty()) {
            for (String ref : explicitEntities) {
                String iri = resolveIri(ref, prefixes);
                if (iri == null) continue;
                for (OWLOntology ont : active.getImportsClosure()) {
                    for (OWLEntity e : ont.getEntitiesInSignature(IRI.create(iri))) {
                        if (matchesEntityType(e, entityType) && seen.add(e)) {
                            out.add(e);
                        }
                    }
                }
            }
            return out;
        }

        if (rootClassRef != null && !rootClassRef.isBlank() && "class".equals(entityType)) {
            String rootIri = resolveIri(rootClassRef, prefixes);
            if (rootIri != null) {
                OWLClass root = active.getOWLOntologyManager().getOWLDataFactory().getOWLClass(IRI.create(rootIri));
                Deque<OWLClass> queue = new ArrayDeque<>();
                Set<OWLClass> visited = new LinkedHashSet<>();
                queue.add(root);
                visited.add(root);
                while (!queue.isEmpty()) {
                    OWLClass current = queue.poll();
                    for (OWLClassExpression sub : EntitySearcher.getSubClasses(current, scope)) {
                        if (!sub.isAnonymous() && !sub.asOWLClass().isOWLNothing()) {
                            OWLClass child = sub.asOWLClass();
                            if (visited.add(child)) {
                                queue.add(child);
                                if (seen.add(child)) out.add(child);
                            }
                        }
                    }
                    // Also discover classes defined solely via EquivalentTo (current and ...).
                    for (OWLOntology ont : scope) {
                        for (OWLEquivalentClassesAxiom eq : ont.getAxioms(org.semanticweb.owlapi.model.AxiomType.EQUIVALENT_CLASSES)) {
                            List<OWLClassExpression> exprs = eq.getClassExpressionsAsList();
                            boolean referencesCurrentAsGenus = false;
                            for (OWLClassExpression expr : exprs) {
                                if (expr instanceof OWLObjectIntersectionOf oi && oi.asConjunctSet().contains(current)) {
                                    referencesCurrentAsGenus = true;
                                    break;
                                }
                            }
                            if (!referencesCurrentAsGenus) continue;
                            for (OWLClassExpression expr : exprs) {
                                if (!expr.isAnonymous() && !expr.asOWLClass().isOWLNothing()) {
                                    OWLClass child = expr.asOWLClass();
                                    if (visited.add(child)) {
                                        queue.add(child);
                                        if (seen.add(child)) out.add(child);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return out;
        }

        for (OWLOntology ont : scope) {
            for (OWLEntity e : ont.getSignature()) {
                if (!e.isBuiltIn() && matchesEntityType(e, entityType) && seen.add(e)) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    private static boolean matchesEntityType(OWLEntity e, String entityType) {
        return switch (entityType) {
            case "class" -> e.isOWLClass();
            case "object_property" -> e.isOWLObjectProperty();
            case "data_property" -> e.isOWLDataProperty();
            case "annotation_property" -> e.isOWLAnnotationProperty();
            case "individual" -> e.isOWLNamedIndividual();
            case "datatype" -> e.isOWLDatatype();
            default -> false;
        };
    }

    private static boolean isMulti(Map<String, PatternParam> paramDefs, String name) {
        PatternParam p = paramDefs.get(name);
        return p != null && p.multiValued();
    }

    private static boolean matchesSlot(Object ref, String slotToken, PatternEntitySlot slot) {
        if (!(ref instanceof String s)) return false;
        String t = s.trim();
        return t.equals(slotToken) || (slot.iri() != null && t.equals(slot.iri()));
    }

    private static String extractSingleParam(String raw) {
        if (raw == null) return null;
        Matcher m = SINGLE_PLACEHOLDER.matcher(raw.trim());
        return m.matches() ? m.group(1).trim() : null;
    }

    private static String resolveIri(String raw, Map<String, String> prefixes) {
        if (raw == null || raw.isBlank()) return null;
        String t = raw.trim();
        if (t.startsWith("<") && t.endsWith(">")) t = t.substring(1, t.length() - 1);
        if (t.contains("://") || t.startsWith("urn:")) return t;
        int colon = t.indexOf(':');
        if (colon > 0) {
            String ns = PrefixExpansion.lookupPrefix(prefixes, t.substring(0, colon));
            if (ns != null) return ns + t.substring(colon + 1);
        }
        return null;
    }

    private static String str(Object raw) {
        return raw instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
