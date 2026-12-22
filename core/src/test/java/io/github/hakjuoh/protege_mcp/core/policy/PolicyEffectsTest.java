package io.github.hakjuoh.protege_mcp.core.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PolicyEffectsTest {

    @Test
    @SuppressWarnings("unchecked")
    void omitsFieldWhenEmptyAndEmitsPerEntryReasons() {
        Map<String, Object> emptyTarget = new LinkedHashMap<>();
        PolicyEffects.builder().putInto(emptyTarget);
        assertFalse(emptyTarget.containsKey(PolicyEffects.FIELD));

        Map<String, Object> target = new LinkedHashMap<>();
        PolicyEffects.Builder builder = PolicyEffects.builder();
        PolicyEffects.recordStructural(builder,
                List.of("redundant_subclass_axiom", "missing_label"),
                Map.of("redundant_subclass_axiom", "Intentional asserted hierarchy for browsing"),
                Map.of("asymmetric_inverse_property", "error"));
        PolicyEffects.recordGovernanceWaivers(builder, List.of(
                Map.of("stage", "governance",
                        "details", Map.of("checks", List.of(
                                Map.of("id", "missing_definition",
                                        "waivers", List.of(Map.of(
                                                "rule_id", "missing_definition",
                                                "focus_iri", "https://example.org/A",
                                                "reason", "Legacy imported term pending curation"))))))));
        builder.putInto(target);

        assertTrue(target.containsKey(PolicyEffects.FIELD));
        List<Map<String, Object>> effects = (List<Map<String, Object>>) target.get(PolicyEffects.FIELD);
        assertEquals(4, effects.size());

        assertEquals("validation.structural.disabled", effects.get(0).get("rule"));
        assertEquals(PolicyEffects.EFFECT_SKIPPED, effects.get(0).get("effect"));
        assertEquals(List.of("redundant_subclass_axiom"), effects.get(0).get("items"));
        assertEquals("Intentional asserted hierarchy for browsing", effects.get(0).get("reason"));

        assertEquals("validation.structural.disabled", effects.get(1).get("rule"));
        assertEquals(PolicyEffects.EFFECT_SKIPPED, effects.get(1).get("effect"));
        assertEquals(List.of("missing_label"), effects.get(1).get("items"));
        assertEquals(PolicyEffects.DEFAULT_DISABLED_REASON, effects.get(1).get("reason"));

        assertEquals("validation.structural.severity_overrides", effects.get(2).get("rule"));
        assertEquals(PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN, effects.get(2).get("effect"));
        assertEquals(List.of("asymmetric_inverse_property=error"), effects.get(2).get("items"));
        assertEquals(PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON, effects.get(2).get("reason"));

        assertEquals("validation.waivers", effects.get(3).get("rule"));
        assertEquals(PolicyEffects.EFFECT_WAIVED, effects.get(3).get("effect"));
        assertEquals(List.of("missing_definition:https://example.org/A"), effects.get(3).get("items"));
        assertEquals("Legacy imported term pending curation", effects.get(3).get("reason"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void outputSchemaIncludesDescriptionsOnEveryField() {
        Map<String, Object> schema = PolicyEffects.outputSchema();
        assertTrue(schema.get("description") instanceof String s && !s.isBlank());
        Map<String, Object> entry = (Map<String, Object>) schema.get("items");
        assertNotNull(entry);
        assertTrue(entry.get("description") instanceof String s && !s.isBlank());
        Map<String, Object> props = (Map<String, Object>) entry.get("properties");
        for (String key : List.of("rule", "effect", "items", "reason")) {
            Map<String, Object> prop = (Map<String, Object>) props.get(key);
            assertNotNull(prop, "Missing schema property: " + key);
            assertTrue(prop.get("description") instanceof String s && !s.isBlank(),
                    "Schema property must carry a non-blank description: " + key);
        }
    }
}
