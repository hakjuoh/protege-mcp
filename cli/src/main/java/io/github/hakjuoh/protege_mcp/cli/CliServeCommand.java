package io.github.hakjuoh.protege_mcp.cli;

import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

/** The stdio MCP server command ({@code serve}). */
final class CliServeCommand {

    private CliServeCommand() {
    }

    static int serve(String[] args, InputStream in, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--transport", "--project", "--capabilities", "--tool-profile",
                        "--output-schema"),
                Set.of());
        String transport = CliSupport.required(opts, "--transport");
        if (!"stdio".equals(transport)) {
            throw new IllegalArgumentException("unsupported --transport '" + transport
                    + "'; expected stdio");
        }
        Path policyPath = Path.of(CliSupport.required(opts, "--project"));
        Set<String> capabilities = opts.values.containsKey("--capabilities")
                ? parseCapabilities(opts.values.get("--capabilities"))
                : HeadlessToolService.DEFAULT_CAPABILITIES;
        ToolProfile toolProfile = opts.values.containsKey("--tool-profile")
                ? ToolProfile.parse(opts.values.get("--tool-profile"))
                : ToolProfile.FULL;
        OutputSchemaProfile outputSchemaProfile = opts.values.containsKey("--output-schema")
                ? OutputSchemaProfile.parse(opts.values.get("--output-schema"))
                : OutputSchemaProfile.fromConfig(System.getenv("PROTEGE_MCP_OUTPUT_SCHEMA"));
        HeadlessToolService service = new HeadlessToolService(policyPath,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        return HeadlessStdioServer.serve(
                in, out, service, capabilities, toolProfile, outputSchemaProfile);
    }

    private static Set<String> parseCapabilities(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("--capabilities must list at least one exact capability");
        }
        Set<String> parsed = new LinkedHashSet<>();
        for (String token : value.trim().split("[,\\s]+")) {
            parsed.add(Capability.fromValue(token).value());
        }
        return Set.copyOf(parsed);
    }

}
