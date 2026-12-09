package io.github.hakjuoh.protege_mcp.external;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.QcFindingIdentity;
import io.github.hakjuoh.protege_mcp.core.workspace.ProjectFileLock;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Project-confined durable ledger of evidence-backed {@code external_terms} {@code reuse_iri}
 * acceptances (ADR 0011 §4.5a).
 *
 * <p>Reused external IRIs recorded here are verified fail-closed against the active project
 * policy's enabled {@code external_terms.providers[]} before qualifying for an {@code iri_policy}
 * exemption, while keeping newly minted local terms strictly constrained by {@code iri_policy}.
 */
public final class ExternalReuseLedger {

    public static final String DEFAULT_RELATIVE_PATH = ".protege-mcp/external-reuse.json";
    public static final int SCHEMA_VERSION = 1;
    public static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int MAX_ENTRIES = 10_000;
    private static final Pattern DIGEST = Pattern.compile("sha256:[0-9a-f]{64}");
    private static final ObjectMapper JSON = ContractJson.mapper()
            .copy()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private ExternalReuseLedger() {
    }

    public record Entry(
            String entityIri,
            String providerId,
            String sourceOntology,
            String termFingerprint,
            String policyDigest,
            String targetFingerprint,
            String acceptedAt) {

        public Entry {
            if (entityIri == null || !isAbsoluteIri(entityIri)) {
                throw new IllegalArgumentException("entity_iri must be a valid absolute IRI");
            }
            if (providerId == null || providerId.isBlank()) {
                throw new IllegalArgumentException("provider_id must not be blank");
            }
            if (sourceOntology == null || sourceOntology.isBlank()) {
                throw new IllegalArgumentException("source_ontology must not be blank");
            }
            if (termFingerprint == null || !DIGEST.matcher(termFingerprint).matches()) {
                throw new IllegalArgumentException("term_fingerprint must be sha256:<64 hex>");
            }
            policyDigest = blankToNull(policyDigest);
            targetFingerprint = blankToNull(targetFingerprint);
            acceptedAt = blankToNull(acceptedAt);
        }

        public Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("entity_iri", entityIri);
            out.put("provider_id", providerId);
            out.put("source_ontology", sourceOntology);
            out.put("term_fingerprint", termFingerprint);
            if (policyDigest != null) {
                out.put("policy_digest", policyDigest);
            }
            if (targetFingerprint != null) {
                out.put("target_fingerprint", targetFingerprint);
            }
            if (acceptedAt != null) {
                out.put("accepted_at", acceptedAt);
            }
            return Collections.unmodifiableMap(out);
        }
    }

    public record Verification(Set<String> verifiedIris, List<String> errors) {
        public Verification {
            verifiedIris = verifiedIris == null ? Set.of() : Set.copyOf(verifiedIris);
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    /** Resolve the confined ledger path for a valid policy, or null when unconfigured/unsupported. */
    public static Path resolvePath(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || policy.projectRoot() == null) {
            return null;
        }
        String configured = null;
        Object rawExt = policy.effective().get("external_terms");
        if (rawExt instanceof Map<?, ?> ext && ext.get("receipts_path") instanceof String text
                && !text.isBlank()) {
            configured = text.trim();
        }
        String rel = configured == null ? DEFAULT_RELATIVE_PATH : configured;
        Path root = policy.projectRoot().toAbsolutePath().normalize();
        Path resolved = root.resolve(rel).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException(
                    "external_terms.receipts_path escapes project_root: " + rel);
        }
        return resolved;
    }

    /** Read verified entries from the policy's external-reuse ledger (empty if absent/invalid). */
    public static List<Entry> verifiedEntries(ProjectPolicy policy) {
        Verification v = verify(policy);
        if (!v.valid() || v.verifiedIris().isEmpty()) {
            return List.of();
        }
        try {
            Path root = policy.projectRoot().toRealPath();
            Path ledger = resolvePath(policy);
            if (ledger == null || Files.notExists(ledger, LinkOption.NOFOLLOW_LINKS)) {
                return List.of();
            }
            return readEntries(requireConfinedRegularFile(root, ledger)).stream()
                    .filter(e -> v.verifiedIris().contains(e.entityIri()))
                    .toList();
        } catch (IOException | RuntimeException ignored) {
            return List.of();
        }
    }

    /**
     * Verify all entries in the policy's external-reuse ledger fail-closed against enabled
     * {@code external_terms.providers[]} declarations.
     */
    public static Verification verify(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.version() < 2
                || policy.projectRoot() == null) {
            return new Verification(Set.of(), List.of());
        }
        final Path root;
        final Path ledger;
        try {
            root = policy.projectRoot().toRealPath();
            ledger = resolvePath(policy);
        } catch (IOException | IllegalArgumentException failure) {
            return new Verification(Set.of(), List.of(
                    "external-reuse ledger path is invalid: " + message(failure)));
        }
        if (ledger == null || Files.notExists(ledger, LinkOption.NOFOLLOW_LINKS)) {
            return new Verification(Set.of(), List.of());
        }

        List<String> errors = new ArrayList<>();
        Map<String, EnabledProvider> providers = enabledProviders(policy);
        final List<Entry> entries;
        try {
            Path realLedger = requireConfinedRegularFile(root, ledger);
            entries = readEntries(realLedger);
        } catch (IOException | RuntimeException failure) {
            return new Verification(Set.of(), List.of(
                    "external-reuse ledger could not be verified: " + message(failure)));
        }

        Set<String> verified = new LinkedHashSet<>();
        for (int index = 0; index < entries.size(); index++) {
            Entry entry = entries.get(index);
            EnabledProvider provider = providers.get(entry.providerId());
            if (provider == null) {
                errors.add("entries[" + index + "] (" + entry.entityIri()
                        + "): provider_id '" + entry.providerId()
                        + "' is missing or disabled in project policy external_terms.providers");
                continue;
            }
            if (!provider.allowsOntology(entry.sourceOntology())) {
                errors.add("entries[" + index + "] (" + entry.entityIri()
                        + "): source_ontology '" + entry.sourceOntology()
                        + "' is not allowed for provider '" + entry.providerId() + "'");
                continue;
            }
            verified.add(entry.entityIri());
        }
        return new Verification(verified, errors);
    }

    /**
     * Build a fail-closed governance check row when external-reuse ledger verification fails,
     * or {@code null} when verification succeeded.
     */
    public static Map<String, Object> ledgerFailureRow(Verification verification, int limit,
            boolean includeAttribution) {
        if (verification == null || verification.valid()) {
            return null;
        }
        int max = Math.max(0, limit);
        List<String> errors = verification.errors();
        List<String> bounded = errors.size() > max
                ? List.copyOf(errors.subList(0, max)) : List.copyOf(errors);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "external_reuse_ledger");
        row.put("severity", "error");
        row.put("title", "Verified external_terms reuse ledger integrity");
        row.put("count", errors.size());
        row.put("identity_digest", QcFindingIdentity.digest(errors));
        row.put("suggestion", "Re-verify external-term reuse receipts against enabled "
                + "external_terms.providers in project policy or remove invalid entries from "
                + DEFAULT_RELATIVE_PATH + ".");
        row.put("details", bounded);
        if (includeAttribution) {
            row.put(PolicyGovernanceService.ATTRIBUTION_KEY, errors.stream()
                    .map(error -> "external_reuse_ledger|" + error)
                    .toList());
        }
        return Collections.unmodifiableMap(row);
    }

    /** Atomically record an accepted {@code reuse_iri} receipt under the shared project lock. */
    public static void recordAcceptance(ProjectPolicy policy, Entry entry) throws IOException {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.version() < 2
                || policy.projectRoot() == null) {
            throw new IllegalArgumentException(
                    "recording an external-reuse receipt requires a valid v2+ project policy");
        }
        if (entry == null) {
            throw new IllegalArgumentException("external-reuse entry must not be null");
        }
        Path root = policy.projectRoot().toRealPath();
        Path ledger = resolvePath(policy);
        if (ledger == null) {
            throw new IllegalStateException("unable to resolve external-reuse ledger path");
        }
        ProjectFileLock.withLock(root, () -> {
            Path parent = ledger.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                Path realParent = parent.toRealPath();
                if (!realParent.startsWith(root)) {
                    throw new IOException("external-reuse ledger parent escapes project_root");
                }
            }
            Map<String, Entry> byIri = new LinkedHashMap<>();
            if (Files.exists(ledger, LinkOption.NOFOLLOW_LINKS)) {
                Path realLedger = requireConfinedRegularFile(root, ledger);
                for (Entry existing : readEntries(realLedger)) {
                    byIri.put(existing.entityIri(), existing);
                }
            }
            byIri.put(entry.entityIri(), entry);
            if (byIri.size() > MAX_ENTRIES) {
                throw new IOException("external-reuse ledger exceeds maximum entry limit ("
                        + MAX_ENTRIES + ")");
            }
            List<Entry> sorted = new ArrayList<>(byIri.values());
            sorted.sort(Comparator.comparing(Entry::entityIri)
                    .thenComparing(Entry::providerId)
                    .thenComparing(Entry::sourceOntology));
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema_version", SCHEMA_VERSION);
            doc.put("entries", sorted.stream().map(Entry::toJson).toList());
            byte[] encoded = (JSON.writeValueAsString(doc) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            if (encoded.length > MAX_BYTES) {
                throw new IOException("external-reuse ledger exceeds byte limit");
            }
            writeAtomically(ledger, encoded);
            return null;
        });
    }

    private static List<Entry> readEntries(Path realLedger) throws IOException {
        BasicFileAttributes attrs = Files.readAttributes(realLedger, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile()) {
            throw new IOException("external-reuse ledger must be a regular file");
        }
        if (attrs.size() > MAX_BYTES) {
            throw new IOException("external-reuse ledger exceeds maximum allowed bytes");
        }
        Map<String, Object> raw = JSON.readValue(Files.readAllBytes(realLedger),
                new TypeReference<LinkedHashMap<String, Object>>() { });
        Object version = raw.get("schema_version");
        if (!(version instanceof Number num) || num.intValue() != SCHEMA_VERSION) {
            throw new IOException("unsupported external-reuse schema_version: " + version);
        }
        Object rawEntries = raw.get("entries");
        if (!(rawEntries instanceof List<?> list)) {
            throw new IOException("external-reuse entries must be an array");
        }
        if (list.size() > MAX_ENTRIES) {
            throw new IOException("external-reuse ledger exceeds entry cap");
        }
        List<Entry> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> row)) {
                throw new IOException("external-reuse entry must be an object");
            }
            out.add(new Entry(
                    reqText(row, "entity_iri"),
                    reqText(row, "provider_id"),
                    reqText(row, "source_ontology"),
                    reqText(row, "term_fingerprint"),
                    optText(row, "policy_digest"),
                    optText(row, "target_fingerprint"),
                    optText(row, "accepted_at")));
        }
        return out;
    }

    private static Path requireConfinedRegularFile(Path realRoot, Path target) throws IOException {
        if (Files.isSymbolicLink(target)) {
            throw new IOException("external-reuse ledger must not be a symbolic link");
        }
        Path realTarget = target.toRealPath();
        if (!realTarget.startsWith(realRoot)) {
            throw new IOException("external-reuse ledger resolves outside project_root");
        }
        return realTarget;
    }

    private static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        Path temp = Files.createTempFile(parent, ".external-reuse-", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Map<String, EnabledProvider> enabledProviders(ProjectPolicy policy) {
        Map<String, EnabledProvider> map = new LinkedHashMap<>();
        Object rawExt = policy.effective().get("external_terms");
        if (!(rawExt instanceof Map<?, ?> ext)) {
            return map;
        }
        Object rawProviders = ext.get("providers");
        if (!(rawProviders instanceof List<?> providers)) {
            return map;
        }
        for (Object item : providers) {
            if (!(item instanceof Map<?, ?> row)) continue;
            if (!Boolean.TRUE.equals(row.get("enabled"))) continue;
            Object idObj = row.get("id");
            if (!(idObj instanceof String id) || id.isBlank()) continue;
            Set<String> ontologies = new LinkedHashSet<>();
            Object rawOntologies = row.get("ontologies");
            if (rawOntologies instanceof List<?> ontList) {
                for (Object ont : ontList) {
                    if (ont instanceof String s && !s.isBlank()) {
                        ontologies.add(s.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            map.put(id.trim(), new EnabledProvider(Collections.unmodifiableSet(ontologies)));
        }
        return map;
    }

    private record EnabledProvider(Set<String> allowedOntologiesLower) {
        boolean allowsOntology(String sourceOntology) {
            if (sourceOntology == null || sourceOntology.isBlank()) return false;
            return allowedOntologiesLower.isEmpty()
                    || allowedOntologiesLower.contains(sourceOntology.trim().toLowerCase(Locale.ROOT));
        }
    }

    private static String reqText(Map<?, ?> row, String key) throws IOException {
        Object value = row.get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IOException("external-reuse entry missing required string field '" + key + "'");
        }
        return text.trim();
    }

    private static String optText(Map<?, ?> row, String key) {
        Object value = row.get(key);
        return value instanceof String text && !text.isBlank() ? text.trim() : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean isAbsoluteIri(String value) {
        try {
            URI uri = URI.create(value);
            return uri.isAbsolute();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String message(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
