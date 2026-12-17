package io.github.hakjuoh.protege_mcp.tools;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLModelManagerImpl;
import org.protege.editor.owl.model.annotation.EntityCreationMetadataPreferences;
import org.protege.editor.owl.model.annotation.EntityCreationMetadataPreferencesManager;
import org.protege.editor.owl.model.annotation.EntityCreationMetadataProvider;
import org.protege.editor.owl.model.annotation.PreferencesBasedEntityCreationMetadataProviderFactory;
import org.protege.editor.owl.model.entity.CustomOWLEntityFactory;
import org.protege.editor.owl.model.entity.EntityCreationPreferences;
import org.protege.editor.owl.model.entity.OWLEntityCreationException;
import org.protege.editor.owl.model.entity.OWLEntityCreationSet;
import org.protege.editor.owl.model.user.OrcidPreferencesManager;
import org.protege.editor.owl.model.user.UserNamePreferencesManager;
import org.protege.editor.owl.model.user.UserPreferences;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Entity creation, declaration and label policy shared by write tools. */
final class EntityWriteService {

    private EntityWriteService() {}

    /**
     * Queue a Declaration for each minted entity, matching how {@link #createEntity} declares its
     * primary entity. Entities first introduced as an operand side effect — an annotation property
     * referenced by a definition/annotation, an individual named in a class assertion, a class
     * named in a subclass axiom — otherwise stay used-but-undeclared, which leaves the ontology
     * short of OWL 2 DL (undeclared annotation properties are a profile violation) and makes a
     * save/reload round-trip non-identical (the serializer re-adds the type triples as
     * declarations). Skips built-ins and any declaration already present, and appends to the SAME
     * change list so the declarations ride along in one undo unit.
     */
    static void declareMinted(
            OWLDataFactory df,
            OWLOntology ont,
            Set<OWLEntity> minted,
            List<OWLOntologyChange> out) {
        if (minted == null) {
            return;
        }
        for (OWLEntity e : minted) {
            if (e.isBuiltIn()) {
                continue;
            }
            OWLAxiom decl = df.getOWLDeclarationAxiom(e);
            if (!ont.containsAxiom(decl)) {
                out.add(new AddAxiom(ont, decl));
            }
        }
    }

    /** A human label for the write summary: 'name', else the 'iri' local part, else "entity". */
    static String summaryName(Map<String, Object> a) {
        String name = Tools.optString(a, "name");
        if (name != null) {
            return name;
        }
        String iri = Tools.optString(a, "iri");
        return iri != null ? localName(iri) : "entity";
    }

