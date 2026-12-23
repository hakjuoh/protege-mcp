package io.github.hakjuoh.protege_mcp.external;

import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Shared continuation-cursor codec ({@code v1.<position>.<request-digest>.<packed-seen-digests>}). */
record ProviderCursor(int position, String requestDigest, Set<String> seen) {

    static final int DIGEST_BYTES = 32;
    static final int MAX_POSITION = 1_000_000;

    static ProviderCursor decode(String value, ProviderSearchRequest request, String profile,
            int minPosition, String providerLabel) throws ProviderFailure {
        String expectedRequest = ProviderRequestIdentity.digest(request, profile);
        if (value == null) return new ProviderCursor(minPosition, expectedRequest, Set.of());
        try {
            String[] parts = value.split("\\.", -1);
            if (parts.length != 4 || !parts[0].equals("v1")) throw new IllegalArgumentException();
            int position = Integer.parseInt(parts[1]);
            if (position < minPosition || position > MAX_POSITION) {
                throw new IllegalArgumentException();
            }
            byte[] requestBytes = Base64.getUrlDecoder().decode(parts[2]);
            if (requestBytes.length != DIGEST_BYTES
                    || !hex(requestBytes, 0, requestBytes.length).equals(expectedRequest)) {
                throw new IllegalArgumentException();
            }
            byte[] packed = parts[3].isEmpty() ? new byte[0]
                    : Base64.getUrlDecoder().decode(parts[3]);
            if (packed.length % DIGEST_BYTES != 0) throw new IllegalArgumentException();
            Set<String> seen = new LinkedHashSet<>();
            for (int offset = 0; offset < packed.length; offset += DIGEST_BYTES) {
                seen.add(hex(packed, offset, DIGEST_BYTES));
            }
            if (seen.size() * DIGEST_BYTES != packed.length) throw new IllegalArgumentException();
            return new ProviderCursor(position, expectedRequest, Set.copyOf(seen));
        } catch (RuntimeException invalid) {
            throw new ProviderFailure("provider_cursor_invalid",
                    providerLabel + " continuation is invalid", false);
        }
    }

    static String encode(int position, String requestDigest, Set<String> seen,
            String providerLabel) throws ProviderFailure {
        if (position > MAX_POSITION) {
            throw new ProviderFailure("provider_cursor_quota_exceeded",
                    providerLabel + " continuation exceeds the supported result window", false);
        }
        List<String> ordered = seen.stream().sorted(Comparator.naturalOrder()).toList();
        byte[] packed = new byte[Math.multiplyExact(ordered.size(), DIGEST_BYTES)];
        int offset = 0;
        for (String digest : ordered) {
            byte[] bytes = fromHex(digest);
            System.arraycopy(bytes, 0, packed, offset, bytes.length);
            offset += bytes.length;
        }
        String value = "v1." + position + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(fromHex(requestDigest))
                + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
        if (value.codePointCount(0, value.length())
                > ProviderSearchRequest.MAX_CONTINUATION_LENGTH) {
            throw new ProviderFailure("provider_cursor_quota_exceeded",
                    providerLabel + " continuation exceeds the bounded cursor state", false);
        }
        return value;
    }

    static String termDigest(String ontology, String iri) {
        return ProviderRequestIdentity.digest(List.of(ontology, iri));
    }

    private static byte[] fromHex(String value) {
        if (value == null || value.length() != DIGEST_BYTES * 2) {
            throw new IllegalArgumentException("invalid digest");
        }
        byte[] result = new byte[DIGEST_BYTES];
        for (int index = 0; index < value.length(); index += 2) {
            result[index / 2] = (byte) Integer.parseInt(value.substring(index, index + 2), 16);
        }
        return result;
    }

    private static String hex(byte[] value, int offset, int length) {
        StringBuilder result = new StringBuilder(length * 2);
        for (int index = offset; index < offset + length; index++) {
            int unsigned = value[index] & 0xff;
            result.append(Character.forDigit(unsigned >>> 4, 16));
            result.append(Character.forDigit(unsigned & 0x0f, 16));
        }
        return result.toString();
    }
}
