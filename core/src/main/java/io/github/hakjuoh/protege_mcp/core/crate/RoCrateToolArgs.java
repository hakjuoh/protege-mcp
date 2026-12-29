package io.github.hakjuoh.protege_mcp.core.crate;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * Shared argument parsing helpers for {@code inspect_crate}, {@code manage_crate}, and
 * {@code validate_crate} so live plugin and headless stdio adapters stay strictly identical.
 */
public final class RoCrateToolArgs {

    private RoCrateToolArgs() {
    }

    /** Parsed ontology overlay sub-configuration from {@code manage_crate.ontology_overlay}. */
    public record ParsedOverlay(
            boolean enabled,
            String rootArtifact,
            String profileMode,
            boolean setMainEntity,
            String qcMode,
            String description,
            Map<String, String> moduleDescriptions,
            boolean overrideDescriptions,
            CrateMetadataMapping.PolicyFallback metadataOverrides) {

        public static ParsedOverlay disabled() {
            return new ParsedOverlay(false, null, "project", true, null, null, Map.of(), false,
                    CrateMetadataMapping.PolicyFallback.none());
        }
    }

    public static RoCrateInspector.InspectOptions parseInspectOptions(Map<String, Object> args) {
        boolean includeGraph = optBool(args, "include_graph", false);
        List<String> entityIds = optStringList(args, "entity_ids");
        String entityType = optString(args, "entity_type");
        int limit = optInt(args, "limit", 100);
        return new RoCrateInspector.InspectOptions(includeGraph, entityIds, entityType, limit);
    }

    public static RoCrateInspector.ValidateOptions parseValidateOptions(Map<String, Object> args,
            String resolvedShaclPath) {
        RoCrateVersion expectedVersion = parseVersion(optString(args, "ro_crate_version"));
        boolean strictFiles = optBool(args, "strict_files", true);
        String shaclShapes = optString(args, "shacl_shapes");
        boolean checkOntologyTerms = optBool(args, "check_ontology_terms", false);
        boolean includeOntologyImports = optBool(args, "include_ontology_imports", true);
        boolean checkProjectProfile = optBool(args, "check_project_profile", false);
        int limit = optInt(args, "limit", 50);
        return new RoCrateInspector.ValidateOptions(expectedVersion, strictFiles, shaclShapes,
                resolvedShaclPath, checkOntologyTerms, includeOntologyImports, checkProjectProfile,
                limit);
    }

    @SuppressWarnings("unchecked")
    public static ParsedOverlay parseOverlay(Map<String, Object> args) {
        Object raw = args.get("ontology_overlay");
        if (raw == null) {
            return ParsedOverlay.disabled();
        }
        if (raw instanceof Boolean b) {
            if (!b) {
                return ParsedOverlay.disabled();
            }
            return new ParsedOverlay(true, null, "project", true, null, null, Map.of(), false,
                    CrateMetadataMapping.PolicyFallback.none());
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("ontology_overlay must be a boolean or object");
        }
        Map<String, Object> m = (Map<String, Object>) map;
        boolean enabled = optBool(m, "enabled", true);
        if (!enabled) {
            return ParsedOverlay.disabled();
        }
        String rootArtifact = optString(m, "root_artifact");
        String profile = optString(m, "profile");
        if (profile == null) {
            profile = "project";
        }
        if (!"project".equals(profile) && !"release".equals(profile) && !"none".equals(profile)) {
            throw new IllegalArgumentException(
                    "ontology_overlay.profile must be 'project', 'release', or 'none'");
        }
        boolean setMain = optBool(m, "set_main_entity", true);
        String qcMode = optString(m, "qc_mode");
        if (qcMode != null && !"auto".equals(qcMode) && !"run".equals(qcMode) && !"skip".equals(qcMode)) {
            throw new IllegalArgumentException(
                    "ontology_overlay.qc_mode must be 'auto', 'run', or 'skip'");
        }
        String desc = optString(m, "description");
        Map<String, String> modDescs = optStringMap(m, "module_descriptions");
        boolean overrideDescs = optBool(m, "override_descriptions", false);
        Map<String, Object> metaOverrides = optObjectMap(m, "metadata");
        return new ParsedOverlay(true, rootArtifact, profile, setMain, qcMode, desc, modDescs,
                overrideDescs, CrateMetadataMapping.PolicyFallback.fromMetadataMap(metaOverrides));
    }

