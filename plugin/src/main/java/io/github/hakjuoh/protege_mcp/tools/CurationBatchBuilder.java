package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;

import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator building, planning, and applying {@code create_term}, {@code create_terms},
 *  {@code create_property}, and {@code create_properties}. */
final class CurationBatchBuilder {

    private CurationBatchBuilder() {
    }

    static CallToolResult createSingleTerm(OWLModelManager mm, Map<String, Object> a, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        OWLClass cls = (OWLClass) WriteTools.createEntity(mm, "class", a, changes);
        List<OWLClassExpression> parents = classExprs(mm, a, "parents", "parent", strict);
        List<OWLClassExpression> equivalents = classExprs(mm, a, "equivalent_to", null, strict);
        OWLAnnotationProperty defProp = definitionProperty(mm, a, strict);
        String defText = Tools.optString(a, "definition");
        String defLang = Tools.optString(a, "definition_lang");
        Set<OWLAnnotation> extra = Tools.annotationSet(mm, a, "annotations", strict);
        changes.addAll(termAxioms(df, ont, cls, parents, equivalents, defProp, defText, defLang, extra));
        return applyCuration(mm, ont, changes, strict, cls, Tools.json());
    }

    static CallToolResult createSingleProperty(
            OWLModelManager mm, Map<String, Object> a, String type, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        OWLEntity prop = WriteTools.createEntity(mm, type + "_property", a, changes);
        changes.addAll("data".equals(type)
                ? dataPropertyAxioms(mm, df, ont, (OWLDataProperty) prop, a, strict)
                : objectPropertyAxioms(mm, df, ont, (OWLObjectProperty) prop, a, strict));
        return applyCuration(mm, ont, changes, strict, prop, Tools.json());
    }

    static List<OWLOntologyChange> termAxioms(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            List<OWLClassExpression> parents, List<OWLClassExpression> equivalents,
            OWLAnnotationProperty defProp, String defText, String defLang, Set<OWLAnnotation> extra) {
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        for (OWLClassExpression parent : parents) {
            add(changes, ont, df.getOWLSubClassOfAxiom(cls, parent));
        }
        for (OWLClassExpression equiv : equivalents) {
            add(changes, ont, df.getOWLEquivalentClassesAxiom(cls, equiv));
        }
        addAnnotationAxioms(changes, df, ont, cls, defProp, defText, defLang, extra);
        return changes;
    }

    private static List<OWLOntologyChange> objectPropertyAxioms(OWLModelManager mm, OWLDataFactory df,
            OWLOntology ont, OWLObjectProperty prop, Map<String, Object> a, boolean strict) {
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        String domain = Tools.optString(a, "domain");
        if (domain != null) {
            add(changes, ont, df.getOWLObjectPropertyDomainAxiom(prop,
                    Tools.resolveClassExpression(mm, domain, strict)));
        }
        String range = Tools.optString(a, "range");
        if (range != null) {
            add(changes, ont, df.getOWLObjectPropertyRangeAxiom(prop,
                    Tools.resolveClassExpression(mm, range, strict)));
        }
        for (String sup : Tools.stringList(a, "super_properties")) {
            add(changes, ont, df.getOWLSubObjectPropertyOfAxiom(prop,
                    Tools.resolveObjectProperty(mm, sup, strict)));
        }
        for (String ch : Tools.stringList(a, "characteristics")) {
            add(changes, ont, objectCharacteristicAxiom(df, ch, prop));
        }
        String inverse = Tools.optString(a, "inverse_of");
        if (inverse != null) {
            add(changes, ont, df.getOWLInverseObjectPropertiesAxiom(prop,
                    Tools.resolveObjectProperty(mm, inverse, strict)));
        }
        addAnnotationAxioms(changes, df, ont, prop, definitionProperty(mm, a, strict),
                Tools.optString(a, "definition"), Tools.optString(a, "definition_lang"),
                Tools.annotationSet(mm, a, "annotations", strict));
        return changes;
    }

