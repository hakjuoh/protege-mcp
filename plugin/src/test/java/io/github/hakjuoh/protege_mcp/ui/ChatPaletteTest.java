package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.chat.ChatMarkdown;

import org.junit.jupiter.api.Test;

import java.awt.Color;

import javax.swing.JPanel;

/** Tests for {@link ChatPalette} contrast and light/dark theme detection. */
class ChatPaletteTest {

    @Test
    void lightAndDarkPalettesMeetWcagAaContrast() {
        ChatPalette light = ChatPalette.light();
        assertFalse(light.dark);
        assertContrastAtLeast(light.surface, light.text, 4.5, "light text");
        assertContrastAtLeast(light.surface, light.muted, 4.5, "light muted");
        assertContrastAtLeast(light.surface, light.subtle, 4.5, "light subtle");
        assertContrastAtLeast(light.surface, light.accent, 4.5, "light accent");
        assertContrastAtLeast(light.surface, light.userLabel, 4.5, "light userLabel");
        assertContrastAtLeast(light.surface, light.toolLabel, 4.5, "light toolLabel");
        assertContrastAtLeast(light.surface, light.thinkingLabel, 3.0, "light thinkingLabel");
        assertContrastAtLeast(light.surface, light.systemLabel, 4.5, "light systemLabel");
        assertContrastAtLeast(light.surface, light.success, 4.5, "light success");
        assertContrastAtLeast(light.surface, light.warning, 4.5, "light warning");
        assertContrastAtLeast(light.surface, light.error, 4.5, "light error");
        assertContrastAtLeast(light.surface, light.icon, 4.5, "light icon");
        assertContrastAtLeast(light.surface, light.iconMuted, 4.5, "light iconMuted");
        assertContrastAtLeast(light.sendFill, light.sendIcon, 4.5, "light send button");
        assertContrastAtLeast(light.stopFill, light.stopIcon, 4.5, "light stop button");

        for (Color darkBg : new Color[] {new Color(0x1E1E1E), new Color(0x2B2B2B)}) {
            ChatPalette dark = ChatPalette.forBackground(darkBg, Color.WHITE);
            assertTrue(dark.dark);
            assertContrastAtLeast(darkBg, dark.text, 4.5, "dark text");
            assertContrastAtLeast(darkBg, dark.muted, 4.5, "dark muted");
            assertContrastAtLeast(darkBg, dark.subtle, 4.5, "dark subtle");
            assertContrastAtLeast(darkBg, dark.accent, 4.5, "dark accent");
            assertContrastAtLeast(darkBg, dark.userLabel, 4.5, "dark userLabel");
            assertContrastAtLeast(darkBg, dark.toolLabel, 4.5, "dark toolLabel");
            assertContrastAtLeast(darkBg, dark.thinkingLabel, 4.5, "dark thinkingLabel");
            assertContrastAtLeast(darkBg, dark.systemLabel, 4.5, "dark systemLabel");
            assertContrastAtLeast(darkBg, dark.success, 4.5, "dark success");
            assertContrastAtLeast(darkBg, dark.warning, 4.5, "dark warning");
            assertContrastAtLeast(darkBg, dark.error, 4.5, "dark error");
            assertContrastAtLeast(darkBg, dark.icon, 4.5, "dark icon");
            assertContrastAtLeast(darkBg, dark.iconMuted, 4.5, "dark iconMuted");
            assertContrastAtLeast(dark.sendFill, dark.sendIcon, 4.5, "dark send button");
            assertContrastAtLeast(dark.stopFill, dark.stopIcon, 4.5, "dark stop button");
            assertContrastAtLeast(darkBg, dark.markdown.text(), 4.5, "dark md text");
            assertContrastAtLeast(darkBg, dark.markdown.quote(), 4.5, "dark md quote");
            assertContrastAtLeast(darkBg, dark.markdown.link(), 4.5, "dark md link");
        }
    }

    @Test
    void forComponentAdaptsToDarkPanelBackground() {
        JPanel panel = new JPanel();
        panel.setBackground(new Color(0x1E1E1E));
        panel.setForeground(new Color(0xEAEAEA));
        ChatPalette palette = ChatPalette.forComponent(panel);
        assertTrue(palette.dark);
        assertContrastAtLeast(panel.getBackground(), palette.text, 4.5, "component text");

        JPanel child = new JPanel();
        child.setOpaque(false);
        child.setBackground(Color.WHITE);
        panel.add(child);
        ChatPalette childPalette = ChatPalette.forComponent(child);
        assertTrue(childPalette.dark);
        assertContrastAtLeast(panel.getBackground(), childPalette.muted, 4.5, "non-opaque child");
    }

    private static void assertContrastAtLeast(
            Color background, Color foreground, double minRatio, String label) {
        double ratio = ChatMarkdown.Palette.contrastRatio(background, foreground);
        assertTrue(ratio >= minRatio,
                label + " contrast ratio was " + ratio + " (expected >= " + minRatio + ")");
    }
}
