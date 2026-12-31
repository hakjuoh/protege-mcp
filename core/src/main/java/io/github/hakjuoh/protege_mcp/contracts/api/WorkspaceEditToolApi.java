package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaCustomizer;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for undo/redo history and saving ontologies
 * ({@code undo_change}, {@code redo_change}, {@code save_ontology}).
 */
public interface WorkspaceEditToolApi {

    @McpTool(
            tool = BuiltInTool.UNDO_CHANGE,
            title = "Undo Change",
            description = "Undo the last committed atomic change transaction on the Undo stack, "
                    + "or pass peek=true to inspect the next undo without mutating.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    UndoChangeOutput undoChange(UndoChangeInput input);

    @McpTool(
            tool = BuiltInTool.REDO_CHANGE,
            title = "Redo Change",
            description = "Redo the last undone atomic change transaction on the Redo stack.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    RedoChangeOutput redoChange(RedoChangeInput input);

    @McpTool(
            tool = BuiltInTool.SAVE_ONTOLOGY,
            title = "Save Ontology",
            description = "Save the active ontology (or a specific loaded ontology via "
                    + "ontology_iri, or all dirty ontologies via all=true) to a file path with "
                    + "optional format conversion, lossy-format checks, verified round-trip "
                    + "serialization, .bak backup, and atomic replacement.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    SaveOntologyOutput saveOntology(SaveOntologyInput input);

    // ---- Inputs ----

    record UndoChangeInput(
            @Param(description = "Inspect the next-undo transaction without undoing it (default false).")
            Boolean peek) {
    }

    record RedoChangeInput() {
    }

    record SaveOntologyInput(
            @JsonProperty("ontology_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional loaded ontology IRI or version IRI to save without switching the active ontology (cannot be combined with all=true).")
            String ontologyIri,

            @Param(description = "Optional project-confined file path to save to (save-as).")
            String path,

            @Param(enumValues = {"rdf_xml", "turtle", "owl_xml", "manchester", "functional", "obo",
                            "json_ld", "n_triples", "latex", "dl_syntax", "krss2"},
                    description = "Optional explicit serialization format (latex, dl_syntax, and krss2 are write-only export formats that do not rebind the active document or support verify_round_trip).")
            String format,

            @Param(description = "Save every dirty ontology to its existing document (default false).")
            Boolean all,

            @JsonProperty("verify_round_trip")
            @Param(description = "Reload and verify normalized identity before replacing the target (default false).")
            Boolean verifyRoundTrip,

            @Param(description = "Require atomic target replacement; implies verify_round_trip.")
            Boolean atomic,

            @Param(description = "Copy an existing target to <path>.bak before replacement; implies verify_round_trip.")
            Boolean backup,

            @JsonProperty("on_lossy")
            @Param(enumValues = {"warn", "fail"},
                    description = "How to handle lossy serialization formats: warn (default) or fail.")
            String onLossy,

            @JsonProperty("policy_bootstrap")
            @Param(description = "Live Prot\u00e9g\u00e9 invalid-policy bootstrap option (requires explicit path).")
            Boolean policyBootstrap) {
    }

    // ---- Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UndoChangeOutput(
            @Param(description = "True when peek=true was requested without mutating state.")
            Boolean peek,

            @Param(description = "True when an undo transaction was reverted.")
            Boolean undone,

            @Param(description = "Confirmation message.")
            String message,

            @JsonProperty("axioms_before")
            @Param(description = "Total axiom count before undo.")
            Long axiomsBefore,

            @JsonProperty("axioms_after")
            @Param(description = "Total axiom count after undo.")
            Long axiomsAfter,

            @JsonProperty("net_axiom_change")
            @Param(description = "Net axiom count delta (after - before).")
            Long netAxiomChange,

            @JsonProperty("undo_depth")
            @Param(required = true, description = "Remaining undo stack depth.")
            int undoDepth,

            @JsonProperty("can_undo")
            @Param(required = true, description = "True when another undo transaction is available.")
            boolean canUndo,

            @JsonProperty("can_redo")
            @Param(required = true, description = "True when a redo transaction is available.")
            boolean canRedo,

            @Param(description = "Whether the active ontology is marked dirty after undo.")
            Boolean dirty,

            @JsonProperty("dirty_note")
            @Param(description = "Explanatory note about Prot\u00e9g\u00e9's dirty flag semantics after undo.")
            String dirtyNote,

            @Param(description = "Explanatory note when peeking the undo stack.")
            String note,

            @JsonProperty("new_revision")
            @Param(description = "Updated workspace revision after undo (headless).")
            ChangeSetOutputRecords.BaseRevisionOutput newRevision,

            @JsonProperty("next_undo")
            @Param(jsonDepth = 4, description = "Preview of the top undo stack entry when peek=true.")
            Map<String, Object> nextUndo) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RedoChangeOutput(
            @Param(required = true, description = "True when a redo transaction was re-applied.")
            boolean redone,

            @Param(required = true, description = "Confirmation message.")
            String message,

            @JsonProperty("axioms_before")
            @Param(required = true, description = "Total axiom count before redo.")
            long axiomsBefore,

            @JsonProperty("axioms_after")
            @Param(required = true, description = "Total axiom count after redo.")
            long axiomsAfter,

            @JsonProperty("net_axiom_change")
            @Param(required = true, description = "Net axiom count delta (after - before).")
            long netAxiomChange,

            @JsonProperty("undo_depth")
            @Param(required = true, description = "Undo stack depth after redo.")
            int undoDepth,

            @JsonProperty("can_undo")
            @Param(required = true, description = "True when undo is available after redo.")
            boolean canUndo,

            @JsonProperty("can_redo")
            @Param(required = true, description = "True when another redo transaction is available.")
            boolean canRedo,

            @Param(description = "Whether the active ontology is marked dirty after redo.")
            Boolean dirty,

            @JsonProperty("new_revision")
            @Param(description = "Updated workspace revision after redo.")
            ChangeSetOutputRecords.BaseRevisionOutput newRevision) {
    }

    /** Customizer for {@code saved} which is boolean for single-ontology saves or a list of saved rows for live all=true. */
    final class SavedFieldCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> rowSchema = new LinkedHashMap<>();
            rowSchema.put("type", "object");
            rowSchema.put("additionalProperties", Map.of("type", "string"));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("anyOf", List.of(
                    Map.of("type", "boolean"),
                    Map.of("type", "array", "items", rowSchema)));
            return ImmutableJson.map(out);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SaveOntologyOutput(
            @Param(required = true, description = "Boolean save outcome for single-file save, or list of saved ontology rows for live all=true.")
            @SchemaCustomizer.Use(SavedFieldCustomizer.class)
            Object saved,

            @Param(description = "True when all=true saved every dirty ontology.")
            Boolean all,

            @JsonProperty("saved_count")
            @Param(description = "Count of saved ontologies.")
            Integer savedCount,

            @JsonProperty("saved_ontologies")
            @Param(description = "Details of each saved ontology when all=true.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> savedOntologies,

            @Param(description = "Skipped ontologies that lacked a file path or failed to save.")
            @Items(anyOf = {String.class, Map.class}, jsonDepth = 2)
            List<Object> skipped,

            @Param(description = "Target ontology IRI or label when ontology_iri was specified.")
            String ontology,

            @Param(description = "Target file path written.")
            String path,

            @Param(description = "OWL serialization format name used.")
            String format,

            @Param(description = "Written file size in bytes.")
            Long bytes,

            @Param(description = "SHA-256 hex digest of the written file.")
            String sha256,

            @Param(description = "True when verified round-trip save succeeded (live).")
            Boolean verified,

            @JsonProperty("verified_round_trip")
            @Param(description = "True when verified round-trip save succeeded (headless).")
            Boolean verifiedRoundTrip,

            @JsonProperty("round_trip_class")
            @Param(description = "Round-trip identity classification.")
            String roundTripClass,

            @JsonProperty("round_trip")
            @Param(jsonDepth = 3, description = "Detailed round-trip verification report.")
            Map<String, Object> roundTrip,

            @Param(description = "True when target replacement was atomic.")
            Boolean atomic,

            @JsonProperty("backup_path")
            @Param(description = "Path to .bak backup created before replacing an existing file.")
            String backupPath,

            @JsonProperty("lossy_format_warning")
            @Param(jsonDepth = 3, description = "Lossy serialization warning metadata.")
            Map<String, Object> lossyFormatWarning,

            @JsonProperty("obo_compatibility")
            @Param(jsonDepth = 4, description = "OBO format compatibility audit report.")
            Map<String, Object> oboCompatibility,

            @JsonProperty("policy_bootstrap")
            @Param(jsonDepth = 3, description = "Policy bootstrap metadata when policy_bootstrap=true.")
            Map<String, Object> policyBootstrap,

            @JsonProperty("error_code")
            @Param(description = "Refusal code when saved=false (e.g. lossy_format_refused, revision_conflict).")
            String errorCode,

            @JsonProperty("base_revision")
            @Param(description = "Captured revision before save when revision_conflict occurred.")
            ChangeSetOutputRecords.BaseRevisionOutput baseRevision,

            @JsonProperty("current_revision")
            @Param(description = "Live revision when revision_conflict occurred.")
            ChangeSetOutputRecords.BaseRevisionOutput currentRevision,

            @Param(description = "Updated workspace revision after verified save (live).")
            ChangeSetOutputRecords.BaseRevisionOutput revision,

            @Param(description = "Whether the ontology remains dirty after save.")
            Boolean dirty,

            @JsonProperty("new_revision")
            @Param(description = "Updated workspace revision after save (headless).")
            ChangeSetOutputRecords.BaseRevisionOutput newRevision,

            @Param(description = "Summary message when all=true.")
            String message) {
    }
}
