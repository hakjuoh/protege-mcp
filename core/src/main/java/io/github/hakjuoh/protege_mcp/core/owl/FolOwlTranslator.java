package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;

/**
 * Translates the OWL 2 DL expressible fragment of a parsed {@link FolAst} (infix FOL or CLIF)
 * into {@link OWLAxiom}s for formal equivalence and entailment verification.
 */
final class FolOwlTranslator {

    private FolOwlTranslator() {
    }

    record TranslationResult(
            String expressibility,
            List<OWLAxiom> axioms,
            List<String> beyondOwlReasons) {

        static TranslationResult owlDl(List<OWLAxiom> axioms) {
            return new TranslationResult("owl_dl", List.copyOf(axioms), List.of());
        }

        static TranslationResult beyondOwl(Set<String> reasons) {
            return new TranslationResult("beyond_owl", List.of(), List.copyOf(reasons));
        }
    }

    static TranslationResult translate(FolAst ast, Function<String, OWLEntity> resolver,
            OWLDataFactory df) {
        if (ast == null) {
            return TranslationResult.beyondOwl(Set.of("empty_ast"));
        }
        Set<String> reasons = new LinkedHashSet<>();
        List<String> outerVars = new ArrayList<>();
        FolAst matrix = stripOuterForalls(ast, outerVars);

        // Allow top-level conjunction of sentences
        if (matrix instanceof FolAst.And and) {
            List<OWLAxiom> all = new ArrayList<>();
            for (FolAst c : and.conjuncts()) {
                FolAst rewrapped = outerVars.isEmpty() ? c : new FolAst.Forall(outerVars, c);
                TranslationResult sub = translateSingleSentence(rewrapped, resolver, df, reasons);
                if (!"owl_dl".equals(sub.expressibility())) {
                    return TranslationResult.beyondOwl(reasons.isEmpty()
                            ? Set.of("non_owl_sentence_structure") : reasons);
                }
                all.addAll(sub.axioms());
            }
            return all.isEmpty()
                    ? TranslationResult.beyondOwl(Set.of("non_owl_sentence_structure"))
                    : TranslationResult.owlDl(all);
        }
        return translateSingleSentence(ast, resolver, df, reasons);
    }

    private static TranslationResult translateSingleSentence(FolAst ast,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        List<String> vars = new ArrayList<>();
        FolAst body = stripOuterForalls(ast, vars);

        // If no explicit outer universal quantifier was written (e.g., "Parent(x) <-> ..."),
        // infer single class variable when the matrix uses one consistent variable.
        if (vars.isEmpty()) {
            Set<String> free = collectFreeVars(body, Set.of());
            if (free.size() == 1) {
                vars.add(free.iterator().next());
            } else if (free.size() == 2) {
                vars.addAll(free);
            }
        }

        if (vars.size() == 1) {
            String x = vars.get(0);
            List<OWLAxiom> oneVar = translateOneVarSentence(x, body, resolver, df, reasons);
            if (oneVar != null && !oneVar.isEmpty()) {
                return TranslationResult.owlDl(oneVar);
            }
        } else if (vars.size() == 2) {
            List<OWLAxiom> twoVar = translateTwoVarSentence(
                    vars.get(0), vars.get(1), body, resolver, df, reasons);
            if (twoVar != null && !twoVar.isEmpty()) {
                return TranslationResult.owlDl(twoVar);
            }
        } else if (vars.size() == 3) {
            List<OWLAxiom> threeVar = translateThreeVarSentence(
                    vars.get(0), vars.get(1), vars.get(2), body, resolver, df, reasons);
            if (threeVar != null && !threeVar.isEmpty()) {
                return TranslationResult.owlDl(threeVar);
            }
        } else if (vars.size() > 3) {
            reasons.add("quantifier_arity_exceeds_owl_dl");
        }

        collectBeyondOwlReasons(body, resolver, reasons);
        if (reasons.isEmpty()) {
            reasons.add("non_owl_quantifier_or_sentence_pattern");
        }
        return TranslationResult.beyondOwl(reasons);
    }

