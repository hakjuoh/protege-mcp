package io.github.hakjuoh.protege_mcp.reasoner;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared diagnostic helpers for translating low-level OWL reasoner exceptions (such as HermiT
 * rejecting non-OWL-2 datatypes like {@code rdf:JSON}) into actionable, ontology-agnostic errors.
 */
public final class ReasonerErrors {

    private static final Pattern QUOTED_DATATYPE = Pattern.compile(
            "[Dd]atatype\\s+'([^']+)'");

    private ReasonerErrors() {
    }

    /** Returns the non-OWL-2 datatype IRI if {@code cause} is a datatype-map rejection, else null. */
    public static String extractUnsupportedDatatype(Throwable cause) {
        Throwable cur = cause;
        int depth = 0;
        while (cur != null && depth++ < 16) {
            String msg = cur.getMessage();
            if (msg != null && (msg.contains("OWL 2 datatype map")
                    || msg.contains("UnsupportedDatatype")
                    || cur.getClass().getSimpleName().contains("UnsupportedDatatype"))) {
                Matcher m = QUOTED_DATATYPE.matcher(msg);
                return m.find() ? m.group(1) : "unknown";
            }
            cur = cur.getCause();
        }
        return null;
    }

    /** Formats a reasoner failure with explicit guidance when caused by an unsupported datatype. */
    public static String formatMessage(String prefix, Throwable cause) {
        String unsupportedDt = extractUnsupportedDatatype(cause);
        if (unsupportedDt != null) {
            return prefix + ": the selected reasoner rejects datatype '" + unsupportedDt
                    + "' because it is outside the standard OWL 2 datatype map. "
                    + "In Protégé Desktop, switch reasoners with set_reasoner (e.g. ELK or Pellet); "
                    + "in headless mode (bundled HermiT), read-only SPARQL and structural tools remain available.";
        }
        String raw = cause == null ? null : cause.getMessage();
        String detail = (raw == null || raw.isBlank())
                ? (cause == null ? "unknown reasoner error" : cause.getClass().getSimpleName())
                : raw;
        return prefix + ": " + detail;
    }

    /** Optional structured details map when {@code cause} is an unsupported-datatype rejection. */
    public static Map<String, Object> detailsFor(Throwable cause) {
        String unsupportedDt = extractUnsupportedDatatype(cause);
        if (unsupportedDt == null) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error_kind", "unsupported_datatype");
        out.put("unsupported_datatype", unsupportedDt);
        out.put("reasoner_limitation", "owl2_datatype_map");
        return out;
    }
}
