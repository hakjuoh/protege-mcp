package io.github.hakjuoh.protege_mcp.cli;

import java.io.PrintStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;

/** Shared CLI helpers: option parsing, JSON output, and error/exit-code support. */
final class CliSupport {

    /** The headless CLI is already network=deny, so --no-network is a redundant affirmation. */
    static final String NO_NETWORK_NOTE =
            "accepted redundant affirmation: the headless CLI performs no network access, so --no-network "
                    + "(network=deny) already holds.";

    static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            // writeValue(out, ...) must not close System.out: the trailing out.println() that
            // terminates the JSON document with a newline runs after it.
            .disable(com.fasterxml.jackson.core.JsonGenerator.Feature.AUTO_CLOSE_TARGET);

    private CliSupport() {
    }

    static final class Options {
        final Map<String, String> values = new LinkedHashMap<>();
        final Map<String, java.util.List<String>> multiValues = new LinkedHashMap<>();
        final Set<String> flags = new LinkedHashSet<>();
    }

    /** Parse {@code --key value} options and boolean flags after the command word (args[0]). */
    static Options parse(String[] args, Set<String> valueKeys, Set<String> boolFlags) {
        return parse(args, valueKeys, Set.of(), boolFlags);
    }

    /** Parse single-value, repeatable multi-value, and boolean options after args[0]. */
    static Options parse(String[] args, Set<String> valueKeys, Set<String> multiValueKeys,
            Set<String> boolFlags) {
        Options opts = new Options();
        int i = 1;
        while (i < args.length) {
            String arg = args[i];
            if (boolFlags.contains(arg)) {
                if (!opts.flags.add(arg)) {
                    throw new IllegalArgumentException("repeated flag " + arg);
                }
                i++;
            } else if (valueKeys.contains(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("missing value for " + arg);
                }
                if (opts.values.put(arg, args[i + 1]) != null) {
                    throw new IllegalArgumentException("repeated option " + arg);
                }
                i += 2;
            } else if (multiValueKeys.contains(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("missing value for " + arg);
                }
                opts.multiValues.computeIfAbsent(arg, k -> new java.util.ArrayList<>())
                        .add(args[i + 1]);
                i += 2;
            } else {
                throw new IllegalArgumentException("unexpected argument: " + arg);
            }
        }
        return opts;
    }

    static String required(Options opts, String key) {
        String value = opts.values.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing required option " + key);
        }
        return value;
    }

    static String str(Object value) {
        return value instanceof String ? (String) value : null;
    }

    static String message(Throwable error) {
        return OwlParsingErrors.conciseMessage(error);
    }

    static void recordNoNetwork(Options opts, Map<String, Object> result) {
        if (opts.flags.contains("--no-network")) {
            result.put("no_network", NO_NETWORK_NOTE);
        }
    }

    static String usage() {
        return String.join("\n",
                "Usage:",
                "  protege-mcp-cli --version",
                "  protege-mcp-cli --help",
                "  protege-mcp-cli validate-policy --project FILE [--no-network] [--no-external]",
                "  protege-mcp-cli validate --project FILE [--reasoner NAME|ID] [--format json|markdown|junit|sarif] [--parallel N] [--no-network] [--no-external]",
                "  protege-mcp-cli release --project FILE [--reasoner NAME|ID] [--dry-run] [--output DIR] [--baseline MANIFEST] [--created-at UTC] [--limit N] [--no-network] [--no-external]",
                "  protege-mcp-cli crate generate --project FILE --ontology FILE [--reasoner NAME|ID] [--created-at UTC] [--description TEXT] [--attach FILE]... [--archive FILE] [--archive-format zip|bagit-zip] [--qc skip|run] [--write] [--no-network] [--no-external]",
                "  protege-mcp-cli diff --left LEFT --right RIGHT [--mode asserted|inferred|both] [--reasoner NAME|ID] [--include-imports] [--policy FILE] [--limit N] [--timeout-ms MS] [--check] [--no-network]",
                "  protege-mcp-cli template inspect --source FILE --project FILE [--format auto|robot|ottr] [--library FILE] [--verify] [--no-network]",
                "  protege-mcp-cli template preview --source FILE --project FILE [--reasoner NAME|ID] [--format auto|robot|ottr] [--library FILE] [--gates LIST] [--strict] [--timeout-ms MS] [--no-network]",
                "  protege-mcp-cli template compile --source FILE --project FILE [--format auto|robot|ottr] [--library FILE] [--output FILE] [--limit N] [--dry-run] [--no-network]",
                "  protege-mcp-cli template apply --source FILE --project FILE [--reasoner NAME|ID] [--format auto|robot|ottr] [--library FILE] [--gates LIST] [--strict] [--timeout-ms MS] [--output FILE] [--ontology-format FMT] [--backup] [--dry-run] [--no-network]",
                "  protege-mcp-cli template export --source FILE --format ottr|robot --project FILE [--from-format auto] [--library FILE] [--root-class IRI] [--entities LIST] [--include-imports] [--verify] [--split-instances] [--delimiter tsv|csv] [--ottr-library-mode MODE] [--output FILE] [--instances-output FILE] [--overwrite] [--no-network]",
                "  protege-mcp-cli serve --transport stdio --project FILE [--reasoner NAME|ID] [--capabilities CAP,...] [--output-schema full|compact|off]",
                "      LEFT/RIGHT is an ontology document or a release manifest.json (resolved to its",
                "      primary ontology artifact after sha256 + containment verification).",
                "      stdio is always offline and project-confined; CAP values are exact public",
                "      capabilities.",
                "",
                "Exit codes: 0 passed; 1 validation/gate failed; 2 configuration/usage error; "
                        + "3 execution/infrastructure error.");
    }

    static String subcommandUsage(String command) {
        return switch (command) {
            case "serve" -> String.join("\n",
                    "Usage:",
                    "  protege-mcp-cli serve --transport stdio --project FILE [--reasoner NAME|ID] [--capabilities CAP,...] [--output-schema full|compact|off]",
                    "",
                    "Options:",
                    "  --transport stdio           Required transport (always offline and project-confined).",
                    "  --project FILE              Path to .protege-mcp/project.yaml.",
                    "  --reasoner NAME|ID          Initial headless reasoner (default: policy reasoning.reasoner or HermiT; bundled: HermiT, ELK, Structural).",
                    "  --capabilities CAP,...      Comma-separated public capability scopes:",
                    "                              " + String.join(", ",
                            io.github.hakjuoh.protege_mcp.core.auth.Capability.valuesSet()),
                    "  --output-schema MODE        full (default), compact, or off.");
            default -> usage();
        };
    }

    static void printJson(PrintStream out, Map<String, Object> result) throws Exception {
        JSON.writeValue(out, result);
        out.println();
    }
}
