/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.ContainerEntryGettable;
import org.jd.gui.api.feature.TreeNodeExpandable;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.model.container.DelegatingFilterContainer;
import org.jd.gui.spi.TreeNodeFactory;
import org.jd.gui.util.function.TriConsumer;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.component.Tree;
import org.jd.gui.view.component.panel.AsyncTreeLoader;
import org.jd.gui.view.renderer.TreeNodeRenderer;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.*;
import java.net.URI;
import java.util.*;
import java.util.function.BiConsumer;

public class SearchInConstantPoolsView<T extends DefaultMutableTreeNode & ContainerEntryGettable & UriGettable> {
    protected static final ContainerComparator CONTAINER_COMPARATOR = new ContainerComparator();

    public static final int SEARCH_TYPE = 1;
    public static final int SEARCH_CONSTRUCTOR = 2;
    public static final int SEARCH_METHOD = 4;
    public static final int SEARCH_FIELD = 8;
    public static final int SEARCH_STRING = 16;
    public static final int SEARCH_MODULE = 32;
    public static final int SEARCH_DECLARATION = 64;
    public static final int SEARCH_REFERENCE = 128;

    protected API api;
    protected Set<URI> accepted = new HashSet<>();
    protected Set<URI> expanded = new HashSet<>();
    protected AsyncTreeLoader asyncTreeLoader;
    protected long treeGeneration = 0L;
    protected JDialog searchInConstantPoolsDialog;
    protected JTextField searchInConstantPoolsEnterTextField;
    protected JLabel searchInConstantPoolsLabel;
    protected JCheckBox searchInConstantPoolsCheckBoxType;
    protected JCheckBox searchInConstantPoolsCheckBoxField;
    protected JCheckBox searchInConstantPoolsCheckBoxConstructor;
    protected JCheckBox searchInConstantPoolsCheckBoxMethod;
    protected JCheckBox searchInConstantPoolsCheckBoxString;
    protected JCheckBox searchInConstantPoolsCheckBoxModule;
    protected JCheckBox searchInConstantPoolsCheckBoxDeclarations;
    protected JCheckBox searchInConstantPoolsCheckBoxReferences;
    protected Tree searchInConstantPoolsTree;
    protected Runnable hiddenCallback;

