package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared filename sanitization, ID reservation, and collision-free target-file resolution for
 * {@code robot-sparql-dir} ({@code *.rq}) competency-question stores across both the live Protégé
 * plugin and headless CLI.
 */
public final class RobotCqFiles {

    private static final int MAX_HEADER_SCAN_BYTES = 64 * 1024;

    private RobotCqFiles() {
    }

    /**
     * A filesystem-safe stem derived from a competency-question {@code id} (used to name a
     * {@code .rq} file): keeps ASCII letters, digits, {@code -} and {@code _}; every other
     * character (including path separators, {@code .} and whitespace) becomes {@code _}, runs are
     * collapsed, and leading/trailing underscores are trimmed. A blank or punctuation-only result
     * falls back to {@code "cq"} so the file always has a safe name and can never traverse.
     */
    public static String sanitizeId(String id) {
        if (id == null) {
            return "cq";
        }
        StringBuilder sb = new StringBuilder(id.length());
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            sb.append((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' ? c : '_');
        }
        String s = sb.toString().replaceAll("_+", "_");
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == '_') {
            start++;
        }
        while (end > start && s.charAt(end - 1) == '_') {
            end--;
        }
        s = s.substring(start, end);
        return s.isEmpty() ? "cq" : s;
    }

    /** Strip a trailing {@code .rq} extension (case-insensitive) if present. */
    public static String stripRqExtension(String fileName) {
        if (fileName == null) {
            return "";
        }
        return fileName.toLowerCase(Locale.ROOT).endsWith(".rq")
                ? fileName.substring(0, fileName.length() - 3)
                : fileName;
    }

    /** Deterministically list {@code *.rq} entries directly under {@code dir}. */
    public static List<Path> listRqFiles(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        try (var stream = Files.list(dir)) {
            return stream
                    .filter(p -> p.getFileName() != null
                            && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".rq"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException unreadable) {
            return List.of();
        }
    }

    /**
     * Read the effective CQ id of a {@code .rq} file from its leading {@code # id:} header block,
     * falling back to the filename stem when no header id is present or the file is unreadable.
     */
    public static String readEffectiveId(Path file) {
        String fallback = stripRqExtension(
                file.getFileName() == null ? "" : file.getFileName().toString());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return fallback;
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = in.readNBytes(MAX_HEADER_SCAN_BYTES);
            String text = new String(buf, StandardCharsets.UTF_8);
            String effective = fallback;
            for (String line : text.split("\n", -1)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (!trimmed.startsWith("#")) {
                    break;
                }
                String header = trimmed.substring(1).trim();
                int colon = header.indexOf(':');
                if (colon < 0) {
                    continue;
                }
                String key = header.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                if ("id".equals(key)) {
                    String value = header.substring(colon + 1).trim();
                    if (!value.isEmpty()) {
                        effective = value;
                    }
                }
            }
            return effective;
        } catch (IOException unreadable) {
            return fallback;
        }
    }

    /**
     * Collect every reserved CQ id in {@code dir}: both each {@code .rq} filename stem (so
     * unreadable or malformed files still reserve their name) and any leading {@code # id:} header.
     */
    public static Set<String> existingIds(Path dir) {
        Set<String> ids = new LinkedHashSet<>();
        for (Path file : listRqFiles(dir)) {
            if (file.getFileName() != null) {
                ids.add(stripRqExtension(file.getFileName().toString()));
            }
            String effective = readEffectiveId(file);
            if (!effective.isEmpty()) {
                ids.add(effective);
            }
        }
        return ids;
    }

    /**
     * Resolve the {@code .rq} file to write for {@code id}, honouring "replace by id" without
     * clobbering unrelated files: if an existing {@code .rq} in {@code dir} already carries
     * {@code id} (via its {@code # id:} header or fallback stem), reuse that file in place;
     * otherwise allocate {@code <sanitizeId(id)>.rq}, suffixing {@code -2}, {@code -3}, ... when
     * that filename is already occupied by a different CQ or existing file.
     */
    public static Path resolveTargetFile(Path dir, String id) {
        for (Path file : listRqFiles(dir)) {
            if (id.equals(readEffectiveId(file))) {
                return file.normalize();
            }
        }
        String stem = sanitizeId(id);
        Path candidate = dir.resolve(stem + ".rq").normalize();
        for (int n = 2; Files.exists(candidate, LinkOption.NOFOLLOW_LINKS); n++) {
            candidate = dir.resolve(stem + "-" + n + ".rq").normalize();
        }
        return candidate;
    }
}
