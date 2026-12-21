package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.BridgeBuildResult;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.ComplexAlignmentInput;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.MappingInput;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Standalone OWL bridge module compiler supporting 1:1 SSSOM mappings, complex Manchester
 * alignments, import-layering checks, and optional reasoner validation without mutating source
 * ontologies.
 */
final class BridgeModuleCompiler {

    private static final int MAX_RETURNED_ITEMS = 5000;

    private BridgeModuleCompiler() {
    }

    static BridgeBuildResult compileBridge(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            List<String> importIris,
            OWLOntology active,
            List<OWLOntology> extraContextOntologies,
            List<MappingInput> mappings,
            String exactMatchAxiom,
            List<ComplexAlignmentInput> alignments,
            OWLReasonerFactory reasonerFactory,
            Map<String, String> prefixMap) {
        if (bridgeOntologyIri == null || bridgeOntologyIri.isBlank()) {
            throw new IllegalArgumentException("bridge_ontology_iri is required");
        }
        String exactMode = normalizeExactMatchMode(exactMatchAxiom);

        OWLOntologyManager mgr = OwlManagers.create();
        OWLDataFactory df = mgr.getOWLDataFactory();
        try {
            Map<OWLOntology, OWLOntology> copied = new LinkedHashMap<>();
            List<OWLOntology> contextRoots = new ArrayList<>();
            List<String> contextCollisions = new ArrayList<>();
            if (active != null) {
                contextRoots.add(CrossFrameworkBridgeService.copyOntologyClosure(
                        active, mgr, copied, contextCollisions));
            }
            if (extraContextOntologies != null) {
                for (OWLOntology extra : extraContextOntologies) {
                    if (extra != null) {
                        contextRoots.add(CrossFrameworkBridgeService.copyOntologyClosure(
                                extra, mgr, copied, contextCollisions));
                    }
                }
            }

            OWLOntologyID bridgeId = (bridgeVersionIri != null && !bridgeVersionIri.isBlank())
                    ? new OWLOntologyID(IRI.create(bridgeOntologyIri.trim()), IRI.create(bridgeVersionIri.trim()))
                    : new OWLOntologyID(IRI.create(bridgeOntologyIri.trim()), null);
            OWLOntology bridge = mgr.createOntology(bridgeId);

            Set<String> effectiveImports = new LinkedHashSet<>();
            if (importIris != null) {
                for (String imp : importIris) {
                    if (imp != null && !imp.isBlank()) {
                        effectiveImports.add(imp.trim());
                    }
                }
            }
            for (String imp : effectiveImports) {
                mgr.applyChange(new AddImport(bridge, df.getOWLImportsDeclaration(IRI.create(imp))));
            }

            Set<OWLOntology> combinedClosure = new LinkedHashSet<>();
            for (OWLOntology root : contextRoots) {
                combinedClosure.addAll(root.getImportsClosure());
            }
            combinedClosure.add(bridge);

            // Synthetic context ontology importing contextRoots so HeadlessEntitySupport resolves all entities
            OWLOntology parserContext = mgr.createOntology(
                    new OWLOntologyID(IRI.create("urn:protege-mcp:bridge-parser-context"), null));
            for (OWLOntology root : contextRoots) {
                CrossFrameworkBridgeService.addImportIfHasIri(mgr, df, parserContext, root);
            }

            Map<String, Set<String>> knownTypes = CrossFrameworkBridgeService.collectEntityTypesByIri(
                    combinedClosure);

            List<Map<String, Object>> compiledAxioms = new ArrayList<>();
            List<Map<String, Object>> skippedMappings = new ArrayList<>();
            List<Map<String, Object>> reviewFlaggedMappings = new ArrayList<>();
            Set<OWLAxiom> generatedAxioms = new LinkedHashSet<>();

            if (mappings != null) {
                for (MappingInput m : mappings) {
                    compileOneMapping(m, exactMode, knownTypes, prefixMap, df, combinedClosure,
                            generatedAxioms, compiledAxioms, skippedMappings, reviewFlaggedMappings);
                }
            }

            if (alignments != null) {
                for (ComplexAlignmentInput align : alignments) {
                    compileOneAlignment(align, parserContext, combinedClosure, df,
                            generatedAxioms, compiledAxioms);
                }
            }

            for (OWLAxiom ax : generatedAxioms) {
                mgr.applyChange(new AddAxiom(bridge, ax));
            }

            // Build combined validation closure without mutating source ontologies
            Map<String, Object> validation = new LinkedHashMap<>();
            boolean reasonerIssue = false;
            if (reasonerFactory != null) {
                CrossFrameworkBridgeService.addImportIfHasIri(mgr, df, parserContext, bridge);
                TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                        reasonerFactory, () -> new IllegalStateException("Bridge reasoning cancelled"));
                try {
                    OWLReasoner r = tracking.createNonBufferingReasoner(parserContext);
                    boolean consistent = r.isConsistent();
                    List<String> unsat = new ArrayList<>();
                    if (consistent) {
                        for (OWLClass c : r.getUnsatisfiableClasses().getEntities()) {
                            if (!c.isOWLNothing()
                                    && unsat.size() < CrossFrameworkBridgeService.MAX_UNSAT_CLASSES) {
                                unsat.add(c.getIRI().toString());
                            }
                        }
                    }
                    validation.put("checked", true);
                    validation.put("consistent", consistent);
                    validation.put("unsatisfiable_classes", unsat);
                    reasonerIssue = !consistent || !unsat.isEmpty();
                } finally {
                    tracking.disposeAll();
                }
            } else {
                validation.put("checked", false);
            }

            List<String> layeringIssues = checkImportLayering(
                    bridgeOntologyIri.trim(), bridgeVersionIri, effectiveImports,
                    copied.keySet(), generatedAxioms);
            boolean importLayeringOk = layeringIssues.isEmpty();

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("bridge_ontology_iri", bridgeOntologyIri.trim());
            if (bridgeVersionIri != null && !bridgeVersionIri.isBlank()) {
                response.put("bridge_version_iri", bridgeVersionIri.trim());
            }
            response.put("imports", List.copyOf(effectiveImports));
            response.put("import_layering_ok", importLayeringOk);
            if (!layeringIssues.isEmpty()) {
                response.put("import_layering_issues", layeringIssues);
            }
            response.put("axiom_count", generatedAxioms.size());
            putBoundedList(response, "compiled_axioms", "compiled_axioms_truncated", compiledAxioms);
            putBoundedList(response, "skipped_mappings", "skipped_mappings_truncated", skippedMappings);
            putBoundedList(response, "review_flagged_mappings",
                    "review_flagged_mappings_truncated", reviewFlaggedMappings);
            response.put("validation", validation);
            response.put("review_required",
                    !importLayeringOk || !skippedMappings.isEmpty()
                            || !reviewFlaggedMappings.isEmpty() || reasonerIssue
                            // Context ontologies sharing an IRI but differing in content/version are both
                            // kept (never merged by ID); the ambiguity itself needs a human look.
                            || !contextCollisions.isEmpty());
            return new BridgeBuildResult(bridge, response);
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to compile bridge module: " + e.getMessage(), e);
        }
    }

    private static void putBoundedList(Map<String, Object> response, String field,
            String truncatedField, List<Map<String, Object>> items) {
        if (items.size() > MAX_RETURNED_ITEMS) {
            response.put(field, List.copyOf(items.subList(0, MAX_RETURNED_ITEMS)));
            response.put(truncatedField, items.size() - MAX_RETURNED_ITEMS);
        } else {
            response.put(field, items);
        }
    }

    private static List<String> checkImportLayering(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            Set<String> effectiveImports,
            Set<OWLOntology> combinedClosure,
            Set<OWLAxiom> generatedAxioms) {
        Set<String> bridgeIris = new LinkedHashSet<>();
        bridgeIris.add(bridgeOntologyIri);
        if (bridgeVersionIri != null && !bridgeVersionIri.isBlank()) {
            bridgeIris.add(bridgeVersionIri.trim());
        }

        List<String> issues = new ArrayList<>();
        for (String imp : effectiveImports) {
            if (bridgeIris.contains(imp)) {
                issues.add("self_import: " + imp);
            }
        }

        Set<OWLOntology> importedClosure = new LinkedHashSet<>();
        for (OWLOntology ont : combinedClosure) {
            OWLOntologyID id = ont.getOntologyID();
            String ontIri = id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : null;
            String verIri = id.getVersionIRI().isPresent() ? id.getVersionIRI().get().toString() : null;
            if ((ontIri != null && effectiveImports.contains(ontIri))
                    || (verIri != null && effectiveImports.contains(verIri))) {
                importedClosure.addAll(ont.getImportsClosure());
            }
        }

        for (OWLOntology impOnt : importedClosure) {
            String sourceLabel = impOnt.getOntologyID().getOntologyIRI().isPresent()
                    ? impOnt.getOntologyID().getOntologyIRI().get().toString()
                    : "(anonymous)";
            for (OWLImportsDeclaration decl : impOnt.getImportsDeclarations()) {
                String target = decl.getIRI().toString();
                if (bridgeIris.contains(target)) {
                    issues.add("import_cycle: " + sourceLabel + " imports " + target);
                }
            }
        }

        Set<IRI> importedSignature = new LinkedHashSet<>();
        for (OWLOntology impOnt : importedClosure) {
            for (OWLEntity e : impOnt.getSignature()) {
                importedSignature.add(e.getIRI());
            }
        }

        Set<String> unimportedIris = new TreeSet<>();
        for (OWLAxiom ax : generatedAxioms) {
            if (ax.isLogicalAxiom()) {
                for (OWLEntity e : ax.getAxiomWithoutAnnotations().getSignature()) {
                    if (!e.isBuiltIn() && !importedSignature.contains(e.getIRI())) {
                        unimportedIris.add(e.getIRI().toString());
                    }
                }
            } else if (ax instanceof OWLAnnotationAssertionAxiom ann) {
                if (ann.getSubject() instanceof IRI subj && !importedSignature.contains(subj)) {
                    unimportedIris.add(subj.toString());
                }
                if (ann.getValue() instanceof IRI val && !importedSignature.contains(val)) {
                    unimportedIris.add(val.toString());
                }
            }
        }
        for (String iri : unimportedIris) {
            if (issues.size() >= 200) {
                break;
            }
            issues.add("unimported_entity: " + iri);
        }
        return issues.size() > 200 ? List.copyOf(issues.subList(0, 200)) : List.copyOf(issues);
    }

    private static void compileOneMapping(
            MappingInput m,
            String exactMode,
            Map<String, Set<String>> knownTypes,
            Map<String, String> prefixMap,
            OWLDataFactory df,
            Set<OWLOntology> combinedClosure,
            Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms,
            List<Map<String, Object>> skippedMappings,
            List<Map<String, Object>> reviewFlaggedMappings) {
        if (m == null || isBlank(m.subjectId()) || isBlank(m.predicateId()) || isBlank(m.objectId())) {
            skippedMappings.add(Map.of(
                    "subject_id", m == null || m.subjectId() == null ? "" : m.subjectId(),
                    "predicate_id", m == null || m.predicateId() == null ? "" : m.predicateId(),
                    "object_id", m == null || m.objectId() == null ? "" : m.objectId(),
                    "reason", "Missing subject_id, predicate_id, or object_id"));
            return;
        }
        String subj = expandCurieOrIri(m.subjectId().trim(), combinedClosure, prefixMap);
        String obj = expandCurieOrIri(m.objectId().trim(), combinedClosure, prefixMap);
        String pred = normalizeMappingPredicate(m.predicateId().trim());

        Set<OWLAnnotation> anns = buildMappingAnnotations(df, m);

        if ("skos:closeMatch".equals(pred) || "skos:relatedMatch".equals(pred)) {
            OWLAnnotationProperty prop = df.getOWLAnnotationProperty(IRI.create(expandMappingPredicateIri(pred)));
            OWLAxiom ax = df.getOWLAnnotationAssertionAxiom(prop, IRI.create(subj), IRI.create(obj));
            recordAxiom(ax, anns, "mapping_annotation", combinedClosure, generatedAxioms, compiledAxioms);
            reviewFlaggedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Weak/associative match emitted as annotation only"));
            return;
        }

        String kind = inferSharedEntityKind(knownTypes.get(subj), knownTypes.get(obj));
        if ("incompatible".equals(kind)) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Incompatible entity types between subject and object"));
            return;
        }
        if ("unknown".equals(kind)) {
            // Never guess "class" for an IRI nobody declares: a typo'd full IRI would silently mint fresh
            // classes, and an undeclared individual/property would be punned as a class.
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Subject or object is not declared in the loaded ontologies, so its entity "
                            + "type cannot be determined (misspelled IRI?)"));
            return;
        }
        if ("owl:disjointWith".equals(pred)) {
            if (!"class".equals(kind)) {
                skippedMappings.add(Map.of(
                        "subject_id", subj,
                        "predicate_id", pred,
                        "object_id", obj,
                        "reason", "owl:disjointWith applies to classes; both sides are " + kind));
                return;
            }
            OWLAxiom ax = df.getOWLDisjointClassesAxiom(df.getOWLClass(IRI.create(subj)), df.getOWLClass(IRI.create(obj)));
            recordAxiom(ax, anns, "mapping", combinedClosure, generatedAxioms, compiledAxioms);
            return;
        }
        if ("annotation_property".equals(kind) || "datatype".equals(kind)) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Mappings between " + kind + " entities are not compiled to OWL axioms"));
            return;
        }

        if ("skos:exactMatch".equals(pred) && "annotation_only".equals(exactMode)) {
            OWLAnnotationProperty prop = df.getOWLAnnotationProperty(
                    IRI.create("http://www.w3.org/2004/02/skos/core#exactMatch"));
            OWLAxiom ax = df.getOWLAnnotationAssertionAxiom(prop, IRI.create(subj), IRI.create(obj));
            recordAxiom(ax, anns, "mapping_annotation", combinedClosure, generatedAxioms, compiledAxioms);
            return;
        }

        boolean wantEquiv = "owl:equivalentClass".equals(pred)
                || "owl:equivalentProperty".equals(pred)
                || ("skos:exactMatch".equals(pred) && "equivalent".equals(exactMode));
        boolean wantSub = "rdfs:subClassOf".equals(pred)
                || "skos:broadMatch".equals(pred)
                || ("skos:exactMatch".equals(pred) && "subclass".equals(exactMode));
        boolean wantSuper = "skos:narrowMatch".equals(pred);

        if (!wantEquiv && !wantSub && !wantSuper) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Unsupported mapping predicate '" + pred + "'"));
            return;
        }

        OWLAxiom ax;
        if ("individual".equals(kind) && !wantEquiv) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Individuals can only be equated (SameIndividual); '" + pred
                            + "' is a subsumption"));
            return;
        }
        switch (kind) {
            case "individual" -> ax = df.getOWLSameIndividualAxiom(
                    df.getOWLNamedIndividual(IRI.create(subj)), df.getOWLNamedIndividual(IRI.create(obj)));
            case "object_property" -> {
                OWLObjectProperty sp = df.getOWLObjectProperty(IRI.create(subj));
                OWLObjectProperty op = df.getOWLObjectProperty(IRI.create(obj));
                if (wantEquiv) {
                    ax = df.getOWLEquivalentObjectPropertiesAxiom(sp, op);
                } else if (wantSub) {
                    ax = df.getOWLSubObjectPropertyOfAxiom(sp, op);
                } else {
                    ax = df.getOWLSubObjectPropertyOfAxiom(op, sp);
                }
            }
            case "data_property" -> {
                OWLDataProperty sp = df.getOWLDataProperty(IRI.create(subj));
                OWLDataProperty op = df.getOWLDataProperty(IRI.create(obj));
                if (wantEquiv) {
                    ax = df.getOWLEquivalentDataPropertiesAxiom(sp, op);
                } else if (wantSub) {
                    ax = df.getOWLSubDataPropertyOfAxiom(sp, op);
                } else {
                    ax = df.getOWLSubDataPropertyOfAxiom(op, sp);
                }
            }
            default -> {
                OWLClass sc = df.getOWLClass(IRI.create(subj));
                OWLClass oc = df.getOWLClass(IRI.create(obj));
                if (wantEquiv) {
                    ax = df.getOWLEquivalentClassesAxiom(sc, oc);
                } else if (wantSub) {
                    ax = df.getOWLSubClassOfAxiom(sc, oc);
                } else {
                    ax = df.getOWLSubClassOfAxiom(oc, sc);
                }
            }
        }
        recordAxiom(ax, anns, "mapping", combinedClosure, generatedAxioms, compiledAxioms);
    }

    private static void compileOneAlignment(
            ComplexAlignmentInput align,
            OWLOntology parserContext,
            Set<OWLOntology> combinedClosure,
            OWLDataFactory df,
            Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms) {
        if (align == null || isBlank(align.kind()) || isBlank(align.lhs()) || isBlank(align.rhs())) {
            throw new IllegalArgumentException("Complex alignment requires non-blank kind, lhs, and rhs.");
        }
        String kind = align.kind().trim().toLowerCase(Locale.ROOT);
        Set<OWLAnnotation> anns = buildAlignmentAnnotations(df, align);

        OWLAxiom ax = switch (kind) {
            case "sub_class_of" -> df.getOWLSubClassOfAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "equivalent_to" -> df.getOWLEquivalentClassesAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "disjoint_with" -> df.getOWLDisjointClassesAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "sub_property_of" -> df.getOWLSubObjectPropertyOfAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "equivalent_property" -> df.getOWLEquivalentObjectPropertiesAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "inverse_of" -> df.getOWLInverseObjectPropertiesAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "property_chain" -> {
                String[] parts = align.lhs().split("\\s+o\\s+");
                if (parts.length < 2) {
                    throw new IllegalArgumentException(
                            "property_chain lhs must contain ' o ' separating >= 2 properties: " + align.lhs());
                }
                List<OWLObjectPropertyExpression> chain = new ArrayList<>();
                for (String p : parts) {
                    chain.add(parseObjProp(parserContext, combinedClosure, p, df));
                }
                OWLObjectPropertyExpression target = parseObjProp(parserContext, combinedClosure, align.rhs(), df);
                yield df.getOWLSubPropertyChainOfAxiom(chain, target);
            }
            default -> throw new IllegalArgumentException("Unsupported alignment kind: '" + align.kind() + "'");
        };
        recordAxiom(ax, anns, "complex_alignment", combinedClosure, generatedAxioms, compiledAxioms);
    }

    private static OWLObjectPropertyExpression parseObjProp(OWLOntology ctx, Set<OWLOntology> closure,
            String raw, OWLDataFactory df) {
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("inverse(") && s.endsWith(")")) {
            String inner = s.substring("inverse(".length(), s.length() - 1).trim();
            return df.getOWLObjectInverseOf(
                    HeadlessEntitySupport.resolveEntity(ctx, closure, inner,
                            EntityType.OBJECT_PROPERTY, false, false));
        }
        return HeadlessEntitySupport.resolveEntity(ctx, closure, s,
                EntityType.OBJECT_PROPERTY, false, false);
    }

    private static OWLClassExpression parseCls(OWLOntology ctx, Set<OWLOntology> closure, String expr) {
        return HeadlessEntitySupport.parseClassExpression(ctx, closure, expr.trim(), false);
    }

    private static void recordAxiom(OWLAxiom base, Set<OWLAnnotation> anns, String origin,
            Set<OWLOntology> closure, Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms) {
        OWLAxiom ax = anns.isEmpty() ? base : base.getAnnotatedAxiom(anns);
        if (generatedAxioms.add(ax)) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("origin", origin);
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("manchester", rendered.get("manchester"));
            compiledAxioms.add(row);
        }
    }

    private static Set<OWLAnnotation> buildMappingAnnotations(OWLDataFactory df, MappingInput m) {
        Set<OWLAnnotation> anns = new LinkedHashSet<>();
        if (!isBlank(m.justification())) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("http://purl.org/dc/terms/source")),
                    df.getOWLLiteral(m.justification().trim())));
        }
        if (!isBlank(m.comment())) {
            anns.add(df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(m.comment().trim())));
        }
        if (m.confidence() != null) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("https://w3id.org/sssom/confidence")),
                    df.getOWLLiteral(m.confidence())));
        }
        return anns;
    }

    private static Set<OWLAnnotation> buildAlignmentAnnotations(OWLDataFactory df, ComplexAlignmentInput align) {
        Set<OWLAnnotation> anns = new LinkedHashSet<>();
        if (!isBlank(align.source())) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("http://purl.org/dc/terms/source")),
                    df.getOWLLiteral(align.source().trim())));
        }
        if (!isBlank(align.comment())) {
            anns.add(df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(align.comment().trim())));
        }
        return anns;
    }

    private static String normalizeExactMatchMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "equivalent";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if ("equivalent".equals(norm) || "subclass".equals(norm) || "annotation_only".equals(norm)) {
            return norm;
        }
        throw new IllegalArgumentException(
                "exact_match_axiom must be 'equivalent', 'subclass', or 'annotation_only' (got '" + raw + "').");
    }

    private static String normalizeMappingPredicate(String p) {
        return switch (p) {
            case "http://www.w3.org/2004/02/skos/core#exactMatch" -> "skos:exactMatch";
            case "http://www.w3.org/2004/02/skos/core#broadMatch" -> "skos:broadMatch";
            case "http://www.w3.org/2004/02/skos/core#narrowMatch" -> "skos:narrowMatch";
            case "http://www.w3.org/2004/02/skos/core#closeMatch" -> "skos:closeMatch";
            case "http://www.w3.org/2004/02/skos/core#relatedMatch" -> "skos:relatedMatch";
            case "http://www.w3.org/2002/07/owl#equivalentClass" -> "owl:equivalentClass";
            case "http://www.w3.org/2002/07/owl#equivalentProperty" -> "owl:equivalentProperty";
            case "http://www.w3.org/2002/07/owl#disjointWith" -> "owl:disjointWith";
            case "http://www.w3.org/2000/01/rdf-schema#subClassOf" -> "rdfs:subClassOf";
            default -> p;
        };
    }

    private static String expandMappingPredicateIri(String pred) {
        return switch (pred) {
            case "skos:closeMatch" -> "http://www.w3.org/2004/02/skos/core#closeMatch";
            case "skos:relatedMatch" -> "http://www.w3.org/2004/02/skos/core#relatedMatch";
            default -> pred;
        };
    }

    private static String expandCurieOrIri(String raw, Set<OWLOntology> closure, Map<String, String> prefixMap) {
        String expanded = PrefixExpansion.expandLenient(raw, prefixMap, false);
        if (expanded != null) {
            return expanded;
        }
        OWLEntity found = closure.isEmpty() ? null
                : HeadlessEntitySupport.resolveEntity(closure.iterator().next(), closure, raw, null, false, false);
        return found != null ? found.getIRI().toString() : raw;
    }

    private static String inferSharedEntityKind(Set<String> subjTypes, Set<String> objTypes) {
        if (subjTypes == null || objTypes == null || subjTypes.isEmpty() || objTypes.isEmpty()) {
            return "unknown";
        }
        Set<String> common = new LinkedHashSet<>(subjTypes);
        common.retainAll(objTypes);
        if (common.isEmpty()) {
            return "incompatible";
        }
        for (String kind : List.of("class", "object_property", "data_property", "individual",
                "annotation_property", "datatype")) {
            if (common.contains(kind)) {
                return kind;
            }
        }
        return "unknown";
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