    private static List<OWLAxiom> translateOneVarSentence(String x, FolAst body,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        // Reflexive / Irreflexive property: ∀x R(x, x) or ∀x ¬R(x, x)
        if (body instanceof FolAst.Atom atom && !atom.hasFunctionTerm()
                && atom.args().size() == 2 && atom.args().get(0).equals(x) && atom.args().get(1).equals(x)) {
            OWLObjectPropertyExpression prop = resolveObjectProperty(atom.predicate(), resolver);
            if (prop != null && !prop.isAnonymous()) {
                return List.of(df.getOWLReflexiveObjectPropertyAxiom(prop));
            }
        }
        if (body instanceof FolAst.Not not && not.inner() instanceof FolAst.Atom atom
                && !atom.hasFunctionTerm() && atom.args().size() == 2
                && atom.args().get(0).equals(x) && atom.args().get(1).equals(x)) {
            OWLObjectPropertyExpression prop = resolveObjectProperty(atom.predicate(), resolver);
            if (prop != null && !prop.isAnonymous()) {
                return List.of(df.getOWLIrreflexiveObjectPropertyAxiom(prop));
            }
        }
        // Disjointness: ∀x ¬(A(x) ∧ B(x))
        if (body instanceof FolAst.Not not && not.inner() instanceof FolAst.And and
                && and.conjuncts().size() == 2) {
            OWLClassExpression c1 = translateClassExpr(and.conjuncts().get(0), x, resolver, df, reasons);
            OWLClassExpression c2 = translateClassExpr(and.conjuncts().get(1), x, resolver, df, reasons);
            if (c1 != null && c2 != null) {
                return List.of(df.getOWLDisjointClassesAxiom(c1, c2));
            }
        }
        // SubClassOf: ∀x (LHS(x) → RHS(x))
        if (body instanceof FolAst.Implies imp) {
            OWLClassExpression lhs = translateClassExpr(imp.left(), x, resolver, df, reasons);
            OWLClassExpression rhs = translateClassExpr(imp.right(), x, resolver, df, reasons);
            if (lhs != null && rhs != null) {
                return List.of(df.getOWLSubClassOfAxiom(lhs, rhs));
            }
        }
        // EquivalentClasses: ∀x (LHS(x) ↔ RHS(x))
        if (body instanceof FolAst.Iff iff) {
            OWLClassExpression lhs = translateClassExpr(iff.left(), x, resolver, df, reasons);
            OWLClassExpression rhs = translateClassExpr(iff.right(), x, resolver, df, reasons);
            if (lhs != null && rhs != null) {
                return List.of(df.getOWLEquivalentClassesAxiom(lhs, rhs));
            }
        }
        return null;
    }

