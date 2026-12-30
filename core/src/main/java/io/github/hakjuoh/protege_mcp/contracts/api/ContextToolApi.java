package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.api.ReadToolApi.EntityRefOutput;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for model-friendly ontology orientation and entity
 * context cards ({@code get_ontology_context}, {@code get_entity_context}).
 */
public interface ContextToolApi {

    @McpTool(
            tool = BuiltInTool.GET_ONTOLOGY_CONTEXT,
            title = "Get Ontology Context",
            description = "Orientation overview of the active ontology in one call: id, signature "
                    + "counts, imports, ontology annotations, the asserted root classes (direct "
                    + "children of owl:Thing), sampled object/data properties, the reasoner state, "
                    + "and the prefix map. Use this first, then get_entity_context to drill into "
                    + "a term.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetOntologyContextOutput getOntologyContext(GetOntologyContextInput input);

    @McpTool(
            tool = BuiltInTool.GET_ENTITY_CONTEXT,
            title = "Get Entity Context",
            description = "An 'entity card' for one term in a single call: its type(s), "
                    + "labels/annotations, whether it is deprecated, and its asserted "
                    + "neighbourhood — for a class: super/sub/equivalent/disjoint classes and "
                    + "asserted instances; for a property: domains, ranges, super/sub properties, "
                    + "inverses and characteristics; for an individual: types and property "
                    + "assertions. Resolves an IRI or display name; if the name is punned across "
                    + "several entity types, every match gets its own card. Asserted structure only.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetEntityContextOutput getEntityContext(GetEntityContextInput input);

    // ---- Inputs ----

    record GetOntologyContextInput(
            @Param(description = "Max items per sampled list — roots, properties (default 50).")
            Integer limit) {
    }

    record GetEntityContextInput(
            @Param(description = "Entity IRI or display name. Pass either 'entity' or 'entities', not both.")
            String entity,

            @Param(minItems = 1, maxItems = 64,
                    description = "Batch entity IRIs or display names (1..64; mutually exclusive with 'entity').")
            List<String> entities,

            @JsonProperty("include_imports")
            @Param(description = "Include the imports closure (default true).")
            Boolean includeImports,

            @Param(min = 0, description = "Max items per neighbourhood list (default 50).")
            Integer limit,

            @JsonProperty("include_siblings")
            @Param(description = "Include sibling classes sharing an asserted direct superclass (default false).")
            Boolean includeSiblings,

            @Param(min = 1, max = 2, description = "Neighbourhood traversal depth: 1 (default) or 2.")
            Integer depth,

            @JsonProperty("max_nodes")
            @Param(min = 1, max = 200, description = "Maximum nodes in depth=2 neighbourhood (default 64, max 200).")
            Integer maxNodes,

            @JsonProperty("max_edges")
            @Param(min = 1, max = 500, description = "Maximum edges in depth=2 neighbourhood (default 128, max 500).")
            Integer maxEdges,

            @JsonProperty("include_inferred")
            @Param(description = "Include bounded inferred superclasses/equivalents/types when classified.")
            Boolean includeInferred,

            @JsonProperty("include_visual_metadata")
            @Param(description = "Include hierarchy_depth, child_count, property edges, and cluster_roots (default false).")
            Boolean includeVisualMetadata,

            @JsonProperty("include_logical_renderings")
            @Param(description = "Include deterministic Manchester, semi-formal, and FOL axiom renderings (default false).")
            Boolean includeLogicalRenderings,

            @JsonProperty("fol_style")
            @Param(enumValues = {"quantified", "definition_body"},
                    description = "FOL style when include_logical_renderings=true: quantified (default) or definition_body.")
            String folStyle) {
    }

    // ---- Outputs ----

    record ActiveOntologyHeaderOutput(
            @JsonProperty("ontology_iri")
            @Param(required = true, nullable = true, description = "Ontology IRI, or null if anonymous.")
            String ontologyIri,
            @JsonProperty("version_iri")
            @Param(required = true, nullable = true, description = "Ontology version IRI, or null.")
            String versionIri,
            @Param(required = true, description = "True when the ontology has no IRI.")
            boolean anonymous,
            @JsonProperty("document_path")
            @Param(required = true, nullable = true, description = "Local file path backing the ontology, or null.")
            String documentPath,
            @JsonProperty("saved_to_disk")
            @Param(required = true, description = "True when document_path exists on disk.")
            boolean savedToDisk) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NestedOntologyAnnotationLeafOutput(
            @Param(required = true, description = "Rendered annotation property display name.")
            String property,
            @JsonProperty("property_iri")
            @Param(required = true, description = "Absolute IRI of the annotation property.")
            String propertyIri,
            @Param(description = "Literal value of the annotation.")
            String value,
            @JsonProperty("value_iri")
            @Param(description = "IRI value of the annotation.")
            String valueIri,
            @Param(description = "BCP-47 language tag of the literal.")
            String lang,
            @Param(description = "Datatype IRI of the literal.")
            String datatype) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NestedOntologyAnnotationOutput(
            @Param(required = true, description = "Rendered annotation property display name.")
            String property,
            @JsonProperty("property_iri")
            @Param(required = true, description = "Absolute IRI of the annotation property.")
            String propertyIri,
            @Param(description = "Literal value of the annotation.")
            String value,
            @JsonProperty("value_iri")
            @Param(description = "IRI value of the annotation.")
            String valueIri,
            @Param(description = "BCP-47 language tag of the literal.")
            String lang,
            @Param(description = "Datatype IRI of the literal.")
            String datatype,
            @Param(maxItems = 64, description = "Optional nested annotations on this annotation.")
            List<NestedOntologyAnnotationLeafOutput> annotations) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OntologyAnnotationOutput(
            @Param(required = true, description = "Rendered annotation property display name.")
            String property,
            @JsonProperty("property_iri")
            @Param(required = true, description = "Absolute IRI of the annotation property.")
            String propertyIri,
            @Param(description = "Literal value of the annotation.")
            String value,
            @JsonProperty("value_iri")
            @Param(description = "IRI value of the annotation.")
            String valueIri,
            @Param(description = "BCP-47 language tag of the literal.")
            String lang,
            @Param(description = "Datatype IRI of the literal.")
            String datatype,
            @Param(maxItems = 64, description = "Optional nested annotations on this annotation.")
            List<NestedOntologyAnnotationOutput> annotations) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SampledEntityListOutput(
            @Param(required = true, description = "Total matching entities before truncation.")
            int count,
            @Param(required = true, description = "Sampled entity descriptors.")
            List<EntityRefOutput> items,
            @Param(description = "Count of remaining entities omitted beyond limit.")
            Integer truncated) {
    }

    record GetOntologyContextOutput(
            @JsonProperty("active_ontology")
            @Param(required = true, description = "Active ontology identity and document metadata.")
            ActiveOntologyHeaderOutput activeOntology,
            @Param(required = true, description = "Axiom and entity signature counts.")
            Map<String, Integer> counts,
            @Param(required = true, description = "Direct owl:imports IRIs declared by the active ontology.")
            List<String> imports,
            @JsonProperty("ontology_annotations")
            @Param(required = true, description = "Ontology header annotations.")
            List<OntologyAnnotationOutput> ontologyAnnotations,
            @JsonProperty("root_classes")
            @Param(required = true, description = "Sampled asserted root classes directly under owl:Thing.")
            SampledEntityListOutput rootClasses,
            @JsonProperty("object_properties")
            @Param(required = true, description = "Sampled object properties in signature.")
            SampledEntityListOutput objectProperties,
            @JsonProperty("data_properties")
            @Param(required = true, description = "Sampled data properties in signature.")
            SampledEntityListOutput dataProperties,
            @Param(required = true, jsonDepth = 3, description = "Current reasoner selection and classification status.")
            Map<String, Object> reasoner,
            @Param(required = true, description = "Declared prefix-to-namespace map.")
            Map<String, String> prefixes,
            @JsonProperty("write_protection")
            @Param(required = true, description = "Effective server write mode ('writable' or 'read-only').")
            String writeProtection,
            @Param(required = true, description = "Orientation note.")
            String note) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetEntityContextOutput(
            @Param(description = "Queried entity reference when single 'entity' mode was used.")
            String query,
            @Param(required = true, description = "Number of entity cards returned.")
            int count,
            @JsonProperty("include_imports")
            @Param(required = true, description = "Whether imports closure axioms were included.")
            boolean includeImports,
            @Param(description = "Optional disambiguation note when multiple puns matched.")
            String note,
            @Param(required = true, description = "Structured entity context cards.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> entities,
            @JsonProperty("not_found")
            @Param(description = "Requested batch entity references not found in scope.")
            List<String> notFound) {
    }
}