    @SuppressWarnings("unchecked")
    public static RoCrateOntologyBridge.VocabularyBindingOptions parseVocabularyBinding(
            Map<String, Object> args) {
        Object raw = args.get("bind_ontology_vocabulary");
        if (raw == null) {
            return null;
        }
        if (raw instanceof Boolean b) {
            return b ? RoCrateOntologyBridge.VocabularyBindingOptions.defaults() : null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "bind_ontology_vocabulary must be a boolean or object");
        }
        Map<String, Object> m = (Map<String, Object>) map;
        return new RoCrateOntologyBridge.VocabularyBindingOptions(
                optStringList(m, "prefixes"),
                optBool(m, "include_imports", false),
                optBool(m, "include_terms", false),
                optInt(m, "term_limit", 200));
    }

    @SuppressWarnings("unchecked")
    public static RoCrateOntologyBridge.AboxProjectionOptions parseAboxProjection(
            Map<String, Object> args) {
        Object raw = args.get("project_abox");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("project_abox must be an object");
        }
        Map<String, Object> m = (Map<String, Object>) map;
        return new RoCrateOntologyBridge.AboxProjectionOptions(
                optStringList(m, "individuals"),
                optString(m, "class_iri"),
                optString(m, "sparql_construct"),
                optBool(m, "include_imports", false),
                optString(m, "link_to_root"),
                optInt(m, "limit", 200));
    }

    @SuppressWarnings("unchecked")
    public static RoCrateManager.Request parseManageRequest(Path crateRoot,
            Map<String, Object> args, ParsedOverlay overlay,
            List<ProjectCrateGenerator.BoundOntology> boundOntologies,
            Map<String, String> preservedDescriptions) {
        String mode = optString(args, "mode");
        if (mode == null) {
            mode = "upsert";
        }
        RoCrateVersion version = parseVersion(optString(args, "ro_crate_version"));
        String rootId = optString(args, "root_id");
        List<String> rootTypes = optStringList(args, "root_types");
        String createdAt = optString(args, "created_at");
        List<Object> addContexts = optRawList(args, "add_contexts");
        List<String> removeContexts = optStringList(args, "remove_contexts");
        List<RoCrateManager.ProfileSpec> profiles = parseProfiles(args.get("profiles"));
        boolean replaceProfiles = optBool(args, "replace_profiles", false);
        boolean hasMainEntity = args.containsKey("main_entity");
        String mainEntity = optString(args, "main_entity");
        Map<String, Object> rootProperties = optObjectMap(args, "root_properties");
        List<Map<String, Object>> upsertEntities = parseEntities(args.get("upsert_entities"));
        boolean mergeEntities = optBool(args, "merge_entities", true);
        List<String> removeEntities = optStringList(args, "remove_entities");
        boolean pruneReferences = optBool(args, "prune_references", true);
        List<RoCrateManager.AttachPathSpec> attachPaths = parseAttachPaths(args.get("attach_paths"));
        RoCrateOntologyBridge.VocabularyBindingOptions vocabBinding = parseVocabularyBinding(args);
        RoCrateOntologyBridge.AboxProjectionOptions aboxProj = parseAboxProjection(args);
        boolean write = optBool(args, "write", false);
        boolean writePreview = optBool(args, "write_preview", true);
        String archivePath = optString(args, "archive_path");
        String archiveFormat = optString(args, "archive_format");

        ProjectCrateGenerator.DescriptionOverrides descOverrides =
                new ProjectCrateGenerator.DescriptionOverrides(
                        overlay.description(),
                        overlay.moduleDescriptions(),
                        overlay.overrideDescriptions(),
                        preservedDescriptions == null ? Map.of() : preservedDescriptions);

        return new RoCrateManager.Request(
                crateRoot, mode, version, rootId, rootTypes, createdAt,
                addContexts, removeContexts, profiles, replaceProfiles,
                hasMainEntity, mainEntity, rootProperties, upsertEntities,
                mergeEntities, removeEntities, pruneReferences, attachPaths,
                vocabBinding, overlay.enabled(), overlay.profileMode(),
                overlay.rootArtifact(), overlay.setMainEntity(), descOverrides,
                overlay.metadataOverrides(),
                boundOntologies == null ? List.of() : boundOntologies,
                aboxProj, write, writePreview, archivePath, archiveFormat);
    }

    public static RoCrateVersion parseVersion(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return switch (trimmed) {
            case "1.0", "ro-crate-1.0" -> RoCrateVersion.V1_0;
            case "1.1", "ro-crate-1.1" -> RoCrateVersion.V1_1;
            case "1.2", "ro-crate-1.2" -> RoCrateVersion.V1_2;
            case "1.3", "ro-crate-1.3" -> RoCrateVersion.V1_3;
            default -> throw new IllegalArgumentException(
                    "ro_crate_version must be one of 1.0, 1.1, 1.2, or 1.3 (got '" + raw + "')");
        };
    }

    @SuppressWarnings("unchecked")
    private static List<RoCrateManager.ProfileSpec> parseProfiles(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("profiles must be an array of profile objects");
        }
        List<RoCrateManager.ProfileSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("each profile entry must be an object");
            }
            Map<String, Object> m = (Map<String, Object>) map;
            String id = optString(m, "id");
            if (id == null) {
                throw new IllegalArgumentException("each profile entry requires a non-blank 'id'");
            }
            out.add(new RoCrateManager.ProfileSpec(
                    id, optString(m, "name"), optString(m, "version"),
                    optString(m, "description"), optStringList(m, "types")));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parseEntities(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("upsert_entities must be an array of objects");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("each upsert_entities entry must be an object");
            }
            out.add(new LinkedHashMap<>((Map<String, Object>) map));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<RoCrateManager.AttachPathSpec> parseAttachPaths(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("attach_paths must be an array");
        }
        List<RoCrateManager.AttachPathSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(new RoCrateManager.AttachPathSpec(
                        s.trim(), List.of(), null, null, null, null, null, null,
                        Map.of(), false, true, null));
            } else if (item instanceof Map<?, ?> map) {
                Map<String, Object> m = (Map<String, Object>) map;
                String path = optString(m, "path");
                if (path == null) {
                    throw new IllegalArgumentException("each attach_paths object requires 'path'");
                }
                out.add(new RoCrateManager.AttachPathSpec(
                        path,
                        optStringList(m, "types"),
                        optString(m, "name"),
                        optString(m, "description"),
                        optString(m, "encoding_format"),
                        optString(m, "additional_type"),
                        optString(m, "about"),
                        optString(m, "conforms_to"),
                        optObjectMap(m, "properties"),
                        optBool(m, "recursive", false),
                        optBool(m, "include_in_has_part", true),
                        optString(m, "parent_dataset_id")));
            } else {
                throw new IllegalArgumentException(
                        "attach_paths entries must be path strings or objects");
            }
        }
        return out;
    }

    public static String optString(Map<String, Object> args, String key) {
        if (args == null) return null;
        Object raw = args.get(key);
        return raw instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    public static boolean optBool(Map<String, Object> args, String key, boolean def) {
        if (args == null) return def;
        Object raw = args.get(key);
        return raw instanceof Boolean b ? b : def;
    }

    public static int optInt(Map<String, Object> args, String key, int def) {
        if (args == null) return def;
        Object raw = args.get(key);
        return raw instanceof Number n ? n.intValue() : def;
    }

    public static List<String> optStringList(Map<String, Object> args, String key) {
        if (args == null) return List.of();
        Object raw = args.get(key);
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(key + " must be an array of strings");
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    public static List<Object> optRawList(Map<String, Object> args, String key) {
        if (args == null) return List.of();
        Object raw = args.get(key);
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(key + " must be an array");
        }
        return new ArrayList<>(list);
    }

    public static Map<String, String> optStringMap(Map<String, Object> args, String key) {
        if (args == null) return Map.of();
        Object raw = args.get(key);
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be an object");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> kv : map.entrySet()) {
            if (kv.getKey() instanceof String k && !k.isBlank() && kv.getValue() instanceof String v) {
                out.put(k, v);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> optObjectMap(Map<String, Object> args, String key) {
        if (args == null) return Map.of();
        Object raw = args.get(key);
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be an object");
        }
        return new LinkedHashMap<>((Map<String, Object>) map);
    }
}
