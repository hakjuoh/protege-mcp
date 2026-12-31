package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.AxiomRefactorOperation;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.ConvertIrisConfig;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.IdGenerator;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.MatchTarget;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferAction;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferFilter;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.WordSeparator;

class OntologyRefactorServiceTest {

    private static final String NS = "http://example.org/ont#";

    @Test
    void searchReplaceAndMultiModuleRenameWorkDeterministically() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology base = om.createOntology(IRI.create("http://example.org/base"));
        OWLOntology ext = om.createOntology(IRI.create("http://example.org/ext"));

        OWLClass dog = df.getOWLClass(IRI.create(NS + "OldDog"));
        OWLClass cat = df.getOWLClass(IRI.create(NS + "OldCat"));
        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        om.addAxiom(base, df.getOWLDeclarationAxiom(dog));
        om.addAxiom(base, df.getOWLSubClassOfAxiom(dog, animal));
        om.addAxiom(ext, df.getOWLDeclarationAxiom(cat));
        om.addAxiom(ext, df.getOWLSubClassOfAxiom(cat, dog));

        var single = OntologyRefactorService.planRenameEntity(
                om, Set.of(base, ext), Set.of(base, ext),
                dog.getIRI(), IRI.create(NS + "Canine"));
        assertFalse(single.collision());
        assertEquals(2, single.affectedOntologies().size());
        om.applyChanges(single.changes());
        assertTrue(ext.containsClassInSignature(IRI.create(NS + "Canine")));
        assertFalse(ext.containsClassInSignature(dog.getIRI()));

        var batch = OntologyRefactorService.planSearchReplaceRename(
                om, Set.of(base, ext), Set.of(base, ext),
                "^Old(.*)$", "New$1", true, MatchTarget.LOCAL_NAME,
                Set.of(EntityType.CLASS), null);
        assertEquals(1, batch.mappings().size());
        assertEquals(NS + "NewCat", batch.mappings().get(0).newIri());
        om.applyChanges(batch.changes());
        assertTrue(ext.containsClassInSignature(IRI.create(NS + "NewCat")));

