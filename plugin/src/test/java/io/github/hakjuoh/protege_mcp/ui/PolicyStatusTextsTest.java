package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

import org.junit.jupiter.api.Test;

import java.util.List;

class PolicyStatusTextsTest {

    @Test
    void warningCountIgnoresNonWarningSeverities(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        java.nio.file.Path root = temp.resolve("project");
        java.nio.file.Path policyPath = root.resolve(".protege-mcp/project.yaml");
        java.nio.file.Path document = root.resolve("nested/ontology.ttl");
        java.nio.file.Files.createDirectories(document.getParent());
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(policyPath,
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "status", "https://example.org/ontology")
                        + "reasoning:\n  reasoner: HermiT\n");
        ProjectPolicy valid = ProjectPolicyLoader.load(null, document);
        org.junit.jupiter.api.Assertions.assertTrue(valid.valid(), () -> valid.issues().toString());

        List<PolicyIssue> mixed = List.of(
                new PolicyIssue("error", "e1", "a", "error message"),
                new PolicyIssue("warning", "w1", "b", "warning message"),
                new PolicyIssue("warning", "w2", "c", "another warning"));

        assertEquals(2, PolicyStatusTexts.warningCount(mixed));
        assertEquals("Warning", PolicyStatusTexts.statusLabel(valid, mixed));
        assertEquals(2, PolicyStatusTexts.statusCount(valid, mixed));
        assertEquals("Warning (2 issues)", PolicyStatusTexts.statusLine(valid, mixed));

        List<PolicyIssue> errorsOnly = List.of(
                new PolicyIssue("error", "e1", "a", "error message"));
        assertEquals(0, PolicyStatusTexts.warningCount(errorsOnly));
        assertEquals("Valid", PolicyStatusTexts.statusLabel(valid, errorsOnly));
        assertEquals(0, PolicyStatusTexts.statusCount(valid, errorsOnly));
        assertEquals("Valid", PolicyStatusTexts.statusLine(valid, errorsOnly));
    }
}
