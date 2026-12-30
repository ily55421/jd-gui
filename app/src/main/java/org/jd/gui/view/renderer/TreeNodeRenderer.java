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
    protected Color textDisabledColor;

    protected Color selectionFill;
    protected JPanel panel;
    protected JLabel icon, label;

    public TreeNodeRenderer() {
        panel = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (selectionFill != null) {
                    Graphics2D g = (Graphics2D) graphics.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(selectionFill);
                    g.fillRoundRect(0, 1, getWidth(), Math.max(0, getHeight() - 2), 7, 7);
                    g.dispose();
                }
            }
        };
        panel.add(icon = new JLabel(), BorderLayout.WEST);
        panel.add(label = new JLabel(), BorderLayout.CENTER);
        panel.setOpaque(false);

        icon.setOpaque(false);
        icon.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
        label.setBorder(BorderFactory.createEmptyBorder(0, UiTokens.SPACE_XS, 0, UiTokens.SPACE_SM));
        refreshColors();
    }

    protected Color lastThemeBackground;

    protected void refreshColors() {
        lastThemeBackground = UiTokens.background();
        backgroundSelectionColor = UiTokens.workspaceSelection();
        backgroundSelectionNoFocusColor = UiTokens.blend(backgroundSelectionColor, UiTokens.workspaceBackground(), 0.45f);
        textSelectionColor = UiTokens.ensureContrast(UiTokens.foreground(), backgroundSelectionColor, UiTokens.BODY_CONTRAST_RATIO);
        textNonSelectionColor = UiTokens.ensureContrast(UiTokens.foreground(), UiTokens.workspaceBackground(), UiTokens.BODY_CONTRAST_RATIO);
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
        label.setFont(tree.getFont());
        Object data = ((DefaultMutableTreeNode)value).getUserObject();

        if (data instanceof TreeNodeData) {
            TreeNodeData tnd = (TreeNodeData)data;
            icon.setIcon(expanded && (tnd.getOpenIcon() != null) ? tnd.getOpenIcon() : tnd.getIcon());
            label.setText(tnd.getLabel());
        } else {
            icon.setIcon(null);
            label.setText("" + data);
        }

        selectionFill = selected ? (hasFocus ? backgroundSelectionColor : backgroundSelectionNoFocusColor) : null;
        label.setForeground(!tree.isEnabled() ? textDisabledColor
                : selected && hasFocus ? textSelectionColor : textNonSelectionColor);

        return panel;
    }
}
