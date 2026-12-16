package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Named MCP tool-surface profiles filtering advertised and callable tools across live Protégé and
 * headless stdio servers (ADR 0010 decision 1). Composed from {@link ToolFamily} and
 * {@link BuiltInTool} SSOT declarations; unknown profile identifiers fail closed.
 */
public enum ToolProfile {
    FULL("full", EnumSet.noneOf(BuiltInTool.class)),
    AUTHORING("authoring", authoringTools()),
    QC_ONLY("qc-only", qcOnlyTools()),
    READ_ONLY("read-only", readOnlyTools());

    private final String id;
    private final Set<String> allowedTools;

    ToolProfile(String id, Set<BuiltInTool> allowedTools) {
        this.id = id;
        Set<String> wireNames = new LinkedHashSet<>(allowedTools.size());
        for (BuiltInTool tool : allowedTools) {
            wireNames.add(tool.wireName());
        }
        this.allowedTools = Collections.unmodifiableSet(wireNames);
    }

    /** Stable lowercase wire/CLI identifier ({@code full}, {@code authoring}, {@code qc-only}, {@code read-only}). */
    public String id() {
        return id;
    }

    /** Parse a required CLI/explicit profile identifier; blank or unrecognized values fail closed. */
    public static ToolProfile parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "Tool profile is required. Valid profiles: full, authoring, qc-only, read-only.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (ToolProfile profile : values()) {
            if (profile.id.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("Unknown tool profile '" + raw
                + "'. Valid profiles: full, authoring, qc-only, read-only.");
    }

    /**
     * Parse a stored config/preference profile value where blank/null defaults to {@link #FULL} for
     * upgrades, while any non-blank unknown value fails closed.
     */
    public static ToolProfile fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return FULL;
        }
        return parse(raw);
    }

    /** Whether {@code toolName} is permitted by this profile. */
    public boolean allows(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        return this == FULL || allowedTools.contains(toolName);
    }

    /** Explicit non-full allowlist, or an empty set for {@link #FULL}. */
    public Set<String> explicitAllowedTools() {
        return allowedTools;
    }

    private static Set<BuiltInTool> qcOnlyTools() {
        return union(
                ToolFamily.ONTOLOGY_INSPECT.tools(),
                ToolFamily.REASONING_READ.tools(),
                ToolFamily.SPARQL.tools(),
                without(ToolFamily.QUALITY_AND_DIFF.tools(),
                        BuiltInTool.ADD_COMPETENCY_QUESTION,
                        BuiltInTool.REMOVE_COMPETENCY_QUESTION),
                EnumSet.of(
                        BuiltInTool.GET_PROJECT_POLICY,
                        BuiltInTool.VALIDATE_PROJECT_POLICY,
                        BuiltInTool.RUN_PROJECT_QC,
                        BuiltInTool.RUN_QC_SUITE,
                        BuiltInTool.RUN_RELEASE_GATE,
                        BuiltInTool.INSPECT_IMPORTS,
                        BuiltInTool.VERIFY_IMPORT_LOCK,
                        BuiltInTool.VALIDATE_CATALOG,
                        BuiltInTool.SIMULATE_FRAMEWORK_MERGE,
                        BuiltInTool.LIST_MAPPINGS,
                        BuiltInTool.VALIDATE_MAPPINGS,
                        BuiltInTool.PREVIEW_MAPPING_TRIAGE,
                        BuiltInTool.PREVIEW_BRIDGE_MODULE,
                        BuiltInTool.INSPECT_ONTOLOGY_TEMPLATE,
                        BuiltInTool.VALIDATE_RULES,
                        BuiltInTool.GET_JOB,
                        BuiltInTool.LIST_JOBS,
                        BuiltInTool.GET_HEADLESS_CAPABILITIES));
    }

    private static Set<BuiltInTool> readOnlyTools() {
        return union(
                qcOnlyTools(),
                EnumSet.of(
                        BuiltInTool.PREVIEW_CHANGES,
                        BuiltInTool.ASK_USER_CHOICE,
                        BuiltInTool.FOCUS_ENTITY_IN_UI,
                        BuiltInTool.LIST_RULES,
                        BuiltInTool.SEARCH_EXTERNAL_TERMS,
                        BuiltInTool.INSPECT_EXTERNAL_TERM,
                        BuiltInTool.PROPOSE_TERM_REUSE));
    }

    private static Set<BuiltInTool> authoringTools() {
        return union(
                ToolFamily.ONTOLOGY_INSPECT.tools(),
                ToolFamily.ENTITY_AUTHORING.tools(),
                ToolFamily.AXIOM_AND_CHANGE_SETS.tools(),
                ToolFamily.BULK_REFACTOR.tools(),
                without(ToolFamily.REASONING_READ.tools(), BuiltInTool.GET_REASONER_CAPABILITIES),
                ToolFamily.SPARQL.tools(),
                ToolFamily.QUALITY_AND_DIFF.tools(),
                without(ToolFamily.MAPPINGS.tools(),
                        BuiltInTool.IMPORT_SSSOM,
                        BuiltInTool.EXPORT_SSSOM),
                ToolFamily.TEMPLATES.tools(),
                ToolFamily.EXTERNAL_TERMS.tools(),
                EnumSet.of(
                        BuiltInTool.SAVE_ONTOLOGY,
                        BuiltInTool.SET_PREFIX,
                        BuiltInTool.REMOVE_PREFIX,
                        BuiltInTool.ADD_ONTOLOGY_ANNOTATION,
                        BuiltInTool.REMOVE_ONTOLOGY_ANNOTATION,
                        BuiltInTool.SIMULATE_FRAMEWORK_MERGE,
                        BuiltInTool.SET_REASONER,
                        BuiltInTool.RUN_PROJECT_QC,
                        BuiltInTool.RUN_QC_SUITE,
                        BuiltInTool.SCAFFOLD_ABOX_FIXTURE,
                        BuiltInTool.ADD_TEST_SUITE,
                        BuiltInTool.ADD_CONFLICT_SUITE,
                        BuiltInTool.START_JOB,
                        BuiltInTool.GET_JOB,
                        BuiltInTool.CANCEL_JOB,
                        BuiltInTool.LIST_JOBS,
                        BuiltInTool.EXPORT_GROUNDING_SIGNALS,
                        BuiltInTool.ASK_USER_CHOICE,
                        BuiltInTool.FOCUS_ENTITY_IN_UI,
                        BuiltInTool.GET_HEADLESS_CAPABILITIES));
    }

    @SafeVarargs
    private static Set<BuiltInTool> union(Set<BuiltInTool>... sets) {
        EnumSet<BuiltInTool> combined = EnumSet.noneOf(BuiltInTool.class);
        for (Set<BuiltInTool> set : sets) {
            combined.addAll(set);
        }
        return Collections.unmodifiableSet(combined);
    }

    private static Set<BuiltInTool> without(Set<BuiltInTool> base, BuiltInTool... excluded) {
        EnumSet<BuiltInTool> copy = EnumSet.copyOf(base);
        for (BuiltInTool tool : excluded) {
            copy.remove(tool);
        }
        return Collections.unmodifiableSet(copy);
    }
}
