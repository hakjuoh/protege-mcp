package io.github.hakjuoh.protege_mcp.core.headless;

import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.bool;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.integer;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.optText;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.stringList;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.util.OWLEntityRenamer;

import com.google.common.base.Optional;

import io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.LocalityModuleExtractor;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType;

import uk.ac.manchester.cs.owlapi.modularity.ModuleType;

/**
 * Headless stdio handlers for {@code extract_module}, {@code transfer_axioms}, and
 * {@code rename_entities}.
 */
final class HeadlessRefactorAndModuleHandler {

    private static final int SAMPLE_LIMIT = 20;

    private HeadlessRefactorAndModuleHandler() {
    }

    // ================================================================== extract_module

    static Map<String, Object> extractModule(
            HeadlessSessionWorkspace session, Map<String, Object> args) throws IOException {
        List<String> seeds = stringList(args, "signature");
        if (seeds.isEmpty()) {
            throw failure("invalid_request",
                    "Provide at least one seed entity in 'signature' (a name or full IRI of a"
                            + " class, property, or individual).");
        }
        ModuleType moduleType;
        boolean fromClosure;
        try {
            moduleType = LocalityModuleExtractor.parseModuleType(optText(args, "module_type"));
            fromClosure = LocalityModuleExtractor.parseFromClosure(optText(args, "source"));
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
        boolean copyPrefixes = bool(args, "copy_prefixes", true);
        String iriStr = optText(args, "iri");
        String pathArg = optText(args, "path");

        OWLOntologyManager manager = session.manager();
        OWLOntology active = session.activeOntology();
        Set<OWLOntology> scope = fromClosure
                ? active.getImportsClosure()
                : Collections.singleton(active);

        Path confinedTarget = null;
        if (pathArg != null) {
            try {
                confinedTarget = HeadlessOntologySaver.resolveConfinedDestination(
                        session.projectRoot(), pathArg);
            } catch (IOException escape) {
                throw failure("path_outside_project", escape.getMessage());
            }
        }

        Set<OWLEntity> seedSignature = new LinkedHashSet<>();
        List<String> unresolved = new ArrayList<>();
        for (String ref : seeds) {
            Set<OWLEntity> found = HeadlessEntitySupport.findEntities(active, scope, ref);
            if (found.isEmpty()) {
                unresolved.add(ref);
            } else {
                seedSignature.addAll(found);
            }
        }
        if (seedSignature.isEmpty()) {
            throw failure("entity_not_found",
                    "None of the seed(s) " + seeds + " resolved to an entity in the "
                            + (fromClosure ? "imports closure" : "active ontology") + ".");
        }

        OWLOntology snapshotSource;
        try {
            snapshotSource = LocalityModuleExtractor.snapshotSource(scope);
        } catch (OWLOntologyCreationException e) {
            throw failure("extract_module_failed",
                    "Could not prepare a module-extraction workspace: " + e.getMessage());
        }
        Map<String, String> sourcePrefixes = copyPrefixes
                ? LocalityModuleExtractor.collectSourcePrefixes(manager, active, scope)
                : Map.of();
        Set<OWLAxiom> moduleAxioms = LocalityModuleExtractor.extract(
                snapshotSource, seedSignature, moduleType);
        IRI moduleIri = iriStr == null ? null : requireAbsoluteIri(iriStr, "iri");

        Set<OWLEntity> signature = new LinkedHashSet<>();
        for (OWLAxiom ax : moduleAxioms) {
            signature.addAll(ax.getSignature());
        }

        Map<String, Object> moduleMeta = new LinkedHashMap<>();
        moduleMeta.put("iri", moduleIri == null ? null : moduleIri.toString());
        moduleMeta.put("anonymous", moduleIri == null);

        Map<String, Object> seedReport = new LinkedHashMap<>();
        seedReport.put("requested", seeds.size());
        seedReport.put("resolved", seedSignature.size());
        seedReport.put("unresolved", unresolved);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("module", moduleMeta);
        out.put("module_type", moduleType.name());
        out.put("source", fromClosure ? "imports_closure" : "active");
        out.put("seeds", seedReport);
        out.put("axioms", moduleAxioms.size());
        out.put("entities", signature.size());

        if (confinedTarget != null) {
            OWLOntologyManager modMgr = OwlManagers.create();
            OWLOntology module;
            try {
                module = moduleIri != null
                        ? modMgr.createOntology(moduleAxioms, moduleIri)
                        : modMgr.createOntology(moduleAxioms);
            } catch (OWLOntologyCreationException e) {
                throw failure("extract_module_failed",
                        "Could not assemble the module ontology: " + e.getMessage());
            }
            int prefixesCopied = copyPrefixes
                    ? LocalityModuleExtractor.applyPrefixesToOntology(modMgr, module, sourcePrefixes)
                    : 0;
            HeadlessOntologySaver.SaveOutcome outcome = HeadlessOntologySaver.save(
                    modMgr, module, session.projectRoot(), confinedTarget,
                    new HeadlessOntologySaver.Options(null, false, false, false, "warn"));
            if (copyPrefixes || prefixesCopied > 0) {
                out.put("prefixes_copied", prefixesCopied);
            }
            out.put("saved", true);
            out.put("path", outcome.path().toString());
            out.put("format", outcome.format());
            return out;
        }

        OWLOntologyID id = moduleIri != null
                ? new OWLOntologyID(Optional.of(moduleIri), Optional.<IRI>absent())
                : new OWLOntologyID();
        if (moduleIri != null && session.findSessionOntology(moduleIri.toString()) != null) {
            throw failure("ontology_already_loaded",
                    "An ontology with IRI '" + moduleIri + "' is already loaded in this session.");
        }
        OWLOntology created;
        try {
            created = manager.createOntology(id);
        } catch (OWLOntologyCreationException e) {
            throw failure("extract_module_failed",
                    "Could not create the module ontology: " + e.getMessage());
        }
        if (!moduleAxioms.isEmpty()) {
            manager.addAxioms(created, moduleAxioms);
        }
        int prefixesCopied = copyPrefixes
                ? LocalityModuleExtractor.applyPrefixesToOntology(manager, created, sourcePrefixes)
                : 0;
        session.registerCreatedOntology(created, true);
        if (copyPrefixes || prefixesCopied > 0) {
            out.put("prefixes_copied", prefixesCopied);
        }
        out.put("loaded", "workspace");
        out.put("note", "The module was loaded as a new, now-active ontology in the headless "
                + "workspace. Save it with save_ontology (pass 'path'), or export directly next "
                + "time with extract_module's 'path'.");
        return out;
    }

    // ================================================================== transfer_axioms

    static Map<String, Object> transferAxioms(
            HeadlessSessionWorkspace session, Map<String, Object> args) throws IOException {
        String actionRaw = optText(args, "action");
        if (actionRaw == null) {
            throw failure("invalid_request", "transfer_axioms requires 'action' (copy, move, or delete).");
        }
        OntologyRefactorService.TransferAction action;
        try {
            action = OntologyRefactorService.TransferAction.parse(actionRaw);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
        String targetRef = optText(args, "target_ontology");
        String newOntIri = optText(args, "new_ontology_iri");
        String newVerIri = optText(args, "new_version_iri");
        boolean keepActive = bool(args, "keep_active", false);
        boolean preview = bool(args, "preview", false);
        validateTransferTargets(action, targetRef, newOntIri, newVerIri);

        OWLOntologyManager manager = session.manager();
        OWLOntology active = session.activeOntology();
        List<OWLOntology> sources = resolveSourceOntologies(session, stringList(args, "source_ontologies"));
        OWLOntology existingTarget = (action == OntologyRefactorService.TransferAction.DELETE || newOntIri != null)
                ? null : resolveTargetOntology(session, targetRef);
        Set<OWLOntology> lookupScope = collectLookupScope(active, sources, existingTarget);

        OntologyRefactorService.TransferFilter filter = parseTransferFilter(active, lookupScope, args);
        OntologyRefactorService.TransferOptions options = parseTransferOptions(args);
        boolean copyPrefixes = resolveCopyPrefixes(action, args, newOntIri != null);

        OntologyRefactorService.TransferResult plan;
        try {
            plan = OntologyRefactorService.planTransferAxioms(
                    manager.getOWLDataFactory(), action, sources, existingTarget, filter, options);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }

        if (preview) {
            if (newOntIri != null) {
                Set<IRI> newIris = newTargetIris(newOntIri, newVerIri);
                int effectiveImports = countNonSelfImports(plan.changes(), newIris);
                int copyablePrefixes = copyPrefixes
                        ? countCopyablePrefixes(manager, sources, null) : 0;
                Map<String, Object> meta = buildTransferMeta(
                        action, plan, options, newOntIri, false, true, effectiveImports,
                        copyPrefixes, copyablePrefixes, lookupScope,
                        "Nothing was changed. Creating a new ontology cannot be staged as an"
                                + " axiom-only change set; re-run without 'preview' to create"
                                + " <" + newOntIri + "> and transfer the matched axioms.");
                meta.put("committable", false);
                return meta;
            }
            String targetLabel = existingTarget != null
                    ? OntologyRefactorService.ontologyLabel(existingTarget) : null;
            int copyablePrefixes = copyPrefixes
                    ? countCopyablePrefixes(manager, sources, existingTarget) : 0;
            boolean nonAxiom = hasNonAxiomChanges(plan.changes()) || copyablePrefixes > 0;
            String note = plan.changes().isEmpty() && copyablePrefixes == 0
                    ? "No axioms matched the selection criteria."
                    : nonAxiom
                            ? "Nothing was changed. This transfer includes non-axiom changes"
                                    + " (ontology annotations, imports, or prefixes), so it cannot"
                                    + " be staged as an axiom-only change set; re-run without"
                                    + " 'preview' to apply."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.";
            Map<String, Object> meta = buildTransferMeta(
                    action, plan, options, targetLabel, false, true, plan.importsAdded(),
                    copyPrefixes, copyablePrefixes, lookupScope, note);
            if (nonAxiom || plan.changes().isEmpty()) {
                meta.put("committable", false);
                return meta;
            }
            return session.stageAxiomChangePreview(plan.changes(), args, meta);
        }

        // Apply
        if (newOntIri != null) {
            IRI ontIri = requireAbsoluteIri(newOntIri, "new_ontology_iri");
            IRI verIri = newVerIri != null ? requireAbsoluteIri(newVerIri, "new_version_iri") : null;
            if (session.findSessionOntology(ontIri.toString()) != null
                    || (verIri != null && session.findSessionOntology(verIri.toString()) != null)) {
                throw failure("ontology_already_loaded",
                        "An ontology with IRI '" + newOntIri + "' is already loaded in this session.");
            }
            OWLOntologyID newId = verIri != null
                    ? new OWLOntologyID(Optional.of(ontIri), Optional.of(verIri))
                    : new OWLOntologyID(Optional.of(ontIri), Optional.<IRI>absent());
            OWLOntology created;
            try {
                created = manager.createOntology(newId);
            } catch (OWLOntologyCreationException e) {
                throw failure("transfer_axioms_failed",
                        "Could not create target ontology '" + newOntIri + "': " + e.getMessage());
            }
            Set<IRI> newIris = newTargetIris(newOntIri, newVerIri);
            List<OWLOntologyChange> bound = new ArrayList<>(plan.changes().size());
            int effectiveImports = 0;
            for (OWLOntologyChange c : plan.changes()) {
                if (c instanceof AddAxiom add) {
                    bound.add(new AddAxiom(created, add.getAxiom()));
                } else if (c instanceof RemoveAxiom rem) {
                    bound.add(rem);
                } else if (c instanceof AddOntologyAnnotation ann) {
                    bound.add(new AddOntologyAnnotation(created, ann.getAnnotation()));
                } else if (c instanceof AddImport imp) {
                    if (!newIris.contains(imp.getImportDeclaration().getIRI())) {
                        bound.add(new AddImport(created, imp.getImportDeclaration()));
                        effectiveImports++;
                    }
                }
            }
            session.registerCreatedOntology(created, !keepActive);
            if (!bound.isEmpty()) {
                session.applyAndRecordChanges("transfer_axioms (" + actionRaw + " -> " + newOntIri + ")", bound);
            }
            int prefixesCopied = copyPrefixes ? copyPrefixes(manager, sources, created) : 0;
            String targetLabel = OntologyRefactorService.ontologyLabel(created);
            return buildTransferMeta(action, plan, options, targetLabel, true, false,
                    effectiveImports, copyPrefixes, prefixesCopied, lookupScope,
                    "Created ontology <" + targetLabel + "> and transferred " + plan.axiomsAdded()
                            + " axiom(s).");
        }

        if (!plan.changes().isEmpty()) {
            session.applyAndRecordChanges("transfer_axioms (" + actionRaw + ")", plan.changes());
        }
        int prefixesCopied = (copyPrefixes && existingTarget != null)
                ? copyPrefixes(manager, sources, existingTarget) : 0;
        String targetLabel = existingTarget != null
                ? OntologyRefactorService.ontologyLabel(existingTarget) : null;
        String note = plan.changes().isEmpty() && prefixesCopied == 0
                ? "No axioms matched the selection criteria."
                : action == OntologyRefactorService.TransferAction.DELETE
                        ? "Deleted " + plan.axiomsRemoved() + " matched axiom(s) in one undoable transaction."
                        : "Transferred " + plan.axiomsAdded() + " axiom(s) ("
                                + action.name().toLowerCase(Locale.ROOT) + ") in one undoable transaction.";
        return buildTransferMeta(action, plan, options, targetLabel, false, false,
                plan.importsAdded(), copyPrefixes, prefixesCopied, lookupScope, note);
    }

    // ================================================================== rename_entities

    static Map<String, Object> renameEntities(
            HeadlessSessionWorkspace session, Map<String, Object> args) throws IOException {
        OWLOntologyManager manager = session.manager();
        OWLOntology active = session.activeOntology();
        String mode = normalizeRenameMode(args);
        String scope = normalizeScope(optText(args, "scope"));
        int mappingsLimit = effectiveMappingsLimit(args);
        boolean preview = bool(args, "preview", false);

        Set<OWLOntology> targets = resolveScope(session, scope);
        Set<OWLOntology> collisionScope = "loaded".equals(scope)
                ? session.loadedOntologies() : active.getImportsClosure();
        OntologyRefactorService.BatchRenameResult res = computeBatchRename(
                manager, active, targets, collisionScope, mode, args);

        List<Map<String, Object>> sample = new ArrayList<>();
        for (OntologyRefactorService.RenameMapping m : res.mappings()) {
            if (sample.size() >= mappingsLimit) {
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("old_iri", m.oldIri());
            row.put("new_iri", m.newIri());
            row.put("label", m.label());
            sample.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("mode", mode);
        out.put("scope", scope);
        out.put("renamed_entities", res.mappings().size());
        out.put("changes", res.changes().size());
        out.put("skipped", res.skippedCount());
        out.put("collisions", res.collisions());
        out.put("affected_ontologies", res.affectedOntologies());
        out.put("mappings_sample", sample);
        out.put("mappings_truncated", res.mappings().size() > sample.size());

        if (preview) {
            boolean hasNonAxiom = hasNonAxiomChanges(res.changes());
            if (res.changes().isEmpty()) {
                out.put("committable", false);
                out.put("note", "No matching entities required renaming.");
                return out;
            }
            if (hasNonAxiom) {
                out.put("committable", false);
                out.put("note", "Nothing was changed. An ontology annotation references a renamed"
                        + " entity, so this batch cannot be staged as an axiom-only change set;"
                        + " re-run without 'preview' to apply.");
                return out;
            }
            out.put("note", "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
            return session.stageAxiomChangePreview(res.changes(), args, out);
        }

        if (!res.changes().isEmpty()) {
            session.applyAndRecordChanges("rename_entities (" + mode + ", scope=" + scope + ")", res.changes());
        }
        out.put("note", res.changes().isEmpty()
                ? "No matching entities required renaming."
                : "Renamed " + res.mappings().size() + " entity/entities in one undoable transaction.");
        return out;
    }

    // ================================================================== helpers

    private static OntologyRefactorService.BatchRenameResult computeBatchRename(
            OWLOntologyManager manager,
            OWLOntology active,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            String mode,
            Map<String, Object> args) {
        if ("explicit".equals(mode)) {
            List<Map<String, Object>> renames = objList(args, "renames");
            if (renames.isEmpty()) {
                throw failure("invalid_request",
                        "mode='explicit' requires a non-empty 'renames' array of {entity, new_iri}.");
            }
            Set<OWLOntology> lookupScope = new LinkedHashSet<>(collisionScope);
            lookupScope.addAll(targets);
            Map<IRI, IRI> iriMap = new LinkedHashMap<>();
            List<OntologyRefactorService.RenameMapping> mappings = new ArrayList<>();
            List<String> collisions = new ArrayList<>();
            for (Map<String, Object> pair : renames) {
                String entityRef = optText(pair, "entity");
                String newIriRef = optText(pair, "new_iri");
                if (entityRef == null || newIriRef == null) {
                    throw failure("invalid_request",
                            "Each entry in 'renames' requires 'entity' and 'new_iri'.");
                }
                Set<OWLEntity> found = HeadlessEntitySupport.findEntities(active, lookupScope, entityRef);
                if (found.isEmpty()) {
                    throw failure("entity_not_found", "Entity not found: '" + entityRef + "'.");
                }
                OWLEntity entity = found.iterator().next();
                IRI newIri = resolveAbsoluteIri(active, newIriRef, "new_iri");
                IRI oldIri = entity.getIRI();
                if (oldIri.equals(newIri)) {
                    throw failure("invalid_request", "The entity already has IRI <" + newIri + ">.");
                }
                if (iriMap.put(oldIri, newIri) != null) {
                    throw failure("invalid_request",
                            "Duplicate source entity IRI in 'renames': <" + oldIri + ">.");
                }
                boolean collides = collisionScope.stream().anyMatch(o -> o.containsEntityInSignature(newIri));
                if (collides) {
                    collisions.add(newIri.toString());
                }
                mappings.add(new OntologyRefactorService.RenameMapping(
                        oldIri.toString(), newIri.toString(),
                        HeadlessEntitySupport.display(entity, lookupScope)));
            }
            Map<OWLEntity, IRI> entityMap = new LinkedHashMap<>();
            for (OWLOntology ont : targets) {
                for (OWLEntity e : ont.getSignature()) {
                    IRI replacement = iriMap.get(e.getIRI());
                    if (replacement != null) {
                        entityMap.put(e, replacement);
                    }
                }
            }
            OWLEntityRenamer renamer = new OWLEntityRenamer(manager, targets);
            List<OWLOntologyChange> changes = renamer.changeIRI(entityMap);
            return new OntologyRefactorService.BatchRenameResult(
                    changes, mappings, collisions,
                    OntologyRefactorService.affectedOntologyLabels(changes), 0);
        }

        Set<EntityType<?>> entityTypes = parseEntityTypes(stringList(args, "entity_types"), "entity_types");
        String nsFilter = optText(args, "namespace_filter");
        try {
            if ("search_replace".equals(mode)) {
                String find = optText(args, "find");
                if (find == null) {
                    throw failure("invalid_request", "mode='search_replace' requires 'find'.");
                }
                String replace = args.get("replace") == null ? "" : String.valueOf(args.get("replace"));
                boolean regex = bool(args, "regex", false);
                String matchTargetRaw = optText(args, "match_target");
                OntologyRefactorService.MatchTarget matchTarget = matchTargetRaw == null
                        ? OntologyRefactorService.MatchTarget.IRI
                        : switch (matchTargetRaw.trim().toLowerCase(Locale.ROOT)) {
                            case "iri" -> OntologyRefactorService.MatchTarget.IRI;
                            case "local_name" -> OntologyRefactorService.MatchTarget.LOCAL_NAME;
                            default -> throw failure("invalid_request",
                                    "Unknown match_target '" + matchTargetRaw + "'. Use iri or local_name.");
                        };
                return OntologyRefactorService.planSearchReplaceRename(
                        manager, targets, collisionScope,
                        find, replace, regex, matchTarget, entityTypes, nsFilter);
            }
            String idPrefix = optText(args, "id_prefix");
            if (idPrefix == null) {
                throw failure("invalid_request", "'id_prefix' is required for mode=iris_to_labels.");
            }
            String idPrefixToken = optText(args, "id_prefix_token");
            String genRaw = optText(args, "id_generator");
            OntologyRefactorService.IdGenerator gen = genRaw == null
                    ? OntologyRefactorService.IdGenerator.SEQUENTIAL
                    : switch (genRaw.trim().toLowerCase(Locale.ROOT)) {
                        case "sequential" -> OntologyRefactorService.IdGenerator.SEQUENTIAL;
                        case "uuid" -> OntologyRefactorService.IdGenerator.UUID;
                        default -> throw failure("invalid_request",
                                "Unknown id_generator '" + genRaw + "'. Use sequential or uuid.");
                    };
            long idStart = integer(args, "id_start", 1, 1, 1_000_000_000);
            int idDigits = integer(args, "id_digits", 7, 0, 32);
            String labelPropRef = optText(args, "label_property");
            OWLAnnotationProperty labelProp = labelPropRef == null
                    ? manager.getOWLDataFactory().getRDFSLabel()
                    : resolveAnnotationProperty(manager, active, collisionScope, labelPropRef);
            String lang = optText(args, "lang");
            String sepRaw = optText(args, "word_separator");
            OntologyRefactorService.WordSeparator sep = sepRaw == null
                    ? OntologyRefactorService.WordSeparator.SPACE
                    : switch (sepRaw.trim().toLowerCase(Locale.ROOT)) {
                        case "space" -> OntologyRefactorService.WordSeparator.SPACE;
                        case "raw" -> OntologyRefactorService.WordSeparator.RAW;
                        default -> throw failure("invalid_request",
                                "Unknown word_separator '" + sepRaw + "'. Use space or raw.");
                    };
            boolean addLabels = bool(args, "add_labels", true);
            boolean skipIfLabeled = bool(args, "skip_if_labeled", false);
            boolean includeOpaque = bool(args, "include_already_opaque", false);
            var cfg = new OntologyRefactorService.ConvertIrisConfig(
                    idPrefix, idPrefixToken, gen, idStart, idDigits, labelProp, lang,
                    sep, skipIfLabeled, includeOpaque, entityTypes, nsFilter, addLabels);
            return OntologyRefactorService.planConvertIrisToLabels(
                    manager, manager.getOWLDataFactory(), targets, collisionScope, cfg);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
    }

    private static OntologyRefactorService.TransferFilter parseTransferFilter(
            OWLOntology active, Set<OWLOntology> scope, Map<String, Object> args) {
        try {
            OntologyRefactorService.TransferFilter base = parseSingleFilterClause(
                    active, scope, args,
                    bool(args, "include_all", false), bool(args, "invert", false));
            List<Map<String, Object>> rawClauses = objList(args, "filters");
            if (rawClauses.isEmpty()) {
                Object rawFilters = args.get("filters");
                if (rawFilters instanceof List<?> list && list.isEmpty()) {
                    throw failure("invalid_request", "'filters' must contain at least one filter clause.");
                }
                return base;
            }
            List<OntologyRefactorService.TransferFilter> clauses = new ArrayList<>(rawClauses.size());
            for (Map<String, Object> clauseMap : rawClauses) {
                clauses.add(parseSingleFilterClause(active, scope, clauseMap, false, false));
            }
            return new OntologyRefactorService.TransferFilter(
                    base.axiomTypes(), base.excludeAxiomTypes(),
                    base.referencedEntities(), base.definedEntities(),
                    base.annotationProperties(), base.excludeAnnotationProperties(),
                    base.annotationLang(), base.classExpressionKind(),
                    base.subjectEntityTypes(), base.profileViolations(),
                    base.includeAll(), base.invert(), clauses);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
    }

    private static OntologyRefactorService.TransferFilter parseSingleFilterClause(
            OWLOntology active, Set<OWLOntology> scope, Map<String, Object> a,
            boolean includeAll, boolean invert) {
        Set<AxiomType<?>> types = OntologyRefactorService.resolveAxiomTypes(stringList(a, "axiom_types"));
        Set<AxiomType<?>> excludeTypes = OntologyRefactorService.resolveAxiomTypes(stringList(a, "exclude_axiom_types"));
        Set<IRI> referenced = resolveEntityIris(active, scope, stringList(a, "referenced_entities"));
        Set<IRI> defined = resolveEntityIris(active, scope, stringList(a, "defined_entities"));
        Set<IRI> annotationProps = resolveAnnotationPropertyIris(active, scope, stringList(a, "annotation_properties"));
        Set<IRI> excludeAnnotationProps = resolveAnnotationPropertyIris(active, scope, stringList(a, "exclude_annotation_properties"));
        String annotationLang = optText(a, "annotation_lang");
        if (annotationLang == null && a.get("annotation_lang") != null) {
            annotationLang = "none";
        }
        OntologyRefactorService.ClassExpressionKind classExprKind =
                OntologyRefactorService.ClassExpressionKind.parse(optText(a, "class_expression_kind"));
        Set<EntityType<?>> subjectEntityTypes = parseEntityTypes(
                stringList(a, "subject_entity_types"), "subject_entity_types");
        Profiles profile = OntologyRefactorService.resolveProfile(optText(a, "profile_violations"));
        return new OntologyRefactorService.TransferFilter(
                types, excludeTypes, referenced, defined,
                annotationProps, excludeAnnotationProps, annotationLang,
                classExprKind, subjectEntityTypes, profile, includeAll, invert);
    }

    private static OntologyRefactorService.TransferOptions parseTransferOptions(Map<String, Object> args) {
        return new OntologyRefactorService.TransferOptions(
                bool(args, "strip_axiom_annotations", false),
                bool(args, "include_declarations", false),
                bool(args, "copy_ontology_annotations", false),
                bool(args, "copy_imports", false),
                bool(args, "include_all_source_declarations", false));
    }

    private static boolean resolveCopyPrefixes(
            OntologyRefactorService.TransferAction action, Map<String, Object> args, boolean creatingNew) {
        Object raw = args.get("copy_prefixes");
        if (action == OntologyRefactorService.TransferAction.DELETE) {
            if (bool(args, "copy_prefixes", false)) {
                throw failure("invalid_request",
                        "'copy_prefixes' applies to copy or move actions, not delete.");
            }
            return false;
        }
        return raw == null ? creatingNew : bool(args, "copy_prefixes", creatingNew);
    }

    private static Map<String, Object> buildTransferMeta(
            OntologyRefactorService.TransferAction action,
            OntologyRefactorService.TransferResult res,
            OntologyRefactorService.TransferOptions options,
            String targetLabel,
            boolean createdNew,
            boolean preview,
            int effectiveImportsAdded,
            boolean copyPrefixes,
            int prefixesCopied,
            Set<OWLOntology> renderScope,
            String note) {
        List<Map<String, Object>> sample = new ArrayList<>();
        Set<OWLAxiom> sampled = new LinkedHashSet<>();
        for (OWLOntologyChange c : res.changes()) {
            if (sample.size() >= SAMPLE_LIMIT) break;
            if (c.isAxiomChange() && sampled.add(c.getAxiom())) {
                sample.add(HeadlessEntitySupport.axiomJson(c.getAxiom(), renderScope));
            }
        }
        int totalChanges = res.changes().size() - (res.importsAdded() - effectiveImportsAdded);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("action", action.name().toLowerCase(Locale.ROOT));
        out.put("source_ontologies", res.sourceOntologies());
        out.put("target_ontology", targetLabel);
        out.put("created_new_ontology", createdNew);
        out.put("matched_axioms", res.matchedAxioms());
        out.put("axioms_removed", res.axiomsRemoved());
        out.put("axioms_added", res.axiomsAdded());
        if (options.includeDeclarations()
                || options.includeAllSourceDeclarations()
                || res.declarationsAdded() > 0) {
            out.put("declarations_added", res.declarationsAdded());
        }
        if (options.stripAxiomAnnotations() || res.axiomAnnotationsStripped() > 0) {
            out.put("axiom_annotations_stripped", res.axiomAnnotationsStripped());
        }
        if (options.copyOntologyAnnotations() || res.annotationsAdded() > 0) {
            out.put("annotations_added", res.annotationsAdded());
        }
        if (options.copyImports() || effectiveImportsAdded > 0) {
            out.put("imports_added", effectiveImportsAdded);
        }
        if (copyPrefixes || prefixesCopied > 0) {
            out.put("prefixes_copied", prefixesCopied);
        }
        out.put("changes", totalChanges);
        out.put("axioms_sample", sample);
        out.put("note", note);
        return out;
    }

    private static void validateTransferTargets(
            OntologyRefactorService.TransferAction action,
            String targetRef,
            String newOntIri,
            String newVerIri) {
        if (action == OntologyRefactorService.TransferAction.DELETE) {
            if (targetRef != null || newOntIri != null || newVerIri != null) {
                throw failure("invalid_request",
                        "action=delete does not accept target_ontology, new_ontology_iri, or new_version_iri.");
            }
            return;
        }
        if ((targetRef == null) == (newOntIri == null)) {
            throw failure("invalid_request",
                    "Specify exactly one of 'target_ontology' or 'new_ontology_iri' for action="
                            + action.name().toLowerCase(Locale.ROOT) + ".");
        }
        if (newVerIri != null && newOntIri == null) {
            throw failure("invalid_request", "'new_version_iri' requires 'new_ontology_iri'.");
        }
    }

    private static List<OWLOntology> resolveSourceOntologies(
            HeadlessSessionWorkspace session, List<String> refs) throws IOException {
        if (refs.isEmpty()) {
            return List.of(session.activeOntology());
        }
        List<OWLOntology> result = new ArrayList<>();
        Set<OWLOntology> seen = new LinkedHashSet<>();
        for (String ref : refs) {
            OWLOntology ont = session.findSessionOntology(ref);
            if (ont == null) {
                throw failure("ontology_not_found",
                        "No loaded ontology matches '" + ref + "'.");
            }
            if (seen.add(ont)) {
                result.add(ont);
            }
        }
        return result;
    }

    private static OWLOntology resolveTargetOntology(
            HeadlessSessionWorkspace session, String ref) throws IOException {
        if (ref == null || ref.isBlank()) {
            throw failure("invalid_request", "'target_ontology' is required.");
        }
        OWLOntology ont = session.findSessionOntology(ref);
        if (ont == null) {
            throw failure("ontology_not_found",
                    "No loaded ontology matches target_ontology='" + ref + "'.");
        }
        return ont;
    }

    private static Set<OWLOntology> collectLookupScope(
            OWLOntology active, List<OWLOntology> sources, OWLOntology target) {
        Set<OWLOntology> scope = new LinkedHashSet<>(active.getImportsClosure());
        for (OWLOntology src : sources) {
            scope.addAll(src.getImportsClosure());
        }
        if (target != null) {
            scope.addAll(target.getImportsClosure());
        }
        return scope;
    }

    private static Set<IRI> resolveEntityIris(
            OWLOntology active, Set<OWLOntology> scope, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            Set<OWLEntity> found = HeadlessEntitySupport.findEntities(active, scope, ref);
            if (!found.isEmpty()) {
                for (OWLEntity e : found) {
                    iris.add(e.getIRI());
                }
            } else {
                IRI expanded = HeadlessEntitySupport.expandIriOrCurie(ref, prefixes);
                if (expanded == null) {
                    throw failure("entity_not_found", "Entity not found: '" + ref + "'.");
                }
                iris.add(expanded);
            }
        }
        return Collections.unmodifiableSet(iris);
    }

    private static Set<IRI> resolveAnnotationPropertyIris(
            OWLOntology active, Set<OWLOntology> scope, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            Set<OWLEntity> found = HeadlessEntitySupport.findEntities(active, scope, ref);
            boolean matchedAnnProp = false;
            for (OWLEntity e : found) {
                if (e.isOWLAnnotationProperty()) {
                    iris.add(e.getIRI());
                    matchedAnnProp = true;
                }
            }
            if (!matchedAnnProp) {
                IRI expanded = HeadlessEntitySupport.expandIriOrCurie(ref, prefixes);
                if (expanded != null && isAbsoluteUri(expanded.toString())) {
                    iris.add(expanded);
                } else if (!found.isEmpty()) {
                    iris.add(found.iterator().next().getIRI());
                } else {
                    throw failure("entity_not_found", "Annotation property not found: '" + ref + "'.");
                }
            }
        }
        return Collections.unmodifiableSet(iris);
    }

    private static OWLAnnotationProperty resolveAnnotationProperty(
            OWLOntologyManager manager, OWLOntology active, Set<OWLOntology> scope, String ref) {
        Set<IRI> resolved = resolveAnnotationPropertyIris(active, scope, List.of(ref));
        return manager.getOWLDataFactory().getOWLAnnotationProperty(resolved.iterator().next());
    }

    private static Set<EntityType<?>> parseEntityTypes(List<String> raw, String fieldName) {
        if (raw.isEmpty()) {
            return Set.of();
        }
        Set<EntityType<?>> types = new LinkedHashSet<>();
        for (String item : raw) {
            StructuredEntityType parsed = StructuredEntityType.parseStrict(item);
            if (parsed == null) {
                throw failure("invalid_request", "Unknown " + fieldName + " entry '" + item + "'.");
            }
            types.add(parsed.owlEntityType());
        }
        return Collections.unmodifiableSet(types);
    }

    private static String normalizeRenameMode(Map<String, Object> args) {
        String raw = optText(args, "mode");
        if (raw == null) {
            return args.containsKey("renames") && args.get("renames") != null
                    ? "explicit" : "search_replace";
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "explicit" -> "explicit";
            case "search_replace" -> "search_replace";
            case "iris_to_labels" -> "iris_to_labels";
            default -> throw failure("invalid_request",
                    "Unknown mode '" + raw + "'. Use explicit, search_replace, or iris_to_labels.");
        };
    }

    private static String normalizeScope(String raw) {
        if (raw == null || raw.isBlank()) {
            return "active";
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "active" -> "active";
            case "imports_closure" -> "imports_closure";
            case "loaded" -> "loaded";
            default -> throw failure("invalid_request",
                    "Unknown scope '" + raw + "'. Use active, imports_closure, or loaded.");
        };
    }

    private static Set<OWLOntology> resolveScope(
            HeadlessSessionWorkspace session, String scope) throws IOException {
        return switch (scope) {
            case "active" -> Collections.singleton(session.activeOntology());
            case "imports_closure" -> session.activeOntology().getImportsClosure();
            case "loaded" -> session.loadedOntologies();
            default -> throw failure("invalid_request", "Unknown scope '" + scope + "'.");
        };
    }

    private static int effectiveMappingsLimit(Map<String, Object> args) {
        if (bool(args, "include_all_mappings", false)) {
            return OntologyRefactorToolApi.MAX_MAPPINGS_LIMIT;
        }
        if (args.get("mappings_limit") == null) {
            return SAMPLE_LIMIT;
        }
        return integer(args, "mappings_limit", SAMPLE_LIMIT, 0, OntologyRefactorToolApi.MAX_MAPPINGS_LIMIT);
    }

    private static boolean hasNonAxiomChanges(List<OWLOntologyChange> changes) {
        for (OWLOntologyChange c : changes) {
            if (!c.isAxiomChange()) {
                return true;
            }
        }
        return false;
    }

    private static Set<IRI> newTargetIris(String newOntIri, String newVerIri) {
        Set<IRI> iris = new LinkedHashSet<>();
        if (newOntIri != null && !newOntIri.isBlank()) {
            iris.add(IRI.create(newOntIri));
        }
        if (newVerIri != null && !newVerIri.isBlank()) {
            iris.add(IRI.create(newVerIri));
        }
        return iris;
    }

    private static int countNonSelfImports(List<OWLOntologyChange> changes, Set<IRI> newTargetIris) {
        int count = 0;
        for (OWLOntologyChange c : changes) {
            if (c instanceof AddImport imp && !newTargetIris.contains(imp.getImportDeclaration().getIRI())) {
                count++;
            }
        }
        return count;
    }

    private static int countCopyablePrefixes(
            OWLOntologyManager manager, List<OWLOntology> sources, OWLOntology targetOrNull) {
        Set<String> existing = new LinkedHashSet<>();
        if (targetOrNull != null) {
            OWLDocumentFormat targetFmt = manager.getOntologyFormat(targetOrNull);
            if (targetFmt == null) {
                existing.addAll(new RDFXMLDocumentFormat().getPrefixName2PrefixMap().keySet());
            } else if (targetFmt instanceof PrefixDocumentFormat targetPfx) {
                existing.addAll(targetPfx.getPrefixName2PrefixMap().keySet());
            } else {
                return 0;
            }
        } else {
            existing.addAll(new RDFXMLDocumentFormat().getPrefixName2PrefixMap().keySet());
        }
        Set<String> toAdd = new LinkedHashSet<>();
        for (OWLOntology src : sources) {
            if (targetOrNull != null && src.equals(targetOrNull)) {
                continue;
            }
            OWLDocumentFormat srcFmt = manager.getOntologyFormat(src);
            if (srcFmt instanceof PrefixDocumentFormat srcPfx) {
                for (Map.Entry<String, String> entry : srcPfx.getPrefixName2PrefixMap().entrySet()) {
                    if (entry.getValue() != null && !existing.contains(entry.getKey())) {
                        toAdd.add(entry.getKey());
                    }
                }
            }
        }
        return toAdd.size();
    }

    private static int copyPrefixes(
            OWLOntologyManager manager, List<OWLOntology> sources, OWLOntology target) {
        OWLDocumentFormat targetFmt = manager.getOntologyFormat(target);
        if (targetFmt == null) {
            targetFmt = new RDFXMLDocumentFormat();
            manager.setOntologyFormat(target, targetFmt);
        }
        if (!(targetFmt instanceof PrefixDocumentFormat targetPfx)) {
            return 0;
        }
        int copied = 0;
        for (OWLOntology src : sources) {
            if (src.equals(target)) {
                continue;
            }
            OWLDocumentFormat srcFmt = manager.getOntologyFormat(src);
            if (srcFmt instanceof PrefixDocumentFormat srcPfx) {
                for (Map.Entry<String, String> entry : srcPfx.getPrefixName2PrefixMap().entrySet()) {
                    String name = entry.getKey();
                    String ns = entry.getValue();
                    if (ns != null && !targetPfx.containsPrefixMapping(name)) {
                        targetPfx.setPrefix(name, ns);
                        copied++;
                    }
                }
            }
        }
        return copied;
    }

    private static IRI requireAbsoluteIri(String raw, String field) {
        if (!isAbsoluteUri(raw)) {
            throw failure("invalid_request", "'" + field + "' must be an absolute IRI: '" + raw + "'.");
        }
        return IRI.create(raw.trim());
    }

    private static IRI resolveAbsoluteIri(OWLOntology active, String raw, String field) {
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        IRI expanded = HeadlessEntitySupport.expandIriOrCurie(raw, prefixes);
        if (expanded == null || !isAbsoluteUri(expanded.toString())) {
            throw failure("invalid_request", "'" + field + "' must be an absolute IRI or known CURIE: '" + raw + "'.");
        }
        return expanded;
    }

    private static boolean isAbsoluteUri(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        try {
            return URI.create(raw.trim()).isAbsolute();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objList(Map<String, Object> args, String key) {
        Object raw = args == null ? null : args.get(key);
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    private static HeadlessExecutionException failure(String code, String message) {
        return new HeadlessExecutionException(
                code, message, Map.of("effects_prevented", true), false, null);
    }
}
