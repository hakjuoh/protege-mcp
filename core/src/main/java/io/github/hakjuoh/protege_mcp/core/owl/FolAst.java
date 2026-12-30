package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.List;

/**
 * Immutable abstract syntax tree shared by both infix First-Order Logic and Common Logic (CLIF)
 * parsers, enabling structural analysis and OWL 2 DL fragment translation.
 */
sealed interface FolAst permits
        FolAst.Forall,
        FolAst.Exists,
        FolAst.Iff,
        FolAst.Implies,
        FolAst.And,
        FolAst.Or,
        FolAst.Not,
        FolAst.Atom,
        FolAst.Eq,
        FolAst.Cmp,
        FolAst.Unsupported {

    record Forall(List<String> vars, FolAst body) implements FolAst {
    }

    record Exists(List<String> vars, FolAst body) implements FolAst {
    }

    record Iff(FolAst left, FolAst right) implements FolAst {
    }

    record Implies(FolAst left, FolAst right) implements FolAst {
    }

    record And(List<FolAst> conjuncts) implements FolAst {
    }

    record Or(List<FolAst> disjuncts) implements FolAst {
    }

    record Not(FolAst inner) implements FolAst {
    }

    record Atom(String predicate, List<String> args, boolean hasFunctionTerm) implements FolAst {
    }

    record Eq(String left, String right, boolean negated, boolean hasFunctionTerm) implements FolAst {
    }

    record Cmp(String operator, String left, String right) implements FolAst {
    }

    record Unsupported(String reason) implements FolAst {
    }
}
