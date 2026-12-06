package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.chat.ChatMarkdown;

import java.awt.Color;
import java.awt.Component;

import javax.swing.UIManager;

/**
 * Theme-aware Swing UI color palette that derives high-contrast light and dark tokens from the
 * active Look and Feel background (WCAG AA &ge; 4.5:1 for text and icon foregrounds).
 */
final class ChatPalette {

    final boolean dark;
    final Color surface;
    final Color text;
    final Color muted;
    final Color subtle;
    final Color accent;
    final Color userLabel;
    final Color toolLabel;
    final Color thinkingLabel;
    final Color systemLabel;
    final Color success;
    final Color warning;
    final Color error;
    final Color border;
    final Color icon;
    final Color iconMuted;
    final Color sendFill;
    final Color sendIcon;
    final Color stopFill;
    final Color stopIcon;
    final ChatMarkdown.Palette markdown;

    private ChatPalette(
            boolean dark,
            Color surface,
            Color text,
            Color muted,
            Color subtle,
            Color accent,
            Color userLabel,
            Color toolLabel,
            Color thinkingLabel,
            Color systemLabel,
            Color success,
            Color warning,
            Color error,
            Color border,
            Color icon,
            Color iconMuted,
            Color sendFill,
            Color sendIcon,
            Color stopFill,
            Color stopIcon,
            ChatMarkdown.Palette markdown) {
        this.dark = dark;
        this.surface = surface;
        this.text = text;
        this.muted = muted;
        this.subtle = subtle;
        this.accent = accent;
        this.userLabel = userLabel;
        this.toolLabel = toolLabel;
        this.thinkingLabel = thinkingLabel;
        this.systemLabel = systemLabel;
        this.success = success;
        this.warning = warning;
        this.error = error;
        this.border = border;
        this.icon = icon;
        this.iconMuted = iconMuted;
        this.sendFill = sendFill;
        this.sendIcon = sendIcon;
        this.stopFill = stopFill;
        this.stopIcon = stopIcon;
        this.markdown = markdown;
    }

    static ChatPalette light() {
        return new ChatPalette(
                false,
                Color.WHITE,
                Color.BLACK,
                new Color(0x555555),
                new Color(0x666666),
                new Color(0x1A4F8B),
                new Color(0x1A4F8B),
                new Color(0x507030),
                new Color(0x888888),
                new Color(0x666666),
                new Color(0x1B5E20),
                new Color(0x8D4E00),
                new Color(0xB00020),
                new Color(0xC8C8C8),
                new Color(0x444444),
                new Color(0x707070),
                new Color(0x1A4F8B),
                Color.WHITE,
                new Color(0xC5221F),
                Color.WHITE,
                ChatMarkdown.Palette.light());
    }

    static ChatPalette dark(Color background, Color foreground) {
        Color bg = background != null ? background : new Color(0x1E1E1E);
        ChatMarkdown.Palette md = ChatMarkdown.Palette.forBackground(bg, foreground);
        return new ChatPalette(
                true,
                bg,
                md.text(),
                new Color(0xB3BCC8),
                new Color(0xA4AEBA),
                new Color(0x7AB7FF),
                new Color(0x7AB7FF),
                new Color(0x9CD17B),
                new Color(0xA4AEBA),
                new Color(0xB3BCC8),
                new Color(0x7FE08D),
                new Color(0xFFB85C),
                new Color(0xFF7B87),
                new Color(0x535A64),
                new Color(0xD6DCE5),
                new Color(0x9AA4B2),
                new Color(0x2B6CB0),
                Color.WHITE,
                new Color(0xC9302C),
                Color.WHITE,
                md);
    }

    static ChatPalette forBackground(Color background, Color foreground) {
        if (ChatMarkdown.Palette.isDark(background)) {
            return dark(background, foreground);
        }
        return light();
    }

    static ChatPalette forComponent(Component component) {
        Color bg = null;
        if (component != null) {
            if (component.isOpaque()) {
                bg = component.getBackground();
            } else {
                for (Component parent = component.getParent();
                        parent != null;
                        parent = parent.getParent()) {
                    if (parent.isOpaque() && parent.getBackground() != null) {
                        bg = parent.getBackground();
                        break;
                    }
                }
                if (bg == null) {
                    bg = component.getBackground();
                }
            }
        }
        if (bg == null) {
            bg = UIManager.getColor("Panel.background");
        }
        Color fg = component != null ? component.getForeground() : null;
        if (fg == null) {
            fg = UIManager.getColor("Label.foreground");
        }
        return forBackground(bg, fg);
    }
}
