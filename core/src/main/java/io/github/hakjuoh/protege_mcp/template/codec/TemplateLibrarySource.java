package io.github.hakjuoh.protege_mcp.template.codec;

import java.nio.charset.StandardCharsets;

import io.github.hakjuoh.protege_mcp.template.TemplateSource;

/** One external or inline template library document supplied alongside a primary template. */
public record TemplateLibrarySource(String name, byte[] bytes, String digest) {

    public TemplateLibrarySource {
        name = (name == null || name.isBlank()) ? "<inline-library>" : name;
        bytes = bytes == null ? new byte[0] : bytes.clone();
        digest = (digest == null || digest.isBlank()) ? TemplateSource.sha256Hex(bytes) : digest;
    }

    public static TemplateLibrarySource fromBytes(String name, byte[] bytes) {
        return new TemplateLibrarySource(name, bytes, TemplateSource.sha256Hex(bytes == null ? new byte[0] : bytes));
    }

    public static TemplateLibrarySource fromInline(String name, String text) {
        byte[] raw = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        return fromBytes(name, raw);
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
