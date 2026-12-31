package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.owl.FormatCompatibility;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.protege.editor.owl.model.IOListenerManager;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.event.EventType;
import org.protege.xmlcatalog.CatalogUtilities;
import org.protege.xmlcatalog.Prefer;
import org.protege.xmlcatalog.XMLCatalog;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLOntologyStorageException;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Serialization-format selection and plain/verified ontology save workflows. */
final class OntologySaveService {

    static final String ON_LOSSY_WARN = "warn";
    static final String ON_LOSSY_FAIL = "fail";

    private static final long SAVE_TIMEOUT_MS = 120_000L;

    private OntologySaveService() {}

    /** Normalize the {@code on_lossy} request arg; null signals an invalid value. */
    static String normalizeOnLossy(String raw) {
        if (raw == null) {
            return ON_LOSSY_WARN;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return (ON_LOSSY_WARN.equals(value) || ON_LOSSY_FAIL.equals(value))
                ? value
                : null;
    }

    /** Attach the format-safeguard result fields (OBO report + lossy warning) when present. */
    private static void attachLossy(
            Tools.Json json,
            FormatCompatibility.OboCompatibility obo,
            FormatCompatibility.LossyWarning lossy) {
        if (obo != null) {
            json.put("obo_compatibility", obo.toJson());
        }
        if (lossy != null) {
            json.put("lossy_format_warning", lossy.toJson());
        }
    }

    /**
     * The saved:false refusal returned when on_lossy=fail and the target format would lose content.
     */
    private static CallToolResult lossyRefusal(
            String format,
            String path,
            FormatCompatibility.OboCompatibility obo,
            FormatCompatibility.LossyWarning lossy) {
        Tools.Json refusal =
                Tools.json()
                        .put("saved", false)
                        .put("error_code", "lossy_format_refused")
                        .put("format", format)
                        .put("path", path)
                        .put("lossy_format_warning", lossy.toJson());
        if (obo != null) {
            refusal.put("obo_compatibility", obo.toJson());
        }
        return refusal.result();
    }

    static OWLOntology resolveTargetOntology(OWLModelManager mm, String ontologyIri) {
        if (ontologyIri == null || ontologyIri.isBlank()) {
            return mm.getActiveOntology();
        }
        OWLOntology found = OntologyDocumentTools.findLoadedOntology(mm, ontologyIri.trim());
        if (found == null) {
            throw new ToolArgException(
                    "No loaded ontology matches ontology_iri='" + ontologyIri
                            + "'. See list_ontologies for loaded ontology ids.");
        }
        return found;
    }

    static List<String> saveTargets(OWLModelManager mm, boolean all) {
        return saveTargets(mm, all, null);
    }

    static List<String> saveTargets(OWLModelManager mm, boolean all, String ontologyIri) {
        List<String> targets = new ArrayList<>();
        Collection<OWLOntology> ontologies =
                all ? mm.getDirtyOntologies() : List.of(resolveTargetOntology(mm, ontologyIri));
        for (OWLOntology ontology : ontologies) {
            IRI document = mm.getOWLOntologyManager().getOntologyDocumentIRI(ontology);
            if (isFileDocument(document)) {
                targets.add(new File(document.toURI()).getAbsolutePath());
            }
        }
        return targets;
    }

    /**
     * Refuse an implicit save whose live targets are not the ones that were authorized. The handler
     * authorizes {@link #saveTargets} before the confirmation dialog; the write itself runs in a later
     * model-thread hop, so the active ontology may have switched or another ontology become dirty in
     * between. Any live target outside {@code authorized} was never checked against the policy.
     */
    static void requireAuthorizedTargets(
            OWLModelManager mm, boolean all, java.util.Collection<String> authorized) {
        requireAuthorizedTargets(mm, all, null, authorized);
    }

    static void requireAuthorizedTargets(
            OWLModelManager mm,
            boolean all,
            String ontologyIri,
            java.util.Collection<String> authorized) {
        if (authorized == null) {
            return;
        }
        for (String live : saveTargets(mm, all, ontologyIri)) {
            if (!authorized.contains(live)) {
                throw new ToolArgException(
                        "The save target changed after it was authorized ("
                                + live
                                + " was not part of the authorized set): the active ontology was switched or"
                                + " another ontology was modified meanwhile. Nothing was written; retry the"
                                + " save.");
            }
        }
    }

    /** Backwards-compatible entry point: a plain save with the default {@code on_lossy=warn}. */
    static CallToolResult saveOntology(OWLModelManager mm, String path) {
        return saveOntology(mm, path, ON_LOSSY_WARN, null);
    }

    /**
     * The user-visible record of an explicit-path save authorized by the invalid-policy bootstrap
     * (save_ontology {@code policy_bootstrap=true}): which policy was invalid, why the write was
     * still contained, and what to do next.
     */
    static Map<String, Object> bootstrapNote(ProjectPolicy discovered) {
        Map<String, Object> note = new LinkedHashMap<>();
        note.put("used", true);
        note.put("policy_path", discovered.path() == null ? null : discovered.path().toString());
        note.put(
                "policy_errors",
                discovered.issues().stream()
                        .filter(issue -> "error".equals(issue.severity()))
                        .map(issue -> issue.code())
                        .distinct()
                        .toList());
        note.put(
                "contained_root",
                discovered.projectRoot() == null ? null : discovered.projectRoot().toString());
        note.put(
                "note",
                "The discovered project policy is invalid; this save was authorized by the"
                    + " explicit-path bootstrap (capability-checked, confined to the canonical"
                    + " project_root, no policy-granted widening). Re-run get_project_policy"
                    + " once the referenced assets exist.");
        return note;
    }

    static CallToolResult saveOntology(
            OWLModelManager mm, String path, String onLossy, Map<String, Object> policyBootstrap) {
        return saveOntology(mm, path, onLossy, policyBootstrap, null);
    }

    static CallToolResult saveOntology(
            OWLModelManager mm,
            String path,
            String onLossy,
            Map<String, Object> policyBootstrap,
            OntologySerializationFormat requestedFormat) {
        return saveOntology(mm, path, onLossy, policyBootstrap, requestedFormat, null);
    }

    static CallToolResult saveOntology(
            OWLModelManager mm,
            String path,
            String onLossy,
            Map<String, Object> policyBootstrap,
            OntologySerializationFormat requestedFormat,
            String ontologyIri) {
        OWLOntology ont = resolveTargetOntology(mm, ontologyIri);
        String explicitTargetLabel = (ontologyIri != null && !ontologyIri.isBlank())
                ? ReadTools.ontologyLabel(ont) : null;
        OWLOntologyManager om = mm.getOWLOntologyManager();
        OWLDocumentFormat current = om.getOntologyFormat(ont);

        // Resolve the format that WILL be used FIRST — it can reject the extension, and the
        // lossy/OBO
        // safeguards must run BEFORE any directory is created, the format is
        // rebound, or the target is replaced. A rejected save-as leaves no side effects.
        File file;
        OWLDocumentFormat format;
        if (path != null) {
            file = new File(path).getAbsoluteFile();
            format = requestedFormat != null
                    ? requestedFormat.createFormat()
                    : formatForPath(path, current);
        } else {
            IRI doc = om.getOntologyDocumentIRI(ont);
            if (!isFileDocument(doc)) {
                return Tools.error(
                        "This ontology has not been saved to a file yet (current document: "
                                + doc
                                + "). Pass 'path' to choose where to write it, e.g. "
                                + "\"/path/to/ontology.ttl\".");
            }
            file = new File(doc.toURI());
            format = requestedFormat != null
                    ? requestedFormat.createFormat()
                    : (current != null ? current : OntologySerializationFormat.RDF_XML.createFormat());
        }

        boolean isWriteOnly = FormatCompatibility.isWriteOnlyFormat(format);
        if (isWriteOnly && path == null) {
            return Tools.error(
                    "Format '" + format.getClass().getSimpleName()
                            + "' is write-only; pass an explicit 'path' to export without"
                            + " overwriting or rebinding the active ontology document.");
        }

        boolean isObo = FormatCompatibility.isOboFormat(format);
        FormatCompatibility.OboCompatibility obo =
                isObo ? FormatCompatibility.oboCompatibility(ont) : null;
        FormatCompatibility.LossyWarning lossy = FormatCompatibility.detectLoss(ont, format);
        if (ON_LOSSY_FAIL.equals(onLossy) && lossy != null) {
            return lossyRefusal(format.getClass().getSimpleName(), file.toString(), obo, lossy);
        }

        if (isWriteOnly) {
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                return Tools.error("Cannot create directory: " + dir);
            }
            if (format.isPrefixOWLOntologyFormat()
                    && current != null
                    && current.isPrefixOWLOntologyFormat()) {
                format.asPrefixOWLOntologyFormat()
                        .copyPrefixesFrom(current.asPrefixOWLOntologyFormat());
            }
            try {
                // Write-only export formats (LaTeX, DL syntax, KRSS2) must NEVER rebind the
                // active ontology's document IRI or primary format.
                om.saveOntology(ont, format, IRI.create(file));
            } catch (OWLOntologyStorageException | RuntimeException e) {
                throw new ToolArgException(
                        "Failed to export ontology in format '"
                                + format.getClass().getSimpleName()
                                + "' to " + file + ": " + e.getMessage());
            }
            Tools.Json ok =
                    Tools.json()
                            .put("saved", true)
                            .putIfNotNull("ontology", explicitTargetLabel)
                            .put("path", file.toString())
                            .put("format", format.getClass().getSimpleName())
                            .putIfNotNull("policy_bootstrap", policyBootstrap);
            attachLossy(ok, obo, lossy);
            return ok.result();
        }

        if (path != null || requestedFormat != null) {
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                return Tools.error("Cannot create directory: " + dir);
            }
            // A save-as picks a fresh format whose prefix map is empty. Carry the ontology's
            // registered prefixes (custom prefixes + default/base) into it so the save does not
            // drop them on disk AND in memory — replacing the format with an empty one would
            // otherwise break every CURIE resolution afterwards (get_entity_context, sparql, ...).
            if (format != current
                    && format.isPrefixOWLOntologyFormat()
                    && current != null
                    && current.isPrefixOWLOntologyFormat()) {
                format.asPrefixOWLOntologyFormat()
                        .copyPrefixesFrom(current.asPrefixOWLOntologyFormat());
            }
            IRI previousDoc = om.getOntologyDocumentIRI(ont);
            om.setOntologyFormat(ont, format);
            if (path != null) {
                om.setOntologyDocumentIRI(ont, IRI.create(file));
            }
            try {
                saveOrThrow(mm, ont);
            } catch (RuntimeException e) {
                // A failed save-as (realistic with OBO, whose writer validates frame structure —
                // e.g. two rdfs:labels on one entity) must not leave the ontology bound to the
                // target that just failed: every later argument-less save AND the GUI's own
                // File ▸ Save would silently retry the broken format/path. Restore the binding.
                if (current != null) {
                    om.setOntologyFormat(ont, current);
                }
                if (path != null) {
                    om.setOntologyDocumentIRI(ont, previousDoc);
                }
                throw e;
            }
            Tools.Json ok =
                    Tools.json()
                            .put("saved", true)
                            .putIfNotNull("ontology", explicitTargetLabel)
                            .put("path", file.toString())
                            .put("format", format.getClass().getSimpleName())
                            .putIfNotNull("policy_bootstrap", policyBootstrap);
            attachLossy(ok, obo, lossy);
            return ok.result();
        }
        saveOrThrow(mm, ont);
        Tools.Json ok =
                Tools.json()
                        .put("saved", true)
                        .putIfNotNull("ontology", explicitTargetLabel)
                        .put("path", file.toString())
                        .putIfNotNull("policy_bootstrap", policyBootstrap);
        attachLossy(ok, obo, lossy);
        return ok.result();
    }

    static CallToolResult verifiedSave(
            ToolContext ctx,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> policyBootstrap) {
        return verifiedSave(ctx, null, summary, path, atomic, backup, onLossy, policyBootstrap);
    }

    static CallToolResult verifiedSave(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> policyBootstrap) {
        return verifiedSave(
                ctx, exchange, summary, path, atomic, backup, onLossy, policyBootstrap, null);
    }

    static CallToolResult verifiedSave(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> policyBootstrap,
            OntologySerializationFormat requestedFormat) {
        return verifiedSave(
                ctx, exchange, summary, path, atomic, backup, onLossy, policyBootstrap,
                requestedFormat, null);
    }

    static CallToolResult verifiedSave(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> policyBootstrap,
            OntologySerializationFormat requestedFormat,
            java.util.List<String> authorizedImplicit) {
        return verifiedSave(
                ctx, exchange, summary, path, atomic, backup, onLossy, policyBootstrap,
                requestedFormat, authorizedImplicit, null);
    }

    static CallToolResult verifiedSave(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> policyBootstrap,
            OntologySerializationFormat requestedFormat,
            java.util.List<String> authorizedImplicit,
            String ontologyIri) {
        CallToolResult denied = WriteAccessPolicy.check(ctx, exchange, summary);
        if (denied != null) {
            return denied;
        }
        RevisionTools.PolicyState policy = RevisionTools.resolvePolicy(ctx, null);
        // The capture hop copies every axiom into a snapshot and computes two canonical-
        // serialization fingerprints. SAVE_TIMEOUT_MS exists for this big-ontology work, so the
        // default EDT bound must not cut it short like the install hop below.
        VerifiedSaveCapture captured =
                ctx.access()
                        .compute(
                                mm ->
                                        captureVerifiedSave(
                                                ctx,
                                                mm,
                                                path,
                                                policy.policy().digest(),
                                                requestedFormat,
                                                authorizedImplicit,
                                                ontologyIri),
                                SAVE_TIMEOUT_MS);
        // Format safeguards: predict serialization loss on the Protégé-free
        // snapshot BEFORE prepare touches the target. Verified save is already fail-closed (a lossy
        // format fails the round-trip comparison), but the OBO report gives an earlier, clearer
        // refusal, and on_lossy=fail turns it into a clean lossy_format_refused.
        final OWLDocumentFormat lossyFormat = captured.format;
        final boolean isObo = FormatCompatibility.isOboFormat(lossyFormat);
        final FormatCompatibility.OboCompatibility obo =
                isObo ? FormatCompatibility.oboCompatibility(captured.snapshot.ontology()) : null;
        final FormatCompatibility.LossyWarning lossy =
                FormatCompatibility.detectLoss(captured.snapshot.ontology(), lossyFormat);
        if (ON_LOSSY_FAIL.equals(onLossy) && lossy != null) {
            return lossyRefusal(
                    lossyFormat.getClass().getSimpleName(), captured.target.toString(), obo, lossy);
        }
        try (VerifiedOntologyWriter.Prepared prepared =
                VerifiedOntologyWriter.prepare(captured.snapshot, captured.target)) {
            ctx.writeLock().lock();
            try {
                return ctx.access()
                        .compute(
                                mm -> {
                                    // Read-only can be switched on while the confirmation dialog is
                                    // open or during a
                                    // long prepare; re-check on the model thread before the disk is
                                    // touched, like
                                    // commit_change_set does after its own confirmation gate.
                                    if (ctx.controller().isReadOnly()) {
                                        return WriteAccessPolicy.readOnlyDenied();
                                    }
                                    var live =
                                            ctx.revisions()
                                                    .current(
                                                            mm,
                                                            policy.policy().digest())
                                                    .revision();
                                    boolean targetUnloaded =
                                            !mm.getOntologies().contains(captured.targetIdentity);
                                    boolean conflict = targetUnloaded;
                                    if (!conflict) {
                                        if (captured.explicitTargetLabel == null) {
                                            conflict = !captured.revision.equals(live)
                                                    || mm.getActiveOntology() != captured.targetIdentity;
                                        } else {
                                            conflict = !captured.targetFingerprint.equals(
                                                    OntologyFingerprints.compute(captured.targetIdentity));
                                        }
                                    }
                                    if (conflict) {
                                        return Tools.json()
                                                .put("saved", false)
                                                .put("error_code", "revision_conflict")
                                                .put(
                                                        "base_revision",
                                                        RevisionTools.revisionJson(
                                                                captured.revision))
                                                .put(
                                                        "current_revision",
                                                        RevisionTools.revisionJson(live))
                                                .put("path", captured.target.toString())
                                                .result();
                                    }
                                    OWLOntology targetOnt = captured.targetIdentity;
                                    VerifiedOntologyWriter.Install install =
                                            prepared.install(atomic, backup);
                                    OWLOntologyManager manager = mm.getOWLOntologyManager();
                                    manager.setOntologyFormat(targetOnt, captured.format);
                                    manager.setOntologyDocumentIRI(
                                            targetOnt, IRI.create(captured.target.toFile()));
                                    mm.setClean(targetOnt);
                                    mm.fireEvent(EventType.ONTOLOGY_SAVED);
                                    if (mm instanceof IOListenerManager) {
                                        ((IOListenerManager) mm)
                                                .fireAfterSaveEvent(
                                                        targetOnt.getOntologyID(),
                                                        captured.target.toFile().toURI());
                                    }
                                    ctx.revisions().invalidate();
                                    var revision =
                                            ctx.revisions()
                                                    .current(
                                                            mm,
                                                            policy.policy().digest())
                                                    .revision();
                                    Tools.Json result =
                                            Tools.json()
                                                    .put("saved", true)
                                                    .put("verified", true)
                                                    .putIfNotNull(
                                                            "ontology",
                                                            captured.explicitTargetLabel)
                                                    .put("path", captured.target.toString())
                                                    .put(
                                                            "format",
                                                            captured.format
                                                                    .getClass()
                                                                    .getSimpleName())
                                                    .put("bytes", prepared.bytes)
                                                    .put("sha256", prepared.sha256)
                                                    .put(
                                                            "round_trip",
                                                            prepared.verification.toJson())
                                                    .put("atomic", install.atomic())
                                                    .putIfNotNull(
                                                            "backup_path",
                                                            install.backupPath() == null
                                                                    ? null
                                                                    : install.backupPath()
                                                                            .toString())
                                                    .put(
                                                            "revision",
                                                            RevisionTools.revisionJson(revision))
                                                    .putIfNotNull(
                                                            "policy_bootstrap", policyBootstrap);
                                    attachLossy(result, obo, lossy);
                                    return result.result();
                                },
                                SAVE_TIMEOUT_MS);
            } finally {
                ctx.writeLock().unlock();
            }
        }
    }

    private static VerifiedSaveCapture captureVerifiedSave(
            ToolContext ctx,
            OWLModelManager mm,
            String configuredPath,
            String policyDigest,
            OntologySerializationFormat requestedFormat,
            java.util.List<String> authorizedImplicit,
            String ontologyIri) {
        if (configuredPath == null) {
            requireAuthorizedTargets(mm, false, ontologyIri, authorizedImplicit);
        }
        OWLOntology targetOnt = resolveTargetOntology(mm, ontologyIri);
        String explicitTargetLabel = (ontologyIri != null && !ontologyIri.isBlank())
                ? ReadTools.ontologyLabel(targetOnt) : null;
        OWLOntologyManager manager = mm.getOWLOntologyManager();
        File target;
        OWLDocumentFormat current = manager.getOntologyFormat(targetOnt);
        OWLDocumentFormat format;
        if (configuredPath != null) {
            target = new File(configuredPath).getAbsoluteFile();
            format = requestedFormat != null
                    ? requestedFormat.createFormat()
                    : formatForPath(configuredPath, current);
        } else {
            IRI document = manager.getOntologyDocumentIRI(targetOnt);
            if (!isFileDocument(document)) {
                throw new ToolArgException(
                        "This ontology has not been saved to a file yet; pass path.");
            }
            target = new File(document.toURI()).getAbsoluteFile();
            format = requestedFormat != null
                    ? requestedFormat.createFormat()
                    : (current != null ? current : formatForPath(target.toString(), null));
        }
        if (FormatCompatibility.isWriteOnlyFormat(format)) {
            throw new ToolArgException(
                    "Format '" + format.getClass().getSimpleName()
                            + "' is write-only and does not support verify_round_trip, atomic, or"
                            + " backup saves. Use save_ontology with an explicit path without"
                            + " verify_round_trip/atomic/backup.");
        }
        if (format != current
                && format.isPrefixOWLOntologyFormat()
                && current != null
                && current.isPrefixOWLOntologyFormat()) {
            format.asPrefixOWLOntologyFormat()
                    .copyPrefixesFrom(current.asPrefixOWLOntologyFormat());
        }
        if (mm instanceof IOListenerManager) {
            ((IOListenerManager) mm).fireBeforeSaveEvent(targetOnt.getOntologyID(), target.toURI());
        }
        var revision = ctx.revisions().current(mm, policyDigest).revision();
        OntologyFingerprint targetFp = OntologyFingerprints.compute(targetOnt);
        return new VerifiedSaveCapture(
                targetOnt,
                explicitTargetLabel,
                targetFp,
                target.toPath(),
                format,
                VerifiedOntologyWriter.snapshot(targetOnt, format),
                revision);
    }

    private record VerifiedSaveCapture(
            OWLOntology targetIdentity,
            String explicitTargetLabel,
            OntologyFingerprint targetFingerprint,
            java.nio.file.Path target,
            OWLDocumentFormat format,
            VerifiedOntologyWriter.Snapshot snapshot,
            io.github.hakjuoh.protege_mcp.contracts.ModelRevision revision) {}

    /**
     * Save every dirty (modified since its last save) ontology to its existing document. An
     * ontology without a file document (never saved, or loaded straight from the web) has nowhere
     * safe to be written implicitly, so it is reported under 'skipped' instead — make it active and
     * use save_ontology with 'path'. One failed save does not abort the rest.
     */
    static CallToolResult saveAllDirty(OWLModelManager mm) {
        List<OWLOntology> dirty = new ArrayList<>(mm.getDirtyOntologies());
        dirty.sort(Comparator.comparing(ReadTools::ontologyLabel));
        OWLOntologyManager om = mm.getOWLOntologyManager();
        List<Map<String, Object>> saved = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (OWLOntology o : dirty) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ontology", ReadTools.ontologyLabel(o));
            IRI doc = om.getOntologyDocumentIRI(o);
            if (!isFileDocument(doc)) {
                row.put(
                        "reason",
                        "no file document to save to (current document: "
                                + doc
                                + ") — set it active and use save_ontology with 'path'");
                skipped.add(row);
                continue;
            }
            try {
                mm.save(o);
                row.put("path", new File(doc.toURI()).toString());
                saved.add(row);
            } catch (OWLOntologyStorageException | RuntimeException e) {
                // RuntimeException too: a storer's unchecked IO wrapper must not abort the rest
                row.put("reason", "save failed: " + e.getMessage());
                skipped.add(row);
            }
        }
        return Tools.json()
                .put("saved", saved)
                .put("skipped", skipped)
                .put(
                        "message",
                        dirty.isEmpty()
                                ? "Nothing to save — no ontology has unsaved changes."
                                : saved.size()
                                        + " of "
                                        + dirty.size()
                                        + " modified "
                                        + (dirty.size() == 1 ? "ontology" : "ontologies")
                                        + " saved.")
                .result();
    }

    private static void saveOrThrow(OWLModelManager mm, OWLOntology ont) {
        try {
            mm.save(ont);
        } catch (OWLOntologyStorageException e) {
            throw new ToolArgException("Save failed: " + e.getMessage());
        }
    }

    static boolean isFileDocument(IRI iri) {
        if (iri == null) {
            return false;
        }
        try {
            return "file".equalsIgnoreCase(iri.toURI().getScheme());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Gather the active ontology's imports closure (or all loaded ontologies) into a local
     * directory without rebinding the live workspace's document IRIs, optionally writing a local
     * {@code catalog-v001.xml} (Protégé {@code File ▸ Gather ontologies...} parity).
     */
    static CallToolResult gatherOntologies(
            OWLModelManager mm,
            Path gatherDir,
            WorkspaceScope scope,
            OntologySerializationFormat requestedFormat,
            boolean writeCatalog,
            String onLossy) {
        OWLOntology active = mm.getActiveOntology();
        OWLOntologyManager om = mm.getOWLOntologyManager();
        List<OWLOntology> targets = new ArrayList<>(
                scope == WorkspaceScope.LOADED ? mm.getOntologies() : active.getImportsClosure());
        targets.sort(Comparator
                .comparing((OWLOntology o) -> !o.equals(active))
                .thenComparing(ReadTools::ontologyLabel));

        if (Files.exists(gatherDir) && !Files.isDirectory(gatherDir)) {
            return Tools.error("gather_dir exists and is not a directory: " + gatherDir);
        }
        try {
            Files.createDirectories(gatherDir);
        } catch (IOException e) {
            return Tools.error("Cannot create gather_dir '" + gatherDir + "': " + e.getMessage());
        }
        Path canonicalDir;
        try {
            canonicalDir = gatherDir.toRealPath();
        } catch (IOException e) {
            return Tools.error("Cannot resolve gather_dir '" + gatherDir + "': " + e.getMessage());
        }

        // Pre-resolve target formats and filenames and enforce on_lossy=fail before touching disk.
        record PlannedGather(
                OWLOntology ontology,
                OWLDocumentFormat format,
                Path targetFile,
                FormatCompatibility.OboCompatibility obo,
                FormatCompatibility.LossyWarning lossy) {}

        if (requestedFormat != null && requestedFormat.isWriteOnly()) {
            return Tools.error(
                    "gather_ontologies requires a reloadable format so the generated"
                            + " catalog-v001.xml can be loaded offline; '"
                            + requestedFormat.wireName() + "' is write-only.");
        }
        List<PlannedGather> planned = new ArrayList<>();
        Set<String> usedNames = new LinkedHashSet<>();
        for (int i = 0; i < targets.size(); i++) {
            OWLOntology ont = targets.get(i);
            OWLDocumentFormat current = om.getOntologyFormat(ont);
            OWLDocumentFormat outFormat = requestedFormat != null
                    ? requestedFormat.createFormat()
                    : (current != null ? current : OntologySerializationFormat.RDF_XML.createFormat());
            if (outFormat != current
                    && outFormat.isPrefixOWLOntologyFormat()
                    && current != null
                    && current.isPrefixOWLOntologyFormat()) {
                outFormat.asPrefixOWLOntologyFormat()
                        .copyPrefixesFrom(current.asPrefixOWLOntologyFormat());
            }
            boolean isObo = FormatCompatibility.isOboFormat(outFormat);
            FormatCompatibility.OboCompatibility obo =
                    isObo ? FormatCompatibility.oboCompatibility(ont) : null;
            FormatCompatibility.LossyWarning lossy = FormatCompatibility.detectLoss(ont, outFormat);

            String filename = uniqueGatherFilename(om, ont, requestedFormat, i + 1, usedNames);
            Path targetFile = canonicalDir.resolve(filename).normalize();
            if (!targetFile.startsWith(canonicalDir) || targetFile.equals(canonicalDir)) {
                return Tools.error("Computed gather target escapes gather_dir: " + targetFile);
            }
            if (Files.isSymbolicLink(targetFile)) {
                return Tools.error("Refusing to overwrite symbolic link in gather_dir: " + targetFile);
            }
            if (ON_LOSSY_FAIL.equals(onLossy) && lossy != null) {
                return lossyRefusal(
                        outFormat.getClass().getSimpleName(), targetFile.toString(), obo, lossy);
            }
            planned.add(new PlannedGather(ont, outFormat, targetFile, obo, lossy));
        }

        List<Map<String, Object>> savedRows = new ArrayList<>();
        Map<OWLOntology, Path> gatheredPaths = new LinkedHashMap<>();
        for (PlannedGather item : planned) {
            try {
                om.saveOntology(
                        item.ontology(),
                        item.format(),
                        IRI.create(item.targetFile().toFile()));
            } catch (OWLOntologyStorageException | RuntimeException e) {
                throw new ToolArgException(
                        "Failed to gather ontology '" + ReadTools.ontologyLabel(item.ontology())
                                + "' to " + item.targetFile() + ": " + e.getMessage());
            }
            gatheredPaths.put(item.ontology(), item.targetFile());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ontology", ReadTools.ontologyLabel(item.ontology()));
            row.put("path", item.targetFile().toString());
            row.put("format", item.format().getClass().getSimpleName());
            if (item.lossy() != null) {
                row.put("lossy_format_warning", item.lossy().toJson());
            }
            if (item.obo() != null) {
                row.put("obo_compatibility", item.obo().toJson());
            }
            savedRows.add(row);
        }

        String catalogPathString = null;
        int catalogEntryCount = 0;
        List<Map<String, Object>> catalogSkipped = new ArrayList<>();
        if (writeCatalog) {
            File catalogFile = canonicalDir.resolve("catalog-v001.xml").toFile();
            XMLCatalog catalog = new XMLCatalog(canonicalDir.toUri());
            catalog.setPrefer(Prefer.PUBLIC);
            CatalogTools.preserveNextCatalogs(catalogFile.toPath(), catalog);

            List<Map<String, Object>> catalogEntries = new ArrayList<>();
            Set<String> seenNames = new LinkedHashSet<>();
            Set<OWLImportsDeclaration> declarations = new LinkedHashSet<>();
            for (OWLOntology o : targets) {
                declarations.addAll(o.getImportsDeclarations());
            }
            for (OWLImportsDeclaration decl : declarations) {
                String declIri = decl.getIRI().toString();
                OWLOntology imported = om.getImportedOntology(decl);
                if (imported == null || !gatheredPaths.containsKey(imported)) {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("import", declIri);
                    s.put("reason", imported == null
                            ? "unresolved import (not loaded in the workspace)"
                            : "imported ontology outside gather scope");
                    catalogSkipped.add(s);
                    continue;
                }
                URI relative = CatalogUtilities.relativize(
                        gatheredPaths.get(imported).toUri(), catalog);
                CatalogTools.addEntry(catalog, catalogEntries, seenNames, declIri, relative);
                OWLOntologyID id = imported.getOntologyID();
                if (id.getOntologyIRI().isPresent()) {
                    CatalogTools.addEntry(
                            catalog, catalogEntries, seenNames,
                            id.getOntologyIRI().get().toString(), relative);
                }
                if (id.getVersionIRI().isPresent()) {
                    CatalogTools.addEntry(
                            catalog, catalogEntries, seenNames,
                            id.getVersionIRI().get().toString(), relative);
                }
            }
            try {
                CatalogUtilities.save(catalog, catalogFile);
            } catch (IOException e) {
                return Tools.error("Failed to write gathered catalog: " + e.getMessage());
            }
            catalogPathString = catalogFile.toString();
            catalogEntryCount = catalogEntries.size();
        }

        return Tools.json()
                .put("gathered", true)
                .put("gather_dir", canonicalDir.toString())
                .put("scope", scope.wireName())
                .put("ontology_count", savedRows.size())
                .put("saved", savedRows)
                .putIfNotNull("catalog", catalogPathString)
                .put("catalog_entry_count", catalogEntryCount)
                .put("skipped", catalogSkipped)
                .result();
    }

    private static String uniqueGatherFilename(
            OWLOntologyManager om,
            OWLOntology ont,
            OntologySerializationFormat requestedFormat,
            int index,
            Set<String> usedNames) {
        String rawName = null;
        IRI docIri = om.getOntologyDocumentIRI(ont);
        if (docIri != null) {
            try {
                String p = docIri.toURI().getPath();
                if (p != null && !p.isBlank() && !p.endsWith("/")) {
                    rawName = new File(p).getName();
                }
            } catch (RuntimeException ignored) {
                // fallback below
            }
        }
        if ((rawName == null || rawName.isBlank()) && ont.getOntologyID().getOntologyIRI().isPresent()) {
            IRI ontIri = ont.getOntologyID().getOntologyIRI().get();
            String candidate = ontIri.getRemainder().orNull();
            if (candidate == null || candidate.isBlank()) {
                String s = ontIri.toString();
                int slash = s.lastIndexOf('/');
                if (slash >= 0 && slash < s.length() - 1) {
                    candidate = s.substring(slash + 1);
                }
            }
            rawName = candidate;
        }
        if (rawName == null || rawName.isBlank()) {
            rawName = "ontology-" + index;
        }
        String sanitized = rawName.replaceAll("[^A-Za-z0-9._-]", "_");
        while (sanitized.startsWith(".")) {
            sanitized = sanitized.substring(1);
        }
        if (sanitized.isBlank()) {
            sanitized = "ontology-" + index;
        }

        String stem;
        String ext;
        if (requestedFormat != null) {
            stem = OntologySerializationFormat.stripKnownExtension(sanitized);
            ext = requestedFormat.defaultExtension();
        } else {
            String stripped = OntologySerializationFormat.stripKnownExtension(sanitized);
            if (!stripped.equals(sanitized)) {
                stem = stripped;
                ext = sanitized.substring(stripped.length());
            } else {
                stem = sanitized;
                ext = OntologySerializationFormat.RDF_XML.defaultExtension();
            }
        }
        if (stem.isBlank()) {
            stem = "ontology-" + index;
        }
        String candidate = stem + ext;
        int suffix = 2;
        while (!usedNames.add(candidate.toLowerCase(Locale.ROOT))) {
            candidate = stem + "-" + suffix + ext;
            suffix++;
        }
        return candidate;
    }

    /**
     * Pick a serialization format from the file extension. A path with no extension keeps the
     * ontology's current format (or RDF/XML when there is none, e.g. a fresh module); an extension
     * we do not recognize is an error rather than a silent fallback.
     */
    static OWLDocumentFormat formatForPath(String path, OWLDocumentFormat current) {
        OntologySerializationFormat parsed;
        try {
            parsed = OntologySerializationFormat.fromPathExtension(path);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
        if (parsed != null) {
            return parsed.createFormat();
        }
        return current != null ? current : OntologySerializationFormat.RDF_XML.createFormat();
    }
}
