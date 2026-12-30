package io.github.hakjuoh.protege_mcp.core.headless;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Bounded atomic Undo/Redo transaction stack for {@link HeadlessSessionWorkspace}.
 *
 * <p>Each committed change set (including template commits) is pushed as a single atomic
 * transaction so {@code undo_change} and {@code redo_change} revert or reapply the entire batch
 * in one {@link OWLOntologyManager#applyChanges(List)} call.
 */
final class HeadlessSessionHistory {

    static final int MAX_DEPTH = 100;
    private static final int PEEK_SAMPLE_LIMIT = 10;

    private final Deque<Transaction> undoStack = new ArrayDeque<>();
    private final Deque<Transaction> redoStack = new ArrayDeque<>();

    record Transaction(
            String label,
            OWLOntologyID ontologyId,
            List<OWLAxiom> addedAxioms,
            List<OWLAxiom> removedAxioms) {

        Transaction {
            addedAxioms = List.copyOf(addedAxioms);
            removedAxioms = List.copyOf(removedAxioms);
        }

        int changeCount() {
            return addedAxioms.size() + removedAxioms.size();
        }
    }

    record StepOutcome(
            String label,
            long axiomsBefore,
            long axiomsAfter,
            int undoDepth,
            boolean canUndo,
            boolean canRedo) {
    }

    void record(Transaction transaction) {
        if (transaction == null || transaction.changeCount() == 0) {
            return;
        }
        while (undoStack.size() >= MAX_DEPTH) {
            undoStack.removeLast();
        }
        undoStack.push(transaction);
        redoStack.clear();
    }

    boolean canUndo() {
        return !undoStack.isEmpty();
    }

    boolean canRedo() {
        return !redoStack.isEmpty();
    }

    int undoDepth() {
        return undoStack.size();
    }

    int redoDepth() {
        return redoStack.size();
    }

    void clear() {
        undoStack.clear();
        redoStack.clear();
    }

    Map<String, Object> peekUndo(Set<OWLOntology> closure) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("peek", true);
        out.put("can_undo", canUndo());
        out.put("can_redo", canRedo());
        out.put("undo_depth", undoStack.size());
        if (undoStack.isEmpty()) {
            out.put("message", "Nothing to undo.");
            return out;
        }
        Transaction top = undoStack.peek();
        List<Map<String, Object>> sample = new ArrayList<>();
        for (OWLAxiom ax : top.addedAxioms()) {
            if (sample.size() >= PEEK_SAMPLE_LIMIT) break;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("op", "remove");
            row.put("axiom", HeadlessEntitySupport.axiomJson(ax, closure));
            sample.add(row);
        }
        for (OWLAxiom ax : top.removedAxioms()) {
            if (sample.size() >= PEEK_SAMPLE_LIMIT) break;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("op", "add");
            row.put("axiom", HeadlessEntitySupport.axiomJson(ax, closure));
            sample.add(row);
        }
        Map<String, Object> next = new LinkedHashMap<>();
        next.put("label", top.label());
        next.put("change_count", top.changeCount());
        next.put("sample_changes", sample);
        out.put("next_undo", next);
        return out;
    }

    StepOutcome undo(OWLOntologyManager manager, OWLOntology active) {
        if (undoStack.isEmpty()) {
            return null;
        }
        Transaction tx = undoStack.peek();
        OWLOntology target = resolveTarget(manager, active, tx.ontologyId());
        long before = totalAxioms(manager);
        List<OWLOntologyChange> inverse = new ArrayList<>(tx.changeCount());
        for (OWLAxiom ax : tx.addedAxioms()) {
            if (target.containsAxiom(ax)) {
                inverse.add(new RemoveAxiom(target, ax));
            }
        }
        for (OWLAxiom ax : tx.removedAxioms()) {
            if (!target.containsAxiom(ax)) {
                inverse.add(new AddAxiom(target, ax));
            }
        }
        if (!inverse.isEmpty()) {
            manager.applyChanges(inverse);
        }
        undoStack.pop();
        redoStack.push(tx);
        long after = totalAxioms(manager);
        return new StepOutcome(tx.label(), before, after, undoStack.size(),
                !undoStack.isEmpty(), !redoStack.isEmpty());
    }

    StepOutcome redo(OWLOntologyManager manager, OWLOntology active) {
        if (redoStack.isEmpty()) {
            return null;
        }
        Transaction tx = redoStack.peek();
        OWLOntology target = resolveTarget(manager, active, tx.ontologyId());
        long before = totalAxioms(manager);
        List<OWLOntologyChange> forward = new ArrayList<>(tx.changeCount());
        for (OWLAxiom ax : tx.addedAxioms()) {
            if (!target.containsAxiom(ax)) {
                forward.add(new AddAxiom(target, ax));
            }
        }
        for (OWLAxiom ax : tx.removedAxioms()) {
            if (target.containsAxiom(ax)) {
                forward.add(new RemoveAxiom(target, ax));
            }
        }
        if (!forward.isEmpty()) {
            manager.applyChanges(forward);
        }
        redoStack.pop();
        undoStack.push(tx);
        long after = totalAxioms(manager);
        return new StepOutcome(tx.label(), before, after, undoStack.size(),
                !undoStack.isEmpty(), !redoStack.isEmpty());
    }

    private static OWLOntology resolveTarget(OWLOntologyManager manager, OWLOntology active,
            OWLOntologyID targetId) {
        if (targetId != null && !targetId.isAnonymous() && manager.contains(targetId)) {
            OWLOntology found = manager.getOntology(targetId);
            if (found != null) {
                return found;
            }
        }
        return active;
    }

    private static long totalAxioms(OWLOntologyManager manager) {
        long total = 0;
        for (OWLOntology o : manager.getOntologies()) {
            total += o.getAxiomCount();
        }
        return total;
    }
}
