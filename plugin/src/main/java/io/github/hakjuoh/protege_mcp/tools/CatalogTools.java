package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.xmlcatalog.CatalogUtilities;
import org.protege.xmlcatalog.Prefer;
import org.protege.xmlcatalog.XMLCatalog;
import org.protege.xmlcatalog.entry.NextCatalogEntry;
import org.protege.xmlcatalog.entry.UriEntry;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Generate/refresh an OASIS XML catalog ({@code catalog-v001.xml}) for the active ontology's imports,
 * mapping each imported ontology IRI to the local file it loaded from (relative to the catalog folder).
 * This is the piece that lets a tool-reconstructed multi-module ontology be re-opened in Protégé with
 * its imports resolving offline — catalog files live outside the OWL axiom model, so no other tool can
 * produce them. Writing the catalog is a filesystem write (not an {@code applyChange}); it is gated by
 * the same read-only/confirmation switch as the other write tools but is NOT on the undo stack.
 */
public final class CatalogTools {

    private final ToolContext ctx;

    CatalogTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    /** Protégé's catalog file name (matches OntologyCatalogManager.CATALOG_NAME). */
    private static final String CATALOG_NAME = "catalog-v001.xml";

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new CatalogTools(ctx));
    }

    record WriteCatalogInput(
            @Param(description = "Target folder, or a catalog file path (default: the active ontology's document folder, file catalog-v001.xml).")
            String path,

            @JsonProperty("direct_imports_only")
            @Param(description = "Map only directly-imported ontologies instead of the full imports closure (default false).")
            Boolean directImportsOnly) {
    }

    @McpTool(
            tool = BuiltInTool.WRITE_CATALOG,
            title = "Write Catalog",
            description = "Write an OASIS catalog-v001.xml next to the active ontology that maps "
                    + "each imported ontology IRI (and version IRI) to the local file it loaded "
                    + "from, so the module re-opens offline. Imports that are unresolved or not "
                    + "backed by a local file are reported as skipped. Not undoable.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    public CallToolResult writeCatalog(WriteCatalogInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String configuredPath = Tools.optString(a, "path");
                    boolean directOnly = Tools.optBool(a, "direct_imports_only", false);
                    DirectAccessPolicy.Rules accessRules = DirectAccessPolicy.resolve(ctx, ex);
                    final String path;
                    Path authorizedImplicit = null;
                    if (configuredPath != null) {
                        path = accessRules.writePath(configuredPath).toString();
                    } else {
                        Path target = ctx.access().compute(mm -> {
                            OWLOntology active = mm.getActiveOntology();
                            return SidecarPaths.resolveSidecarFile(mm.getOWLOntologyManager(), active,
                                    null, CATALOG_NAME).toPath();
                        });
                        accessRules.implicitPath(target, true);
                        authorizedImplicit = target;
                        path = null;
                    }
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex,
                            "write catalog-v001.xml for the active ontology's imports"
                                    + (authorizedImplicit == null ? "" : " (" + authorizedImplicit + ")"));
                    if (denied != null) {
                        return denied;
                    }
                    final Path authorized = authorizedImplicit;
                    return ctx.access().compute(mm -> writeCatalog(mm, path, directOnly, authorized));
    }

    private static CallToolResult writeCatalog(OWLModelManager mm, String path, boolean directOnly) {
        return writeCatalog(mm, path, directOnly, null);
    }

    /**
     * {@code authorizedImplicit} is the default target the handler authorized before the confirmation
     * dialog. The active ontology may have changed while the dialog was open, which would silently move the
     * implicit target into a folder that was never checked, so a differing target is refused.
     */
    static CallToolResult writeCatalog(
            OWLModelManager mm, String path, boolean directOnly, Path authorizedImplicit) {
        OWLOntology active = mm.getActiveOntology();
        OWLOntologyManager om = mm.getOWLOntologyManager();

        File catalogFile = SidecarPaths.resolveSidecarFile(om, active, path, CATALOG_NAME);
        if (path == null && authorizedImplicit != null
                && !catalogFile.toPath().toAbsolutePath().normalize()
                        .equals(authorizedImplicit.toAbsolutePath().normalize())) {
            return Tools.error("The catalog target changed after it was authorized (now " + catalogFile
                    + ", authorized " + authorizedImplicit + "): the active ontology was switched. Nothing was "
                    + "written; retry write_catalog.");
        }
        File folder = catalogFile.getParentFile();
        if (folder == null) {
            return Tools.error("Cannot determine a catalog folder from path '" + path + "'.");
        }
        if (!folder.isDirectory() && !folder.mkdirs()) {
            return Tools.error("Catalog folder does not exist and could not be created: " + folder);
        }

        // A catalog symlink must keep working: resolve the real target so the atomic replace below swaps
        // the linked file's content instead of replacing (and breaking) the link itself.
        Path catalogPath = catalogFile.toPath();
        try {
            if (Files.isSymbolicLink(catalogPath)) {
                catalogPath = catalogPath.toRealPath();
            }
        } catch (IOException e) {
            return Tools.error("Cannot resolve the catalog symbolic link '" + catalogFile + "': "
                    + e.getMessage());
        }

        // Refresh MERGES with the existing catalog: hand-written <uri> entries, Protégé's folder-repository
        // groups, rewrite/system/public/nextCatalog entries and mappings for ontologies outside the current
        // import scope all stay. Only the names regenerated below are replaced.
        XMLCatalog catalog = null;
        String warning = null;
        if (Files.isRegularFile(catalogPath)) {
            try {
                catalog = CatalogUtilities.parseDocument(catalogPath.toUri().toURL());
            } catch (IOException | RuntimeException e) {
                warning = "The existing catalog could not be parsed (" + e.getMessage()
                        + "); it was rewritten from scratch.";
            }
        }
        if (catalog == null) {
            catalog = new XMLCatalog(folder.toURI());
            catalog.setPrefer(Prefer.PUBLIC);
            preserveNextCatalogs(catalogPath, catalog);
        }
        int existingEntryCount = catalog.getEntries().size();
        List<Map<String, Object>> replaced = new ArrayList<>();

        List<Map<String, Object>> entries = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        Set<String> seenNames = new LinkedHashSet<>();   // dedup catalog entry names

        // Map by IMPORT DECLARATION, not just by imported-ontology IRI: the IRI written in owl:imports
        // is what Protégé resolves on reopen, and it can differ from the imported ontology's own IRI
        // (e.g. a BFO / cache document URL whose ontology IRI is different). For each declaration in
        // scope we map the declaration IRI AND the resolved ontology's IRI/version, all → the local
        // file it loaded from, so the catalog resolves the import however it is referenced.
        Set<OWLImportsDeclaration> declarations = new LinkedHashSet<>();
        if (directOnly) {
            declarations.addAll(active.getImportsDeclarations());
        } else {
            for (OWLOntology o : active.getImportsClosure()) {
                declarations.addAll(o.getImportsDeclarations());
            }
        }

        for (OWLImportsDeclaration decl : declarations) {
            String declIri = decl.getIRI().toString();
            OWLOntology imported = om.getImportedOntology(decl);
            if (imported == null) {
                skipped.add(skip(declIri, "unresolved import (not loaded in the workspace)"));
                continue;
            }
            IRI docIri = om.getOntologyDocumentIRI(imported);
            File docFile = SidecarPaths.toFile(docIri);
            if (docFile == null || !docFile.isFile()) {
                skipped.add(skip(declIri, "no local file document (document IRI: " + docIri + ")"));
                continue;
            }
            URI relative = CatalogUtilities.relativize(docFile.toURI(), catalog);
            addEntry(catalog, entries, replaced, seenNames, declIri, relative);
            OWLOntologyID id = imported.getOntologyID();
            if (id.getOntologyIRI().isPresent()) {
                addEntry(catalog, entries, replaced, seenNames, id.getOntologyIRI().get().toString(), relative);
            }
            if (id.getVersionIRI().isPresent()) {
                addEntry(catalog, entries, replaced, seenNames, id.getVersionIRI().get().toString(), relative);
            }
        }

        Path temp = null;
        try {
            // Temp file + atomic move: a failed save never truncates the existing catalog in place.
            temp = Files.createTempFile(catalogPath.toAbsolutePath().getParent(), ".catalog-v001-", ".tmp");
            CatalogUtilities.save(catalog, temp.toFile());
            try {
                Files.move(temp, catalogPath, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, catalogPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            return Tools.error("Failed to write catalog: " + e.getMessage());
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // best-effort cleanup of a leftover temp file
                }
            }
        }

        Tools.Json out = Tools.json()
                .put("catalog", catalogFile.toString())
                .put("entries", entries)
                .put("entry_count", entries.size())
                .put("preserved_entry_count", existingEntryCount - replaced.size())
                .put("replaced_entries", replaced)
                .put("skipped", skipped);
        if (warning != null) {
            out.put("warning", warning);
        }
        return out.result();
    }

    static void preserveNextCatalogs(Path catalogPath, XMLCatalog target) {
        if (catalogPath == null || !Files.isRegularFile(catalogPath) || Files.isSymbolicLink(catalogPath)) {
            return;
        }
        try {
            OfflineCatalog.Document existing = OfflineCatalog.read(catalogPath);
            Set<URI> seen = new LinkedHashSet<>();
            for (URI next : existing.nextCatalogs()) {
                URI ref = "file".equalsIgnoreCase(next.getScheme())
                        ? CatalogUtilities.relativize(next, target)
                        : next;
                if (seen.add(ref)) {
                    target.addEntry(new NextCatalogEntry("Preserved Next Catalog", target, ref, null));
                }
            }
        } catch (IOException ignored) {
            // Best-effort preservation: an unreadable/corrupt existing catalog is still overwritten cleanly.
        }
    }

    /** Add-only variant for callers that build a fresh catalog (e.g. gather_ontologies). */
    static void addEntry(XMLCatalog catalog, List<Map<String, Object>> entries,
            Set<String> seenNames, String name, URI uri) {
        addEntry(catalog, entries, new ArrayList<>(), seenNames, name, uri);
    }

    static void addEntry(XMLCatalog catalog, List<Map<String, Object>> entries,
            List<Map<String, Object>> replaced, Set<String> seenNames, String name, URI uri) {
        if (!seenNames.add(name)) {
            return;   // a name can be reached via both a declaration IRI and an ontology IRI — map once
        }
        // Replace (in place) an existing top-level mapping for this name; everything else is preserved.
        for (org.protege.xmlcatalog.entry.Entry existing : new ArrayList<>(catalog.getEntries())) {
            if (existing instanceof UriEntry old && name.equals(old.getName())) {
                catalog.removeEntry(existing);
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("name", name);
                r.put("previous_uri", String.valueOf(old.getUri()));
                replaced.add(r);
            }
        }
        catalog.addEntry(new UriEntry("User Entered Import Resolution", catalog, name, uri, null));
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("uri", uri.toString());
        entries.add(e);
    }

    private static Map<String, Object> skip(String importIri, String reason) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("import", importIri);
        s.put("reason", reason);
        return s;
    }
}
