package io.github.hakjuoh.protege_mcp.reasoner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure structured factual capability summaries derived from {@link ReasonerCapabilityReport},
 * shared by both live Protégé and headless {@code list_reasoners} responses so callers can compare
 * available reasoners against OWL 2 profile conformance before switching.
 */
public final class ReasonerCapabilitySummaries {

    private ReasonerCapabilitySummaries() {
    }

    public static Map<String, Object> summarize(ReasonerCapabilityReport report) {
        if (report == null) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profile_status", report.profileStatus());
        out.put("owl_profiles_supported", supportedOwlProfiles(report));
        out.put("consistency_supported", report.owlStatus("consistency").value());
        out.put("satisfiability_supported", report.owlStatus("satisfiability").value());
        out.put("property_chains_supported", report.owlStatus("property_chains").value());
        out.put("swrl_supported", report.ruleStatus("swrl_rules").value());
        out.put("swrl_builtins_supported", report.ruleStatus("swrl_builtins").value());
        out.put("incremental_reasoning", report.owlStatus("incremental_reasoning").value());
        return out;
    }

    private static List<String> supportedOwlProfiles(ReasonerCapabilityReport report) {
        List<String> profiles = new ArrayList<>();
        if (report.owlStatus("owl2_el") == CapabilityStatus.SUPPORTED) profiles.add("EL");
        if (report.owlStatus("owl2_ql") == CapabilityStatus.SUPPORTED) profiles.add("QL");
        if (report.owlStatus("owl2_rl") == CapabilityStatus.SUPPORTED) profiles.add("RL");
        if (report.owlStatus("owl2_dl") == CapabilityStatus.SUPPORTED) profiles.add("DL");
        return List.copyOf(profiles);
    }
}