    private static List<OWLAxiom> translateTwoVarSentence(String v1, String v2, FolAst body,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        if (body instanceof FolAst.Implies imp) {
            // R(v1, v2) -> ...
            BinaryPropMatch lhsProp = matchBinaryProp(imp.left(), v1, v2, resolver);
            if (lhsProp != null) {
                // SubProperty / Symmetric / Asymmetric
                BinaryPropMatch rhsProp = matchBinaryProp(imp.right(), v1, v2, resolver);
                if (rhsProp != null) {
                    if (lhsProp.sameOrder() == rhsProp.sameOrder()) {
                        return List.of(df.getOWLSubObjectPropertyOfAxiom(lhsProp.prop(), rhsProp.prop()));
                    }
                    if (lhsProp.prop().equals(rhsProp.prop())) {
                        return List.of(df.getOWLSymmetricObjectPropertyAxiom(lhsProp.prop()));
                    }
                    return List.of(df.getOWLSubObjectPropertyOfAxiom(
                            lhsProp.prop(), rhsProp.prop().getInverseProperty()));
                }
                if (imp.right() instanceof FolAst.Not not) {
                    BinaryPropMatch negRhs = matchBinaryProp(not.inner(), v1, v2, resolver);
                    if (negRhs != null) {
                        if (lhsProp.prop().equals(negRhs.prop()) && lhsProp.sameOrder() != negRhs.sameOrder()) {
                            return List.of(df.getOWLAsymmetricObjectPropertyAxiom(lhsProp.prop()));
                        }
                        if (lhsProp.sameOrder() == negRhs.sameOrder()) {
                            return List.of(df.getOWLDisjointObjectPropertiesAxiom(lhsProp.prop(), negRhs.prop()));
                        }
                    }
                }
                // Domain / Range: R(x, y) -> C(x) or R(x, y) -> C(y)
                String domainVar = lhsProp.sameOrder() ? v1 : v2;
                String rangeVar = lhsProp.sameOrder() ? v2 : v1;
                Set<String> rhsFree = collectFreeVars(imp.right(), Set.of());
                if (rhsFree.equals(Set.of(domainVar))) {
                    OWLClassExpression dom = translateClassExpr(imp.right(), domainVar, resolver, df, reasons);
                    if (dom != null) {
                        return List.of(df.getOWLObjectPropertyDomainAxiom(lhsProp.prop(), dom));
                    }
                }
                if (rhsFree.equals(Set.of(rangeVar))) {
                    OWLClassExpression rng = translateClassExpr(imp.right(), rangeVar, resolver, df, reasons);
                    if (rng != null) {
                        return List.of(df.getOWLObjectPropertyRangeAxiom(lhsProp.prop(), rng));
                    }
                }
            }
        }
        if (body instanceof FolAst.Iff iff) {
            BinaryPropMatch lhsProp = matchBinaryProp(iff.left(), v1, v2, resolver);
            BinaryPropMatch rhsProp = matchBinaryProp(iff.right(), v1, v2, resolver);
            if (lhsProp != null && rhsProp != null) {
                if (lhsProp.sameOrder() == rhsProp.sameOrder()) {
                    return List.of(df.getOWLEquivalentObjectPropertiesAxiom(lhsProp.prop(), rhsProp.prop()));
                }
                return List.of(df.getOWLInverseObjectPropertiesAxiom(lhsProp.prop(), rhsProp.prop()));
            }
        }
        // Check if one variable is actually unused (e.g. ∀x ∀y (A(x) -> (R(x,y) -> B(y))))
        // Rewrite ∀x ∀y (A(x) ∧ R(x,y) -> B(y)) as A SubClassOf (R only B)
        if (body instanceof FolAst.Implies imp && imp.left() instanceof FolAst.And and
                && and.conjuncts().size() == 2) {
            for (int swap = 0; swap < 2; swap++) {
                FolAst cPart = and.conjuncts().get(swap);
                FolAst rPart = and.conjuncts().get(1 - swap);
                BinaryPropMatch pm = matchBinaryProp(rPart, v1, v2, resolver);
                if (pm == null) continue;
                String subjVar = pm.sameOrder() ? v1 : v2;
                String objVar = pm.sameOrder() ? v2 : v1;
                if (collectFreeVars(cPart, Set.of()).equals(Set.of(subjVar))
                        && collectFreeVars(imp.right(), Set.of()).equals(Set.of(objVar))) {
                    OWLClassExpression sub = translateClassExpr(cPart, subjVar, resolver, df, reasons);
                    OWLClassExpression filler = translateClassExpr(imp.right(), objVar, resolver, df, reasons);
                    if (sub != null && filler != null) {
                        return List.of(df.getOWLSubClassOfAxiom(sub,
                                df.getOWLObjectAllValuesFrom(pm.prop(), filler)));
                    }
                }
            }
        }
        return null;
    }

