package io.github.hakjuoh.protege_mcp.tools;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.protege.xmlcatalog.CatalogUtilities;
import org.protege.xmlcatalog.Prefer;
import org.protege.xmlcatalog.XMLCatalog;
import org.protege.xmlcatalog.entry.UriEntry;
import org.semanticweb.owlapi.formats.FunctionalSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.ManchesterSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.OWLXMLDocumentFormat;
import org.semanticweb.owlapi.formats.RDFJsonLDDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.io.FileDocumentSource;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.hakjuoh.protege_mcp.core.net.NetworkAddressPolicy;
import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/**
 * Swing-free helpers for interactive import resolution when opening local ontologies from the UI:
 * local project discovery, OASIS {@code catalog-v001.xml} merging, policy host allowlisting, and
 * validated remote import downloading.
 */
public final class UiOntologyImportResolver {

    private static final Logger log = LoggerFactory.getLogger(UiOntologyImportResolver.class);

    private static final String CATALOG_NAME = "catalog-v001.xml";
    private static final String IMPORTS_DIR_NAME = "imports";
    private static final int MAX_SCAN_DEPTH = 8;
    private static final int MAX_SCAN_FILES = 2_000;
    private static final long MAX_SCAN_BYTES = 16L * 1024 * 1024;
    private static final Pattern NUMERIC_HOST_PATTERN = Pattern.compile("[0-9.]+");
    private static final Set<String> ONTOLOGY_EXTENSIONS = Set.of(
            "owl", "rdf", "ttl", "ofn", "omn", "obo", "jsonld", "nt", "nq", "trig");

    public record LocalImportMatch(
            String importIri,
            Path localFile,
            String matchedOntologyIri,
            String matchedVersionIri) {}

    public record CatalogMapping(
            String importIri,
            Path localFile,
            String ontologyIri,
            String versionIri) {}

    public record PolicyUpdateResult(
            Path policyPath,
            ProjectPolicy policy,
            List<String> addedHosts,
            boolean createdNewPolicy) {}

    public record DownloadedImport(
            String importIri,
            Path localFile,
            String ontologyIri,
            String versionIri) {}

    public record DownloadResult(Path catalogPath, List<DownloadedImport> downloads) {}

    public record FailedImport(String importIri, String error) {}

    public record BatchDownloadResult(
            Path catalogPath,
            List<DownloadedImport> downloads,
            List<FailedImport> failures) {
        public boolean hasFailures() {
            return failures != null && !failures.isEmpty();
        }
    }

    @FunctionalInterface
    public interface DownloadProgressListener {
        void onProgress(int completedCount, int totalCount, String statusMessage);
    }

    @FunctionalInterface
    interface RemoteFetcher {
        PinnedOntologyHttpFetcher.DownloadedDocument fetch(
                URI uri, int timeoutMs, DirectAccessPolicy.NetworkRule rule) throws IOException;
    }

    private UiOntologyImportResolver() {}

