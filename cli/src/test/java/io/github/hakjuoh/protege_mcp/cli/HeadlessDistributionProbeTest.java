package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.reasoner.BufferingMode;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerIdentity;

class HeadlessDistributionProbeTest {

    private static final String CUSTOM_DIGEST =
            "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final ReasonerCapabilityRegistry REGISTRY = new ReasonerCapabilityRegistry();

    private static ReasonerIdentity baseIdentity() {
        return ReasonerIdentity.capture(
                ReasonerFactory.class.getName(), "HermiT", new ReasonerFactory(),
                new SimpleConfiguration(120_000L), BufferingMode.BUFFERING,
                "headless_distribution_probe");
    }

    private static ReasonerIdentity withCode(ReasonerIdentity base, int classCount, String codeDigest) {
        List<String> scopes = classCount == 0 ? List.of() : base.reviewedCodeScopes();
        return new ReasonerIdentity(
                base.factoryId(),
                base.factoryClass(),
                base.factoryBinaryDigest(),
                codeDigest,
                scopes,
                classCount,
                base.reasonerName(),
                base.implementationVersion(),
                base.configurationClass(),
                base.configurationBinaryDigest(),
                base.configurationProfile(),
                base.configurationDigest(),
                base.semanticConfigurationDigest(),
                base.timeoutMillis(),
                base.progressMonitorClass(),
                base.freshEntityPolicy(),
                base.individualNodeSetPolicy(),
                base.bufferingMode(),
                base.configurationSource());
    }

    @Test
    void upstreamReviewedVersionAcceptsPinnedFingerprintAndRejectsDrift() {
        ReasonerIdentity base = baseIdentity();
        String pinnedDigest = HeadlessDistributionProbe.REVIEWED_CODE_DIGESTS.iterator().next();
        ReasonerIdentity pinned = withCode(base, HeadlessDistributionProbe.REVIEWED_CLASS_COUNT, pinnedDigest);
        ReasonerCapabilityReport reviewedReport = REGISTRY.report(pinned);
        assertEquals("reviewed", reviewedReport.profileStatus());

        HeadlessDistributionProbe.ProfileCheck ok = HeadlessDistributionProbe.verifyShadedProfile(
                HeadlessDistributionProbe.UPSTREAM_REVIEWED_HERMIT_VERSION, pinned, reviewedReport);
        assertTrue(ok.reviewed());
        assertEquals(HeadlessDistributionProbe.REVIEWED_CLASS_COUNT, ok.classCount());

        ReasonerIdentity driftedCount = withCode(
                base, HeadlessDistributionProbe.REVIEWED_CLASS_COUNT + 1, pinnedDigest);
        assertThrows(IllegalStateException.class, () -> HeadlessDistributionProbe.verifyShadedProfile(
                HeadlessDistributionProbe.UPSTREAM_REVIEWED_HERMIT_VERSION,
                driftedCount, reviewedReport));

        ReasonerIdentity driftedDigest = withCode(
                base, HeadlessDistributionProbe.REVIEWED_CLASS_COUNT, CUSTOM_DIGEST);
        assertThrows(IllegalStateException.class, () -> HeadlessDistributionProbe.verifyShadedProfile(
                HeadlessDistributionProbe.UPSTREAM_REVIEWED_HERMIT_VERSION,
                driftedDigest, REGISTRY.report(driftedDigest)));
    }

    @Test
    void modifiedLocalRelinkVersionPassesAndReportsUnreviewedIdentity() {
        ReasonerIdentity base = baseIdentity();
        ReasonerIdentity modifiedIdentity = withCode(base, 3_125, CUSTOM_DIGEST);
        ReasonerCapabilityReport unknownReport = REGISTRY.report(modifiedIdentity);
        assertEquals("unknown", unknownReport.profileStatus());

        HeadlessDistributionProbe.ProfileCheck modified = HeadlessDistributionProbe.verifyShadedProfile(
                "1.3.8.431-local1", modifiedIdentity, unknownReport);
        assertFalse(modified.reviewed());
        assertEquals("unknown", modified.profileStatus());
        assertEquals(3_125, modified.classCount());
        assertEquals(CUSTOM_DIGEST, modified.codeDigest());

        ReasonerIdentity emptyCapture = withCode(base, 0, "unknown");
        assertThrows(IllegalStateException.class, () -> HeadlessDistributionProbe.verifyShadedProfile(
                "1.3.8.431-local1", emptyCapture, REGISTRY.report(emptyCapture)));
    }
}
