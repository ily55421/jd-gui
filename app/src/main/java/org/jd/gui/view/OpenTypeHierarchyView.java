/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.api.model.TreeNodeData;
import org.jd.gui.api.model.Type;
import org.jd.gui.spi.TypeFactory;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.function.TriConsumer;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.component.Tree;
import org.jd.gui.view.renderer.TreeNodeRenderer;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

public class OpenTypeHierarchyView {
    protected static final ImageIcon ROOT_CLASS_ICON = new ImageIcon(OpenTypeHierarchyView.class.getClassLoader().getResource("org/jd/gui/images/generate_class.png"));
    protected static final ImageIcon ROOT_INTERFACE_ICON = new ImageIcon(OpenTypeHierarchyView.class.getClassLoader().getResource("org/jd/gui/images/generate_int.png"));

    public static final int MAX_HIERARCHY_NODES = 500;
    public static final int MAX_HIERARCHY_DEPTH = 32;

    protected static final TreeNodeComparator TREE_NODE_COMPARATOR = new TreeNodeComparator();

    protected API api;

    protected JDialog openTypeHierarchyDialog;
    protected Tree openTypeHierarchyTree;

    protected TriConsumer<Point, Collection<Container.Entry>, String> selectedTypeCallback;
    protected BiConsumer<Container.Entry, String> reloadCallback;
    protected Container.Entry currentEntry;
    protected String currentTypeName;

