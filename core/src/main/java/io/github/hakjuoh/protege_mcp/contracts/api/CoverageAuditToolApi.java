package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/** Shared live + headless contract for requirements and TBox verification coverage auditing. */
public interface CoverageAuditToolApi {

    @McpTool(
            tool = BuiltInTool.ANALYZE_CQ_COVERAGE,
            title = "Analyze CQ Coverage",
            description = "Compute a bounded traceability and TBox axiom coverage audit across the "
                    + "owned TBox signature (classes, object properties, and data properties) and "
                    + "owned logical TBox/RBox axioms versus competency questions, SHACL shapes, "
                    + "positive test suites, and negative conflict suites. Surfaces uncovered "
                    + "classes and properties, untested defined classes and negative constraints, "
                    + "draft competency questions, and orphaned related_entities.",
            readOnly = true,
            idempotent = true)
    AnalyzeCqCoverageOutput analyzeCqCoverage(AnalyzeCqCoverageInput input);

    record AnalyzeCqCoverageInput(
            @JsonProperty("include_imports")
            @Param(description = "Include imported ontologies when collecting owned TBox entities (default false).")
            Boolean includeImports,

            @JsonProperty("entity_type")
            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"all", "class", "object_property", "data_property"},
                    description = "Filter matrix rows by entity type (default all).")
            String entityType,

            @JsonProperty("only_uncovered")
            @Param(description = "When true, return only uncovered entities in entity_matrix (default false).")
            Boolean onlyUncovered,

            @JsonProperty("shacl_paths")
            @Param(maxItems = 64,
                    description = "Optional project-relative SHACL shape file paths or glob patterns to include in coverage scanning.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> shaclPaths,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project policy path for locating SHACL shapes, test suites, and conflict suites.")
            String policyPath,

            @Param(min = 1, max = 500,
                    description = "Maximum entity_matrix rows to return per page (default 100, max 500).")
            Integer limit,

            @Param(min = 0, max = 100_000,
                    description = "Zero-based pagination offset for entity_matrix (default 0).")
            Integer offset) {
    }

    record AnalyzeCqCoverageOutput(
            @Param(required = true, description = "Aggregate entity, requirement, and TBox axiom coverage counts and ratios.")
            Summary summary,

            @JsonProperty("axiom_coverage")
            @Param(required = true, description = "Per-axiom-type coverage breakdown and untested logical axiom gaps.")
            AxiomCoverage axiomCoverage,

            @JsonProperty("entity_matrix")
            @Param(required = true, maxItems = 500,
                    description = "Paginated per-entity traceability rows across CQs, SHACL, test suites, and conflict suites.")
            List<MatrixRow> entityMatrix,

            @JsonProperty("total_matching_entities")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Total owned entities matching the requested entity_type and only_uncovered filters.")
            int totalMatchingEntities,

            @Param(required = true, min = 0, max = 100_000,
                    description = "Zero-based pagination offset applied to entity_matrix.")
            int offset,

            @Param(required = true, min = 1, max = 500,
                    description = "Page size limit applied to entity_matrix.")
            int limit,

            @Param(required = true, description = "True when more entity_matrix rows remain beyond offset + limit.")
            boolean truncated,

            @JsonProperty("uncovered_classes")
            @Param(required = true, maxItems = 200,
                    description = "Bounded list of owned classes with zero verification coverage.")
            List<EntityRef> uncoveredClasses,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("uncovered_classes_truncated")
            @Param(description = "True when uncovered_classes exceeded its response bound.")
            Boolean uncoveredClassesTruncated,

            @JsonProperty("uncovered_properties")
            @Param(required = true, maxItems = 200,
                    description = "Bounded list of owned object and data properties with zero verification coverage.")
            List<EntityRef> uncoveredProperties,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("uncovered_properties_truncated")
            @Param(description = "True when uncovered_properties exceeded its response bound.")
            Boolean uncoveredPropertiesTruncated,

            @JsonProperty("draft_cqs")
            @Param(required = true, maxItems = 200,
                    description = "Competency questions still in draft/non-active status.")
            List<DraftCq> draftCqs,

            @JsonProperty("orphaned_related_entities")
            @Param(required = true, maxItems = 200,
                    description = "CQ related_entities references that do not match any owned entity in scope.")
            List<OrphanedRef> orphanedRelatedEntities,

            @JsonProperty("review_required")
            @Param(required = true, description = "True when coverage gaps, draft CQs, or orphaned references need review.")
            boolean reviewRequired) {
    }

    record Summary(
            @JsonProperty("total_classes")
            @Param(required = true, min = 0, max = 100_000, description = "Total owned classes in scope.")
            int totalClasses,

            @JsonProperty("total_object_properties")
            @Param(required = true, min = 0, max = 100_000, description = "Total owned object properties in scope.")
            int totalObjectProperties,

            @JsonProperty("total_data_properties")
            @Param(required = true, min = 0, max = 100_000, description = "Total owned data properties in scope.")
            int totalDataProperties,

            @JsonProperty("covered_classes")
            @Param(required = true, min = 0, max = 100_000, description = "Owned classes covered by at least one verification artifact.")
            int coveredClasses,

            @JsonProperty("covered_properties")
            @Param(required = true, min = 0, max = 100_000, description = "Owned properties covered by at least one verification artifact.")
            int coveredProperties,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("cq_covered_classes")
            @Param(min = 0, max = 100_000, description = "Owned classes referenced by active competency questions.")
            Integer cqCoveredClasses,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("shacl_covered_classes")
            @Param(min = 0, max = 100_000, description = "Owned classes referenced by SHACL shapes.")
            Integer shaclCoveredClasses,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("test_suite_covered_classes")
            @Param(min = 0, max = 100_000, description = "Owned classes exercised by positive test suites.")
            Integer testSuiteCoveredClasses,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("conflict_suite_covered_classes")
            @Param(min = 0, max = 100_000, description = "Owned classes exercised by negative conflict suites.")
            Integer conflictSuiteCoveredClasses,

            @JsonProperty("class_coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Fraction of owned classes covered (0.0-1.0).")
            double classCoverageRatio,

            @JsonProperty("property_coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Fraction of owned properties covered (0.0-1.0).")
            double propertyCoverageRatio,

            @JsonProperty("total_cqs")
            @Param(required = true, min = 0, max = 100_000, description = "Total configured competency questions.")
            int totalCqs,

            @JsonProperty("active_cqs")
            @Param(required = true, min = 0, max = 100_000, description = "Active (non-draft) competency questions.")
            int activeCqs,

            @JsonProperty("draft_cq_count")
            @Param(required = true, min = 0, max = 100_000, description = "Competency questions in draft status.")
            int draftCqCount,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("shacl_files_scanned")
            @Param(min = 0, max = 1000, description = "Number of SHACL files scanned.")
            Integer shaclFilesScanned,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("test_suites_scanned")
            @Param(min = 0, max = 1000, description = "Number of positive test suites scanned.")
            Integer testSuitesScanned,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("conflict_suites_scanned")
            @Param(min = 0, max = 1000, description = "Number of negative conflict suites scanned.")
            Integer conflictSuitesScanned,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("orphaned_related_entity_count")
            @Param(min = 0, max = 100_000, description = "Count of CQ related_entities not found in the owned signature.")
            Integer orphanedRelatedEntityCount,

            @JsonProperty("total_tbox_axioms")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total owned logical TBox/RBox axioms audited.")
            int totalTboxAxioms,

            @JsonProperty("covered_tbox_axioms")
            @Param(required = true, min = 0, max = 1_000_000, description = "Owned logical TBox/RBox axioms covered by verification artifacts.")
            int coveredTboxAxioms,

            @JsonProperty("tbox_axiom_coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Fraction of owned logical TBox/RBox axioms covered (0.0-1.0).")
            double tboxAxiomCoverageRatio,

            @JsonProperty("defined_class_axioms_total")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total owned EquivalentClasses (defined class) axioms.")
            int definedClassAxiomsTotal,

            @JsonProperty("defined_class_axioms_covered")
            @Param(required = true, min = 0, max = 1_000_000, description = "Defined class axioms exercised by verification artifacts.")
            int definedClassAxiomsCovered,

            @JsonProperty("negative_constraint_axioms_total")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total owned negative constraint axioms (e.g. DisjointClasses, Asymmetric, Irreflexive).")
            int negativeConstraintAxiomsTotal,

            @JsonProperty("negative_constraint_axioms_covered")
            @Param(required = true, min = 0, max = 1_000_000, description = "Negative constraint axioms exercised by conflict suites.")
            int negativeConstraintAxiomsCovered,

            @JsonProperty("schema_axioms_total")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total remaining schema axioms (subclass, domain/range, property characteristics).")
            int schemaAxiomsTotal,

            @JsonProperty("schema_axioms_covered")
            @Param(required = true, min = 0, max = 1_000_000, description = "Remaining schema axioms covered by verification artifacts.")
            int schemaAxiomsCovered) {
    }

    record AxiomCoverage(
            @JsonProperty("by_axiom_type")
            @Param(required = true, maxItems = 100, description = "Coverage counts grouped by OWL axiom type.")
            List<AxiomTypeCoverage> byAxiomType,

            @JsonProperty("untested_defined_classes")
            @Param(required = true, maxItems = 200, description = "Defined class axioms lacking positive test coverage.")
            List<AxiomGap> untestedDefinedClasses,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("untested_defined_classes_truncated")
            @Param(description = "True when untested_defined_classes exceeded its response bound.")
            Boolean untestedDefinedClassesTruncated,

            @JsonProperty("untested_negative_constraints")
            @Param(required = true, maxItems = 200, description = "Negative constraint axioms lacking conflict suite coverage.")
            List<AxiomGap> untestedNegativeConstraints,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("untested_negative_constraints_truncated")
            @Param(description = "True when untested_negative_constraints exceeded its response bound.")
            Boolean untestedNegativeConstraintsTruncated) {
    }

    record AxiomTypeCoverage(
            @JsonProperty("axiom_type")
            @Param(required = true, minLength = 1, maxLength = 128, description = "OWL axiom type name.")
            String axiomType,
            @Param(required = true, min = 0, max = 1_000_000, description = "Total owned axioms of this type.")
            int total,
            @Param(required = true, min = 0, max = 1_000_000, description = "Covered axioms of this type.")
            int covered,
            @JsonProperty("coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Coverage ratio for this axiom type (0.0-1.0).")
            double coverageRatio) {
    }

    record AxiomGap(
            @JsonProperty("axiom_type")
            @Param(required = true, minLength = 1, maxLength = 128, description = "OWL axiom type name.")
            String axiomType,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Manchester syntax rendering of the uncovered axiom.")
            String manchester,
            @Param(required = true, maxItems = 32, description = "Owned entities referenced in the uncovered axiom.")
            List<EntityRef> entities) {
    }

    record EntityRef(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Full entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL entity type wire name.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred rdfs:label or null.")
            String label) {
    }

    record MatrixRow(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Full entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL entity type wire name.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred rdfs:label or null.")
            String label,
            @Param(required = true, description = "True when covered by at least one verification source.")
            boolean covered,
            @JsonProperty("covered_by_cqs")
            @Param(required = true, maxItems = 500, description = "IDs of competency questions referencing this entity.")
            @Items(minLength = 1, maxLength = 256)
            List<String> coveredByCqs,
            @JsonProperty("covered_by_shacl")
            @Param(required = true, maxItems = 500, description = "SHACL shape identifiers or files referencing this entity.")
            @Items(minLength = 1, maxLength = 512)
            List<String> coveredByShacl,
            @JsonProperty("covered_by_test_suites")
            @Param(required = true, maxItems = 500, description = "Positive test suite IDs referencing this entity.")
            @Items(minLength = 1, maxLength = 256)
            List<String> coveredByTestSuites,
            @JsonProperty("covered_by_conflict_suites")
            @Param(required = true, maxItems = 500, description = "Negative conflict suite IDs referencing this entity.")
            @Items(minLength = 1, maxLength = 256)
            List<String> coveredByConflictSuites) {
    }

    record DraftCq(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Competency question identifier.")
            String id,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Current CQ lifecycle status.")
            String status,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Natural-language question text, or null.")
            String text) {
    }

    record OrphanedRef(
            @JsonProperty("cq_id")
            @Param(required = true, minLength = 1, maxLength = 256, description = "Competency question containing the orphaned reference.")
            String cqId,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Unresolved entity IRI or identifier.")
            String reference) {
    }
}
