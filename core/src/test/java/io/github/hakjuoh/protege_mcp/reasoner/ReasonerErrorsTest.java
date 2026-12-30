package io.github.hakjuoh.protege_mcp.reasoner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ReasonerErrorsTest {

    @Test
    void detectsUnsupportedDatatypeAndFormatsActionableGuidance() {
        IllegalArgumentException hermitErr = new IllegalArgumentException(
                "HermiT supports all and only the datatypes of the OWL 2 datatype map, see "
                        + "http://www.w3.org/TR/owl2-syntax/#Datatype_Maps. The datatype "
                        + "'http://www.w3.org/1999/02/22-rdf-syntax-ns#JSON' is not part of the OWL 2 datatype map.");

        assertEquals("http://www.w3.org/1999/02/22-rdf-syntax-ns#JSON",
                ReasonerErrors.extractUnsupportedDatatype(hermitErr));
        String formatted = ReasonerErrors.formatMessage("classification failed", hermitErr);
        assertTrue(formatted.contains("rdf-syntax-ns#JSON"), formatted);
        assertTrue(formatted.contains("set_reasoner"), formatted);
        Map<String, Object> details = ReasonerErrors.detailsFor(hermitErr);
        assertEquals("unsupported_datatype", details.get("error_kind"));
        assertEquals("http://www.w3.org/1999/02/22-rdf-syntax-ns#JSON", details.get("unsupported_datatype"));
    }

    @Test
    void preservesGenericReasonerErrorsUnchanged() {
        RuntimeException generic = new RuntimeException("unexpected reasoner crash");
        assertNull(ReasonerErrors.extractUnsupportedDatatype(generic));
        assertEquals(Map.of(), ReasonerErrors.detailsFor(generic));
        assertEquals("classification failed: unexpected reasoner crash",
                ReasonerErrors.formatMessage("classification failed", generic));
    }
}
