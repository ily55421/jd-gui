/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.renderer;

import org.jd.gui.api.model.TreeNodeData;
import org.jd.gui.util.swing.UiTokens;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreeCellRenderer;
import java.awt.*;

public class TreeNodeRenderer implements TreeCellRenderer {
    protected Color textSelectionColor;
    protected Color backgroundSelectionColor;
    protected Color backgroundSelectionNoFocusColor;
    protected Color textNonSelectionColor;
    protected Color backgroundNonSelectionColor;
    protected Color textDisabledColor;

    protected JPanel panel;
    protected JLabel icon, label;

    public TreeNodeRenderer() {
        panel = new JPanel(new BorderLayout());
        panel.add(icon = new JLabel(), BorderLayout.WEST);
        panel.add(label = new JLabel(), BorderLayout.CENTER);
        panel.setOpaque(false);

        icon.setOpaque(false);
        icon.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
        label.setOpaque(false);

        Insets margins = UIManager.getInsets("Tree.rendererMargins");
        if (margins != null) {
            label.setBorder(BorderFactory.createEmptyBorder(margins.top, margins.left, margins.bottom, margins.right));
        } else {
            label.setBorder(BorderFactory.createEmptyBorder(0, UiTokens.SPACE_XS, 0, UiTokens.SPACE_XS));
        }
        refreshColors();
    }

    protected Color lastThemeBackground;

    protected void refreshColors() {
        lastThemeBackground = UiTokens.background();
        textSelectionColor = UiTokens.selectionForeground();
        backgroundSelectionColor = UiTokens.selectionBackground();
        backgroundSelectionNoFocusColor = UiTokens.blend(backgroundSelectionColor, UiTokens.background(), 0.35f);
        textNonSelectionColor = UiTokens.foreground();
        backgroundNonSelectionColor = UiTokens.cardBackground();
        textDisabledColor = UiTokens.disabledForeground();
        if (icon != null) {
            icon.setForeground(textNonSelectionColor);
        }
    }

    protected void refreshColorsIfThemeChanged() {
        Color current = UiTokens.background();
        if ((lastThemeBackground == null) || !lastThemeBackground.equals(current)) {
            refreshColors();
        }
    }

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
        refreshColorsIfThemeChanged();
        Object data = ((DefaultMutableTreeNode)value).getUserObject();

        if (data instanceof TreeNodeData) {
            TreeNodeData tnd = (TreeNodeData)data;
            icon.setIcon(expanded && (tnd.getOpenIcon() != null) ? tnd.getOpenIcon() : tnd.getIcon());
            label.setText(tnd.getLabel());
        } else {
            icon.setIcon(null);
            label.setText("" + data);
        }

        if (selected) {
            label.setOpaque(true);
            if (hasFocus) {
                label.setForeground(textSelectionColor);
                label.setBackground(backgroundSelectionColor);
            } else {
                // 真实失焦状态：保留选中背景但降低对比，避免误显示为当前焦点
                label.setForeground(textNonSelectionColor);
                label.setBackground(backgroundSelectionNoFocusColor);
            }
        } else {
            label.setForeground(textNonSelectionColor);
            label.setOpaque(false);
        }

        return panel;
    }
}
