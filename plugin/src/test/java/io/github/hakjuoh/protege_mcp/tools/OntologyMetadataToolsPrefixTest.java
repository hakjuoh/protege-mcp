package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** set_prefix must refuse bindings whose next save would write an unreadable or altered document. */
class OntologyMetadataToolsPrefixTest {

    private static final String NS = "http://ex.org/ns#";

    @Test
    void acceptsOrdinaryAndDefaultPrefixes() {
        assertNull(OntologyMetadataTools.prefixBindingProblem("ex:", NS));
        assertNull(OntologyMetadataTools.prefixBindingProblem("my-prefix.v2:", NS));
        assertNull(OntologyMetadataTools.prefixBindingProblem(":", NS), "empty default prefix");
        assertNull(OntologyMetadataTools.prefixBindingProblem("\uD45C\uD604:", NS), "non-ASCII letters");
    }

    @Test
    void rejectsInvalidPrefixNames() {
        for (String bad : new String[] {"a:b:", "my prefix:", "1x:", "-x:", "x.:", "_x:"}) {
            assertNotNull(OntologyMetadataTools.prefixBindingProblem(bad, NS), bad);
        }
    }

    @Test
    void rejectsNonAbsoluteNamespaces() {
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("ex:", "relative/path#"));
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("ex:", "http://ex.org/a b#"));
    }

    @Test
    void reservedPrefixesStayBoundToTheirStandardNamespace() {
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("owl:", NS));
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("rdf:", NS));
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("rdfs:", NS));
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("xsd:", NS));
        assertNotNull(OntologyMetadataTools.prefixBindingProblem("xml:", NS));
        assertNull(OntologyMetadataTools.prefixBindingProblem("owl:", "http://www.w3.org/2002/07/owl#"),
                "re-asserting the standard binding is harmless");
    }
}