    private static List<OWLAxiom> translateThreeVarSentence(String v1, String v2, String v3,
            FolAst body, Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        if (!(body instanceof FolAst.Implies imp) || !(imp.left() instanceof FolAst.And and)
                || and.conjuncts().size() != 2) {
            return null;
        }
        FolAst left1 = and.conjuncts().get(0);
        FolAst left2 = and.conjuncts().get(1);
        if (!(left1 instanceof FolAst.Atom a1) || !(left2 instanceof FolAst.Atom a2)
                || a1.hasFunctionTerm() || a2.hasFunctionTerm()
                || a1.args().size() != 2 || a2.args().size() != 2) {
            return null;
        }
        OWLObjectPropertyExpression p1 = resolveObjectProperty(a1.predicate(), resolver);
        OWLObjectPropertyExpression p2 = resolveObjectProperty(a2.predicate(), resolver);
        if (p1 == null || p2 == null) {
            return null;
        }
        // Functional: R(x, y) ∧ R(x, z) -> y = z ; InverseFunctional: R(y, x) ∧ R(z, x) -> y = z
        if (imp.right() instanceof FolAst.Eq eq && !eq.negated() && !eq.hasFunctionTerm()
                && p1.equals(p2)) {
            Set<String> eqVars = Set.of(eq.left(), eq.right());
            if (a1.args().get(0).equals(a2.args().get(0))
                    && eqVars.equals(Set.of(a1.args().get(1), a2.args().get(1)))) {
                return List.of(df.getOWLFunctionalObjectPropertyAxiom(p1));
            }
            if (a1.args().get(1).equals(a2.args().get(1))
                    && eqVars.equals(Set.of(a1.args().get(0), a2.args().get(0)))) {
                return List.of(df.getOWLInverseFunctionalObjectPropertyAxiom(p1));
            }
        }
        // Transitivity or Property Chain: R1(a, b) ∧ R2(b, c) -> S(a, c)
        if (imp.right() instanceof FolAst.Atom head && !head.hasFunctionTerm() && head.args().size() == 2) {
            OWLObjectPropertyExpression headProp = resolveObjectProperty(head.predicate(), resolver);
            if (headProp == null) {
                return null;
            }
            String h0 = head.args().get(0);
            String h1 = head.args().get(1);
            if (a1.args().get(0).equals(h0) && a1.args().get(1).equals(a2.args().get(0))
                    && a2.args().get(1).equals(h1)) {
                if (p1.equals(p2) && p1.equals(headProp)) {
                    return List.of(df.getOWLTransitiveObjectPropertyAxiom(headProp));
                }
                return List.of(df.getOWLSubPropertyChainOfAxiom(List.of(p1, p2), headProp));
            }
            if (a2.args().get(0).equals(h0) && a2.args().get(1).equals(a1.args().get(0))
                    && a1.args().get(1).equals(h1)) {
                if (p1.equals(p2) && p1.equals(headProp)) {
                    return List.of(df.getOWLTransitiveObjectPropertyAxiom(headProp));
                }
                return List.of(df.getOWLSubPropertyChainOfAxiom(List.of(p2, p1), headProp));
            }
        }
        return null;
    }