    /**
     * Returns {@code true} when {@code iri} is an {@code http}/{@code https} URI with a non-local,
     * non-userinfo host that is safe to offer in an interactive allow-network prompt (without
     * performing DNS lookups prior to user consent).
     */
    public static boolean isPromptableRemoteImportIri(String iri) {
        if (iri == null || iri.isBlank()) {
            return false;
        }
        final URI uri;
        try {
            uri = URI.create(iri.trim());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        if (uri.getUserInfo() != null) {
            return false;
        }
        String host = normalizeHost(uri.getHost());
        if (host == null || host.isBlank() || NetworkAddressPolicy.isForbiddenLocalHostname(host)) {
            return false;
        }
        if (isLiteralIpHost(host)) {
            try {
                InetAddress addr = InetAddress.getByName(host);
                return NetworkAddressPolicy.allowed(addr, false);
            } catch (UnknownHostException ignored) {
                return false;
            }
        }
        return true;
    }

    /** Extract deduplicated normalized hosts from promptable HTTP(S) import IRIs. */
    public static List<String> extractNormalizedHosts(Collection<String> importIris) {
        if (importIris == null || importIris.isEmpty()) {
            throw new IllegalArgumentException("At least one import IRI is required.");
        }
        Set<String> hosts = new LinkedHashSet<>();
        for (String iri : importIris) {
            if (!isPromptableRemoteImportIri(iri)) {
                throw new IllegalArgumentException("Import IRI is not a permitted remote URI: " + iri);
            }
            URI uri = URI.create(iri.trim());
            hosts.add(normalizeHost(uri.getHost()));
        }
        return List.copyOf(hosts);
    }

    /**
     * Derive a subdomain wildcard pattern (e.g. {@code www.opengis.net} → {@code *.opengis.net})
     * for a public DNS host, or {@code null} when the host is a literal IP, local, or single-label.
     */
    public static String wildcardHostPattern(String host) {
        String normalized = normalizeHost(host);
        if (normalized == null || normalized.isBlank()
                || isLiteralIpHost(normalized)
                || NetworkAddressPolicy.isForbiddenLocalHostname(normalized)) {
            return null;
        }
        String[] parts = normalized.split("\\.", -1);
        final String base;
        if (parts.length >= 3) {
            base = normalized.substring(normalized.indexOf('.') + 1);
        } else if (parts.length == 2) {
            base = normalized;
        } else {
            return null;
        }
        if (NetworkAddressPolicy.isForbiddenLocalHostname(base)
                || !containsAsciiLetter(base)
                || !isValidDomainLabels(base, 2)) {
            return null;
        }
        return "*." + base;
    }

    /**
     * Map each host to its {@link #wildcardHostPattern(String)} (falling back to the normalized
     * host itself when no wildcard applies), preserving order and deduplicating.
     */
    public static List<String> wildcardHostPatterns(Collection<String> hosts) {
        if (hosts == null || hosts.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String host : hosts) {
            String normalized = normalizeHost(host);
            if (normalized == null || normalized.isBlank()) {
                continue;
            }
            String wildcard = wildcardHostPattern(normalized);
            out.add(wildcard != null ? wildcard : normalized);
        }
        return List.copyOf(out);
    }

    /**
     * Returns {@code true} when {@code pattern} is an exact non-local public host/IP, a valid
     * multi-label subdomain wildcard ({@code *.example.org}), or {@code *}.
     */
    public static boolean isValidAllowedHostPattern(String pattern) {
        String normalized = normalizeHost(pattern);
        if (normalized == null || normalized.isBlank()) {
            return false;
        }
        if ("*".equals(normalized)) {
            return true;
        }
        if (normalized.startsWith("*.")) {
            String base = normalized.substring(2);
            return base.indexOf('*') < 0
                    && !isLiteralIpHost(base)
                    && !NetworkAddressPolicy.isForbiddenLocalHostname(base)
                    && containsAsciiLetter(base)
                    && isValidDomainLabels(base, 2);
        }
        if (NetworkAddressPolicy.isForbiddenLocalHostname(normalized)) {
            return false;
        }
        if (isLiteralIpHost(normalized)) {
            try {
                InetAddress addr = InetAddress.getByName(normalized);
                return NetworkAddressPolicy.allowed(addr, false);
            } catch (UnknownHostException ignored) {
                return false;
            }
        }
        return containsAsciiLetter(normalized) && isValidDomainLabels(normalized, 1);
    }

    private static boolean containsAsciiLetter(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidDomainLabels(String domain, int minLabels) {
        if (domain.length() > 253) {
            return false;
        }
        String[] labels = domain.split("\\.", -1);
        if (labels.length < minLabels) {
            return false;
        }
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63
                    || label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '-';
                if (!ok) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Scan the project root (or document folder when no valid policy is loaded) for local ontology
     * files whose ontology IRI or version IRI matches any of {@code missingImportIris}.
     */
    public static List<LocalImportMatch> findLocalMatches(
            Path documentPath, ProjectPolicy governing, Collection<String> missingImportIris) {
        if (documentPath == null || missingImportIris == null || missingImportIris.isEmpty()) {
            return List.of();
        }
        Path normalizedDoc = documentPath.toAbsolutePath().normalize();
        Path searchRoot = governing != null
                && governing.loaded()
                && governing.valid()
                && governing.projectRoot() != null
                ? governing.projectRoot().toAbsolutePath().normalize()
                : normalizedDoc.getParent();
        if (searchRoot == null || !Files.isDirectory(searchRoot)) {
            return List.of();
        }

        List<String> targets = new ArrayList<>(new LinkedHashSet<>(missingImportIris));
        List<Path> candidates = collectOntologyFiles(searchRoot, normalizedDoc);
        if (candidates.isEmpty()) {
            return List.of();
        }

        Map<String, LocalImportMatch> exactMatches = new LinkedHashMap<>();
        Map<String, LocalImportMatch> normalizedMatches = new LinkedHashMap<>();
        Path placeholder = null;
        try {
            placeholder = Files.createTempFile("protege-mcp-local-probe-", ".ofn");
            Files.writeString(placeholder, "Ontology()\n");
            IRI placeholderIri = IRI.create(placeholder.toUri());

            OWLOntologyManager manager = OwlManagers.createConcurrent();
            manager.getIRIMappers().add(logical -> placeholderIri);
            OWLOntologyLoaderConfiguration config = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setLoadAnnotationAxioms(false);

            for (Path candidate : candidates) {
                if (exactMatches.size() == targets.size()) {
                    break;
                }
                try {
                    OWLOntology ontology = manager.loadOntologyFromOntologyDocument(
                            new FileDocumentSource(candidate.toFile()), config);
                    OWLOntologyID id = ontology.getOntologyID();
                    String ontIri = id.getOntologyIRI().isPresent()
                            ? id.getOntologyIRI().get().toString() : null;
                    String verIri = id.getVersionIRI().isPresent()
                            ? id.getVersionIRI().get().toString() : null;
                    for (String target : targets) {
                        if (!exactMatches.containsKey(target) && matchesExact(target, ontIri, verIri)) {
                            exactMatches.put(target,
                                    new LocalImportMatch(target, candidate, ontIri, verIri));
                        } else if (!normalizedMatches.containsKey(target)
                                && matchesWithoutTrailingHash(target, ontIri, verIri)) {
                            normalizedMatches.put(target,
                                    new LocalImportMatch(target, candidate, ontIri, verIri));
                        }
                    }
                } catch (OWLOntologyCreationException | RuntimeException ignored) {
                    // Skip unreadable/non-OWL candidates silently during local discovery.
                } finally {
                    for (OWLOntology loaded : new ArrayList<>(manager.getOntologies())) {
                        manager.removeOntology(loaded);
                    }
                }
            }
        } catch (IOException ignored) {
            return List.of();
        } finally {
            if (placeholder != null) {
                try {
                    Files.deleteIfExists(placeholder);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp placeholder.
                }
            }
        }

        List<LocalImportMatch> resolved = new ArrayList<>();
        for (String target : targets) {
            LocalImportMatch match = exactMatches.getOrDefault(target, normalizedMatches.get(target));
            if (match != null) {
                log.info("protege-mcp: matched import '{}' to local file {}",
                        match.importIri(), match.localFile());
                resolved.add(match);
            }
        }
        return List.copyOf(resolved);
    }

    /** Merge {@code iriToLocalFile} entries into {@code <docDir>/catalog-v001.xml}. */
    public static Path mergeCatalogEntries(Path documentPath, Map<String, Path> iriToLocalFile)
            throws IOException {
        if (iriToLocalFile == null || iriToLocalFile.isEmpty()) {
            throw new IllegalArgumentException("At least one catalog entry is required.");
        }
        List<CatalogMapping> mappings = new ArrayList<>(iriToLocalFile.size());
        for (Map.Entry<String, Path> entry : iriToLocalFile.entrySet()) {
            mappings.add(new CatalogMapping(entry.getKey(), entry.getValue(), null, null));
        }
        return mergeCatalogMappings(documentPath, mappings);
    }

    /** Merge local match results into {@code <docDir>/catalog-v001.xml}. */
    public static Path mergeLocalMatchesIntoCatalog(
            Path documentPath, Collection<LocalImportMatch> matches) throws IOException {
        if (matches == null || matches.isEmpty()) {
            throw new IllegalArgumentException("At least one local import match is required.");
        }
        List<CatalogMapping> mappings = new ArrayList<>(matches.size());
        for (LocalImportMatch match : matches) {
            mappings.add(new CatalogMapping(
                    match.importIri(),
                    match.localFile(),
                    match.matchedOntologyIri(),
                    match.matchedVersionIri()));
        }
        return mergeCatalogMappings(documentPath, mappings);
    }

    /**
     * Merge {@code mappings} into {@code <docDir>/catalog-v001.xml}, preserving existing entries
     * whose {@code name} is not replaced and writing atomically.
     */
    public static Path mergeCatalogMappings(
            Path documentPath, Collection<CatalogMapping> mappings) throws IOException {
        if (documentPath == null) {
            throw new IllegalArgumentException("documentPath must not be null");
        }
        if (mappings == null || mappings.isEmpty()) {
            throw new IllegalArgumentException("At least one catalog mapping is required.");
        }
        Path normalizedDoc = documentPath.toAbsolutePath().normalize();
        Path folder = normalizedDoc.getParent();
        if (folder == null || !Files.isDirectory(folder)) {
            throw new IOException("Document folder does not exist: " + normalizedDoc);
        }
        Path catalogPath = folder.resolve(CATALOG_NAME);
        if (Files.isSymbolicLink(catalogPath)) {
            throw new IOException("Symbolic-link catalog path is not permitted: " + catalogPath);
        }

        Map<String, URI> mergedEntries = new LinkedHashMap<>();
        if (Files.exists(catalogPath, LinkOption.NOFOLLOW_LINKS)) {
            OfflineCatalog.Document existing = OfflineCatalog.read(catalogPath);
            for (OfflineCatalog.Entry entry : existing.entries()) {
                mergedEntries.putIfAbsent(entry.name(), URI.create(entry.reference()));
            }
        }

        XMLCatalog catalog = new XMLCatalog(folder.toUri());
        catalog.setPrefer(Prefer.PUBLIC);
        for (CatalogMapping mapping : mappings) {
            if (mapping.localFile() == null) {
                throw new IOException("Missing local file for import '" + mapping.importIri() + "'.");
            }
            Path target = mapping.localFile().toAbsolutePath().normalize();
            if (Files.isSymbolicLink(target) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Catalog target is not a regular local file: " + target);
            }
            URI relative = CatalogUtilities.relativize(target.toUri(), catalog);
            if (mapping.importIri() != null && !mapping.importIri().isBlank()) {
                mergedEntries.put(mapping.importIri(), relative);
            }
            if (mapping.ontologyIri() != null && !mapping.ontologyIri().isBlank()) {
                mergedEntries.put(mapping.ontologyIri(), relative);
            }
            if (mapping.versionIri() != null && !mapping.versionIri().isBlank()) {
                mergedEntries.put(mapping.versionIri(), relative);
            }
        }

        for (Map.Entry<String, URI> entry : mergedEntries.entrySet()) {
            catalog.addEntry(new UriEntry(
                    "User Entered Import Resolution",
                    catalog,
                    entry.getKey(),
                    entry.getValue(),
                    null));
        }
        CatalogTools.preserveNextCatalogs(catalogPath, catalog);

        Path temp = Files.createTempFile(folder, ".catalog-v001-", ".xml.tmp");
        try {
            CatalogUtilities.save(catalog, temp.toFile());
            moveReplacing(temp, catalogPath);
            log.info("protege-mcp: updated catalog {} with {} mapping(s)",
                    catalogPath, mappings.size());
        } finally {
            Files.deleteIfExists(temp);
        }
        return catalogPath;
    }

    /**
     * Create (if absent) or update {@code .protege-mcp/project.yaml} to set
     * {@code imports.network: allow} and add the hosts of {@code importIris} to
     * {@code network.allowed_hosts}.
     */
    public static PolicyUpdateResult allowRemoteHostsInPolicy(
            Path documentPath,
            String primaryOntologyIri,
            ProjectPolicy governing,
            Collection<String> importIris,
            List<String> installedReasoners,
            String selectedReasoner) throws IOException {
        return allowHostPatternsInPolicy(
                documentPath,
                primaryOntologyIri,
                governing,
                extractNormalizedHosts(importIris),
                installedReasoners,
                selectedReasoner);
    }

    /**
     * Create (if absent) or update {@code .protege-mcp/project.yaml} to set
     * {@code imports.network: allow} and add {@code hostPatterns} (exact hosts, {@code *.domain},
     * or {@code *}) to {@code network.allowed_hosts}.
     */
    public static PolicyUpdateResult allowHostPatternsInPolicy(
            Path documentPath,
            String primaryOntologyIri,
            ProjectPolicy governing,
            Collection<String> hostPatterns,
            List<String> installedReasoners,
            String selectedReasoner) throws IOException {
        if (documentPath == null) {
            throw new IllegalArgumentException("documentPath must not be null");
        }
        if (hostPatterns == null || hostPatterns.isEmpty()) {
            throw new IllegalArgumentException("At least one host pattern is required.");
        }
        Set<String> requestedPatterns = new LinkedHashSet<>();
        for (String rawPattern : hostPatterns) {
            if (!isValidAllowedHostPattern(rawPattern)) {
                throw new IllegalArgumentException(
                        "Allowed host pattern is not permitted: " + rawPattern);
            }
            requestedPatterns.add(normalizeHost(rawPattern));
        }
        Path normalizedDoc = documentPath.toAbsolutePath().normalize();
        final Path policyPath;
        if (governing != null && governing.loaded() && governing.path() != null) {
            if (!governing.valid()) {
                throw new IOException(
                        "The existing project policy is invalid (" + governing.path()
                                + "); fix it before allowing remote imports.");
            }
            policyPath = governing.path();
        } else {
            policyPath = ProjectPolicyEditorService.defaultPolicyPath(normalizedDoc);
        }
        if (policyPath == null) {
            throw new IOException("Cannot determine project policy path for: " + normalizedDoc);
        }

        ProjectPolicyEditorService.LoadedPolicy loaded = ProjectPolicyEditorService.load(
                policyPath, normalizedDoc, primaryOntologyIri, installedReasoners);
        boolean createdNew = !loaded.exists();
        String effectiveIri = primaryOntologyIri != null && !primaryOntologyIri.isBlank()
                ? primaryOntologyIri
                : "https://example.org/"
                        + ProjectPolicyTemplate.deriveProjectId(
                                normalizedDoc.getFileName().toString());
        final String baseYaml;
        if (createdNew) {
            ProjectPolicyEditorService.StarterPreview preview =
                    ProjectPolicyEditorService.previewStarter(
                            policyPath,
                            normalizedDoc,
                            effectiveIri,
                            installedReasoners,
                            selectedReasoner,
                            null,
                            snapshotFor(normalizedDoc));
            baseYaml = preview.yaml();
        } else {
            if (!loaded.policy().valid()) {
                throw new IOException(
                        "The existing project policy is invalid (" + policyPath
                                + "); fix it before allowing remote imports.");
            }
            baseYaml = loaded.yaml();
        }

        Set<String> mergedHosts = new LinkedHashSet<>();
        if (!createdNew && loaded.policy().effective().get("network") instanceof Map<?, ?> net
                && net.get("allowed_hosts") instanceof List<?> existingHosts) {
            for (Object item : existingHosts) {
                if (item instanceof String host && !host.isBlank()) {
                    mergedHosts.add(normalizeHost(host));
                }
            }
        }
        List<String> addedHosts = new ArrayList<>();
        for (String host : requestedPatterns) {
            if (mergedHosts.add(host)) {
                addedHosts.add(host);
            }
        }

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("imports", Map.of("network", "allow"));
        patch.put("network", Map.of("allowed_hosts", List.copyOf(mergedHosts)));
        String patchedYaml = ProjectPolicyEditorService.applyStructuredPatch(baseYaml, patch);

        ProjectPolicyEditorService.SaveResult saveResult = ProjectPolicyEditorService.save(
                policyPath,
                patchedYaml,
                loaded.sourceHash(),
                createdNew,
                normalizedDoc,
                effectiveIri,
                installedReasoners,
                snapshotFor(normalizedDoc));
        if (!saveResult.saved() || saveResult.reloaded() == null) {
            throw new IOException(
                    saveResult.message() == null
                            ? "Failed to save updated project policy."
                            : saveResult.message());
        }
        log.info("protege-mcp: {} project policy {} (imports.network=allow, added hosts: {})",
                createdNew ? "created" : "updated", policyPath, addedHosts);
        return new PolicyUpdateResult(
                policyPath,
                saveResult.reloaded().policy(),
                List.copyOf(addedHosts),
                createdNew);
    }

    /**
     * Download {@code remoteImportIris} using {@code updatedPolicy}, verify each response parses as
     * OWL/RDF, write them under {@code <docDir>/imports/}, and merge them into
     * {@code <docDir>/catalog-v001.xml}.
     */
    public static DownloadResult downloadAndCatalogRemoteImports(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs) throws IOException {
        return downloadAndCatalogRemoteImports(
                documentPath,
                updatedPolicy,
                remoteImportIris,
                timeoutMs,
                PinnedOntologyHttpFetcher::fetchWithValidatedRedirects);
    }

    static DownloadResult downloadAndCatalogRemoteImports(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs,
            RemoteFetcher fetcher) throws IOException {
        if (documentPath == null) {
            throw new IllegalArgumentException("documentPath must not be null");
        }
        if (updatedPolicy == null || !updatedPolicy.loaded() || !updatedPolicy.valid()) {
            throw new IOException("A valid loaded project policy is required before downloading.");
        }
        if (remoteImportIris == null || remoteImportIris.isEmpty()) {
            throw new IllegalArgumentException("At least one remote import IRI is required.");
        }
        Path normalizedDoc = documentPath.toAbsolutePath().normalize();
        Path docDir = normalizedDoc.getParent();
        if (docDir == null || !Files.isDirectory(docDir)) {
            throw new IOException("Document directory does not exist: " + normalizedDoc);
        }

        DirectAccessPolicy.NetworkRule rule = new DirectAccessPolicy.Rules(
                        updatedPolicy, AuthenticatedPrincipal.staticAdmin(), false)
                .importNetworkRule()
                .withUiLocalDocumentRoot(docDir);

        List<StagedDownload> staged = new ArrayList<>();
        for (String rawIri : new LinkedHashSet<>(remoteImportIris)) {
            URI uri = URI.create(rawIri.trim());
            PinnedOntologyHttpFetcher.DownloadedDocument fetched =
                    fetcher.fetch(uri, timeoutMs, rule);
            ParsedOntologyMetadata metadata = validateAndInspectOntology(rawIri, fetched.bytes());
            staged.add(new StagedDownload(
                    rawIri,
                    fetched.finalUri() != null ? fetched.finalUri() : uri,
                    fetched.bytes(),
                    metadata.ontologyIri(),
                    metadata.versionIri(),
                    metadata.extension()));
        }

        return persistStagedDownloads(normalizedDoc, docDir, staged);
    }

    /**
     * Best-effort batch download of {@code remoteImportIris}: skips IRIs already mapped in
     * {@code catalog-v001.xml}, persists any succeeded OWL/RDF imports into {@code imports/} and
     * {@code catalog-v001.xml}, rethrows {@link PinnedOntologyHttpFetcher.UnapprovedRedirectHostException}
     * (after flushing prior successes) so the UI can prompt for redirect hosts, and records any
     * other per-import download/parse errors in {@link BatchDownloadResult#failures()}.
     */
    public static BatchDownloadResult downloadAndCatalogRemoteImportsBestEffort(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs) throws IOException {
        return downloadAndCatalogRemoteImportsBestEffort(
                documentPath, updatedPolicy, remoteImportIris, timeoutMs, null, null);
    }

    public static BatchDownloadResult downloadAndCatalogRemoteImportsBestEffort(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs,
            DownloadProgressListener progressListener,
            java.util.function.BooleanSupplier cancelled) throws IOException {
        return downloadAndCatalogRemoteImportsBestEffort(
                documentPath,
                updatedPolicy,
                remoteImportIris,
                timeoutMs,
                PinnedOntologyHttpFetcher::fetchWithValidatedRedirects,
                progressListener,
                cancelled);
    }

    static BatchDownloadResult downloadAndCatalogRemoteImportsBestEffort(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs,
            RemoteFetcher fetcher) throws IOException {
        return downloadAndCatalogRemoteImportsBestEffort(
                documentPath, updatedPolicy, remoteImportIris, timeoutMs, fetcher, null, null);
    }

    static BatchDownloadResult downloadAndCatalogRemoteImportsBestEffort(
            Path documentPath,
            ProjectPolicy updatedPolicy,
            Collection<String> remoteImportIris,
            int timeoutMs,
            RemoteFetcher fetcher,
            DownloadProgressListener progressListener,
            java.util.function.BooleanSupplier cancelled) throws IOException {
        if (documentPath == null) {
            throw new IllegalArgumentException("documentPath must not be null");
        }
        if (updatedPolicy == null || !updatedPolicy.loaded() || !updatedPolicy.valid()) {
            throw new IOException("A valid loaded project policy is required before downloading.");
        }
        if (remoteImportIris == null || remoteImportIris.isEmpty()) {
            throw new IllegalArgumentException("At least one remote import IRI is required.");
        }
        Path normalizedDoc = documentPath.toAbsolutePath().normalize();
        Path docDir = normalizedDoc.getParent();
        if (docDir == null || !Files.isDirectory(docDir)) {
            throw new IOException("Document directory does not exist: " + normalizedDoc);
        }

        DirectAccessPolicy.NetworkRule rule = new DirectAccessPolicy.Rules(
                        updatedPolicy, AuthenticatedPrincipal.staticAdmin(), false)
                .importNetworkRule()
                .withUiLocalDocumentRoot(docDir);

        Set<String> alreadyCataloged = existingLocalCatalogNames(docDir);
        List<String> pendingIris = new ArrayList<>();
        for (String rawIri : new LinkedHashSet<>(remoteImportIris)) {
            if (alreadyCataloged.contains(rawIri)) {
                log.info("protege-mcp: skipping already-cataloged import '{}'", rawIri);
            } else {
                pendingIris.add(rawIri);
            }
        }

        int total = pendingIris.size();
        List<StagedDownload> staged = new ArrayList<>();
        List<FailedImport> failures = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                throw new java.util.concurrent.CancellationException(
                        "External import download cancelled.");
            }
            String rawIri = pendingIris.get(index);
            log.info("protege-mcp: downloading remote import '{}' ({}/{})",
                    rawIri, index + 1, total);
            notifyProgress(
                    progressListener,
                    index,
                    total,
                    "Downloading import:\n" + rawIri);
            try {
                URI uri = URI.create(rawIri.trim());
                PinnedOntologyHttpFetcher.DownloadedDocument fetched =
                        fetcher.fetch(uri, timeoutMs, rule);
                if (cancelled != null && cancelled.getAsBoolean()) {
                    throw new java.util.concurrent.CancellationException(
                            "External import download cancelled.");
                }
                notifyProgress(
                        progressListener,
                        index,
                        total,
                        "Validating OWL/RDF:\n" + rawIri);
                ParsedOntologyMetadata metadata =
                        validateAndInspectOntology(rawIri, fetched.bytes());
                staged.add(new StagedDownload(
                        rawIri,
                        fetched.finalUri() != null ? fetched.finalUri() : uri,
                        fetched.bytes(),
                        metadata.ontologyIri(),
                        metadata.versionIri(),
                        metadata.extension()));
            } catch (PinnedOntologyHttpFetcher.UnapprovedRedirectHostException redirectEx) {
                if (!staged.isEmpty()) {
                    persistStagedDownloads(normalizedDoc, docDir, staged);
                }
                throw redirectEx;
            } catch (IOException | ToolArgException | IllegalArgumentException failure) {
                String msg = failure.getMessage();
                String resolvedMsg = (msg == null || msg.isBlank())
                        ? failure.getClass().getSimpleName()
                        : msg;
                log.warn("protege-mcp: failed to download/parse remote import '{}': {}",
                        rawIri, resolvedMsg);
                failures.add(new FailedImport(rawIri, resolvedMsg));
            }
        }

        if (cancelled != null && cancelled.getAsBoolean()) {
            throw new java.util.concurrent.CancellationException(
                    "External import download cancelled.");
        }
        if (staged.isEmpty()) {
            Path existingCatalog = docDir.resolve(CATALOG_NAME);
            Path catalogPath = Files.isRegularFile(existingCatalog, LinkOption.NOFOLLOW_LINKS)
                    ? existingCatalog : null;
            return new BatchDownloadResult(catalogPath, List.of(), List.copyOf(failures));
        }
        notifyProgress(
                progressListener,
                total,
                total,
                "Saving downloaded import(s) and updating catalog-v001.xml…");
        DownloadResult persisted = persistStagedDownloads(normalizedDoc, docDir, staged);
        return new BatchDownloadResult(
                persisted.catalogPath(), persisted.downloads(), List.copyOf(failures));
    }

    private static void notifyProgress(
            DownloadProgressListener listener, int completed, int total, String message) {
        if (listener != null) {
            listener.onProgress(completed, total, message);
        }
    }

    private static Set<String> existingLocalCatalogNames(Path docDir) {
        Path catalogPath = docDir.resolve(CATALOG_NAME);
        if (Files.isSymbolicLink(catalogPath)
                || !Files.isRegularFile(catalogPath, LinkOption.NOFOLLOW_LINKS)) {
            return Set.of();
        }
        try {
            OfflineCatalog.Document doc = OfflineCatalog.read(catalogPath);
            Set<String> names = new LinkedHashSet<>();
            for (OfflineCatalog.Entry entry : doc.entries()) {
                if (entry.resolved() != null && "file".equalsIgnoreCase(entry.resolved().getScheme())) {
                    try {
                        if (Files.isRegularFile(Path.of(entry.resolved()), LinkOption.NOFOLLOW_LINKS)) {
                            names.add(entry.name());
                        }
                    } catch (IllegalArgumentException ignored) {
                        // Ignore invalid local file URI.
                    }
                }
            }
            return names;
        } catch (IOException ignored) {
            return Set.of();
        }
    }

    private static DownloadResult persistStagedDownloads(
            Path normalizedDoc, Path docDir, List<StagedDownload> staged) throws IOException {
        Path importsDir = docDir.resolve(IMPORTS_DIR_NAME);
        if (Files.isSymbolicLink(docDir) || Files.isSymbolicLink(importsDir)) {
            throw new IOException("Symbolic-link imports directory is not permitted: " + importsDir);
        }
        Files.createDirectories(importsDir);

        List<DownloadedImport> downloads = new ArrayList<>(staged.size());
        List<CatalogMapping> mappings = new ArrayList<>(staged.size());
        Set<Path> reservedPaths = new LinkedHashSet<>();
        for (StagedDownload item : staged) {
            Path target = chooseTargetFile(importsDir, item, reservedPaths);
            reservedPaths.add(target);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                Path temp = Files.createTempFile(importsDir, ".import-", ".tmp");
                try {
                    Files.write(temp, item.bytes());
                    moveReplacing(temp, target);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            log.info("protege-mcp: saved remote import '{}' to {}", item.importIri(), target);
            downloads.add(new DownloadedImport(
                    item.importIri(), target, item.ontologyIri(), item.versionIri()));
            mappings.add(new CatalogMapping(
                    item.importIri(), target, item.ontologyIri(), item.versionIri()));
        }

        Path catalogPath = mergeCatalogMappings(normalizedDoc, mappings);
        return new DownloadResult(catalogPath, List.copyOf(downloads));
    }

    /**
     * Best-effort live snapshot of the on-disk document for scaffold metadata
     * generation; null (identity-only scaffolding) when the document cannot be
     * parsed. Imports are silenced with a placeholder document, mirroring the
     * import-probe loader, so no network access is attempted.
     */
    private static io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshotFor(Path document) {
        Path placeholder = null;
        try {
            placeholder = Files.createTempFile("protege-mcp-scaffold-probe-", ".ofn");
            Files.writeString(placeholder, "Ontology()\n");
            Path probe = placeholder;
            OWLOntologyManager manager = OwlManagers.createConcurrent();
            manager.getIRIMappers().add(ignored -> IRI.create(probe.toUri()));
            OWLOntology parsed = manager.loadOntologyFromOntologyDocument(
                    new FileDocumentSource(document.toFile()),
                    new OWLOntologyLoaderConfiguration()
                            .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                            .setFollowRedirects(false));
            return io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory.snapshot(parsed);
        } catch (IOException | org.semanticweb.owlapi.model.OWLOntologyCreationException
                | RuntimeException unavailable) {
            return null;
        } finally {
            if (placeholder != null) {
                try {
                    Files.deleteIfExists(placeholder);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            }
        }
    }

    private static ParsedOntologyMetadata validateAndInspectOntology(String importIri, byte[] bytes)
            throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException(
                    "Downloaded content from '" + importIri + "' was empty.");
        }
        Path placeholder = null;
        try {
            placeholder = Files.createTempFile("protege-mcp-download-probe-", ".ofn");
            Files.writeString(placeholder, "Ontology()\n");
            IRI placeholderIri = IRI.create(placeholder.toUri());

            OWLOntologyManager manager = OwlManagers.createConcurrent();
            manager.getIRIMappers().add(logical -> placeholderIri);
            OWLOntologyLoaderConfiguration config = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT);

            OWLOntology parsed = manager.loadOntologyFromOntologyDocument(
                    new StreamDocumentSource(new ByteArrayInputStream(bytes)), config);
            OWLOntologyID id = parsed.getOntologyID();
            OWLDocumentFormat format = manager.getOntologyFormat(parsed);
            return new ParsedOntologyMetadata(
                    id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : null,
                    id.getVersionIRI().isPresent() ? id.getVersionIRI().get().toString() : null,
                    extensionForFormat(format));
        } catch (OWLOntologyCreationException e) {
            throw new IOException(
                    "Downloaded content from '" + importIri + "' is not a valid OWL/RDF ontology: "
                            + OwlParsingErrors.conciseMessage(e),
                    e);
        } finally {
            if (placeholder != null) {
                try {
                    Files.deleteIfExists(placeholder);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            }
        }
    }

    private static String extensionForFormat(OWLDocumentFormat format) {
        if (format == null) {
            return ".owl";
        }
        if (format instanceof TurtleDocumentFormat) {
            return ".ttl";
        }
        if (format instanceof RDFXMLDocumentFormat) {
            return ".rdf";
        }
        if (format instanceof FunctionalSyntaxDocumentFormat) {
            return ".ofn";
        }
        if (format instanceof OWLXMLDocumentFormat) {
            return ".owx";
        }
        if (format instanceof ManchesterSyntaxDocumentFormat) {
            return ".omn";
        }
        if (format instanceof RDFJsonLDDocumentFormat) {
            return ".jsonld";
        }
        String name = format.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (name.contains("turtle")) {
            return ".ttl";
        }
        if (name.contains("rdfxml")) {
            return ".rdf";
        }
        if (name.contains("jsonld")) {
            return ".jsonld";
        }
        if (name.contains("functional")) {
            return ".ofn";
        }
        if (name.contains("owlxml")) {
            return ".owx";
        }
        if (name.contains("manchester")) {
            return ".omn";
        }
        return ".owl";
    }

    private static Path chooseTargetFile(
            Path importsDir, StagedDownload item, Set<Path> reservedPaths) throws IOException {
        String baseName = deriveBaseFilename(item.finalUri(), item.importIri());
        String ext = item.extension();
        for (int attempt = 1; attempt < 1000; attempt++) {
            String candidateName = attempt == 1 ? baseName + ext : baseName + "-" + attempt + ext;
            Path candidate = importsDir.resolve(candidateName).normalize();
            if (!candidate.startsWith(importsDir)) {
                throw new IOException("Derived import path escapes imports directory: " + candidate);
            }
            if (Files.isSymbolicLink(candidate)) {
                continue;
            }
            if (reservedPaths.contains(candidate)) {
                continue;
            }
            if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
            if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                byte[] existing = Files.readAllBytes(candidate);
                if (Arrays.equals(existing, item.bytes())) {
                    return candidate;
                }
            }
        }
        throw new IOException("Could not allocate a unique filename under " + importsDir);
    }