    private static List<OWLOntologyChange> dataPropertyAxioms(OWLModelManager mm, OWLDataFactory df,
            OWLOntology ont, OWLDataProperty prop, Map<String, Object> a, boolean strict) {
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        String domain = Tools.optString(a, "domain");
        if (domain != null) {
            add(changes, ont, df.getOWLDataPropertyDomainAxiom(prop,
                    Tools.resolveClassExpression(mm, domain, strict)));
        }
        String range = Tools.optString(a, "range");
        if (range != null) {
            OWLDataRange dr = Tools.resolveDataRange(mm, range, strict);
            add(changes, ont, df.getOWLDataPropertyRangeAxiom(prop, dr));
        }
        for (String sup : Tools.stringList(a, "super_properties")) {
            add(changes, ont, df.getOWLSubDataPropertyOfAxiom(prop,
                    Tools.resolveDataProperty(mm, sup, strict)));
        }
        for (String ch : Tools.stringList(a, "characteristics")) {
            add(changes, ont, dataCharacteristicAxiom(df, ch, prop));
        }
        if (Tools.optString(a, "inverse_of") != null) {
            throw new ToolArgException("inverse_of applies to object properties only; a data property "
                    + "has no inverse.");
        }
        addAnnotationAxioms(changes, df, ont, prop, definitionProperty(mm, a, strict),
                Tools.optString(a, "definition"), Tools.optString(a, "definition_lang"),
                Tools.annotationSet(mm, a, "annotations", strict));
        return changes;
    }

    static void add(List<OWLOntologyChange> changes, OWLOntology ont, OWLAxiom ax) {
        if (changes instanceof CurationTools.CurationChanges recording) {
            recording.addIntended(ont, ax);
            return;
        }
        if (!ont.containsAxiom(ax)) {
            changes.add(new AddAxiom(ont, ax));
        }
    }

