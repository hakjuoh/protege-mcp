package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.AxiomSummaryOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.BaseRevisionOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeOperationOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeSummaryOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.PreflightOutput;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for bulk entity renaming and cross-ontology axiom
 * transfer ({@code rename_entities}, {@code transfer_axioms}).
 */
public interface OntologyRefactorToolApi {

    int MAX_MAPPINGS_LIMIT = 5_000;

    @McpTool(
            tool = BuiltInTool.RENAME_ENTITIES,
            title = "Rename Entities",
            description = "Rename one or more entities across the active ontology, its imports "
                    + "closure, or all loaded ontologies. Supports mode='explicit' (renames: "
                    + "[{entity, new_iri}]), mode='search_replace' (substring or regex IRI "
                    + "rewriting), and mode='iris_to_labels' (converting meaningful IRI local "
                    + "names into label annotations and minting sequential or UUID opaque IRIs, "
                    + "or minting opaque IRIs without injecting labels via add_labels=false). "
                    + "Pass include_all_mappings=true or mappings_limit to return the full "
                    + "old_iri -> new_iri map; pass preview=true to inspect mappings, collisions, "
                    + "and a committable ChangeSet without mutating.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    RenameEntitiesOutput renameEntities(RenameEntitiesInput input);

    @McpTool(
            tool = BuiltInTool.TRANSFER_AXIOMS,
            title = "Transfer Axioms",
            description = "Copy, move, or delete axioms selected by axiom type/exclusion, "
                    + "annotation properties/language, class-expression structure (named vs "
                    + "anonymous/restriction/GCI), subject entity types, referenced or defined "
                    + "entities, OWL 2 profile violations, or OR-combined union filter clauses "
                    + "(filters[]) between loaded workspace ontologies (or into a newly created "
                    + "ontology). Supports filter inversion, stripping axiom-level annotations, "
                    + "auto-including referenced or all source entity declarations, and copying "
                    + "prefixes, ontology header annotations, and imports. Pass preview=true for "
                    + "a read-only dry-run (and committable ChangeSet when targeting existing "
                    + "ontologies with axiom-only changes).",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    TransferAxiomsOutput transferAxioms(TransferAxiomsInput input);

    // ---- Inputs ----

    record RenamePairInput(
            @Param(required = true, minLength = 1, maxLength = 2048,
                    description = "Existing entity IRI or display name to rename.")
            String entity,
            @JsonProperty("new_iri")
            @Param(required = true, minLength = 1, maxLength = 2048,
                    description = "New absolute IRI for the entity.")
            String newIri) {
    }

    record RenameEntitiesInput(
            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"explicit", "search_replace", "iris_to_labels"},
                    description = "Rename mode: explicit (exact {entity, new_iri} pairs; auto-selected when 'renames' is supplied), "
                            + "search_replace (regex/substring IRI rewrite, default when 'find' is supplied), "
                            + "or iris_to_labels (move local names to label annotations and mint opaque IDs).")
            String mode,
            @Param(maxItems = 500,
                    description = "explicit: one or more {entity, new_iri} pairs to rename (replaces single-entity rename).")
            List<RenamePairInput> renames,
            @Param(minLength = 1, maxLength = 64, enumValues = {"active", "imports_closure", "loaded"},
                    description = "Which ontologies to rewrite: active (default), imports_closure, or loaded.")
            String scope,
            @JsonProperty("entity_types")
            @Param(maxItems = 16,
                    description = "Optional list of OWL entity types to rename (defaults to all entity types).")
            @Items(minLength = 1, maxLength = 64,
                    enumValues = {"class", "object_property", "data_property",
                            "annotation_property", "individual", "datatype"},
                    description = "Entity type filter.")
            List<String> entityTypes,
            @JsonProperty("namespace_filter")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional IRI prefix filter: only entities whose IRI starts with this string are processed.")
            String namespaceFilter,
            @Param(minLength = 1, maxLength = 2048,
                    description = "search_replace: literal substring or regex pattern to match.")
            String find,
            @Param(minLength = 0, maxLength = 2048,
                    description = "search_replace: replacement text (supports $1..$N group backreferences when regex=true).")
            String replace,
            @Param(description = "search_replace: treat 'find' as a Java regular expression (default false).")
            Boolean regex,
            @JsonProperty("match_target")
            @Param(minLength = 1, maxLength = 64, enumValues = {"iri", "local_name"},
                    description = "search_replace: match against full iri (default) or local_name only.")
            String matchTarget,
            @JsonProperty("id_prefix")
            @Param(minLength = 1, maxLength = 2048,
                    description = "iris_to_labels: base IRI namespace for minted IDs (e.g. 'http://example.org/ont/').")
            String idPrefix,
            @JsonProperty("id_prefix_token")
            @Param(minLength = 0, maxLength = 128,
                    description = "iris_to_labels: optional local-name prefix token before the generated ID (e.g. 'ONT_').")
            String idPrefixToken,
            @JsonProperty("id_generator")
            @Param(minLength = 1, maxLength = 64, enumValues = {"sequential", "uuid"},
                    description = "iris_to_labels: ID generator strategy: sequential (default) or uuid.")
            String idGenerator,
            @JsonProperty("id_start")
            @Param(min = 1, max = 1_000_000_000,
                    description = "iris_to_labels: starting integer for sequential IDs (default 1).")
            Integer idStart,
            @JsonProperty("id_digits")
            @Param(min = 0, max = 32,
                    description = "iris_to_labels: zero-padded digit width for sequential IDs (default 7).")
            Integer idDigits,
            @JsonProperty("add_labels")
            @Param(description = "iris_to_labels: write extracted local names as label_property annotations (default true). Set false to mint opaque IRIs without injecting synthetic label annotations.")
            Boolean addLabels,
            @JsonProperty("label_property")
            @Param(minLength = 1, maxLength = 2048,
                    description = "iris_to_labels: annotation property IRI/name to write extracted labels (default rdfs:label).")
            String labelProperty,
            @Param(minLength = 1, maxLength = 64,
                    description = "iris_to_labels: optional BCP-47 language tag for generated label literals.")
            String lang,
            @JsonProperty("word_separator")
            @Param(minLength = 1, maxLength = 64, enumValues = {"space", "raw"},
                    description = "iris_to_labels: convert camelCase/_/dash into space-separated words (space, default) or keep raw.")
            String wordSeparator,
            @JsonProperty("skip_if_labeled")
            @Param(description = "iris_to_labels: keep existing label_property annotation without adding another (default false).")
            Boolean skipIfLabeled,
            @JsonProperty("include_already_opaque")
            @Param(description = "iris_to_labels: also re-mint entities whose local names already look like opaque IDs (default false).")
            Boolean includeAlreadyOpaque,
            @JsonProperty("include_all_mappings")
            @Param(description = "Return all old_iri -> new_iri mappings (up to 5000) in mappings_sample instead of truncating at 20 (default false).")
            Boolean includeAllMappings,
            @JsonProperty("mappings_limit")
            @Param(min = 0, max = MAX_MAPPINGS_LIMIT,
                    description = "Maximum old_iri -> new_iri rows to include in mappings_sample (default 20, max 5000; overridden by include_all_mappings=true).")
            Integer mappingsLimit,
            @Param(description = "Dry-run: compute the change plan and isolated preflight gate without mutating (works in read-only mode). Default false.")
            Boolean preview,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, enumValues = {"none", "asserted"},
                    description = "When preview=true: include asserted per-operation impact detail (default asserted).")
            String includeImpact,
            @Param(maxItems = 64,
                    description = "When preview=true without policy_path: optional preflight QC stages.")
            @Items(minLength = 1, maxLength = 64)
            List<String> gates,
            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "When preview=true: preflight QC budget in milliseconds.")
            Integer timeoutMs,
            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3600,
                    description = "When preview=true: ChangeSet cache TTL in seconds (default 900).")
            Integer ttlSeconds,
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "When preview=true: optional project policy path for preflight gating.")
            String policyPath) {
    }

    record TransferFilterClauseInput(
            @JsonProperty("axiom_types")
            @Param(maxItems = 64,
                    description = "Optional OWLAPI axiom type names or groups (logical, tbox, abox, rbox, annotations) to match.")
            @Items(minLength = 1, maxLength = 128)
            List<String> axiomTypes,
            @JsonProperty("exclude_axiom_types")
            @Param(maxItems = 64,
                    description = "Optional OWLAPI axiom type names or groups to exclude.")
            @Items(minLength = 1, maxLength = 128)
            List<String> excludeAxiomTypes,
            @JsonProperty("referenced_entities")
            @Param(maxItems = 500,
                    description = "Optional entity IRIs/names: match axioms referencing any of these entities.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> referencedEntities,
            @JsonProperty("defined_entities")
            @Param(maxItems = 500,
                    description = "Optional entity IRIs/names: match defining axioms whose subject is one of these entities.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> definedEntities,
            @JsonProperty("annotation_properties")
            @Param(maxItems = 128,
                    description = "Optional annotation property IRIs/names: match only AnnotationAssertion axioms whose own property is in this list.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> annotationProperties,
            @JsonProperty("exclude_annotation_properties")
            @Param(maxItems = 128,
                    description = "Optional annotation property IRIs/names: exclude AnnotationAssertion axioms whose own property is in this list.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> excludeAnnotationProperties,
            @JsonProperty("annotation_lang")
            @Param(minLength = 0, maxLength = 64,
                    description = "Optional literal language filter: BCP-47 tag (e.g. 'en') or 'none'/empty for untagged literals.")
            String annotationLang,
            @JsonProperty("class_expression_kind")
            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"any", "named_only", "anonymous_only", "gci_only", "no_anonymous"},
                    description = "Filter by class-expression structure: any (default), named_only, anonymous_only, gci_only, or no_anonymous.")
            String classExpressionKind,
            @JsonProperty("subject_entity_types")
            @Param(maxItems = 16,
                    description = "Optional OWL entity types for declarations, defining axioms, and AnnotationAssertion subjects.")
            @Items(minLength = 1, maxLength = 64,
                    enumValues = {"class", "object_property", "data_property",
                            "annotation_property", "individual", "datatype"},
                    description = "Subject entity type filter.")
            List<String> subjectEntityTypes,
            @JsonProperty("profile_violations")
            @Param(minLength = 1, maxLength = 64, enumValues = {"OWL2_EL", "OWL2_QL", "OWL2_RL", "OWL2_DL"},
                    description = "Match axioms that violate the selected OWL 2 profile.")
            String profileViolations) {
    }

    record TransferAxiomsInput(
            @Param(required = true, minLength = 1, maxLength = 64, enumValues = {"copy", "move", "delete"},
                    description = "Axiom transfer action: copy, move, or delete.")
            String action,
            @JsonProperty("source_ontologies")
            @Param(maxItems = 64,
                    description = "Loaded source ontology IRIs or versions from which axioms are selected (defaults to active ontology).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> sourceOntologies,
            @JsonProperty("target_ontology")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Existing loaded target ontology IRI/version for copy or move.")
            String targetOntology,
            @JsonProperty("new_ontology_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Create a new loaded ontology with this IRI as the copy/move target.")
            String newOntologyIri,
            @JsonProperty("new_version_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional version IRI when creating a new target ontology.")
            String newVersionIri,
            @JsonProperty("keep_active")
            @Param(description = "When creating a new target ontology, keep the previous active ontology selected (default false).")
            Boolean keepActive,
            @Param(maxItems = 32,
                    description = "Optional list of filter clauses combined with OR (union) semantics; each clause AND-combines its own criteria. Cannot be combined with top-level filter criteria or include_all=true; composes with top-level invert.")
            List<TransferFilterClauseInput> filters,
            @JsonProperty("axiom_types")
            @Param(maxItems = 64,
                    description = "Optional OWLAPI axiom type names or groups (logical, tbox, abox, rbox, annotations) to match (e.g., SubClassOf, EquivalentClasses, AnnotationAssertion).")
            @Items(minLength = 1, maxLength = 128)
            List<String> axiomTypes,
            @JsonProperty("exclude_axiom_types")
            @Param(maxItems = 64,
                    description = "Optional OWLAPI axiom type names or groups (logical, tbox, abox, rbox, annotations) to exclude.")
            @Items(minLength = 1, maxLength = 128)
            List<String> excludeAxiomTypes,
            @JsonProperty("referenced_entities")
            @Param(maxItems = 500,
                    description = "Optional entity IRIs/names: match axioms referencing any of these entities.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> referencedEntities,
            @JsonProperty("defined_entities")
            @Param(maxItems = 500,
                    description = "Optional entity IRIs/names: match defining axioms whose subject is one of these entities.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> definedEntities,
            @JsonProperty("annotation_properties")
            @Param(maxItems = 128,
                    description = "Optional annotation property IRIs/names: match only AnnotationAssertion axioms whose own property is in this list (does not match subjects, values, or axiom annotations).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> annotationProperties,
            @JsonProperty("exclude_annotation_properties")
            @Param(maxItems = 128,
                    description = "Optional annotation property IRIs/names: exclude AnnotationAssertion axioms whose own property is in this list (non-annotation axioms still match).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> excludeAnnotationProperties,
            @JsonProperty("annotation_lang")
            @Param(minLength = 0, maxLength = 64,
                    description = "Optional literal language filter: match only AnnotationAssertion axioms with a literal matching this BCP-47 tag (e.g. 'en') or 'none'/empty for untagged literals.")
            String annotationLang,
            @JsonProperty("class_expression_kind")
            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"any", "named_only", "anonymous_only", "gci_only", "no_anonymous"},
                    description = "Filter by class-expression structure across SubClassOf, EquivalentClasses, DisjointClasses, DisjointUnion, property domain/range, ClassAssertion, and HasKey: any (default), named_only (class-expression axioms with only named classes), anonymous_only (axioms containing an anonymous class expression / OWL restriction), gci_only (SubClassOf axioms with an anonymous subclass), or no_anonymous (all axioms containing no anonymous class expression).")
            String classExpressionKind,
            @JsonProperty("subject_entity_types")
            @Param(maxItems = 16,
                    description = "Optional OWL entity types: match declarations, defining axioms, and AnnotationAssertion axioms whose subject has one of these entity types.")
            @Items(minLength = 1, maxLength = 64,
                    enumValues = {"class", "object_property", "data_property",
                            "annotation_property", "individual", "datatype"},
                    description = "Subject entity type filter.")
            List<String> subjectEntityTypes,
            @JsonProperty("profile_violations")
            @Param(minLength = 1, maxLength = 64, enumValues = {"OWL2_EL", "OWL2_QL", "OWL2_RL", "OWL2_DL"},
                    description = "Match axioms that violate the selected OWL 2 profile.")
            String profileViolations,
            @JsonProperty("include_all")
            @Param(description = "Explicitly allow matching all axioms when no filter is supplied (default false).")
            Boolean includeAll,
            @Param(description = "Negate the combined filter criteria (cannot combine with include_all=true; requires at least one filter). Default false.")
            Boolean invert,
            @JsonProperty("strip_axiom_annotations")
            @Param(description = "For copy/move: strip axiom-level annotations from transferred axioms before adding them to the target (default false).")
            Boolean stripAxiomAnnotations,
            @JsonProperty("include_declarations")
            @Param(description = "For copy/move: also add missing Declaration axioms to the target for non-built-in entities referenced by transferred axioms (default false).")
            Boolean includeDeclarations,
            @JsonProperty("include_all_source_declarations")
            @Param(description = "For copy/move: also add missing Declaration axioms to the target for all non-built-in entities declared in the source ontologies, preserving the full source signature even for entities with no matched axioms (default false).")
            Boolean includeAllSourceDeclarations,
            @JsonProperty("copy_prefixes")
            @Param(description = "For copy/move: copy prefix bindings from source ontologies to the target document format (defaults to true when creating new_ontology_iri, false for an existing target_ontology).")
            Boolean copyPrefixes,
            @JsonProperty("copy_ontology_annotations")
            @Param(description = "For copy/move: copy ontology header annotations from source ontologies to the target (default false).")
            Boolean copyOntologyAnnotations,
            @JsonProperty("copy_imports")
            @Param(description = "For copy/move: copy non-self owl:imports declarations from source ontologies to the target (default false).")
            Boolean copyImports,
            @Param(description = "Dry-run: compute the change plan and isolated preflight gate without mutating (works in read-only mode). Default false.")
            Boolean preview,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, enumValues = {"none", "asserted"},
                    description = "When preview=true: include asserted per-operation impact detail (default asserted).")
            String includeImpact,
            @Param(maxItems = 64,
                    description = "When preview=true without policy_path: optional preflight QC stages.")
            @Items(minLength = 1, maxLength = 64)
            List<String> gates,
            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "When preview=true: preflight QC budget in milliseconds.")
            Integer timeoutMs,
            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3600,
                    description = "When preview=true: ChangeSet cache TTL in seconds (default 900).")
            Integer ttlSeconds,
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "When preview=true: optional project policy path for preflight gating.")
            String policyPath) {
    }

    // ---- Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RenameMappingRowOutput(
            @JsonProperty("old_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Original entity IRI.")
            String oldIri,
            @JsonProperty("new_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Replacement entity IRI.")
            String newIri,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Extracted label written in iris_to_labels mode (null when add_labels=false).")
            String label) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RenameEntitiesOutput(
            @Param(description = "True when evaluated as a non-mutating preview.")
            Boolean preview,
            @Param(minLength = 1, maxLength = 64, description = "Rename mode applied.")
            String mode,
            @Param(minLength = 1, maxLength = 64, description = "Ontology scope processed.")
            String scope,
            @JsonProperty("renamed_entities")
            @Param(min = 0, max = 1_000_000, description = "Count of entities renamed.")
            Integer renamedEntities,
            @Param(min = 0, max = 10_000_000, description = "Total OWL ontology changes produced.")
            Integer changes,
            @Param(min = 0, max = 1_000_000, description = "Count of candidate entities skipped.")
            Integer skipped,
            @Param(maxItems = 1000, description = "Target IRI collisions detected.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> collisions,
            @JsonProperty("affected_ontologies")
            @Param(maxItems = 256, description = "Ontologies modified or impacted.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> affectedOntologies,
            @JsonProperty("mappings_sample")
            @Param(maxItems = MAX_MAPPINGS_LIMIT, description = "Old IRI -> new IRI rename mappings (up to mappings_limit or 5000 when include_all_mappings=true).")
            List<RenameMappingRowOutput> mappingsSample,
            @JsonProperty("mappings_truncated")
            @Param(description = "True when mappings_sample was truncated below renamed_entities.")
            Boolean mappingsTruncated,
            @Param(minLength = 0, maxLength = 4096, description = "Informational note.")
            String note,
            @JsonProperty("change_set_id")
            @Param(minLength = 1, maxLength = 128, description = "Staged ChangeSet identifier when preview=true.")
            String changeSetId,
            @JsonProperty("base_revision")
            @Param(description = "Workspace base revision captured at preview time.")
            BaseRevisionOutput baseRevision,
            @JsonProperty("normalized_changes")
            @Param(min = 0, max = 10_000_000, description = "Normalized change count in the staged ChangeSet.")
            Integer normalizedChanges,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, description = "Impact mode used during preview.")
            String includeImpact,
            @Param(maxItems = 100_000, description = "Detailed ChangeSet operations.")
            List<ChangeOperationOutput> operations,
            @Param(description = "Aggregated ChangeSet summary counts.")
            ChangeSummaryOutput summary,
            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            PreflightOutput preflight,
            @JsonProperty("committable_reasons")
            @Param(maxItems = 1000, description = "Reasons explaining why the ChangeSet can or cannot be committed.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> committableReasons,
            @JsonProperty("expires_at")
            @Param(minLength = 1, maxLength = 128, description = "ISO-8601 expiration timestamp of the staged ChangeSet.")
            String expiresAt,
            @Param(description = "True when the staged ChangeSet is eligible for commit_change_set.")
            Boolean committable,
            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires explicit inconsistency confirmation.")
            Boolean requiresInconsistencyConfirmation,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked during preflight.")
            Boolean satisfiabilityChecked,
            @JsonProperty("satisfiability_note")
            @Param(minLength = 0, maxLength = 4096, description = "Note explaining satisfiability check status.")
            String satisfiabilityNote,
            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight.")
            Boolean policyLoaded,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the active project policy.")
            String policyDigest,
            @JsonProperty("preflight_contract_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Digest of the preflight contract.")
            String preflightContractDigest,
            @JsonProperty("snapshot_consistent")
            @Param(description = "True when the isolated preview snapshot was logically consistent.")
            Boolean snapshotConsistent,
            @JsonProperty("live_mutated")
            @Param(description = "True if live state was mutated (false on preview).")
            Boolean liveMutated,
            @JsonProperty("rebased_from")
            @Param(minLength = 1, maxLength = 128, description = "Prior ChangeSet id if rebased.")
            String rebasedFrom,
            @JsonProperty("resolution_verified")
            @Param(description = "True when all entity references resolved deterministically.")
            Boolean resolutionVerified) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TransferAxiomsOutput(
            @Param(description = "True when evaluated as a non-mutating preview.")
            Boolean preview,
            @Param(minLength = 1, maxLength = 32, description = "Transfer action applied (copy, move, delete).")
            String action,
            @JsonProperty("source_ontologies")
            @Param(maxItems = 64, description = "Source ontologies scanned.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> sourceOntologies,
            @JsonProperty("target_ontology")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Target ontology IRI for copy/move.")
            String targetOntology,
            @JsonProperty("created_new_ontology")
            @Param(description = "True when a new target ontology was created.")
            Boolean createdNewOntology,
            @JsonProperty("matched_axioms")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms matching the selection filters.")
            Integer matchedAxioms,
            @JsonProperty("axioms_removed")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms removed from sources.")
            Integer axiomsRemoved,
            @JsonProperty("axioms_added")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms added to target.")
            Integer axiomsAdded,
            @JsonProperty("declarations_added")
            @Param(min = 0, max = 10_000_000, description = "Count of extra Declaration axioms added when include_declarations=true or include_all_source_declarations=true.")
            Integer declarationsAdded,
            @JsonProperty("axiom_annotations_stripped")
            @Param(min = 0, max = 10_000_000, description = "Count of transferred axioms whose axiom-level annotations were stripped when strip_axiom_annotations=true.")
            Integer axiomAnnotationsStripped,
            @JsonProperty("annotations_added")
            @Param(min = 0, max = 1_000_000, description = "Count of ontology header annotations copied when copy_ontology_annotations=true.")
            Integer annotationsAdded,
            @JsonProperty("imports_added")
            @Param(min = 0, max = 10_000, description = "Count of owl:imports declarations copied when copy_imports=true.")
            Integer importsAdded,
            @JsonProperty("prefixes_copied")
            @Param(min = 0, max = 10_000, description = "Count of prefix bindings copied to the target document format when copy_prefixes=true.")
            Integer prefixesCopied,
            @Param(min = 0, max = 10_000_000, description = "Total OWL changes produced.")
            Integer changes,
            @JsonProperty("axioms_sample")
            @Param(maxItems = 100, description = "Sample matched axioms.")
            List<AxiomSummaryOutput> axiomsSample,
            @Param(minLength = 0, maxLength = 4096, description = "Informational note.")
            String note,
            @JsonProperty("change_set_id")
            @Param(minLength = 1, maxLength = 128, description = "Staged ChangeSet identifier when preview=true.")
            String changeSetId,
            @JsonProperty("base_revision")
            @Param(description = "Workspace base revision captured at preview time.")
            BaseRevisionOutput baseRevision,
            @JsonProperty("normalized_changes")
            @Param(min = 0, max = 10_000_000, description = "Normalized change count in the staged ChangeSet.")
            Integer normalizedChanges,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, description = "Impact mode used during preview.")
            String includeImpact,
            @Param(maxItems = 100_000, description = "Detailed ChangeSet operations.")
            List<ChangeOperationOutput> operations,
            @Param(description = "Aggregated ChangeSet summary counts.")
            ChangeSummaryOutput summary,
            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            PreflightOutput preflight,
            @JsonProperty("committable_reasons")
            @Param(maxItems = 1000, description = "Reasons explaining why the ChangeSet can or cannot be committed.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> committableReasons,
            @JsonProperty("expires_at")
            @Param(minLength = 1, maxLength = 128, description = "ISO-8601 expiration timestamp of the staged ChangeSet.")
            String expiresAt,
            @Param(description = "True when the staged ChangeSet is eligible for commit_change_set.")
            Boolean committable,
            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires explicit inconsistency confirmation.")
            Boolean requiresInconsistencyConfirmation,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked during preflight.")
            Boolean satisfiabilityChecked,
            @JsonProperty("satisfiability_note")
            @Param(minLength = 0, maxLength = 4096, description = "Note explaining satisfiability check status.")
            String satisfiabilityNote,
            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight.")
            Boolean policyLoaded,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the active project policy.")
            String policyDigest,
            @JsonProperty("preflight_contract_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Digest of the preflight contract.")
            String preflightContractDigest,
            @JsonProperty("snapshot_consistent")
            @Param(description = "True when the isolated preview snapshot was logically consistent.")
            Boolean snapshotConsistent,
            @JsonProperty("live_mutated")
            @Param(description = "True if live state was mutated (false on preview).")
            Boolean liveMutated,
            @JsonProperty("rebased_from")
            @Param(minLength = 1, maxLength = 128, description = "Prior ChangeSet id if rebased.")
            String rebasedFrom,
            @JsonProperty("resolution_verified")
            @Param(description = "True when all entity references resolved deterministically.")
            Boolean resolutionVerified) {
    }
}