    private static OWLClassExpression translateClassExpr(FolAst node, String x,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        if (node instanceof FolAst.Atom atom) {
            if (atom.hasFunctionTerm()) {
                reasons.add("function_term_not_expressible_in_owl");
                return null;
            }
            if (atom.args().size() == 1 && atom.args().get(0).equals(x)) {
                OWLEntity resolved = resolver.apply(atom.predicate());
                if (resolved != null && resolved.isOWLClass()) {
                    return resolved.asOWLClass();
                }
                reasons.add("unresolved_or_non_class_predicate:" + atom.predicate());
                return null;
            }
            if (atom.args().size() == 2 && atom.args().get(0).equals(x) && atom.args().get(1).equals(x)) {
                OWLObjectPropertyExpression prop = resolveObjectProperty(atom.predicate(), resolver);
                if (prop != null) {
                    return df.getOWLObjectHasSelf(prop);
                }
            }
            if (atom.args().size() > 2) {
                reasons.add("higher_arity_predicate:" + atom.predicate() + "/" + atom.args().size());
            } else {
                reasons.add("non_guarded_atom:" + atom.predicate());
            }
            return null;
        }
        if (node instanceof FolAst.Not not) {
            OWLClassExpression inner = translateClassExpr(not.inner(), x, resolver, df, reasons);
            return inner == null ? null : df.getOWLObjectComplementOf(inner);
        }
        if (node instanceof FolAst.And and) {
            Set<OWLClassExpression> ops = new LinkedHashSet<>();
            for (FolAst c : and.conjuncts()) {
                OWLClassExpression op = translateClassExpr(c, x, resolver, df, reasons);
                if (op == null) return null;
                ops.add(op);
            }
            return ops.size() == 1 ? ops.iterator().next() : df.getOWLObjectIntersectionOf(ops);
        }
        if (node instanceof FolAst.Or or) {
            Set<OWLClassExpression> ops = new LinkedHashSet<>();
            for (FolAst d : or.disjuncts()) {
                OWLClassExpression op = translateClassExpr(d, x, resolver, df, reasons);
                if (op == null) return null;
                ops.add(op);
            }
            return ops.size() == 1 ? ops.iterator().next() : df.getOWLObjectUnionOf(ops);
        }
        if (node instanceof FolAst.Implies imp) {
            OWLClassExpression lhs = translateClassExpr(imp.left(), x, resolver, df, reasons);
            OWLClassExpression rhs = translateClassExpr(imp.right(), x, resolver, df, reasons);
            if (lhs == null || rhs == null) return null;
            return df.getOWLObjectUnionOf(df.getOWLObjectComplementOf(lhs), rhs);
        }
        if (node instanceof FolAst.Exists ex) {
            return translateExistential(ex, x, resolver, df, reasons);
        }
        if (node instanceof FolAst.Forall fa) {
            return translateUniversal(fa, x, resolver, df, reasons);
        }
        if (node instanceof FolAst.Cmp) {
            reasons.add("comparison_operator_beyond_owl");
            return null;
        }
        if (node instanceof FolAst.Eq) {
            reasons.add("unbounded_equality_beyond_owl");
            return null;
        }
        return null;
    }

    private static OWLClassExpression translateExistential(FolAst.Exists ex, String x,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        if (ex.vars().size() != 1) {
            reasons.add("multi_variable_existential_beyond_guarded_owl");
            return null;
        }
        String y = ex.vars().get(0);
        if (y.equals(x)) {
            reasons.add("shadowed_bound_variable");
            return null;
        }
        // ∃y R(x, y)  or  ∃y R(y, x)
        OWLObjectPropertyExpression directGuard = matchDirectedGuard(ex.body(), x, y, resolver);
        if (directGuard != null) {
            return df.getOWLObjectSomeValuesFrom(directGuard, df.getOWLThing());
        }
        // ∃y (R(x, y) ∧ ψ(y))
        if (ex.body() instanceof FolAst.And and) {
            OWLObjectPropertyExpression guardProp = null;
            List<FolAst> rest = new ArrayList<>();
            for (FolAst c : and.conjuncts()) {
                if (guardProp == null) {
                    OWLObjectPropertyExpression candidate = matchDirectedGuard(c, x, y, resolver);
                    if (candidate != null) {
                        guardProp = candidate;
                        continue;
                    }
                }
                rest.add(c);
            }
            if (guardProp != null) {
                if (rest.isEmpty()) {
                    return df.getOWLObjectSomeValuesFrom(guardProp, df.getOWLThing());
                }
                FolAst fillerAst = rest.size() == 1 ? rest.get(0) : new FolAst.And(rest);
                if (!collectFreeVars(fillerAst, Set.of()).contains(x)) {
                    OWLClassExpression filler = translateClassExpr(fillerAst, y, resolver, df, reasons);
                    if (filler != null) {
                        return df.getOWLObjectSomeValuesFrom(guardProp, filler);
                    }
                } else {
                    reasons.add("non_tree_quantifier_pattern");
                }
            }
        }
        return null;
    }

