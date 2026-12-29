package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.semanticweb.owlapi.model.IRI;

/**
 * Single source of truth for standard SWRL, SWRLA, SQWRL, and SWRLAPI extended built-in
 * vocabulary prefixes and namespaces.
 */
public final class SwrlVocabulary {

    public static final String SWRL_NS = "http://www.w3.org/2003/11/swrl#";
    public static final String SWRLA_NS = "http://swrl.stanford.edu/ontologies/3.3/swrla.owl#";
    public static final String SWRLB_NS = "http://www.w3.org/2003/11/swrlb#";
    public static final String SQWRL_NS = "http://sqwrl.stanford.edu/ontologies/built-ins/3.4/sqwrl.owl#";
    public static final String TEMPORAL_NS = "http://swrl.stanford.edu/ontologies/built-ins/3.3/temporal.owl#";
    public static final String SWRLM_NS = "http://swrl.stanford.edu/ontologies/built-ins/3.4/swrlm.owl#";
    public static final String SWRLX_NS = "http://swrl.stanford.edu/ontologies/built-ins/3.3/swrlx.owl#";
    public static final String TBOX_NS = "http://swrl.stanford.edu/ontologies/built-ins/5.0.0/tbox.owl#";
    public static final String ABOX_NS = "http://swrl.stanford.edu/ontologies/built-ins/5.0.0/abox.owl#";
    public static final String RBOX_NS = "http://swrl.stanford.edu/ontologies/built-ins/5.0.0/rbox.owl#";

    /** Standard SWRLTab annotation property controlling whether a rule is active in SWRLTab. */
    public static final IRI SWRLA_IS_RULE_ENABLED = IRI.create(SWRLA_NS + "isRuleEnabled");

    /** Built-in library prefixes to namespaces (ordered deterministically). */
    public static final Map<String, String> BUILTIN_PREFIXES;

    /** All SWRL-related well-known prefixes (including {@code swrl} and {@code swrla}). */
    public static final Map<String, String> ALL_PREFIXES;

    static {
        Map<String, String> builtins = new LinkedHashMap<>();
        builtins.put("swrlb", SWRLB_NS);
        builtins.put("sqwrl", SQWRL_NS);
        builtins.put("temporal", TEMPORAL_NS);
        builtins.put("swrlm", SWRLM_NS);
        builtins.put("swrlx", SWRLX_NS);
        builtins.put("tbox", TBOX_NS);
        builtins.put("abox", ABOX_NS);
        builtins.put("rbox", RBOX_NS);
        BUILTIN_PREFIXES = Collections.unmodifiableMap(builtins);

        Map<String, String> all = new LinkedHashMap<>();
        all.put("swrl", SWRL_NS);
        all.put("swrla", SWRLA_NS);
        all.putAll(builtins);
        ALL_PREFIXES = Collections.unmodifiableMap(all);
    }

    private SwrlVocabulary() {
    }

    /** True when {@code iri} starts with one of the standard SWRLAPI built-in library namespaces. */
    public static boolean isBuiltInNamespace(String iri) {
        if (iri == null || iri.isBlank()) {
            return false;
        }
        String clean = stripAngleBrackets(iri);
        for (String ns : BUILTIN_PREFIXES.values()) {
            if (clean.startsWith(ns)) {
                return true;
            }
        }
        return false;
    }

    /** True when {@code pred} has the CURIE form {@code prefix:local} for a standard built-in prefix. */
    public static boolean hasBuiltInPrefix(String pred) {
        if (pred == null || pred.isBlank()) {
            return false;
        }
        String clean = stripAngleBrackets(pred);
        int colon = clean.indexOf(':');
        if (colon <= 0 || colon == clean.length() - 1) {
            return false;
        }
        String local = clean.substring(colon + 1);
        if (local.startsWith("//") || local.indexOf(' ') >= 0) {
            return false;
        }
        String prefix = clean.substring(0, colon).toLowerCase(Locale.ROOT);
        return BUILTIN_PREFIXES.containsKey(prefix);
    }

    /** Expand a well-known SWRL/SWRLA/built-in CURIE, or return {@code null} when unrecognized. */
    public static IRI expandWellKnownCurie(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String clean = stripAngleBrackets(ref);
        int colon = clean.indexOf(':');
        if (colon <= 0 || colon == clean.length() - 1) {
            return null;
        }
        String local = clean.substring(colon + 1);
        if (local.startsWith("//") || local.indexOf(' ') >= 0) {
            return null;
        }
        String prefix = clean.substring(0, colon).toLowerCase(Locale.ROOT);
        String ns = ALL_PREFIXES.get(prefix);
        return ns == null ? null : IRI.create(ns + local);
    }

    /** Render a built-in IRI using its standard prefix (e.g. {@code temporal:add}), or short form. */
    public static String renderBuiltIn(IRI builtin) {
        if (builtin == null) {
            return "";
        }
        String s = builtin.toString();
        for (Map.Entry<String, String> entry : BUILTIN_PREFIXES.entrySet()) {
            if (s.startsWith(entry.getValue())) {
                return entry.getKey() + ":" + s.substring(entry.getValue().length());
            }
        }
        String frag = builtin.getFragment();
        if (frag != null && !frag.isEmpty()) {
            return frag;
        }
        int slash = s.lastIndexOf('/');
        return slash >= 0 && slash < s.length() - 1 ? s.substring(slash + 1) : s;
    }

    /** Return the prefix name for a built-in IRI, or {@code "custom"} when outside standard libraries. */
    public static String builtInPrefixOf(IRI builtin) {
        if (builtin == null) {
            return "custom";
        }
        String s = builtin.toString();
        for (Map.Entry<String, String> entry : BUILTIN_PREFIXES.entrySet()) {
            if (s.startsWith(entry.getValue())) {
                return entry.getKey();
            }
        }
        return "custom";
    }

    private static String stripAngleBrackets(String value) {
        String s = value.trim();
        return s.startsWith("<") && s.endsWith(">") && s.length() > 2
                ? s.substring(1, s.length() - 1).trim()
                : s;
    }
}
