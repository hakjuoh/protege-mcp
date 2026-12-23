package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.List;

/**
 * Registry of supported competency-question stores ({@code robot-sparql-dir} {@code .rq} files).
 */
final class CqStores {

    private CqStores() {
    }

    private static final List<CqStore> ALL = List.of(new RobotSparqlDirStore());

    static List<CqStore> all() {
        return ALL;
    }

    static CqStore byId(String conventionId) {
        for (CqStore s : ALL) {
            if (s.conventionId().equalsIgnoreCase(conventionId)) {
                return s;
            }
        }
        throw new ToolArgException("Unknown convention '" + conventionId + "'. Use: " + ids(ALL) + ".");
    }

    /** The conventions whose CQs are present in {@code ctx}, in registry order. */
    static List<CqStore> detected(CqContext ctx) {
        List<CqStore> out = new ArrayList<>();
        for (CqStore s : ALL) {
            if (s.detect(ctx)) {
                out.add(s);
            }
        }
        return out;
    }

    /** Pick the store an {@code add}/{@code remove} should operate on. */
    static CqStore selectForWrite(CqContext ctx, String requestedConvention) {
        CqStore store = requestedConvention != null ? byId(requestedConvention) : byId(Cq.CONV_ROBOT);
        if (!store.isWritable(ctx)) {
            throw new ToolArgException(cannotWrite(store));
        }
        return store;
    }

    private static String cannotWrite(CqStore s) {
        return "convention=" + s.conventionId() + " needs the active ontology saved to a local file "
                + "(there is no folder to write in). Save it first with save_ontology.";
    }

    private static String ids(List<CqStore> stores) {
        List<String> out = new ArrayList<>();
        for (CqStore s : stores) {
            out.add(s.conventionId());
        }
        return String.join(", ", out);
    }
}
