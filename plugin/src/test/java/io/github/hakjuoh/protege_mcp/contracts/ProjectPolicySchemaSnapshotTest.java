package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.security.MessageDigest;

import org.junit.jupiter.api.Test;

/** Immutable hash of the public policy schema; update deliberately with a reviewed schema change. */
class ProjectPolicySchemaSnapshotTest {

    @Test
    void policySchemaMatchesTheReviewedBaseline() throws Exception {
        assertEquals("b24f0c8d42bd7a85d00de81d987f1ff139335d2aa151bc3d20cec606c602d6ad", digest("/schema/project-policy.schema.json"));
    }

    private static String digest(String resource) throws Exception {
        try (InputStream input = ProjectPolicySchemaSnapshotTest.class.getResourceAsStream(resource)) {
            assertNotNull(input, () -> "missing schema resource " + resource);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.readAllBytes());
            StringBuilder out = new StringBuilder(64);
            for (byte value : hash) {
                out.append(Character.forDigit((value >>> 4) & 0xf, 16));
                out.append(Character.forDigit(value & 0xf, 16));
            }
            return out.toString();
        }
    }
}
