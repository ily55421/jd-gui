/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component.panel;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.*;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.api.model.TreeNodeData;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.component.Tree;
import org.jd.gui.view.component.WorkspaceSplitPane;
import org.jd.gui.view.renderer.TreeNodeRenderer;

import javax.swing.*;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

public class TreeTabbedPanel<T extends DefaultMutableTreeNode & ContainerEntryGettable & UriGettable> extends JPanel implements UriGettable, UriOpenable, PageChangeable, PageClosable, PreferencesChangeListener, Disposable {
    protected API api;
    protected URI uri;
    protected Tree tree;
    protected TabbedPanel tabbedPanel;
    protected JSplitPane splitter;
    public static final String DIVIDER_LOCATION_KEY = "MainWindow.treeDividerLocation";
    protected ArrayList<PageChangeListener> pageChangedListeners = new ArrayList<>();
    // Flags to prevent the event cascades
    protected boolean updateTreeMenuEnabled = true;
    protected boolean openUriEnabled = true;
    protected boolean treeNodeChangedEnabled = true;
    protected boolean adjustingDivider = false;
    protected final AsyncTreeLoader asyncTreeLoader;
    protected final AtomicLong navigationVersion = new AtomicLong();
    protected volatile boolean disposed = false;

    @SuppressWarnings("unchecked")
    public TreeTabbedPanel(API api, URI uri) {
        this.api = api;
        this.uri = uri;

        tree = new Tree();
        asyncTreeLoader = new AsyncTreeLoader(api,
                TaskManager.getInstance().scope(TaskManager.containerScopeKey(uri)));
        tree.setShowsRootHandles(true);
        tree.setMinimumSize(new Dimension(UiTokens.TREE_MIN_WIDTH, 10));
        tree.setBackground(UiTokens.workspaceBackground());
        tree.setRowHeight(Math.max(UiTokens.controlHeight(tree), 24));
        tree.putClientProperty("JTree.lineStyle", "None");
        tree.setBorder(BorderFactory.createEmptyBorder(UiTokens.SPACE_XS, UiTokens.SPACE_XS, UiTokens.SPACE_XS, 0));
        tree.setExpandsSelectedPaths(true);
        tree.setCellRenderer(new TreeNodeRenderer());
        tree.addTreeSelectionListener(e -> {
            Object node = tree.getLastSelectedPathComponent();
            if ((node instanceof ContainerEntryGettable) && (node instanceof UriGettable)) {
                treeNodeChanged((T) node);
            }
        });
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent e) {
                TreeNode node = (TreeNode)e.getPath().getLastPathComponent();
                if ((node instanceof DefaultMutableTreeNode) && (node instanceof TreeNodeExpandable)) {
                    asyncTreeLoader.loadOrRetry((DefaultMutableTreeNode) node, (DefaultTreeModel) tree.getModel(), null);
                }
            }
            @Override
            public void treeCollapsed(TreeExpansionEvent e) {}
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    TreePath path = tree.getPathForLocation(e.getX(), e.getY());

