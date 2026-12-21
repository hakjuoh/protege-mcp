package io.github.hakjuoh.protege_mcp.server;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** Shared cryptographically random URL-safe token/nonce generator backed by a single {@link SecureRandom}. */
public final class SecureTokens {

    public static final int DEFAULT_TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private SecureTokens() {
    }

    /** Mint a 256-bit (32-byte) URL-safe base64 token without padding. */
    public static String mint() {
        return mint(DEFAULT_TOKEN_BYTES);
    }

    /** Mint an {@code n}-byte URL-safe base64 token without padding. */
    public static String mint(int byteLength) {
        if (byteLength <= 0) {
            throw new IllegalArgumentException("byteLength must be positive");
        }
        byte[] bytes = new byte[byteLength];
        try {
            RANDOM.nextBytes(bytes);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
