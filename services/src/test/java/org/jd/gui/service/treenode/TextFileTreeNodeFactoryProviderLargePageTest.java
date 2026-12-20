package org.jd.gui.service.treenode;

import org.jd.gui.api.model.Container;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.io.TextSizePolicy;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.function.Supplier;

import static org.junit.Assert.*;

public class TextFileTreeNodeFactoryProviderLargePageTest {

    static class FakeContainer implements Container {
        final Entry root = new Entry() {
            @Override public Container getContainer() { return FakeContainer.this; }
            @Override public Entry getParent() { return null; }
            @Override public URI getUri() { return URI.create("file:///large-text-test"); }
            @Override public String getPath() { return ""; }
            @Override public boolean isDirectory() { return true; }
            @Override public long length() { return 0; }
            @Override public InputStream getInputStream() { return null; }
            @Override public Collection<Entry> getChildren() { return Collections.emptyList(); }
        };

        @Override public String getType() { return "generic"; }
        @Override public Entry getRoot() { return root; }
    }

    static class FakeEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final long declaredLength;
        final Container container;

        FakeEntry(String path, byte[] bytes, long declaredLength, Container container) {
            this.path = path;
            this.bytes = bytes;
            this.declaredLength = declaredLength;
            this.container = container;
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return container.getRoot(); }
        @Override public URI getUri() { return URI.create("file:///large-text-test!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return declaredLength; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    static class TestPage extends TextFileTreeNodeFactoryProvider.Page {
        TestPage(Container.Entry entry) {
            super(entry);
        }

        boolean isPreviewOnly() { return previewOnly; }
        boolean isBannerVisible() { return (bannerPanel != null) && bannerPanel.isVisible(); }
        String getBannerText() { return (bannerLabel == null) ? null : bannerLabel.getText(); }
    }

    @Test
    public void largeFilePreviewsBoundedContentAndSavesRawBytes() throws Exception {
        byte[] content = new byte[TextSizePolicy.PREVIEW_CHAR_LIMIT + 100];
        Arrays.fill(content, (byte) 'a');
        FakeContainer container = new FakeContainer();
        FakeEntry entry = new FakeEntry("big.txt", content, 12_000_000L, container);

        final TestPage[] holder = new TestPage[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new TestPage(entry));

        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            final TextSizePolicy.Mode[] mode = new TextSizePolicy.Mode[1];
            SwingUtilities.invokeAndWait(() -> mode[0] = holder[0].getTextMode());
            if (mode[0] == TextSizePolicy.Mode.LARGE_FILE) {
                break;
            }
            Thread.sleep(20L);
        }

        final String[] previewText = new String[1];
        final boolean[] previewOnly = new boolean[1];
        final boolean[] bannerVisible = new boolean[1];
        final String[] bannerText = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            previewText[0] = holder[0].getText();
            previewOnly[0] = holder[0].isPreviewOnly();
            bannerVisible[0] = holder[0].isBannerVisible();
            bannerText[0] = holder[0].getBannerText();
        });

        assertEquals(TextSizePolicy.Mode.LARGE_FILE, holder[0].getTextMode());
        assertEquals("preview must be bounded", TextSizePolicy.PREVIEW_CHAR_LIMIT, previewText[0].length());
        assertTrue(previewOnly[0]);
        assertTrue("large file preview must show explicit banner", bannerVisible[0]);
        assertNotNull(bannerText[0]);
        assertTrue(bannerText[0].contains("Full content is not loaded"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        holder[0].save(null, out);
        assertArrayEquals("preview-mode save must preserve raw entry bytes", content, out.toByteArray());

        SwingUtilities.invokeAndWait(() -> {
            holder[0].dispose();
            TaskManager.getInstance().disposeScope(TaskManager.containerScopeKey(entry), null);
        });
    }

    @Test
    public void previewSaveFailsWhenEntryStreamIsMissing() throws Exception {
        byte[] content = new byte[TextSizePolicy.PREVIEW_CHAR_LIMIT + 100];
        Arrays.fill(content, (byte) 'a');
        FakeContainer container = new FakeContainer();
        // 首次读取成功进入预览模式，保存时的第二次打开返回 null
        ScriptedEntry entry = new ScriptedEntry("big.txt", content, 12_000_000L, container, () -> null);

        TestPage page = openPreviewPage(entry);
        assertTrue(page.isPreviewOnly());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            page.save(null, out);
            fail("预览条目输入流缺失时保存必须失败，不能把空文件当作保存成功");
        } catch (UncheckedIOException expected) {
            assertEquals("失败前不能写出任何内容", 0, out.size());
        } finally {
            disposePreviewPage(entry, page);
        }
    }

    @Test
    public void previewSaveFailsWhenEntryStreamThrowsMidRead() throws Exception {
        byte[] content = new byte[TextSizePolicy.PREVIEW_CHAR_LIMIT + 100];
        Arrays.fill(content, (byte) 'a');
        FakeContainer container = new FakeContainer();
        ScriptedEntry entry = new ScriptedEntry("big.txt", content, 12_000_000L, container,
                () -> new FailingInputStream(128));

        TestPage page = openPreviewPage(entry);
        assertTrue(page.isPreviewOnly());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            page.save(null, out);
            fail("预览条目读取中途抛出 IOException 时保存必须失败，不能把半截文件当作保存成功");
        } catch (UncheckedIOException expected) {
            assertTrue("失败前只写出了部分字节", out.size() > 0);
            assertTrue(out.size() < content.length);
        } finally {
            disposePreviewPage(entry, page);
        }
    }

    protected TestPage openPreviewPage(FakeEntry entry) throws Exception {
        final TestPage[] holder = new TestPage[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new TestPage(entry));

        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            final TextSizePolicy.Mode[] mode = new TextSizePolicy.Mode[1];
            SwingUtilities.invokeAndWait(() -> mode[0] = holder[0].getTextMode());
            if (mode[0] == TextSizePolicy.Mode.LARGE_FILE) {
                break;
            }
            Thread.sleep(20L);
        }
        return holder[0];
    }

    protected void disposePreviewPage(FakeEntry entry, TestPage page) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            page.dispose();
            TaskManager.getInstance().disposeScope(TaskManager.containerScopeKey(entry), null);
        });
    }

    /** 首次打开正常返回全量字节（让页面进入预览模式），之后的打开按脚本返回流。 */
    static class ScriptedEntry extends FakeEntry {
        final Supplier<InputStream> afterFirst;
        int opened;

        ScriptedEntry(String path, byte[] bytes, long declaredLength, Container container, Supplier<InputStream> afterFirst) {
            super(path, bytes, declaredLength, container);
            this.afterFirst = afterFirst;
        }

        @Override public InputStream getInputStream() {
            if (opened++ == 0) {
                return super.getInputStream();
            }
            return afterFirst.get();
        }
    }

    /** 先输出 limit 个字节，然后抛出 IOException 模拟读取中途失败。 */
    static class FailingInputStream extends InputStream {
        int remaining;

        FailingInputStream(int limit) { this.remaining = limit; }

        @Override public int read() throws IOException {
            if (remaining <= 0) {
                throw new IOException("simulated read failure");
            }
            remaining--;
            return 'a';
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                throw new IOException("simulated read failure");
            }
            int count = Math.min(len, remaining);
            Arrays.fill(b, off, off + count, (byte) 'a');
            remaining -= count;
            return count;
        }
    }
}
