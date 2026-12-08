package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.security.MessageDigest;

import org.junit.jupiter.api.Test;

/** Immutable hashes for the public policy schemas shipped with the 0.8 contract baseline. */
class ProjectPolicySchemaSnapshotTest {

    @Test
    void versionOneSchemaRemainsByteForByteCompatible() throws Exception {
        assertEquals("487bad09090764763949fddd0d439a1af433154891d0e62ff3d3fa5ca3fb11e8",
                digest("/schema/project-policy-v1.schema.json"));
    }

    @Test
    void versionTwoSchemaMatchesTheReviewedBaseline() throws Exception {
        assertEquals("b225e7e9160414ece353ed4848168b5e901ed1e1e7452fa4272afeaa91809507",
                digest("/schema/project-policy-v2.schema.json"));
    }

    @Test
    void versionThreeSchemaMatchesTheReviewedWorkspaceBaseline() throws Exception {
        assertEquals("e27271ee8c9f6597fed6eefdffba2dbefd9b26d2749a16e65a12e0b8578a5292",
                digest("/schema/project-policy-v3.schema.json"));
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
