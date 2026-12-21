package io.github.hakjuoh.protege_mcp.policy;

import java.io.IOException;

import org.yaml.snakeyaml.LoaderOptions;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactoryBuilder;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;

/** Shared hardened YAML mapper and alias-rejection helpers for project policy files and patches. */
public final class PolicyYaml {

    private static final int MAX_NESTING_DEPTH = 100;

    private PolicyYaml() {
    }

    /** Build a strict read-only YAML mapper for project policy files. */
    public static ObjectMapper readerMapper(int maxPolicyBytes) {
        YAMLFactory factory = baseFactoryBuilder(maxPolicyBytes).build();
        return new ObjectMapper(factory)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
    }

    /** Build a strict read/write YAML mapper for project policy patch serialization. */
    public static ObjectMapper patchMapper(int maxPolicyBytes) {
        YAMLFactory factory = baseFactoryBuilder(maxPolicyBytes)
                .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)
                .build();
        return new ObjectMapper(factory)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
    }

    /** Reject YAML aliases ({@code *anchor}) before deserializing to prevent alias expansion bombs. */
    public static void rejectAliases(ObjectMapper yaml, byte[] bytes, String contextLabel)
            throws IOException {
        try (JsonParser parser = yaml.getFactory().createParser(bytes)) {
            while (parser.nextToken() != null) {
                if (parser instanceof YAMLParser yamlParser && yamlParser.isCurrentAlias()) {
                    throw new IOException("YAML aliases are not supported in " + contextLabel);
                }
            }
        }
    }

    private static YAMLFactoryBuilder baseFactoryBuilder(int maxPolicyBytes) {
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setNestingDepthLimit(MAX_NESTING_DEPTH);
        loaderOptions.setCodePointLimit(maxPolicyBytes);
        return YAMLFactory.builder()
                .loaderOptions(loaderOptions)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(MAX_NESTING_DEPTH)
                        .maxStringLength(maxPolicyBytes)
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }
}