                    if ((path != null) && (path.getLastPathComponent() instanceof ContainerEntryGettable)
                            && (path.getLastPathComponent() instanceof UriGettable)) {
                        tree.setSelectionPath(path);

                        T node = (T)path.getLastPathComponent();
                        Collection<Action> actions = api.getContextualActions(node.getEntry(), node.getUri().getFragment());

                        if (actions != null) {
                            JPopupMenu popup = new JPopupMenu();
                            for (Action action : actions) {
                                if (action != null) {
                                    popup.add(action);
                                } else {
                                    popup.addSeparator();
                                }
                            }
                            popup.show(e.getComponent(), e.getX(), e.getY());
                        }
                    }
                }
            }
        });

        tabbedPanel = new TabbedPanel(api);
        tabbedPanel.setMinimumSize(new Dimension(150, 10));
        tabbedPanel.tabbedPane.addChangeListener(e -> pageChanged());

        setLayout(new BorderLayout());

        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        treeScroll.setViewportBorder(null);
        splitter = new WorkspaceSplitPane(treeScroll, tabbedPanel);
        splitter.setResizeWeight(0.2);
        splitter.setDividerLocation(getInitialDividerLocation());
        splitter.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, evt -> {
            Object value = evt.getNewValue();
            if (!adjustingDivider && (value instanceof Integer) && ((Integer)value > 0)) {
                Map<String, String> preferences = api.getPreferences();
                if (preferences != null) {
                    preferences.put(DIVIDER_LOCATION_KEY, String.valueOf(value));
                }
            }
        });
        splitter.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                clampDividerToAvailableWidth();
            }
        });
        javax.swing.SwingUtilities.invokeLater(this::clampDividerToAvailableWidth);

        add(splitter, BorderLayout.CENTER);
    }

    public AsyncTreeLoader getAsyncTreeLoader() {
        return asyncTreeLoader;
    }

    /**
     * 供容器根节点等非 TreeNodeExpandable 节点异步加载子项（后台计算 + EDT 分批挂载）。
     */
    protected void loadCustomNode(DefaultMutableTreeNode node, Supplier<List<DefaultMutableTreeNode>> supplier, Runnable onLoaded) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> loadCustomNode(node, supplier, onLoaded));
            return;
        }
        DefaultTreeModel model = (DefaultTreeModel) tree.getModel();
        asyncTreeLoader.loadCustom(node, model, supplier, onLoaded);
        if ((node == model.getRoot()) && !tree.isRootVisible()) {
            // 空根节点安装模型时 JTree 不会自动展开；插入加载提示后显式展开隐藏根。
            tree.expandPath(new TreePath(node.getPath()));
        }
    }

    public int getInitialDividerLocation() {
        int location = org.jd.gui.util.swing.UiTokens.TREE_DEFAULT_WIDTH;
        Map<String, String> preferences = api.getPreferences();
        if (preferences != null) {
            String value = preferences.get(DIVIDER_LOCATION_KEY);
            if (value != null) {
                try {
                    location = Integer.parseInt(value);
                } catch (NumberFormatException ignore) {
                }
            }
        }
        if ((splitter != null) && (splitter.getWidth() > 0)) {
            return computeDividerLocation(location, splitter.getWidth());
        }
        return Math.max(org.jd.gui.util.swing.UiTokens.TREE_MIN_WIDTH, location);
    }

    /**
     * 纯函数：左侧树宽度不低于最小宽度、右侧保留可用空间，且左侧不超过内容区宽度 45%。
     */
    public static int computeDividerLocation(int requested, int availableWidth) {
        int minLeft = org.jd.gui.util.swing.UiTokens.TREE_MIN_WIDTH;
        if (availableWidth <= 0) {
            return Math.max(minLeft, requested);
        }
        if (availableWidth <= minLeft) {
            return Math.max(0, Math.min(requested, availableWidth));
        }
        int rightMin = Math.min(320, Math.max(0, availableWidth - minLeft));
        int maxLeft = Math.max(minLeft, Math.min((int) (availableWidth * 0.45d), availableWidth - rightMin));
        return Math.max(minLeft, Math.min(requested, maxLeft));
    }

    protected void clampDividerToAvailableWidth() {
        if ((splitter == null) || adjustingDivider) {
            return;
        }
        int width = splitter.getWidth();
        if (width <= 0) {
            return;
        }
        int current = splitter.getDividerLocation();
        int clamped = computeDividerLocation(current, width);
        if (clamped != current) {
            adjustingDivider = true;
            try {
                splitter.setDividerLocation(clamped);
            } finally {
                adjustingDivider = false;
            }
        }
    }

    public void resetDividerLocation() {
        Map<String, String> preferences = api.getPreferences();
        if (preferences != null) {
            preferences.put(DIVIDER_LOCATION_KEY, String.valueOf(org.jd.gui.util.swing.UiTokens.TREE_DEFAULT_WIDTH));
        }
        if (splitter != null) {
            int width = splitter.getWidth();
            int location = (width > 0)
                    ? computeDividerLocation(org.jd.gui.util.swing.UiTokens.TREE_DEFAULT_WIDTH, width)
                    : org.jd.gui.util.swing.UiTokens.TREE_DEFAULT_WIDTH;
            adjustingDivider = true;
            try {
                splitter.setDividerLocation(location);
            } finally {
                adjustingDivider = false;
            }
        }
    }

    protected static int createHashCode(Enumeration enumeration) {
        int hashCode = 1;

        while (enumeration.hasMoreElements()) {
            hashCode *= 31;

            Object element = enumeration.nextElement();

            if (element != null) {
                hashCode += element.hashCode();
            }
        }

        return hashCode;
    }

    @SuppressWarnings("unchecked")
    protected void treeNodeChanged(T node) {
        if (treeNodeChangedEnabled && (node != null)) {
            try {
                // Disable tabbedPane.changeListener
                updateTreeMenuEnabled = false;

                // Search base tree node
                URI uri = node.getUri();

                if ((uri.getFragment() == null) && (uri.getQuery() == null)) {
                    showPage(uri, uri, node);
                } else {
                    URI baseUri = new URI(uri.getScheme(), uri.getHost(), uri.getPath(), null);
                    T baseNode = node;

                    while ((baseNode != null) && !baseNode.getUri().equals(baseUri)) {
                        baseNode = (T)baseNode.getParent();
                    }

                    if ((baseNode != null) && baseNode.getUri().equals(baseUri)) {
                        showPage(uri, baseUri, baseNode);
                    }
                }
            } catch (URISyntaxException e) {
                assert ExceptionUtil.printStackTrace(e);
            } finally {
                // Enable tabbedPane.changeListener
                updateTreeMenuEnabled = true;
            }
        }
    }

    @SuppressWarnings("unchecked")
    protected <P extends JComponent & UriGettable> boolean showPage(URI uri, URI baseUri, DefaultMutableTreeNode baseNode) {
        P page = (P)tabbedPanel.showPage(baseUri);

        if ((page == null) && (baseNode instanceof PageCreator)) {
            page = ((PageCreator)baseNode).createPage(api);
            page.putClientProperty("node", baseNode);

            String path = baseUri.getPath();
            String label = path.substring(path.lastIndexOf('/')+1);
            Object data = baseNode.getUserObject();

            if (data instanceof TreeNodeData) {
                TreeNodeData tnd = (TreeNodeData)data;
                tabbedPanel.addPage(label, tnd.getIcon(), tnd.getTip(), page);
            } else {
                tabbedPanel.addPage(label, null, null, page);
            }
        }

        if (openUriEnabled && page instanceof UriOpenable) {
            ((UriOpenable)page).openUri(uri);
        }

        return (page != null);
    }

    @SuppressWarnings("unchecked")
    protected <P extends JComponent & UriGettable> void pageChanged() {
        try {
            // Disable highlight
            openUriEnabled = false;

            P page = (P)tabbedPanel.tabbedPane.getSelectedComponent();

            if (updateTreeMenuEnabled) {
                // Synchronize tree
                if (page != null) {
                    T node = (T)page.getClientProperty("node");
                    // Select tree node
                    TreePath treePath = new TreePath(node.getPath());
                    tree.setSelectionPath(treePath);
                    tree.scrollPathToVisible(treePath);
                } else {
                    tree.clearSelection();
                }
            }
            // Fire page changed event
            for (PageChangeListener listener : pageChangedListeners) {
                listener.pageChanged(page);
            }
        } finally {
            // Enable highlight
            openUriEnabled = true;
        }
    }

    // --- URIGetter --- //
    @Override public URI getUri() { return uri; }

    // --- URIOpener --- //
    @Override
    public boolean openUri(URI uri) {
        try {
            URI baseUri = new URI(uri.getScheme(), uri.getHost(), uri.getPath(), null);

            if (this.uri.equals(baseUri)) {
                return true;
            }
            if (disposed) {
                return false;
            }
            final long navigationId = navigationVersion.incrementAndGet();
            DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
            // 异步逐层加载并定位目标路径，不在 EDT 预加载整棵树
            navigateTo(root, uri, baseUri, navigationId);
            return true;
        } catch (URISyntaxException e) {
            assert ExceptionUtil.printStackTrace(e);
        }

        return false;
    }

    protected void navigateTo(final DefaultMutableTreeNode node, final URI uri, final URI baseUri, final long navigationId) {
        if (disposed || (navigationId != navigationVersion.get())) {
            return;
        }
        DefaultTreeModel model = (DefaultTreeModel) tree.getModel();
        String target = baseUri.toString();
        String nodeUri = getNodeUri(node);

        if (target.equals(nodeUri)) {
            finishNavigation(node, uri, baseUri, navigationId);
            return;
        }

        if (node instanceof TreeNodeExpandable) {
            if (asyncTreeLoader.getState(node) != AsyncTreeLoader.State.LOADED) {
                asyncTreeLoader.loadOrRetry(node, model, () -> navigateTo(node, uri, baseUri, navigationId));
                return;
            }
        } else if (asyncTreeLoader.getState(node) != AsyncTreeLoader.State.LOADED) {
            if (asyncTreeLoader.getState(node) == AsyncTreeLoader.State.LOADING) {
                asyncTreeLoader.whenLoaded(node, () -> navigateTo(node, uri, baseUri, navigationId));
            }
            return;
        }

        DefaultMutableTreeNode child = findChildForTarget(node, target);
        if (child == null) {
            return;
        }
        String childUri = getNodeUri(child);
        if (target.equals(childUri)) {
            finishNavigation(child, uri, baseUri, navigationId);
        } else {
            navigateTo(child, uri, baseUri, navigationId);
        }
    }

    protected static String getNodeUri(DefaultMutableTreeNode node) {
        if (node instanceof UriGettable) {
            URI nodeUri = ((UriGettable) node).getUri();
            return (nodeUri == null) ? null : nodeUri.toString();
        }
        return null;
    }

    protected DefaultMutableTreeNode findChildForTarget(DefaultMutableTreeNode node, String targetUri) {
        Enumeration enumeration = node.children();
        while (enumeration.hasMoreElements()) {
            Object element = enumeration.nextElement();
            if (!(element instanceof UriGettable)) {
                continue;
            }
            URI childUri = ((UriGettable) element).getUri();
            if (childUri == null) {
                continue;
            }
            String childU = childUri.toString();
            if (targetUri.length() > childU.length()) {
                if (targetUri.startsWith(childU)) {
                    char c = targetUri.charAt(childU.length());
                    if ((c == '/') || (c == '!')) {
                        return (DefaultMutableTreeNode) element;
                    }
                }
            } else if (targetUri.equals(childU)) {
                return (DefaultMutableTreeNode) element;
            }
        }
        return null;
    }

    protected void finishNavigation(final DefaultMutableTreeNode node, final URI uri, final URI baseUri, final long navigationId) {
        if (disposed || (navigationId != navigationVersion.get())) {
            return;
        }
        try {
            treeNodeChangedEnabled = false;
            if (showPage(uri, baseUri, node)) {
                expandAncestors(node);
                DefaultMutableTreeNode selection = node;
                DefaultMutableTreeNode childNode = findChildForTarget(node, uri.toString());
                if (childNode != null) {
                    selection = childNode;
                }
                TreePath treePath = new TreePath(selection.getPath());
                tree.setSelectionPath(treePath);
                tree.scrollPathToVisible(treePath);
            }
        } finally {
            treeNodeChangedEnabled = true;
        }
    }

    protected void expandAncestors(DefaultMutableTreeNode node) {
        TreePath path = new TreePath(node.getPath());
        TreePath parentPath = path.getParentPath();
        if (parentPath == null) {
            return;
        }
        Object[] elements = parentPath.getPath();
        for (int i = 1; i < elements.length; i++) {
            Object[] partial = new Object[i + 1];
            System.arraycopy(elements, 0, partial, 0, i + 1);
            tree.expandPath(new TreePath(partial));
        }
    }

    // --- PageChanger --- //
    @Override
    public void addPageChangeListener(PageChangeListener listener) {
        pageChangedListeners.add(listener);
    }

    // --- PageCloser --- //
    @Override
    public boolean closePage() {
        Component component = tabbedPanel.tabbedPane.getSelectedComponent();

        if (component != null) {
            tabbedPanel.removeComponent(component);
            return true;
        } else {
            return false;
        }
    }

    // --- PreferencesChangeListener --- //
    @Override
    @SuppressWarnings("unchecked")
    public void preferencesChanged(Map<String, String> preferences) {
        tabbedPanel.preferencesChanged(preferences);
    }

    @Override
    public void dispose() {
        disposed = true;
        navigationVersion.incrementAndGet();
        asyncTreeLoader.dispose();
        int count = tabbedPanel.getTabbedPane().getTabCount();
        for (int i = 0; i < count; i++) {
            Component component = tabbedPanel.getTabbedPane().getComponentAt(i);
            if (component instanceof Disposable) {
                try {
                    ((Disposable)component).dispose();
                } catch (Exception e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
        }
        tabbedPanel.getTabbedPane().removeAll();
        tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
    }
}
