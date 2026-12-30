/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component;

import org.jd.gui.util.swing.UiTokens;

import javax.swing.*;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 工具栏/查找栏图标按钮：统一 hover/pressed/focus 视觉反馈，并提供可访问名称。
 */
public class IconButton extends JButton {
    protected static final Insets INSETS0 = new Insets(0, 0, 0, 0);

    public IconButton(String text, Action action) {
        setFocusPainted(false);
        setBorderPainted(true);
        setContentAreaFilled(false);
        setOpaque(false);
        setMargin(INSETS0);
        setRolloverEnabled(true);
        setAction(action);
        setText(text);
        setBorder(UiTokens.iconButtonBorder(false, false, false));

        if ((text == null) || text.isEmpty()) {
            Object actionName = (action != null) ? action.getValue(Action.NAME) : null;
            if (actionName != null) {
                getAccessibleContext().setAccessibleName(String.valueOf(actionName));
            }
        } else {
            getAccessibleContext().setAccessibleName(text);
        }
        Object shortDescription = (action != null) ? action.getValue(Action.SHORT_DESCRIPTION) : null;
        if ((shortDescription != null) && (getToolTipText() == null)) {
            setToolTipText(String.valueOf(shortDescription));
        }
        if (getAccessibleContext().getAccessibleDescription() == null && getToolTipText() != null) {
            getAccessibleContext().setAccessibleDescription(getToolTipText());
        }

        addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) { refreshBorder(); }
            @Override public void focusLost(FocusEvent e) { refreshBorder(); }
        });
        addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { refreshBorder(); }
            @Override public void mouseExited(MouseEvent e) { refreshBorder(); }
        });
        getModel().addChangeListener(e -> refreshBorder());
    }

    public IconButton(Action action) {
        this(null, action);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (getBorder() != null) {
            refreshBorder();
        }
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension preferred = super.getPreferredSize();
        int size = UiTokens.toolbarButtonSize();
        return new Dimension(Math.max(preferred.width, size), Math.max(preferred.height, size));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        ButtonModel model = getModel();
        if (model.isEnabled() && (model.isRollover() || (model.isPressed() && model.isArmed()))) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(model.isPressed() && model.isArmed() ? UiTokens.workspaceSelection() : UiTokens.workspaceHover());
            g.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 8, 8);
            g.dispose();
        }
        super.paintComponent(graphics);
    }

    protected void refreshBorder() {
        setBorder(UiTokens.iconButtonBorder(isFocusOwner(), false, false));
    }
}
