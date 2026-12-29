package io.github.hakjuoh.protege_mcp.ro_crate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * General-purpose, ontology-agnostic JSON-LD document model for RO-Crate 1.0–1.3.
 *
 * <p>Supports arbitrary {@code @context} arrays (normative context URLs, additional external
 * profile/vocabulary context URLs, inline prefix maps, inline term definitions, and
 * {@code @vocab}), open {@code @graph} entity types, multi-valued {@code @type}s,
 * detached crates and non-{@code ./} root {@code @id}s (such as {@code arcp://}, {@code ark:},
 * or {@code https://}), and iterative CRUD mutations without hardcoding any single profile or
 * {@code mainEntity}.
 */
public final class RoCrateDocument {

    public static final long MAX_BYTES = 16L * 1024L * 1024L;
    public static final int MAX_ENTITIES = 50_000;

    private static final Pattern SCHEME_IRI = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:.*");
    private static final ObjectMapper STRICT_JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(100)
                    .maxStringLength((int) MAX_BYTES)
                    .build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final ObjectMapper PRETTY_JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private RoCrateVersion version;
    private String descriptorId;
    private String rootId;
    private final List<Object> contextEntries;
    private final LinkedHashMap<String, Map<String, Object>> entities;
    private final List<String> duplicateIds;
    private final int missingIdCount;

    private RoCrateDocument(RoCrateVersion version, String descriptorId, String rootId,
            List<Object> contextEntries, LinkedHashMap<String, Map<String, Object>> entities,
            List<String> duplicateIds, int missingIdCount) {
        this.version = version == null ? RoCrateVersion.V1_2 : version;
        this.descriptorId = descriptorId == null || descriptorId.isBlank()
                ? this.version.metadataFile() : descriptorId;
        this.rootId = rootId == null || rootId.isBlank() ? "./" : rootId;
        this.contextEntries = new ArrayList<>(contextEntries);
        this.entities = new LinkedHashMap<>(entities);
        this.duplicateIds = duplicateIds == null ? List.of() : List.copyOf(duplicateIds);
        this.missingIdCount = missingIdCount;
    }

    /** Create a minimal, spec-valid empty RO-Crate document. */
    public static RoCrateDocument createEmpty(RoCrateVersion version, String rootId,
            List<String> rootTypes, String name, String description, String datePublished) {
        RoCrateVersion effectiveVersion = version == null ? RoCrateVersion.V1_2 : version;
        String effectiveRootId = rootId == null || rootId.isBlank() ? "./" : rootId.trim();
        String descId = effectiveVersion.metadataFile();

        LinkedHashMap<String, Map<String, Object>> entities = new LinkedHashMap<>();
        Map<String, Object> descriptor = new LinkedHashMap<>();
        descriptor.put("@id", descId);
        descriptor.put("@type", "CreativeWork");
        descriptor.put("about", ref(effectiveRootId));
        descriptor.put("conformsTo", ref(effectiveVersion.specification()));
        entities.put(descId, descriptor);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("@id", effectiveRootId);
        List<String> normalizedTypes = normalizeRootTypes(rootTypes);
        root.put("@type", normalizedTypes.size() == 1 ? normalizedTypes.get(0) : normalizedTypes);
        if (name != null && !name.isBlank()) {
            root.put("name", name);
        }
        if (description != null && !description.isBlank()) {
            root.put("description", description);
        }
        if (datePublished != null && !datePublished.isBlank()) {
            root.put("datePublished", datePublished);
        }
        entities.put(effectiveRootId, root);

        List<Object> contexts = new ArrayList<>();
        contexts.add(effectiveVersion.context());
        return new RoCrateDocument(effectiveVersion, descId, effectiveRootId, contexts, entities,
                List.of(), 0);
    }

    /** Parse a bounded, strict JSON-LD RO-Crate file from disk without following symlinks. */
    public static RoCrateDocument parse(Path metadataFile) throws IOException {
        if (metadataFile == null) {
            throw new IllegalArgumentException("metadataFile must not be null");
        }
        Path normalized = metadataFile.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) {
            throw new IOException("RO-Crate metadata must not be a symbolic link: " + metadataFile);
        }
        if (!Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("RO-Crate metadata file not found: " + metadataFile);
        }
        long size = Files.size(normalized);
        if (size > MAX_BYTES) {
            throw new IOException("RO-Crate metadata exceeds maximum size of " + MAX_BYTES + " bytes");
        }
        return parse(Files.readAllBytes(normalized));
    }

    /** Parse a bounded, strict JSON-LD RO-Crate document from UTF-8 bytes. */
    @SuppressWarnings("unchecked")
    public static RoCrateDocument parse(byte[] bytes) throws IOException {
        if (bytes == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IOException("RO-Crate metadata exceeds maximum size of " + MAX_BYTES + " bytes");
        }
        JsonNode rootNode;
        try {
            rootNode = STRICT_JSON.readTree(bytes);
        } catch (IOException | RuntimeException invalid) {
            throw new IOException("RO-Crate metadata is not valid strict JSON: "
                    + invalid.getMessage(), invalid);
        }
        if (rootNode == null || !rootNode.isObject()) {
            throw new IOException("RO-Crate metadata must be a JSON object");
        }
        JsonNode graphNode = rootNode.get("@graph");
        if (graphNode == null || !graphNode.isArray()) {
            throw new IOException("RO-Crate metadata must contain a flattened @graph array");
        }
        if (graphNode.size() > MAX_ENTITIES) {
            throw new IOException("RO-Crate @graph exceeds maximum entity limit of " + MAX_ENTITIES);
        }

        List<Object> contexts = new ArrayList<>();
        JsonNode ctxNode = rootNode.get("@context");
        if (ctxNode != null && !ctxNode.isNull()) {
            if (ctxNode.isArray()) {
                for (JsonNode entry : ctxNode) {
                    contexts.add(STRICT_JSON.convertValue(entry, Object.class));
                }
            } else {
                contexts.add(STRICT_JSON.convertValue(ctxNode, Object.class));
            }
        }

        LinkedHashMap<String, Map<String, Object>> entities = new LinkedHashMap<>();
        List<String> duplicateIds = new ArrayList<>();
        int missingIdCount = 0;
        for (JsonNode entry : graphNode) {
            if (!entry.isObject()) {
                throw new IOException("Every @graph entry must be a JSON object");
            }
            Map<String, Object> map = (Map<String, Object>) STRICT_JSON.convertValue(
                    entry, LinkedHashMap.class);
            Object rawId = map.get("@id");
            String id;
            if (!(rawId instanceof String s) || s.isBlank()) {
                missingIdCount++;
                id = "_:missing-id-" + missingIdCount;
            } else {
                id = s;
            }
            if (entities.putIfAbsent(id, deepCopyMap(map)) != null) {
                duplicateIds.add(id);
            }
        }

        String descriptorId = findDescriptorId(entities);
        String rootId = findRootId(entities, descriptorId);
        RoCrateVersion detected = detectVersion(contexts, entities.get(descriptorId), descriptorId)
                .orElse(RoCrateVersion.V1_1);
        return new RoCrateDocument(detected, descriptorId, rootId, contexts, entities,
                duplicateIds, missingIdCount);
    }

    public RoCrateVersion version() {
        return version;
    }

    /** Switch the declared RO-Crate specification version and update descriptor/context accordingly. */
    public void setVersion(RoCrateVersion newVersion) {
        if (newVersion == null || newVersion == this.version) {
            return;
        }
        RoCrateVersion old = this.version;
        String oldDescId = this.descriptorId;
        String newDescId = newVersion.metadataFile();

        // Update normative context string in-place if present, else prepend.
        boolean replacedContext = false;
        for (int i = 0; i < contextEntries.size(); i++) {
            if (contextEntries.get(i) instanceof String s && matchesVersionContext(s, old)) {
                contextEntries.set(i, newVersion.context());
                replacedContext = true;
                break;
            }
        }
        if (!replacedContext && !contextEntries.contains(newVersion.context())) {
            contextEntries.add(0, newVersion.context());
        }

        // Update descriptor entity @id and conformsTo.
        Map<String, Object> desc = entities.remove(oldDescId);
        if (desc == null) {
            desc = new LinkedHashMap<>();
            desc.put("@type", "CreativeWork");
            desc.put("about", ref(rootId));
        }
        desc.put("@id", newDescId);
        desc.put("conformsTo", ref(newVersion.specification()));

        LinkedHashMap<String, Map<String, Object>> rebuilt = new LinkedHashMap<>();
        rebuilt.put(newDescId, desc);
        rebuilt.putAll(entities);
        entities.clear();
        entities.putAll(rebuilt);

        // Update profile entities' @type for 1.2+ formal profiles if they only had CreativeWork.
        if (newVersion.formalProfiles()) {
            for (String profileId : declaredProfiles()) {
                Map<String, Object> prof = entities.get(profileId);
                if (prof != null) {
                    List<String> types = typesOf(prof);
                    if (!types.contains("Profile")) {
                        List<String> updated = new ArrayList<>(types);
                        updated.add("Profile");
                        prof.put("@type", updated);
                    }
                }
            }
        }
        this.version = newVersion;
        this.descriptorId = newDescId;
    }

    public String descriptorId() {
        return descriptorId;
    }

    public String rootId() {
        return rootId;
    }

    /** Change the root Dataset @id (e.g. './' or detached/OCFL 'arcp://...', 'ark:...'). */
    public void setRootId(String newRootId) {
        if (newRootId == null || newRootId.isBlank() || newRootId.equals(this.rootId)) {
            return;
        }
        String trimmed = newRootId.trim();
        Map<String, Object> root = entities.remove(this.rootId);
        if (root == null) {
            root = new LinkedHashMap<>();
            root.put("@type", "Dataset");
        }
        root.put("@id", trimmed);
        entities.put(trimmed, root);

        Map<String, Object> desc = entities.get(this.descriptorId);
        if (desc != null) {
            desc.put("about", ref(trimmed));
        }
        this.rootId = trimmed;
    }

    /** True when the root Dataset @id is not './' (detached, OCFL, ARCP, ARK, or URI-rooted). */
    public boolean isDetached() {
        return !"./".equals(rootId);
    }

    public List<Object> contextEntries() {
        return Collections.unmodifiableList(contextEntries);
    }

    /** Add an external context URL or merge an inline prefix/term mapping object into @context. */
    @SuppressWarnings("unchecked")
    public void addContext(Object entry) {
        if (entry == null) {
            return;
        }
        if (entry instanceof String s) {
            String trimmed = s.trim();
            if (!trimmed.isEmpty() && !contextEntries.contains(trimmed)) {
                int insertAt = contextEntries.size();
                for (int i = 0; i < contextEntries.size(); i++) {
                    if (contextEntries.get(i) instanceof Map<?, ?>) {
                        insertAt = i;
                        break;
                    }
                }
                contextEntries.add(insertAt, trimmed);
            }
            return;
        }
        if (entry instanceof Map<?, ?> map && !map.isEmpty()) {
            // Merge into the last inline context map if one exists to keep @context compact.
            Map<String, Object> target = null;
            for (int i = contextEntries.size() - 1; i >= 0; i--) {
                if (contextEntries.get(i) instanceof Map<?, ?> existing) {
                    target = (Map<String, Object>) existing;
                    break;
                }
            }
            if (target == null) {
                target = new LinkedHashMap<>();
                contextEntries.add(target);
            }
            for (Map.Entry<?, ?> kv : map.entrySet()) {
                if (kv.getKey() instanceof String k && !k.isBlank() && kv.getValue() != null) {
                    target.put(k, deepCopyValue(kv.getValue()));
                }
            }
        }
    }

    /** Remove a context URL or a key from inline context maps. */
    @SuppressWarnings("unchecked")
    public void removeContext(String urlOrKey) {
        if (urlOrKey == null || urlOrKey.isBlank()) {
            return;
        }
        String trimmed = urlOrKey.trim();
        Iterator<Object> it = contextEntries.iterator();
        while (it.hasNext()) {
            Object entry = it.next();
            if (entry instanceof String s && s.equals(trimmed)) {
                // Never strip the active normative RO-Crate context.
                if (!matchesVersionContext(s, version)) {
                    it.remove();
                }
            } else if (entry instanceof Map<?, ?> map) {
                Map<String, Object> mutable = (Map<String, Object>) map;
                mutable.remove(trimmed);
                if (mutable.isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    /** Return all prefix -> namespace IRI bindings declared in inline @context maps. */
    public Map<String, String> inlinePrefixBindings() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Object entry : contextEntries) {
            if (entry instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> kv : map.entrySet()) {
                    if (kv.getKey() instanceof String key && !key.startsWith("@")
                            && kv.getValue() instanceof String val
                            && (val.endsWith("#") || val.endsWith("/"))
                            && isRemoteOrAbsoluteIri(val)) {
                        out.put(key, val);
                    }
                }
            }
        }
        return out;
    }

    /** Return all inline term definitions (exact IRI or expanded object) from inline @context maps. */
    public Map<String, Object> inlineTermDefinitions() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object entry : contextEntries) {
            if (entry instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> kv : map.entrySet()) {
                    if (kv.getKey() instanceof String key) {
                        out.put(key, kv.getValue());
                    }
                }
            }
        }
        return out;
    }

    public Map<String, Object> descriptor() {
        return entities.get(descriptorId);
    }

    public Map<String, Object> root() {
        return entities.get(rootId);
    }

    public Map<String, Object> entity(String id) {
        return entities.get(id);
    }

    public boolean hasEntity(String id) {
        return entities.containsKey(id);
    }

    public Map<String, Map<String, Object>> entities() {
        return Collections.unmodifiableMap(entities);
    }

    public int entityCount() {
        return entities.size();
    }

    /** Duplicate {@code @id}s encountered during parsing (reported as validation errors). */
    public List<String> duplicateIds() {
        return duplicateIds;
    }

    /** Count of {@code @graph} entities missing a non-empty {@code @id} during parsing. */
    public int missingIdCount() {
        return missingIdCount;
    }

    /**
     * Insert or update an entity in {@code @graph}. When {@code merge} is true and an entity with
     * the same {@code @id} already exists, properties are merged (with {@code null} values removing
     * the corresponding key); when {@code merge} is false, the entity is replaced wholesale.
     */
    public Map<String, Object> upsertEntity(Map<String, Object> entity, boolean merge) {
        if (entity == null) {
            throw new IllegalArgumentException("entity must not be null");
        }
        Object rawId = entity.get("@id");
        if (!(rawId instanceof String id) || id.isBlank()) {
            throw new IllegalArgumentException("entity must include a non-empty string @id");
        }
        Map<String, Object> existing = entities.get(id);
        if (existing == null || !merge) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> kv : entity.entrySet()) {
                if (kv.getValue() != null) {
                    copy.put(kv.getKey(), deepCopyValue(kv.getValue()));
                }
            }
            if (!copy.containsKey("@type")) {
                throw new IllegalArgumentException("new or replaced entity '" + id
                        + "' must declare @type");
            }
            entities.put(id, copy);
            return copy;
        }
        for (Map.Entry<String, Object> kv : entity.entrySet()) {
            if ("@id".equals(kv.getKey())) {
                continue;
            }
            if (kv.getValue() == null) {
                existing.remove(kv.getKey());
            } else {
                existing.put(kv.getKey(), deepCopyValue(kv.getValue()));
            }
        }
        return existing;
    }

    /** Remove an entity by {@code @id}, optionally pruning references to it from {@code hasPart} and {@code mentions}. */
    public boolean removeEntity(String id, boolean pruneReferences) {
        if (id == null || id.equals(descriptorId) || id.equals(rootId)) {
            return false;
        }
        boolean removed = entities.remove(id) != null;
        if (removed && pruneReferences) {
            for (Map<String, Object> entity : entities.values()) {
                pruneReferenceProperty(entity, "hasPart", id);
                pruneReferenceProperty(entity, "mentions", id);
                if (refIds(entity.get("mainEntity")).contains(id)) {
                    entity.remove("mainEntity");
                }
            }
        }
        return removed;
    }

    /** Merge arbitrary properties onto the root Dataset ({@code null} values remove the key). */
    public void updateRootProperties(Map<String, Object> properties) {
        if (properties == null || properties.isEmpty()) {
            return;
        }
        Map<String, Object> root = root();
        if (root == null) {
            return;
        }
        for (Map.Entry<String, Object> kv : properties.entrySet()) {
            String key = kv.getKey();
            if ("@id".equals(key)) {
                continue;
            }
            if (kv.getValue() == null) {
                root.remove(key);
            } else {
                root.put(key, deepCopyValue(kv.getValue()));
            }
        }
    }

    /** Set or replace the root Dataset's {@code @type} values (always retaining {@code Dataset}). */
    public void setRootTypes(List<String> rootTypes) {
        Map<String, Object> root = root();
        if (root == null || rootTypes == null || rootTypes.isEmpty()) {
            return;
        }
        List<String> normalized = normalizeRootTypes(rootTypes);
        root.put("@type", normalized.size() == 1 ? normalized.get(0) : normalized);
    }

    /** Set or clear {@code mainEntity} on the root Dataset. */
    public void setMainEntity(String entityId) {
        Map<String, Object> root = root();
        if (root == null) {
            return;
        }
        if (entityId == null || entityId.isBlank()) {
            root.remove("mainEntity");
        } else {
            root.put("mainEntity", ref(entityId.trim()));
        }
    }

    /** Declare a profile in root {@code conformsTo} and upsert its contextual entity in {@code @graph}. */
    public void declareProfile(String profileId, String name, String profileVersion,
            String description, List<String> customTypes) {
        if (profileId == null || profileId.isBlank()) {
            throw new IllegalArgumentException("profile id must not be blank");
        }
        String trimmed = profileId.trim();
        Map<String, Object> root = root();
        if (root != null) {
            addReferenceValue(root, "conformsTo", trimmed);
        }
        Map<String, Object> existing = entities.get(trimmed);
        Map<String, Object> entity = existing != null ? existing : new LinkedHashMap<>();
        entity.put("@id", trimmed);
        if (customTypes != null && !customTypes.isEmpty()) {
            entity.put("@type", customTypes.size() == 1 ? customTypes.get(0) : List.copyOf(customTypes));
        } else if (!entity.containsKey("@type")) {
            entity.put("@type", version.formalProfiles()
                    ? List.of("CreativeWork", "Profile") : "CreativeWork");
        }
        if (name != null && !name.isBlank()) {
            entity.put("name", name.trim());
        } else {
            entity.putIfAbsent("name", trimmed);
        }
        if (profileVersion != null && !profileVersion.isBlank()) {
            entity.put("version", profileVersion.trim());
        }
        if (description != null && !description.isBlank()) {
            entity.put("description", description.trim());
        }
        entities.put(trimmed, entity);
    }

    /** Clear root {@code conformsTo} before declaring a fresh set of profiles. */
    public void clearRootProfiles() {
        Map<String, Object> root = root();
        if (root != null) {
            root.remove("conformsTo");
        }
    }

    /** Add a child {@code @id} reference into {@code parentId}'s {@code hasPart} list (deduplicated). */
    public void addHasPart(String parentId, String childId) {
        String effectiveParent = (parentId == null || parentId.isBlank()) ? rootId : parentId.trim();
        Map<String, Object> parent = entities.get(effectiveParent);
        if (parent == null || childId == null || childId.isBlank()) {
            return;
        }
        addReferenceValue(parent, "hasPart", childId.trim());
    }

    /** Add a target {@code @id} reference into {@code ownerId}'s {@code mentions} list (deduplicated). */
    public void addMention(String ownerId, String targetId) {
        String effectiveOwner = (ownerId == null || ownerId.isBlank()) ? rootId : ownerId.trim();
        Map<String, Object> owner = entities.get(effectiveOwner);
        if (owner == null || targetId == null || targetId.isBlank()) {
            return;
        }
        addReferenceValue(owner, "mentions", targetId.trim());
    }

    /** All profile IRIs declared on root {@code conformsTo} (and any extra profile IRIs on descriptor). */
    public List<String> declaredProfiles() {
        Set<String> profiles = new LinkedHashSet<>();
        Map<String, Object> root = root();
        if (root != null) {
            profiles.addAll(refIds(root.get("conformsTo")));
        }
        Map<String, Object> desc = descriptor();
        if (desc != null) {
            for (String iri : refIds(desc.get("conformsTo"))) {
                if (!isBaseRoCrateSpecIri(iri)) {
                    profiles.add(iri);
                }
            }
        }
        return List.copyOf(profiles);
    }

    /** Main entity {@code @id}s declared on root {@code mainEntity}. */
    public List<String> mainEntities() {
        Map<String, Object> root = root();
        return root == null ? List.of() : refIds(root.get("mainEntity"));
    }

    /** Render the complete RO-Crate JSON-LD object ({@code @context} + {@code @graph}). */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        if (contextEntries.size() == 1) {
            out.put("@context", deepCopyValue(contextEntries.get(0)));
        } else {
            List<Object> copied = new ArrayList<>(contextEntries.size());
            for (Object entry : contextEntries) {
                copied.add(deepCopyValue(entry));
            }
            out.put("@context", copied);
        }
        List<Map<String, Object>> graph = new ArrayList<>(entities.size());
        for (Map<String, Object> entity : entities.values()) {
            graph.add(deepCopyMap(entity));
        }
        out.put("@graph", graph);
        return out;
    }

    /** Render canonical pretty-printed JSON-LD string. */
    public String toJson() {
        try {
            return PRETTY_JSON.writeValueAsString(toMap()) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize RO-Crate JSON-LD", e);
        }
    }

    // ---- Static JSON-LD helpers shared across crate services ----

    public static Map<String, Object> ref(String id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("@id", id);
        return out;
    }

    public static List<String> typesOf(Map<String, Object> entity) {
        if (entity == null) {
            return List.of();
        }
        Object raw = entity.get("@type");
        if (raw instanceof String s && !s.isBlank()) {
            return List.of(s);
        }
        if (raw instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof String s && !s.isBlank()) {
                    out.add(s);
                }
            }
            return out;
        }
        return List.of();
    }

    public static List<String> refIds(Object value) {
        if (value == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (value instanceof Map<?, ?> map && map.get("@id") instanceof String id && !id.isBlank()) {
            out.add(id);
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && map.get("@id") instanceof String id && !id.isBlank()) {
                    out.add(id);
                }
            }
        }
        return out;
    }

    public static List<String> stringValues(Object value) {
        if (value == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (value instanceof String s && !s.isBlank()) {
            out.add(s);
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String s && !s.isBlank()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    public static boolean isRemoteOrAbsoluteIri(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        return SCHEME_IRI.matcher(id).matches();
    }

    public static boolean isLocalRelativeDataId(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        return !"./".equals(id)
                && !id.startsWith("#")
                && !id.startsWith("_:")
                && !id.startsWith("/")
                && !isRemoteOrAbsoluteIri(id);
    }

    public static boolean isBaseRoCrateSpecIri(String iri) {
        if (iri == null) {
            return false;
        }
        return iri.startsWith("https://w3id.org/ro/crate/")
                || iri.startsWith("http://w3id.org/ro/crate/");
    }

    @SuppressWarnings("unchecked")
    public static void addReferenceValue(Map<String, Object> entity, String property, String targetId) {
        Object existing = entity.get(property);
        if (existing == null) {
            entity.put(property, ref(targetId));
            return;
        }
        if (existing instanceof Map<?, ?> map && targetId.equals(map.get("@id"))) {
            return;
        }
        if (existing instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && targetId.equals(map.get("@id"))) {
                    return;
                }
            }
            List<Object> mutable = new ArrayList<>(list);
            mutable.add(ref(targetId));
            entity.put(property, mutable);
            return;
        }
        List<Object> list = new ArrayList<>();
        list.add(existing);
        list.add(ref(targetId));
        entity.put(property, list);
    }

    private static void pruneReferenceProperty(Map<String, Object> entity, String property, String targetId) {
        Object existing = entity.get(property);
        if (existing == null) {
            return;
        }
        if (existing instanceof Map<?, ?> map && targetId.equals(map.get("@id"))) {
            entity.remove(property);
            return;
        }
        if (existing instanceof List<?> list) {
            List<Object> kept = new ArrayList<>();
            boolean changed = false;
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && targetId.equals(map.get("@id"))) {
                    changed = true;
                } else {
                    kept.add(item);
                }
            }
            if (changed) {
                if (kept.isEmpty()) {
                    entity.remove(property);
                } else if (kept.size() == 1) {
                    entity.put(property, kept.get(0));
                } else {
                    entity.put(property, kept);
                }
            }
        }
    }

    private static List<String> normalizeRootTypes(List<String> rootTypes) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        set.add("Dataset");
        if (rootTypes != null) {
            for (String type : rootTypes) {
                if (type != null && !type.isBlank()) {
                    set.add(type.trim());
                }
            }
        }
        return new ArrayList<>(set);
    }

    private static String findDescriptorId(Map<String, Map<String, Object>> entities) {
        if (entities.containsKey("ro-crate-metadata.json")) {
            return "ro-crate-metadata.json";
        }
        if (entities.containsKey("ro-crate-metadata.jsonld")) {
            return "ro-crate-metadata.jsonld";
        }
        for (Map.Entry<String, Map<String, Object>> entry : entities.entrySet()) {
            Map<String, Object> e = entry.getValue();
            if (typesOf(e).contains("CreativeWork") && !refIds(e.get("about")).isEmpty()
                    && refIds(e.get("conformsTo")).stream().anyMatch(RoCrateDocument::isBaseRoCrateSpecIri)) {
                return entry.getKey();
            }
        }
        return "ro-crate-metadata.json";
    }

    private static String findRootId(Map<String, Map<String, Object>> entities, String descriptorId) {
        Map<String, Object> desc = entities.get(descriptorId);
        if (desc != null) {
            List<String> about = refIds(desc.get("about"));
            if (!about.isEmpty()) {
                return about.get(0);
            }
        }
        if (entities.containsKey("./")) {
            return "./";
        }
        for (Map.Entry<String, Map<String, Object>> entry : entities.entrySet()) {
            if (typesOf(entry.getValue()).contains("Dataset")) {
                return entry.getKey();
            }
        }
        return "./";
    }

    public static Optional<RoCrateVersion> detectVersion(List<Object> contextEntries,
            Map<String, Object> descriptor, String descriptorId) {
        if (descriptor != null) {
            for (String iri : refIds(descriptor.get("conformsTo"))) {
                Optional<RoCrateVersion> bySpec = matchVersionSpec(iri);
                if (bySpec.isPresent()) {
                    return bySpec;
                }
            }
        }
        if (contextEntries != null) {
            for (Object entry : contextEntries) {
                if (entry instanceof String s) {
                    Optional<RoCrateVersion> byCtx = matchVersionContext(s);
                    if (byCtx.isPresent()) {
                        return byCtx;
                    }
                }
            }
        }
        if ("ro-crate-metadata.jsonld".equals(descriptorId)) {
            return Optional.of(RoCrateVersion.V1_0);
        }
        return Optional.empty();
    }

    private static Optional<RoCrateVersion> matchVersionSpec(String iri) {
        if (iri == null) return Optional.empty();
        if (iri.contains("/ro/crate/1.3")) return Optional.of(RoCrateVersion.V1_3);
        if (iri.contains("/ro/crate/1.2")) return Optional.of(RoCrateVersion.V1_2);
        if (iri.contains("/ro/crate/1.1")) return Optional.of(RoCrateVersion.V1_1);
        if (iri.contains("/ro/crate/1.0")) return Optional.of(RoCrateVersion.V1_0);
        return Optional.empty();
    }

    private static Optional<RoCrateVersion> matchVersionContext(String ctx) {
        if (ctx == null) return Optional.empty();
        if (ctx.contains("/crate/1.3") || ctx.contains("/ro-crate/1.3")) return Optional.of(RoCrateVersion.V1_3);
        if (ctx.contains("/crate/1.2") || ctx.contains("/ro-crate/1.2")) return Optional.of(RoCrateVersion.V1_2);
        if (ctx.contains("/crate/1.1") || ctx.contains("/ro-crate/1.1")) return Optional.of(RoCrateVersion.V1_1);
        if (ctx.contains("/crate/1.0") || ctx.contains("/ro-crate/1.0")) return Optional.of(RoCrateVersion.V1_0);
        return Optional.empty();
    }

    private static boolean matchesVersionContext(String ctx, RoCrateVersion ver) {
        return matchVersionContext(ctx).map(v -> v == ver).orElse(false);
    }

    private static Map<String, Object> deepCopyMap(Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> kv : input.entrySet()) {
            out.put(kv.getKey(), deepCopyValue(kv.getValue()));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> kv : map.entrySet()) {
                copy.put(String.valueOf(kv.getKey()), deepCopyValue(kv.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(deepCopyValue(item));
            }
            return copy;
        }
        return value;
    }
}
