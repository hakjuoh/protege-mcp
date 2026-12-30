package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.OpenObject;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for general-purpose RO-Crate inspection,
 * authoring/packaging, and multi-layer validation ({@code inspect_crate}, {@code manage_crate},
 * {@code validate_crate}).
 */
public interface CrateToolApi {

    @McpTool(
            tool = BuiltInTool.INSPECT_CRATE,
            title = "Inspect RO-Crate",
            description = "Inspect an existing RO-Crate (rocrate) from a local directory, metadata "
                    + "JSON/JSONLD file, .zip/.crate.zip archive, or RFC 8493 BagIt-ZIP archive. "
                    + "Returns RO-Crate version, root Dataset metadata (including author/publisher), "
                    + "detached/non-root status, @context entries, declared profiles, entity type "
                    + "counts, local/directory/remote Data Entities with presence checks, "
                    + "provenance Actions, ontology summaries, optional filtered @graph entities, "
                    + "and drift against the active ontology when the crate tracks an ontology "
                    + "snapshot. Strictly read-only and works with or without project.yaml.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    InspectCrateOutput inspectCrate(InspectCrateInput input);

    @McpTool(
            tool = BuiltInTool.MANAGE_CRATE,
            title = "Manage RO-Crate",
            description = "Create, iteratively update, enrich from OWL ontologies, preview, persist, "
                    + "and optionally package any RO-Crate (rocrate) 1.0-1.3 archive (plain .zip or "
                    + "RFC 8493 bagit-zip) independently of project.yaml. Supports arbitrary "
                    + "@context extensions (external URLs, prefix maps, inline terms), multiple "
                    + "declared profiles, arbitrary mainEntity and root @id/types (including "
                    + "detached/OCFL/ARK crates), open @graph entity upsert/remove CRUD, local files "
                    + "and recursive nested directory Dataset trees with per-path role metadata and "
                    + "automatic SHA-256 digests, remote Data Entities, OWL vocabulary -> @context "
                    + "binding, optional Ontology Project/Release packaging overlay (with QC "
                    + "reuse/run/skip), and OWL ABox or SPARQL CONSTRUCT -> @graph projection. "
                    + "Execution order: @context/vocabulary binding -> profiles -> ontology_overlay "
                    + "-> project_abox -> upsert_entities -> attach_paths -> "
                    + "root_properties/main_entity (so explicit caller overrides always win). "
                    + "Preview by default (write=false); write=true persists metadata and universal "
                    + "HTML preview atomically after self-validation.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    ManageCrateOutput manageCrate(ManageCrateInput input);

    @McpTool(
            tool = BuiltInTool.VALIDATE_CRATE,
            title = "Validate RO-Crate",
            description = "Validate a RO-Crate (rocrate) directory, metadata JSON/JSONLD file, .zip, "
                    + "or RFC 8493 BagIt-ZIP offline across composable layers: (1) RO-Crate 1.0-1.3 "
                    + "base specification and reference integrity, (2) local file/directory "
                    + "existence, SHA-256 digest verification, and BagIt manifest verification "
                    + "(skipping remote URI entities), (3) optional SHACL profile validation over "
                    + "the offline-expanded RDF graph for any community or custom profile, (4) "
                    + "optional active OWL ontology term declaration verification, and (5) optional "
                    + "Ontology Project profile verification. Strictly read-only.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    ValidateCrateOutput validateCrate(ValidateCrateInput input);

    // ---- Inputs ----

    record InspectCrateInput(
            @JsonProperty("crate_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional path to a crate root directory, ro-crate-metadata.json/.jsonld file, "
                            + ".zip/.crate.zip, or BagIt-ZIP archive. Defaults to the discovered "
                            + "project root or active ontology directory.")
            String cratePath,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit local project.yaml used only to resolve a default crate root "
                            + "when crate_path is omitted.")
            String policyPath,

            @JsonProperty("include_graph")
            @Param(description = "When true, include matching @graph entities under 'entities' (bounded by limit; default false).")
            Boolean includeGraph,

            @JsonProperty("entity_ids")
            @Param(maxItems = 500,
                    description = "Optional list of specific @id values to return in full under 'entities'.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> entityIds,

            @JsonProperty("entity_type")
            @Param(minLength = 1, maxLength = 256,
                    description = "Optional @type value filter for returned 'entities'.")
            String entityType,

            @Param(min = 1, max = 1000,
                    description = "Maximum number of data entities and @graph entities returned (default 100).")
            Integer limit) {
    }

    record ProfileSpecInput(
            @Param(required = true, minLength = 1, maxLength = 2048)
            String id,
            @Param(minLength = 1, maxLength = 512)
            String name,
            @Param(minLength = 1, maxLength = 128)
            String version,
            @Param(minLength = 1, maxLength = 8192)
            String description,
            @Param(maxItems = 16)
            @Items(minLength = 1, maxLength = 256)
            List<String> types) {
    }

    @OpenObject
    record CrateEntityInput(
            @JsonProperty("@id")
            @Param(required = true, minLength = 1, maxLength = 4096)
            String id,
            @JsonAnySetter @JsonAnyGetter
            Map<String, Object> extra) {
    }

    record AttachPathSpecInput(
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Crate-relative file or directory path, or remote URI Data Entity.")
            String path,
            @Param(maxItems = 16)
            @Items(minLength = 1, maxLength = 256)
            List<String> types,
            @Param(minLength = 1, maxLength = 1024)
            String name,
            @Param(minLength = 1, maxLength = 16384)
            String description,
            @JsonProperty("encoding_format")
            @Param(minLength = 1, maxLength = 256)
            String encodingFormat,
            @JsonProperty("additional_type")
            @Param(minLength = 1, maxLength = 512)
            String additionalType,
            @Param(minLength = 1, maxLength = 4096)
            String about,
            @JsonProperty("conforms_to")
            @Param(minLength = 1, maxLength = 4096)
            String conformsTo,
            Map<String, Object> properties,
            @Param(description = "For directories, recursively add subdirectories and files as nested Datasets/Files (default false).")
            Boolean recursive,
            @JsonProperty("include_in_has_part")
            @Param(description = "Add to parent Dataset hasPart (default true).")
            Boolean includeInHasPart,
            @JsonProperty("parent_dataset_id")
            @Param(minLength = 1, maxLength = 4096)
            String parentDatasetId) {
    }

    record VocabBindingOptionsInput(
            @Param(maxItems = 256)
            @Items(minLength = 1, maxLength = 128)
            List<String> prefixes,
            @JsonProperty("include_imports")
            @Param(description = "Include prefixes/terms from the ontology imports closure (default false).")
            Boolean includeImports,
            @JsonProperty("include_terms")
            @Param(description = "Also bind non-standard OWL class/property local names into @context (default false).")
            Boolean includeTerms,
            @JsonProperty("term_limit")
            @Param(min = 1, max = 1000)
            Integer termLimit) {
    }

    record OverlayMetadataFallbackInput(
            @Param(minLength = 1, maxLength = 1024)
            String title,
            @Param(minLength = 1, maxLength = 16384)
            String description,
            @Param(minLength = 1, maxLength = 256)
            String version,
            @Param(anyOf = {String.class, Map.class}, minLength = 1, maxLength = 2048)
            Object license,
            @Param(openJsonValue = true)
            Object creator,
            @Param(openJsonValue = true)
            Object publisher,
            @Param(openJsonValue = true)
            Object maintainer,
            @Param(anyOf = {String.class, List.class}, minLength = 1, maxLength = 1024, maxItems = 256)
            @Items(minLength = 1, maxLength = 256)
            Object keywords,
            @Param(minLength = 1, maxLength = 2048)
            String url,
            @JsonProperty("contact_point")
            @Param(anyOf = {String.class, Map.class}, minLength = 1, maxLength = 2048)
            Object contactPoint,
            @Param(minLength = 1, maxLength = 512)
            String doi,
            @Param(openJsonValue = true)
            Object citation,
            @Param(openJsonValue = true)
            Object funder,
            @JsonProperty("is_based_on")
            @Param(anyOf = {String.class, List.class}, minLength = 1, maxLength = 2048, maxItems = 256)
            @Items(minLength = 1, maxLength = 2048)
            Object isBasedOn,
            @JsonProperty("same_as")
            @Param(anyOf = {String.class, List.class}, minLength = 1, maxLength = 2048, maxItems = 256)
            @Items(minLength = 1, maxLength = 2048)
            Object sameAs) {
    }

    record OntologyOverlayOptionsInput(
            @Param(description = "Enable ontology packaging overlay (default true when object is passed).")
            Boolean enabled,
            @JsonProperty("root_artifact")
            @Param(minLength = 1, maxLength = 4096)
            String rootArtifact,
            @Param(minLength = 1, maxLength = 64, enumValues = {"project", "release", "none"},
                    description = "Overlay profile mode: 'project' (default), 'release', or 'none' (metrics without declaring project profile).")
            String profile,
            @JsonProperty("set_main_entity")
            @Param(description = "Set root mainEntity to root_artifact if not already set (default true).")
            Boolean setMainEntity,
            @JsonProperty("qc_mode")
            @Param(minLength = 1, maxLength = 64, enumValues = {"auto", "run", "skip"},
                    description = "QC handling mode: 'auto' (reuse fresh session QC or pause when policy loaded), 'run' (requires a loaded .protege-mcp/project.yaml policy), or 'skip' (default 'skip' without policy, 'auto' with policy).")
            String qcMode,
            @Param(minLength = 1, maxLength = 16384)
            String description,
            @JsonProperty("module_descriptions")
            @Items(minLength = 1, maxLength = 16384)
            Map<String, String> moduleDescriptions,
            @JsonProperty("override_descriptions")
            @Param(description = "Override ontology/policy descriptions with caller descriptions (default false).")
            Boolean overrideDescriptions,
            @Param(description = "Optional fallback metadata consulted ONLY when the corresponding annotation is "
                    + "absent from the active OWL ontology header (keys: title, description, version, license, "
                    + "creator, publisher, maintainer, keywords, url, contact_point, doi, citation, funder, "
                    + "is_based_on, same_as). To override values already present in the OWL header, pass "
                    + "root_properties or upsert_entities instead.")
            OverlayMetadataFallbackInput metadata) {
    }

    record AboxProjectionOptionsInput(
            @Param(maxItems = 2000)
            @Items(minLength = 1, maxLength = 4096)
            List<String> individuals,
            @JsonProperty("class_iri")
            @Param(minLength = 1, maxLength = 4096)
            String classIri,
            @JsonProperty("sparql_construct")
            @Param(minLength = 1, maxLength = 65536)
            String sparqlConstruct,
            @JsonProperty("include_imports")
            @Param(description = "Query/project across the ontology imports closure (default false).")
            Boolean includeImports,
            @JsonProperty("link_to_root")
            @Param(minLength = 1, maxLength = 64, enumValues = {"mentions", "hasPart", "none"},
                    description = "How to link projected entities from the root Dataset (default 'mentions').")
            String linkToRoot,
            @Param(min = 1, max = 2000)
            Integer limit) {
    }

    record ManageCrateInput(
            @JsonProperty("crate_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional crate root directory (or metadata file path whose parent is the crate "
                            + "root). Defaults to the discovered project root or active ontology "
                            + "directory; works without project.yaml.")
            String cratePath,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional local project.yaml overlay supplying defaults and QC configuration when "
                            + "ontology_overlay is used.")
            String policyPath,

            @Param(minLength = 1, maxLength = 64, enumValues = {"upsert", "replace"},
                    description = "Authoring mode: 'upsert' (default) loads and updates an existing crate in place "
                            + "(or creates a new one if absent); 'replace' starts from a fresh crate.")
            String mode,

            @JsonProperty("ro_crate_version")
            @Param(minLength = 1, maxLength = 64, enumValues = {"1.0", "1.1", "1.2", "1.3"},
                    description = "RO-Crate specification version (default preserves existing crate version, or '1.2' "
                            + "for new crates).")
            String roCrateVersion,

            @JsonProperty("root_id")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Root Dataset @id (default './'). Supports detached, OCFL, ARCP, ARK, or URI-rooted "
                            + "crates such as 'arcp://...', 'ark:...', or 'https://...'.")
            String rootId,

            @JsonProperty("root_types")
            @Param(maxItems = 16,
                    description = "Root Dataset @type list (always includes 'Dataset'; e.g. ['Dataset', "
                            + "'RepositoryCollection']).")
            @Items(minLength = 1, maxLength = 256)
            List<String> rootTypes,

            @JsonProperty("created_at")
            @Param(minLength = 1, maxLength = 128,
                    description = "Optional ISO-8601 date or UTC timestamp stamped as datePublished (defaults to "
                            + "today UTC for new crates).")
            String createdAt,

            @JsonProperty("add_contexts")
            @Param(maxItems = 64,
                    description = "External context URLs or inline JSON-LD prefix/term mapping objects to add to "
                            + "@context (e.g. workflow-run context, Bioschemas terms, @vocab).")
            @Items(anyOf = {String.class, Map.class}, minLength = 1, maxLength = 2048)
            List<Object> addContexts,

            @JsonProperty("remove_contexts")
            @Param(maxItems = 64,
                    description = "Context URLs or inline @context keys to remove (the active normative RO-Crate "
                            + "context is preserved).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> removeContexts,

            @Param(maxItems = 64,
                    description = "Profile declarations to add to root conformsTo and materialize as contextual "
                            + "Profile/CreativeWork entities.")
            List<ProfileSpecInput> profiles,

            @JsonProperty("replace_profiles")
            @Param(description = "When true, clear existing root conformsTo profiles before applying 'profiles' "
                    + "(default false).")
            Boolean replaceProfiles,

            @JsonProperty("main_entity")
            @Param(nullable = true, minLength = 1, maxLength = 4096,
                    description = "Optional root mainEntity @id (e.g. workflow file, remote workflow URI, or ontology "
                            + "artifact). Pass null to clear mainEntity.")
            String mainEntity,

            @JsonProperty("root_properties")
            @Param(description = "Arbitrary JSON-LD properties to set on the root Dataset (name, description, "
                    + "license, author, creator, publisher, keywords, additionalType, mentions, "
                    + "sourceOrganization, spatialCoverage, etc.). Keys are replaced per-key "
                    + "(including array properties such as mentions/hasPart, so include "
                    + "existing array items when updating in upsert mode); null removes a key. "
                    + "Applied after ontology_overlay so caller values always win.")
            Map<String, Object> rootProperties,

            @JsonProperty("upsert_entities")
            @Param(maxItems = 2000,
                    description = "Open @graph entity objects (each with @id and @type plus arbitrary properties) to "
                            + "insert or update. Applied after ontology_overlay and project_abox so "
                            + "explicit caller multi-@type and properties always win.")
            List<CrateEntityInput> upsertEntities,

            @JsonProperty("merge_entities")
            @Param(description = "When true (default), upsert_entities merges per-key into existing entities by "
                    + "@id (replacing each supplied key including arrays; null removes a key); "
                    + "when false, replaces each matching entity wholesale.")
            Boolean mergeEntities,

            @JsonProperty("remove_entities")
            @Param(maxItems = 2000,
                    description = "List of @id values to remove from @graph (descriptor and root Dataset are never "
                            + "removed).")
            @Items(minLength = 1, maxLength = 4096)
            List<String> removeEntities,

            @JsonProperty("prune_references")
            @Param(description = "When true (default), remove references to removed @ids from hasPart, mentions, "
                    + "and mainEntity.")
            Boolean pruneReferences,

            @JsonProperty("attach_paths")
            @Param(maxItems = 1000,
                    description = "Local files, nested directories (Dataset), or remote URI Data Entities to attach. "
                            + "Accepts plain path strings or structured objects with per-path role "
                            + "metadata, recursive directory scanning, and parent_dataset_id. Local "
                            + "files automatically receive contentSize and SHA-256 via wfrun:sha256 "
                            + "(adding the wfrun: prefix to @context unless 'sha256' is already "
                            + "defined in @context).")
            @Items(anyOf = {String.class, AttachPathSpecInput.class}, minLength = 1, maxLength = 4096)
            List<Object> attachPaths,

            @JsonProperty("bind_ontology_vocabulary")
            @Param(anyOf = {Boolean.class, VocabBindingOptionsInput.class},
                    description = "Bind declared prefixes (and optionally class/property local terms) from the active "
                            + "OWL ontology into @context. Pass true or an options object.")
            Object bindOntologyVocabulary,

            @JsonProperty("ontology_overlay")
            @Param(anyOf = {Boolean.class, OntologyOverlayOptionsInput.class},
                    description = "Apply the Ontology Project/Release packaging overlay (OWL header metadata, pmcp: "
                            + "metrics, imports DAG, bound modules, QC AssessAction) from the active "
                            + "ontology, with or without project.yaml. Pass true or an options object.")
            Object ontologyOverlay,

            @JsonProperty("project_abox")
            @Param(description = "Project OWL ABox individuals (by IRI list, class_iri, or offline SPARQL CONSTRUCT) "
                    + "from the active ontology into flattened RO-Crate @graph entities.")
            AboxProjectionOptionsInput projectAbox,

            @Param(description = "When false (default), preview only and write nothing. Pass true to atomically "
                    + "persist metadata and preview (and archive when archive_path is set) "
                    + "after self-validation.")
            Boolean write,

            @JsonProperty("write_preview")
            @Param(description = "When true (default), generate and persist the universal ro-crate-preview.html "
                    + "entry point.")
            Boolean writePreview,

            @JsonProperty("archive_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional crate-relative output .zip/.crate.zip path for deterministic archive "
                            + "packaging when write=true.")
            String archivePath,

            @JsonProperty("archive_format")
            @Param(minLength = 1, maxLength = 64, enumValues = {"zip", "bagit-zip"},
                    description = "Archive format when archive_path is set: 'zip' (default) or 'bagit-zip' "
                            + "(RFC 8493 BagIt RO-Crate).")
            String archiveFormat) {
    }

    record ValidateCrateInput(
            @JsonProperty("crate_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional path to a crate root directory, ro-crate-metadata.json/.jsonld file, "
                            + ".zip/.crate.zip, or BagIt-ZIP archive. Defaults to the discovered "
                            + "project root or active ontology directory.")
            String cratePath,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional local project.yaml for default crate resolution or Ontology Project "
                            + "profile checks.")
            String policyPath,

            @JsonProperty("ro_crate_version")
            @Param(minLength = 1, maxLength = 64, enumValues = {"1.0", "1.1", "1.2", "1.3"},
                    description = "Optional expected RO-Crate version override (auto-detected when omitted).")
            String roCrateVersion,

            @JsonProperty("strict_files")
            @Param(description = "When true (default), verify local File/Dataset existence and SHA-256 checksums "
                    + "(remote URI entities are gracefully skipped).")
            Boolean strictFiles,

            @JsonProperty("shacl_shapes")
            @Param(minLength = 1, maxLength = 2_000_000,
                    description = "Optional inline Turtle/JSON-LD SHACL shapes for offline profile validation over "
                            + "the crate's expanded RDF graph.")
            String shaclShapes,

            @JsonProperty("shacl_shapes_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional local SHACL shapes file path for offline profile validation (e.g. WRROC, "
                            + "DataPLANT ARC, Five Safes, or custom profile shapes).")
            String shaclShapesPath,

            @JsonProperty("check_ontology_terms")
            @Param(description = "When true, check that @graph @type and property terms in active OWL ontology "
                    + "namespaces are declared in the active ontology (default false).")
            Boolean checkOntologyTerms,

            @JsonProperty("include_ontology_imports")
            @Param(description = "When true (default), include the active ontology's imports closure when "
                    + "check_ontology_terms=true.")
            Boolean includeOntologyImports,

            @JsonProperty("check_project_profile")
            @Param(description = "When true, also run strict Ontology Project RO-Crate Profile validation against "
                    + "the loaded project.yaml (default false).")
            Boolean checkProjectProfile,

            @Param(min = 1, max = 1000,
                    description = "Maximum number of SHACL findings to return (default 50).")
            Integer limit) {
    }

    // ---- Outputs ----

    record CrateFindingOutput(
            @Param(required = true, minLength = 1, maxLength = 32, description = "Finding severity.")
            String severity,
            @Param(required = true, minLength = 1, maxLength = 128, description = "Machine-readable finding code.")
            String code,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Affected crate path or entity identifier.")
            String path,
            @Param(required = true, minLength = 1, maxLength = 8192, description = "Human-readable finding message.")
            String message) {
    }

    record BaseValidationOutput(
            @Param(required = true, description = "True when base RO-Crate validation passed without errors.")
            boolean valid,
            @JsonProperty("issue_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total base validation issues found.")
            int issueCount,
            @Param(required = true, maxItems = 1000, description = "Structured base RO-Crate validation findings.")
            List<CrateFindingOutput> issues) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FileIntegrityOutput(
            @Param(required = true, description = "True when local file/directory integrity checks ran.")
            boolean checked,
            @JsonProperty("checked_files")
            @Param(required = true, min = 0, max = 100_000, description = "Count of local files checked.")
            int checkedFiles,
            @Param(required = true, min = 0, max = 100_000, description = "Count of local directory Datasets checked.")
            int directories,
            @JsonProperty("remote_entities")
            @Param(required = true, min = 0, max = 100_000, description = "Count of remote URI Data Entities skipped.")
            int remoteEntities,
            @JsonProperty("missing_files")
            @Param(required = true, maxItems = 1000, description = "Local file/directory paths missing on disk.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> missingFiles,
            @JsonProperty("checksum_mismatches")
            @Param(required = true, maxItems = 1000, description = "Local files failing SHA-256 checksum verification.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> checksumMismatches,
            @JsonProperty("bagit_verified")
            @Param(description = "True when RFC 8493 BagIt manifest checksums verified cleanly.")
            Boolean bagitVerified) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ShaclValidationOutput(
            @Param(required = true, description = "True when SHACL profile validation ran.")
            boolean ran,
            @Param(required = true, description = "True when the expanded RDF graph conformed to the SHACL shapes.")
            boolean conforms,
            @JsonProperty("violation_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of SHACL violation-severity findings.")
            int violationCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of SHACL warning-severity findings.")
            int warningCount,
            @Param(required = true, maxItems = 1000, description = "Structured SHACL validation findings.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> findings,
            @Param(minLength = 1, maxLength = 8192, description = "Error message if SHACL validation could not run.")
            String error) {
    }

    record OntologyValidationOutput(
            @Param(required = true, description = "True when active OWL ontology term verification ran.")
            boolean ran,
            @Param(required = true, description = "True when all checked terms were declared in the active ontology.")
            boolean valid,
            @JsonProperty("checked_term_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of crate terms checked against the active ontology.")
            int checkedTermCount,
            @JsonProperty("undeclared_terms")
            @Param(required = true, maxItems = 1000, description = "Term IRIs not declared in the active ontology.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> undeclaredTerms,
            @Param(required = true, maxItems = 1000, description = "Structured ontology term verification issues.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> issues) {
    }

    record ArchiveResultOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Written archive file path.")
            String path,
            @Param(required = true, minLength = 1, maxLength = 32, description = "Archive format ('zip' or 'bagit-zip').")
            String format,
            @Param(required = true, min = 0, max = Integer.MAX_VALUE, description = "Archive byte length.")
            int bytes,
            @Param(required = true, minLength = 1, maxLength = 256, description = "SHA-256 digest of the written archive.")
            String sha256,
            @JsonProperty("entry_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total archive entries packaged.")
            int entryCount,
            @Param(required = true, maxItems = 10_000, description = "Relative paths packaged inside the archive.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> entries) {
    }

    record ArchivePreviewOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Planned archive file path.")
            String path,
            @Param(required = true, minLength = 1, maxLength = 32, description = "Planned archive format.")
            String format) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InspectCrateOutput(
            @Param(required = true, description = "True when a readable RO-Crate was found at crate_path.")
            boolean found,
            @JsonProperty("source_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Detected crate container kind (directory, file, zip, bagit_zip).")
            String sourceType,
            @JsonProperty("crate_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Resolved crate input path.")
            String cratePath,
            @JsonProperty("crate_root")
            @Param(minLength = 1, maxLength = 4096, description = "Crate root directory path when applicable.")
            String crateRoot,
            @JsonProperty("metadata_path")
            @Param(minLength = 1, maxLength = 4096, description = "Resolved metadata file path.")
            String metadataPath,
            @JsonProperty("ro_crate_version")
            @Param(minLength = 1, maxLength = 32, description = "Detected RO-Crate specification version.")
            String roCrateVersion,
            @JsonProperty("root_id")
            @Param(minLength = 1, maxLength = 4096, description = "Root Dataset @id.")
            String rootId,
            @Param(description = "True when the crate is detached or non-relative-root.")
            Boolean detached,
            @Param(maxItems = 512, description = "Normalized @context entries declared in the crate.")
            @Items(jsonDepth = 3)
            List<Object> context,
            @Param(maxItems = 256, description = "Declared conformsTo profile entities.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> profiles,
            @Param(jsonDepth = 3, description = "Root Dataset summary properties.")
            Map<String, Object> root,
            @JsonProperty("main_entities")
            @Param(maxItems = 64, description = "Declared mainEntity @id references.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> mainEntities,
            @JsonProperty("entity_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total @graph entity count.")
            int entityCount,
            @JsonProperty("duplicate_id_count")
            @Param(min = 0, max = 100_000, description = "Count of duplicate @id entries in @graph.")
            Integer duplicateIdCount,
            @JsonProperty("missing_id_count")
            @Param(min = 0, max = 100_000, description = "Count of @graph entries lacking @id.")
            Integer missingIdCount,
            @JsonProperty("entity_type_counts")
            @Param(description = "Histogram of @type values across @graph entities.")
            @Items(min = 0, max = 100_000)
            Map<String, Integer> entityTypeCounts,
            @JsonProperty("data_entities")
            @Param(maxItems = 1000, description = "Local file, directory, and remote Data Entities with presence status.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> dataEntities,
            @Param(maxItems = 1000, description = "Provenance Action entities in @graph.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> actions,
            @Param(maxItems = 500, description = "Ontology entity summaries in @graph.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> ontologies,
            @Param(maxItems = 1000, description = "Filtered @graph entities when include_graph=true or entity_ids/entity_type supplied.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> entities,
            @JsonProperty("entities_truncated")
            @Param(description = "True when returned entities were truncated to limit.")
            Boolean entitiesTruncated,
            @Param(jsonDepth = 2, description = "Drift summary against the active ontology snapshot when tracked.")
            Map<String, Object> drift,
            @Param(required = true, maxItems = 500, description = "Inspection warnings.")
            List<CrateFindingOutput> warnings) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ManageCrateOutput(
            @Param(required = true, description = "True when the authored crate passed self-validation.")
            boolean valid,
            @JsonProperty("ro_crate_version")
            @Param(required = true, minLength = 1, maxLength = 32, description = "Effective RO-Crate specification version.")
            String roCrateVersion,
            @JsonProperty("root_id")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Root Dataset @id.")
            String rootId,
            @Param(required = true, description = "True when the crate is detached.")
            boolean detached,
            @JsonProperty("crate_root")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Crate root directory path.")
            String crateRoot,
            @JsonProperty("metadata_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Target ro-crate-metadata.json path.")
            String metadataPath,
            @Param(required = true, maxItems = 256, description = "Declared profile identifiers.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> profiles,
            @JsonProperty("entity_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total @graph entities in the resulting crate.")
            int entityCount,
            @JsonProperty("attached_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of Data Entities attached during this call.")
            int attachedCount,
            @Param(required = true, jsonDepth = 4, description = "Full resulting RO-Crate JSON-LD metadata document.")
            Map<String, Object> metadata,
            @JsonProperty("bound_prefixes")
            @Param(description = "OWL prefixes bound into @context.")
            @Items(minLength = 1, maxLength = 4096)
            Map<String, String> boundPrefixes,
            @JsonProperty("bound_terms")
            @Param(description = "OWL local terms bound into @context.")
            @Items(minLength = 1, maxLength = 4096)
            Map<String, String> boundTerms,
            @JsonProperty("projected_entity_count")
            @Param(min = 0, max = 100_000, description = "Count of entities projected from the OWL ABox / SPARQL CONSTRUCT.")
            Integer projectedEntityCount,
            @JsonProperty("projected_entity_ids")
            @Param(maxItems = 2000, description = "Identifiers of projected @graph entities.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> projectedEntityIds,
            @JsonProperty("projection_truncated")
            @Param(description = "True when ABox projection hit the configured limit.")
            Boolean projectionTruncated,
            @JsonProperty("snapshot_hash")
            @Param(minLength = 1, maxLength = 256, description = "Ontology snapshot digest when ontology_overlay ran.")
            String snapshotHash,
            @JsonProperty("qc_status")
            @Param(minLength = 1, maxLength = 64, description = "QC verdict recorded by ontology_overlay.")
            String qcStatus,
            @JsonProperty("qc_source")
            @Param(minLength = 1, maxLength = 64, description = "Origin of QC evidence (session_cache, executed, skipped, stale_session_cache, none).")
            String qcSource,
            @JsonProperty("qc_decision_required")
            @Param(description = "True when auto QC mode paused awaiting an explicit run or skip decision.")
            Boolean qcDecisionRequired,
            @JsonProperty("review_required")
            @Param(description = "True when caller review is required before finalizing.")
            Boolean reviewRequired,
            @JsonProperty("qc_cache_state")
            @Param(jsonDepth = 2, description = "Session QC cache freshness details.")
            Map<String, Object> qcCacheState,
            @JsonProperty("available_qc_modes")
            @Param(maxItems = 8, description = "Available qc_mode options when qc_decision_required=true.")
            @Items(minLength = 1, maxLength = 32)
            List<String> availableQcModes,
            @JsonProperty("metadata_gaps")
            @Param(maxItems = 500, description = "Recommended metadata fields missing from the ontology header or crate.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> metadataGaps,
            @JsonProperty("validation_issues")
            @Param(maxItems = 500, description = "Self-validation errors blocking persistence.")
            List<CrateFindingOutput> validationIssues,
            @Param(maxItems = 500, description = "Non-fatal authoring or validation warnings.")
            List<CrateFindingOutput> warnings,
            @JsonProperty("file_integrity")
            @Param(required = true, description = "File existence and SHA-256 verification summary.")
            FileIntegrityOutput fileIntegrity,
            @Param(required = true, description = "True when crate files were persisted to disk.")
            boolean wrote,
            @Param(maxItems = 16, description = "Paths written to disk when wrote=true.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> written,
            @Param(description = "Written archive metadata when archive_path was packaged.")
            ArchiveResultOutput archive,
            @JsonProperty("archive_preview")
            @Param(description = "Planned archive destination when previewing with archive_path.")
            ArchivePreviewOutput archivePreview) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ValidateCrateOutput(
            @Param(required = true, description = "True when all executed validation layers passed.")
            boolean valid,
            @JsonProperty("source_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Detected crate container kind.")
            String sourceType,
            @JsonProperty("crate_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Resolved crate input path.")
            String cratePath,
            @JsonProperty("ro_crate_version")
            @Param(required = true, minLength = 1, maxLength = 32, description = "Validated RO-Crate version.")
            String roCrateVersion,
            @JsonProperty("root_id")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Root Dataset @id.")
            String rootId,
            @Param(required = true, description = "True when the crate is detached.")
            boolean detached,
            @Param(required = true, maxItems = 256, description = "Declared profile identifiers.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> profiles,
            @JsonProperty("base_validation")
            @Param(required = true, description = "Layer 1 base RO-Crate specification and reference integrity results.")
            BaseValidationOutput baseValidation,
            @JsonProperty("file_integrity")
            @Param(required = true, description = "Layer 2 local file/directory existence, SHA-256, and BagIt results.")
            FileIntegrityOutput fileIntegrity,
            @JsonProperty("shacl_validation")
            @Param(required = true, description = "Layer 3 offline SHACL profile validation results.")
            ShaclValidationOutput shaclValidation,
            @JsonProperty("ontology_validation")
            @Param(required = true, description = "Layer 4 active OWL ontology term declaration results.")
            OntologyValidationOutput ontologyValidation,
            @JsonProperty("project_profile_validation")
            @Param(jsonDepth = 3, description = "Layer 5 Ontology Project profile validation results when enabled.")
            Map<String, Object> projectProfileValidation,
            @Param(required = true, maxItems = 500, description = "Validation warnings across executed layers.")
            List<CrateFindingOutput> warnings,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when findings or warnings warrant caller review.")
            boolean reviewRequired) {
    }
}
