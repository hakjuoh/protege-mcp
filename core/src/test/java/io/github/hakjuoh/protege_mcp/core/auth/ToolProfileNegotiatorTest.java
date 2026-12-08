package io.github.hakjuoh.protege_mcp.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.InitializeChannels;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiationException;

class ToolProfileNegotiatorTest {

    private static final Set<String> CATALOG = ToolCapabilityCatalog.names();

    @Test
    void defaultsToServerCeilingWhenOmittedAndPermitsSubsetNarrowing() {
        NegotiatedProfile defaulted = ToolProfileNegotiator.negotiate(
                ToolProfile.READ_ONLY, Set.of("local:admin"), CATALOG,
                List.of(), List.of(), InitializeChannels.none());
        assertEquals("read-only", defaulted.effectiveId());
        assertNull(defaulted.requestedProfile());
        assertTrue(defaulted.allows("get_entity"));
        assertFalse(defaulted.allows("apply_changes"));

        NegotiatedProfile narrowed = ToolProfileNegotiator.negotiate(
                ToolProfile.READ_ONLY, Set.of("local:admin"), CATALOG,
                List.of("qc-only"), List.of(), InitializeChannels.none());
        assertEquals("qc-only", narrowed.effectiveId());
        assertEquals(ToolProfile.QC_ONLY, narrowed.requestedProfile());
        assertTrue(narrowed.allows("run_project_qc"));
        assertFalse(narrowed.allows("search_external_terms"));
    }

    @Test
    void rejectsWideningOrIncomparableRequestedProfileFailClosed() {
        NegotiationException authoringToQc = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.AUTHORING, Set.of("local:admin"), CATALOG,
                        List.of("qc-only"), List.of(), InitializeChannels.none()));
        assertEquals(403, authoringToQc.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING, authoringToQc.errorCode());
        assertTrue(authoringToQc.getMessage().contains("server=authoring"));

        NegotiationException qcToReadOnly = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.QC_ONLY, Set.of("local:admin"), CATALOG,
                        List.of(), List.of("read-only"), InitializeChannels.none()));
        assertEquals(403, qcToReadOnly.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING, qcToReadOnly.errorCode());
    }

    @Test
    void enforcesOAuthProfileScopeCeilingAndIntersection() {
        NegotiatedProfile inherited = ToolProfileNegotiator.negotiate(
                ToolProfile.FULL,
                Set.of("ontology:read", "filesystem:project:read", "ontology:release", "profile:qc-only"),
                CATALOG, List.of(), List.of(), InitializeChannels.none());
        assertEquals("qc-only", inherited.effectiveId());
        assertFalse(inherited.allows("apply_changes"));
        assertTrue(inherited.allows("run_release_gate"));

        NegotiationException exceedsOauth = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.FULL,
                        Set.of("ontology:read", "profile:qc-only"),
                        CATALOG,
                        List.of("read-only"), List.of(), InitializeChannels.none()));
        assertEquals(403, exceedsOauth.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING, exceedsOauth.errorCode());
        assertTrue(exceedsOauth.getMessage().contains("oauth=profile:qc-only"));

        NegotiatedProfile intersected = ToolProfileNegotiator.negotiate(
                ToolProfile.AUTHORING,
                Set.of("local:admin", "profile:qc-only"),
                CATALOG, List.of(), List.of(), InitializeChannels.none());
        assertEquals("authoring+qc-only", intersected.effectiveId());
        assertTrue(intersected.allows("run_project_qc"));
        assertFalse(intersected.allows("apply_changes"));
        assertFalse(intersected.allows("get_project_policy"));
    }

    @Test
    void detectsConflictsInvalidValuesAndFollowUpMismatches() {
        NegotiationException invalidQuery = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.FULL, Set.of("local:admin"), CATALOG,
                        List.of("bogus"), List.of(), InitializeChannels.none()));
        assertEquals(400, invalidQuery.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_INVALID_TOOL_PROFILE, invalidQuery.errorCode());

        Map<String, Object> badMetaParams = new LinkedHashMap<>();
        badMetaParams.put("_meta", Map.of("tool_profile", 42));
        NegotiationException nonStringMeta = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.FULL, Set.of("local:admin"), CATALOG,
                        List.of(), List.of(), InitializeChannels.fromInitializeParams(badMetaParams)));
        assertEquals(400, nonStringMeta.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_INVALID_TOOL_PROFILE, nonStringMeta.errorCode());

        NegotiationException conflict = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.negotiate(
                        ToolProfile.FULL, Set.of("local:admin"), CATALOG,
                        List.of("qc-only"), List.of("read-only"), InitializeChannels.none()));
        assertEquals(400, conflict.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_CONFLICTING_TOOL_PROFILES, conflict.errorCode());

        Map<String, Object> agreeingParams = Map.of(
                "_meta", Map.of("tool_profile", "qc-only"),
                "capabilities", Map.of("experimental", Map.of("protege-mcp/tool-profile", "QC-ONLY")));
        NegotiatedProfile agreed = ToolProfileNegotiator.negotiate(
                ToolProfile.FULL, Set.of("local:admin"), CATALOG,
                List.of("qc-only"), List.of("qc-only"),
                InitializeChannels.fromInitializeParams(agreeingParams));
        assertEquals("qc-only", agreed.effectiveId());

        ToolProfileNegotiator.validateFollowUp(agreed, List.of("qc-only"), List.of());
        NegotiationException mismatch = assertThrows(NegotiationException.class,
                () -> ToolProfileNegotiator.validateFollowUp(agreed, List.of(), List.of("read-only")));
        assertEquals(400, mismatch.httpStatus());
        assertEquals(ToolProfileNegotiator.ERROR_SESSION_PROFILE_MISMATCH, mismatch.errorCode());
    }

    @Test
    void oauthProfileScopesAndBaselineCapabilitiesFollowLeastPrivilege() {
        assertEquals(Set.of("profile:full", "profile:authoring", "profile:qc-only", "profile:read-only"),
                ToolProfileNegotiator.oauthProfileScopeStrings());
        assertEquals(ToolProfile.QC_ONLY,
                ToolProfileNegotiator.parseProfileScopeToken("profile:qc-only").orElseThrow());
        assertThrows(IllegalArgumentException.class,
                () -> ToolProfileNegotiator.parseProfileScopeToken("profile:"));
        assertThrows(IllegalArgumentException.class,
                () -> ToolProfileNegotiator.parseProfileScopeToken("profile:nope"));

        assertNull(ToolProfileNegotiator.baselineCapabilitiesForProfile(ToolProfile.FULL));
        Set<String> qcCaps = ToolProfileNegotiator.baselineCapabilitiesForProfile(ToolProfile.QC_ONLY);
        assertEquals(Set.of("ontology:read", "filesystem:project:read", "ontology:release"), qcCaps);

        Set<String> readOnlyCaps = ToolProfileNegotiator.baselineCapabilitiesForProfile(ToolProfile.READ_ONLY);
        assertTrue(readOnlyCaps.contains("external-terms:read"));
        assertFalse(readOnlyCaps.contains("network:access"));
        assertFalse(readOnlyCaps.contains("ontology:curate"));
    }
}
