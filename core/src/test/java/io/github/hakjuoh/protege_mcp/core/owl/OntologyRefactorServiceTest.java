package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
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
}
