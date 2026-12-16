package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

/**
 * A BUFFERING reasoner with pending edits reports OUT_OF_SYNC, which still enables Stop but answers from
 * the last classification. Both {@code requireReasoner} gates must refuse it as stale instead of serving
 * pre-edit inferences as current.
 */
class RequireReasonerStatusTest {

    private static OWLModelManager modelManager(ReasonerStatus status, OWLReasoner reasoner) {
        OWLReasonerManager rm = (OWLReasonerManager) Proxy.newProxyInstance(
                RequireReasonerStatusTest.class.getClassLoader(), new Class<?>[] {OWLReasonerManager.class},
                (p, m, a) -> "getReasonerStatus".equals(m.getName()) ? status : null);
        return (OWLModelManager) Proxy.newProxyInstance(
                RequireReasonerStatusTest.class.getClassLoader(), new Class<?>[] {OWLModelManager.class},
                (p, m, a) -> {
                    switch (m.getName()) {
                        case "getOWLReasonerManager": return rm;
                        case "getReasoner": return reasoner;
                        default: return null;
                    }
                });
    }

    private static OWLReasoner reasoner() {
        return (OWLReasoner) Proxy.newProxyInstance(RequireReasonerStatusTest.class.getClassLoader(),
                new Class<?>[] {OWLReasoner.class}, (p, m, a) -> null);
    }

    @Test
    void outOfSyncIsRefusedAsStaleByBothGates() {
        OWLModelManager mm = modelManager(ReasonerStatus.OUT_OF_SYNC, reasoner());
        ToolArgException r = assertThrows(ToolArgException.class, () -> ReasonerTools.requireReasoner(mm));
        assertTrue(r.getMessage().contains("OUT_OF_SYNC") && r.getMessage().contains("run_reasoner"),
                r.getMessage());
        ToolArgException s = assertThrows(ToolArgException.class, () -> SparqlTools.requireReasoner(mm));
        assertTrue(s.getMessage().contains("OUT_OF_SYNC") && s.getMessage().contains("run_reasoner"),
                s.getMessage());
    }

    @Test
    void currentStatusesStillReturnTheReasoner() {
        for (ReasonerStatus status : new ReasonerStatus[] {ReasonerStatus.INITIALIZED, ReasonerStatus.INCONSISTENT}) {
            OWLReasoner expected = reasoner();
            OWLModelManager mm = modelManager(status, expected);
            assertSame(expected, ReasonerTools.requireReasoner(mm), String.valueOf(status));
            assertNotNull(SparqlTools.requireReasoner(mm), String.valueOf(status));
        }
    }
}
