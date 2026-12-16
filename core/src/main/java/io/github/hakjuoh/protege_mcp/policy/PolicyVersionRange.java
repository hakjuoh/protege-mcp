package io.github.hakjuoh.protege_mcp.policy;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The project policy {@code version} field: a space-separated conjunction of semver comparators
 * (for example {@code ">=0.9.0"} or {@code ">=0.9.0 <1.0.0"}) naming the plugin versions the
 * policy is written for. Only {@code major.minor.patch} is compared: a pre-release or build
 * qualifier on the running plugin ({@code 0.9.0-dev}) is ignored, so a development build satisfies
 * the range of the release it leads up to.
 */
public final class PolicyVersionRange {
    /** Schema-level pattern; kept in sync with {@code project-policy.schema.json}. */
    public static final String PATTERN =
            "^(?:(?:>=|<=|>|<|=)?\\d+\\.\\d+\\.\\d+)(?: (?:(?:>=|<=|>|<|=)?\\d+\\.\\d+\\.\\d+))*$";

    private static final Pattern COMPARATOR =
            Pattern.compile("^(>=|<=|>|<|=)?(\\d+)\\.(\\d+)\\.(\\d+)$");
    private static final Pattern RUNTIME =
            Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)(?:[-+].*)?$");

    private record Comparator(String op, long[] version) { }

    private final String text;
    private final List<Comparator> comparators;

    private PolicyVersionRange(String text, List<Comparator> comparators) {
        this.text = text;
        this.comparators = comparators;
    }

    /** Parses a range, or returns {@code null} when {@code raw} is not a valid range. */
    public static PolicyVersionRange parse(Object raw) {
        if (!(raw instanceof String text) || text.length() > 128 || !text.matches(PATTERN)) {
            return null;
        }
        List<Comparator> parsed = new ArrayList<>();
        for (String part : text.split(" ")) {
            Matcher matcher = COMPARATOR.matcher(part);
            if (!matcher.matches()) return null;
            parsed.add(new Comparator(matcher.group(1) == null ? "=" : matcher.group(1),
                    new long[] {Long.parseLong(matcher.group(2)), Long.parseLong(matcher.group(3)),
                        Long.parseLong(matcher.group(4))}));
        }
        return new PolicyVersionRange(text, parsed);
    }

    public String text() {
        return text;
    }

    /** True when the running plugin version satisfies every comparator. */
    public boolean accepts(String runtimeVersion) {
        long[] actual = core(runtimeVersion);
        if (actual == null) return false;
        for (Comparator comparator : comparators) {
            int cmp = compare(actual, comparator.version());
            boolean ok = switch (comparator.op()) {
                case ">=" -> cmp >= 0;
                case ">" -> cmp > 0;
                case "<=" -> cmp <= 0;
                case "<" -> cmp < 0;
                default -> cmp == 0;
            };
            if (!ok) return false;
        }
        return true;
    }

    /**
     * True when no version below {@code minimum} (a {@code major.minor.patch} string) satisfies this
     * range, that is, the range's greatest lower bound is at least {@code minimum}.
     */
    public boolean lowerBoundAtLeast(String minimum) {
        long[] min = core(minimum);
        if (min == null) return false;
        long[] lower = {0, 0, 0};
        for (Comparator comparator : comparators) {
            boolean bounds = switch (comparator.op()) {
                case ">=", ">", "=" -> true;
                default -> false;
            };
            if (bounds && compare(comparator.version(), lower) > 0) lower = comparator.version();
        }
        return compare(lower, min) >= 0;
    }

    /** The version of the running plugin/CLI, filtered into the core jar at build time. */
    public static String runtimeVersion() {
        return RuntimeHolder.VERSION;
    }

    /** The range ({@code >=major.minor.patch}) that starts at the running plugin version. */
    public static String currentRange() {
        long[] core = core(runtimeVersion());
        return core == null ? ">=0.0.0" : ">=" + core[0] + "." + core[1] + "." + core[2];
    }

    private static long[] core(String version) {
        if (version == null) return null;
        Matcher matcher = RUNTIME.matcher(version);
        if (!matcher.matches()) return null;
        return new long[] {Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)),
            Long.parseLong(matcher.group(3))};
    }

    private static int compare(long[] a, long[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return Long.compare(a[i], b[i]);
        }
        return 0;
    }

    private static final class RuntimeHolder {
        private static final String VERSION = load();

        private static String load() {
            Properties properties = new Properties();
            try (InputStream in = PolicyVersionRange.class
                    .getResourceAsStream("/protege-mcp-version.properties")) {
                if (in != null) properties.load(in);
            } catch (IOException ignored) {
                // fall through to the unknown-version failure below
            }
            return properties.getProperty("version", "0.0.0");
        }
    }
}
