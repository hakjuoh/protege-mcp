package io.github.hakjuoh.protege_mcp.template.ir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.yaml.snakeyaml.LoaderOptions;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;

import io.github.hakjuoh.protege_mcp.template.TemplateSource;

/** Safe YAML and JSON parser and canonical serializer for {@link PatternBundle}. */
public final class PatternBundleSerializer {

    public static final int MAX_PATTERN_BYTES = 1_048_576;

    private static final ObjectMapper YAML_MAPPER = createYamlMapper();
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private PatternBundleSerializer() {
    }

    public static PatternBundle parseBytes(byte[] bytes, String sourceLabel) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Pattern source is empty: " + sourceLabel);
        }
        if (bytes.length > MAX_PATTERN_BYTES) {
            throw new IllegalArgumentException("Pattern source exceeds maximum size of "
                    + MAX_PATTERN_BYTES + " bytes.");
        }
        try (var parser = YAML_MAPPER.getFactory().createParser(bytes)) {
            while (parser.nextToken() != null) {
                if (parser instanceof YAMLParser yp && yp.isCurrentAlias()) {
                    throw new IOException("YAML aliases are not supported in pattern definitions.");
                }
            }
        }
        Map<String, Object> parsed = YAML_MAPPER.readValue(
                bytes, new TypeReference<LinkedHashMap<String, Object>>() { });
        return PatternBundle.fromMap(parsed);
    }

    public static String toYaml(PatternBundle bundle) throws IOException {
        return YAML_MAPPER.writeValueAsString(bundle.toMap());
    }

    public static String toJson(PatternBundle bundle) throws IOException {
        return JSON_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(bundle.toMap());
    }

    public static String canonicalDigest(PatternBundle bundle) {
        try {
            byte[] canonical = JSON_MAPPER.writeValueAsBytes(bundle.toMap());
            return TemplateSource.sha256Hex(canonical);
        } catch (IOException e) {
            return TemplateSource.sha256Hex(bundle.toMap().toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static ObjectMapper createYamlMapper() {
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setNestingDepthLimit(64);
        loaderOptions.setCodePointLimit(MAX_PATTERN_BYTES);
        YAMLFactory factory = YAMLFactory.builder()
                .loaderOptions(loaderOptions)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(64)
                        .maxStringLength(MAX_PATTERN_BYTES)
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
                .build();
        return new ObjectMapper(factory)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
}
