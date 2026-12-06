package io.github.hakjuoh.protege_mcp.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class AllowlistedClientRedirectsTest {

    @Test
    void loadsPackagedResourceWithExpectedClientCallbacks() {
        AllowlistedClientRedirects allowlist = AllowlistedClientRedirects.get();
        assertEquals(6, allowlist.entries().size());
        assertTrue(allowlist.allows("https://antigravity.google/oauth-callback", 4096));
        assertTrue(allowlist.allows("https://vscode.dev/redirect", 4096));
        assertTrue(allowlist.allows("https://insiders.vscode.dev/redirect", 4096));
        assertTrue(allowlist.allows("https://claude.ai/api/mcp/auth_callback", 4096));
        assertTrue(allowlist.allows("https://claude.com/api/mcp/auth_callback", 4096));
        assertTrue(allowlist.allows("cursor://anysphere.cursor-mcp/oauth/callback", 4096));
        assertFalse(allowlist.allows("https://example.com/oauth-callback", 4096));

        assertEquals("Google Antigravity",
                allowlist.clientNameFor("https://antigravity.google/oauth-callback", 4096));
        assertEquals("Visual Studio Code",
                allowlist.clientNameFor("https://vscode.dev/redirect", 4096));
        assertEquals("Cursor",
                allowlist.clientNameFor("cursor://anysphere.cursor-mcp/oauth/callback", 4096));
        assertEquals(null, allowlist.clientNameFor("https://example.com/oauth-callback", 4096));
    }

    @Test
    void parseRejectsUnsupportedVersionOrInsecureEntries() {
        String[] invalidDocs = {
                "{\"version\":2,\"redirects\":[{\"uri\":\"https://antigravity.google/oauth-callback\"}]}",
                "{\"version\":1,\"redirects\":[]}",
                "{\"version\":1,\"redirects\":[{\"uri\":\"http://antigravity.google/oauth-callback\"}]}",
                "{\"version\":1,\"redirects\":[{\"uri\":\"https://antigravity.google:8443/oauth-callback\"}]}",
                "{\"version\":1,\"redirects\":[{\"uri\":\"https://antigravity.google/oauth-callback?x=1\"}]}",
                "{\"version\":1,\"redirects\":[{\"uri\":\"https://antigravity.google/oauth-callback#frag\"}]}",
                "{\"version\":1,\"redirects\":[{\"uri\":\"https://user@antigravity.google/oauth-callback\"}]}"
        };
        for (String doc : invalidDocs) {
            assertThrows(IllegalArgumentException.class,
                    () -> AllowlistedClientRedirects.parse(
                            new ByteArrayInputStream(doc.getBytes(StandardCharsets.UTF_8))),
                    "should reject invalid allowlist document: " + doc);
        }
    }
}
