package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verifies that project policy denials always fail closed without prompting, while policy-permitted
 * missing Assistant capabilities escalate cleanly through {@link InteractivePromptGateway}.
 */
class DirectAccessPolicyEscalationTest {

    @Test
    void policyDenialsNeverPromptGateway(@TempDir Path dir) throws Exception {
        Path projectDir = dir.resolve("proj");
        Files.createDirectories(projectDir.resolve(".protege-mcp"));
        Files.writeString(projectDir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path outside = Files.writeString(dir.resolve("outside.ttl"), "");
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(
                projectDir.resolve(".protege-mcp/project.yaml"),
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "esc", "https://example.org/ont")
                        + "validation:\n  required_stages: [interoperability]\n"
                        + "filesystem:\n  allow_external_paths: false\n"
                        + "network:\n  default: deny\n  allowed_hosts: []\n");

        ToolContext ctx = context(projectDir);
        AtomicInteger prompts = new AtomicInteger();
        ctx.setInteractivePromptGateway(new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return true;
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                prompts.incrementAndGet();
                return WriteDecision.ALLOW_ONCE;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                prompts.incrementAndGet();
                return CapabilityDecision.ALLOW_SESSION;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                prompts.incrementAndGet();
                return new ChoiceResponse(false, null, null, null, "unused");
            }
        });

        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-w1-c1", "Assistant",
                Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                "assistant-grant-1");
        McpSyncServerExchange exchange = exchangeWithPrincipal(assistant);

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(
                ctx, exchange, projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {InetAddress.getByAddress(
                        host, new byte[] {93, (byte) 184, (byte) 216, 34})});

        assertTrue(rules.policy().valid(), () -> rules.policy().issues().toString());
        assertThrows(ToolArgException.class, () -> rules.readPath(outside.toString()));
        assertThrows(ToolArgException.class,
                () -> rules.authorizeNetwork(URI.create("https://example.org/data.ttl"), false));
        assertEquals(0, prompts.get());
        assertTrue(ctx.assistantGrants().listActiveGrants("assistant-w1-c1").isEmpty());
    }

    @Test
    void policyPermittedMissingCapabilitiesEscalateAndAudit(@TempDir Path dir) throws Exception {
        Path projectDir = dir.resolve("proj");
        Files.createDirectories(projectDir.resolve(".protege-mcp"));
        Files.writeString(projectDir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path outside = Files.writeString(dir.resolve("outside.ttl"), "");
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(
                projectDir.resolve(".protege-mcp/project.yaml"),
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "esc2", "https://example.org/ont")
                        + "validation:\n  required_stages: [interoperability]\n"
                        + "filesystem:\n  allow_external_paths: true\n"
                        + "network:\n  default: allow\n  allowed_hosts: [example.org]\n");

        ToolContext ctx = context(projectDir);
        AtomicInteger capPrompts = new AtomicInteger();
        ctx.setInteractivePromptGateway(new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return true;
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                return WriteDecision.ALLOW_ONCE;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                capPrompts.incrementAndGet();
                return Capability.FILESYSTEM_EXTERNAL.value().equals(capability)
                        ? CapabilityDecision.ALLOW_SESSION
                        : CapabilityDecision.ALLOW_ONCE;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                return new ChoiceResponse(false, null, null, null, "unused");
            }
        });

        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-w1-c1", "Assistant",
                Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                "assistant-grant-1");
        McpSyncServerExchange exchange = exchangeWithPrincipal(assistant);

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(
                ctx, exchange, projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {InetAddress.getByAddress(
                        host, new byte[] {93, (byte) 184, (byte) 216, 34})});

        assertTrue(rules.policy().valid(), () -> rules.policy().issues().toString());
        // First external read prompts once -> ALLOW_SESSION caches for subsequent reads.
        Path resolved = rules.readPath(outside.toString());
        assertEquals(outside.toRealPath(), resolved);
        rules.readPath(outside.toString());
        assertEquals(1, capPrompts.get());

        // Network host in allowed_hosts prompts -> ALLOW_ONCE -> second call prompts again.
        rules.authorizeNetwork(URI.create("https://example.org/a.ttl"), false);
        assertEquals(2, capPrompts.get());
        rules.authorizeNetwork(URI.create("https://example.org/b.ttl"), false);
        assertEquals(3, capPrompts.get());

        // Host NOT in allowed_hosts still fails closed without prompting.
        assertThrows(ToolArgException.class,
                () -> rules.authorizeNetwork(URI.create("https://evil.example/c.ttl"), false));
        assertEquals(3, capPrompts.get());

        // ALLOW_ONCE must never leave a grant record in AssistantGrantStore.
        assertTrue(ctx.assistantGrants().listActiveGrants("assistant-w1-c1").stream()
                .noneMatch(g -> io.github.hakjuoh.protege_mcp.core.auth.Capability.NETWORK_ACCESS
                        .value().equals(g.capability())));
    }

    @Test
    void networkDestinationAndRequestDenyCheckedBeforePromptAndSessionGrantAuthorizesImports(
            @TempDir Path dir) throws Exception {
        Path projectDir = dir.resolve("proj");
        Files.createDirectories(projectDir.resolve(".protege-mcp"));
        Files.writeString(projectDir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(
                projectDir.resolve(".protege-mcp/project.yaml"),
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "esc3", "https://example.org/ont")
                        + "validation:\n  required_stages: [interoperability]\n"
                        + "network:\n  default: allow\n  allowed_hosts: [example.org]\n"
                        + "imports:\n  network: allow\n");

        ToolContext ctx = context(projectDir);
        AtomicInteger capPrompts = new AtomicInteger();
        ctx.setInteractivePromptGateway(new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return true;
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                return WriteDecision.DENY;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                capPrompts.incrementAndGet();
                return CapabilityDecision.ALLOW_SESSION;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                return new ChoiceResponse(false, null, null, null, "unused");
            }
        });

        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-w1-c1", "Assistant",
                Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                "assistant-grant-1");
        McpSyncServerExchange exchange = exchangeWithPrincipal(assistant);

        DirectAccessPolicy.Rules loopbackRules = DirectAccessPolicy.resolve(
                ctx, exchange, projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(host, new byte[] {127, 0, 0, 1})});
        assertThrows(ToolArgException.class,
                () -> loopbackRules.authorizeNetwork(URI.create("https://example.org/a.ttl"), false));

        DirectAccessPolicy.Rules imdsRules = DirectAccessPolicy.resolve(
                ctx, exchange, projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(host, new byte[] {(byte) 169, (byte) 254, (byte) 169, (byte) 254})});
        assertThrows(ToolArgException.class,
                () -> imdsRules.authorizeNetwork(URI.create("https://example.org/b.ttl"), false));
        assertEquals(0, capPrompts.get());

        DirectAccessPolicy.Rules publicRules = DirectAccessPolicy.resolve(
                ctx, exchange, projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})});
        // request network=deny must fail closed without prompting.
        ToolArgException reqDenied = assertThrows(ToolArgException.class,
                () -> publicRules.withRequestNetwork("deny")
                        .authorizeNetwork(URI.create("https://example.org/c.ttl"), false));
        assertTrue(reqDenied.getMessage().contains("network=deny"), reqDenied::getMessage);
        assertEquals(0, capPrompts.get());

        // ALLOW_SESSION grants host for both direct load and importNetworkRule().
        publicRules.authorizeNetwork(URI.create("https://example.org/d.ttl"), false);
        assertEquals(1, capPrompts.get());
        DirectAccessPolicy.NetworkRule importRule = publicRules.importNetworkRule();
        assertTrue(importRule.permits(URI.create("https://example.org/imp.ttl")));
        assertEquals(1, importRule.resolveValidatedAddresses(URI.create("https://example.org/imp.ttl")).length);
        assertFalse(importRule.permits(URI.create("https://other.example/imp.ttl")));

        // Fail closed when audit fails: no SESSION grant recorded.
        String oversizedClientId = "assistant-" + "x".repeat(510);
        AuthenticatedPrincipal oversizedAssistant = new AuthenticatedPrincipal(
                1, "assistant:claude", oversizedClientId, "Assistant",
                Set.of(Capability.ONTOLOGY_READ.value(), Capability.FILESYSTEM_PROJECT_READ.value()),
                "assistant-grant-oversized");
        DirectAccessPolicy.Rules brokenAuditRules = DirectAccessPolicy.resolve(
                ctx, exchangeWithPrincipal(oversizedAssistant),
                projectDir.resolve(".protege-mcp/project.yaml").toString())
                .withAddressResolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})});
        assertThrows(IllegalArgumentException.class,
                () -> brokenAuditRules.authorizeNetwork(URI.create("https://example.org/e.ttl"), false));
        assertTrue(ctx.assistantGrants().listActiveGrants(oversizedClientId).isEmpty());
    }

    private static ToolContext context(Path projectDir) throws Exception {
        org.semanticweb.owlapi.model.OWLOntologyManager manager =
                org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        org.semanticweb.owlapi.model.OWLOntology ontology = manager.createOntology(
                org.semanticweb.owlapi.model.IRI.create("https://example.org/ont"));
        manager.setOntologyDocumentIRI(ontology,
                org.semanticweb.owlapi.model.IRI.create(projectDir.resolve("ontology.ttl").toUri()));
        return new ToolContext(
                io.github.hakjuoh.protege_mcp.server.HeadlessAccess.over(
                        FakeModelManager.over(ontology)),
                null);
    }

    private static McpSyncServerExchange exchangeWithPrincipal(AuthenticatedPrincipal principal) {
        io.modelcontextprotocol.common.McpTransportContext transport =
                io.modelcontextprotocol.common.McpTransportContext.create(
                        Map.of(AuthenticatedPrincipal.CONTEXT_KEY, principal));
        return new McpSyncServerExchange(
                new io.modelcontextprotocol.server.McpAsyncServerExchange(
                        "escalation-test-session", null, null, null, transport));
    }
}
