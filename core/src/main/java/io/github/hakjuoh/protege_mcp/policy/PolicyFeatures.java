package io.github.hakjuoh.protege_mcp.policy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of the plugin version in which each policy feature (a dotted authored path) first became
 * available. A policy's {@code plugin_version} range must not reach below the {@code since} version of any
 * feature it uses, otherwise an older plugin would accept the file and mis-handle the feature; the loader
 * reports {@code policy_feature_requires_newer_version} for that case.
 *
 * <p>Adding or changing a policy feature means adding or updating its row here (a test pins that every
 * top-level schema property has a row) and then raising the {@code since} of that row. Policies written
 * by the Assistant against a newer plugin raise their own {@code plugin_version} lower bound to match, for
 * example {@code ">=0.9.0"} becomes {@code ">=0.9.1"}, or an upper bound / exact pin
 * ({@code ">=0.9.0 <0.9.1"}, {@code "=0.9.0"}) is used when a change is not forward-compatible.
 * Entries may name nested paths ({@code "validation.provider_evidence"}) once they need their own
 * introduction version.
 */
public final class PolicyFeatures {
    /** The version from which the whole policy surface exists; the baseline of this registry. */
    public static final String BASELINE = "0.9.0";

    private static final Map<String, String> SINCE = new LinkedHashMap<>();

    static {
        for (String key : new String[] {
            "plugin_version", "project_id", "root_ontology", "project_root", "workspace", "interoperability",
            "prefixes", "entity_search", "filesystem", "audit", "network", "modules", "reasoning",
            "annotations", "iri_policy", "lifecycle", "imports", "validation", "external_terms",
            "mappings", "jobs", "materialization", "grounding_signals", "release"}) {
            SINCE.put(key, BASELINE);
        }
    }

    private PolicyFeatures() {
    }

    /** Every registered feature path with its introduction version, in registration order. */
    public static Map<String, String> all() {
        return java.util.Collections.unmodifiableMap(SINCE);
    }

    /** The introduction version of a feature path, or {@code null} when it is not registered. */
    public static String since(String path) {
        return SINCE.get(path);
    }

    /**
     * Issues for each authored feature whose introduction version lies above the lower bound of the
     * policy's declared range. Unregistered paths are ignored (the schema already rejects unknown keys).
     */
    static List<PolicyIssue> versionIssues(Map<String, Object> authored, PolicyVersionRange range) {
        List<PolicyIssue> issues = new ArrayList<>();
        for (Map.Entry<String, String> feature : SINCE.entrySet()) {
            if (!isAuthored(authored, feature.getKey())) continue;
            if (!range.lowerBoundAtLeast(feature.getValue())) {
                issues.add(new PolicyIssue("warning", "policy_feature_requires_newer_version",
                        feature.getKey(), "'" + feature.getKey() + "' is available from plugin version "
                                + feature.getValue() + "; raise the policy version to \">="
                                + feature.getValue() + "\" or later."));
            }
        }
        return issues;
    }

    private static boolean isAuthored(Map<String, Object> authored, String path) {
        Object current = authored;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map) || !map.containsKey(part)) return false;
            current = map.get(part);
        }
        return true;
    }
}
