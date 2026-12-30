/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.swing;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;

/**
 * 轻量 UI 设计 Token：统一间距、派生尺寸、前景/背景/状态色、编辑器配色与焦点边框。
 * 颜色按当前 UIManager Look & Feel 动态派生，支持浅色与暗色外观。
 */
public final class UiTokens {
    private UiTokens() {
    }

    // 间距（以 4px 为基准）
    public static final int SPACE_XS = 4;
    public static final int SPACE_SM = 8;
    public static final int SPACE_MD = 12;
    public static final int SPACE_LG = 16;
    public static final int SPACE_XL = 24;

    // 尺寸
    public static final int DIALOG_DEFAULT_WIDTH = 640;
    public static final int DIALOG_DEFAULT_HEIGHT = 420;
    public static final int DIALOG_MIN_WIDTH = 480;
    public static final int DIALOG_MIN_HEIGHT = 320;
    public static final int TREE_DEFAULT_WIDTH = 260;
    public static final int TREE_MIN_WIDTH = 150;
    public static final int TOOLBAR_BUTTON_SIZE = 28;

    public static final double BODY_CONTRAST_RATIO = 4.5d;
    public static final double LARGE_TEXT_CONTRAST_RATIO = 3.0d;

    public static Border dialogBorder() {
        return BorderFactory.createEmptyBorder(SPACE_MD, SPACE_MD, SPACE_MD, SPACE_MD);
    }

