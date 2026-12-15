package io.github.hakjuoh.protege_mcp.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import org.yaml.snakeyaml.LoaderOptions;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Discovers, validates, and resolves built-in and external policy starter presets.
 *
 * <p>Precedence order (highest wins on {@code id} collision):
 * <ol>
 *   <li>Project-local external presets: {@code <project_root>/.protege-mcp/policy-presets/*.yaml}</li>
 *   <li>User-global external presets: {@code ~/.protege-mcp/policy-presets/*.yaml}</li>
 *   <li>Built-in classpath presets: {@code general}, {@code obo}, {@code iof}, {@code iof-202401}</li>
 * </ol>
 * Invalid external preset files fail closed for that file only (skipped with a structured warning)
 * and never block built-in presets or crash startup.
 */
public final class PolicyPresetRegistry {

    public static final int MAX_PRESET_BYTES = 256 * 1024;
    private static final String BUILTIN_INDEX_RESOURCE = "/policy-presets/index.txt";
    private static final String SCHEMA_RESOURCE = "/schema/policy-preset-v1.schema.json";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = createYamlMapper();
    private static final Schema VALIDATOR = loadValidator();

    private PolicyPresetRegistry() {
    }

    public record PresetWarning(String path, String code, String message) {
    }

    public record RegistrySnapshot(
            Map<String, PolicyPreset> presetsById,
            List<PresetWarning> warnings) {

        public RegistrySnapshot {
            presetsById = presetsById == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(presetsById));
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public List<PolicyPreset> presets() {
            return List.copyOf(presetsById.values());
        }

        public Optional<PolicyPreset> find(String rawId) {
            if (rawId == null || rawId.isBlank()) {
                return Optional.ofNullable(presetsById.get("general"));
            }
            return Optional.ofNullable(presetsById.get(rawId.trim().toLowerCase(Locale.ROOT)));
        }

        public List<String> availableIds() {
            return List.copyOf(presetsById.keySet());
        }
    }

    public static RegistrySnapshot load(Path projectRoot) {
        return load(defaultUserPresetDir(), projectRoot);
    }

    public static RegistrySnapshot load(Path userPresetDir, Path projectRoot) {
        Map<String, PolicyPreset> merged = new LinkedHashMap<>();
        List<PresetWarning> warnings = new ArrayList<>();

        for (String id : loadBuiltinIds(warnings)) {
            loadBuiltin(id, merged, warnings);
        }
        if (userPresetDir != null) {
            loadExternalDir(userPresetDir, null, "user", merged, warnings);
        }
        if (projectRoot != null) {
            Path canonicalRoot = projectRoot.toAbsolutePath().normalize();
            Path projectPresetDir = canonicalRoot.resolve(".protege-mcp").resolve("policy-presets");
            loadExternalDir(projectPresetDir, canonicalRoot, "project", merged, warnings);
        }
        return new RegistrySnapshot(merged, warnings);
    }

    public static Path defaultUserPresetDir() {
        String home = System.getProperty("user.home");
        if (home == null || home.isBlank()) {
            return null;
        }
        return Path.of(home, ".protege-mcp", "policy-presets");
    }

    private static List<String> loadBuiltinIds(List<PresetWarning> warnings) {
        try (InputStream in = PolicyPresetRegistry.class.getResourceAsStream(BUILTIN_INDEX_RESOURCE)) {
            if (in == null) {
                warnings.add(new PresetWarning(BUILTIN_INDEX_RESOURCE, "builtin_index_missing",
                        "Built-in preset index resource missing: " + BUILTIN_INDEX_RESOURCE));
                return List.of("general");
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> ids = new ArrayList<>();
            for (String line : text.split("\\R")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    ids.add(trimmed);
                }
            }
            return ids.isEmpty() ? List.of("general") : List.copyOf(ids);
        } catch (IOException e) {
            warnings.add(new PresetWarning(BUILTIN_INDEX_RESOURCE, "builtin_index_unreadable",
                    "Failed to read built-in preset index: " + e.getMessage()));
            return List.of("general");
        }
    }

    private static void loadBuiltin(String id, Map<String, PolicyPreset> out,
            List<PresetWarning> warnings) {
        String resource = "/policy-presets/" + id + ".yaml";
        try (InputStream in = PolicyPresetRegistry.class.getResourceAsStream(resource)) {
            if (in == null) {
                warnings.add(new PresetWarning(resource, "builtin_missing",
                        "Built-in preset resource missing: " + resource));
                return;
            }
            byte[] bytes = in.readAllBytes();
            PolicyPreset preset = parseAndValidate(bytes, "builtin", resource);
            out.put(preset.id(), preset);
        } catch (Exception e) {
            warnings.add(new PresetWarning(resource, "builtin_invalid",
                    "Failed to load built-in preset " + resource + ": " + e.getMessage()));
        }
    }

    private static void loadExternalDir(Path dir, Path confinementRoot, String sourceKind,
            Map<String, PolicyPreset> out, List<PresetWarning> warnings) {
        if (!Files.exists(dir)) {
            return;
        }
        if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir)) {
            warnings.add(new PresetWarning(dir.toString(), "preset_dir_invalid",
                    "Preset directory must be a regular directory (not a symlink)."));
            return;
        }
        final Path realDir;
        try {
            realDir = dir.toRealPath();
        } catch (IOException e) {
            warnings.add(new PresetWarning(dir.toString(), "preset_dir_unreadable",
                    "Cannot resolve preset directory: " + e.getMessage()));
            return;
        }
        if (confinementRoot != null) {
            try {
                Path realRoot = confinementRoot.toRealPath();
                if (!realDir.startsWith(realRoot)) {
                    warnings.add(new PresetWarning(dir.toString(), "preset_dir_escape",
                            "Project preset directory escapes project_root."));
                    return;
                }
            } catch (IOException e) {
                warnings.add(new PresetWarning(dir.toString(), "preset_root_unreadable",
                        "Cannot resolve project_root: " + e.getMessage()));
                return;
            }
        }

        List<Path> candidates = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(realDir, "*.yaml")) {
            for (Path entry : stream) {
                candidates.add(entry);
            }
        } catch (IOException e) {
            warnings.add(new PresetWarning(realDir.toString(), "preset_dir_scan_failed",
                    "Cannot list preset directory: " + e.getMessage()));
            return;
        }
        candidates.sort(Comparator.comparing(p -> p.getFileName().toString()));

        for (Path file : candidates) {
            if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) {
                warnings.add(new PresetWarning(file.toString(), "preset_not_regular_file",
                        "Skipped non-regular or symlink preset file."));
                continue;
            }
            if (confinementRoot != null) {
                try {
                    Path realFile = file.toRealPath();
                    Path realRoot = confinementRoot.toRealPath();
                    if (!realFile.startsWith(realRoot)) {
                        warnings.add(new PresetWarning(file.toString(), "preset_file_escape",
                                "Skipped preset file escaping project_root."));
                        continue;
                    }
                } catch (IOException e) {
                    warnings.add(new PresetWarning(file.toString(), "preset_unreadable",
                            "Cannot resolve preset file: " + e.getMessage()));
                    continue;
                }
            }
            try {
                long size = Files.size(file);
                if (size > MAX_PRESET_BYTES) {
                    warnings.add(new PresetWarning(file.toString(), "preset_too_large",
                            "Preset exceeds " + MAX_PRESET_BYTES + " bytes."));
                    continue;
                }
                byte[] bytes = Files.readAllBytes(file);
                PolicyPreset preset = parseAndValidate(bytes, sourceKind, file.toString());
                out.put(preset.id(), preset);
            } catch (Exception e) {
                warnings.add(new PresetWarning(file.toString(), "preset_invalid",
                        "Invalid preset file skipped: " + e.getMessage()));
            }
        }
    }

    static PolicyPreset parseAndValidate(byte[] bytes, String sourceKind, String sourceLocation)
            throws IOException {
        if (bytes.length > MAX_PRESET_BYTES) {
            throw new IOException("Preset exceeds " + MAX_PRESET_BYTES + " bytes");
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        rejectYamlAliases(text);
        Map<String, Object> raw = YAML.readValue(bytes, new TypeReference<LinkedHashMap<String, Object>>() { });
        if (raw == null || raw.isEmpty()) {
            throw new IOException("Preset YAML is empty");
        }
        JsonNode jsonNode = JSON.valueToTree(raw);
        List<Error> errors = VALIDATOR.validate(jsonNode);
        if (!errors.isEmpty()) {
            throw new IOException("Schema validation failed: " + errors.get(0).getMessage());
        }
        int version = ((Number) raw.get("preset_version")).intValue();
        String id = Objects.toString(raw.get("id"), "").trim().toLowerCase(Locale.ROOT);
        String displayName = Objects.toString(raw.get("display_name"), "").trim();
        String description = Objects.toString(raw.get("description"), "").trim();
        String defaultRootArtifact = Objects.toString(raw.get("default_root_artifact"), "").trim();
        String owlProfile = Objects.toString(raw.get("owl_profile"), "DL").trim();
        String defaultReasoner = raw.get("default_reasoner") instanceof String s && !s.isBlank()
                ? s.trim() : null;

        Map<String, String> prefixes = stringMap(raw.get("prefixes"));
        Map<String, Object> annotations = objectMap(raw.get("annotations"));
        Map<String, Object> iriPolicy = objectMap(raw.get("iri_policy"));
        Map<String, Object> lifecycle = objectMap(raw.get("lifecycle"));
        Map<String, Object> validationDefaults = objectMap(raw.get("validation_defaults"));
        List<PolicyPreset.RecommendedInvariant> invariants = parseInvariants(raw.get("recommended_invariants"));
        List<String> guidanceNotes = stringList(raw.get("guidance_notes"));
        String optionalYamlComments = raw.get("optional_yaml_comments") instanceof String s && !s.isBlank()
                ? s : null;

        return new PolicyPreset(
                version, id, displayName, description, defaultRootArtifact, owlProfile,
                defaultReasoner, prefixes, annotations, iriPolicy, lifecycle,
                validationDefaults, invariants, guidanceNotes, optionalYamlComments,
                sourceKind, sourceLocation);
    }

    private static List<PolicyPreset.RecommendedInvariant> parseInvariants(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<PolicyPreset.RecommendedInvariant> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                out.add(new PolicyPreset.RecommendedInvariant(
                        Objects.toString(m.get("id"), ""),
                        Objects.toString(m.get("description"), ""),
                        Objects.toString(m.get("query"), "")));
            }
        }
        return out;
    }

    private static Map<String, String> stringMap(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : m.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                out.put(entry.getKey().toString(), entry.getValue().toString());
            }
        }
        return out;
    }

    private static Map<String, Object> objectMap(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : m.entrySet()) {
            if (entry.getKey() != null) {
                out.put(entry.getKey().toString(), entry.getValue());
            }
        }
        return out;
    }

    private static List<String> stringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                out.add(item.toString());
            }
        }
        return out;
    }

    private static void rejectYamlAliases(String yamlText) throws IOException {
        for (String line : yamlText.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                continue;
            }
            if (trimmed.contains(" &") || trimmed.startsWith("&")
                    || trimmed.contains(" *") || trimmed.startsWith("*")
                    || trimmed.contains("<<:")) {
                // Allow quoted strings or comments, only reject actual YAML anchor/alias tokens.
                if (trimmed.matches(".*(^|\\s)[&*][A-Za-z0-9_-]+.*") || trimmed.startsWith("<<:")) {
                    throw new IOException("YAML aliases and anchors are not permitted in policy presets.");
                }
            }
        }
    }

    private static ObjectMapper createYamlMapper() {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(32);
        options.setCodePointLimit(MAX_PRESET_BYTES);
        YAMLFactory factory = YAMLFactory.builder().loaderOptions(options).build();
        return new ObjectMapper(factory);
    }

    private static Schema loadValidator() {
        try (InputStream in = PolicyPresetRegistry.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing schema resource: " + SCHEMA_RESOURCE);
            }
            JsonNode schemaNode = JSON.readTree(in);
            return SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(schemaNode);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load preset schema", e);
        }
    }
}
