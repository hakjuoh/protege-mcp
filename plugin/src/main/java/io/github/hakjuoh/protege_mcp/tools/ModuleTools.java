package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLOntologyStorageException;

import com.google.common.base.Optional;

import io.github.hakjuoh.protege_mcp.contracts.api.ModuleToolApi;
import io.github.hakjuoh.protege_mcp.core.owl.LocalityModuleExtractor;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import uk.ac.manchester.cs.owlapi.modularity.ModuleType;
import uk.ac.manchester.cs.owlapi.modularity.SyntacticLocalityModuleExtractor;

/**
 * Signature-based module extraction: {@code extract_module} pulls a self-contained subset of the
 * ontology that entails everything the seed terms entail, using the OWL API's syntactic locality
 * module extractor ({@link SyntacticLocalityModuleExtractor}). This is the interactive analogue of
 * {@code robot extract} — the workhorse for building an import seed, an application ontology, or a
 * shareable slice, run live over the current imports closure instead of a CLI pipeline.
 *
 * <p>The heavy part — the STAR extractor's fixpoint iteration — runs <em>off the EDT</em>, mirroring
 * {@link GovernanceTools}: phase&nbsp;1 (bounded, on the model thread) resolves the seed signature,
 * collects source prefix bindings, and copies the source closure into a private, Protégé-free
 * ontology; phase&nbsp;2 (off the EDT) extracts the module; phase&nbsp;3 delivers it — either as a
 * new workspace ontology (on the EDT) or saved to a file (off the EDT, via a private manager).
 * {@code timeout_ms} bounds the caller's wait for the on-EDT phases; it cannot interrupt the
 * extraction itself.
 */
public final class ModuleTools implements ModuleToolApi {

    private final ToolContext ctx;

    ModuleTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ModuleTools(ctx));
    }

    @Override
    public ExtractModuleOutput extractModule(ExtractModuleInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        return Tools.unwrap(extractModuleResult(ctx, ex, a), ExtractModuleOutput.class);
    }

    private static CallToolResult extractModuleResult(
            ToolContext ctx, McpSyncServerExchange ex, Map<String, Object> a) {
        List<String> seeds = Tools.stringList(a, "signature");
        if (seeds.isEmpty()) {
            return Tools.error("Provide at least one seed entity in 'signature' (a name or "
                    + "full IRI of a class, property or individual to build the module around).");
        }
        ModuleType moduleType = moduleType(Tools.optString(a, "module_type"));
        boolean fromClosure = fromClosure(Tools.optString(a, "source"));
        boolean copyPrefixes = Tools.optBool(a, "copy_prefixes", true);
        String iriStr = Tools.optString(a, "iri");
        String path = Tools.optString(a, "path");
        if (path != null) {
            path = DirectAccessPolicy.resolve(ctx, ex).writePath(path).toString();
            // Fail fast on an unrecognized extension — BEFORE the confirmation dialog,
            // the closure snapshot and the (potentially minutes-long) extraction, not
            // after them in saveModuleToFile.
            WriteTools.formatForPath(path, null);
        }
        int timeout = Tools.optPositiveInt(a, "timeout_ms", 60_000);
        boolean loadIntoWorkspace = path == null;

        CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, loadIntoWorkspace
                ? "extract_module into a new workspace ontology"
                : "extract_module export to " + path);
        if (denied != null) {
            return denied;
        }

        // Phase 1 (model thread, bounded): resolve seeds + snapshot source axioms & prefixes.
        final int boundMs = timeout;
        Prep prep = ctx.access().compute(mm -> prepare(mm, seeds, fromClosure, copyPrefixes), boundMs);
        if (prep.signature.isEmpty()) {
            return Tools.error("None of the seed(s) " + seeds + " resolved to an entity in "
                    + "the " + (fromClosure ? "imports closure" : "active ontology")
                    + ". Pass entity display names or full IRIs that exist there.");
        }

        // Phase 2 (off the EDT): the locality extraction (STAR's fixpoint is the heavy part).
        Set<OWLAxiom> moduleAxioms = extract(prep.source, prep.signature, moduleType);
        IRI moduleIri = iriStr == null ? null : IRI.create(iriStr);

        if (!loadIntoWorkspace) {
            return saveModuleToFile(moduleAxioms, moduleIri, path, seeds, prep, moduleType,
                    fromClosure, copyPrefixes);
        }
        return ctx.access().compute(mm -> loadModule(mm, moduleAxioms, moduleIri, seeds, prep,
                moduleType, fromClosure, copyPrefixes), boundMs);
    }

    // ================================================================== phase 1 (model thread)

    /** The private source ontology, resolved seeds, unresolved seeds, and captured source prefixes. */
    private static final class Prep {
        final OWLOntology source;
        final Set<OWLEntity> signature;
        final List<String> unresolved;
        final Map<String, String> sourcePrefixes;

        Prep(OWLOntology source, Set<OWLEntity> signature, List<String> unresolved,
                Map<String, String> sourcePrefixes) {
            this.source = source;
            this.signature = signature;
            this.unresolved = unresolved;
            this.sourcePrefixes = sourcePrefixes;
        }
    }

    private static Prep prepare(
            OWLModelManager mm, List<String> seeds, boolean fromClosure, boolean copyPrefixes) {
        OWLOntology active = mm.getActiveOntology();
        Set<OWLOntology> scope = fromClosure
                ? active.getImportsClosure()
                : Collections.singleton(active);
        OWLOntology source;
        try {
            source = LocalityModuleExtractor.snapshotSource(scope);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException("Could not prepare a module-extraction workspace: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        Map<String, String> sourcePrefixes = copyPrefixes
                ? LocalityModuleExtractor.collectSourcePrefixes(mm.getOWLOntologyManager(), active, scope)
                : Map.of();
        Set<OWLEntity> signature = new LinkedHashSet<>();
        List<String> unresolved = new ArrayList<>();
        for (String ref : seeds) {
            Set<OWLEntity> es = Tools.findEntities(mm, ref);
            if (es.isEmpty()) {
                unresolved.add(ref);
            } else {
                signature.addAll(es);
            }
        }
        return new Prep(source, signature, unresolved, sourcePrefixes);
    }

    // ================================================================== phase 2 (off the EDT)

    /**
     * Run the syntactic-locality extractor over {@code source} for {@code signature}. Pure OWL API — no
     * Protégé types — so it runs safely off the model thread and is unit-tested directly.
     */
    static Set<OWLAxiom> extract(OWLOntology source, Set<OWLEntity> signature, ModuleType moduleType) {
        return LocalityModuleExtractor.extract(source, signature, moduleType);
    }

    // ================================================================== phase 3 (deliver)

    /** Save the extracted module to {@code path} via a private manager (Protégé-free, off the EDT). */
    private static CallToolResult saveModuleToFile(Set<OWLAxiom> moduleAxioms, IRI moduleIri, String path,
            List<String> seeds, Prep prep, ModuleType moduleType, boolean fromClosure,
            boolean copyPrefixes) {
        OWLOntologyManager modMgr = OwlManagers.create();
        OWLOntology module;
        try {
            module = moduleIri != null
                    ? modMgr.createOntology(moduleAxioms, moduleIri)
                    : modMgr.createOntology(moduleAxioms);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException("Could not assemble the module ontology: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        File file = new File(path).getAbsoluteFile();
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return Tools.error("Cannot create directory: " + dir);
        }
        OWLDocumentFormat format = WriteTools.formatForPath(path, null);
        int prefixesCopied = copyPrefixes
                ? LocalityModuleExtractor.copyPrefixesToFormat(prep.sourcePrefixes, format)
                : 0;
        try {
            modMgr.saveOntology(module, format, IRI.create(file));
        } catch (OWLOntologyStorageException e) {
            throw new ToolArgException("Could not save the module: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        Tools.Json out = result(moduleAxioms, moduleIri, seeds, prep, moduleType, fromClosure)
                .put("saved", true)
                .put("path", file.toString())
                .put("format", format.getClass().getSimpleName());
        if (copyPrefixes || prefixesCopied > 0) {
            out.put("prefixes_copied", prefixesCopied);
        }
        return out.result();
    }

    /** Create the module as a new ontology in Protégé's workspace (on the EDT). */
    private static CallToolResult loadModule(OWLModelManager mm, Set<OWLAxiom> moduleAxioms, IRI moduleIri,
            List<String> seeds, Prep prep, ModuleType moduleType, boolean fromClosure,
            boolean copyPrefixes) {
        OWLOntologyID id = moduleIri != null
                ? new OWLOntologyID(Optional.of(moduleIri), Optional.<IRI>absent())
                : new OWLOntologyID();
        OWLOntology module;
        try {
            module = mm.createNewOntology(id, null);
        } catch (OWLOntologyCreationException e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (moduleIri != null) {
                throw new ToolArgException("Could not create the module ontology '" + moduleIri
                        + "' (an ontology with that IRI may already be loaded — pass a different 'iri', "
                        + "or omit it for an anonymous module): " + msg);
            }
            throw new ToolArgException("Could not create the module ontology: " + msg);
        }
        OWLOntologyManager om = mm.getOWLOntologyManager();
        om.addAxioms(module, moduleAxioms);
        int prefixesCopied = copyPrefixes
                ? LocalityModuleExtractor.applyPrefixesToOntology(om, module, prep.sourcePrefixes)
                : 0;
        Tools.Json out = result(moduleAxioms, moduleIri, seeds, prep, moduleType, fromClosure)
                .put("loaded", "workspace")
                .put("note", "The module was loaded as a new, now-active ontology in the workspace. "
                        + "Save it with save_ontology (pass 'path'), or export directly next time with "
                        + "extract_module's 'path'.");
        if (copyPrefixes || prefixesCopied > 0) {
            out.put("prefixes_copied", prefixesCopied);
        }
        return out.result();
    }

    /** The shared result skeleton: module coordinates, seed resolution, and axiom/entity counts. */
    private static Tools.Json result(Set<OWLAxiom> moduleAxioms, IRI moduleIri, List<String> seeds,
            Prep prep, ModuleType moduleType, boolean fromClosure) {
        Set<OWLEntity> signature = new LinkedHashSet<>();
        for (OWLAxiom ax : moduleAxioms) {
            signature.addAll(ax.getSignature());
        }
        Map<String, Object> module = new LinkedHashMap<>();
        module.put("iri", moduleIri == null ? null : moduleIri.toString());
        module.put("anonymous", moduleIri == null);

        Map<String, Object> seedReport = new LinkedHashMap<>();
        seedReport.put("requested", seeds.size());
        seedReport.put("resolved", prep.signature.size());
        seedReport.put("unresolved", prep.unresolved);

        return Tools.json()
                .put("module", module)
                .put("module_type", moduleType.name())
                .put("source", fromClosure ? "imports_closure" : "active")
                .put("seeds", seedReport)
                .put("axioms", moduleAxioms.size())
                .put("entities", signature.size());
    }

    // ================================================================== argument parsing

    static ModuleType moduleType(String raw) {
        try {
            return LocalityModuleExtractor.parseModuleType(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static boolean fromClosure(String raw) {
        try {
            return LocalityModuleExtractor.parseFromClosure(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }
}
