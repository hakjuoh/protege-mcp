package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class OntologyOpenProgressDialogTest {

    @Test
    void progressDialogSwitchesDeterminateModeHidesForPromptAndCancels() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "modeless JDialog display requires a non-headless AWT environment");

        AtomicReference<OntologyOpenProgressDialog> ref = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                OntologyOpenProgressDialog dialog =
                        new OntologyOpenProgressDialog(null, Path.of("/tmp/music.ttl"));
                ref.set(dialog);

                dialog.update("Loading music.ttl…", -1, -1);
                assertNotNull(dialog.dialog());
                assertTrue(dialog.dialog().isVisible());
                assertTrue(dialog.progressBar().isIndeterminate());
                assertFalse(dialog.progressBar().isStringPainted());
                assertFalse(dialog.statusArea().isFocusable());
                assertEquals("", dialog.countLabel().getText());
                assertEquals("Loading music.ttl…", dialog.statusArea().getText());

                dialog.update("Downloading import 2 of 4:\nhttps://example.org/imp", 1, 4);
                assertFalse(dialog.progressBar().isIndeterminate());
                assertFalse(dialog.progressBar().isStringPainted());
                assertEquals(4, dialog.progressBar().getMaximum());
                assertEquals(1, dialog.progressBar().getValue());
                assertEquals("1 / 4", dialog.countLabel().getText());

                dialog.hideForPrompt();
                assertFalse(dialog.dialog().isVisible());

                dialog.update("Resuming…", 2, 4);
                assertTrue(dialog.dialog().isVisible());

                dialog.cancelButton().doClick();
                assertTrue(dialog.isCancelled());
                assertFalse(dialog.cancelButton().isEnabled());
                assertEquals("Cancelling…", dialog.statusArea().getText());

                dialog.close();
                assertFalse(dialog.dialog().isVisible());
            });
        } finally {
            OntologyOpenProgressDialog dialog = ref.get();
            if (dialog != null) {
                dialog.close();
            }
        }
    }
}
