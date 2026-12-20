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
 * 轻量 UI 设计 token：统一间距、尺寸与常用派生颜色，避免在各 View 中散落魔法数。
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

    public static Border dialogBorder() {
        return BorderFactory.createEmptyBorder(SPACE_MD, SPACE_MD, SPACE_MD, SPACE_MD);
    }

    public static Border statusBarBorder() {
        return BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Separator.foreground") != null
                ? UIManager.getColor("Separator.foreground") : Color.LIGHT_GRAY),
            BorderFactory.createEmptyBorder(SPACE_XS, SPACE_SM, SPACE_XS, SPACE_SM));
    }

    public static Color foreground() {
        Color color = UIManager.getColor("Label.foreground");
        return (color != null) ? color : Color.BLACK;
    }

    public static Color mutedForeground() {
        Color color = foreground();
        Color background = UIManager.getColor("Label.background");
        if (background == null) {
            background = Color.WHITE;
        }
        return blend(color, background, 0.35f);
    }

    public static Color errorForeground() {
        Color color = UIManager.getColor("Label.errorForeground");
        return (color != null) ? color : new Color(0xB00020);
    }

    public static Color blend(Color foreground, Color background, float backgroundWeight) {
        float foregroundWeight = 1.0f - backgroundWeight;
        return new Color(
            Math.min(255, Math.max(0, Math.round(foreground.getRed() * foregroundWeight + background.getRed() * backgroundWeight))),
            Math.min(255, Math.max(0, Math.round(foreground.getGreen() * foregroundWeight + background.getGreen() * backgroundWeight))),
            Math.min(255, Math.max(0, Math.round(foreground.getBlue() * foregroundWeight + background.getBlue() * backgroundWeight))),
            foreground.getAlpha());
    }
}
