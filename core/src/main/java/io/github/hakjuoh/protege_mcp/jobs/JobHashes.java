package io.github.hakjuoh.protege_mcp.jobs;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

import io.github.hakjuoh.protege_mcp.contracts.Digests;

/** Length-delimited SHA-256 identities and deterministic set helpers used by job contracts. */
public final class JobHashes {
    private JobHashes() {
    }

    public static String digest(String... values) {
        String[] inputs = values == null ? new String[] { null } : values;
        MessageDigest digest = Digests.newSha256();
        for (String value : inputs) {
            byte[] bytes = (value == null ? "<absent>" : value)
                    .getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
            digest.update(bytes);
        }
        return "sha256:" + Digests.hex(digest.digest());
    }

    public static String digest(byte[] bytes) {
        return "sha256:" + Digests.sha256Hex(bytes);
    }

    static String requireDigest(String value, String field) {
        if (value == null || !value.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a lowercase SHA-256 digest");
        }
        return value;
    }

    static <T extends Comparable<? super T>> Set<T> immutableSortedSet(
            Collection<? extends T> values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(new TreeSet<>(values)));
    }
}
