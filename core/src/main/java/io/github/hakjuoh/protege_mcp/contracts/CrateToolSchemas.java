package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boundedEnum;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.described;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integer;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableString;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.stringWithDesc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Strict input/output JSON Schemas for general-purpose RO-Crate inspection, authoring/packaging,
 * and multi-layer validation ({@code inspect_crate}, {@code manage_crate}, {@code validate_crate}).
 */
public final class CrateToolSchemas {

    public static final String TOOL_INSPECT_CRATE = "inspect_crate";
    public static final String TOOL_MANAGE_CRATE = "manage_crate";
    public static final String TOOL_VALIDATE_CRATE = "validate_crate";

    public static final Set<String> NAMES = Set.of(
            TOOL_INSPECT_CRATE, TOOL_MANAGE_CRATE, TOOL_VALIDATE_CRATE);

    private CrateToolSchemas() {
    }

    public static String description(String name) {
        return switch (name) {
            case TOOL_INSPECT_CRATE ->
                    "Inspect an existing RO-Crate (rocrate) from a local directory, metadata "
                            + "JSON/JSONLD file, .zip/.crate.zip archive, or RFC 8493 BagIt-ZIP "
                            + "archive. Returns RO-Crate version, root Dataset metadata (including "
                            + "author/publisher), detached/non-root status, @context entries, "
                            + "declared profiles, entity type counts, local/directory/remote Data "
                            + "Entities with presence checks, provenance Actions, ontology "
                            + "summaries, optional filtered @graph entities, and drift against the "
                            + "active ontology when the crate tracks an ontology snapshot. Strictly "
                            + "read-only and works with or without project.yaml.";
            case TOOL_MANAGE_CRATE ->
                    "Create, iteratively update, enrich from OWL ontologies, preview, persist, and "
                            + "optionally package any RO-Crate (rocrate) 1.0-1.3 archive (plain "
                            + ".zip or RFC 8493 bagit-zip) independently of project.yaml. Supports "
                            + "arbitrary @context extensions (external URLs, prefix maps, inline "
                            + "terms), multiple declared profiles, arbitrary mainEntity and root "
                            + "@id/types (including detached/OCFL/ARK crates), open @graph entity "
                            + "upsert/remove CRUD, local files and recursive nested directory "
                            + "Dataset trees with per-path role metadata and automatic SHA-256 "
                            + "digests, remote Data Entities, OWL vocabulary -> @context binding, "
                            + "optional Ontology Project/Release packaging overlay (with QC reuse/"
                            + "run/skip), and OWL ABox or SPARQL CONSTRUCT -> @graph projection. "
                            + "Execution order: @context/vocabulary binding -> profiles -> "
                            + "ontology_overlay -> project_abox -> upsert_entities -> attach_paths "
                            + "-> root_properties/main_entity (so explicit caller overrides always "
                            + "win). Preview by default (write=false); write=true persists metadata "
                            + "and universal HTML preview atomically after self-validation.";
            case TOOL_VALIDATE_CRATE ->
                    "Validate a RO-Crate (rocrate) directory, metadata JSON/JSONLD file, .zip, or "
                            + "RFC 8493 BagIt-ZIP offline across composable layers: (1) RO-Crate "
                            + "1.0-1.3 base specification and reference integrity, (2) local file/"
                            + "directory existence, SHA-256 digest verification, and BagIt manifest "
                            + "verification (skipping remote URI entities), (3) optional SHACL "
                            + "profile validation over the offline-expanded RDF graph for any "
                            + "community or custom profile, (4) optional active OWL ontology term "
                            + "declaration verification, and (5) optional Ontology Project profile "
                            + "verification. Strictly read-only.";
            default -> throw new IllegalArgumentException("Unknown crate tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        return switch (name) {
            case TOOL_INSPECT_CRATE -> inspectInput();
            case TOOL_MANAGE_CRATE -> manageInput();
            case TOOL_VALIDATE_CRATE -> validateInput();
            default -> throw new IllegalArgumentException("Unknown crate tool: " + name);
        };
    }

    public static Map<String, Object> output(String name) {
        return switch (name) {
            case TOOL_INSPECT_CRATE -> inspectOutput();
            case TOOL_MANAGE_CRATE -> manageOutput();
            case TOOL_VALIDATE_CRATE -> validateOutput();
            default -> throw new IllegalArgumentException("Unknown crate tool: " + name);
        };
    }

    // ---- Input schemas ----

    private static Map<String, Object> inspectInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("crate_path", stringWithDesc(1, 4096,
                "Optional path to a crate root directory, ro-crate-metadata.json/.jsonld file, "
                        + ".zip/.crate.zip, or BagIt-ZIP archive. Defaults to the discovered "
                        + "project root or active ontology directory."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional explicit local project.yaml used only to resolve a default crate root "
                        + "when crate_path is omitted."));
        p.put("include_graph", bool(
                "When true, include matching @graph entities under 'entities' (bounded by limit; "
                        + "default false)."));
        p.put("entity_ids", arrayWithDesc(string(1, 4096), 500,
                "Optional list of specific @id values to return in full under 'entities'."));
        p.put("entity_type", stringWithDesc(1, 256,
                "Optional @type value filter for returned 'entities'."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum number of data entities and @graph entities returned (default 100)."));
        return object(p, List.of());
    }

    private static Map<String, Object> manageInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("crate_path", stringWithDesc(1, 4096,
                "Optional crate root directory (or metadata file path whose parent is the crate "
                        + "root). Defaults to the discovered project root or active ontology "
                        + "directory; works without project.yaml."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional local project.yaml overlay supplying defaults and QC configuration when "
                        + "ontology_overlay is used."));
        p.put("mode", boundedEnum(List.of("upsert", "replace"),
                "Authoring mode: 'upsert' (default) loads and updates an existing crate in place "
                        + "(or creates a new one if absent); 'replace' starts from a fresh crate."));
        p.put("ro_crate_version", boundedEnum(List.of("1.0", "1.1", "1.2", "1.3"),
                "RO-Crate specification version (default preserves existing crate version, or '1.2' "
                        + "for new crates)."));
        p.put("root_id", stringWithDesc(1, 2048,
                "Root Dataset @id (default './'). Supports detached, OCFL, ARCP, ARK, or URI-rooted "
                        + "crates such as 'arcp://...', 'ark:...', or 'https://...'."));
        p.put("root_types", arrayWithDesc(string(1, 256), 16,
                "Root Dataset @type list (always includes 'Dataset'; e.g. ['Dataset', "
                        + "'RepositoryCollection'])."));
        p.put("created_at", stringWithDesc(1, 128,
                "Optional ISO-8601 date or UTC timestamp stamped as datePublished (defaults to "
                        + "today UTC for new crates)."));
        p.put("add_contexts", arrayWithDesc(contextEntrySchema(), 64,
                "External context URLs or inline JSON-LD prefix/term mapping objects to add to "
                        + "@context (e.g. workflow-run context, Bioschemas terms, @vocab)."));
        p.put("remove_contexts", arrayWithDesc(string(1, 2048), 64,
                "Context URLs or inline @context keys to remove (the active normative RO-Crate "
                        + "context is preserved)."));
        p.put("profiles", arrayWithDesc(profileSpecSchema(), 64,
                "Profile declarations to add to root conformsTo and materialize as contextual "
                        + "Profile/CreativeWork entities."));
        p.put("replace_profiles", bool(
                "When true, clear existing root conformsTo profiles before applying 'profiles' "
                        + "(default false)."));
        p.put("main_entity", described(nullableString(1, 4096),
                "Optional root mainEntity @id (e.g. workflow file, remote workflow URI, or ontology "
                        + "artifact). Pass null to clear mainEntity."));
        p.put("root_properties", described(openJsonObject(),
                "Arbitrary JSON-LD properties to set on the root Dataset (name, description, "
                        + "license, author, creator, publisher, keywords, additionalType, mentions, "
                        + "sourceOrganization, spatialCoverage, etc.). Keys are replaced per-key "
                        + "(including array properties such as mentions/hasPart, so include "
                        + "existing array items when updating in upsert mode); null removes a key. "
                        + "Applied after ontology_overlay so caller values always win."));
        p.put("upsert_entities", arrayWithDesc(entityObjectSchema(), 2000,
                "Open @graph entity objects (each with @id and @type plus arbitrary properties) to "
                        + "insert or update. Applied after ontology_overlay and project_abox so "
                        + "explicit caller multi-@type and properties always win."));
        p.put("merge_entities", bool(
                "When true (default), upsert_entities merges per-key into existing entities by "
                        + "@id (replacing each supplied key including arrays; null removes a key); "
                        + "when false, replaces each matching entity wholesale."));
        p.put("remove_entities", arrayWithDesc(string(1, 4096), 2000,
                "List of @id values to remove from @graph (descriptor and root Dataset are never "
                        + "removed)."));
        p.put("prune_references", bool(
                "When true (default), remove references to removed @ids from hasPart, mentions, "
                        + "and mainEntity."));
        p.put("attach_paths", arrayWithDesc(attachPathItemSchema(), 1000,
                "Local files, nested directories (Dataset), or remote URI Data Entities to attach. "
                        + "Accepts plain path strings or structured objects with per-path role "
                        + "metadata, recursive directory scanning, and parent_dataset_id. Local "
                        + "files automatically receive contentSize and SHA-256 via wfrun:sha256 "
                        + "(adding the wfrun: prefix to @context unless 'sha256' is already "
                        + "defined in @context)."));

        // OWL <-> RO-Crate bridge options
        p.put("bind_ontology_vocabulary", described(
                Map.of("anyOf", List.of(boolType(), vocabBindingOptionsSchema())),
                "Bind declared prefixes (and optionally class/property local terms) from the active "
                        + "OWL ontology into @context. Pass true or an options object."));
        p.put("ontology_overlay", described(
                Map.of("anyOf", List.of(boolType(), ontologyOverlayOptionsSchema())),
                "Apply the Ontology Project/Release packaging overlay (OWL header metadata, pmcp: "
                        + "metrics, imports DAG, bound modules, QC AssessAction) from the active "
                        + "ontology, with or without project.yaml. Pass true or an options object."));
        p.put("project_abox", described(aboxProjectionOptionsSchema(),
                "Project OWL ABox individuals (by IRI list, class_iri, or offline SPARQL CONSTRUCT) "
                        + "from the active ontology into flattened RO-Crate @graph entities."));

        // Persistence & archive packaging
        p.put("write", bool(
                "When false (default), preview only and write nothing. Pass true to atomically "
                        + "persist metadata and preview (and archive when archive_path is set) "
                        + "after self-validation."));
        p.put("write_preview", bool(
                "When true (default), generate and persist the universal ro-crate-preview.html "
                        + "entry point."));
        p.put("archive_path", stringWithDesc(1, 4096,
                "Optional crate-relative output .zip/.crate.zip path for deterministic archive "
                        + "packaging when write=true."));
        p.put("archive_format", boundedEnum(List.of("zip", "bagit-zip"),
                "Archive format when archive_path is set: 'zip' (default) or 'bagit-zip' "
                        + "(RFC 8493 BagIt RO-Crate)."));
        return object(p, List.of());
    }

    private static Map<String, Object> validateInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("crate_path", stringWithDesc(1, 4096,
                "Optional path to a crate root directory, ro-crate-metadata.json/.jsonld file, "
                        + ".zip/.crate.zip, or BagIt-ZIP archive. Defaults to the discovered "
                        + "project root or active ontology directory."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional local project.yaml for default crate resolution or Ontology Project "
                        + "profile checks."));
        p.put("ro_crate_version", boundedEnum(List.of("1.0", "1.1", "1.2", "1.3"),
                "Optional expected RO-Crate version override (auto-detected when omitted)."));
        p.put("strict_files", bool(
                "When true (default), verify local File/Dataset existence and SHA-256 checksums "
                        + "(remote URI entities are gracefully skipped)."));
        p.put("shacl_shapes", stringWithDesc(1, 2_000_000,
                "Optional inline Turtle/JSON-LD SHACL shapes for offline profile validation over "
                        + "the crate's expanded RDF graph."));
        p.put("shacl_shapes_path", stringWithDesc(1, 4096,
                "Optional local SHACL shapes file path for offline profile validation (e.g. WRROC, "
                        + "DataPLANT ARC, Five Safes, or custom profile shapes)."));
        p.put("check_ontology_terms", bool(
                "When true, check that @graph @type and property terms in active OWL ontology "
                        + "namespaces are declared in the active ontology (default false)."));
        p.put("include_ontology_imports", bool(
                "When true (default), include the active ontology's imports closure when "
                        + "check_ontology_terms=true."));
        p.put("check_project_profile", bool(
                "When true, also run strict Ontology Project RO-Crate Profile validation against "
                        + "the loaded project.yaml (default false)."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum number of SHACL findings to return (default 50)."));
        return object(p, List.of());
    }

    // ---- Shared nested input schemas ----

    private static Map<String, Object> contextEntrySchema() {
        return Map.of("anyOf", List.of(
                string(1, 2048),
                openJsonObject()));
    }

    private static Map<String, Object> profileSpecSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", string(1, 2048));
        p.put("name", string(1, 512));
        p.put("version", string(1, 128));
        p.put("description", string(1, 8192));
        p.put("types", array(string(1, 256), 16));
        return object(p, List.of("id"));
    }

    private static Map<String, Object> entityObjectSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("@id", string(1, 4096));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", p);
        schema.put("required", List.of("@id"));
        schema.put("additionalProperties", true);
        return schema;
    }

