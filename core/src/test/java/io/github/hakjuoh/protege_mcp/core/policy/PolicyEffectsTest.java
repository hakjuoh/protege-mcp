package io.github.hakjuoh.protege_mcp.core.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PolicyEffectsTest {

    @Test
    void omitsFieldWhenEmptyAndDeduplicatesRecordedEffects() {
        Map<String, Object> emptyTarget = new LinkedHashMap<>();
        PolicyEffects.builder().putInto(emptyTarget);
        assertFalse(emptyTarget.containsKey(PolicyEffects.FIELD));

        Map<String, Object> target = new LinkedHashMap<>();
        PolicyEffects.Builder builder = PolicyEffects.builder();
        PolicyEffects.recordStructural(builder,
                List.of("redundant_subclass_axiom", "redundant_subclass_axiom"),
                Map.of("asymmetric_inverse_property", "error"));
        PolicyEffects.recordGovernanceWaivers(builder, List.of(
                Map.of("stage", "governance",
                        "details", Map.of("checks", List.of(
                                Map.of("id", "missing_definition",
                                        "waivers", List.of(Map.of(
                                                "rule_id", "missing_definition",
                                                "focus_iri", "https://example.org/A"))))))));
        builder.putInto(target);

        assertTrue(target.containsKey(PolicyEffects.FIELD));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> effects = (List<Map<String, Object>>) target.get(PolicyEffects.FIELD);
        assertEquals(3, effects.size());
        assertEquals("validation.structural.disabled", effects.get(0).get("rule"));
        assertEquals(PolicyEffects.EFFECT_SKIPPED, effects.get(0).get("effect"));
        assertEquals(List.of("redundant_subclass_axiom"), effects.get(0).get("items"));
        assertEquals("validation.structural.severity_overrides", effects.get(1).get("rule"));
        assertEquals(PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN, effects.get(1).get("effect"));
        assertEquals(List.of("asymmetric_inverse_property=error"), effects.get(1).get("items"));
        assertEquals("validation.waivers", effects.get(2).get("rule"));
        assertEquals(PolicyEffects.EFFECT_WAIVED, effects.get(2).get("effect"));
        assertEquals(List.of("missing_definition:https://example.org/A"), effects.get(2).get("items"));
    }
}