    private static String deriveBaseFilename(URI finalUri, String importIri) {
        String raw = null;
        if (finalUri != null && finalUri.getPath() != null) {
            raw = lastNonEmptySegment(finalUri.getPath());
        }
        if ((raw == null || raw.isBlank()) && importIri != null) {
            URI orig = URI.create(importIri.trim());
            if (orig.getPath() != null) {
                raw = lastNonEmptySegment(orig.getPath());
            }
            if ((raw == null || raw.isBlank()) && orig.getHost() != null) {
                raw = orig.getHost();
            }
        }
        if (raw == null || raw.isBlank()) {
            raw = "import";
        }
        int dot = raw.lastIndexOf('.');
        if (dot > 0) {
            String ext = raw.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ONTOLOGY_EXTENSIONS.contains(ext) || "xml".equals(ext) || "owx".equals(ext)) {
                raw = raw.substring(0, dot);
            }
        }
        StringBuilder sanitized = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sanitized.append((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' ? c : '-');
        }
        String cleaned = sanitized.toString().replaceAll("-{2,}", "-");
        while (cleaned.startsWith("-")) {
            cleaned = cleaned.substring(1);
        }
        while (cleaned.endsWith("-")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.isBlank()) {
            return "import";
        }
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }

    private static String lastNonEmptySegment(String path) {
        String[] parts = path.split("/");
        for (int i = parts.length - 1; i >= 0; i--) {
            if (!parts[i].isBlank()) {
                return parts[i];
            }
        }
        return null;
    }

