package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for ontology inspection and entity search
 * ({@code summarize_ontology}, {@code search_entities}, {@code get_entity},
 * {@code get_axioms_for_entity}).
 */
public interface ReadToolApi {

    @McpTool(
            tool = BuiltInTool.SUMMARIZE_ONTOLOGY,
            title = "Summarize Ontology",
            description = "Summarize the active ontology: signature counts, ontology annotations, "
                    + "imports and axiom-type counts, plus relational density, documentation "
                    + "coverage, hierarchy balance metrics, and general class axiom count. Set "
                    + "include_imports=true to summarize the imports closure or "
                    + "include_general_class_axioms=true to list GCIs.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SummarizeOntologyOutput summarizeOntology(SummarizeOntologyInput input);

    @McpTool(
            tool = BuiltInTool.SEARCH_ENTITIES,
            title = "Search Entities",
            description = "Search entities by name/IRI fragment across the loaded ontologies. "
                    + "'type' is one of class, object_property, data_property, "
                    + "annotation_property, individual, datatype, all (default all). A plain "
                    + "fragment matches as a substring and '*' is a wildcard; an empty or "
                    + "wildcard-only query lists the active ontology's whole signature. Results "
                    + "are RANKED and synonym-aware: standard RDFS/SKOS/OBO lexical properties "
                    + "plus project-policy overrides are searched, and every hit explains score, "
                    + "source, matched value/property, language, normalization, collision, and "
                    + "review status. Paginated: 'limit' caps the page and 'offset' skips that "
                    + "many ranked hits — when the result carries 'next_offset', pass it back as "
                    + "'offset' for the next page. 'best_match' is a guaranteed IRI ground; "
                    + "fuzzy/synonym 'reuse_candidate' values require review and never suppress "
                    + "minting. 'would_mint' is true only for a novel single term, while an exact "
                    + "preferred-name collision sets 'mint_blocked_by_collision' instead of "
                    + "choosing a winner. Large lexical expansions are bounded and report the "
                    + "omitted count.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SearchEntitiesOutput searchEntities(SearchEntitiesInput input);

    @McpTool(
            tool = BuiltInTool.GET_ENTITY,
            title = "Get Entity",
            description = "Look up an entity by IRI or display name; returns its type(s), IRI and "
                    + "rendering. An IRI may be 'punned' across several entity types, so "
                    + "'matches' can hold more than one entity.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetEntityOutput getEntity(GetEntityInput input);

    @McpTool(
            tool = BuiltInTool.GET_AXIOMS_FOR_ENTITY,
            title = "Get Axioms For Entity",
            description = "Axioms that reference the given entity, paginated over the active "
                    + "ontology, its imports closure, or all loaded workspace ontologies (with "
                    + "optional source ontology attribution and Manchester/semi-formal/FOL "
                    + "renderings).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetAxiomsForEntityOutput getAxiomsForEntity(GetAxiomsForEntityInput input);

    // ---- Shared Value Objects ----

    record EntityRefOutput(
            @Param(required = true, description = "Absolute IRI of the OWL entity.")
            String iri,
            @Param(required = true, description = "Human-readable display name or label.")
            String display,
            @Param(required = true, description = "OWL entity type name.")
            String type) {
    }

    // ---- Inputs ----

    record SummarizeOntologyInput(
            @JsonProperty("include_imports")
            @Param(description = "Also summarize the imports closure (default false).")
            Boolean includeImports,

            @Param(description = "Max axiom-type rows to return (default 80).")
            Integer limit,

            @JsonProperty("include_patterns")
            @Param(description = "Extract recurring restriction patterns and relation signatures (default false).")
            Boolean includePatterns,

            @JsonProperty("include_general_class_axioms")
            @Param(description = "Include general class axioms (GCIs) rendered in Manchester syntax (default false).")
            Boolean includeGeneralClassAxioms) {
    }

    record SearchEntitiesInput(
            @Param(description = "Search text (use '*' as a wildcard). Pass either 'query' or 'queries', not both.")
            String query,

            @Param(minItems = 1, maxItems = 256,
                    description = "Batch search queries (1..256; mutually exclusive with 'query').")
            List<String> queries,

            @Param(description = "Entity type filter (default 'all').")
            String type,

            @Param(description = "Max results per page (default 50).")
            Integer limit,

            @Param(description = "0-based index into the ranked results to start from (default 0); pass a prior 'next_offset' to page forward.")
            Integer offset,

            @JsonProperty("include_definitions")
            @Param(description = "Include compact definition snippets on hits (default false).")
            Boolean includeDefinitions,

            @Param(description = "Filter properties by asserted domain IRI or label.")
            String domain,

            @Param(description = "Filter properties by asserted range IRI or label.")
            String range) {
    }

    record GetEntityInput(
            @Param(required = true, description = "Entity IRI or display name.")
            String entity) {
    }

    record GetAxiomsForEntityInput(
            @Param(required = true, description = "Entity IRI or display name.")
            String entity,

            @JsonProperty("include_imports")
            @Param(description = "Also search the imports closure (default false).")
            Boolean includeImports,

            @Param(enumValues = {"active", "imports_closure", "loaded"},
                    description = "Optional ontology scope: 'active' (default unless include_imports=true), 'imports_closure', or 'loaded' (all loaded workspace ontologies).")
            String scope,

            @JsonProperty("include_ontology_source")
            @Param(description = "Tag each returned axiom with its source 'ontology' label and include 'by_ontology' counts (default false).")
            Boolean includeOntologySource,

            @Param(description = "Max axioms to return per page (default 100).")
            Integer limit,

            @Param(description = "0-based index to start from (default 0); pass a prior 'next_offset' to page forward.")
            Integer offset,

            @JsonProperty("include_logical_renderings")
            @Param(description = "Include deterministic Manchester, semi-formal, and FOL renderings (default false).")
            Boolean includeLogicalRenderings,

            @JsonProperty("fol_style")
            @Param(enumValues = {"quantified", "definition_body"},
                    description = "FOL style when include_logical_renderings=true: quantified (default) or definition_body.")
            String folStyle) {
    }

    // ---- Outputs ----

    record RelationalDensityOutput(
            @JsonProperty("sub_class_of_axioms")
            @Param(required = true, description = "Total SubClassOf axioms.")
            int subClassOfAxioms,
            @JsonProperty("named_taxonomic_sub_class_of_axioms")
            @Param(required = true, description = "SubClassOf axioms between two named classes.")
            int namedTaxonomicSubClassOfAxioms,
            @JsonProperty("restriction_sub_class_of_axioms")
            @Param(required = true, description = "SubClassOf axioms involving anonymous class expressions.")
            int restrictionSubClassOfAxioms,
            @JsonProperty("non_taxonomic_logical_axioms")
            @Param(required = true, description = "Non-taxonomic logical axioms.")
            int nonTaxonomicLogicalAxioms,
            @JsonProperty("object_property_axioms")
            @Param(required = true, description = "Object property axioms.")
            int objectPropertyAxioms,
            @JsonProperty("data_property_axioms")
            @Param(required = true, description = "Data property axioms.")
            int dataPropertyAxioms,
            @Param(required = true, description = "Non-taxonomic ratio over logical axioms.")
            double ratio,
            @JsonProperty("non_taxonomic_to_taxonomic_ratio")
            @Param(required = true, description = "Ratio of non-taxonomic to named taxonomic axioms.")
            double nonTaxonomicToTaxonomicRatio) {
    }

    record DocumentationCoverageOutput(
            @JsonProperty("owned_entities")
            @Param(required = true, description = "Total declared entities in scope.")
            int ownedEntities,
            @JsonProperty("definable_entities")
            @Param(required = true, description = "Entities expected to carry natural-language definitions.")
            int definableEntities,
            @JsonProperty("preferred_label_count")
            @Param(required = true, description = "Entities with a preferred label.")
            int preferredLabelCount,
            @JsonProperty("preferred_label_rate")
            @Param(required = true, description = "Fraction of owned entities with a preferred label.")
            double preferredLabelRate,
            @JsonProperty("definition_count")
            @Param(required = true, description = "Definable entities with a definition annotation.")
            int definitionCount,
            @JsonProperty("definition_rate")
            @Param(required = true, description = "Fraction of definable entities with a definition.")
            double definitionRate) {
    }

    record HierarchyBalanceOutput(
            @JsonProperty("class_count")
            @Param(required = true, description = "Total named classes in scope.")
            int classCount,
            @JsonProperty("root_class_count")
            @Param(required = true, description = "Named classes directly under owl:Thing.")
            int rootClassCount,
            @JsonProperty("leaf_class_count")
            @Param(required = true, description = "Named classes with no asserted subclasses.")
            int leafClassCount,
            @JsonProperty("max_depth")
            @Param(required = true, description = "Maximum asserted class hierarchy depth.")
            int maxDepth,
            @JsonProperty("mean_depth")
            @Param(required = true, description = "Mean asserted class depth.")
            double meanDepth,
            @JsonProperty("mean_branching_factor")
            @Param(required = true, description = "Mean subclass branching factor of non-leaf classes.")
            double meanBranchingFactor,
            @JsonProperty("max_branching_factor")
            @Param(required = true, description = "Maximum direct subclass count for any class.")
            int maxBranchingFactor,
            @JsonProperty("isolated_class_count")
            @Param(required = true, description = "Classes with no asserted superclasses or subclasses.")
            int isolatedClassCount,
            @JsonProperty("isolated_class_ratio")
            @Param(required = true, description = "Fraction of classes that are isolated.")
            double isolatedClassRatio) {
    }

    record GeneralClassAxiomOutput(
            @JsonProperty("axiom_type")
            @Param(required = true, description = "OWLAPI axiom type name.")
            String axiomType,
            @Param(required = true, description = "Manchester syntax rendering of the GCI.")
            String rendering,
            @Param(required = true, description = "Source ontology label.")
            String ontology) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SummarizeOntologyOutput(
            @Param(required = true, description = "Summarized scope ('active' or 'imports_closure').")
            String scope,
            @Param(required = true, description = "Number of ontologies summarized.")
            int ontologies,
            @Param(required = true, description = "Total OWL axioms.")
            int axioms,
            @JsonProperty("logical_axioms")
            @Param(required = true, description = "Total logical OWL axioms.")
            int logicalAxioms,
            @JsonProperty("ontology_annotations")
            @Param(required = true, description = "Count of ontology header annotations.")
            int ontologyAnnotations,
            @JsonProperty("import_declarations")
            @Param(required = true, description = "Count of owl:imports declarations.")
            int importDeclarations,
            @JsonProperty("signature_entities")
            @Param(required = true, description = "Total entities in signature.")
            int signatureEntities,
            @JsonProperty("entity_types")
            @Param(required = true, description = "Entity counts grouped by OWL entity type.")
            Map<String, Integer> entityTypes,
            @JsonProperty("axiom_types")
            @Param(required = true, description = "Axiom counts grouped by OWLAPI axiom type.")
            Map<String, Integer> axiomTypes,
            @JsonProperty("axiom_types_truncated")
            @Param(description = "Number of axiom types omitted beyond limit.")
            Integer axiomTypesTruncated,
            @JsonProperty("relational_density")
            @Param(required = true, description = "Taxonomic vs. non-taxonomic axiom density metrics.")
            RelationalDensityOutput relationalDensity,
            @JsonProperty("documentation_coverage")
            @Param(required = true, description = "Label and definition annotation coverage metrics.")
            DocumentationCoverageOutput documentationCoverage,
            @JsonProperty("hierarchy_balance")
            @Param(required = true, description = "Asserted class hierarchy depth and branching metrics.")
            HierarchyBalanceOutput hierarchyBalance,
            @JsonProperty("modeling_patterns")
            @Param(jsonDepth = 4, description = "Recurring restriction patterns and relation signatures when include_patterns=true.")
            Map<String, Object> modelingPatterns,
            @JsonProperty("general_class_axioms_count")
            @Param(required = true, description = "Total general class axioms (GCIs) in scope.")
            int generalClassAxiomsCount,
            @JsonProperty("general_class_axioms")
            @Param(description = "Sample GCI renderings when include_general_class_axioms=true.")
            List<GeneralClassAxiomOutput> generalClassAxioms,
            @JsonProperty("general_class_axioms_truncated")
            @Param(description = "Count of GCIs omitted beyond limit.")
            Integer generalClassAxiomsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SearchEntitiesOutput(
            @Param(description = "Executed single search query string.")
            String query,
            @Param(description = "Applied entity type filter.")
            String type,
            @Param(description = "Total matching entities before pagination.")
            Integer count,
            @Param(description = "Zero-based pagination offset.")
            Integer offset,
            @Param(description = "Number of items returned in this page.")
            Integer returned,
            @Param(description = "Ranked matching entity records with lexical match evidence.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> items,
            @JsonProperty("next_offset")
            @Param(description = "Next pagination offset when additional results remain.")
            Integer nextOffset,
            @Param(description = "Number of remaining hits truncated beyond limit.")
            Integer truncated,
            @JsonProperty("lexical_match_count")
            @Param(description = "Total lexical candidates considered before cap.")
            Integer lexicalMatchCount,
            @JsonProperty("lexical_candidates_truncated")
            @Param(description = "Count of lexical candidates omitted by expansion cap.")
            Integer lexicalCandidatesTruncated,
            @JsonProperty("would_mint")
            @Param(description = "True when a novel single term has no exact preferred-name match or collision.")
            Boolean wouldMint,
            @JsonProperty("best_match")
            @Param(nullable = true, description = "Guaranteed exact preferred-name IRI match, or null.")
            String bestMatch,
            @JsonProperty("mint_blocked_by_collision")
            @Param(description = "True when multiple entities share the exact preferred label.")
            Boolean mintBlockedByCollision,
            @JsonProperty("lexical_policy")
            @Param(jsonDepth = 3, description = "Active lexical search policy configuration.")
            Map<String, Object> lexicalPolicy,
            @Param(description = "Exact preferred-name collision groups for the query.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> collisions,
            @JsonProperty("reuse_candidate")
            @Param(nullable = true, jsonDepth = 3, description = "Fuzzy/synonym reuse candidate requiring review, or null.")
            Map<String, Object> reuseCandidate,
            @Param(description = "Per-query search results when 'queries' batch parameter was used.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> results,
            @JsonProperty("query_count")
            @Param(description = "Number of batch queries executed.")
            Integer queryCount,
            @JsonProperty("total_matches")
            @Param(description = "Sum of matches across all batch queries.")
            Integer totalMatches) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetEntityOutput(
            @Param(required = true, description = "Queried entity IRI or display name.")
            String query,
            @Param(required = true, description = "Number of matching entities/puns found.")
            int count,
            @Param(required = true, description = "Matching entity descriptors.")
            List<EntityRefOutput> matches,
            @Param(description = "Optional disambiguation note when multiple puns matched.")
            String note) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EntityAxiomItemOutput(
            @JsonProperty("axiom_type")
            @Param(required = true, description = "OWLAPI axiom type name.")
            String axiomType,
            @Param(required = true, description = "Rendered OWL axiom text.")
            String rendering,
            @Param(description = "Source ontology label when include_ontology_source=true.")
            String ontology,
            @JsonProperty("logical_rendering")
            @Param(jsonDepth = 4, description = "Manchester, semi-formal, and FOL rendering when include_logical_renderings=true.")
            Map<String, Object> logicalRendering) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EntityAxiomsPageOutput(
            @Param(required = true, description = "Total referencing axioms before pagination.")
            int count,
            @Param(required = true, description = "Zero-based pagination offset.")
            int offset,
            @Param(required = true, description = "Number of axioms returned in this page.")
            int returned,
            @Param(required = true, description = "Paginated referencing axiom items.")
            List<EntityAxiomItemOutput> items,
            @JsonProperty("next_offset")
            @Param(description = "Next pagination offset when additional axioms remain.")
            Integer nextOffset) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetAxiomsForEntityOutput(
            @Param(required = true, description = "Primary resolved entity descriptor.")
            EntityRefOutput entity,
            @JsonProperty("include_imports")
            @Param(required = true, description = "Whether imported ontologies were included.")
            boolean includeImports,
            @Param(description = "Effective ontology scope ('active', 'imports_closure', or 'loaded').")
            String scope,
            @JsonProperty("by_ontology")
            @Param(description = "Referencing axiom counts grouped by source ontology.")
            Map<String, Integer> byOntology,
            @Param(description = "All punned entity views when the IRI is punned across multiple OWL entity types.")
            List<EntityRefOutput> puns,
            @JsonProperty("is_primitive")
            @Param(description = "True when a class has no asserted EquivalentClasses definition in scope.")
            Boolean isPrimitive,
            @Param(required = true, description = "Paginated referencing axioms.")
            EntityAxiomsPageOutput axioms,
            @JsonProperty("logical_renderings")
            @Param(description = "Page-aligned Manchester, semi-formal, and FOL axiom renderings.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> logicalRenderings) {
    }
}