    private static void addAnnotationAxioms(List<OWLOntologyChange> changes, OWLDataFactory df,
            OWLOntology ont, OWLEntity subject, OWLAnnotationProperty defProp, String defText,
            String defLang, Set<OWLAnnotation> extra) {
        if (defText != null) {
            OWLLiteral lit = defLang != null ? df.getOWLLiteral(defText, defLang) : df.getOWLLiteral(defText);
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(defProp, subject.getIRI(), lit));
        }
        for (OWLAnnotation ann : extra) {
            OWLAnnotationValue value = ann.getValue();
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(ann.getProperty(), subject.getIRI(), value));
        }
    }

    static CallToolResult applyCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, OWLEntity created, Tools.Json result) {
        Set<OWLOntology> closure = ont.getImportsClosure();
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom
                    && !(changes instanceof CurationTools.CurationChanges cc && cc.isCreationMetadata(ch))) {
                minted.addAll(PreviewTools.newEntities(closure, ((AddAxiom) ch).getAxiom()));
            }
        }
        minted.remove(created);
        if (strict && !minted.isEmpty()) {
            return Tools.error("Refusing to apply (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted) + " are not declared anywhere in the "
                    + "imports closure and would be created as new, empty entities — likely a typo. Fix "
                    + "the reference, create it first, or set strict=false.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ont, minted, changes);
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
        mm.applyChanges(changes);
        String changeSetDigest = GroundingSignalStore.computeChangeSetDigest(
                changes.stream().map(Object::toString).toList());
        CurationGroundingSignals.recordCurationMintSignal(mm, created, changes, changeSetDigest);
        result.put("created", Tools.entityJson(mm, created));
        if (!minted.isEmpty()) {
            result.put("new_entities", Tools.entityList(mm, minted, Integer.MAX_VALUE));
        }
        return result.put("applied", changes.size())
                .put("change_set_digest", changeSetDigest)
                .result();
    }

    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp) {
        Map<String, Object> merged = new LinkedHashMap<>(spec);
        if (defaultNamespace != null && Tools.optString(merged, "namespace") == null
                && Tools.optString(merged, "iri") == null) {
            merged.put("namespace", defaultNamespace);
        }
        if (defaultDefProp != null && Tools.optString(merged, "definition_property") == null) {
            merged.put("definition_property", defaultDefProp);
        }
        return merged;
    }

    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp, String defaultPropertyType) {
        Map<String, Object> merged = withDefaults(spec, defaultNamespace, defaultDefProp);
        if (defaultPropertyType != null && Tools.optString(merged, "property_type") == null) {
            merged.put("property_type", defaultPropertyType);
        }
        return merged;
    }

    private static String termLabel(Map<String, Object> spec) {
        String name = Tools.optString(spec, "name");
        return name == null ? "" : " ('" + name + "')";
    }

    @SuppressWarnings("unchecked")
    static CallToolResult asResult(Object batchOutcome) {
        return batchOutcome instanceof CallToolResult
                ? (CallToolResult) batchOutcome
                : Tools.ok((Map<String, Object>) batchOutcome);
    }

    static Object createTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        BuiltBatch batch = buildTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                makeSiblingsDisjoint, false);
        Object result = applyBatchCurationData(
                mm, mm.getActiveOntology(), new ArrayList<>(batch.changes), strict,
                batch.createdSet, batch.created, batch.creationMetadata);
        if (makeSiblingsDisjoint && result instanceof Map<?, ?>) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) result;
            map.put("disjoint_groups_added", batch.disjointGroupsAdded);
        }
        return result;
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint, boolean preview) {
        return planBatchCuration(mm,
                buildTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                        makeSiblingsDisjoint, preview),
                strict, "terms");
    }

    private static BuiltBatch buildTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint, boolean preview) {
        int factoryMinted = countFactoryMintedSpecs(termSpecs, defaultNamespace);
        boolean useFactoryPreview = preview && factoryMinted <= 1;
        return EntityWriteService.withAutoIdPreviewGuard(mm, preview && factoryMinted > 0,
                () -> buildTermsBatchInternal(mm, termSpecs, strict, defaultNamespace,
                        defaultDefProp, makeSiblingsDisjoint, useFactoryPreview));
    }

    private static BuiltBatch buildTermsBatchInternal(OWLModelManager mm,
            List<Map<String, Object>> termSpecs, boolean strict, String defaultNamespace,
            String defaultDefProp, boolean makeSiblingsDisjoint, boolean useFactoryPreview) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        List<OWLClass> created = new ArrayList<>();
        Set<OWLEntity> createdSet = new LinkedHashSet<>();
        Map<String, Set<OWLClass>> siblingGroups = new LinkedHashMap<>();
        Map<OWLClass, Set<OWLClass>> batchSupers = new LinkedHashMap<>();
        for (int i = 0; i < termSpecs.size(); i++) {
            Map<String, Object> spec =
                    withDefaults(termSpecs.get(i), defaultNamespace, defaultDefProp);
            try {
                OWLClass cls = (OWLClass) WriteTools.createEntity(
                        mm, "class", spec, changes, useFactoryPreview);
                List<OWLClassExpression> parents = classExprs(mm, spec, "parents", "parent", strict);
                List<OWLClassExpression> equivalents =
                        classExprs(mm, spec, "equivalent_to", null, strict);
                OWLAnnotationProperty defProp = definitionProperty(mm, spec, strict);
                if (!createdSet.add(cls)) {
                    throw new ToolArgException("duplicates an earlier term in this batch "
                            + "(IRI <" + cls.getIRI() + ">) — each term must mint a "
                            + "distinct IRI.");
                }
                changes.addAll(termAxioms(df, ont, cls, parents, equivalents, defProp,
                        Tools.optString(spec, "definition"),
                        Tools.optString(spec, "definition_lang"),
                        Tools.annotationSet(mm, spec, "annotations", strict)));
                if (makeSiblingsDisjoint) {
                    Set<OWLClass> supers = new LinkedHashSet<>();
                    for (OWLClassExpression parent : parents) {
                        collectNamedGenus(parent, supers);
                    }
                    for (OWLClassExpression equivalent : equivalents) {
                        collectNamedGenus(equivalent, supers);
                    }
                    batchSupers.put(cls, supers);
                    boolean hadNamedParent = false;
                    for (OWLClassExpression parent : parents) {
                        if (!parent.isAnonymous()) {
                            hadNamedParent = true;
                            siblingGroups.computeIfAbsent(
                                    parent.asOWLClass().getIRI().toString(),
                                    k -> new LinkedHashSet<>()).add(cls);
                        }
                    }
                    if (!hadNamedParent) {
                        siblingGroups.computeIfAbsent(
                                "__root__", k -> new LinkedHashSet<>()).add(cls);
                    }
                }
                created.add(cls);
            } catch (ToolArgException e) {
                if ("ambiguous_entity".equals(e.code())) {
                    throw new ToolArgException(e.code(),
                            "terms[" + i + "]" + termLabel(spec) + ": " + e.getMessage()
                                    + " Nothing was applied.",
                            e.details(), false);
                }
                throw new ToolArgException("terms[" + i + "]" + termLabel(spec) + ": "
                        + e.getMessage() + " Nothing was applied.");
            }
        }
        int disjointGroupsAdded = 0;
        if (makeSiblingsDisjoint) {
            for (Set<OWLClass> rawGroup : siblingGroups.values()) {
                Set<OWLClass> group = unrelatedMembers(rawGroup, batchSupers);
                if (group.size() >= 2) {
                    OWLAxiom disjoint = df.getOWLDisjointClassesAxiom(group);
                    if (!ont.containsAxiom(disjoint)) {
                        changes.add(new AddAxiom(ont, disjoint));
                        disjointGroupsAdded++;
                    }
                }
            }
        }
        return new BuiltBatch(changes, createdSet, created, changes.resolution(),
                disjointGroupsAdded, changes.creationMetadata());
    }

    private static void collectNamedGenus(OWLClassExpression expr, Set<OWLClass> out) {
        if (!expr.isAnonymous()) {
            out.add(expr.asOWLClass());
        } else if (expr instanceof OWLObjectIntersectionOf intersection) {
            for (OWLClassExpression operand : intersection.getOperands()) {
                collectNamedGenus(operand, out);
            }
        }
    }

    private static Set<OWLClass> unrelatedMembers(
            Set<OWLClass> group, Map<OWLClass, Set<OWLClass>> supers) {
        Set<OWLClass> kept = new LinkedHashSet<>();
        for (OWLClass candidate : group) {
            boolean related = false;
            for (OWLClass other : kept) {
                if (reaches(candidate, other, supers) || reaches(other, candidate, supers)) {
                    related = true;
                    break;
                }
            }
            if (!related) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    private static boolean reaches(
            OWLClass from, OWLClass to, Map<OWLClass, Set<OWLClass>> supers) {
        Set<OWLClass> seen = new LinkedHashSet<>();
        ArrayDeque<OWLClass> queue = new ArrayDeque<>(supers.getOrDefault(from, Set.of()));
        while (!queue.isEmpty()) {
            OWLClass next = queue.poll();
            if (next.equals(to)) {
                return true;
            }
            if (seen.add(next)) {
                queue.addAll(supers.getOrDefault(next, Set.of()));
            }
        }
        return false;
    }

    private static int countFactoryMintedSpecs(List<Map<String, Object>> specs, String defaultNamespace) {
        if (defaultNamespace != null) {
            return 0;
        }
        int count = 0;
        for (Map<String, Object> spec : specs) {
            if (Tools.optString(spec, "iri") == null && Tools.optString(spec, "namespace") == null) {
                count++;
            }
        }
        return count;
    }

    static Object createPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        BuiltBatch batch = buildPropertiesBatch(mm, specs, strict, defNs, defDef, defType, false);
        return applyBatchCurationData(mm, mm.getActiveOntology(), new ArrayList<>(batch.changes), strict,
                batch.createdSet, batch.created, batch.creationMetadata);
    }

    static ChangePlanner.Plan planProperties(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType, boolean preview) {
        return planBatchCuration(mm,
                buildPropertiesBatch(mm, specs, strict, defNs, defDef, defType, preview), strict,
                "properties");
    }

    private static BuiltBatch buildPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType, boolean preview) {
        int factoryMinted = countFactoryMintedSpecs(specs, defNs);
        boolean useFactoryPreview = preview && factoryMinted <= 1;
        return EntityWriteService.withAutoIdPreviewGuard(mm, preview && factoryMinted > 0,
                () -> buildPropertiesBatchInternal(mm, specs, strict, defNs, defDef, defType,
                        useFactoryPreview));
    }

    private static BuiltBatch buildPropertiesBatchInternal(OWLModelManager mm,
            List<Map<String, Object>> specs, boolean strict, String defNs, String defDef,
            String defType, boolean useFactoryPreview) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationTools.CurationChanges changes = new CurationTools.CurationChanges();
        List<OWLEntity> created = new ArrayList<>();
        Set<OWLEntity> createdSet = new LinkedHashSet<>();
        Set<IRI> createdIris = new LinkedHashSet<>();
        for (int i = 0; i < specs.size(); i++) {
            Map<String, Object> spec = withDefaults(specs.get(i), defNs, defDef, defType);
            try {
                String type = propertyType(spec);
                OWLEntity prop = WriteTools.createEntity(
                        mm, type + "_property", spec, changes, useFactoryPreview);
                if (!createdIris.add(prop.getIRI()) || !createdSet.add(prop)) {
                    throw new ToolArgException("duplicates an earlier property in this "
                            + "batch (IRI <" + prop.getIRI() + ">) — each must mint a "
                            + "distinct IRI.");
                }
                changes.addAll("data".equals(type)
                        ? dataPropertyAxioms(mm, df, ont, (OWLDataProperty) prop, spec, strict)
                        : objectPropertyAxioms(mm, df, ont, (OWLObjectProperty) prop, spec, strict));
                created.add(prop);
            } catch (ToolArgException e) {
                if ("ambiguous_entity".equals(e.code())) {
                    throw new ToolArgException(e.code(),
                            "properties[" + i + "]" + termLabel(spec) + ": " + e.getMessage()
                                    + " Nothing was applied.",
                            e.details(), false);
                }
                throw new ToolArgException("properties[" + i + "]" + termLabel(spec) + ": "
                        + e.getMessage() + " Nothing was applied.");
            }
        }
        return new BuiltBatch(changes, createdSet, created, changes.resolution(),
                0, changes.creationMetadata());
    }

    private static ChangePlanner.Plan planBatchCuration(OWLModelManager mm, BuiltBatch batch,
            boolean strict, String kind) {
        OWLOntology ontology = mm.getActiveOntology();
        List<OWLOntologyChange> changes = new ArrayList<>(batch.changes);
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange change : changes) {
            if (change instanceof AddAxiom && !batch.creationMetadata.contains(change)) {
                minted.addAll(PreviewTools.newEntities(ontology.getImportsClosure(),
                        ((AddAxiom) change).getAxiom()));
            }
        }
        minted.removeAll(batch.createdSet);
        if (strict && !minted.isEmpty()) {
            throw new ToolArgException("Refusing to preview (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted)
                    + " would be minted as new empty entities.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ontology, minted, changes);
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ontology, changes);
        return ChangePlanner.prepared(mm, changes, batch.created, kind, batch.resolution);
    }

    private record BuiltBatch(List<OWLOntologyChange> changes, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created, List<String> resolution, int disjointGroupsAdded,
            Set<OWLOntologyChange> creationMetadata) {
    }

    static CallToolResult applyBatchCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created) {
        return asResult(applyBatchCurationData(mm, ont, changes, strict, createdSet, created, Set.of()));
    }

    static Object applyBatchCurationData(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created, Set<OWLOntologyChange> creationMetadata) {
        Set<OWLOntology> closure = ont.getImportsClosure();
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom
                    && (creationMetadata == null || !creationMetadata.contains(ch))
                    && !(changes instanceof CurationTools.CurationChanges cc && cc.isCreationMetadata(ch))) {
                minted.addAll(PreviewTools.newEntities(closure, ((AddAxiom) ch).getAxiom()));
            }
        }
        minted.removeAll(createdSet);
        if (strict && !minted.isEmpty()) {
            return Tools.error("Refusing to apply (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted) + " are not declared anywhere in the "
                    + "imports closure and would be created as new, empty entities — likely a typo. Fix "
                    + "the reference, create it first (or reference a same-batch term by its full IRI), or "
                    + "set strict=false. Nothing was applied.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ont, minted, changes);
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
        Set<OWLAxiom> initial = new LinkedHashSet<>(ont.getAxioms());
        Set<OWLAxiom> simulated = new LinkedHashSet<>(initial);
        List<OWLOntologyChange> effective = new ArrayList<>();
        int axiomChanges = 0;
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom) {
                axiomChanges++;
                simulated.add(ch.getAxiom());
            } else if (ch instanceof RemoveAxiom) {
                axiomChanges++;
                simulated.remove(ch.getAxiom());
            } else {
                effective.add(ch);
            }
        }
        Set<OWLAxiom> adds = new LinkedHashSet<>(simulated);
        adds.removeAll(initial);
        Set<OWLAxiom> removes = new LinkedHashSet<>(initial);
        removes.removeAll(simulated);
        for (OWLAxiom ax : removes) {
            effective.add(new RemoveAxiom(ont, ax));
        }
        for (OWLAxiom ax : adds) {
            effective.add(new AddAxiom(ont, ax));
        }
        int noOps = axiomChanges - adds.size() - removes.size();
        Set<OWLEntity> preexisting = new LinkedHashSet<>();
        for (OWLEntity c : created) {
            for (OWLOntology o : closure) {
                if (o.containsEntityInSignature(c)) {
                    preexisting.add(c);
                    break;
                }
            }
        }
        if (!effective.isEmpty()) {
            mm.applyChanges(effective);
        }
        String changeSetDigest = GroundingSignalStore.computeChangeSetDigest(
                effective.stream().map(Object::toString).toList());
        CurationGroundingSignals.recordBatchMintSignals(
                mm, created, preexisting, effective, changeSetDigest);
        List<Map<String, Object>> createdJson = new ArrayList<>();
        for (OWLEntity c : created) {
            Map<String, Object> row = Tools.entityJson(mm, c);
            if (preexisting.contains(c)) {
                row.put("already_existed", true);
            }
            createdJson.add(row);
        }
        Tools.Json result = Tools.json()
                .put("created", createdJson)
                .put("count", created.size())
                .put("applied", effective.size())
                .put("change_set_digest", changeSetDigest);
        if (noOps > 0) {
            result.put("no_ops", noOps);
        }
        if (!minted.isEmpty()) {
            result.put("new_entities", Tools.entityList(mm, minted, Integer.MAX_VALUE));
        }
        return result.map();
    }

    private static List<OWLClassExpression> classExprs(OWLModelManager mm, Map<String, Object> a,
            String key, String singularKey, boolean strict) {
        List<String> refs = new ArrayList<>(Tools.stringList(a, key));
        if (singularKey != null) {
            String single = Tools.optString(a, singularKey);
            if (single != null) {
                refs.add(single);
            }
        }
        List<OWLClassExpression> out = new ArrayList<>();
        for (String ref : refs) {
            out.add(Tools.resolveClassExpression(mm, ref, strict));
        }
        return out;
    }

    private static OWLAnnotationProperty definitionProperty(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        String ref = Tools.optString(a, "definition_property");
        return ref == null
                ? mm.getOWLDataFactory().getRDFSComment()
                : Tools.annotationProperty(mm, ref, strict);
    }

    static String propertyType(Map<String, Object> a) {
        String raw = Tools.optString(a, "property_type");
        if (raw == null) {
            return "object";
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.equals("object") || t.equals("data")) {
            return t;
        }
        throw new ToolArgException("property_type must be 'object' or 'data', not '" + raw + "'.");
    }

    static OWLAxiom objectCharacteristicAxiom(OWLDataFactory df, String name, OWLObjectProperty p) {
        return CurationTools.ObjectPropertyCharacteristic.parse(name).toAxiom(df, p);
    }

    static OWLAxiom dataCharacteristicAxiom(OWLDataFactory df, String name, OWLDataProperty p) {
        if ("functional".equals(name.trim().toLowerCase(Locale.ROOT))) {
            return df.getOWLFunctionalDataPropertyAxiom(p);
        }
        throw new ToolArgException("Unknown data property characteristic '" + name
                + "'. A data property can only be 'functional'.");
    }
}
