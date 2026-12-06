package io.github.hakjuoh.protege_mcp.broker;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Mutual HMAC-SHA256 authentication and AES-256-GCM payload encryption for the broker's
 * {@code /internal/*} control plane.
 *
 * <p>The raw directory secret is never sent over HTTP. Instead, both sides derive domain-separated
 * 256-bit MAC and encryption keys from it, authenticate every request and response with a
 * timestamp/nonce-bound HMAC tag, and encrypt secret-bearing payloads ({@code /internal/register}
 * and {@code /internal/heartbeat}) under AES-256-GCM.
 */
public final class BrokerInternalAuth {

    public static final String TIMESTAMP_HEADER = "X-Protege-Mcp-Timestamp";
    public static final String NONCE_HEADER = "X-Protege-Mcp-Nonce";
    public static final String AUTH_HEADER = "X-Protege-Mcp-Auth";
    public static final String BROKER_PROOF_HEADER = "X-Protege-Mcp-Broker-Proof";
    public static final String ENCRYPTION_HEADER = "X-Protege-Mcp-Enc";
    public static final String ENCRYPTION_SCHEME = "aes-256-gcm-v1";

    static final long MAX_CLOCK_SKEW_MS = 30_000L;
    static final long NONCE_TTL_MS = 60_000L;
    static final int MAX_NONCES = 4_096;

    private static final int NONCE_BYTES = 24;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private BrokerInternalAuth() {
    }

    public static String newNonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String signRequest(String dirSecret, String method, String path,
            String timestamp, String nonce, byte[] rawBody) {
        String canonical = "req-v1\n" + method + "\n" + path + "\n" + timestamp + "\n" + nonce
                + "\n" + sha256Hex(rawBody);
        return hmacBase64Url(deriveKey(dirSecret, "protege-mcp-internal-mac-v1\0"), canonical);
    }

    public static String signResponse(String dirSecret, int status, String method, String path,
            String timestamp, String nonce, byte[] respBody) {
        String canonical = "resp-v1\n" + status + "\n" + method + "\n" + path + "\n" + timestamp
                + "\n" + nonce + "\n" + sha256Hex(respBody);
        return hmacBase64Url(deriveKey(dirSecret, "protege-mcp-internal-mac-v1\0"), canonical);
    }

    public static boolean verify(String expected, String presented) {
        if (expected == null || presented == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] encryptBody(String dirSecret, String method, String path,
            String timestamp, String nonce, String plaintextUtf8) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKeySpec key = new SecretKeySpec(
                    deriveKey(dirSecret, "protege-mcp-internal-enc-v1\0"), "AES");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(encryptionAad(method, path, timestamp, nonce));
            byte[] ct = cipher.doFinal(plaintextUtf8.getBytes(StandardCharsets.UTF_8));

            ObjectNode envelope = MAPPER.createObjectNode();
            envelope.put("v", 1);
            envelope.put("iv", Base64.getUrlEncoder().withoutPadding().encodeToString(iv));
            envelope.put("ct", Base64.getUrlEncoder().withoutPadding().encodeToString(ct));
            return envelope.toString().getBytes(StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("failed to encrypt broker internal payload", e);
        }
    }

    public static byte[] decryptBody(String dirSecret, String method, String path,
            String timestamp, String nonce, byte[] encryptedEnvelope)
            throws GeneralSecurityException {
        try {
            JsonNode envelope = MAPPER.readTree(encryptedEnvelope);
            if (!envelope.isObject() || envelope.path("v").asInt(-1) != 1) {
                throw new GeneralSecurityException("unsupported encrypted payload envelope");
            }
            String ivB64 = envelope.path("iv").asText("");
            String ctB64 = envelope.path("ct").asText("");
            if (ivB64.isEmpty() || ctB64.isEmpty()) {
                throw new GeneralSecurityException("missing iv or ciphertext");
            }
            byte[] iv = Base64.getUrlDecoder().decode(ivB64);
            byte[] ct = Base64.getUrlDecoder().decode(ctB64);
            if (iv.length != GCM_IV_BYTES) {
                throw new GeneralSecurityException("invalid GCM IV length");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKeySpec key = new SecretKeySpec(
                    deriveKey(dirSecret, "protege-mcp-internal-enc-v1\0"), "AES");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(encryptionAad(method, path, timestamp, nonce));
            return cipher.doFinal(ct);
        } catch (GeneralSecurityException e) {
            throw e;
        } catch (Exception e) {
            throw new GeneralSecurityException("invalid encrypted payload", e);
        }
    }

    private static byte[] encryptionAad(String method, String path, String timestamp, String nonce) {
        return ("enc-v1\n" + method + "\n" + path + "\n" + timestamp + "\n" + nonce)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] deriveKey(String dirSecret, String domainPrefix) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(domainPrefix.getBytes(StandardCharsets.UTF_8));
            md.update(dirSecret.getBytes(StandardCharsets.UTF_8));
            return md.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String hmacBase64Url(byte[] key, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Bounded, thread-safe replay protection cache for {@code /internal/*} nonces. */
    static final class ReplayTracker {
        private final long maxSkewMs;
        private final long nonceTtlMs;
        private final int maxEntries;
        private final Map<String, Long> seen = new LinkedHashMap<>();

        ReplayTracker() {
            this(MAX_CLOCK_SKEW_MS, NONCE_TTL_MS, MAX_NONCES);
        }

        ReplayTracker(long maxSkewMs, long nonceTtlMs, int maxEntries) {
            this.maxSkewMs = maxSkewMs;
            this.nonceTtlMs = nonceTtlMs;
            this.maxEntries = maxEntries;
        }

        synchronized boolean accept(String timestampHeader, String nonce, long nowMillis) {
            if (timestampHeader == null || timestampHeader.isBlank()
                    || nonce == null || nonce.isBlank() || nonce.length() > 128) {
                return false;
            }
            final long ts;
            try {
                ts = Long.parseLong(timestampHeader.trim());
            } catch (NumberFormatException e) {
                return false;
            }
            if (Math.abs(nowMillis - ts) > maxSkewMs) {
                return false;
            }
            Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator();
            while (it.hasNext()) {
                if (nowMillis - it.next().getValue() > nonceTtlMs) {
                    it.remove();
                } else {
                    break;
                }
            }
            if (seen.containsKey(nonce)) {
                return false;
            }
            if (seen.size() >= maxEntries) {
                Iterator<String> oldest = seen.keySet().iterator();
                if (oldest.hasNext()) {
                    oldest.next();
                    oldest.remove();
                }
            }
            seen.put(nonce, nowMillis);
            return true;
        }
    }
}