    @SuppressWarnings("unchecked")
    public SearchInConstantPoolsView(
            API api, JFrame mainFrame,
            BiConsumer<String, Integer> changedPatternCallback,
            TriConsumer<URI, String, Integer> selectedTypeCallback) {
        this.api = api;
        this.asyncTreeLoader = new AsyncTreeLoader(api,
                org.jd.gui.util.concurrent.TaskManager.getInstance().scope("constant-pool-search-view"));
        // Build GUI
        SwingUtil.invokeLater(() -> {
            searchInConstantPoolsDialog = new JDialog(mainFrame, "Search", false);
            searchInConstantPoolsDialog.setResizable(true);

            JPanel panel = new JPanel();
            panel.setBorder(UiTokens.dialogBorder());
            panel.setLayout(new BorderLayout());
            searchInConstantPoolsDialog.add(panel);

            // Box for search criteria
            Box vbox = Box.createVerticalBox();

            Box hbox = Box.createHorizontalBox();
            hbox.add(new JLabel("Search string (* = any string, ? = any character):"));
            hbox.add(Box.createHorizontalGlue());
            vbox.add(hbox);

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            // Text field
            vbox.add(searchInConstantPoolsEnterTextField = new JTextField(30));
            searchInConstantPoolsEnterTextField.addKeyListener(new KeyAdapter() {
                @Override public void keyTyped(KeyEvent e)  {
                    switch (e.getKeyChar()) {
                        case '=': case '(': case ')': case '{': case '}': case '[': case ']':
                            e.consume();
                            break;
                        default:
                            if (Character.isDigit(e.getKeyChar()) && (searchInConstantPoolsEnterTextField.getText().length() == 0)) {
                                // First character can not be a digit
                                e.consume();
                            }
                            break;
                    }
                }
                @Override public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_DOWN) {
                        DefaultMutableTreeNode root = (DefaultMutableTreeNode)searchInConstantPoolsTree.getModel().getRoot();
                        if (root.getChildCount() > 0) {
                            searchInConstantPoolsTree.requestFocus();
                            if (searchInConstantPoolsTree.getSelectionCount() == 0) {
                                searchInConstantPoolsTree.setSelectionPath(new TreePath(((DefaultMutableTreeNode)root.getChildAt(0)).getPath()));
                            }
                            e.consume();
                        }
                    }
                }
            });
            searchInConstantPoolsEnterTextField.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { call(); }
                @Override public void removeUpdate(DocumentEvent e) { call(); }
                @Override public void changedUpdate(DocumentEvent e) { call(); }
                protected void call() { changedPatternCallback.accept(searchInConstantPoolsEnterTextField.getText(), getFlags()); }
            });

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            hbox = Box.createHorizontalBox();
            vbox.add(hbox);

            JPanel subpanel = new JPanel();
            subpanel.setBorder(BorderFactory.createTitledBorder("Search For"));
            subpanel.setLayout(new BorderLayout());
            hbox.add(subpanel);

            Box subhbox = Box.createHorizontalBox();
            subpanel.add(subhbox, BorderLayout.WEST);

            ItemListener checkBoxListener = (e) -> {
                changedPatternCallback.accept(searchInConstantPoolsEnterTextField.getText(), getFlags());
                searchInConstantPoolsEnterTextField.requestFocus();
            };

            JPanel subsubpanel = new JPanel();
            subsubpanel.setLayout(new GridLayout(2, 1));
            subsubpanel.add(searchInConstantPoolsCheckBoxType = new JCheckBox("Type", true));
            searchInConstantPoolsCheckBoxType.addItemListener(checkBoxListener);
            subsubpanel.add(searchInConstantPoolsCheckBoxField = new JCheckBox("Field"));
            searchInConstantPoolsCheckBoxField.addItemListener(checkBoxListener);
            subhbox.add(subsubpanel);

            subsubpanel = new JPanel();
            subsubpanel.setLayout(new GridLayout(2, 1));
            subsubpanel.add(searchInConstantPoolsCheckBoxConstructor = new JCheckBox("Constructor"));
            searchInConstantPoolsCheckBoxConstructor.addItemListener(checkBoxListener);
            subsubpanel.add(searchInConstantPoolsCheckBoxMethod = new JCheckBox("Method"));
            searchInConstantPoolsCheckBoxMethod.addItemListener(checkBoxListener);
            subhbox.add(subsubpanel);

            subsubpanel = new JPanel();
            subsubpanel.setLayout(new GridLayout(2, 1));
            subsubpanel.add(searchInConstantPoolsCheckBoxString = new JCheckBox("String Constant"));
            searchInConstantPoolsCheckBoxString.addItemListener(checkBoxListener);
            subsubpanel.add(searchInConstantPoolsCheckBoxModule = new JCheckBox("Java Module"));
            searchInConstantPoolsCheckBoxModule.addItemListener(checkBoxListener);
            subhbox.add(subsubpanel);

            subpanel = new JPanel();
            subpanel.setBorder(BorderFactory.createTitledBorder("Limit To"));
            subpanel.setLayout(new BorderLayout());
            hbox.add(subpanel);

            subhbox = Box.createHorizontalBox();
            subpanel.add(subhbox, BorderLayout.WEST);

            subsubpanel = new JPanel();
            subsubpanel.setLayout(new GridLayout(2, 1));
            subsubpanel.add(searchInConstantPoolsCheckBoxDeclarations = new JCheckBox("Declarations", true));
            searchInConstantPoolsCheckBoxDeclarations.addItemListener(checkBoxListener);
            subsubpanel.add(searchInConstantPoolsCheckBoxReferences = new JCheckBox("References", true));
            searchInConstantPoolsCheckBoxReferences.addItemListener(checkBoxListener);
            subhbox.add(subsubpanel);

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            hbox = Box.createHorizontalBox();
            hbox.add(searchInConstantPoolsLabel = new JLabel("Matching types:"));
            hbox.add(Box.createHorizontalGlue());
            vbox.add(hbox);

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_SM));
            panel.add(vbox, BorderLayout.NORTH);

            JScrollPane scrollPane = new JScrollPane(searchInConstantPoolsTree = new Tree());
            searchInConstantPoolsTree.setShowsRootHandles(true);
            searchInConstantPoolsTree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
            searchInConstantPoolsTree.setCellRenderer(new TreeNodeRenderer());
            searchInConstantPoolsTree.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_UP) {
                        if (searchInConstantPoolsTree.getLeadSelectionRow() == 0) {
                            searchInConstantPoolsEnterTextField.requestFocus();
                            e.consume();
                        }
                    }
                }
            });
            searchInConstantPoolsTree.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        T node = (T)searchInConstantPoolsTree.getLastSelectedPathComponent();
                        if (node != null) {
                            selectedTypeCallback.accept(node.getUri(), searchInConstantPoolsEnterTextField.getText(), getFlags());
                        }
                    }
                }
            });
            searchInConstantPoolsTree.addTreeExpansionListener(new TreeExpansionListener() {
                @Override public void treeExpanded(TreeExpansionEvent e) {
                    DefaultTreeModel model = (DefaultTreeModel)searchInConstantPoolsTree.getModel();
                    T node = (T)e.getPath().getLastPathComponent();
                    expandPathAsync(node, model, treeGeneration);
                }
                @Override public void treeCollapsed(TreeExpansionEvent e) {}
            });
            // 长包名/字符串可横向滚动查看
            scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            scrollPane.setPreferredSize(new Dimension(600, 280));
            panel.add(scrollPane, BorderLayout.CENTER);

            vbox = Box.createVerticalBox();

            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_MD));

            hbox = Box.createHorizontalBox();
            hbox.add(Box.createHorizontalGlue());
            JButton searchInConstantPoolsOpenButton = new JButton("Open");
            hbox.add(searchInConstantPoolsOpenButton);
            searchInConstantPoolsOpenButton.setEnabled(false);
            Action searchInConstantPoolsOpenActionListener = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent actionEvent) {
                    T selectedTreeNode = (T)searchInConstantPoolsTree.getLastSelectedPathComponent();
                    if (selectedTreeNode != null) {
                        selectedTypeCallback.accept(selectedTreeNode.getUri(), searchInConstantPoolsEnterTextField.getText(), getFlags());
                    }
                }
            };
            searchInConstantPoolsOpenButton.addActionListener(searchInConstantPoolsOpenActionListener);
            hbox.add(Box.createHorizontalStrut(UiTokens.SPACE_XS));
            JButton searchInConstantPoolsCancelButton = new JButton("Cancel");
            hbox.add(searchInConstantPoolsCancelButton);
            Action searchInConstantPoolsCancelActionListener = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent actionEvent) { searchInConstantPoolsDialog.setVisible(false); }
            };
            searchInConstantPoolsCancelButton.addActionListener(searchInConstantPoolsCancelActionListener);

            vbox.add(hbox);

            panel.add(vbox, BorderLayout.SOUTH);

            // Last setup
            JRootPane rootPane = searchInConstantPoolsDialog.getRootPane();
            rootPane.setDefaultButton(searchInConstantPoolsOpenButton);
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "SearchInConstantPoolsView.cancel");
            rootPane.getActionMap().put("SearchInConstantPoolsView.cancel", searchInConstantPoolsCancelActionListener);

            // 对话框关闭时通知控制器取消后台搜索
            searchInConstantPoolsDialog.addComponentListener(new ComponentAdapter() {
                @Override public void componentHidden(ComponentEvent e) {
                    if (hiddenCallback != null) {
                        hiddenCallback.run();
                    }
                }
            });

            searchInConstantPoolsEnterTextField.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) {
                    searchInConstantPoolsTree.clearSelection();
                    searchInConstantPoolsOpenButton.setEnabled(false);
                }
            });

            searchInConstantPoolsTree.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) {
                    searchInConstantPoolsOpenButton.setEnabled(searchInConstantPoolsTree.getSelectionCount() > 0);
                }
            });

            // Prepare to display：先 pack() 再设置最小尺寸
            searchInConstantPoolsDialog.pack();
            SwingUtil.applyMinimumSizeAfterPack(searchInConstantPoolsDialog, mainFrame, UiTokens.DIALOG_MIN_WIDTH, UiTokens.DIALOG_MIN_HEIGHT);
        });
    }

    /**
     * 逐层异步展开到首个叶子并选中；不在 EDT 递归 populate 整棵结果树。
     */
    @SuppressWarnings("unchecked")
    protected void expandPathAsync(final T node, final DefaultTreeModel model, final long generation) {
        if ((generation != treeGeneration) || (asyncTreeLoader == null) || asyncTreeLoader.isDisposed()) {
            return;
        }
        if (node instanceof TreeNodeExpandable) {
            if (asyncTreeLoader.getState(node) != AsyncTreeLoader.State.LOADED) {
                asyncTreeLoader.loadOrRetry(node, model, () -> {
                    if (generation != treeGeneration) {
                        return;
                    }
                    filterAccepted(model, node);
                    expandPathAsync(node, model, generation);
                });
                return;
            }
            filterAccepted(model, node);
        }
        if (node.getChildCount() == 0) {
            searchInConstantPoolsTree.setSelectionPath(new TreePath(node.getPath()));
            return;
        }
        expandPathAsync((T) node.getChildAt(0), model, generation);
    }

    @SuppressWarnings("unchecked")
    protected void filterAccepted(DefaultTreeModel model, T node) {
        for (int i = node.getChildCount() - 1; i >= 0; i--) {
            T child = (T) node.getChildAt(i);
            if ((child instanceof UriGettable) && !accepted.contains(((UriGettable) child).getUri())) {
                model.removeNodeFromParent(child);
            }
        }
    }

    public void setHiddenCallback(Runnable hiddenCallback) {
        this.hiddenCallback = hiddenCallback;
    }

    public void show() {
        SwingUtil.invokeLater(() -> {
            searchInConstantPoolsEnterTextField.selectAll();
            // Show
            searchInConstantPoolsDialog.setVisible(true);
            searchInConstantPoolsEnterTextField.requestFocus();
        });
    }

    public boolean isVisible() { return searchInConstantPoolsDialog.isVisible(); }

    public String getPattern() { return searchInConstantPoolsEnterTextField.getText(); }

    public int getFlags() {
        int flags = 0;

        if (searchInConstantPoolsCheckBoxType.isSelected())
            flags += SEARCH_TYPE;
        if (searchInConstantPoolsCheckBoxConstructor.isSelected())
            flags += SEARCH_CONSTRUCTOR;
        if (searchInConstantPoolsCheckBoxMethod.isSelected())
            flags += SEARCH_METHOD;
        if (searchInConstantPoolsCheckBoxField.isSelected())
            flags += SEARCH_FIELD;
        if (searchInConstantPoolsCheckBoxString.isSelected())
            flags += SEARCH_STRING;
        if (searchInConstantPoolsCheckBoxModule.isSelected())
            flags += SEARCH_MODULE;
        if (searchInConstantPoolsCheckBoxDeclarations.isSelected())
            flags += SEARCH_DECLARATION;
        if (searchInConstantPoolsCheckBoxReferences.isSelected())
            flags += SEARCH_REFERENCE;

        return flags;
    }

    public void showWaitCursor() {
        SwingUtil.invokeLater(() -> {
            searchInConstantPoolsDialog.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
            if (((javax.swing.tree.DefaultMutableTreeNode)searchInConstantPoolsTree.getModel().getRoot()).getChildCount() == 0) {
                searchInConstantPoolsLabel.setText("Searching entries...");
            }
        });
    }

    public void hideWaitCursor() {
        SwingUtil.invokeLater(() -> searchInConstantPoolsDialog.setCursor(Cursor.getDefaultCursor()));
    }

    @SuppressWarnings("unchecked")
    public void updateTree(Collection<DelegatingFilterContainer> containers, int matchingTypeCount) {
        SwingUtil.invokeLater(() -> {
            DefaultTreeModel model = (DefaultTreeModel)searchInConstantPoolsTree.getModel();
            T root = (T)model.getRoot();

            // Reset tree nodes
            root.removeAllChildren();
            final long generation = ++treeGeneration;
            if (asyncTreeLoader != null) {
                asyncTreeLoader.dispose();
            }
            asyncTreeLoader = new AsyncTreeLoader(api,
                    org.jd.gui.util.concurrent.TaskManager.getInstance().scope("constant-pool-search-view"));

            accepted.clear();
            expanded.clear();

            if (containers != null) {
                ArrayList<DelegatingFilterContainer> list = new ArrayList<>(containers);

                list.sort(CONTAINER_COMPARATOR);

                for (DelegatingFilterContainer container : list) {
                    // Init uri set
                    accepted.addAll(container.getUris());
                    // Populate tree（根节点轻量创建，子路径后台逐层加载）
                    Container.Entry parentEntry = container.getRoot().getParent();
                    TreeNodeFactory treeNodeFactory = api.getTreeNodeFactory(parentEntry);

                    if (treeNodeFactory != null) {
                        DefaultMutableTreeNode node = treeNodeFactory.make(api, parentEntry);
                        if (node != null) {
                            root.add(node);
                        }
                    }
                }

                model.reload();
                // 异步展开并选中第一个匹配叶节点
                expandPathAsync(root, model, generation);
            } else {
                model.reload();
            }

            // Update matching item counter
            switch (matchingTypeCount) {
                case 0:
                    searchInConstantPoolsLabel.setText("Matching entries:");
                    break;
                case 1:
                    searchInConstantPoolsLabel.setText("1 matching entry:");
                    break;
                default:
                    searchInConstantPoolsLabel.setText(matchingTypeCount + " matching entries:");
            }
        });
    }

    public void dispose() {
        treeGeneration++;
        if (asyncTreeLoader != null) {
            asyncTreeLoader.dispose();
        }
    }

    protected static class ContainerComparator implements Comparator<Container> {
        @Override
        public int compare(Container c1, Container c2) {
            return c1.getRoot().getUri().compareTo(c2.getRoot().getUri());
        }
    }
}