    /**
     * OWL 2 DL requires a Declaration for every non-built-in annotation property used in an
     * annotation. The create_* and annotation write paths inject annotation properties (a
     * definition property such as skos:definition, dcterms:*, a project av:* property) that are
     * commonly used-but-never-declared across the imports closure — e.g. an imported ontology uses
     * skos:definition without declaring it — so {@link PreviewTools#newEntities} / {@link
     * #declareMinted} (which treat an entity already present in the closure signature as "known")
     * never declare them and the active ontology silently leaves OWL 2 DL. Declare, in the active
     * ontology, each annotation property referenced by the AddAxioms in {@code changes} that is not
     * OWL-built-in and that NO ontology in the imports closure declares. Keyed on isDeclared (not
     * containsEntityInSignature), so a used-but-undeclared upstream annotation property is still
     * declared locally. Appends to the SAME change list (one undo unit).
     */
    static void declareUsedAnnotationProperties(
            OWLDataFactory df, OWLOntology ont, List<OWLOntologyChange> changes) {
        Set<OWLAnnotationProperty> used = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom) {
                used.addAll(((AddAxiom) ch).getAxiom().getAnnotationPropertiesInSignature());
            }
        }
        declareAnnotationProperties(df, ont, used, changes);
    }

    /**
     * Declare, in {@code ont}, each annotation property in {@code used} that is not OWL-built-in
     * and is not declared anywhere in the imports closure (appending to {@code changes}). Shared by
     * the axiom-path {@link #declareUsedAnnotationProperties} and the ontology-annotation write
     * path (whose property is not carried by any axiom).
     */
    static void declareAnnotationProperties(
            OWLDataFactory df,
            OWLOntology ont,
            Set<OWLAnnotationProperty> used,
            List<OWLOntologyChange> changes) {
        if (used.isEmpty()) {
            return;
        }
        Set<OWLOntology> closure = ont.getImportsClosure();
        for (OWLAnnotationProperty ap : used) {
            if (ap.isBuiltIn() || isDeclaredInClosure(closure, ap)) {
                continue;
            }
            OWLAxiom decl = df.getOWLDeclarationAxiom(ap);
            if (!ont.containsAxiom(decl) && !isAlreadyAdded(changes, decl)) {
                changes.add(new AddAxiom(ont, decl));
            }
        }
    }

    private static boolean isDeclaredInClosure(Set<OWLOntology> closure, OWLEntity e) {
        for (OWLOntology o : closure) {
            if (o.isDeclared(e)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAlreadyAdded(List<OWLOntologyChange> changes, OWLAxiom decl) {
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom && ((AddAxiom) ch).getAxiom().equals(decl)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Convenience over {@link #declareMinted}: compute the entities the AddAxioms in {@code
     * changes} introduce into the closure (minus {@code exclude}, typically an entity already
     * declared by its own create step) and queue their declarations into the SAME {@code changes}
     * list. Used by the direct-apply curation macros (deprecate_entity, move_class) that don't go
     * through applyCuration.
     */
    static void declareMintedFromChanges(
            OWLModelManager mm,
            OWLOntology ont,
            List<OWLOntologyChange> changes,
            OWLEntity exclude) {
        Set<OWLOntology> closure = ont.getImportsClosure();
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom) {
                minted.addAll(PreviewTools.newEntities(closure, ((AddAxiom) ch).getAxiom()));
            }
        }
        if (exclude != null) {
            minted.remove(exclude);
        }
        declareMinted(mm.getOWLDataFactory(), ont, minted, changes);
        declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
    }

    /**
     * Create an entity of {@code type} from the create_* arguments {@code a} (name, iri, namespace,
     * label, label_lang, no_label). With an explicit {@code iri} (or {@code namespace} + name) the
     * entity is declared at that exact IRI and enriched with Protégé's configured entity-creation
     * metadata; otherwise Protégé's entity factory mints the IRI from {@code name}. Unless
     * {@code no_label}, an rdfs:label ('label' or 'name', tagged with {@code label_lang}) is added.
     * Accumulates the resulting changes into {@code changes}.
     */
    static OWLEntity createEntity(
            OWLModelManager mm,
            String type,
            Map<String, Object> a,
            List<OWLOntologyChange> changes) {
        return createEntity(mm, type, a, changes, false, null);
    }

    /**
     * Preview-aware variant of {@link #createEntity(OWLModelManager, String, Map, List)}. When
     * {@code preview} is true and the entity is minted via Protégé's {@code OWLEntityFactory},
     * delegates to {@code OWLEntityFactory.preview(...)} so revertable AutoID generators do not
     * advance during dry-run previews.
     */
    static OWLEntity createEntity(
            OWLModelManager mm,
            String type,
            Map<String, Object> a,
            List<OWLOntologyChange> changes,
            boolean preview) {
        return createEntity(mm, type, a, changes, preview, null);
    }

    static OWLEntity createEntity(
            OWLModelManager mm,
            String type,
            Map<String, Object> a,
            List<OWLOntologyChange> changes,
            boolean preview,
            EntityCreationMetadataProvider metadataProviderOverride) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        String t = type.toLowerCase();
        String iri = Tools.optString(a, "iri");
        if (iri != null) {
            // A registered-prefix CURIE is expanded and a relative/unregistered-prefix value refused, so the
            // created entity is the one later "ex:Dog" references resolve to (not a literal <ex:Dog>).
            iri = EntityResolver.requireAbsoluteIri(mm, iri, "iri").toString();
        }
        String namespace = EntityResolver.expandNamespace(mm, Tools.optString(a, "namespace"));
        String name = Tools.optString(a, "name");
        if (name == null) {
            // 'name' is optional when a full 'iri' pins the entity: derive its local part as the
            // default label so create_* need not repeat the fragment. A 'namespace' still needs a
            // 'name' (it supplies only the local part), and with neither we cannot mint an IRI.
            if (iri != null) {
                name = localName(iri);
            } else {
                throw new ToolArgException(
                        "Provide 'name' (the IRI local part and default label), "
                                + "or a full 'iri'.");
            }
        }
        if (iri == null && namespace != null) {
            iri = joinNamespace(namespace, name);
        }
        boolean noLabel = Tools.optBool(a, "no_label", false);
        String labelText = Tools.optString(a, "label");
        String labelLang = Tools.optString(a, "label_lang");
        if (iri != null) {
            IRI explicit = IRI.create(iri);
            OWLEntity e = entityAtIri(df, t, explicit);
            // The explicit-IRI path bypasses Protégé's entity factory, which refuses an IRI already in use.
            // Re-creating the same entity stays an idempotent no-op (same declaration/label), but must not
            // stack a second label or a fresh creator/date stamp on an existing or imported term, and a
            // different entity type would create illegal object/data property punning.
            boolean exists = false;
            boolean hasLabel = false;
            for (OWLOntology o : ont.getImportsClosure()) {
                for (OWLEntity known : o.getEntitiesInSignature(explicit)) {
                    if (known.equals(e)) {
                        exists = true;
                    } else if (!isLegalPun(known, e)) {
                        throw new ToolArgException("Could not create " + t + ": <" + iri
                                + "> already exists as a " + known.getEntityType().getName()
                                + ", and a " + t + " at the same IRI would be illegal punning.");
                    }
                }
                if (!o.getAnnotationAssertionAxioms(explicit).stream()
                        .noneMatch(ax -> ax.getProperty().isLabel())) {
                    hasLabel = true;
                }
            }
            changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(e)));
            if (!noLabel) {
                OWLAnnotationAssertionAxiom labelAxiom = df.getOWLAnnotationAssertionAxiom(
                        df.getRDFSLabel(),
                        e.getIRI(),
                        label(df, labelText != null ? labelText : name, labelLang));
                boolean alreadyThere = false;
                for (OWLOntology o : ont.getImportsClosure()) {
                    alreadyThere |= o.containsAxiom(labelAxiom);
                }
                if (!(exists && hasLabel) || alreadyThere) {
                    changes.add(new AddAxiom(ont, labelAxiom));
                }
            }
            if (!exists) {
                appendCreationMetadata(mm, ont, df, e, metadataProviderOverride, changes);
            }
            return e;
        }
        try {
            OWLEntityCreationSet<? extends OWLEntity> set = createViaFactory(mm, t, name, preview);
            OWLEntity e = set.getOWLEntity();
            boolean customLabel = labelText != null || labelLang != null;
            for (OWLOntologyChange change : set.getOntologyChanges()) {
                if ((noLabel || customLabel) && isLabelChangeFor(change, e)) {
                    continue;
                }
                if (isCreationMetadataFor(change, e)) {
                    addCreationMetadata(changes, List.of(change));
                    continue;
                }
                changes.add(change);
            }
            if (!noLabel && customLabel) {
                changes.add(
                        new AddAxiom(
                                ont,
                                df.getOWLAnnotationAssertionAxiom(
                                        df.getRDFSLabel(),
                                        e.getIRI(),
                                        label(
                                                df,
                                                labelText != null ? labelText : name,
                                                labelLang))));
            }
            return e;
        } catch (OWLEntityCreationException e) {
            throw new ToolArgException("Could not create " + t + ": " + e.getMessage());
        }
    }

    /** Whether {@code existing} and {@code requested} may share one IRI under OWL 2 DL (class/individual only). */
    private static boolean isLegalPun(OWLEntity existing, OWLEntity requested) {
        boolean classIndividual =
                (existing.isOWLClass() && requested.isOWLNamedIndividual())
                        || (existing.isOWLNamedIndividual() && requested.isOWLClass());
        return classIndividual;
    }

    /**
     * Append Protégé's configured entity-creation metadata (e.g. creator, creation date, ORCID) for
     * entities created at an explicit IRI/namespace where {@code OWLEntityFactory} is bypassed.
     * Restricted to live {@link OWLModelManagerImpl} instances unless an explicit provider is
     * supplied (so headless unit tests never read developer-local Protégé preferences).
     */
    private static void appendCreationMetadata(
            OWLModelManager mm,
            OWLOntology ont,
            OWLDataFactory df,
            OWLEntity entity,
            EntityCreationMetadataProvider override,
            List<OWLOntologyChange> changes) {
        EntityCreationMetadataProvider provider = override;
        if (provider == null) {
            if (!(mm instanceof OWLModelManagerImpl)) {
                return;
            }
            try {
                PreferencesBasedEntityCreationMetadataProviderFactory factory =
                        new PreferencesBasedEntityCreationMetadataProviderFactory(
                                mm,
                                new UserNamePreferencesManager(UserPreferences.get()),
                                new OrcidPreferencesManager(UserPreferences.get()),
                                new EntityCreationMetadataPreferencesManager(
                                        EntityCreationMetadataPreferences.get()));
                provider = factory.getProvider();
            } catch (RuntimeException ignored) {
                return;
            }
        }
        if (provider == null) {
            return;
        }
        try {
            List<OWLOntologyChange> metadataChanges =
                    provider.getEntityCreationMetadataChanges(entity, ont, df);
            if (metadataChanges != null && !metadataChanges.isEmpty()) {
                addCreationMetadata(changes, metadataChanges);
            }
        } catch (RuntimeException ignored) {
            // Do not fail entity creation if metadata preferences are misconfigured.
        }
    }

    /**
     * Add creation metadata without letting its time-dependent values (creation date) into a curation
     * batch's rebase resolution signature, which would make every later rebase a spurious conflict.
     */
    private static void addCreationMetadata(
            List<OWLOntologyChange> changes, List<OWLOntologyChange> metadata) {
        if (changes instanceof CurationTools.CurationChanges recording) {
            recording.addUnrecorded(metadata);
        } else {
            changes.addAll(metadata);
        }
    }

    /** True for an annotation assertion other than a label on {@code e}: Protégé's creation metadata. */
    private static boolean isCreationMetadataFor(OWLOntologyChange change, OWLEntity e) {
        if (!(change instanceof AddAxiom add)
                || !(add.getAxiom() instanceof OWLAnnotationAssertionAxiom ann)) {
            return false;
        }
        return !ann.getProperty().isLabel() && ann.getSubject().equals(e.getIRI());
    }

    /** True for Protégé entity-factory auto-label changes for the entity being created. */
    static boolean isLabelChangeFor(OWLOntologyChange change, OWLEntity e) {
        if (!(change instanceof AddAxiom)) {
            return false;
        }
        OWLAxiom ax = ((AddAxiom) change).getAxiom();
        if (!(ax instanceof OWLAnnotationAssertionAxiom)) {
            return false;
        }
        OWLAnnotationAssertionAxiom ann = (OWLAnnotationAssertionAxiom) ax;
        return ann.getProperty().isLabel() && ann.getSubject().equals(e.getIRI());
    }

    static OWLLiteral label(OWLDataFactory df, String text, String lang) {
        return lang != null ? df.getOWLLiteral(text, lang) : df.getOWLLiteral(text);
    }

    /**
     * Join a namespace and a local name (insert '/' unless the namespace already ends in /, # or
     * :).
     */
    static String joinNamespace(String namespace, String name) {
        String local = name.trim().replace(" ", "");
        if (namespace.isEmpty()) {
            return local;
        }
        char last = namespace.charAt(namespace.length() - 1);
        return (last == '/' || last == '#' || last == ':')
                ? namespace + local
                : namespace + "/" + local;
    }

    /**
     * The local part of an IRI, for use as a default name/label: the fragment after '#', else the
     * segment after the last '/', else (for an opaque IRI such as {@code urn:example:Dog}) the part
     * after the last ':'. A trailing separator is dropped first so a namespace IRI ({@code
     * http://ex/vocab#}) still yields its last segment rather than the whole IRI; falls back to the
     * full IRI only when nothing else remains.
     */
    static String localName(String iri) {
        String s = iri;
        while (s.endsWith("#") || s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        int cut = Math.max(s.lastIndexOf('#'), s.lastIndexOf('/'));
        if (cut < 0) {
            cut = s.lastIndexOf(':');
        }
        String local = (cut >= 0 && cut < s.length() - 1) ? s.substring(cut + 1) : s;
        return local.isEmpty() ? iri : local;
    }

    static OWLEntity entityAtIri(OWLDataFactory df, String type, IRI iri) {
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsed =
                io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType.parseStrict(type);
        if (parsed == null) {
            throw new ToolArgException("Unknown entity_type '" + type + "'.");
        }
        return switch (parsed) {
            case CLASS -> df.getOWLClass(iri);
            case OBJECT_PROPERTY -> df.getOWLObjectProperty(iri);
            case DATA_PROPERTY -> df.getOWLDataProperty(iri);
            case ANNOTATION_PROPERTY -> df.getOWLAnnotationProperty(iri);
            case INDIVIDUAL -> df.getOWLNamedIndividual(iri);
            case DATATYPE -> df.getOWLDatatype(iri);
        };
    }

    /**
     * Run {@code action} without letting a dry-run preview persist an advanced AutoID start counter.
     * Protégé's {@code IterativeAutoIDGenerator} persists {@code autoIDStart} inside {@code getRawID}
     * whenever {@code saveAutoIDStart} is enabled and does not undo that preference write on
     * {@code revert()}; restoring it here also causes the generator to reset its in-memory counter
     * on the next allocation.
     */
    static <T> T withAutoIdPreviewGuard(OWLModelManager mm, boolean preview, Supplier<T> action) {
        if (!preview || !(mm.getOWLEntityFactory() instanceof CustomOWLEntityFactory)) {
            return action.get();
        }
        boolean saveStart = EntityCreationPreferences.getSaveAutoIDStart();
        int savedStart = saveStart ? EntityCreationPreferences.getAutoIDStart() : 0;
        try {
            return action.get();
        } finally {
            if (saveStart) {
                EntityCreationPreferences.setAutoIDStart(savedStart);
            }
        }
    }

    private static OWLEntityCreationSet<? extends OWLEntity> createViaFactory(
            OWLModelManager mm, String type, String name, boolean preview)
            throws OWLEntityCreationException {
        org.protege.editor.owl.model.entity.OWLEntityFactory f = mm.getOWLEntityFactory();
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsed =
                io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType.parseStrict(type);
        if (parsed == null) {
            throw new ToolArgException(
                    "Unknown entity_type '"
                            + type
                            + "'. Use class, object_property, data_property,"
                            + " annotation_property, individual or datatype.");
        }
        if (preview) {
            boolean restoreAutoIdStart =
                    f instanceof CustomOWLEntityFactory
                            && EntityCreationPreferences.getSaveAutoIDStart();
            int savedStart = restoreAutoIdStart ? EntityCreationPreferences.getAutoIDStart() : 0;
            try {
                return switch (parsed) {
                    case CLASS -> f.preview(OWLClass.class, name, null);
                    case OBJECT_PROPERTY -> f.preview(OWLObjectProperty.class, name, null);
                    case DATA_PROPERTY -> f.preview(OWLDataProperty.class, name, null);
                    case ANNOTATION_PROPERTY -> f.preview(OWLAnnotationProperty.class, name, null);
                    case INDIVIDUAL -> f.preview(OWLNamedIndividual.class, name, null);
                    case DATATYPE -> f.preview(OWLDatatype.class, name, null);
                };
            } catch (UnsupportedOperationException fallback) {
                // Test fakes that only stub createOWL* fall back to the direct factory call.
            } finally {
                if (restoreAutoIdStart) {
                    EntityCreationPreferences.setAutoIDStart(savedStart);
                }
            }
        }
        return switch (parsed) {
            case CLASS -> f.createOWLClass(name, null);
            case OBJECT_PROPERTY -> f.createOWLObjectProperty(name, null);
            case DATA_PROPERTY -> f.createOWLDataProperty(name, null);
            case ANNOTATION_PROPERTY -> f.createOWLAnnotationProperty(name, null);
            case INDIVIDUAL -> f.createOWLIndividual(name, null);
            case DATATYPE -> f.createOWLDatatype(name, null);
        };
    }
}
