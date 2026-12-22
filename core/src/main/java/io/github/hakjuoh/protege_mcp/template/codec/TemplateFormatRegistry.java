package io.github.hakjuoh.protege_mcp.template.codec;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * Registry of bidirectional {@link TemplateFormatCodec} implementations supporting explicit
 * format resolution, auto-detection from inputs, and {@link ServiceLoader} extensibility.
 */
public final class TemplateFormatRegistry {

    private static final TemplateFormatRegistry DEFAULT = createDefault();

    private final Map<String, TemplateFormatCodec> byId;
    private final Map<String, TemplateFormatCodec> byAlias;
    private final Map<String, TemplateFormatCodec> byExtension;

    private TemplateFormatRegistry(List<TemplateFormatCodec> codecs) {
        Map<String, TemplateFormatCodec> ids = new LinkedHashMap<>();
        Map<String, TemplateFormatCodec> aliases = new LinkedHashMap<>();
        Map<String, TemplateFormatCodec> exts = new LinkedHashMap<>();
        for (TemplateFormatCodec codec : codecs) {
            String id = codec.id().trim().toLowerCase(Locale.ROOT);
            ids.put(id, codec);
            aliases.put(id, codec);
            for (String alias : codec.aliases()) {
                aliases.put(alias.trim().toLowerCase(Locale.ROOT), codec);
            }
            for (String ext : codec.fileExtensions()) {
                exts.putIfAbsent(ext.trim().toLowerCase(Locale.ROOT), codec);
            }
        }
        this.byId = Collections.unmodifiableMap(ids);
        this.byAlias = Collections.unmodifiableMap(aliases);
        this.byExtension = Collections.unmodifiableMap(exts);
    }

    private static TemplateFormatRegistry createDefault() {
        List<TemplateFormatCodec> codecs = new ArrayList<>();
        codecs.add(new OttrFormatCodec());
        codecs.add(new RobotFormatCodec());
        codecs.add(new PatternIrFormatCodec());
        ServiceLoader.load(TemplateFormatCodec.class, TemplateFormatRegistry.class.getClassLoader())
                .forEach(codecs::add);
        return new TemplateFormatRegistry(codecs);
    }

    public static TemplateFormatRegistry defaults() {
        return DEFAULT;
    }

    public static TemplateFormatRegistry of(TemplateFormatCodec... codecs) {
        return new TemplateFormatRegistry(List.of(codecs));
    }

    public List<TemplateFormatCodec> codecs() {
        return List.copyOf(byId.values());
    }

    public List<String> registeredFormatIds() {
        return List.copyOf(byId.keySet());
    }

    /** Resolve an explicit format identifier or alias; fails closed on unknown values. */
    public TemplateFormatCodec require(String format) {
        if (format == null || format.isBlank() || "auto".equalsIgnoreCase(format.trim())) {
            throw new IllegalArgumentException("An explicit target format is required. Registered formats: "
                    + registeredFormatIds());
        }
        TemplateFormatCodec codec = byAlias.get(format.trim().toLowerCase(Locale.ROOT));
        if (codec == null) {
            throw new IllegalArgumentException("Unknown template format '" + format
                    + "'. Supported formats: " + registeredFormatIds());
        }
        return codec;
    }

    /** Resolve an explicit format or auto-detect from {@link TemplateSourceInput}. */
    public TemplateFormatCodec resolve(String format, TemplateSourceInput input) {
        if (format != null && !format.isBlank() && !"auto".equalsIgnoreCase(format.trim())) {
            return require(format);
        }
        if (input != null && input.inlineBundle() != null) {
            return require(PatternIrFormatCodec.ID);
        }
        String label = input == null ? null : input.sourceLabel();
        if (label != null) {
            String lower = label.trim().toLowerCase(Locale.ROOT);
            for (Map.Entry<String, TemplateFormatCodec> entry : byExtension.entrySet()) {
                if (lower.endsWith(entry.getKey())) {
                    // For .tsv/.csv/.tab with supplied OTTR libraries, prefer OTTR tabular mode.
                    if (RobotFormatCodec.ID.equals(entry.getValue().id())
                            && input.libraries() != null && !input.libraries().isEmpty()) {
                        return require(OttrFormatCodec.ID);
                    }
                    return entry.getValue();
                }
            }
        }
        if (input != null && input.bytes() != null && input.bytes().length > 0) {
            String head = new String(input.bytes(), 0, Math.min(input.bytes().length, 2048),
                    StandardCharsets.UTF_8).trim();
            if (head.startsWith("{") || head.contains("\nentities:") || head.startsWith("id:")) {
                return require(PatternIrFormatCodec.ID);
            }
            if (head.contains("@prefix") || head.contains(":: {") || head.contains("::\n{")
                    || (input.libraries() != null && !input.libraries().isEmpty())) {
                return require(OttrFormatCodec.ID);
            }
        }
        return require(RobotFormatCodec.ID);
    }
}