    private static OWLClassExpression translateUniversal(FolAst.Forall fa, String x,
            Function<String, OWLEntity> resolver, OWLDataFactory df, Set<String> reasons) {
        // ∀y (R(x, y) → ψ(y))
        if (fa.vars().size() == 1) {
            String y = fa.vars().get(0);
            if (!y.equals(x) && fa.body() instanceof FolAst.Implies imp) {
                OWLObjectPropertyExpression guard = matchDirectedGuard(imp.left(), x, y, resolver);
                if (guard != null && !collectFreeVars(imp.right(), Set.of()).contains(x)) {
                    OWLClassExpression filler = translateClassExpr(imp.right(), y, resolver, df, reasons);
                    if (filler != null) {
                        return df.getOWLObjectAllValuesFrom(guard, filler);
                    }
                }
            }
        }
        // ∀y, z (R(x, y) ∧ R(x, z) → y = z)  =>  R max 1 owl:Thing
        if (fa.vars().size() == 2 && fa.body() instanceof FolAst.Implies imp
                && imp.left() instanceof FolAst.And and && and.conjuncts().size() == 2
                && imp.right() instanceof FolAst.Eq eq && !eq.negated() && !eq.hasFunctionTerm()) {
            String y = fa.vars().get(0);
            String z = fa.vars().get(1);
            OWLObjectPropertyExpression p1 = matchDirectedGuard(and.conjuncts().get(0), x, y, resolver);
            OWLObjectPropertyExpression p2 = matchDirectedGuard(and.conjuncts().get(1), x, z, resolver);
            if (p1 != null && p1.equals(p2) && Set.of(eq.left(), eq.right()).equals(Set.of(y, z))) {
                return df.getOWLObjectMaxCardinality(1, p1, df.getOWLThing());
            }
        }
        reasons.add("non_guarded_universal_quantifier");
        return null;
    }

    private record BinaryPropMatch(OWLObjectPropertyExpression prop, boolean sameOrder) {
    }

    private static BinaryPropMatch matchBinaryProp(FolAst node, String v1, String v2,
            Function<String, OWLEntity> resolver) {
        if (!(node instanceof FolAst.Atom atom) || atom.hasFunctionTerm() || atom.args().size() != 2) {
            return null;
        }
        OWLObjectPropertyExpression prop = resolveObjectProperty(atom.predicate(), resolver);
        if (prop == null) {
            return null;
        }
        if (atom.args().get(0).equals(v1) && atom.args().get(1).equals(v2)) {
            return new BinaryPropMatch(prop, true);
        }
        if (atom.args().get(0).equals(v2) && atom.args().get(1).equals(v1)) {
            return new BinaryPropMatch(prop, false);
        }
        return null;
    }

    private static OWLObjectPropertyExpression matchDirectedGuard(FolAst node, String fromVar,
            String toVar, Function<String, OWLEntity> resolver) {
        if (!(node instanceof FolAst.Atom atom) || atom.hasFunctionTerm() || atom.args().size() != 2) {
            return null;
        }
        OWLObjectPropertyExpression prop = resolveObjectProperty(atom.predicate(), resolver);
        if (prop == null) {
            return null;
        }
        if (atom.args().get(0).equals(fromVar) && atom.args().get(1).equals(toVar)) {
            return prop;
        }
        if (atom.args().get(0).equals(toVar) && atom.args().get(1).equals(fromVar)) {
            return prop.getInverseProperty();
        }
        return null;
    }

    private static OWLObjectPropertyExpression resolveObjectProperty(String name,
            Function<String, OWLEntity> resolver) {
        OWLEntity entity = resolver.apply(name);
        return entity != null && entity.isOWLObjectProperty() ? entity.asOWLObjectProperty() : null;
    }

    private static FolAst stripOuterForalls(FolAst node, List<String> vars) {
        FolAst cur = node;
        while (cur instanceof FolAst.Forall fa) {
            vars.addAll(fa.vars());
            cur = fa.body();
        }
        return cur;
    }

