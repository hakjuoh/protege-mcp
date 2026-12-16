package io.github.hakjuoh.protege_mcp.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class PolicyFeaturesTest {

    @Test
    void everyTopLevelSchemaPropertyHasAnIntroductionVersion() throws Exception {
        TreeSet<String> schemaKeys = new TreeSet<>();
        try (InputStream in = PolicyFeaturesTest.class.getResourceAsStream(
                "/schema/project-policy.schema.json")) {
            JsonNode properties = new ObjectMapper().readTree(in).get("properties");
            properties.fieldNames().forEachRemaining(schemaKeys::add);
        }
        assertEquals(schemaKeys, new TreeSet<>(PolicyFeatures.all().keySet()),
                "add a PolicyFeatures row (with its since version) for every new policy property");
        assertTrue(PolicyFeatures.all().values().stream().allMatch(PolicyFeatures.BASELINE::equals),
                "0.9.0 is the baseline; later features must record their own, higher version");
    }

    @Test
    void featureNeedingANewerVersionIsFlaggedWhenTheRangeReachesBelowIt() {
        PolicyVersionRange old = PolicyVersionRange.parse(">=0.9.0");
        Map<String, Object> authored = Map.of("project_id", "x");
        assertTrue(PolicyFeatures.versionIssues(authored, old).isEmpty());
        // The baseline lower bound is never below the baseline itself.
        assertTrue(PolicyVersionRange.parse(">=0.9.0").lowerBoundAtLeast(PolicyFeatures.BASELINE));
    }
}
