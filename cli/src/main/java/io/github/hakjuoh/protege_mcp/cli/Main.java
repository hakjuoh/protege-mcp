package io.github.hakjuoh.protege_mcp.cli;

import java.io.InputStream;
import java.io.PrintStream;

/**
 * Java 17 headless surface proving the core has no Protege runtime dependency.
 *
 * <p>Exit codes: {@code 0} a gate/command passed; {@code 1} a validation/release gate
 * FAILED (a clean, loaded, but non-passing result); {@code 2} a configuration/usage error; {@code 3}
 * an execution/infrastructure error. Adopting {@code 1} for an invalid-but-loaded policy is a
 * documented change from the {@code 0.6.1} mapping, which returned {@code 2}.
 */
public final class Main {

    public static final String VERSION = "0.9.0-dev";

    /** Delegation seam: manifest size bound now lives in {@link CliDiffCommands}. */
    static final long MAX_MANIFEST_BYTES = CliDiffCommands.MAX_MANIFEST_BYTES;

    /** Delegation seam: bounded preview now lives in {@link CliReleaseCommands}. */
    static String boundedPreview(byte[] content) {
        return CliReleaseCommands.boundedPreview(content);
    }

    private Main() {
    }

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        return run(args, System.in, out, err);
    }

    static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0) {
                err.println(CliSupport.usage());
                return 2;
            }
            switch (args[0]) {
                case "--version":
                case "version":
                    if (args.length == 1) {
                        out.println("protege-mcp-cli " + VERSION);
                        return 0;
                    }
                    break;
                case "--help":
                case "-h":
                case "help":
                    if (args.length == 1) {
                        out.println(CliSupport.usage());
                        return 0;
                    }
                    break;
                case "validate-policy":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliValidateCommands.validatePolicy(args, out);
                case "validate":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliValidateCommands.validate(args, out);
                case "diff":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliDiffCommands.diff(args, out);
                case "release":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliReleaseCommands.release(args, out);
                case "crate":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliCrateCommand.crate(args, out);
                case "template":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliTemplateCommands.template(args, out);
                case "serve":
                    if (wantsSubcommandHelp(args)) {
                        out.println(CliSupport.subcommandUsage(args[0]));
                        return 0;
                    }
                    return CliServeCommand.serve(args, in, out);
                default:
                    break;
            }
            err.println(CliSupport.usage());
            return 2;
        } catch (IllegalArgumentException e) {
            err.println("configuration error: " + CliSupport.message(e));
            return 2;
        } catch (Exception e) {
            err.println("execution error: " + CliSupport.message(e));
            return 3;
        }
    }

    private static boolean wantsSubcommandHelp(String[] args) {
        for (int i = 1; i < args.length; i++) {
            if ("--help".equals(args[i]) || "-h".equals(args[i])) {
                return true;
            }
        }
        return false;
    }
}


