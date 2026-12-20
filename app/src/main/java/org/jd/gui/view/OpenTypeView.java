/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.function.TriConsumer;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.bean.OpenTypeListCellBean;
import org.jd.gui.view.renderer.OpenTypeListCellRenderer;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.*;
import java.awt.event.*;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

public class OpenTypeView {
    public static final int MAX_LINE_COUNT = 80;
    protected static final TypeNameComparator TYPE_NAME_COMPARATOR = new TypeNameComparator();
    public static final Comparator<String> TYPE_COMPARATOR = TYPE_NAME_COMPARATOR;

    protected API api;

    protected JDialog openTypeDialog;
    protected JTextField openTypeEnterTextField;
    protected JLabel openTypeMatchLabel;
    protected JList openTypeList;
    protected Runnable hiddenCallback;

    @SuppressWarnings("unchecked")
    public OpenTypeView(API api, JFrame mainFrame, Consumer<String> changedPatternCallback, TriConsumer<Point, Collection<Container.Entry>, String> selectedTypeCallback) {
        this.api = api;
        // Build GUI
        SwingUtil.invokeLater(() -> {
            openTypeDialog = new JDialog(mainFrame, "Open Type", false);
            openTypeDialog.setResizable(true);

            JPanel panel = new JPanel();
            panel.setBorder(UiTokens.dialogBorder());
            panel.setLayout(new BorderLayout());
            openTypeDialog.add(panel);

            // Box for "Select a type to open"
            Box vbox = Box.createVerticalBox();
            panel.add(vbox, BorderLayout.NORTH);

            Box hbox = Box.createHorizontalBox();
            hbox.add(new JLabel("Select a type to open (* = any string, ? = any character, TZ = TimeZone):"));
            hbox.add(Box.createHorizontalGlue());
            vbox.add(hbox);

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            // Text field
            vbox.add(openTypeEnterTextField = new JTextField(30));
            openTypeEnterTextField.addKeyListener(new KeyAdapter() {
                @Override public void keyTyped(KeyEvent e) {
                    switch (e.getKeyChar()) {
                        case '=': case '(': case ')': case '{': case '}': case '[': case ']':
                            e.consume();
                            break;
                        default:
                            if (Character.isDigit(e.getKeyChar()) && (openTypeEnterTextField.getText().length() == 0)) {
                                // First character can not be a digit
                                e.consume();
                            }
                            break;
                    }
                }
                @Override public void keyPressed(KeyEvent e) {
                    if ((e.getKeyCode() == KeyEvent.VK_DOWN) && (openTypeList.getModel().getSize() > 0)) {
                        openTypeList.setSelectedIndex(0);
                        openTypeList.requestFocus();
                        e.consume();
                    }
                }
            });
            openTypeEnterTextField.addFocusListener(new FocusListener() {
                @Override public void focusGained(FocusEvent e) { openTypeList.clearSelection(); }
                @Override public void focusLost(FocusEvent e) {}
            });
            openTypeEnterTextField.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { call(e); }
                @Override public void removeUpdate(DocumentEvent e) { call(e); }
                @Override public void changedUpdate(DocumentEvent e) { call(e); }
                protected void call(DocumentEvent e) {
                    try {
                        changedPatternCallback.accept(e.getDocument().getText(0, e.getDocument().getLength()));
                    } catch (BadLocationException ex) {
                        assert org.jd.gui.util.exception.ExceptionUtil.printStackTrace(ex);
                    }
                }
            });

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            hbox = Box.createHorizontalBox();
            hbox.add(openTypeMatchLabel = new JLabel("Matching types:"));
            hbox.add(Box.createHorizontalGlue());
            vbox.add(hbox);

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            // List of types
            JScrollPane scrollPane = new JScrollPane(openTypeList = new JList());
            openTypeList.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if ((e.getKeyCode() == KeyEvent.VK_UP) && (openTypeList.getSelectedIndex() == 0)) {
                        openTypeEnterTextField.requestFocus();
                        e.consume();
                    }
                }
            });
            openTypeList.setModel(new DefaultListModel<OpenTypeListCellBean>());
            openTypeList.setCellRenderer(new OpenTypeListCellRenderer());
            openTypeList.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        onTypeSelected(selectedTypeCallback);
                    }
                }
            });
            // 长类型名可横向滚动查看，不再一律禁止水平滚动
            scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            scrollPane.setPreferredSize(new Dimension(600, 280));
            panel.add(scrollPane, BorderLayout.CENTER);

            // Buttons "Open" and "Cancel"
            vbox = Box.createVerticalBox();
            panel.add(vbox, BorderLayout.SOUTH);
            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_MD));
            vbox.add(hbox = Box.createHorizontalBox());
            hbox.add(Box.createHorizontalGlue());
            JButton openTypeOpenButton = new JButton("Open");
            hbox.add(openTypeOpenButton);
            openTypeOpenButton.setEnabled(false);
            openTypeOpenButton.addActionListener(e -> onTypeSelected(selectedTypeCallback));
            hbox.add(Box.createHorizontalStrut(UiTokens.SPACE_XS));
            JButton openTypeCancelButton = new JButton("Cancel");
            hbox.add(openTypeCancelButton);
            Action openTypeCancelActionListener = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent actionEvent) { openTypeDialog.setVisible(false); }
            };
            openTypeCancelButton.addActionListener(openTypeCancelActionListener);

            // Last setup
            JRootPane rootPane = openTypeDialog.getRootPane();
            rootPane.setDefaultButton(openTypeOpenButton);
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "OpenTypeView.cancel");
            rootPane.getActionMap().put("OpenTypeView.cancel", openTypeCancelActionListener);

            openTypeList.addListSelectionListener(e -> openTypeOpenButton.setEnabled(openTypeList.getSelectedValue() != null));

            // 对话框关闭时通知控制器取消后台搜索
            openTypeDialog.addComponentListener(new ComponentAdapter() {
                @Override public void componentHidden(ComponentEvent e) {
                    if (hiddenCallback != null) {
                        hiddenCallback.run();
                    }
                }
            });

            // Prepare to display：先 pack() 再设置最小尺寸
            openTypeDialog.pack();
            SwingUtil.applyMinimumSizeAfterPack(openTypeDialog, mainFrame, UiTokens.DIALOG_MIN_WIDTH, UiTokens.DIALOG_MIN_HEIGHT);
        });
    }

    public void setHiddenCallback(Runnable hiddenCallback) {
        this.hiddenCallback = hiddenCallback;
    }

    public void show() {
        SwingUtil.invokeLater(() -> {
            // Init
            openTypeEnterTextField.selectAll();
            // Show
            openTypeDialog.setVisible(true);
            openTypeEnterTextField.requestFocus();
        });
    }

    public boolean isVisible() { return openTypeDialog.isVisible(); }

    public String getPattern() { return openTypeEnterTextField.getText(); }

    public void showWaitCursor() {
        SwingUtil.invokeLater(() -> {
            openTypeDialog.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
            if (openTypeList.getModel().getSize() == 0) {
                openTypeMatchLabel.setText("Searching types...");
            }
        });
    }

    public void hideWaitCursor() {
        SwingUtil.invokeLater(() -> openTypeDialog.setCursor(Cursor.getDefaultCursor()));
    }

    /**
     * 在 EDT 上仅做列表模型替换；条目元数据已由后台线程构建完成。
     */
    @SuppressWarnings("unchecked")
    public void updateList(List<OpenTypeListCellBean> cells, int totalCount, boolean hasMore) {
        SwingUtil.invokeLater(() -> {
            DefaultListModel<OpenTypeListCellBean> model = (DefaultListModel<OpenTypeListCellBean>)openTypeList.getModel();
            model.removeAllElements();

            if (cells != null) {
                for (OpenTypeListCellBean cell : cells) {
                    model.addElement(cell);
                }
            }
            if (hasMore) {
                model.addElement(null);
            }

            switch (totalCount) {
                case 0:
                    openTypeMatchLabel.setText("Matching types:");
                    break;
                case 1:
                    openTypeMatchLabel.setText("1 matching type:");
                    break;
                default:
                    if (hasMore) {
                        openTypeMatchLabel.setText(totalCount + " matching types (first " + MAX_LINE_COUNT + " shown):");
                    } else {
                        openTypeMatchLabel.setText(totalCount + " matching types:");
                    }
            }
        });
    }

    public void updateList(MapPlaceholder ignored) {
        // 保留签名占位，避免旧调用方编译失败；新代码使用 updateList(List, int, boolean)
    }

    public static final class MapPlaceholder {
    }

    public void focus() {
        SwingUtil.invokeLater(() -> openTypeList.requestFocus());
    }

    protected void onTypeSelected(TriConsumer<Point, Collection<Container.Entry>, String> selectedTypeCallback) {
        SwingUtil.invokeLater(() -> {
            int index = openTypeList.getSelectedIndex();

            if (index != -1) {
                OpenTypeListCellBean selectedCellBean = (OpenTypeListCellBean)openTypeList.getModel().getElementAt(index);
                if (selectedCellBean == null) {
                    return;
                }
                Point listLocation = openTypeList.getLocationOnScreen();
                Rectangle cellBound = openTypeList.getCellBounds(index, index);
                Point leftBottom = new Point(listLocation.x + cellBound.x, listLocation.y + cellBound.y + cellBound.height);
                selectedTypeCallback.accept(leftBottom, selectedCellBean.entries, selectedCellBean.typeName);
            }
        });
    }

    protected static class TypeNameComparator implements Comparator<String> {
        @Override
        public int compare(String tn1, String tn2) {
            int lastPackageSeparatorIndex = tn1.lastIndexOf('/');
            String shortName1 = tn1.substring(lastPackageSeparatorIndex+1);

            lastPackageSeparatorIndex = tn2.lastIndexOf('/');
            String shortName2 = tn2.substring(lastPackageSeparatorIndex+1);

            return shortName1.compareTo(shortName2);
        }
    }
}
