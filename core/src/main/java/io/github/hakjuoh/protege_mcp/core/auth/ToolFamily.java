package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Cohesive semantic tool families (SSOT) grouping {@link BuiltInTool} declarations by domain
 * intent rather than flat raw-string lists.
 */
public enum ToolFamily {
    ONTOLOGY_INSPECT(
            "ontology_inspect",
            "Read-only ontology structure, entity lookup, context, and revision inspection"),
    ENTITY_AUTHORING(
            "entity_authoring",
            "Create, label, annotate, deprecate, move, rename, and delete ontology entities"),
    AXIOM_AND_CHANGE_SETS(
            "axiom_and_change_sets",
            "Axiom edits, batch changes, undo/redo, and transactional ChangeSet preview/commit"),
    BULK_REFACTOR(
            "bulk_refactor",
            "Bulk entity renaming, OWL axiom refactorings, and annotation normalization"),
    WORKSPACE_DOCUMENTS(
            "workspace_documents",
            "Load, create, save, gather, merge, transfer, close ontologies and extract modules"),
    IMPORT_AND_CATALOG(
            "import_and_catalog",
            "Ontology ID, prefixes, imports, import locks, and XML catalog management"),
    REASONING_READ(
            "reasoning_read",
            "Reasoner execution, classification queries, explanations, and DL queries"),
    REASONING_ADMIN(
            "reasoning_admin",
            "Reasoner selection and inference materialization"),
    SPARQL(
            "sparql",
            "SPARQL schema discovery, validation, and read queries"),
    RULES(
            "rules",
            "SWRL rule listing, authoring, removal, and validation"),
    QUALITY_AND_DIFF(
            "quality_and_diff",
            "Ontology validation, governance, SHACL, competency questions, diffs, and change impact"),
    PROJECT_POLICY_AND_QC(
            "project_policy_and_qc",
            "Project policy, offline QC suites, and release gates"),
    MAPPINGS(
            "mappings",
            "SSSOM mapping CRUD, validation, import/export, extraction, and triage"),
    TEMPLATES(
            "templates",
            "Format-agnostic bidirectional ontology template export, inspection, verification, and preview"),
    EXTERNAL_TERMS(
            "external_terms",
            "External terminology search, inspection, reuse proposals, and acceptance"),
    JOBS_AND_RELEASE(
            "jobs_and_release",
            "Async jobs, release bundling, audit logs, and grounding signal export"),
    INTERACTION_AND_SURFACE(
            "interaction_and_surface",
            "Interactive user choices and headless capability inspection");

    private final String id;
    private final String description;

    ToolFamily(String id, String description) {
        this.id = id;
        this.description = description;
    }

    public String id() {
        return id;
    }

    public String description() {
        return description;
    }

    /** Parse a family identifier case-insensitively, failing closed on unknown values. */
    public static ToolFamily parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Tool family is required.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (ToolFamily family : values()) {
            if (family.id.equals(normalized)) {
                return family;
            }
        }
        throw new IllegalArgumentException("Unknown tool family '" + raw + "'.");
    }

    /** All {@link BuiltInTool} entries belonging to this family. */
    public Set<BuiltInTool> tools() {
        EnumSet<BuiltInTool> matching = EnumSet.noneOf(BuiltInTool.class);
        for (BuiltInTool tool : BuiltInTool.values()) {
            if (tool.family() == this) {
                matching.add(tool);
            }
        }
        return Collections.unmodifiableSet(matching);
    }

    /** Wire names of all {@link BuiltInTool} entries belonging to this family. */
    public Set<String> toolNames() {
        Set<String> names = new LinkedHashSet<>();
        for (BuiltInTool tool : BuiltInTool.values()) {
            if (tool.family() == this) {
                names.add(tool.wireName());
            }
        }
        return Collections.unmodifiableSet(names);
    }
}
