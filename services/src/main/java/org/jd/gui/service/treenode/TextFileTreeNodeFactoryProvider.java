/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.treenode;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rtextarea.Gutter;
import org.jd.gui.api.API;
import org.jd.gui.api.feature.ContainerEntryGettable;
import org.jd.gui.api.feature.Disposable;
import org.jd.gui.api.feature.PageCreator;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskContext;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.io.TextSizePolicy;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.io.RawEntryCopier;
import org.jd.gui.util.io.TextReader;
import org.jd.gui.view.component.TextPage;
import org.jd.gui.view.data.TreeNodeBean;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.net.URI;
import java.util.concurrent.Future;

public class TextFileTreeNodeFactoryProvider extends FileTreeNodeFactoryProvider {
    protected static final ImageIcon ICON = new ImageIcon(TextFileTreeNodeFactoryProvider.class.getClassLoader().getResource("org/jd/gui/images/ascii_obj.png"));

    static {
        // Early class loading
        new Gutter(new RSyntaxTextArea());
        try {
            Theme.load(TextFileTreeNodeFactoryProvider.class.getClassLoader().getResourceAsStream("rsyntaxtextarea/themes/eclipse.xml"));
        } catch (IOException e) {
            assert ExceptionUtil.printStackTrace(e);
        }
    }

    @Override public String[] getSelectors() {
        return appendSelectors("*:file:*.txt", "*:file:*.md", "*:file:*.SF", "*:file:*.policy", "*:file:*.yaml", "*:file:*.yml", "*:file:*/COPYRIGHT", "*:file:*/LICENSE");
    }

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
            return (T)new Page(entry);
        }
    }

    protected static class Page extends TextPage implements UriGettable, Disposable {
        protected final Container.Entry entry;
        protected final TaskGroup taskGroup;
        protected final String taskKey;
        protected volatile TaskHandle<Void> loadFuture;
        protected volatile long loadVersion;
        protected volatile boolean previewOnly;
        protected volatile long fullSizeBytes;

        public Page(final Container.Entry entry) {
            this.entry = entry;
            this.taskGroup = TaskManager.getInstance().scope(TaskManager.containerScopeKey(entry));
            this.taskKey = String.valueOf(entry.getUri()) + "#text";
            this.fullSizeBytes = Math.max(0L, entry.length());
            setText("// Loading...");
            load(false);
        }

        protected static final class LoadResult {
            final String text;
            final TextSizePolicy.Mode mode;
            final boolean previewOnly;
            final boolean error;
            final long fullSizeBytes;

            LoadResult(String text, TextSizePolicy.Mode mode, boolean previewOnly, boolean error, long fullSizeBytes) {
                this.text = text;
                this.mode = mode;
                this.previewOnly = previewOnly;
                this.error = error;
                this.fullSizeBytes = fullSizeBytes;
            }
        }

        protected void load(boolean forceFull) {
            if (textPageDisposed) {
                return;
            }
            final long version = ++loadVersion;
            TaskHandle<Void> previous = loadFuture;
            loadFuture = null;
            if (previous != null) {
                previous.cancel(false);
            }
            if (forceFull) {
                showBanner("Loading full text...", null, null);
            }

            TaskHandle<Void> handle = TaskManager.getInstance().submit(taskGroup, taskKey, TaskType.TEXT_LOAD, ctx -> {
                if (ctx.isCancellationRequested()) {
                    return null;
                }
                final LoadResult result = loadContent(entry, forceFull, ctx);
                if (ctx.isCancellationRequested() || version != loadVersion || result == null) {
                    return null;
                }
                SwingUtilities.invokeLater(() -> applyLoadResult(version, result));
                return null;
            });
            loadFuture = handle;
            if (handle.isRejected()) {
                setText("// Task queue busy; reopen this file to retry.");
            }
        }

        protected LoadResult loadContent(Container.Entry entry, boolean forceFull, TaskContext ctx) {
            long size = Math.max(0L, entry.length());
            TextSizePolicy.Mode mode = forceFull
                    ? TextSizePolicy.Mode.LARGE_FILE
                    : TextSizePolicy.modeFor(size);
            try (InputStream is = entry.getInputStream()) {
                if (is == null) {
                    return new LoadResult("// INTERNAL ERROR //", TextSizePolicy.Mode.FULL, false, true, size);
                }
                if (ctx.isCancellationRequested()) {
                    return null;
                }
                if ((mode == TextSizePolicy.Mode.LARGE_FILE) && !forceFull) {
                    TextReader.Preview preview =
                            TextReader.readNormalizedPreview(is, TextSizePolicy.previewCharLimit());
                    return new LoadResult(preview.text, mode, preview.truncated, false, size);
                }
                String text = TextReader.getNormalizedText(is);
                if (mode == TextSizePolicy.Mode.FULL) {
                    // 未知长度的条目按实际文本长度再次判定
                    mode = TextSizePolicy.modeFor(Math.max(size, text.length()));
                }
                return new LoadResult(text, mode, false, false, size);
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
                return new LoadResult("// INTERNAL ERROR //", TextSizePolicy.Mode.FULL, false, true, size);
            }
        }

        protected void applyLoadResult(long version, LoadResult result) {
            if (textPageDisposed || (version != loadVersion) || (result == null)) {
                return;
            }
            previewOnly = result.previewOnly;
            fullSizeBytes = result.fullSizeBytes;
            if (result.error) {
                setText(result.text, result.mode);
                hideBanner();
                return;
            }
            setText(result.text, result.mode);
            if (result.mode == TextSizePolicy.Mode.LARGE_FILE) {
                if (result.previewOnly) {
                    showBanner("Large file mode: showing first " + result.text.length()
                                    + " characters of " + result.fullSizeBytes
                                    + " bytes. Full content is not loaded.",
                            "Load full text", () -> load(true));
                } else {
                    showBanner("Full file loaded explicitly (" + result.fullSizeBytes
                                    + " bytes). Folding and full highlighting remain disabled.",
                            null, null);
                }
            } else if (result.mode == TextSizePolicy.Mode.PLAIN_PREVIEW) {
                showBanner("Large file (5-10 MB): folding and full search highlighting are disabled.",
                        null, null);
            } else if (result.mode == TextSizePolicy.Mode.MEDIUM) {
                showBanner("Large file (1-5 MB): folding and full search highlighting are disabled.",
                        null, null);
            } else {
                hideBanner();
            }
            revalidate();
            repaint();
        }

        @Override
        public void save(API api, java.io.OutputStream os) {
            if (previewOnly) {
                // 预览模式保存原始条目字节，绝不把截断预览当作完整文件保存；
                // 输入流缺失或读取失败必须抛出，由调用方判定保存失败，不能把空文件/半截文件当作保存成功
                try {
                    RawEntryCopier.copy(entry, os);
                } catch (IOException e) {
                    assert ExceptionUtil.printStackTrace(e);
                    throw new UncheckedIOException("Failed to read " + entry.getPath(), e);
                }
                return;
            }
            super.save(api, os);
        }

        @Override
        public void dispose() {
            loadVersion++;
            super.dispose();
            TaskHandle<Void> future = loadFuture;
            loadFuture = null;
            if (future != null) {
                future.cancel(false);
            }
        }

        // --- UriGettable --- //
        @Override public URI getUri() { return entry.getUri(); }

        // --- ContentSavable --- //
        public String getFileName() {
            String path = entry.getPath();
            int index = path.lastIndexOf("/");
            return path.substring(index+1);
        }
    }
}
