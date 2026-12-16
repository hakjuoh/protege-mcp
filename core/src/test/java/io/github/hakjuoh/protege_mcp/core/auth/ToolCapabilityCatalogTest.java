package io.github.hakjuoh.protege_mcp.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class ToolCapabilityCatalogTest {

    @Test
    void completeCatalogUsesOnlyPublicCapabilitiesAndOneSharedImplicationRule() {
        assertEquals(129, ToolCapabilityCatalog.names().size());
        for (String name : ToolCapabilityCatalog.names()) {
            Set<String> required = ToolCapabilityCatalog.required(name);
            assertFalse(required.isEmpty(), name);
            assertTrue(Capability.valuesSet().containsAll(required), name + ": " + required);
        }
        assertEquals(Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                ToolCapabilityCatalog.required("inspect_ontology_template"));
        assertEquals(Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value(),
                        Capability.FILESYSTEM_PROJECT_WRITE.value()),
                ToolCapabilityCatalog.required("compile_ontology_template"));
        assertEquals(Set.of(Capability.ONTOLOGY_CURATE.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                ToolCapabilityCatalog.required("preview_ontology_template"));
        assertTrue(CapabilityAuthorizer.allows(Set.of(CapabilityAuthorizer.LOCAL_ADMIN),
                Capability.NETWORK_ACCESS.value()));
        assertFalse(CapabilityAuthorizer.allows(Set.of(Capability.ONTOLOGY_READ.value()),
                Capability.ONTOLOGY_ADMIN.value()));
        Set<String> providerRead = Set.of(Capability.ONTOLOGY_READ.value(),
                Capability.FILESYSTEM_PROJECT_READ.value(),
                Capability.NETWORK_ACCESS.value());
        assertEquals(providerRead, ToolCapabilityCatalog.required("search_external_terms"));
        assertEquals(providerRead, ToolCapabilityCatalog.required("inspect_external_term"));
        assertEquals(providerRead, ToolCapabilityCatalog.required("propose_term_reuse"));
        Set<String> assistantProviderRead = Set.of(Capability.ONTOLOGY_READ.value(),
                Capability.FILESYSTEM_PROJECT_READ.value(),
                Capability.EXTERNAL_TERMS_READ.value());
        assertTrue(ToolCapabilityCatalog.missingForTool("search_external_terms",
                assistantProviderRead, providerRead).isEmpty());
        assertEquals(assistantProviderRead, ToolCapabilityCatalog.authorizationRequirements(
                "search_external_terms", assistantProviderRead, providerRead));
        assertEquals(providerRead, ToolCapabilityCatalog.authorizationRequirements(
                "search_external_terms", providerRead, providerRead));
        assertFalse(ToolCapabilityCatalog.missingForTool("load_ontology",
                assistantProviderRead, Set.of(Capability.NETWORK_ACCESS.value())).isEmpty());
        Set<String> materializationCommit = Set.of(
                Capability.ONTOLOGY_ADMIN.value(), Capability.ONTOLOGY_CURATE.value(),
                Capability.FILESYSTEM_PROJECT_READ.value());
        assertEquals(materializationCommit,
                ToolCapabilityCatalog.required("commit_materialization"));
        assertFalse(CapabilityAuthorizer.missing(Set.of(
                        Capability.ONTOLOGY_ADMIN.value()),
                ToolCapabilityCatalog.required("commit_materialization")).isEmpty());
        Set<String> jobRead = Set.of(Capability.ONTOLOGY_READ.value());
        assertEquals(jobRead, ToolCapabilityCatalog.required("ask_user_choice"));
        Set<String> jobStart = Set.of(Capability.ONTOLOGY_READ.value(),
                Capability.FILESYSTEM_PROJECT_READ.value());
        Set<String> jobExport = Set.of(Capability.ONTOLOGY_READ.value(),
                Capability.FILESYSTEM_PROJECT_READ.value(),
                Capability.FILESYSTEM_PROJECT_WRITE.value());
        assertEquals(jobStart, ToolCapabilityCatalog.required("start_job"));
        assertEquals(jobRead, ToolCapabilityCatalog.required("get_job"));
        assertEquals(jobRead, ToolCapabilityCatalog.required("cancel_job"));
        assertEquals(jobRead, ToolCapabilityCatalog.required("list_jobs"));
        assertEquals(jobExport, ToolCapabilityCatalog.required("export_job_artifact"));
        assertEquals(Set.of(Capability.ONTOLOGY_ADMIN.value()),
                ToolCapabilityCatalog.required("close_ontology"));
        assertEquals(Set.of(Capability.ONTOLOGY_CURATE.value()),
                ToolCapabilityCatalog.required("rename_entities"));
        assertEquals(Set.of(Capability.ONTOLOGY_CURATE.value()),
                ToolCapabilityCatalog.required("refactor_axioms"));
        assertEquals(Set.of(Capability.ONTOLOGY_CURATE.value()),
                ToolCapabilityCatalog.required("normalize_annotations"));
        assertEquals(Set.of(Capability.ONTOLOGY_ADMIN.value()),
                ToolCapabilityCatalog.required("transfer_axioms"));
        assertEquals(Set.of(Capability.ONTOLOGY_ADMIN.value()),
                ToolCapabilityCatalog.required("merge_ontologies"));
    }
}
