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
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.WindowGeometry;
import org.jd.gui.view.component.Tree;
import org.jd.gui.view.component.panel.AsyncTreeLoader;
import org.jd.gui.view.renderer.TreeNodeRenderer;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Set;
import java.util.function.Consumer;

public class SelectLocationView<T extends DefaultMutableTreeNode & ContainerEntryGettable & UriGettable> {
    protected static final DelegatingFilterContainerComparator DELEGATING_FILTER_CONTAINER_COMPARATOR = new DelegatingFilterContainerComparator();

    protected API api;

    protected JDialog selectLocationDialog;
    protected JLabel selectLocationLabel;
    protected Tree selectLocationTree;
    protected JScrollPane selectLocationScrollPane;

    protected Consumer<URI> selectedEntryCallback;
    protected Runnable closeCallback;
    protected AsyncTreeLoader asyncTreeLoader;
    protected long showGeneration = 0L;

    @SuppressWarnings("unchecked")
    public SelectLocationView(API api, JFrame mainFrame) {
        this.api = api;
        // Build GUI
        SwingUtil.invokeLater(() -> {
            selectLocationDialog = new JDialog(mainFrame, "", false);
            selectLocationDialog.setUndecorated(true);
            selectLocationDialog.addWindowListener(new WindowAdapter() {
                @Override public void windowDeactivated(WindowEvent e) { closeCallback.run(); }
            });

            Color bg = UIManager.getColor("ToolTip.background");

            JPanel selectLocationPanel = new JPanel(new BorderLayout());
            selectLocationPanel.setBorder(BorderFactory.createLineBorder(bg.darker()));
            selectLocationPanel.setBackground(bg);
            selectLocationDialog.add(selectLocationPanel);

            selectLocationLabel = new JLabel();
            selectLocationLabel.setBorder(BorderFactory.createEmptyBorder(5, 5, 0, 5));
            selectLocationPanel.add(selectLocationLabel, BorderLayout.NORTH);

            selectLocationTree = new Tree();
            selectLocationTree.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
            selectLocationTree.setOpaque(false);
            selectLocationTree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
            selectLocationTree.setCellRenderer(new TreeNodeRenderer());
            selectLocationTree.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                        onSelectedEntry();
                    }
                }
            });
            selectLocationTree.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() > 0) {
                        onSelectedEntry();
                    }
                }
            });
            selectLocationTree.addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent e) { selectLocationDialog.setVisible(false); }
            });
            // 长路径放入 JScrollPane，避免被树 preferred size 撑宽弹窗
            selectLocationScrollPane = new JScrollPane(selectLocationTree);
            selectLocationScrollPane.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
            selectLocationScrollPane.setOpaque(false);
            selectLocationScrollPane.getViewport().setOpaque(false);
            selectLocationScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            selectLocationScrollPane.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
            selectLocationPanel.add(selectLocationScrollPane, BorderLayout.CENTER);

            // Last setup
            JRootPane rootPane = selectLocationDialog.getRootPane();
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "SelectLocationView.cancel");
            rootPane.getActionMap().put("SelectLocationView.cancel", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { selectLocationDialog.setVisible(false); }
            });
        });
    }

    @SuppressWarnings("unchecked")
    public void show(Point location, Collection<DelegatingFilterContainer> containers, int locationCount, Consumer<URI> selectedEntryCallback, Runnable closeCallback) {
        this.selectedEntryCallback = selectedEntryCallback;
        this.closeCallback = closeCallback;

        SwingUtil.invokeLater(() -> {
            final long generation = ++showGeneration;
            if (asyncTreeLoader != null) {
                asyncTreeLoader.dispose();
            }
            asyncTreeLoader = new AsyncTreeLoader(api,
                    org.jd.gui.util.concurrent.TaskManager.getInstance().scope("select-location-view"));

            // Init
            DefaultTreeModel model = (DefaultTreeModel) selectLocationTree.getModel();
            T root = (T) model.getRoot();
            root.removeAllChildren();

            ArrayList<DelegatingFilterContainer> sortedContainers = new ArrayList<>(containers);
            sortedContainers.sort(DELEGATING_FILTER_CONTAINER_COMPARATOR);
            ArrayList<T> roots = new ArrayList<>();
            for (DelegatingFilterContainer container : sortedContainers) {
                Container.Entry parentEntry = container.getRoot().getParent();
                TreeNodeFactory factory = api.getTreeNodeFactory(parentEntry);

                if (factory != null) {
                    T node = factory.make(api, parentEntry);
                    if (node != null) {
                        root.add(node);
                        roots.add(node);
                    }
                }
            }
            model.reload();

            // Reset scroll pane preferred size（受屏幕比例限制，长路径不撑宽）
            Dimension preferredSize = new Dimension(480, 260);
            Dimension minimumSize = new Dimension(240, 120);
            Rectangle available = WindowGeometry.getAvailableBoundsFor(selectLocationDialog.getParent());
            Rectangle fitted = WindowGeometry.fitToAvailable(
                    new Rectangle(location, preferredSize), minimumSize, available, 0.8d, 0.8d);
            selectLocationTree.setPreferredSize(null);
            selectLocationScrollPane.setPreferredSize(new Dimension(fitted.width, Math.max(80, fitted.height - 40)));
            selectLocationLabel.setText("" + locationCount + " locations:");
            selectLocationDialog.pack();
            selectLocationDialog.setSize(
                    Math.max(minimumSize.width, Math.min(selectLocationDialog.getWidth(), available.width * 4 / 5)),
                    Math.max(minimumSize.height, Math.min(selectLocationDialog.getHeight(), available.height * 4 / 5)));
            selectLocationDialog.setLocation(WindowGeometry.clampLocation(
                    location, selectLocationDialog.getSize(), available));
            // Show（先展示占位/根节点，后台逐层加载匹配路径）
            selectLocationDialog.setVisible(true);
            selectLocationTree.requestFocus();

            // 异步加载并过滤每个容器的匹配路径
            final ArrayList<T> rootList = roots;
            final ArrayList<DelegatingFilterContainer> containerList = sortedContainers;
            final DefaultTreeModel treeModel = model;
            final int containerCount = rootList.size();
            if (containerCount == 0) {
                finishPopulate(generation, rootList, treeModel);
                return;
            }
            final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger(containerCount);
            for (int i = 0; i < containerCount; i++) {
                final T node = rootList.get(i);
                final Set<URI> uris = containerList.get(i).getUris();
                populateAsync(generation, uris, node, treeModel, () -> {
                    if (generation != showGeneration) {
                        return;
                    }
                    if (pending.decrementAndGet() == 0) {
                        finishPopulate(generation, rootList, treeModel);
                    }
                });
            }
        });
    }

    protected void finishPopulate(long generation, ArrayList<T> rootList, DefaultTreeModel model) {
        if (generation != showGeneration) {
            return;
        }
        // Expand all nodes
        for (int row = 0; row < selectLocationTree.getRowCount(); row++) {
            selectLocationTree.expandRow(row);
        }
        // Select first leaf
        T node = (T) model.getRoot();
        while (node.getChildCount() > 0) {
            node = (T) node.getChildAt(0);
        }
        selectLocationTree.setSelectionPath(new TreePath(node.getPath()));
    }

    @SuppressWarnings("unchecked")
    protected void populateAsync(final long generation, final Set<URI> uris,
                                 final T node, final DefaultTreeModel model, final Runnable onDone) {
        if (generation != showGeneration) {
            return;
        }
        if (!(node instanceof TreeNodeExpandable)) {
            onDone.run();
            return;
        }
        asyncTreeLoader.loadOrRetry(node, model, () -> {
            if ((generation != showGeneration) || (asyncTreeLoader == null) || asyncTreeLoader.isDisposed()) {
                return;
            }
            // 过滤非匹配子节点
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                T child = (T) node.getChildAt(i);
                if (child instanceof UriGettable && !uris.contains(((UriGettable) child).getUri())) {
                    model.removeNodeFromParent(child);
                }
            }
            ArrayList<T> matched = new ArrayList<>();
            for (int i = 0; i < node.getChildCount(); i++) {
                T child = (T) node.getChildAt(i);
                if (child instanceof UriGettable && uris.contains(((UriGettable) child).getUri())) {
                    matched.add(child);
                }
            }
            if (matched.isEmpty()) {
                onDone.run();
                return;
            }
            final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger(matched.size());
            for (T child : matched) {
                populateAsync(generation, uris, child, model, () -> {
                    if (generation != showGeneration) {
                        return;
                    }
                    if (pending.decrementAndGet() == 0) {
                        onDone.run();
                    }
                });
            }
        });
    }

    @SuppressWarnings("unchecked")
    protected void onSelectedEntry() {
        T node = (T)selectLocationTree.getLastSelectedPathComponent();

        if (node != null) {
            selectLocationDialog.setVisible(false);
            selectedEntryCallback.accept(node.getUri());
        }
    }

    protected static class DelegatingFilterContainerComparator implements Comparator<DelegatingFilterContainer> {
        @Override
        public int compare(DelegatingFilterContainer fcw1, DelegatingFilterContainer fcw2) {
            return fcw1.getRoot().getUri().compareTo(fcw2.getRoot().getUri());
        }
    }
}