    private static Set<String> collectFreeVars(FolAst node, Set<String> bound) {
        Set<String> out = new LinkedHashSet<>();
        collectFreeVarsInto(node, bound, out);
        return out;
    }

    private static void collectFreeVarsInto(FolAst node, Set<String> bound, Set<String> out) {
        if (node instanceof FolAst.Forall fa) {
            Set<String> next = new LinkedHashSet<>(bound);
            next.addAll(fa.vars());
            collectFreeVarsInto(fa.body(), next, out);
        } else if (node instanceof FolAst.Exists ex) {
            Set<String> next = new LinkedHashSet<>(bound);
            next.addAll(ex.vars());
            collectFreeVarsInto(ex.body(), next, out);
        } else if (node instanceof FolAst.Iff iff) {
            collectFreeVarsInto(iff.left(), bound, out);
            collectFreeVarsInto(iff.right(), bound, out);
        } else if (node instanceof FolAst.Implies imp) {
            collectFreeVarsInto(imp.left(), bound, out);
            collectFreeVarsInto(imp.right(), bound, out);
        } else if (node instanceof FolAst.And and) {
            for (FolAst c : and.conjuncts()) collectFreeVarsInto(c, bound, out);
        } else if (node instanceof FolAst.Or or) {
            for (FolAst d : or.disjuncts()) collectFreeVarsInto(d, bound, out);
        } else if (node instanceof FolAst.Not not) {
            collectFreeVarsInto(not.inner(), bound, out);
        } else if (node instanceof FolAst.Atom atom) {
            for (String a : atom.args()) {
                if (!bound.contains(a)) out.add(a);
            }
        } else if (node instanceof FolAst.Eq eq) {
            if (!bound.contains(eq.left())) out.add(eq.left());
            if (!bound.contains(eq.right())) out.add(eq.right());
        } else if (node instanceof FolAst.Cmp cmp) {
            if (!bound.contains(cmp.left())) out.add(cmp.left());
            if (!bound.contains(cmp.right())) out.add(cmp.right());
        }
    }

    private static void collectBeyondOwlReasons(FolAst node, Function<String, OWLEntity> resolver,
            Set<String> reasons) {
        if (node instanceof FolAst.Forall fa) {
            collectBeyondOwlReasons(fa.body(), resolver, reasons);
        } else if (node instanceof FolAst.Exists ex) {
            collectBeyondOwlReasons(ex.body(), resolver, reasons);
        } else if (node instanceof FolAst.Iff iff) {
            collectBeyondOwlReasons(iff.left(), resolver, reasons);
            collectBeyondOwlReasons(iff.right(), resolver, reasons);
        } else if (node instanceof FolAst.Implies imp) {
            collectBeyondOwlReasons(imp.left(), resolver, reasons);
            collectBeyondOwlReasons(imp.right(), resolver, reasons);
        } else if (node instanceof FolAst.And and) {
            for (FolAst c : and.conjuncts()) collectBeyondOwlReasons(c, resolver, reasons);
        } else if (node instanceof FolAst.Or or) {
            for (FolAst d : or.disjuncts()) collectBeyondOwlReasons(d, resolver, reasons);
        } else if (node instanceof FolAst.Not not) {
            collectBeyondOwlReasons(not.inner(), resolver, reasons);
        } else if (node instanceof FolAst.Atom atom) {
            if (atom.hasFunctionTerm()) {
                reasons.add("function_term_not_expressible_in_owl");
            }
            if (atom.args().size() > 2) {
                reasons.add("higher_arity_predicate:" + atom.predicate() + "/" + atom.args().size());
            } else if (resolver.apply(atom.predicate()) == null) {
                reasons.add("unresolved_predicate:" + atom.predicate());
            }
        } else if (node instanceof FolAst.Cmp) {
            reasons.add("comparison_operator_beyond_owl");
        } else if (node instanceof FolAst.Unsupported u) {
            reasons.add(u.reason());
        }
    }
}