    public OpenTypeHierarchyView(API api, JFrame mainFrame, TriConsumer<Point, Collection<Container.Entry>, String> selectedTypeCallback) {
        this.api = api;
        this.selectedTypeCallback = selectedTypeCallback;
        // Build GUI
        SwingUtil.invokeLater(() -> {
            openTypeHierarchyDialog = new JDialog(mainFrame, "Hierarchy Type", false);
            openTypeHierarchyDialog.setResizable(true);

            JPanel panel = new JPanel();
            panel.setBorder(UiTokens.dialogBorder());
            panel.setLayout(new BorderLayout());
            openTypeHierarchyDialog.add(panel);

            openTypeHierarchyTree = new Tree();
            openTypeHierarchyTree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
            openTypeHierarchyTree.setCellRenderer(new TreeNodeRenderer());
            openTypeHierarchyTree.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        onTypeSelected();
                    }
                }
            });
            openTypeHierarchyTree.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_F4) {
                        TreeNode node = (TreeNode)openTypeHierarchyTree.getLastSelectedPathComponent();
                        if ((node != null) && (reloadCallback != null)) {
                            reloadCallback.accept(node.entry, node.typeName);
                        }
                    }
                }
            });

            JScrollPane scrollPane = new JScrollPane(openTypeHierarchyTree);
            // 长类型/包名可横向滚动查看
            scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            scrollPane.setPreferredSize(new Dimension(600, 280));
            panel.add(scrollPane, BorderLayout.CENTER);

            // Buttons "Open" and "Cancel"
            Box vbox = Box.createVerticalBox();
            panel.add(vbox, BorderLayout.SOUTH);
            vbox.add(Box.createVerticalStrut(UiTokens.SPACE_MD));
            Box hbox = Box.createHorizontalBox();
            vbox.add(hbox);
            hbox.add(Box.createHorizontalGlue());
            JButton openTypeHierarchyOpenButton = new JButton("Open");
            hbox.add(openTypeHierarchyOpenButton);
            openTypeHierarchyOpenButton.setEnabled(false);
            openTypeHierarchyOpenButton.addActionListener(e -> onTypeSelected());
            hbox.add(Box.createHorizontalStrut(UiTokens.SPACE_XS));
            JButton openTypeHierarchyCancelButton = new JButton("Cancel");
            hbox.add(openTypeHierarchyCancelButton);
            Action openTypeHierarchyCancelActionListener = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent actionEvent) { openTypeHierarchyDialog.setVisible(false); }
            };
            openTypeHierarchyCancelButton.addActionListener(openTypeHierarchyCancelActionListener);

            openTypeHierarchyTree.addTreeSelectionListener(e -> {
                Object o = openTypeHierarchyTree.getLastSelectedPathComponent();
                if (o != null) {
                    o = ((TreeNode)o).entry;
                }
                openTypeHierarchyOpenButton.setEnabled(o != null);
            });

            // Last setup
            JRootPane rootPane = openTypeHierarchyDialog.getRootPane();
            rootPane.setDefaultButton(openTypeHierarchyOpenButton);
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "OpenTypeHierarchyView.cancel");
            rootPane.getActionMap().put("OpenTypeHierarchyView.cancel", openTypeHierarchyCancelActionListener);

            // Prepare to display：先 pack() 再设置最小尺寸
            openTypeHierarchyDialog.pack();
            SwingUtil.applyMinimumSizeAfterPack(openTypeHierarchyDialog, mainFrame, UiTokens.DIALOG_MIN_WIDTH, UiTokens.DIALOG_MIN_HEIGHT);
        });
    }

    public void setReloadCallback(BiConsumer<Container.Entry, String> reloadCallback) {
        this.reloadCallback = reloadCallback;
    }

    /**
     * EDT 调用：先展示加载状态，避免层级计算期间对话框无响应。
     */
    public void showLoading(Container.Entry entry, String typeName) {
        this.currentEntry = entry;
        this.currentTypeName = typeName;
        SwingUtil.invokeLater(() -> {
            DefaultTreeModel model = (DefaultTreeModel)openTypeHierarchyTree.getModel();
            DefaultMutableTreeNode root = (DefaultMutableTreeNode)model.getRoot();
            root.removeAllChildren();
            root.add(new DefaultMutableTreeNode(new TreeNodeBean("Loading hierarchy...", null)));
            model.reload();
            openTypeHierarchyDialog.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
            if (!openTypeHierarchyDialog.isVisible()) {
                openTypeHierarchyDialog.setVisible(true);
            }
            openTypeHierarchyTree.requestFocus();
        });
    }

    /**
     * EDT 调用：把后台构建好的 DTO 树一次性转换为 Swing 节点。
     */
    public void showModel(final HierarchyModel hierarchyModel) {
        SwingUtil.invokeLater(() -> {
            openTypeHierarchyDialog.setCursor(Cursor.getDefaultCursor());

            DefaultTreeModel model = (DefaultTreeModel)openTypeHierarchyTree.getModel();
            DefaultMutableTreeNode root = (DefaultMutableTreeNode)model.getRoot();
            root.removeAllChildren();

            if ((hierarchyModel == null) || (hierarchyModel.root == null)) {
                root.add(new DefaultMutableTreeNode(new TreeNodeBean("No hierarchy information", null)));
                model.reload();
                return;
            }

            IdentityHashMap<HierarchyNode, TreeNode> nodeMap = new IdentityHashMap<>();
            TreeNode rootTreeNode = toTreeNode(hierarchyModel.root, nodeMap);
            root.add(rootTreeNode);
            model.reload();

            TreeNode selectedTreeNode = nodeMap.get(hierarchyModel.selectedNode);
            if (selectedTreeNode != null) {
                TreePath path = new TreePath(selectedTreeNode.getPath());
                openTypeHierarchyTree.expandPath(path);
                openTypeHierarchyTree.makeVisible(path);
                Rectangle bounds = openTypeHierarchyTree.getPathBounds(path);

                if (bounds != null) {
                    bounds.x = 0;
                    Rectangle lastRowBounds = openTypeHierarchyTree.getRowBounds(openTypeHierarchyTree.getRowCount()-1);

                    if (lastRowBounds != null) {
                        bounds.y = Math.max(bounds.y-30, 0);
                        bounds.height = Math.min(bounds.height+bounds.y+60, lastRowBounds.height+lastRowBounds.y) - bounds.y;
                    }

                    openTypeHierarchyTree.scrollRectToVisible(bounds);
                    openTypeHierarchyTree.scrollPathToVisible(path);
                    openTypeHierarchyTree.fireVisibleDataPropertyChange();
                }
                openTypeHierarchyTree.setSelectionPath(path);
            }
        });
    }

    protected TreeNode toTreeNode(HierarchyNode node, Map<HierarchyNode, TreeNode> nodeMap) {
        TreeNode treeNode = new TreeNode(node.entry, node.typeName, node.entries, new TreeNodeBean(node.label, node.icon));
        nodeMap.put(node, treeNode);

        if (node.children != null) {
            for (HierarchyNode child : node.children) {
                treeNode.add(toTreeNode(child, nodeMap));
            }
        }

        return treeNode;
    }

    public boolean isVisible() { return openTypeHierarchyDialog.isVisible(); }

    public Container.Entry getCurrentEntry() { return currentEntry; }

    public String getCurrentTypeName() { return currentTypeName; }

    public void showWaitCursor() {
        SwingUtil.invokeLater(() -> openTypeHierarchyDialog.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)));
    }

    public void hideWaitCursor() {
        SwingUtil.invokeLater(() -> openTypeHierarchyDialog.setCursor(Cursor.getDefaultCursor()));
    }

    public void focus() {
        SwingUtil.invokeLater(() -> openTypeHierarchyTree.requestFocus());
    }

    protected void onTypeSelected() {
        TreeNode selectedTreeNode = (TreeNode)openTypeHierarchyTree.getLastSelectedPathComponent();

        if ((selectedTreeNode != null) && (selectedTreeNode.entries != null) && !selectedTreeNode.entries.isEmpty()) {
            TreePath path = new TreePath(selectedTreeNode.getPath());
            Rectangle bounds = openTypeHierarchyTree.getPathBounds(path);
            if (bounds == null) {
                return;
            }
            Point listLocation = openTypeHierarchyTree.getLocationOnScreen();
            Point leftBottom = new Point(listLocation.x+bounds.x, listLocation.y+bounds.y+bounds.height);
            selectedTypeCallback.accept(leftBottom, selectedTreeNode.entries, selectedTreeNode.typeName);
        }
    }

    // --- Immutable DTO model built on background thread --- //

    public static class HierarchyNode {
        public final Container.Entry entry;
        public final String typeName;
        public final List<Container.Entry> entries;
        public final String label;
        public final Icon icon;
        public final List<HierarchyNode> children = new ArrayList<>();

        public HierarchyNode(Container.Entry entry, String typeName, List<Container.Entry> entries, String label, Icon icon) {
            this.entry = entry;
            this.typeName = typeName;
            this.entries = entries;
            this.label = label;
            this.icon = icon;
        }
    }

    public static class HierarchyModel {
        public final HierarchyNode root;
        public final List<HierarchyNode> selectedPath;
        public final HierarchyNode selectedNode;

        public HierarchyModel(HierarchyNode root, List<HierarchyNode> selectedPath, HierarchyNode selectedNode) {
            this.root = root;
            this.selectedPath = selectedPath;
            this.selectedNode = selectedNode;
        }
    }

    /**
     * 后台构建层级 DTO，带节点数/深度上限与取消检查。不访问任何 Swing 组件。
     */
    public static HierarchyModel buildHierarchy(API api, Collection<Future<Indexes>> collectionOfFutureIndexes,
            Container.Entry entry, String typeName, BooleanSupplier cancelled) {
        HierarchyBuilder builder = new HierarchyBuilder(api,
                (collectionOfFutureIndexes == null) ? Collections.<Future<Indexes>>emptyList() : new ArrayList<>(collectionOfFutureIndexes),
                cancelled);
        return builder.build(entry, typeName);
    }

    protected static class HierarchyBuilder {
        protected API api;
        protected Collection<Future<Indexes>> futures;
        protected BooleanSupplier cancelled;
        protected int nodeCount = 0;
        protected boolean truncated = false;

        HierarchyBuilder(API api, Collection<Future<Indexes>> futures, BooleanSupplier cancelled) {
            this.api = api;
            this.futures = futures;
            this.cancelled = cancelled;
        }

        HierarchyModel build(Container.Entry entry, String typeName) {
            if (isCancelled() || (entry == null) || (typeName == null)) {
                return null;
            }

            HierarchyNode selectedNode = createNode(entry, typeName, 0, new HashSet<String>());
            if (selectedNode == null || isCancelled()) {
                return null;
            }

            HierarchyNode root = createParentNode(selectedNode, 0, new HashSet<String>());
            List<HierarchyNode> path = new ArrayList<>();
            findPath(root, selectedNode, path);
            return new HierarchyModel(root, path, selectedNode);
        }

        protected boolean isCancelled() {
            return cancelled.getAsBoolean() || Thread.currentThread().isInterrupted();
        }

        protected boolean reserveNode() {
            if (nodeCount >= MAX_HIERARCHY_NODES) {
                truncated = true;
                return false;
            }
            nodeCount++;
            return true;
        }

        protected Type resolveType(Container.Entry entry, String typeName) {
            try {
                TypeFactory factory = api.getTypeFactory(entry);
                return (factory == null) ? null : factory.make(api, entry, typeName);
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
                return null;
            }
        }

        protected HierarchyNode createBaseNode(Container.Entry entry, String typeName) {
            if (entry == null || isCancelled()) {
                return null;
            }
            Type type = resolveType(entry, typeName);
            if (type == null) {
                return null;
            }
            String realName = type.getName();
            List<Container.Entry> entries = getEntries(realName);
            String label = (type.getDisplayPackageName() != null)
                    ? type.getDisplayTypeName() + " - " + type.getDisplayPackageName()
                    : type.getDisplayTypeName();
            return new HierarchyNode(entry, realName, entries, label, type.getIcon());
        }

        protected HierarchyNode createNode(Container.Entry entry, String typeName, int depth, Set<String> pathTypes) {
            if (isCancelled() || (entry == null) || (typeName == null) || (depth > MAX_HIERARCHY_DEPTH) || !pathTypes.add(typeName)) {
                return null;
            }
            try {
                if (!reserveNode()) {
                    return null;
                }
                HierarchyNode node = createBaseNode(entry, typeName);
                if (node == null) {
                    return null;
                }
                populateChildren(node, null, depth, pathTypes);
                return node;
            } finally {
                pathTypes.remove(typeName);
            }
        }

        protected Container.Entry pickEntry(List<Container.Entry> entries, Container.Entry reference) {
            if ((entries == null) || entries.isEmpty()) {
                return null;
            }
            if (reference != null) {
                Container preferredContainer = reference.getContainer();
                for (Container.Entry candidate : entries) {
                    if (candidate.getContainer() == preferredContainer) {
                        return candidate;
                    }
                }
            }
            return entries.get(0);
        }

        /**
         * 为祖先节点填充 subtype 兄弟节点；activeChild 为当前选中链路中的子节点。
         */
        protected void populateChildren(HierarchyNode parent, HierarchyNode activeChild, int depth, Set<String> pathTypes) {
            if (isCancelled() || (depth >= MAX_HIERARCHY_DEPTH)) {
                return;
            }

            List<String> subTypeNames = getSubTypeNames(parent.typeName);
            if (subTypeNames.isEmpty()) {
                return;
            }

            Container.Entry reference = parent.entry;
            if (reference == null && activeChild != null) {
                reference = activeChild.entry;
            }

            ArrayList<HierarchyNode> children = new ArrayList<>();

            for (String subTypeName : subTypeNames) {
                if (isCancelled()) {
                    return;
                }
                if ((activeChild != null) && subTypeName.equals(activeChild.typeName)) {
                    children.add(activeChild);
                    continue;
                }
                List<Container.Entry> entries = getEntries(subTypeName);
                Container.Entry childEntry = pickEntry(entries, reference);
                if (childEntry != null) {
                    if (nodeCount >= MAX_HIERARCHY_NODES) {
                        truncated = true;
                        break;
                    }
                    HierarchyNode childNode = createNode(childEntry, subTypeName, depth + 1, pathTypes);
                    if (childNode != null) {
                        children.add(childNode);
                    }
                }
            }

            children.sort(new Comparator<HierarchyNode>() {
                @Override public int compare(HierarchyNode n1, HierarchyNode n2) {
                    String l1 = (n1.label == null) ? "" : n1.label;
                    String l2 = (n2.label == null) ? "" : n2.label;
                    return l1.compareTo(l2);
                }
            });

            parent.children.clear();
            parent.children.addAll(children);

            if (truncated && (parent.children.size() > 0)) {
                parent.children.add(new HierarchyNode(null, null, null, "... (results truncated, narrow the search)", null));
            }
        }

        protected HierarchyNode createParentNode(HierarchyNode child, int depth, Set<String> visitedSuperTypes) {
            if (isCancelled() || (depth > MAX_HIERARCHY_DEPTH) || (child.entry == null)) {
                return child;
            }

            Type type = resolveType(child.entry, child.typeName);
            if (type == null) {
                return child;
            }
            String superTypeName = type.getSuperName();
            if ((superTypeName == null) || superTypeName.isEmpty() || !visitedSuperTypes.add(superTypeName)) {
                return child;
            }

            List<Container.Entry> superEntries = getEntries(superTypeName);
            Container.Entry superEntry = pickEntry(superEntries, child.entry);

            if (superEntry != null) {
                if (nodeCount >= MAX_HIERARCHY_NODES) {
                    truncated = true;
                    return child;
                }
                HierarchyNode superNode = createBaseNode(superEntry, superTypeName);
                if (superNode == null) {
                    return child;
                }
                nodeCount++;
                populateChildren(superNode, child, depth, new HashSet<String>());
                return createParentNode(superNode, depth + 1, visitedSuperTypes);
            }

            // Entry not found --> Most probable hypothesis : Java type entry
            int lastPackageSeparatorIndex = superTypeName.lastIndexOf('/');
            String package_ = (lastPackageSeparatorIndex == -1)
                    ? ""
                    : superTypeName.substring(0, lastPackageSeparatorIndex).replace('/', '.');
            String name = superTypeName.substring(lastPackageSeparatorIndex + 1).replace('$', '.');
            String label = (lastPackageSeparatorIndex != -1) ? name + " - " + package_ : name;
            Icon icon = ((type.getFlags() & Type.FLAG_INTERFACE) == 0) ? ROOT_CLASS_ICON : ROOT_INTERFACE_ICON;
            HierarchyNode rootNode = new HierarchyNode(null, superTypeName, null, label, icon);
            nodeCount++;

            if (package_.startsWith("java.")) {
                rootNode.children.add(child);
            } else {
                populateChildren(rootNode, child, depth, new HashSet<String>());
            }

            return rootNode;
        }

        protected boolean findPath(HierarchyNode node, HierarchyNode target, List<HierarchyNode> path) {
            if (node == null) {
                return false;
            }
            path.add(node);
            if (node == target) {
                return true;
            }
            for (HierarchyNode child : node.children) {
                if (findPath(child, target, path)) {
                    return true;
                }
            }
            path.remove(path.size() - 1);
            return false;
        }

        @SuppressWarnings("unchecked")
        protected List<String> getSubTypeNames(String typeName) {
            ArrayList<String> result = new ArrayList<>();

            try {
                for (Future<Indexes> futureIndexes : futures) {
                    if (futureIndexes.isDone() && !futureIndexes.isCancelled()) {
                        Map<String, Collection> subTypeNames = futureIndexes.get().getIndex("subTypeNames");
                        if (subTypeNames != null) {
                            Collection<String> collection = subTypeNames.get(typeName);
                            if (collection != null) {
                                for (String tn : collection) {
                                    if (tn != null) {
                                        result.add(tn);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
            }

            return result;
        }

        @SuppressWarnings("unchecked")
        protected List<Container.Entry> getEntries(String typeName) {
            ArrayList<Container.Entry> result = new ArrayList<>();

            try {
                for (Future<Indexes> futureIndexes : futures) {
                    if (futureIndexes.isDone() && !futureIndexes.isCancelled()) {
                        Map<String, Collection> typeDeclarations = futureIndexes.get().getIndex("typeDeclarations");
                        if (typeDeclarations != null) {
                            Collection<Container.Entry> collection = typeDeclarations.get(typeName);
                            if (collection != null) {
                                for (Container.Entry e : collection) {
                                    if (e != null) {
                                        result.add(e);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
            }

            return result;
        }
    }

    protected static class TreeNode extends DefaultMutableTreeNode {
        Container.Entry entry;
        String typeName;
        List<Container.Entry> entries;

        TreeNode(Container.Entry entry, String typeName, List<Container.Entry> entries, Object userObject) {
            super(userObject);
            this.entry = entry;
            this.typeName = typeName;
            this.entries = entries;
        }
    }

    // Graphic data for renderer
    protected static class TreeNodeBean implements TreeNodeData {
        String label;
        String tip;
        Icon icon;
        Icon openIcon;

        TreeNodeBean(String label, Icon icon) {
            this.label = label;
            this.icon = icon;
        }

        @Override public String getLabel() { return label; }
        @Override public String getTip() { return tip; }
        @Override public Icon getIcon() { return icon; }
        @Override public Icon getOpenIcon() { return openIcon; }
    }

    protected static class TreeNodeComparator implements Comparator<TreeNode> {
        @Override
        public int compare(TreeNode tn1, TreeNode tn2) {
            return ((TreeNodeBean)tn1.getUserObject()).label.compareTo(((TreeNodeBean)tn2.getUserObject()).label);
        }
    }
}
