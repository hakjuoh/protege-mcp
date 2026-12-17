package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * Tests for the F3 CURIE-expansion fix in {@link EntityResolver}: a registered-prefix CURIE like
 * {@code bfo:BFO_0000031} must resolve to the imported term (via the active ontology's prefix map) instead
 * of being mis-read as an absolute IRI whose scheme happens to be {@code bfo} - which silently minted a junk
 * class whose IRI was the literal string "bfo:BFO_0000031".
 */
class EntityResolverCurieTest {

    private static final String OBO = "http://purl.obolibrary.org/obo/";
    private static final String GDC = OBO + "BFO_0000031";

    private OWLModelManager fixture() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/mod"));
        m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(GDC))));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("bfo:", OBO);
        fmt.setDefaultPrefix(OBO);
        m.setOntologyFormat(o, fmt);
        return FakeModelManager.over(o);
    }

    @Test
    void expandsARegisteredPrefixCurie() throws Exception {
        OWLModelManager mm = fixture();
        assertEquals(IRI.create(GDC), EntityResolver.expandCurie(mm, "bfo:BFO_0000031"));
        assertEquals(IRI.create(GDC), EntityResolver.iriFor(mm, "bfo:BFO_0000031"));
        assertEquals(IRI.create(GDC), EntityResolver.iriFor(mm, ":BFO_0000031"));
        assertEquals(IRI.create(OBO + "path/with~part"),
                EntityResolver.iriFor(mm, "bfo:path/with~part"));
        assertEquals(IRI.create(OBO + "\uD45C\uD604"),
                EntityResolver.iriFor(mm, "bfo:\uD45C\uD604"));
    }

    @Test
    void leavesRealIrisAndPlainNamesAlone() throws Exception {
        OWLModelManager mm = fixture();
        assertNull(EntityResolver.expandCurie(mm, "http://foo/Bar"), "scheme://... is an IRI, not a CURIE");
        assertNull(EntityResolver.expandCurie(mm, "PlainName"), "no ':' means not a CURIE");
        assertNull(EntityResolver.expandCurie(mm, "unknownpfx:Thing"), "unregistered prefix does not expand");
        // A real absolute IRI still parses through iriFor unchanged (falls through to asIri).
        assertEquals(IRI.create("http://foo/Bar"), EntityResolver.iriFor(mm, "http://foo/Bar"));
    }

    @Test
    void findEntityResolvesTheCurieToTheImportedTerm() throws Exception {
        OWLModelManager mm = fixture();
        assertEquals(GDC, EntityResolver.findEntity(mm, "bfo:BFO_0000031").getIRI().toString());
    }

    @Test
    void manchesterCompoundResolvesCuriesAndFragments() throws Exception {
        // GAP #5: a COMPOUND Manchester expression must resolve registered-prefix CURIEs and bare IRI
        // fragments, not only quoted labels / <full IRI>. Target the parser fallback directly (the
        // primary path needs a live Protege checker, which FakeModelManager doesn't provide).
        String b = OBO + "BFO_0000040";
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/mod2"));
        m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(GDC))));
        m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(b))));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("bfo:", OBO);
        m.setOntologyFormat(o, fmt);
        OWLModelManager mm = FakeModelManager.over(o);

        OWLClassExpression expected = df.getOWLObjectUnionOf(
                df.getOWLClass(IRI.create(GDC)), df.getOWLClass(IRI.create(b)));

        // Baseline: a compound of full <IRI>s must parse (the form CURIEs are pre-expanded to).
        OWLClassExpression viaIri = EntityResolver.tryManchesterClassExpression(mm,
                "<" + GDC + "> or <" + b + ">");
        assertNotNull(viaIri, "a compound of full <IRI>s parses");
        assertEquals(expected, viaIri);

        // And the CURIE pre-expansion itself yields exactly that <IRI> string.
        assertEquals("<" + GDC + "> or <" + b + ">",
                EntityResolver.expandCuriesForManchester(mm, "bfo:BFO_0000031 or bfo:BFO_0000040"),
                "registered CURIEs pre-expand to full <IRI>s");

        OWLClassExpression viaCurie =
                EntityResolver.tryManchesterClassExpression(mm, "bfo:BFO_0000031 or bfo:BFO_0000040");
        assertNotNull(viaCurie, "a compound of registered CURIEs now parses");
        assertEquals(expected, viaCurie);

        OWLClassExpression viaFragment =
                EntityResolver.tryManchesterClassExpression(mm, "BFO_0000031 or BFO_0000040");
        assertEquals(expected, viaFragment, "bare IRI fragments resolve to the same expression");

        assertNull(EntityResolver.tryManchesterClassExpression(mm, "nope:Thing or bfo:BFO_0000031"),
                "an unregistered prefix keeps the parse unresolved (no silent mint)");
    }

    @Test
    void annotationSubjectExpandsAnUndeclaredCurie() throws Exception {
        OWLModelManager mm = fixture();
        // A registered-prefix CURIE subject that is NOT yet declared must still expand via the prefix map
        // (P2b), not be taken as the literal IRI "bfo:BFO_9999999".
        assertEquals(IRI.create(OBO + "BFO_9999999"),
                AnnotationBuilder.annotationSubject(mm, "bfo:BFO_9999999"));
    }

    @Test
    void resolveClassReturnsTheExistingClassNotAMintedJunkEntity() throws Exception {
        OWLModelManager mm = fixture();
        OWLClass resolved = EntityResolver.resolveClass(mm, "bfo:BFO_0000031");
        assertEquals(GDC, resolved.getIRI().toString(),
                "the CURIE must resolve to the real BFO IRI, not the literal string 'bfo:BFO_0000031'");
        // It resolves to the class already declared in the ontology, not a freshly minted junk entity.
        assertEquals(mm.getOWLDataFactory().getOWLClass(IRI.create(GDC)), resolved);
    }

    @Test
    void punnedIriResolvesToTheRequestedType() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/pun"));
        for (String local : new String[] {"A", "Person", "Dog", "Cat", "Fish", "Bird"}) {
            IRI iri = IRI.create("http://example.org/" + local);
            m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(iri)));
            m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLNamedIndividual(iri)));
        }
        OWLModelManager mm = FakeModelManager.over(o);
        // Whatever the finder's hash order is, the requested type must win for every punned IRI.
        for (String local : new String[] {"A", "Person", "Dog", "Cat", "Fish", "Bird"}) {
            String ref = "http://example.org/" + local;
            assertEquals(df.getOWLClass(IRI.create(ref)), EntityResolver.resolveClass(mm, ref), ref);
            assertEquals(df.getOWLNamedIndividual(IRI.create(ref)), EntityResolver.resolveIndividual(mm, ref), ref);
        }
    }

    private OWLModelManager emptyFixture() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/core"));
        m.setOntologyFormat(o, new TurtleDocumentFormat());
        return FakeModelManager.over(o);
    }

    @Test
    void wellKnownMetadataPrefixesResolveEvenWhenNoPrefixWasRegistered() throws Exception {
        OWLModelManager mm = emptyFixture();   // a brand-new ontology: only owl/rdf/rdfs/xsd are known
        assertEquals(IRI.create("http://purl.org/dc/terms/title"),
                AnnotationBuilder.annotationProperty(mm, "dcterms:title").getIRI(),
                "dcterms:title must be the real DCMI term, not the junk IRI <dcterms:title>");
        assertEquals(IRI.create("http://www.w3.org/2004/02/skos/core#prefLabel"),
                AnnotationBuilder.annotationProperty(mm, "skos:prefLabel").getIRI());
    }

    @Test
    void aRegisteredPrefixStillWinsOverTheWellKnownTable() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/custom"));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("dcterms:", "http://example.org/my-dcterms#");
        m.setOntologyFormat(o, fmt);

        assertEquals(IRI.create("http://example.org/my-dcterms#title"),
                AnnotationBuilder.annotationProperty(FakeModelManager.over(o), "dcterms:title").getIRI());
    }

    @Test
    void anUnregisteredPrefixIsRejectedInsteadOfMintingAJunkSchemeIri() throws Exception {
        OWLModelManager mm = emptyFixture();
        ToolArgException e = org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> AnnotationBuilder.annotationProperty(mm, "mystery:title"));
        assertEquals(true, e.getMessage().contains("not registered"), e.getMessage());
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityResolver.resolveClass(mm, "nope:Thing"));
        // Real URI schemes and full IRIs keep minting normally.
        assertEquals(IRI.create("urn:example:thing"), EntityResolver.resolveClass(mm, "urn:example:thing").getIRI());
        assertEquals(IRI.create("http://example.org/core#X"),
                EntityResolver.resolveClass(mm, "http://example.org/core#X").getIRI());
    }

    @Test
    void aSharedDisplayNameResolvesToEveryEntityAndStrictRefusesIt() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/mod"));
        m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://a.example/Person"))));
        m.addAxiom(o, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://b.example/Person"))));
        OWLModelManager mm = FakeModelManager.over(o);
        assertEquals(2, EntityResolver.findEntities(mm, "Person").size(),
                "both same-named classes are returned, not Protege's first match");
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityResolver.findEntity(mm, "Person", true));
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityResolver.resolveClass(mm, "Person", true));
    }

    @Test
    void requireAbsoluteIriExpandsCuriesAndRefusesJunk() throws Exception {
        OWLModelManager mm = fixture();
        assertEquals(IRI.create(GDC), EntityResolver.requireAbsoluteIri(mm, "bfo:BFO_0000031", "iri"),
                "a registered-prefix CURIE expands instead of becoming the literal <bfo:...>");
        assertEquals(IRI.create("http://foo/Bar"), EntityResolver.requireAbsoluteIri(mm, "http://foo/Bar", "iri"));
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityResolver.requireAbsoluteIri(mm, "Dog", "iri"), "a relative value is refused");
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> EntityResolver.requireAbsoluteIri(mm, "nope:Dog", "new_iri"),
                "an unregistered prefix is refused rather than minted as <nope:Dog>");
    }

    @Test
    void expandNamespaceTurnsARegisteredPrefixIntoItsBase() throws Exception {
        OWLModelManager mm = fixture();
        assertEquals(OBO, EntityResolver.expandNamespace(mm, "bfo:"));
        assertEquals("http://x.example/ns#", EntityResolver.expandNamespace(mm, "http://x.example/ns#"));
        assertEquals("zzz:", EntityResolver.expandNamespace(mm, "zzz:"), "unregistered stays as given");
    }

    @Test
    void swrlBuiltinsAndVariablesResolveThroughPrefixesInsteadOfMintingJunkIris() throws Exception {
        OWLModelManager mm = fixture();
        assertEquals(IRI.create("http://www.w3.org/2003/11/swrlb#greaterThan"),
                EntityResolver.requireAbsoluteIri(mm, "swrlb:greaterThan", "builtin"),
                "swrlb: resolves to its standard namespace even though the ontology never registered it");
        assertEquals(IRI.create(GDC), RuleTools.variableIri(mm, "?bfo:BFO_0000031", "urn:swrl#"),
                "a registered-prefix variable CURIE expands");
        org.junit.jupiter.api.Assertions.assertThrows(ToolArgException.class,
                () -> RuleTools.variableIri(mm, "?nope:process1", "urn:swrl#"),
                "an unregistered ?prefix:name is refused rather than stored as <nope:process1>");
        assertEquals(IRI.create("urn:swrl#x"), RuleTools.variableIri(mm, "?x", "urn:swrl#"));
    }
}