    public static Border statusBarBorder() {
        return BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, workspaceSeparator()),
            BorderFactory.createEmptyBorder(SPACE_XS, SPACE_SM, SPACE_XS, SPACE_SM));
    }

    public static Border cardBorder() {
        return BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(borderColor()),
            BorderFactory.createEmptyBorder(SPACE_MD, SPACE_MD, SPACE_MD, SPACE_MD));
    }

    public static Border focusRingBorder() {
        return BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(focusRing(), 1),
            BorderFactory.createEmptyBorder(SPACE_XS, SPACE_XS, SPACE_XS, SPACE_XS));
    }

    public static Border iconButtonBorder(boolean focused, boolean hovered, boolean pressed) {
        Color lineColor = focused ? focusRing() : (hovered || pressed ? borderColor() : new Color(0, 0, 0, 0));
        return BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(lineColor, 1),
            BorderFactory.createEmptyBorder(SPACE_XS, SPACE_XS, SPACE_XS, SPACE_XS));
    }

    public static Font uiFont() {
        Font font = UIManager.getFont("Label.font");
        return (font != null) ? font : new Font(Font.DIALOG, Font.PLAIN, 12);
    }

    /**
     * 按 UI 字体派生控件高度，避免固定像素在高缩放字体下裁切。
     */
    public static int controlHeight(Component component) {
        Font font = (component != null) ? component.getFont() : uiFont();
        int fontSize = (font != null) ? font.getSize() : 12;
        return Math.max(22, fontSize + SPACE_MD);
    }

    public static int toolbarButtonSize() {
        return Math.max(TOOLBAR_BUTTON_SIZE, uiFont().getSize() + 14);
    }

    public static Color foreground() {
        Color color = UIManager.getColor("Label.foreground");
        if (color == null) {
            color = UIManager.getColor("TextArea.foreground");
        }
        if (color == null) {
            color = Color.BLACK;
        }
        return ensureContrast(color, background(), BODY_CONTRAST_RATIO);
    }

    public static Color background() {
        Color color = UIManager.getColor("Panel.background");
        if (color == null) {
            color = UIManager.getColor("Label.background");
        }
        return (color != null) ? color : Color.WHITE;
    }

    public static Color mutedForeground() {
        Color bg = background();
        return ensureContrast(blend(foreground(), bg, 0.35f), bg, BODY_CONTRAST_RATIO);
    }

    public static Color disabledForeground() {
        Color bg = background();
        return ensureContrast(blend(foreground(), bg, 0.6f), bg, LARGE_TEXT_CONTRAST_RATIO);
    }

    public static Color errorForeground() {
        Color bg = background();
        Color color = UIManager.getColor("Label.errorForeground");
        if (color == null) {
            color = isDark() ? new Color(0xFF8A8A) : new Color(0xB00020);
        }
        return ensureContrast(color, bg, BODY_CONTRAST_RATIO);
    }

    public static Color warningForeground() {
        Color color = isDark() ? new Color(0xF2C14E) : new Color(0x8A5A00);
        return ensureContrast(color, background(), BODY_CONTRAST_RATIO);
    }

    public static Color successForeground() {
        Color color = isDark() ? new Color(0x76D191) : new Color(0x1E6B34);
        return ensureContrast(color, background(), BODY_CONTRAST_RATIO);
    }

    public static Color borderColor() {
        Color bg = background();
        Color color = UIManager.getColor("Separator.foreground");
        if (color == null) {
            color = blend(foreground(), bg, 0.75f);
        }
        return ensureContrast(color, bg, 1.5d);
    }

    public static Color workspaceBackground() {
        return isDark() ? background() : new Color(0xFCFDFE);
    }

    public static Color workspaceChrome() {
        return isDark() ? blend(foreground(), background(), 0.94f) : new Color(0xF0F3F8);
    }

    public static Color workspaceSeparator() {
        return isDark() ? blend(foreground(), background(), 0.77f) : new Color(0xD5DDE9);
    }

    public static Color workspaceAccent() {
        return isDark() ? new Color(0x90B7FF) : new Color(0x245BCF);
    }

    public static Color workspaceHover() {
        return blend(workspaceAccent(), workspaceChrome(), 0.89f);
    }

    public static Color workspaceSelection() {
        return blend(workspaceAccent(), workspaceBackground(), isDark() ? 0.77f : 0.84f);
    }

    public static Color cardBackground() {
        Color color = UIManager.getColor("List.background");
        if (color == null) {
            color = UIManager.getColor("TextArea.background");
        }
        return (color != null) ? color : background();
    }

    public static Color selectionBackground() {
        Color color = UIManager.getColor("List.selectionBackground");
        if (color == null) {
            color = UIManager.getColor("Tree.selectionBackground");
        }
        if (color == null) {
            color = isDark() ? new Color(0x2F5D8A) : new Color(0x2675D8);
        }
        return color;
    }

    public static Color selectionForeground() {
        Color color = UIManager.getColor("List.selectionForeground");
        if (color == null) {
            color = UIManager.getColor("Tree.selectionForeground");
        }
        if (color == null) {
            color = Color.WHITE;
        }
        return ensureContrast(color, selectionBackground(), BODY_CONTRAST_RATIO);
    }

    public static Color focusRing() {
        Color color = isDark() ? new Color(0x7AA7FF) : new Color(0x1A5FB4);
        return ensureContrast(color, background(), LARGE_TEXT_CONTRAST_RATIO);
    }

    public static boolean isDark() {
        Color bg = UIManager.getColor("Panel.background");
        if (bg == null) {
            bg = UIManager.getColor("Label.background");
        }
        return (bg != null) && (relativeLuminance(bg) < 0.5d);
    }

    public static Color editorBackground() {
        Color color = UIManager.getColor("TextArea.background");
        if (color == null) {
            color = isDark() ? new Color(0x1E1E1E) : Color.WHITE;
        }
        return color;
    }

    public static Color editorForeground() {
        Color color = UIManager.getColor("TextArea.foreground");
        if (color == null) {
            color = isDark() ? new Color(0xE6E6E6) : Color.BLACK;
        }
        return ensureContrast(color, editorBackground(), BODY_CONTRAST_RATIO);
    }

    public static Color editorMatchedTextBackground() {
        return isDark() ? new Color(0x5C5A1F) : new Color(0xFFFF66);
    }

    public static Color editorCurrentMatchBackground() {
        return isDark() ? new Color(0xA66B00) : new Color(0xF49810);
    }

    public static Color editorLinkHighlightBackground() {
        return isDark() ? new Color(0x265C8A) : new Color(0xF49810);
    }

    public static Color editorErrorColor() {
        return ensureContrast(errorForeground(), editorBackground(), BODY_CONTRAST_RATIO);
    }

    public static String editorThemeResource() {
        return isDark()
                ? "rsyntaxtextarea/themes/dark.xml"
                : "rsyntaxtextarea/themes/eclipse.xml";
    }

    /**
     * 当前显示器默认用户空间缩放系数，仅用于诊断/测试；Swing 高 DPI 缩放由 JDK/LaF 统一处理。
     */
    public static double uiScale() {
        try {
            GraphicsConfiguration configuration =
                    GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
            return configuration.getDefaultTransform().getScaleX();
        } catch (Throwable ignore) {
            return 1.0d;
        }
    }

    public static double contrastRatio(Color first, Color second) {
        if (first == null || second == null) {
            return 1.0d;
        }
        double l1 = relativeLuminance(first);
        double l2 = relativeLuminance(second);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05d) / (darker + 0.05d);
    }

    /**
     * 将前景色沿黑/白方向调整，直到与背景达到目标 WCAG 对比度。
     */
    public static Color ensureContrast(Color foregroundColor, Color backgroundColor, double minRatio) {
        Color fg = (foregroundColor != null) ? foregroundColor : Color.BLACK;
        Color bg = (backgroundColor != null) ? backgroundColor : Color.WHITE;
        if (contrastRatio(fg, bg) >= minRatio) {
            return fg;
        }
        Color target = (relativeLuminance(bg) > 0.5d) ? Color.BLACK : Color.WHITE;
        for (int step = 1; step <= 20; step++) {
            float weight = step / 20.0f;
            Color candidate = new Color(
                    Math.round(fg.getRed() * (1.0f - weight) + target.getRed() * weight),
                    Math.round(fg.getGreen() * (1.0f - weight) + target.getGreen() * weight),
                    Math.round(fg.getBlue() * (1.0f - weight) + target.getBlue() * weight),
                    fg.getAlpha());
            if (contrastRatio(candidate, bg) >= minRatio) {
                return candidate;
            }
        }
        return target;
    }

    public static Color blend(Color foregroundColor, Color backgroundColor, float backgroundWeight) {
        Color fg = (foregroundColor != null) ? foregroundColor : Color.BLACK;
        Color bg = (backgroundColor != null) ? backgroundColor : Color.WHITE;
        float foregroundWeight = 1.0f - backgroundWeight;
        return new Color(
            Math.min(255, Math.max(0, Math.round(fg.getRed() * foregroundWeight + bg.getRed() * backgroundWeight))),
            Math.min(255, Math.max(0, Math.round(fg.getGreen() * foregroundWeight + bg.getGreen() * backgroundWeight))),
            Math.min(255, Math.max(0, Math.round(fg.getBlue() * foregroundWeight + bg.getBlue() * backgroundWeight))),
            fg.getAlpha());
    }

    private static double relativeLuminance(Color color) {
        double red = linear(color.getRed() / 255.0d);
        double green = linear(color.getGreen() / 255.0d);
        double blue = linear(color.getBlue() / 255.0d);
        return 0.2126d * red + 0.7152d * green + 0.0722d * blue;
    }

    private static double linear(double value) {
        return (value <= 0.03928d) ? (value / 12.92d) : Math.pow((value + 0.055d) / 1.055d, 2.4d);
    }
}