    private static Map<String, Object> attachPathItemSchema() {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("path", stringWithDesc(1, 4096,
                "Crate-relative file or directory path, or remote URI Data Entity."));
        obj.put("types", array(string(1, 256), 16));
        obj.put("name", string(1, 1024));
        obj.put("description", string(1, 16384));
        obj.put("encoding_format", string(1, 256));
        obj.put("additional_type", string(1, 512));
        obj.put("about", string(1, 4096));
        obj.put("conforms_to", string(1, 4096));
        obj.put("properties", openJsonObject());
        obj.put("recursive", bool("For directories, recursively add subdirectories and files as nested Datasets/Files (default false)."));
        obj.put("include_in_has_part", bool("Add to parent Dataset hasPart (default true)."));
        obj.put("parent_dataset_id", string(1, 4096));
        return Map.of("anyOf", List.of(
                string(1, 4096),
                object(obj, List.of("path"))));
    }

    private static Map<String, Object> vocabBindingOptionsSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("prefixes", array(string(1, 128), 256));
        p.put("include_imports", bool("Include prefixes/terms from the ontology imports closure (default false)."));
        p.put("include_terms", bool("Also bind non-standard OWL class/property local names into @context (default false)."));
        p.put("term_limit", integer(1, 1000));
        return object(p, List.of());
    }

    private static Map<String, Object> ontologyOverlayOptionsSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("enabled", bool("Enable ontology packaging overlay (default true when object is passed)."));
        p.put("root_artifact", string(1, 4096));
        p.put("profile", boundedEnum(List.of("project", "release", "none"),
                "Overlay profile mode: 'project' (default), 'release', or 'none' (metrics without declaring project profile)."));
        p.put("set_main_entity", bool("Set root mainEntity to root_artifact if not already set (default true)."));
        p.put("qc_mode", boundedEnum(List.of("auto", "run", "skip"),
                "QC handling mode: 'auto' (reuse fresh session QC or pause when policy loaded), 'run' (requires a loaded .protege-mcp/project.yaml policy), or 'skip' (default 'skip' without policy, 'auto' with policy)."));
        p.put("description", string(1, 16384));
        p.put("module_descriptions", Map.of("type", "object",
                "additionalProperties", string(1, 16384)));
        p.put("override_descriptions", bool("Override ontology/policy descriptions with caller descriptions (default false)."));
        p.put("metadata", described(overlayMetadataFallbackSchema(),
                "Optional fallback metadata consulted ONLY when the corresponding annotation is "
                        + "absent from the active OWL ontology header (keys: title, description, "
                        + "version, license, creator, publisher, maintainer, keywords, url, "
                        + "contact_point, doi, citation, funder, is_based_on, same_as). To "
                        + "override values already present in the OWL header, pass root_properties "
                        + "or upsert_entities instead."));
        return object(p, List.of());
    }

    private static Map<String, Object> overlayMetadataFallbackSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("title", string(1, 1024));
        p.put("description", string(1, 16384));
        p.put("version", string(1, 256));
        p.put("license", Map.of("anyOf", List.of(string(1, 2048), openJsonObject())));
        p.put("creator", openJsonValue());
        p.put("publisher", openJsonValue());
        p.put("maintainer", openJsonValue());
        p.put("keywords", Map.of("anyOf", List.of(string(1, 1024), array(string(1, 256), 256))));
        p.put("url", string(1, 2048));
        p.put("contact_point", Map.of("anyOf", List.of(string(1, 2048), openJsonObject())));
        p.put("doi", string(1, 512));
        p.put("citation", openJsonValue());
        p.put("funder", openJsonValue());
        p.put("is_based_on", Map.of("anyOf", List.of(string(1, 2048), array(string(1, 2048), 256))));
        p.put("same_as", Map.of("anyOf", List.of(string(1, 2048), array(string(1, 2048), 256))));
        return object(p, List.of());
    }

    private static Map<String, Object> aboxProjectionOptionsSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("individuals", array(string(1, 4096), 2000));
        p.put("class_iri", string(1, 4096));
        p.put("sparql_construct", string(1, 65536));
        p.put("include_imports", bool("Query/project across the ontology imports closure (default false)."));
        p.put("link_to_root", boundedEnum(List.of("mentions", "hasPart", "none"),
                "How to link projected entities from the root Dataset (default 'mentions')."));
        p.put("limit", integer(1, 2000));
        return object(p, List.of());
    }

    // ---- Output schemas ----

    private static Map<String, Object> inspectOutput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("found", boolType());
        p.put("source_type", string(1, 64));
        p.put("crate_path", string(1, 4096));
        p.put("crate_root", string(1, 4096));
        p.put("metadata_path", string(1, 4096));
        p.put("ro_crate_version", string(1, 32));
        p.put("root_id", string(1, 4096));
        p.put("detached", boolType());
        p.put("context", array(jsonValue(3), 512));
        p.put("profiles", array(jsonObjectMap(2), 256));
        p.put("root", jsonObjectMap(3));
        p.put("main_entities", array(string(1, 4096), 64));
        p.put("entity_count", integer(0, 100_000));
        p.put("duplicate_id_count", integer(0, 100_000));
        p.put("missing_id_count", integer(0, 100_000));
        p.put("entity_type_counts", Map.of("type", "object",
                "additionalProperties", integer(0, 100_000)));
        p.put("data_entities", array(jsonObjectMap(2), 1000));
        p.put("actions", array(jsonObjectMap(2), 1000));
        p.put("ontologies", array(jsonObjectMap(2), 500));
        p.put("entities", array(jsonObjectMap(4), 1000));
        p.put("entities_truncated", boolType());
        p.put("drift", jsonObjectMap(2));
        p.put("warnings", array(findingSchema(), 500));
        return object(p, List.of("found", "source_type", "crate_path", "entity_count", "warnings"));
    }

    private static Map<String, Object> manageOutput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("valid", boolType());
        p.put("ro_crate_version", string(1, 32));
        p.put("root_id", string(1, 4096));
        p.put("detached", boolType());
        p.put("crate_root", string(1, 4096));
        p.put("metadata_path", string(1, 4096));
        p.put("profiles", array(string(1, 4096), 256));
        p.put("entity_count", integer(0, 100_000));
        p.put("attached_count", integer(0, 100_000));
        p.put("metadata", jsonObjectMap(4));
        p.put("bound_prefixes", Map.of("type", "object",
                "additionalProperties", string(1, 4096)));
        p.put("bound_terms", Map.of("type", "object",
                "additionalProperties", string(1, 4096)));
        p.put("projected_entity_count", integer(0, 100_000));
        p.put("projected_entity_ids", array(string(1, 4096), 2000));
        p.put("projection_truncated", boolType());
        p.put("snapshot_hash", string(1, 256));
        p.put("qc_status", string(1, 64));
        p.put("qc_source", string(1, 64));
        p.put("qc_decision_required", boolType());
        p.put("review_required", boolType());
        p.put("qc_cache_state", jsonObjectMap(2));
        p.put("available_qc_modes", array(string(1, 32), 8));
        p.put("metadata_gaps", array(jsonObjectMap(2), 500));
        p.put("validation_issues", array(findingSchema(), 500));
        p.put("warnings", array(findingSchema(), 500));
        p.put("file_integrity", fileIntegritySchema());
        p.put("wrote", boolType());
        p.put("written", array(string(1, 4096), 16));
        p.put("archive", archiveResultSchema());
        p.put("archive_preview", archivePreviewSchema());
        return object(p, List.of("valid", "ro_crate_version", "root_id", "detached",
                "crate_root", "metadata_path", "profiles", "entity_count", "attached_count",
                "metadata", "file_integrity", "wrote"));
    }

    private static Map<String, Object> validateOutput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("valid", boolType());
        p.put("source_type", string(1, 64));
        p.put("crate_path", string(1, 4096));
        p.put("ro_crate_version", string(1, 32));
        p.put("root_id", string(1, 4096));
        p.put("detached", boolType());
        p.put("profiles", array(string(1, 4096), 256));
        p.put("base_validation", baseValidationSchema());
        p.put("file_integrity", fileIntegritySchema());
        p.put("shacl_validation", shaclValidationSchema());
        p.put("ontology_validation", ontologyValidationSchema());
        p.put("project_profile_validation", jsonObjectMap(3));
        p.put("warnings", array(findingSchema(), 500));
        p.put("review_required", boolType());
        return object(p, List.of("valid", "source_type", "crate_path", "ro_crate_version",
                "root_id", "detached", "profiles", "base_validation", "file_integrity",
                "shacl_validation", "ontology_validation", "warnings", "review_required"));
    }

    private static Map<String, Object> findingSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("severity", string(1, 32));
        p.put("code", string(1, 128));
        p.put("path", string(0, 4096));
        p.put("message", string(1, 8192));
        return object(p, List.of("severity", "code", "path", "message"));
    }

    private static Map<String, Object> baseValidationSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("valid", boolType());
        p.put("issue_count", integer(0, 100_000));
        p.put("issues", array(findingSchema(), 1000));
        return object(p, List.of("valid", "issue_count", "issues"));
    }

    private static Map<String, Object> fileIntegritySchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("checked", boolType());
        p.put("checked_files", integer(0, 100_000));
        p.put("directories", integer(0, 100_000));
        p.put("remote_entities", integer(0, 100_000));
        p.put("missing_files", array(string(1, 4096), 1000));
        p.put("checksum_mismatches", array(string(1, 4096), 1000));
        p.put("bagit_verified", boolType());
        return object(p, List.of("checked", "checked_files", "directories", "remote_entities",
                "missing_files", "checksum_mismatches"));
    }

    private static Map<String, Object> shaclValidationSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("ran", boolType());
        p.put("conforms", boolType());
        p.put("violation_count", integer(0, 100_000));
        p.put("warning_count", integer(0, 100_000));
        p.put("findings", array(jsonObjectMap(2), 1000));
        p.put("error", string(1, 8192));
        return object(p, List.of("ran", "conforms", "violation_count", "warning_count", "findings"));
    }

    private static Map<String, Object> ontologyValidationSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("ran", boolType());
        p.put("valid", boolType());
        p.put("checked_term_count", integer(0, 100_000));
        p.put("undeclared_terms", array(string(1, 4096), 1000));
        p.put("issues", array(jsonObjectMap(2), 1000));
        return object(p, List.of("ran", "valid", "checked_term_count", "undeclared_terms", "issues"));
    }

    private static Map<String, Object> archiveResultSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("path", string(1, 4096));
        p.put("format", string(1, 32));
        p.put("bytes", integer(0, Integer.MAX_VALUE));
        p.put("sha256", string(1, 256));
        p.put("entry_count", integer(0, 100_000));
        p.put("entries", array(string(1, 4096), 10_000));
        return object(p, List.of("path", "format", "bytes", "sha256", "entry_count", "entries"));
    }

    private static Map<String, Object> archivePreviewSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("path", string(1, 4096));
        p.put("format", string(1, 32));
        return object(p, List.of("path", "format"));
    }

    private static Map<String, Object> openJsonObject() {
        return Map.of("type", "object", "additionalProperties", true);
    }

    private static Map<String, Object> openJsonValue() {
        return Map.of("anyOf", List.of(
                Map.of("type", "string"),
                Map.of("type", "number"),
                Map.of("type", "boolean"),
                Map.of("type", "null"),
                Map.of("type", "object", "additionalProperties", true),
                Map.of("type", "array")));
    }

    /** Finite-depth typed JSON value schema satisfying {@link ToolSchemaValidator#validateTypedOutput}. */
    private static Map<String, Object> jsonValue(int depth) {
        if (depth <= 0) {
            return Map.of("anyOf", List.of(
                    Map.of("type", "string"),
                    Map.of("type", "number"),
                    Map.of("type", "boolean"),
                    Map.of("type", "null")));
        }
        Map<String, Object> child = jsonValue(depth - 1);
        return Map.of("anyOf", List.of(
                Map.of("type", "string"),
                Map.of("type", "number"),
                Map.of("type", "boolean"),
                Map.of("type", "null"),
                Map.of("type", "object", "additionalProperties", child),
                Map.of("type", "array", "items", child)));
    }

    private static Map<String, Object> jsonObjectMap(int depth) {
        return Map.of("type", "object", "additionalProperties", jsonValue(depth));
    }
}
