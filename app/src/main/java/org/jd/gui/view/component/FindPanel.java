/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component;

import org.jd.gui.service.platform.PlatformService;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.UiTokens;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;

/**
 * 独立查找栏：DocumentListener 统一处理键盘/粘贴/删除/IME 变更，保留 200ms 防抖；
 * 输入框可伸缩，状态区显示匹配/无结果，关闭后由宿主恢复焦点到源码编辑器。
 */
public class FindPanel extends JPanel {
    protected static final int DEBOUNCE_MS = 200;

    protected JComboBox findComboBox;
    protected JCheckBox findCaseSensitive;
    protected JLabel matchStatusLabel;
    protected Color defaultBackgroundColor;
    protected Color errorBackgroundColor;
    protected final javax.swing.Timer findTimer;
    protected final Runnable criteriaChangedCallback;
    protected final Runnable closeCallback;
    protected String lastText = "";

    public FindPanel(ActionListener findNextActionListener,
                     ActionListener findPreviousActionListener,
                     ActionListener findCaseSensitiveActionListener,
                     Runnable criteriaChangedCallback,
                     Color errorBackgroundColor,
                     Runnable closeCallback) {
        super(new BorderLayout(0, 0));
        this.criteriaChangedCallback = (criteriaChangedCallback == null) ? () -> {} : criteriaChangedCallback;
        this.closeCallback = (closeCallback == null) ? () -> {} : closeCallback;
        this.errorBackgroundColor = (errorBackgroundColor == null) ? new Color(0xFF6666) : errorBackgroundColor;
        setVisible(false);

        add(new JLabel("Find: "), BorderLayout.WEST);

        findComboBox = new JComboBox();
        findComboBox.setEditable(true);
        findComboBox.getAccessibleContext().setAccessibleName("Find text");
        JTextComponent editorComponent = (JTextComponent) findComboBox.getEditor().getEditorComponent();
        editorComponent.setOpaque(true);
        defaultBackgroundColor = editorComponent.getBackground();
        findComboBox.setBackground(defaultBackgroundColor);
        // 输入框占据可伸缩空间，限制最大高度避免被纵向拉伸
        Dimension comboPreferred = findComboBox.getPreferredSize();
        findComboBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(22, comboPreferred.height)));

        findTimer = new javax.swing.Timer(DEBOUNCE_MS, e -> {
            ((javax.swing.Timer) e.getSource()).stop();
            this.criteriaChangedCallback.run();
        });
        findTimer.setRepeats(false);

        editorComponent.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onTextChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { onTextChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { onTextChanged(); }
        });
        editorComponent.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    e.consume();
                    closePanel();
                } else if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    e.consume();
                    onEnter(findNextActionListener);
                }
            }
        });
        add(findComboBox, BorderLayout.CENTER);

        JPanel rightPanel = new JPanel();
        rightPanel.setLayout(new BoxLayout(rightPanel, BoxLayout.X_AXIS));
        rightPanel.add(Box.createHorizontalStrut(5));

        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        toolBar.setRollover(true);

        Action nextAction = SwingUtil.newAction("Next", true, findNextActionListener);
        IconButton findNextButton = new IconButton("Next", nextAction);
        findNextButton.getAccessibleContext().setAccessibleName("Find next");
        toolBar.add(findNextButton);
        toolBar.add(Box.createHorizontalStrut(5));

        Action previousAction = SwingUtil.newAction("Previous", true, findPreviousActionListener);
        IconButton findPreviousButton = new IconButton("Previous", previousAction);
        findPreviousButton.getAccessibleContext().setAccessibleName("Find previous");
        toolBar.add(findPreviousButton);
        rightPanel.add(toolBar);

        findCaseSensitive = new JCheckBox();
        findCaseSensitive.setAction(SwingUtil.newAction("Case sensitive", true, findCaseSensitiveActionListener));
        rightPanel.add(findCaseSensitive);

        rightPanel.add(Box.createHorizontalStrut(UiTokens.SPACE_SM));
        matchStatusLabel = new JLabel(" ");
        matchStatusLabel.setForeground(UiTokens.mutedForeground());
        rightPanel.add(matchStatusLabel);
        rightPanel.add(Box.createHorizontalStrut(UiTokens.SPACE_SM));

        IconButton findCloseButton = new IconButton(SwingUtil.newAction(null, null, true, e -> closePanel()));
        findCloseButton.setContentAreaFilled(false);
        findCloseButton.setIcon(SwingUtil.newImageIcon("/org/jd/gui/images/close.gif"));
        findCloseButton.setRolloverIcon(SwingUtil.newImageIcon("/org/jd/gui/images/close_active.gif"));
        findCloseButton.getAccessibleContext().setAccessibleName("Close find panel");
        findCloseButton.setToolTipText("Close find panel (Esc)");
        rightPanel.add(findCloseButton);
        add(rightPanel, BorderLayout.EAST);

        if (PlatformService.getInstance().isMac()) {
            setBorder(BorderFactory.createEmptyBorder(0, 10, 10, 10));
            Border border = BorderFactory.createEmptyBorder();
            findNextButton.setBorder(border);
            findPreviousButton.setBorder(border);
            findCloseButton.setBorder(border);
        } else {
            setBorder(BorderFactory.createEmptyBorder(2, 10, 2, 2));
        }
    }

    protected void onTextChanged() {
        String text = getText();
        if (!lastText.equals(text)) {
            lastText = text;
            if (findTimer.isRunning()) {
                findTimer.stop();
            }
            findTimer.restart();
        }
    }

    protected void onEnter(ActionListener nextListener) {
        if (findTimer.isRunning()) {
            findTimer.stop();
        }
        String str = getText();
        if (str.length() > 1) {
            DefaultComboBoxModel model = (DefaultComboBoxModel) findComboBox.getModel();
            int index = model.getIndexOf(str);
            if (index != -1) {
                findComboBox.removeItemAt(index);
            }
            findComboBox.insertItemAt(str, 0);
            findComboBox.setSelectedIndex(0);
            if (nextListener != null) {
                nextListener.actionPerformed(null);
            }
        }
    }

    protected void closePanel() {
        if (findTimer.isRunning()) {
            findTimer.stop();
        }
        setVisible(false);
        closeCallback.run();
    }

    public String getText() {
        try {
            return findComboBox.getEditor().getItem() == null ? "" : String.valueOf(findComboBox.getEditor().getItem());
        } catch (Exception e) {
            assert ExceptionUtil.printStackTrace(e);
            return "";
        }
    }

    public boolean getCaseSensitive() {
        return findCaseSensitive.isSelected();
    }

    public void showAndFocus() {
        setVisible(true);
        findComboBox.requestFocusInWindow();
        JComponent editorComponent = (JComponent) findComboBox.getEditor().getEditorComponent();
        editorComponent.requestFocusInWindow();
    }

    /** 查找失败/成功时的输入框背景提示。 */
    public void setFound(boolean found) {
        JComponent editorComponent = (JComponent) findComboBox.getEditor().getEditorComponent();
        editorComponent.setBackground(found ? defaultBackgroundColor : errorBackgroundColor);
    }

    public void setMatchStatus(String message, boolean error) {
        matchStatusLabel.setText((message == null || message.isEmpty()) ? " " : message);
        matchStatusLabel.setForeground(error ? UiTokens.errorForeground() : UiTokens.mutedForeground());
    }

    /** 测试辅助：获取输入框当前文档文本长度。 */
    public int getTextLength() {
        JComponent editorComponent = (JComponent) findComboBox.getEditor().getEditorComponent();
        if (editorComponent instanceof JTextField) {
            try {
                JTextField field = (JTextField) editorComponent;
                return field.getDocument().getLength();
            } catch (Exception ignore) {
            }
        }
        return getText().length();
    }
}
