package io.github.hakjuoh.protege_mcp.policy;

import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.error;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.message;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.rawString;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.networknt.schema.Error;
import com.networknt.schema.ExecutionContext;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;

import io.github.hakjuoh.protege_mcp.contracts.JsonMaps;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.Discovery;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PathIdentity;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PolicyChangedDuringReadException;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PolicySourcePin;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.ReadInterlock;

/** Policy file discovery, source pinning, stable byte capture, and schema/budget parsing. */
final class ProjectPolicyDiscovery {

    static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final ObjectMapper YAML = PolicyYaml.readerMapper(
            (int) ProjectPolicyLoader.MAX_POLICY_BYTES);
    private static final Map<String, Object> SCHEMA = loadSchema();
    private static final Set<String> KNOWN_SCHEMA_KEYS = collectSchemaPropertyKeys(SCHEMA);
    private static final SchemaRegistry SCHEMA_REGISTRY =
            SchemaRegistry.withDialect(Dialects.getDraft202012());
    private static final Schema VALIDATOR = compiledSchema(SCHEMA);

    private ProjectPolicyDiscovery() {
    }

    static byte[] captureStablePolicyBytes(PolicySourcePin pin) throws IOException {
        Objects.requireNonNull(pin, "pin");
        if (!pin.isCurrent()) {
            throw new PolicyChangedDuringReadException(
                    "Project policy source or project anchor changed after secure discovery.");
        }
        Path normalized = pin.source();
        if (Files.isSymbolicLink(normalized)) {
            throw new IOException("Project policy files must not be symbolic links");
        }
        Path path = normalized.toRealPath();
        if (!path.equals(normalized)) {
            throw new PolicyChangedDuringReadException(
                    "Project policy path changed after secure discovery.");
        }
        BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!before.isRegularFile()) throw new IOException("Project policy is not a regular file");
        if (before.size() > ProjectPolicyLoader.MAX_POLICY_BYTES) {
            throw new IOException("Project policy is too large");
        }
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        byte[] bytes = readStablePolicyBytes(path, options, () -> { });
        BasicFileAttributes after = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!path.toRealPath().equals(path)
                || !Objects.equals(before.fileKey(), after.fileKey())
                || before.size() != after.size()
                || !before.lastModifiedTime().equals(after.lastModifiedTime())) {
            throw new PolicyChangedDuringReadException(
                    "Project policy identity changed while it was being read.");
        }
        if (bytes.length > ProjectPolicyLoader.MAX_POLICY_BYTES) {
            throw new IOException("Project policy is too large");
        }
        if (!pin.isCurrent()) {
            throw new PolicyChangedDuringReadException(
                    "Project policy source or project anchor changed while it was being read.");
        }
        return bytes;
    }

    static PolicySourcePin pinCanonicalPolicy(Path source, Path trustedProjectAnchor)
            throws IOException {
        if (source == null || trustedProjectAnchor == null) {
            throw new IllegalArgumentException("source and trustedProjectAnchor must not be null");
        }
        Path normalizedSource = source.toAbsolutePath().normalize();
        Path normalizedRoot = trustedProjectAnchor.toAbsolutePath().normalize();
        Path realSource = normalizedSource.toRealPath();
        Path realRoot = normalizedRoot.toRealPath();
        if (!realSource.equals(normalizedSource) || !realRoot.equals(normalizedRoot)
                || !realSource.startsWith(realRoot)
                || !canonicalProjectAnchor(realSource).equals(realRoot)) {
            throw new IOException("policy source or project anchor is not canonical");
        }
        return new PolicySourcePin(realSource, realRoot,
                PathIdentity.source(realSource), PathIdentity.directory(realRoot));
    }

    static Path canonicalProjectAnchor(Path canonicalSource) {
        if (canonicalSource == null) {
            throw new IllegalArgumentException("canonicalSource must not be null");
        }
        Path source = canonicalSource.toAbsolutePath().normalize();
        Path parent = source.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("canonicalSource must have a parent directory");
        }
        return projectRootAnchor(parent).toAbsolutePath().normalize();
    }

    static ProjectPolicy read(Discovery discovery, String activeOntologyIri,
            Collection<String> installedReasoners, boolean forbidExternalPaths,
            ReadInterlock beforeParse, ReadInterlock afterSemanticValidation) {
        return read(discovery, activeOntologyIri, installedReasoners, forbidExternalPaths,
                false, beforeParse, afterSemanticValidation);
    }

    static ProjectPolicy read(Discovery discovery, String activeOntologyIri,
            Collection<String> installedReasoners, boolean forbidExternalPaths,
            boolean deferInteropManifest,
            ReadInterlock beforeParse, ReadInterlock afterSemanticValidation) {
        List<PolicyIssue> issues = new PolicyIssues();
        Path path;
        BasicFileAttributes capturedAttributes;
        try {
            if (discovery.sourcePin() == null || !discovery.sourcePin().isCurrent()) {
                issues.add(error("policy_changed_during_read", "policy_path",
                        "Project policy source or project anchor changed after discovery."));
                return result(discovery.kind(), discovery.path().toAbsolutePath().normalize(), null, null,
                        Collections.emptyMap(), Collections.emptyMap(), issues);
            }
            if (Files.isSymbolicLink(discovery.path())) {
                issues.add(error("policy_symlink_forbidden", "policy_path",
                        "Project policy files must not be symbolic links."));
                return result(discovery.kind(), discovery.path().toAbsolutePath().normalize(), null, null,
                        Collections.emptyMap(), Collections.emptyMap(), issues);
            }
            path = discovery.path().toRealPath();
            if (discovery.trustedRoot() != null && !path.startsWith(discovery.trustedRoot())) {
                issues.add(error("policy_symlink_escape", "policy_path",
                        "Discovered project policy resolves outside the ontology directory being searched."));
                return result(discovery.kind(), discovery.path().toAbsolutePath().normalize(), null, null,
                        Collections.emptyMap(), Collections.emptyMap(), issues);
            }
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path)) {
                issues.add(error("policy_not_file", "policy_path", "Policy is not a regular file: " + path));
                return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                        Collections.emptyMap(), issues);
            }
            capturedAttributes = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            long size = capturedAttributes.size();
            if (size > ProjectPolicyLoader.MAX_POLICY_BYTES) {
                issues.add(error("policy_too_large", "policy_path", "Policy is " + size
                        + " bytes; the maximum is " + ProjectPolicyLoader.MAX_POLICY_BYTES + "."));
                return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                        Collections.emptyMap(), issues);
            }
        } catch (IOException e) {
            issues.add(error("policy_unreadable", "policy_path", "Could not resolve/read policy: "
                    + message(e)));
            return result(discovery.kind(), discovery.path().toAbsolutePath().normalize(), null, null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }

        byte[] bytes;
        try {
            Set<OpenOption> readOptions = Set.of(StandardOpenOption.READ,
                    LinkOption.NOFOLLOW_LINKS);
            bytes = readStablePolicyBytes(path, readOptions, () -> { });
            if (bytes.length > ProjectPolicyLoader.MAX_POLICY_BYTES) {
                issues.add(error("policy_too_large", "policy_path", "Policy exceeds the maximum of "
                        + ProjectPolicyLoader.MAX_POLICY_BYTES + " bytes."));
                return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                        Collections.emptyMap(), issues);
            }
            Path resolvedAfterRead = path.toRealPath();
            BasicFileAttributes afterRead = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!resolvedAfterRead.equals(path)
                    || discovery.trustedRoot() != null
                            && !resolvedAfterRead.startsWith(discovery.trustedRoot())
                    || !Objects.equals(capturedAttributes.fileKey(), afterRead.fileKey())
                    || capturedAttributes.size() != afterRead.size()
                    || !capturedAttributes.lastModifiedTime().equals(afterRead.lastModifiedTime())) {
                issues.add(error("policy_changed_during_read", "policy_path",
                        "Project policy identity changed while it was being read."));
                return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                        Collections.emptyMap(), issues);
            }
        } catch (PolicyChangedDuringReadException e) {
            issues.add(error("policy_changed_during_read", "policy_path", e.getMessage()));
            return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                    Collections.emptyMap(), issues);
        } catch (IOException | RuntimeException e) {
            issues.add(error("policy_unreadable", "policy_path", "Could not read policy: "
                    + message(e)));
            return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                    Collections.emptyMap(), issues);
        }

        try {
            beforeParse.run();
        } catch (IOException | RuntimeException changed) {
            issues.add(error("policy_changed_during_read", "policy_path",
                    "Project policy source changed before validation."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }
        return parse(discovery, path, bytes, activeOntologyIri, installedReasoners,
                forbidExternalPaths, deferInteropManifest, afterSemanticValidation);
    }

    static ProjectPolicy parse(Discovery discovery, Path path, byte[] bytes,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths, ReadInterlock afterSemanticValidation) {
        return parse(discovery, path, bytes, activeOntologyIri, installedReasoners,
                forbidExternalPaths, false, afterSemanticValidation);
    }

    static ProjectPolicy parse(Discovery discovery, Path path, byte[] bytes,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths, boolean deferInteropManifest,
            ReadInterlock afterSemanticValidation) {
        List<PolicyIssue> issues = new PolicyIssues();
        if (bytes.length > ProjectPolicyLoader.MAX_POLICY_BYTES) {
            issues.add(error("policy_too_large", "policy_path", "Policy is " + bytes.length
                    + " bytes; the maximum is " + ProjectPolicyLoader.MAX_POLICY_BYTES + "."));
            return result(discovery.kind(), path, null, null, Collections.emptyMap(),
                    Collections.emptyMap(), issues);
        }

        Map<String, Object> parsed;
        try {
            PolicyYaml.rejectAliases(YAML, bytes, "project policies");
            parsed = YAML.readValue(bytes, new TypeReference<LinkedHashMap<String, Object>>() { });
            if (parsed == null) {
                throw new IOException("document is empty");
            }
        } catch (IOException | RuntimeException e) {
            issues.add(error("yaml_invalid", null, "Policy YAML could not be parsed safely."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }

        Object rawVersion = parsed.get("plugin_version");
        Object legacyVersion = parsed.get("version");
        PolicyVersionRange range = PolicyVersionRange.parse(rawVersion);
        if (range == null) {
            boolean legacyPluginVersion = rawVersion instanceof Number;
            boolean legacyVersionKey = rawVersion == null && legacyVersion instanceof Number;
            String example = "\"" + PolicyVersionRange.currentRange() + "\"";
            if (legacyVersionKey) {
                issues.add(error("unsupported_plugin_version", "version",
                        "Legacy integer policy field 'version: " + legacyVersion
                                + "' is no longer supported; rename 'version' to 'plugin_version: "
                                + example + "' and remove the 'version' key (for example, "
                                + "write_project_policy with patch={\"plugin_version\": "
                                + example + ", \"version\": null})."));
            } else {
                issues.add(error(legacyPluginVersion ? "unsupported_plugin_version" : "schema_invalid",
                        "plugin_version",
                        legacyPluginVersion
                                ? "Integer policy versions are no longer supported; set plugin_version to a"
                                        + " plugin version range such as " + example + "."
                                : "Policy plugin_version must be a plugin version range such as "
                                        + example + "."));
            }
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }
        if (!range.accepts(PolicyVersionRange.runtimeVersion())) {
            issues.add(error("plugin_version_unsatisfied", "plugin_version",
                    "Policy plugin_version \"" + range.text() + "\" does not accept the running plugin version "
                            + PolicyVersionRange.runtimeVersion() + "."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }
        if (exceedsExpandedScalarBudget(parsed, ProjectPolicyLoader.MAX_EXPANDED_SCALAR_BYTES)) {
            issues.add(error("policy_scalar_budget_exceeded", null,
                    "Expanded policy scalar content exceeds " + ProjectPolicyLoader.MAX_EXPANDED_SCALAR_BYTES
                            + " UTF-8 bytes."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }
        if (exceedsStructureBudget(parsed, ProjectPolicyLoader.MAX_POLICY_NODES)) {
            issues.add(error("policy_structure_too_large", null,
                    "Policy structure exceeds the maximum of " + ProjectPolicyLoader.MAX_POLICY_NODES
                            + " parsed nodes."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }

        if (parsed.containsKey("version")) {
            issues.add(error("schema_invalid", "version",
                    "Legacy 'version' key is not allowed alongside 'plugin_version'; remove the "
                            + "'version' key (for example, write_project_policy with "
                            + "patch={\"version\": null})."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }

        Optional<String> schemaFailure = firstSchemaViolation(VALIDATOR, parsed);
        if (schemaFailure.isPresent()) {
            String violationPath = schemaFailure.get().isEmpty() ? null : schemaFailure.get();
            issues.add(error("schema_invalid", violationPath,
                    "Policy does not conform to the project-policy schema."));
            return result(discovery.kind(), path, discovery.trustedRoot(), null,
                    Collections.emptyMap(), Collections.emptyMap(), issues);
        }

        issues.addAll(PolicyFeatures.versionIssues(parsed, range));

        boolean authoredRoCrateFormat = JsonMaps.object(
                JsonMaps.object(parsed, "interoperability"), "metadata").containsKey("format");
        Map<String, Object> effective = ProjectPolicyDefaults.defaults(parsed);
        Path projectRoot = resolveProjectRoot(discovery.trustedRoot(),
                rawString(effective, "project_root"), issues);
        if (!sourceStillPinned(discovery.sourcePin())) {
            issues.add(error("policy_changed_during_validation", "policy_path",
                    "Project policy source or project anchor changed before validation."));
            return result(discovery.kind(), path, projectRoot, digest(effective), effective,
                    Collections.emptyMap(), issues);
        }
        Map<String, List<Path>> assets = new LinkedHashMap<>();
        ProjectPolicySemanticValidator.semanticValidation(effective, path, projectRoot,
                installedReasoners, !authoredRoCrateFormat, forbidExternalPaths,
                deferInteropManifest, assets, issues);
        try {
            afterSemanticValidation.run();
        } catch (IOException | RuntimeException changed) {
            issues.add(error("policy_changed_during_validation", "policy_path",
                    "Project policy source or project anchor changed during validation."));
            assets.clear();
            return result(discovery.kind(), path, projectRoot, digest(effective), effective,
                    assets, issues);
        }
        if (!sourceStillPinned(discovery.sourcePin())) {
            issues.add(error("policy_changed_during_validation", "policy_path",
                    "Project policy source or project anchor changed during validation."));
            assets.clear();
        }
        return result(discovery.kind(), path, projectRoot, digest(effective), effective, assets, issues);
    }

    static Discovery discover(Path explicit, Path ontologyDocument) {
        if (explicit != null) {
            try {
                Path normalized = explicit.toAbsolutePath().normalize();
                if (Files.isSymbolicLink(normalized)) {
                    return new Discovery("explicit", null,
                            error("policy_symlink_forbidden", "policy_path",
                                    "Project policy files must not be symbolic links."));
                }
                if (!Files.exists(normalized)) {
                    return new Discovery("explicit", null, error("policy_not_found", "policy_path",
                            "Explicit policy does not exist: " + normalized));
                }
                Path anchor = canonicalProjectAnchor(normalized).toRealPath();
                Path real = normalized.toRealPath();
                if (!real.startsWith(anchor) || !canonicalProjectAnchor(real).equals(anchor)) {
                    return new Discovery("explicit", null,
                            error("policy_symlink_escape", "policy_path",
                                    "Explicit project policy resolves outside its project anchor."));
                }
                PolicySourcePin pin = pinCanonicalPolicy(real, anchor);
                return new Discovery("explicit", real, null, anchor, pin);
            } catch (InvalidPathException e) {
                return new Discovery("explicit", null, error("policy_path_invalid", "policy_path",
                        "Explicit policy path is invalid: " + message(e)));
            } catch (IOException e) {
                return new Discovery("explicit", null,
                        error("policy_path_unresolvable", "policy_path",
                                "Could not resolve the explicit policy anchor."));
            }
        }
        if (ontologyDocument == null) {
            return new Discovery("none", null, null);
        }
        Path start = Files.isDirectory(ontologyDocument) ? ontologyDocument
                : ontologyDocument.toAbsolutePath().normalize().getParent();
        for (Path current = start; current != null; current = current.getParent()) {
            Path candidate = current.resolve(ProjectPolicyLoader.DEFAULT_RELATIVE_PATH);
            if (Files.isSymbolicLink(candidate)) {
                return new Discovery("discovered", null,
                        error("policy_symlink_forbidden", "policy_path",
                                "Discovered project policy must not be a symbolic link."));
            }
            if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Path root = current.toRealPath();
                    Path source = candidate.toRealPath();
                    if (!source.startsWith(root)
                            || !canonicalProjectAnchor(source).equals(root)) {
                        return new Discovery("discovered", null,
                                error("policy_symlink_escape", "policy_path",
                                        "Discovered project policy resolves outside the ontology directory being searched."));
                    }
                    PolicySourcePin pin = pinCanonicalPolicy(source, root);
                    return new Discovery("discovered", source, null, root, pin);
                } catch (IOException e) {
                    return new Discovery("discovered", null,
                            error("policy_path_unresolvable", "policy_path",
                                    "Could not resolve the policy discovery anchor."));
                }
            }
        }
        return new Discovery("none", null, null);
    }

    static ProjectPolicy invalidDiscovery(Discovery discovery) {
        return new ProjectPolicy(true, discovery.kind(), null, null, null,
                Collections.emptyMap(), Collections.emptyMap(), List.of(discovery.issue()));
    }

    static ProjectPolicy invalidCapturedPolicy(Path path, String message) {
        List<PolicyIssue> issues = new PolicyIssues();
        issues.add(error("policy_changed_during_read", "policy_path", message));
        return result("explicit", path, null, null, Collections.emptyMap(),
                Collections.emptyMap(), issues);
    }

    static byte[] readStablePolicyBytes(Path path, Set<OpenOption> readOptions,
            ReadInterlock interlock) throws IOException {
        byte[] first = readPolicyBytesOnce(path, readOptions);
        interlock.run();
        byte[] second = readPolicyBytesOnce(path, readOptions);
        if (!Arrays.equals(first, second)) {
            throw new PolicyChangedDuringReadException(
                    "Project policy content changed while it was being read.");
        }
        return first;
    }

    private static byte[] readPolicyBytesOnce(Path path, Set<OpenOption> readOptions)
            throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(path, readOptions);
                InputStream input = Channels.newInputStream(channel)) {
            return input.readNBytes(Math.toIntExact(ProjectPolicyLoader.MAX_POLICY_BYTES + 1));
        }
    }

    private static ProjectPolicy result(String discovery, Path path, Path projectRoot, String digest,
            Map<String, Object> effective, Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        List<PolicyIssue> boundedIssues = boundedIssues(issues);
        return new ProjectPolicy(true, discovery, path, projectRoot, digest, effective, assets,
                boundedIssues);
    }

    /**
     * A policy stored in a directory named {@code .protege-mcp} governs the project that CONTAINS
     * that directory (the canonical {@code <project>/.protege-mcp/project.yaml} layout), so its
     * anchor is the parent; a policy anywhere else anchors at its own directory. Relative asset
     * paths and {@code project_root} both resolve against this anchor — otherwise a discovered
     * policy could only reach files inside {@code .protege-mcp/} and the documented layout, where
     * sources sit beside that directory, could never validate.
     */
    private static Path projectRootAnchor(Path policyDir) {
        Path name = policyDir.getFileName();
        Path parent = policyDir.getParent();
        return name != null && parent != null && ".protege-mcp".equals(name.toString())
                ? parent : policyDir;
    }

    static Path resolveProjectRoot(Path anchor, String configured, List<PolicyIssue> issues) {
        if (anchor == null) {
            issues.add(error("project_root_invalid", "project_root",
                    "Project root anchor is unavailable."));
            return null;
        }
        Path candidate = anchor.resolve(configured == null ? "." : configured).normalize();
        if (!candidate.startsWith(anchor.normalize())) {
            issues.add(error("project_root_escape", "project_root",
                    "project_root must name the project base directory or a descendant."));
            return null;
        }
        try {
            Path realAnchor = anchor.toRealPath();
            Path real = candidate.toRealPath();
            if (!realAnchor.equals(anchor) || !Files.isDirectory(real) || !real.startsWith(anchor)) {
                issues.add(error("project_root_invalid", "project_root",
                        "project_root must resolve to a directory at or below " + anchor
                                + ": " + candidate));
                return null;
            }
            return real;
        } catch (IOException e) {
            issues.add(error("project_root_missing", "project_root",
                    "project_root does not resolve to an existing directory: " + candidate));
            return null;
        }
    }

    private static boolean sourceStillPinned(PolicySourcePin pin) {
        return pin != null && pin.isCurrent();
    }

    private static String digest(Map<String, Object> effective) {
        try {
            byte[] canonical = JSON.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsBytes(effective);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical);
            StringBuilder out = new StringBuilder("sha256:");
            for (byte b : hash) {
                out.append(Character.forDigit((b >>> 4) & 0xf, 16));
                out.append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not digest validated policy", e);
        }
    }

    private static Map<String, Object> loadSchema() {
        try (InputStream in = ProjectPolicyLoader.class.getResourceAsStream(
                "/schema/project-policy.schema.json")) {
            if (in == null) {
                throw new IllegalStateException("Packaged project-policy schema is missing");
            }
            return JSON.readValue(in, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (IOException e) {
            throw new IllegalStateException("Could not load project-policy schema", e);
        }
    }

    private static Schema compiledSchema(Map<String, Object> schema) {
        return SCHEMA_REGISTRY.getSchema(JSON.valueToTree(schema));
    }

    private static Optional<String> firstSchemaViolation(Schema schema, Map<String, Object> value) {
        List<Error> errors = schema.validate(JSON.valueToTree(value),
                (Consumer<ExecutionContext>) context -> context.setFailFast(true));
        if (errors.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(safeSchemaPath(errors.get(0)));
    }

    private static String safeSchemaPath(Error error) {
        if (error == null || error.getInstanceLocation() == null) {
            return "";
        }
        String raw = String.valueOf(error.getInstanceLocation()).trim();
        if (raw.isEmpty() || "$".equals(raw) || "/".equals(raw)) {
            return "";
        }
        if (raw.startsWith("$.")) {
            raw = raw.substring(2);
        } else if (raw.startsWith("$")) {
            raw = raw.substring(1);
        }
        if (raw.startsWith("/")) {
            raw = raw.substring(1);
        }
        String normalized = raw.replace('/', '.');
        String[] parts = normalized.split("\\.");
        List<String> safe = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (part.matches("[0-9]+")) {
                safe.add(part);
                continue;
            }
            int bracket = part.indexOf('[');
            String base = bracket >= 0 ? part.substring(0, bracket) : part;
            String suffix = bracket >= 0 ? part.substring(bracket) : "";
            if (!KNOWN_SCHEMA_KEYS.contains(base)
                    || (!suffix.isEmpty() && !suffix.matches("(?:\\[[0-9]+\\])+"))) {
                return "";
            }
            safe.add(part);
        }
        return String.join(".", safe);
    }

    private static Set<String> collectSchemaPropertyKeys(Map<String, Object> schema) {
        Set<String> keys = new LinkedHashSet<>();
        ArrayDeque<Object> stack = new ArrayDeque<>();
        stack.push(schema);
        while (!stack.isEmpty()) {
            Object cur = stack.pop();
            if (cur instanceof Map<?, ?> map) {
                Object props = map.get("properties");
                if (props instanceof Map<?, ?> propMap) {
                    for (Object k : propMap.keySet()) {
                        if (k instanceof String s && !s.isBlank()) {
                            keys.add(s);
                        }
                    }
                }
                for (Object v : map.values()) {
                    if (v instanceof Map<?, ?> || v instanceof Collection<?>) {
                        stack.push(v);
                    }
                }
            } else if (cur instanceof Collection<?> col) {
                for (Object v : col) {
                    if (v instanceof Map<?, ?> || v instanceof Collection<?>) {
                        stack.push(v);
                    }
                }
            }
        }
        return Collections.unmodifiableSet(keys);
    }

    private static boolean exceedsStructureBudget(Object root, int maximum) {
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.add(root);
        long nodes = 0;
        while (!pending.isEmpty()) {
            Object value = pending.removeLast();
            if (++nodes > maximum) return true;
            if (value instanceof Map<?, ?> map) {
                nodes += map.size();
                if (nodes > maximum) return true;
                for (Object nested : map.values()) {
                    if (nested == null) {
                        if (++nodes > maximum) return true;
                    } else {
                        pending.add(nested);
                    }
                }
            } else if (value instanceof Collection<?> collection) {
                for (Object nested : collection) {
                    if (nested == null) {
                        if (++nodes > maximum) return true;
                    } else {
                        pending.add(nested);
                    }
                }
            }
        }
        return false;
    }

    private static boolean exceedsExpandedScalarBudget(Object root, long maximum) {
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.add(root);
        long bytes = 0;
        while (!pending.isEmpty()) {
            Object value = pending.removeLast();
            if (value instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    bytes += utf8Length(String.valueOf(entry.getKey()));
                    if (bytes > maximum) return true;
                    if (entry.getValue() != null) pending.add(entry.getValue());
                }
            } else if (value instanceof Collection<?> collection) {
                collection.stream().filter(Objects::nonNull).forEach(pending::add);
            } else if (value instanceof CharSequence text) {
                bytes += utf8Length(text);
                if (bytes > maximum) return true;
            }
        }
        return false;
    }

    private static long utf8Length(CharSequence value) {
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current <= 0x7f) {
                bytes++;
            } else if (current <= 0x7ff) {
                bytes += 2;
            } else if (Character.isHighSurrogate(current) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    private static List<PolicyIssue> boundedIssues(List<PolicyIssue> issues) {
        boolean truncated = issues instanceof PolicyIssues bounded && bounded.truncated;
        if (!truncated && issues.size() <= ProjectPolicyLoader.MAX_POLICY_ISSUES) return issues;
        List<PolicyIssue> bounded = new ArrayList<>(
                issues.subList(0, ProjectPolicyLoader.MAX_POLICY_ISSUES - 1));
        bounded.add(error("policy_issues_truncated", null,
                "Policy validation produced more than " + ProjectPolicyLoader.MAX_POLICY_ISSUES
                        + " issues; remaining issues were omitted."));
        return bounded;
    }

    private static final class PolicyIssues extends ArrayList<PolicyIssue> {
        private static final long serialVersionUID = 1L;
        private boolean truncated;

        @Override
        public boolean add(PolicyIssue issue) {
            if (size() < ProjectPolicyLoader.MAX_POLICY_ISSUES) return super.add(issue);
            truncated = true;
            return false;
        }
    }
}