        assertThrows(IllegalArgumentException.class, () ->
                OntologyRefactorService.planSearchReplaceRename(
                        om, Set.of(base), Set.of(base), "[invalid", "x", true,
                        MatchTarget.IRI, Set.of(), null));
    }

    @Test
    void searchReplaceReportsAMergeWithAnUnchangedExistingEntity() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/collide"));
        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass person2 = df.getOWLClass(IRI.create(NS + "Person2"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(person2));

        // Person (unchanged by the find/replace) is itself a candidate; Person2 -> Person merges into it.
        var batch = OntologyRefactorService.planSearchReplaceRename(
                om, Set.of(ont), Set.of(ont), "Person2", "Person", false, MatchTarget.IRI,
                Set.of(), null);

        assertEquals(1, batch.mappings().size());
        assertEquals(1, batch.collisions().size(), batch.collisions()::toString);
        assertTrue(batch.collisions().get(0).contains(NS + "Person"), batch.collisions().get(0));
    }

    @Test
    void convertIrisToLabelsGeneratesOpaqueIdsAndPreservesPunsAndAlreadyOpaque() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ont"));

        OWLClass camel = df.getOWLClass(IRI.create(NS + "MeasuredValueExpression"));
        OWLNamedIndividual camelPun = df.getOWLNamedIndividual(camel.getIRI());
        OWLClass opaque = df.getOWLClass(IRI.create(NS + "ONT_0000042"));
        OWLClass existingCollision = df.getOWLClass(IRI.create("http://example.org/id/ONT_0000001"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(camel));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(camelPun));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(opaque));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(existingCollision));

        var cfg = new ConvertIrisConfig(
                "http://example.org/id/",
                "ONT_",
                IdGenerator.SEQUENTIAL,
                1,
                7,
                df.getRDFSLabel(),
                "en",
                WordSeparator.SPACE,
                false,
                false,
                Set.of(),
                NS);
        var res = OntologyRefactorService.planConvertIrisToLabels(
                om, df, Set.of(ont), Set.of(ont), cfg);
        assertEquals(1, res.mappings().size());
        assertEquals(1, res.skippedCount()); // ONT_0000042 skipped
        assertEquals("http://example.org/id/ONT_0000002", res.mappings().get(0).newIri());
        assertEquals("Measured Value Expression", res.mappings().get(0).label());

        om.applyChanges(res.changes());
        IRI newIri = IRI.create("http://example.org/id/ONT_0000002");
        assertTrue(ont.containsClassInSignature(newIri));
        assertTrue(ont.containsIndividualInSignature(newIri));
        Set<OWLAnnotationAssertionAxiom> labels = ont.getAnnotationAssertionAxioms(newIri);
        assertEquals(1, labels.size());
        OWLLiteral lit = labels.iterator().next().getValue().asLiteral().orNull();
        assertEquals("Measured Value Expression", lit.getLiteral());
        assertEquals("en", lit.getLang());
    }

    @Test
    void uuidGeneratorIsDeterministicPerOldIriSoPlansAgree() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/uuid"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "AlphaClass"))));
        var cfg = new ConvertIrisConfig("http://example.org/id/", "", IdGenerator.UUID, 1, 7,
                df.getRDFSLabel(), "en", WordSeparator.SPACE, false, false, Set.of(), NS);

        var first = OntologyRefactorService.planConvertIrisToLabels(om, df, Set.of(ont), Set.of(ont), cfg);
        var second = OntologyRefactorService.planConvertIrisToLabels(om, df, Set.of(ont), Set.of(ont), cfg);

        assertEquals(1, first.mappings().size());
        assertEquals(first.mappings().get(0).newIri(), second.mappings().get(0).newIri(),
                "the previewed mapping and a later planning run mint the same opaque IRI");
        assertTrue(first.mappings().get(0).newIri().startsWith("http://example.org/id/"));
    }

    @Test
    void iriToLabelRenameSkipsReferencedButUndeclaredExternalTerms() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ext"));
        OWLClass mine = df.getOWLClass(IRI.create("http://example.org/ext#MyActivity"));
        OWLClass external = df.getOWLClass(IRI.create("http://www.w3.org/ns/prov#Activity"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(mine));
        om.addAxiom(ont, df.getOWLSubClassOfAxiom(mine, external));
        var cfg = new ConvertIrisConfig("http://example.org/id/", "EX_", IdGenerator.SEQUENTIAL, 1, 7,
                df.getRDFSLabel(), "en", WordSeparator.SPACE, false, false, Set.of(), null);

        var res = OntologyRefactorService.planConvertIrisToLabels(om, df, Set.of(ont), Set.of(ont), cfg);

        assertEquals(1, res.mappings().size(), "only the declared local term is renamed");
        assertEquals(mine.getIRI().toString(), res.mappings().get(0).oldIri());
        assertTrue(res.skippedCount() >= 1, "the external prov:Activity is skipped");
    }

    @Test
    void changeOntologyIdCascadesEntityIrisAndImports() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        IRI oldId = IRI.create("http://example.org/v1/core");
        IRI newId = IRI.create("http://example.org/v2/core");
        OWLOntology core = om.createOntology(oldId);
        OWLOntology app = om.createOntology(IRI.create("http://example.org/app"));
        om.applyChange(new org.semanticweb.owlapi.model.AddImport(
                app, df.getOWLImportsDeclaration(oldId)));
        OWLClass c = df.getOWLClass(IRI.create("http://example.org/v1/core#Widget"));
        om.addAxiom(core, df.getOWLDeclarationAxiom(c));

        var res = OntologyRefactorService.planChangeOntologyId(
                om, df, core, Set.of(core), Set.of(core, app),
                new OWLOntologyID(newId), true, true);
        assertEquals(1, res.entityRenameCount());
        assertEquals(1, res.updatedImportCount());
        om.applyChanges(res.changes());
        assertEquals(newId, core.getOntologyID().getOntologyIRI().orNull());
        assertTrue(core.containsClassInSignature(IRI.create("http://example.org/v2/core#Widget")));
        assertTrue(app.getImportsDeclarations().contains(df.getOWLImportsDeclaration(newId)));
        assertFalse(app.getImportsDeclarations().contains(df.getOWLImportsDeclaration(oldId)));
    }

    @Test
    void allSevenAxiomRefactoringsWorkAndPreserveSemantics() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/axioms"));

        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
        OWLNamedIndividual aPun = df.getOWLNamedIndividual(a.getIRI());
        OWLDataProperty dp = df.getOWLDataProperty(IRI.create(NS + "age"));
        OWLDataProperty dpUsed = df.getOWLDataProperty(IRI.create(NS + "code"));
        OWLObjectProperty op = df.getOWLObjectProperty(IRI.create(NS + "partOf"));

        OWLAnnotation note = df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral("keep-ann"));
        // 1. Pun assertions (one property unreferenced elsewhere, one used elsewhere)
        om.addAxiom(ont, df.getOWLDeclarationAxiom(a));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(aPun));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(dpUsed));
        om.addAxiom(ont, df.getOWLDataPropertyAssertionAxiom(dpUsed, aPun, df.getOWLLiteral("X1")));
        OWLNamedIndividual indOnly = df.getOWLNamedIndividual(IRI.create(NS + "Ind1"));
        om.addAxiom(ont, df.getOWLDataPropertyAssertionAxiom(dpUsed, indOnly, df.getOWLLiteral("X2")));

        // 2. Coerce data property range
        om.addAxiom(ont, df.getOWLDataPropertyRangeAxiom(dp, df.getOWLDatatype(OWL2Datatype.XSD_INTEGER.getIRI())));
        om.addAxiom(ont, df.getOWLDataPropertyAssertionAxiom(dp, indOnly, df.getOWLLiteral("42")));

        // 3. SubClass split & amalgamate with annotation
        OWLSubClassOfAxiom bigSub = df.getOWLSubClassOfAxiom(
                a, df.getOWLObjectIntersectionOf(b, c), Set.of(note));
        om.addAxiom(ont, bigSub);

        // 4. Disjoint split & amalgamate
        OWLDisjointClassesAxiom d3 = df.getOWLDisjointClassesAxiom(Set.of(a, b, c), Set.of(note));
        om.addAxiom(ont, d3);

        // 5. Qualified min 1 -> some
        OWLObjectMinCardinality min1 = df.getOWLObjectMinCardinality(1, op, b);
        om.addAxiom(ont, df.getOWLSubClassOfAxiom(d, min1));

        // Test Pun conversion
        var punRes = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.CONVERT_PUN_ASSERTIONS_TO_ANNOTATIONS,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertFalse(punRes.warnings().isEmpty()); // dpUsed still used on indOnly
        om.applyChanges(punRes.changes());
        assertTrue(ont.getDataPropertyAssertionAxioms(aPun).isEmpty());
        assertFalse(ont.getAnnotationAssertionAxioms(a.getIRI()).isEmpty());
        assertTrue(ont.isDeclared(df.getOWLAnnotationProperty(dpUsed.getIRI())));
        assertTrue(ont.containsDataPropertyInSignature(dpUsed.getIRI()));

        // Test Coerce
        var coerceRes = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.COERCE_DATA_PROPERTY_VALUES,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(1, coerceRes.axiomsAdded());
        om.applyChanges(coerceRes.changes());

        // Test Split SubClass
        var splitSub = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.SPLIT_SUBCLASS_AXIOMS,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(1, splitSub.axiomsRemoved());
        assertEquals(2, splitSub.axiomsAdded());
        om.applyChanges(splitSub.changes());
        for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(a)) {
            assertTrue(ax.getAnnotations().contains(note));
        }

        // Test Amalgamate SubClass
        var amalgSub = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.AMALGAMATE_SUBCLASS_AXIOMS,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(2, amalgSub.axiomsRemoved());
        assertEquals(1, amalgSub.axiomsAdded());
        om.applyChanges(amalgSub.changes());
        assertTrue(ont.containsAxiom(bigSub));

        // Test Split Disjoint
        var splitDisj = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.SPLIT_DISJOINT_CLASSES,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(1, splitDisj.axiomsRemoved());
        assertEquals(3, splitDisj.axiomsAdded());
        om.applyChanges(splitDisj.changes());

        // Test Amalgamate Disjoint
        var amalgDisj = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.AMALGAMATE_DISJOINT_CLASSES,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(3, amalgDisj.axiomsRemoved());
        assertEquals(1, amalgDisj.axiomsAdded());
        om.applyChanges(amalgDisj.changes());
        assertTrue(ont.containsAxiom(d3));

        // Test Min 1 -> Some
        var min1Res = OntologyRefactorService.planAxiomRefactoring(
                AxiomRefactorOperation.CONVERT_MIN1_TO_SOME,
                df, Set.of(ont), Set.of(ont), Set.of());
        assertEquals(1, min1Res.axiomsRemoved());
        assertEquals(1, min1Res.axiomsAdded());
        om.applyChanges(min1Res.changes());
        OWLSubClassOfAxiom expectedSome = df.getOWLSubClassOfAxiom(d, df.getOWLObjectSomeValuesFrom(op, b));
        assertTrue(ont.containsAxiom(expectedSome));
        assertFalse(ont.getAxioms(AxiomType.SUBCLASS_OF).stream()
                .anyMatch(ax -> ax.getSuperClass() instanceof OWLObjectMinCardinality));
    }

    @Test
    void transferAndMergeOntologiesSupportFiltersAndImportCleanup() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        IRI srcIri = IRI.create("http://example.org/src");
        IRI tgtIri = IRI.create("http://example.org/tgt");
        IRI extIri = IRI.create("http://example.org/ext");
        OWLOntology src = om.createOntology(srcIri);
        OWLOntology tgt = om.createOntology(tgtIri);
        om.applyChange(new org.semanticweb.owlapi.model.AddImport(
                tgt, df.getOWLImportsDeclaration(srcIri)));
        om.applyChange(new org.semanticweb.owlapi.model.AddImport(
                src, df.getOWLImportsDeclaration(extIri)));

        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        om.addAxiom(src, df.getOWLSubClassOfAxiom(a, b));
        om.addAxiom(src, df.getOWLDisjointClassesAxiom(a, c));
        om.addAxiom(src, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Class A")));

        // Transfer only SubClassOf defined for A
        var moveRes = OntologyRefactorService.planTransferAxioms(
                TransferAction.MOVE,
                List.of(src),
                tgt,
                new TransferFilter(
                        OntologyRefactorService.resolveAxiomTypes(List.of("SubClassOf")),
                        Set.of(),
                        Set.of(a.getIRI()),
                        null,
                        false));
        assertEquals(1, moveRes.matchedAxioms());
        assertEquals(1, moveRes.axiomsRemoved());
        assertEquals(1, moveRes.axiomsAdded());
        om.applyChanges(moveRes.changes());
        assertTrue(tgt.containsAxiom(df.getOWLSubClassOfAxiom(a, b)));
        assertFalse(src.containsAxiom(df.getOWLSubClassOfAxiom(a, b)));

        // Profile violation filter (OWL2_EL rejects ObjectUnionOf)
        om.addAxiom(src, df.getOWLSubClassOfAxiom(a, df.getOWLObjectUnionOf(b, c)));
        var elFilter = new TransferFilter(Set.of(), Set.of(), Set.of(), Profiles.OWL2_EL, false);
        var elCopy = OntologyRefactorService.planTransferAxioms(
                TransferAction.COPY, List.of(src), tgt, elFilter);
        assertTrue(elCopy.matchedAxioms() >= 1);

        // Merge src into tgt and remove merged import
        var mergeRes = OntologyRefactorService.planMergeOntologies(
                df, List.of(src), tgt, true, true, true);
        assertTrue(mergeRes.axiomsAdded() >= 2);
        assertEquals(1, mergeRes.importsAdded()); // extIri copied
        assertEquals(1, mergeRes.importsRemoved()); // srcIri removed from tgt
        om.applyChanges(mergeRes.changes());
        assertTrue(tgt.getImportsDeclarations().contains(df.getOWLImportsDeclaration(extIri)));
        assertFalse(tgt.getImportsDeclarations().contains(df.getOWLImportsDeclaration(srcIri)));
    }

    @Test
    void discoverReplacedByAndMigrateDeprecatedReferencesAcrossModules() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology base = om.createOntology(IRI.create("http://example.org/base"));
        OWLOntology app = om.createOntology(IRI.create("http://example.org/app"));
        om.applyChange(new AddImport(app, df.getOWLImportsDeclaration(IRI.create("http://example.org/base"))));

        OWLClass oldCls = df.getOWLClass(IRI.create(NS + "OldCls"));
        OWLClass newCls = df.getOWLClass(IRI.create(NS + "NewCls"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLObjectProperty rel = df.getOWLObjectProperty(IRI.create(NS + "rel"));
        OWLAnnotationProperty iaoReplacedBy =
                df.getOWLAnnotationProperty(IRI.create("http://purl.obolibrary.org/obo/IAO_0100001"));
        OWLAnnotationProperty dcReplacedBy =
                df.getOWLAnnotationProperty(IRI.create("http://purl.org/dc/terms/isReplacedBy"));

        om.addAxiom(base, df.getOWLDeclarationAxiom(oldCls));
        om.addAxiom(base, df.getOWLDeclarationAxiom(iaoReplacedBy));
        om.addAxiom(base, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), iaoReplacedBy.getIRI(), df.getOWLLiteral("term replaced by")));
        om.addAxiom(base, df.getOWLAnnotationAssertionAxiom(
                df.getOWLDeprecated(), oldCls.getIRI(), df.getOWLLiteral(true)));
        om.addAxiom(base, df.getOWLAnnotationAssertionAxiom(
                dcReplacedBy, oldCls.getIRI(), IRI.create(NS + "FallbackCls")));
        om.addAxiom(base, df.getOWLAnnotationAssertionAxiom(
                iaoReplacedBy, oldCls.getIRI(), newCls.getIRI()));
        om.addAxiom(base, df.getOWLSubClassOfAxiom(oldCls, parent));
        om.addAxiom(app, df.getOWLSubClassOfAxiom(
                parent, df.getOWLObjectSomeValuesFrom(rel, oldCls)));

        // IAO_0100001 takes priority over dcterms:isReplacedBy when preferredProp is null
        IRI discovered = OntologyRefactorService.discoverReplacedBy(
                app.getImportsClosure(), oldCls.getIRI(), null);
        assertEquals(newCls.getIRI(), discovered);

        // Preferred prop takes priority over IAO_0100001
        assertEquals(IRI.create(NS + "FallbackCls"),
                OntologyRefactorService.discoverReplacedBy(app.getImportsClosure(), oldCls.getIRI(), dcReplacedBy));

        var migrated = OntologyRefactorService.planMigrateDeprecatedReferences(
                df, app.getImportsClosure(), oldCls, newCls.getIRI());
        assertEquals(2, migrated.migratedAxioms());
        assertEquals(2, migrated.affectedOntologies().size());
        om.applyChanges(migrated.changes());

        // Logical axioms rewritten in both modules
        assertTrue(base.containsAxiom(df.getOWLSubClassOfAxiom(newCls, parent)));
        assertFalse(base.containsAxiom(df.getOWLSubClassOfAxiom(oldCls, parent)));
        assertTrue(app.containsAxiom(df.getOWLSubClassOfAxiom(
                parent, df.getOWLObjectSomeValuesFrom(rel, newCls))));
        assertFalse(app.containsAxiom(df.getOWLSubClassOfAxiom(
                parent, df.getOWLObjectSomeValuesFrom(rel, oldCls))));

        // Declaration & deprecation metadata preserved
        assertTrue(base.containsAxiom(df.getOWLDeclarationAxiom(oldCls)));
        assertTrue(base.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                df.getOWLDeprecated(), oldCls.getIRI(), df.getOWLLiteral(true))));
        assertTrue(base.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                iaoReplacedBy, oldCls.getIRI(), newCls.getIRI())));
    }

    @Test
    void planNormalizeAnnotationsHandlesWhitespaceLangAndPropertyMigration() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/norm"));

        OWLClass cls = df.getOWLClass(IRI.create(NS + "Term"));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(
                IRI.create("http://www.w3.org/2004/02/skos/core#definition"));
        OWLAnnotation provenance = df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral("keep me"));

        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), cls.getIRI(), df.getOWLLiteral("  My   Term  ")));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSComment(), cls.getIRI(), df.getOWLLiteral("  Needs   def  ", "fr"),
                Set.of(provenance)));

        // 1. Collapse whitespace + set_lang="en" (overwrite_lang=false: untagged gets @en, @fr stays @fr)
        var res1 = OntologyRefactorService.planNormalizeAnnotations(
                df, Set.of(ont), Set.of(ont),
                new OntologyRefactorService.AnnotationNormalizeConfig(
                        Set.of(), Set.of(), null, false, true, "en", false, false, null, null));
        assertEquals(2, res1.normalizedAxioms());
        om.applyChanges(res1.changes());
        assertTrue(ont.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), cls.getIRI(), df.getOWLLiteral("My Term", "en"))));
        assertTrue(ont.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                df.getRDFSComment(), cls.getIRI(), df.getOWLLiteral("Needs def", "fr"),
                Set.of(provenance))));

        // 2. lang_filter="fr" + strip_lang=true + property migration rdfs:comment -> skos:definition
        var res2 = OntologyRefactorService.planNormalizeAnnotations(
                df, Set.of(ont), Set.of(ont),
                new OntologyRefactorService.AnnotationNormalizeConfig(
                        Set.of(), Set.of(), "fr", false, false, null, false, true,
                        df.getRDFSComment(), skosDef));
        assertEquals(1, res2.normalizedAxioms());
        om.applyChanges(res2.changes());
        assertTrue(ont.containsAxiom(df.getOWLDeclarationAxiom(skosDef)),
                "Target annotation property should be declared for OWL 2 DL safety");
        assertTrue(ont.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                skosDef, cls.getIRI(), df.getOWLLiteral("Needs def"), Set.of(provenance))),
                "Axiom annotations should be preserved across property migration");
        assertFalse(ont.containsAxiom(df.getOWLAnnotationAssertionAxiom(
                df.getRDFSComment(), cls.getIRI(), df.getOWLLiteral("Needs def", "fr"),
                Set.of(provenance))));

        // 3. Invalid configs rejected
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                OntologyRefactorService.planNormalizeAnnotations(
                        df, Set.of(ont), Set.of(ont),
                        new OntologyRefactorService.AnnotationNormalizeConfig(
                                Set.of(), Set.of(), null, false, false, "en", false, true, null, null)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                OntologyRefactorService.planNormalizeAnnotations(
                        df, Set.of(ont), Set.of(ont),
                        new OntologyRefactorService.AnnotationNormalizeConfig(
                                Set.of(), Set.of(), null, false, false, null, false, false, skosDef, null)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                OntologyRefactorService.planNormalizeAnnotations(
                        df, Set.of(ont), Set.of(ont),
                        new OntologyRefactorService.AnnotationNormalizeConfig(
                                Set.of(), Set.of(), null, false, false, null, false, false, null, null)));
    }

    @Test
    void convertIrisToLabelsSkipsStandardExternalVocabulariesCcoAndEmmoOpaqueIds() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/mixed"));

        OWLClass ccoOpaque = df.getOWLClass(IRI.create("https://www.commoncoreontologies.org/ont00000001"));
        OWLClass emmoUuid = df.getOWLClass(IRI.create(
                "https://w3id.org/emmo#EMMO_2856bbc2_96e1_485b_b5f8_2fdfcb0c9b92"));
        OWLClass widget2024 = df.getOWLClass(IRI.create(NS + "Widget2024"));
        OWLClass alpha = df.getOWLClass(IRI.create(NS + "AlphaClass"));
        OWLAnnotationProperty dcContrib = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/elements/1.1/contributor"));
        OWLAnnotationProperty dctermsLicense = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/terms/license"));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(
                IRI.create("http://www.w3.org/2004/02/skos/core#definition"));
        OWLAnnotationProperty foreignExtNote = df.getOWLAnnotationProperty(
                IRI.create("http://vocab.external.org/ns#externalNote"));
        OWLAnnotationProperty localNote = df.getOWLAnnotationProperty(
                IRI.create("http://example.org/mixed#LocalNoteProp"));

        om.addAxiom(ont, df.getOWLDeclarationAxiom(ccoOpaque));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(emmoUuid));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(widget2024));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(alpha));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(dcContrib));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(dctermsLicense));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(skosDef));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(foreignExtNote));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(localNote));

        var res = OntologyRefactorService.planConvertIrisToLabels(
                om, df, Set.of(ont), Set.of(ont),
                new OntologyRefactorService.ConvertIrisConfig(
                        "http://example.org/id/", "EX_",
                        IdGenerator.SEQUENTIAL, 1, 4,
                        df.getRDFSLabel(), "en",
                        WordSeparator.SPACE, false, false, Set.of(), null));

        assertEquals(3, res.mappings().size(),
                "Only AlphaClass, Widget2024, and same-host LocalNoteProp should be renamed");
        assertEquals(6, res.skippedCount(),
                "CCO, EMMO UUID, dc, dcterms, skos, and foreign-host annotation prop should be skipped");
        List<String> renamedOldIris = res.mappings().stream()
                .map(OntologyRefactorService.RenameMapping::oldIri).toList();
        assertTrue(renamedOldIris.contains(alpha.getIRI().toString()));
        assertTrue(renamedOldIris.contains(widget2024.getIRI().toString()));
        assertTrue(renamedOldIris.contains(localNote.getIRI().toString()));
        assertFalse(renamedOldIris.contains(ccoOpaque.getIRI().toString()));
        assertFalse(renamedOldIris.contains(emmoUuid.getIRI().toString()));
        assertFalse(renamedOldIris.contains(dcContrib.getIRI().toString()));
        assertFalse(renamedOldIris.contains(foreignExtNote.getIRI().toString()));
    }

    @Test
    void discoverReplacedByIsOntologyAgnostic() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/custom-test"));

        // 1. Local-name discovery (e.g. oboInOwl:replacedBy or custom ex:replacedBy)
        OWLClass oldLocal = df.getOWLClass(IRI.create(NS + "OldLocal"));
        IRI newLocal = IRI.create(NS + "NewLocal");
        OWLAnnotationProperty localProp = df.getOWLAnnotationProperty(
                IRI.create("http://example.org/custom#replacedBy"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(localProp));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(localProp, oldLocal.getIRI(), newLocal));
        assertEquals(newLocal, OntologyRefactorService.discoverReplacedBy(
                Set.of(ont), oldLocal.getIRI(), null));

        // 2. Self-label discovery (arbitrary IRI annotated with rdfs:label "replaced by")
        OWLClass oldLabel = df.getOWLClass(IRI.create(NS + "OldSelfLabel"));
        IRI newLabel = IRI.create(NS + "NewSelfLabel");
        OWLAnnotationProperty customProp = df.getOWLAnnotationProperty(
                IRI.create("http://example.org/custom#PROP_9999"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(customProp));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), customProp.getIRI(), df.getOWLLiteral("replaced by")));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(customProp, oldLabel.getIRI(), newLabel));
        assertEquals(newLabel, OntologyRefactorService.discoverReplacedBy(
                Set.of(ont), oldLabel.getIRI(), null));

        // 3. Universal DCMI dcterms:isReplacedBy fallback
        OWLClass oldDc = df.getOWLClass(IRI.create(NS + "OldDc"));
        IRI newDc = IRI.create(NS + "NewDc");
        OWLAnnotationProperty dcProp = df.getOWLAnnotationProperty(
                IRI.create("http://purl.org/dc/terms/isReplacedBy"));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(dcProp, oldDc.getIRI(), newDc));
        assertEquals(newDc, OntologyRefactorService.discoverReplacedBy(
                Set.of(ont), oldDc.getIRI(), null));
    }

    @Test
    void planTransferAxiomsWithProfileViolationsHandlesImportsAndAxiomlessViolations() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology imported = om.createOntology(IRI.create("http://example.org/base"));
        OWLOntology child = om.createOntology(IRI.create("http://example.org/child"));
        om.applyChange(new AddImport(child, df.getOWLImportsDeclaration(IRI.create("http://example.org/base"))));

        OWLClass importedParent = df.getOWLClass(IRI.create("http://example.org/base#Parent"));
        OWLClass localChild = df.getOWLClass(IRI.create("http://example.org/child#Child"));
        om.addAxiom(imported, df.getOWLDeclarationAxiom(importedParent));
        om.addAxiom(child, df.getOWLDeclarationAxiom(localChild));
        om.addAxiom(child, df.getOWLSubClassOfAxiom(localChild, importedParent));

        // Reserved vocabulary as annotation property triggers OWL2_DL violations (including
        // axiom-less OntologyVersionIRIViolation/IllegalPunning or UseOfReservedVocabularyForAnnotationProperty).
        OWLAnnotationProperty reservedProp = df.getOWLAnnotationProperty(
                IRI.create("http://www.w3.org/2002/07/owl#qualifiedCardinality"));
        org.semanticweb.owlapi.model.OWLAxiom reservedDecl = df.getOWLDeclarationAxiom(reservedProp);
        om.addAxiom(child, reservedDecl);
        // Ontology annotation referencing an undeclared entity produces an axiom-less OWL2_DL violation.
        OWLAnnotationProperty headerProp = df.getOWLAnnotationProperty(
                IRI.create("http://example.org/child#undeclaredHeaderProp"));
        om.applyChange(new org.semanticweb.owlapi.model.AddOntologyAnnotation(
                child, df.getOWLAnnotation(headerProp, df.getOWLLiteral("v1"))));

        var filter = new TransferFilter(Set.of(), Set.of(), Set.of(), Profiles.OWL2_DL, false);
        var res = OntologyRefactorService.planTransferAxioms(
                TransferAction.DELETE, List.of(child), null, filter);
        assertEquals(1, res.matchedAxioms(),
                "Only the reserved-vocabulary declaration in child should match; imported Parent must not fail undeclared");
        assertEquals(1, res.changes().size());
        assertEquals(reservedDecl, res.changes().get(0).getAxiom());
    }

    @Test
    void planTransferAxiomsSupportsFineGrainedFiltersAndTransformOptions() throws Exception {
        OWLOntologyManager om = OwlManagers.create();
        OWLDataFactory df = om.getOWLDataFactory();
        IRI srcIri = IRI.create("http://example.org/ablation-src");
        IRI tgtIri = IRI.create("http://example.org/ablation-tgt");
        IRI extIri = IRI.create("http://example.org/ext-import");
        OWLOntology src = om.createOntology(srcIri);
        OWLOntology tgt = om.createOntology(tgtIri);
        om.applyChange(new AddImport(src, df.getOWLImportsDeclaration(extIri)));
        om.applyChange(new AddImport(src, df.getOWLImportsDeclaration(tgtIri)));
        OWLAnnotation headerTitle = df.getOWLAnnotation(
                df.getRDFSLabel(), df.getOWLLiteral("Source Ontology", "en"));
        om.applyChange(new org.semanticweb.owlapi.model.AddOntologyAnnotation(src, headerTitle));

        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "rel"));
        OWLDataProperty dp = df.getOWLDataProperty(IRI.create(NS + "val"));
        OWLNamedIndividual i1 = df.getOWLNamedIndividual(IRI.create(NS + "i1"));
        OWLNamedIndividual i2 = df.getOWLNamedIndividual(IRI.create(NS + "i2"));
        OWLAnnotationProperty exProp = df.getOWLAnnotationProperty(IRI.create(NS + "example"));
        OWLAnnotationProperty folProp = df.getOWLAnnotationProperty(IRI.create(NS + "folDef"));
        OWLAnnotationProperty subAnnProp = df.getOWLAnnotationProperty(IRI.create(NS + "subNote"));
        OWLAnnotation axiomMeta = df.getOWLAnnotation(exProp, df.getOWLLiteral("meta-on-axiom"));

        om.addAxiom(src, df.getOWLDeclarationAxiom(a));
        om.addAxiom(src, df.getOWLDeclarationAxiom(b));
        om.addAxiom(src, df.getOWLDeclarationAxiom(c));
        om.addAxiom(src, df.getOWLDeclarationAxiom(p));
        om.addAxiom(src, df.getOWLDeclarationAxiom(dp));
        om.addAxiom(src, df.getOWLDeclarationAxiom(exProp));
        om.addAxiom(src, df.getOWLDeclarationAxiom(folProp));

        // Named taxonomy (with axiom annotation) vs restriction vs GCI
        OWLSubClassOfAxiom namedSub = df.getOWLSubClassOfAxiom(a, b, Set.of(axiomMeta));
        OWLSubClassOfAxiom restrictionSub = df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, c));
        OWLSubClassOfAxiom gciSub = df.getOWLSubClassOfAxiom(df.getOWLObjectSomeValuesFrom(p, b), c);
        OWLObjectPropertyDomainAxiom namedDom = df.getOWLObjectPropertyDomainAxiom(p, a);
        OWLObjectPropertyRangeAxiom anonRng = df.getOWLObjectPropertyRangeAxiom(
                p, df.getOWLObjectUnionOf(b, c));
        OWLDisjointClassesAxiom disj = df.getOWLDisjointClassesAxiom(b, c);
        om.addAxiom(src, namedSub);
        om.addAxiom(src, restrictionSub);
        om.addAxiom(src, gciSub);
        om.addAxiom(src, namedDom);
        om.addAxiom(src, anonRng);
        om.addAxiom(src, disj);

        // Annotations: property-specific, subject-is-exProp, language-tagged, untagged, property-subject
        OWLAnnotationAssertionAxiom aLabelEn = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Class A", "en"));
        OWLAnnotationAssertionAxiom aLabelPlain = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Class A plain"));
        OWLAnnotationAssertionAxiom aExample = df.getOWLAnnotationAssertionAxiom(
                exProp, a.getIRI(), df.getOWLLiteral("Example of A", "en"));
        OWLAnnotationAssertionAxiom aFol = df.getOWLAnnotationAssertionAxiom(
                folProp, a.getIRI(), df.getOWLLiteral("forall x (A(x) -> B(x))"));
        OWLAnnotationAssertionAxiom exPropOwnLabel = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), exProp.getIRI(), df.getOWLLiteral("example property", "en"));
        OWLAnnotationAssertionAxiom pLabelEn = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), p.getIRI(), df.getOWLLiteral("relates to", "en"));
        OWLAnnotationAssertionAxiom annotatedComment = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSComment(), a.getIRI(), df.getOWLLiteral("Plain comment"), Set.of(axiomMeta));
        om.addAxiom(src, aLabelEn);
        om.addAxiom(src, aLabelPlain);
        om.addAxiom(src, aExample);
        om.addAxiom(src, aFol);
        om.addAxiom(src, exPropOwnLabel);
        om.addAxiom(src, pLabelEn);
        om.addAxiom(src, annotatedComment);

        // Previously missing defined_entities axiom types
        var hasKey = df.getOWLHasKeyAxiom(a, Set.of(dp));
        var dtDef = df.getOWLDatatypeDefinitionAxiom(
                df.getOWLDatatype(IRI.create(NS + "CustomInt")),
                df.getOWLDatatype(OWL2Datatype.XSD_INTEGER.getIRI()));
        var sameInd = df.getOWLSameIndividualAxiom(i1, i2);
        var diffInd = df.getOWLDifferentIndividualsAxiom(i1, i2);
        var subAnn = df.getOWLSubAnnotationPropertyOfAxiom(subAnnProp, exProp);
        var annDom = df.getOWLAnnotationPropertyDomainAxiom(subAnnProp, a.getIRI());
        var annRng = df.getOWLAnnotationPropertyRangeAxiom(subAnnProp, b.getIRI());
        om.addAxiom(src, hasKey);
        om.addAxiom(src, dtDef);
        om.addAxiom(src, sameInd);
        om.addAxiom(src, diffInd);
        om.addAxiom(src, subAnn);
        om.addAxiom(src, annDom);
        om.addAxiom(src, annRng);

        // 1. class_expression_kind: named_only vs anonymous_only vs gci_only
        var namedSubRes = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.COPY, List.of(src), tgt,
                new TransferFilter(
                        OntologyRefactorService.resolveAxiomTypes(List.of("SubClassOf")),
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.NAMED_ONLY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(1, namedSubRes.matchedAxioms());
        assertEquals(namedSub, namedSubRes.changes().get(0).getAxiom());

        var anonAllRes = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.COPY, List.of(src), tgt,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANONYMOUS_ONLY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(3, anonAllRes.matchedAxioms(), "restrictionSub, gciSub, and anonRng");

        var gciRes = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.COPY, List.of(src), tgt,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.GCI_ONLY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(1, gciRes.matchedAxioms());
        assertEquals(gciSub, gciRes.changes().get(0).getAxiom());

        // 2. annotation_properties matches ONLY ann.getProperty() (NOT exPropOwnLabel or annotatedComment!)
        var exPropOnly = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(),
                        Set.of(exProp.getIRI()), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(1, exPropOnly.matchedAxioms());
        assertEquals(aExample, exPropOnly.changes().get(0).getAxiom());

        // 3. annotation_lang: "en" vs "none"
        var enOnly = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), "en",
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(4, enOnly.matchedAxioms(), "aLabelEn, aExample, exPropOwnLabel, pLabelEn");

        var untaggedOnly = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), "none",
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(3, untaggedOnly.matchedAxioms(), "aLabelPlain, aFol, annotatedComment");

        // 4. subject_entity_types: object_property annotations only
        var objPropAnns = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        OntologyRefactorService.resolveAxiomTypes(List.of("AnnotationAssertion")),
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(EntityType.OBJECT_PROPERTY), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(1, objPropAnns.matchedAxioms());
        assertEquals(pLabelEn, objPropAnns.changes().get(0).getAxiom());

        // 5. defined_entities covers HasKey, DatatypeDefinition, Same/DifferentIndividuals, AnnotationProperty*
        var extraDefined = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        OntologyRefactorService.resolveAxiomTypes(List.of(
                                "HasKey", "DatatypeDefinition", "SameIndividual", "DifferentIndividuals",
                                "SubAnnotationPropertyOf", "AnnotationPropertyDomain", "AnnotationPropertyRange")),
                        Set.of(), Set.of(),
                        Set.of(a.getIRI(), IRI.create(NS + "CustomInt"), i1.getIRI(), subAnnProp.getIRI()),
                        Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(), null, false, false),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(7, extraDefined.matchedAxioms());

        // 6. One-shot ablation copy: no_anonymous + exclude_axiom_types + exclude_annotation_properties
        //    + strip_axiom_annotations + include_declarations + copy_ontology_annotations + copy_imports
        var ablationRes = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.COPY, List.of(src), tgt,
                new TransferFilter(
                        Set.of(),
                        OntologyRefactorService.resolveAxiomTypes(List.of("DisjointClasses", "abox", "Declaration")),
                        Set.of(), Set.of(),
                        Set.of(), Set.of(exProp.getIRI(), folProp.getIRI()),
                        null,
                        OntologyRefactorService.ClassExpressionKind.NO_ANONYMOUS,
                        Set.of(), null, false, false),
                new OntologyRefactorService.TransferOptions(true, true, true, true));
        assertEquals(2, ablationRes.axiomAnnotationsStripped(), "namedSub and annotatedComment");
        assertEquals(1, ablationRes.annotationsAdded(), "headerTitle copied");
        assertEquals(1, ablationRes.importsAdded(), "extIri copied, self-import tgtIri excluded");
        assertTrue(ablationRes.declarationsAdded() >= 3, "declarations auto-added for transferred axioms");
        om.applyChanges(ablationRes.changes());
        assertTrue(tgt.containsAxiom(df.getOWLSubClassOfAxiom(a, b)), "namedSub stripped of axiom annotation");
        assertFalse(tgt.containsAxiom(namedSub), "annotated namedSub should not be present");
        assertFalse(tgt.containsAxiom(restrictionSub));
        assertFalse(tgt.containsAxiom(gciSub));
        assertFalse(tgt.containsAxiom(anonRng));
        assertFalse(tgt.containsAxiom(disj));
        assertFalse(tgt.containsAxiom(aExample));
        assertFalse(tgt.containsAxiom(aFol));
        assertTrue(tgt.containsAxiom(exPropOwnLabel), "exProp's own rdfs:label preserved");
        assertTrue(tgt.containsAxiom(namedDom));
        assertTrue(tgt.containsAxiom(df.getOWLDeclarationAxiom(a)));
        assertTrue(tgt.containsAxiom(df.getOWLDeclarationAxiom(p)));
        assertTrue(tgt.getAnnotations().contains(headerTitle));
        assertTrue(tgt.getImportsDeclarations().contains(df.getOWLImportsDeclaration(extIri)));
        assertFalse(tgt.getImportsDeclarations().contains(df.getOWLImportsDeclaration(tgtIri)));

        // 7. invert=true negates filter; invalid combos rejected
        var invertedGci = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.GCI_ONLY,
                        Set.of(), null, false, true),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(src.getAxiomCount() - 1, invertedGci.matchedAxioms());

        assertThrows(IllegalArgumentException.class, () -> OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANY, Set.of(), null, true, true),
                OntologyRefactorService.TransferOptions.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(Set.of(), Set.of(), Set.of(), Profiles.OWL2_DL, false),
                new OntologyRefactorService.TransferOptions(true, false, false, false)));
    }

    @Test
    void transferAxiomsUnionFiltersAndIncludeAllSourceDeclarations() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology src = om.createOntology(IRI.create("http://example.org/union-src"));
        OWLOntology tgt = om.createOntology(IRI.create("http://example.org/union-tgt"));

        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass orphan = df.getOWLClass(IRI.create(NS + "Orphan"));
        OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "rel"));
        OWLAnnotationProperty exProp = df.getOWLAnnotationProperty(IRI.create(NS + "example"));

        om.addAxiom(src, df.getOWLDeclarationAxiom(a));
        om.addAxiom(src, df.getOWLDeclarationAxiom(b));
        om.addAxiom(src, df.getOWLDeclarationAxiom(orphan));
        om.addAxiom(src, df.getOWLDeclarationAxiom(p));
        om.addAxiom(src, df.getOWLDeclarationAxiom(exProp));

        OWLSubClassOfAxiom namedSub = df.getOWLSubClassOfAxiom(a, b);
        OWLSubClassOfAxiom restrictionSub = df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, b));
        OWLAnnotationAssertionAxiom aLabel = df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Class A", "en"));
        OWLAnnotationAssertionAxiom aExample = df.getOWLAnnotationAssertionAxiom(
                exProp, a.getIRI(), df.getOWLLiteral("Example", "en"));
        om.addAxiom(src, namedSub);
        om.addAxiom(src, restrictionSub);
        om.addAxiom(src, aLabel);
        om.addAxiom(src, aExample);

        // Union: (named SubClassOf) OR (rdfs:label AnnotationAssertion), preserving ALL source declarations
        TransferFilter clauseNamedSub = new TransferFilter(
                OntologyRefactorService.resolveAxiomTypes(List.of("SubClassOf")),
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                OntologyRefactorService.ClassExpressionKind.NAMED_ONLY,
                Set.of(), null, false, false);
        TransferFilter clauseLabels = new TransferFilter(
                Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(df.getRDFSLabel().getIRI()), Set.of(), null,
                OntologyRefactorService.ClassExpressionKind.ANY,
                Set.of(), null, false, false);

        var unionRes = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.COPY, List.of(src), tgt,
                TransferFilter.union(List.of(clauseNamedSub, clauseLabels), false),
                new OntologyRefactorService.TransferOptions(false, false, false, false, true));

        assertEquals(2, unionRes.matchedAxioms(), "namedSub + aLabel");
        assertEquals(5, unionRes.declarationsAdded(), "all 5 source-declared entities including Orphan");
        om.applyChanges(unionRes.changes());
        assertTrue(tgt.containsAxiom(namedSub));
        assertTrue(tgt.containsAxiom(aLabel));
        assertFalse(tgt.containsAxiom(restrictionSub));
        assertFalse(tgt.containsAxiom(aExample));
        assertTrue(tgt.containsAxiom(df.getOWLDeclarationAxiom(orphan)),
                "Orphan declaration preserved even though no axioms matched Orphan");

        // Top-level invert composes with union filters
        var invertedUnion = OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                TransferFilter.union(List.of(clauseNamedSub, clauseLabels), true),
                OntologyRefactorService.TransferOptions.DEFAULT);
        assertEquals(src.getAxiomCount() - 2, invertedUnion.matchedAxioms());

        // Fail-closed validation: cannot mix top-level filter criteria with filters[], nor delete with include_all_source_declarations
        assertThrows(IllegalArgumentException.class, () -> OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                new TransferFilter(
                        OntologyRefactorService.resolveAxiomTypes(List.of("SubClassOf")),
                        Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), null,
                        OntologyRefactorService.ClassExpressionKind.ANY,
                        Set.of(), null, false, false, List.of(clauseLabels)),
                OntologyRefactorService.TransferOptions.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> OntologyRefactorService.planTransferAxioms(
                df, TransferAction.DELETE, List.of(src), null,
                TransferFilter.union(List.of(clauseLabels), false),
                new OntologyRefactorService.TransferOptions(false, false, false, false, true)));
    }

    @Test
    void convertIrisToLabelsWithAddLabelsFalseMintsOpaqueIrisWithoutSyntheticLabels() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/opaque-no-labels"));
        OWLClass pump = df.getOWLClass(IRI.create(NS + "CentrifugalPump"));
        OWLClass valve = df.getOWLClass(IRI.create(NS + "CheckValve"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(pump));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(valve));
        om.addAxiom(ont, df.getOWLSubClassOfAxiom(pump, valve));

        var cfg = new OntologyRefactorService.ConvertIrisConfig(
                "http://example.org/opaque/", "E_",
                OntologyRefactorService.IdGenerator.SEQUENTIAL, 1, 4,
                df.getRDFSLabel(), "en", OntologyRefactorService.WordSeparator.SPACE,
                false, false, Set.of(), NS, false);
        var plan = OntologyRefactorService.planConvertIrisToLabels(
                om, df, Set.of(ont), Set.of(ont), cfg);

        assertEquals(2, plan.mappings().size());
        for (OntologyRefactorService.RenameMapping m : plan.mappings()) {
            assertNull(m.label(), "add_labels=false must not record or emit synthetic labels");
            assertTrue(m.newIri().startsWith("http://example.org/opaque/E_"));
        }
        om.applyChanges(plan.changes());
        assertEquals(0, ont.getAxioms(AxiomType.ANNOTATION_ASSERTION).size(),
                "no synthetic rdfs:label assertions should be injected when add_labels=false");
        assertEquals(1, ont.getAxioms(AxiomType.SUBCLASS_OF).size(),
                "logical axioms must still be rewritten to opaque IRIs");
    }
}