    private static List<Path> collectOntologyFiles(Path root, Path excludedFile) {
        List<Path> found = new ArrayList<>();
        collectRecursive(root, root, excludedFile, 0, found);
        found.sort(Comparator.comparing(path -> root.relativize(path).toString()));
        return found;
    }

    private static void collectRecursive(
            Path root, Path dir, Path excludedFile, int depth, List<Path> out) {
        if (depth > MAX_SCAN_DEPTH || out.size() >= MAX_SCAN_FILES) {
            return;
        }
        try (var stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                if (out.size() >= MAX_SCAN_FILES) {
                    return;
                }
                if (Files.isSymbolicLink(child)) {
                    continue;
                }
                Path normalized = child.toAbsolutePath().normalize();
                if (!normalized.startsWith(root)) {
                    continue;
                }
                String name = normalized.getFileName() == null
                        ? "" : normalized.getFileName().toString();
                if (Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
                    if (!name.startsWith(".")) {
                        collectRecursive(root, normalized, excludedFile, depth + 1, out);
                    }
                    continue;
                }
                if (normalized.equals(excludedFile)
                        || !Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                if (!isOntologyFilename(name)) {
                    continue;
                }
                try {
                    if (Files.size(normalized) <= MAX_SCAN_BYTES) {
                        out.add(normalized);
                    }
                } catch (IOException ignored) {
                    // Ignore unreadable file sizes.
                }
            }
        } catch (IOException | SecurityException ignored) {
            // Ignore unreadable directories.
        }
    }

    private static boolean isOntologyFilename(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return false;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ONTOLOGY_EXTENSIONS.contains(ext);
    }

    private static boolean matchesExact(String target, String ontIri, String verIri) {
        return target.equals(ontIri) || target.equals(verIri);
    }

    private static boolean matchesWithoutTrailingHash(String target, String ontIri, String verIri) {
        String normalizedTarget = stripTrailingHash(target);
        return (ontIri != null && normalizedTarget.equals(stripTrailingHash(ontIri)))
                || (verIri != null && normalizedTarget.equals(stripTrailingHash(verIri)));
    }

    private static String stripTrailingHash(String iri) {
        return iri != null && iri.endsWith("#") ? iri.substring(0, iri.length() - 1) : iri;
    }

    private static boolean isLiteralIpHost(String host) {
        return host.startsWith("[") || host.contains(":")
                || NUMERIC_HOST_PATTERN.matcher(host).matches();
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return lower;
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private record ParsedOntologyMetadata(
            String ontologyIri, String versionIri, String extension) {}

    private record StagedDownload(
            String importIri,
            URI finalUri,
            byte[] bytes,
            String ontologyIri,
            String versionIri,
            String extension) {}
}
