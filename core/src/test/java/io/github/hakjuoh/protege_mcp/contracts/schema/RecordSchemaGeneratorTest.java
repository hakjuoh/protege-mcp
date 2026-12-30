package io.github.hakjuoh.protege_mcp.contracts.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;

class RecordSchemaGeneratorTest {

    // Arbitrary caller-defined view hierarchy (proves zero coupling to any fixed enum).
    interface BaseView {}
    interface ExtendedView extends BaseView {}
    interface AdminView extends ExtendedView {}

    enum WireMode {
        @JsonProperty("fast_mode")
        FAST,
        EXACT
    }

    enum CustomValueEnum {
        ASSERTED("asserted"),
        ENTAILED("entailed");

        private final String wire;

        CustomValueEnum(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    record CursorPage(
            @Param(min = 1, max = 200, description = "Max items per page.") Integer limit,
            @Param(minLength = 1, maxLength = 512, description = "Opaque cursor.") String cursor) {
    }

    record OptionalPolicy(
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional policy path.")
            String policyPath) {
    }

    record ViewAndUnwrappedInput(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Target id.")
            String id,

            @JsonView(ExtendedView.class)
            @JsonUnwrapped
            OptionalPolicy policy,

            @JsonView(AdminView.class)
            @JsonProperty("force_reset")
            @Param(constBoolean = Param.BooleanConst.TRUE, description = "Admin reset flag.")
            Boolean forceReset,

            @JsonUnwrapped
            CursorPage page) {
    }

    sealed interface Target permits TargetById, TargetByPath {}

    record TargetById(
            @Param(required = true, constString = "id") String kind,
            @Param(required = true, minLength = 1, maxLength = 64) String id) implements Target {
    }

    record TargetByPath(
            @Param(required = true, constString = "path") String kind,
            @Param(required = true, minLength = 1, maxLength = 4096) String path) implements Target {
    }

    record RichInput(
            @Param(required = true, pattern = "^[a-z_]+$", minLength = 1, maxLength = 32)
            String slug,
            @Param(minNumber = 0.0, maxNumber = 1.0, defaultValue = "0.5")
            Double threshold,
            @Param(nullable = true, minLength = 0, maxLength = 256, description = "Optional note.")
            String note,
            @Param(required = true)
            WireMode mode,
            CustomValueEnum graph,
            @Param(minItems = 1, maxItems = 10, uniqueItems = true)
            @Items(minLength = 1, maxLength = 128)
            List<String> tags,
            @Param(maxProperties = 32)
            @Items(minLength = 1, maxLength = 512)
            Map<String, String> labels,
            @Param(required = true)
            Target target) {
    }

    record CyclicA(CyclicB b) {}
    record CyclicB(CyclicA a) {}
    record DuplicateProp(
            @JsonProperty("same") String first,
            @JsonProperty("same") String second) {
    }
    record BadMapKey(Map<Integer, String> entries) {}
    record BadUnwrap(@JsonUnwrapped String notARecord) {}

    @Test
    @SuppressWarnings("unchecked")
    void generatesRichSchemaPassingValidator() {
        Map<String, Object> schema = RecordSchemaGenerator.objectSchema(RichInput.class);
        ToolSchemaValidator.validateInput(schema, "rich_input");

        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        assertEquals(List.of("slug", "mode", "target"), schema.get("required"));
        assertEquals(false, schema.get("additionalProperties"));

        Map<String, Object> slug = (Map<String, Object>) props.get("slug");
        assertEquals("^[a-z_]+$", slug.get("pattern"));
        assertEquals(1, slug.get("minLength"));
        assertEquals(32, slug.get("maxLength"));

        Map<String, Object> threshold = (Map<String, Object>) props.get("threshold");
        assertEquals("number", threshold.get("type"));
        assertEquals(0.0, threshold.get("minimum"));
        assertEquals(1.0, threshold.get("maximum"));
        assertEquals(0.5, threshold.get("default"));

        Map<String, Object> note = (Map<String, Object>) props.get("note");
        assertEquals("Optional note.", note.get("description"));
        List<Map<String, Object>> noteAnyOf = (List<Map<String, Object>>) note.get("anyOf");
        assertEquals(2, noteAnyOf.size());
        assertEquals("string", noteAnyOf.get(0).get("type"));
        assertEquals("null", noteAnyOf.get(1).get("type"));

        Map<String, Object> mode = (Map<String, Object>) props.get("mode");
        assertEquals(List.of("fast_mode", "EXACT"), mode.get("enum"));

        Map<String, Object> graph = (Map<String, Object>) props.get("graph");
        assertEquals(List.of("asserted", "entailed"), graph.get("enum"));

        Map<String, Object> tags = (Map<String, Object>) props.get("tags");
        assertEquals(1, tags.get("minItems"));
        assertEquals(10, tags.get("maxItems"));
        assertEquals(true, tags.get("uniqueItems"));
        assertEquals(Map.of("type", "string", "minLength", 1, "maxLength", 128), tags.get("items"));

        Map<String, Object> labels = (Map<String, Object>) props.get("labels");
        assertEquals(32, labels.get("maxProperties"));
        assertEquals(Map.of("type", "string", "minLength", 1, "maxLength", 512),
                labels.get("additionalProperties"));

        Map<String, Object> target = (Map<String, Object>) props.get("target");
        List<Map<String, Object>> variants = (List<Map<String, Object>>) target.get("anyOf");
        assertEquals(2, variants.size());

        // Generated schema is immutable.
        assertThrows(UnsupportedOperationException.class, () -> schema.put("extra", true));
        assertThrows(UnsupportedOperationException.class, () -> props.put("extra", Map.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filtersByJsonViewHierarchyAndFlattensJsonUnwrappedGroups() {
        Map<String, Object> base = RecordSchemaGenerator.objectSchema(
                ViewAndUnwrappedInput.class, BaseView.class);
        Map<String, Object> baseProps = (Map<String, Object>) base.get("properties");
        assertEquals(List.of("id", "limit", "cursor"), List.copyOf(baseProps.keySet()));
        assertFalse(baseProps.containsKey("policy_path"));
        assertFalse(baseProps.containsKey("force_reset"));
        ToolSchemaValidator.validateInput(base, "base_view");

        Map<String, Object> extended = RecordSchemaGenerator.objectSchema(
                ViewAndUnwrappedInput.class, ExtendedView.class);
        Map<String, Object> extProps = (Map<String, Object>) extended.get("properties");
        assertEquals(List.of("id", "policy_path", "limit", "cursor"), List.copyOf(extProps.keySet()));
        assertFalse(extProps.containsKey("force_reset"));
        ToolSchemaValidator.validateInput(extended, "extended_view");

        Map<String, Object> admin = RecordSchemaGenerator.objectSchema(
                ViewAndUnwrappedInput.class, AdminView.class);
        Map<String, Object> adminProps = (Map<String, Object>) admin.get("properties");
        assertEquals(List.of("id", "policy_path", "force_reset", "limit", "cursor"),
                List.copyOf(adminProps.keySet()));
        assertEquals(true, ((Map<String, Object>) adminProps.get("force_reset")).get("const"));
        ToolSchemaValidator.validateInput(admin, "admin_view");

        // Null activeView includes every component (Jackson default view inclusion semantics).
        Map<String, Object> all = RecordSchemaGenerator.objectSchema(ViewAndUnwrappedInput.class);
        assertEquals(adminProps.keySet(), ((Map<String, Object>) all.get("properties")).keySet());
    }

    @Test
    @SuppressWarnings("unchecked")
    void omitsDescriptionsWhenDisabledInOptions() {
        Map<String, Object> withDesc = RecordSchemaGenerator.objectSchema(
                RichInput.class, RecordSchemaGenerator.Options.DEFAULT);
        Map<String, Object> withoutDesc = RecordSchemaGenerator.objectSchema(
                RichInput.class, RecordSchemaGenerator.Options.withoutDescriptions(null));

        Map<String, Object> withProps = (Map<String, Object>) withDesc.get("properties");
        Map<String, Object> withoutProps = (Map<String, Object>) withoutDesc.get("properties");
        assertTrue(((Map<String, Object>) withProps.get("note")).containsKey("description"));
        assertFalse(((Map<String, Object>) withoutProps.get("note")).containsKey("description"));
        assertEquals(withProps.keySet(), withoutProps.keySet());
        ToolSchemaValidator.validateInput(withoutDesc, "rich_input_without_desc");
    }

    @Test
    void rejectsInvalidRecordSchemasFailClosed() {
        assertThrows(IllegalArgumentException.class,
                () -> RecordSchemaGenerator.objectSchema(String.class));
        assertThrows(IllegalArgumentException.class,
                () -> RecordSchemaGenerator.objectSchema(CyclicA.class));
        assertThrows(IllegalArgumentException.class,
                () -> RecordSchemaGenerator.objectSchema(DuplicateProp.class));
        assertThrows(IllegalArgumentException.class,
                () -> RecordSchemaGenerator.objectSchema(BadMapKey.class));
        assertThrows(IllegalArgumentException.class,
                () -> RecordSchemaGenerator.objectSchema(BadUnwrap.class));
    }

    @OpenObject
    record OpenEntity(
            @JsonProperty("@id")
            @Param(required = true, minLength = 1, maxLength = 256)
            String id) {
    }

    record PolymorphicInput(
            @Param(anyOf = {Boolean.class, CursorPage.class}, description = "Bool or page.")
            Object mode,
            @Param(anyOf = {String.class, List.class}, minLength = 1, maxLength = 64, maxItems = 8)
            @Items(minLength = 1, maxLength = 32)
            Object keywords,
            @Param(openJsonValue = true)
            Object arbitrary,
            @Param(maxItems = 16)
            @Items(anyOf = {String.class, OpenEntity.class}, minLength = 1, maxLength = 128)
            List<Object> entries) {
    }

    static final class AddConstContainsCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> copy = new java.util.LinkedHashMap<>(generated);
            copy.put("minItems", 1);
            return copy;
        }
    }

    record TypedJsonOutput(
            @Param(required = true, jsonDepth = 2, description = "Bounded JSON object.")
            Map<String, Object> metadata,
            @Param(required = true, maxItems = 16, description = "Bounded JSON items.")
            @Items(jsonDepth = 1)
            List<Object> context,
            @Param(required = true, maxItems = 16, description = "Bounded list of objects.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> rows,
            @Param(required = true, description = "Customized list.")
            @Items(minLength = 1, maxLength = 32)
            @SchemaCustomizer.Use(AddConstContainsCustomizer.class)
            List<String> tags) {
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportsAnyOfOpenObjectJsonDepthAndSchemaCustomizer() {
        Map<String, Object> inputSchema = RecordSchemaGenerator.objectSchema(PolymorphicInput.class);
        ToolSchemaValidator.validateInput(inputSchema, "poly_input");
        Map<String, Object> inProps = (Map<String, Object>) inputSchema.get("properties");
        assertEquals(2, ((List<?>) ((Map<String, Object>) inProps.get("mode")).get("anyOf")).size());
        assertEquals(2, ((List<?>) ((Map<String, Object>) inProps.get("keywords")).get("anyOf")).size());
        assertEquals(6, ((List<?>) ((Map<String, Object>) inProps.get("arbitrary")).get("anyOf")).size());
        Map<String, Object> openSchema = RecordSchemaGenerator.objectSchema(OpenEntity.class);
        assertEquals(true, openSchema.get("additionalProperties"));

        Map<String, Object> outputSchema = RecordSchemaGenerator.objectSchema(TypedJsonOutput.class);
        ToolSchemaValidator.validateTypedOutput(outputSchema, "typed_json_output");
        Map<String, Object> outProps = (Map<String, Object>) outputSchema.get("properties");
        assertEquals(1, ((Map<String, Object>) outProps.get("tags")).get("minItems"));
    }
}
