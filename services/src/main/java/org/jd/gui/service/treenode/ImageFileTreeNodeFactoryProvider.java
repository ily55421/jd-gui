/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.treenode;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.*;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.data.TreeNodeBean;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.util.Iterator;
import java.util.concurrent.Future;

public class ImageFileTreeNodeFactoryProvider extends FileTreeNodeFactoryProvider {
    protected static final ImageIcon ICON = new ImageIcon(ImageFileTreeNodeFactoryProvider.class.getClassLoader().getResource("org/jd/gui/images/file-image.gif"));
    protected static final int PREVIEW_MAX_WIDTH = 1600;
    protected static final int PREVIEW_MAX_HEIGHT = 1200;

    @Override public String[] getSelectors() { return appendSelectors("*:file:*.gif", "*:file:*.jpg", "*:file:*.png"); }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends DefaultMutableTreeNode & ContainerEntryGettable & UriGettable> T make(API api, Container.Entry entry) {
        int lastSlashIndex = entry.getPath().lastIndexOf("/");
        String label = entry.getPath().substring(lastSlashIndex+1);
        String location = new File(entry.getUri()).getPath();
        return (T)new TreeNode(entry, new TreeNodeBean(label, "Location: " + location, ICON));
    }

    protected static class TreeNode extends FileTreeNodeFactoryProvider.TreeNode implements PageCreator {
        public TreeNode(Container.Entry entry, Object userObject) { super(entry, userObject); }

        // --- PageCreator --- //
        @Override
        @SuppressWarnings("unchecked")
        public <T extends JComponent & UriGettable> T createPage(API api) {
            return (T)new ImagePage(entry);
        }
    }

    protected static class ImagePage extends JPanel implements UriGettable, Disposable {
        protected Container.Entry entry;
        protected volatile boolean disposed = false;
        protected volatile TaskHandle<Void> loadFuture;
        protected final TaskGroup taskGroup;
        protected final String taskKey;
        protected JLabel label;

        public ImagePage(final Container.Entry entry) {
            super(new BorderLayout());
            this.entry = entry;

            this.taskGroup = TaskManager.getInstance().scope(TaskManager.containerScopeKey(entry));
            this.taskKey = String.valueOf(entry.getUri()) + "#image";
            label = new JLabel("Loading image...", SwingConstants.CENTER);
            JScrollPane scrollPane = new JScrollPane(label);
            scrollPane.getHorizontalScrollBar().setUnitIncrement(16);
            scrollPane.getVerticalScrollBar().setUnitIncrement(16);
            add(scrollPane, BorderLayout.CENTER);

            TaskHandle<Void> handle = TaskManager.getInstance().submit(taskGroup, taskKey, TaskType.IMAGE_LOAD, ctx -> {
                if (ctx.isCancellationRequested()) {
                    return null;
                }
                ImageIcon icon = loadScaledImage(entry);
                if (ctx.isCancellationRequested() || Thread.currentThread().isInterrupted()) {
                    return null;
                }
                SwingUtilities.invokeLater(() -> {
                    if (disposed) {
                        return;
                    }
                    if (icon != null) {
                        label.setText(null);
                        label.setIcon(icon);
                    } else {
                        label.setText("Unable to decode image");
                    }
                    revalidate();
                    repaint();
                });
                return null;
            });
            loadFuture = handle;
            if (handle.isRejected()) {
                label.setText("Task queue busy; reopen this image to retry.");
            }
        }

        /**
         * 后台按显示上限做降采样解码，避免大图完整解码造成内存峰值。
         */
        protected static ImageIcon loadScaledImage(Container.Entry entry) {
            try (InputStream is = entry.getInputStream();
                 ImageInputStream iis = ImageIO.createImageInputStream(is)) {
                if (iis == null) {
                    return null;
                }
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (!readers.hasNext()) {
                    return null;
                }
                ImageReader reader = readers.next();
                try {
                    reader.setInput(iis, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    int subsampling = Math.max(1, Math.max(
                            (width + PREVIEW_MAX_WIDTH - 1) / PREVIEW_MAX_WIDTH,
                            (height + PREVIEW_MAX_HEIGHT - 1) / PREVIEW_MAX_HEIGHT));
                    BufferedImage image;
                    if (subsampling > 1) {
                        ImageReadParam param = reader.getDefaultReadParam();
                        param.setSourceSubsampling(subsampling, subsampling, 0, 0);
                        image = reader.read(0, param);
                    } else {
                        image = reader.read(0);
                    }
                    return (image == null) ? null : new ImageIcon(image);
                } finally {
                    reader.dispose();
                }
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
                return null;
            }
        }

        @Override
        public void dispose() {
            disposed = true;
            TaskHandle<Void> future = loadFuture;
            loadFuture = null;
            if (future != null) {
                future.cancel(false);
            }
        }

        // --- UriGettable --- //
        @Override public URI getUri() { return entry.getUri(); }
    }
}
