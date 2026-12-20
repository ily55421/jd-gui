package org.jd.gui.view.component;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.io.TextSizePolicy;
import org.junit.Test;

import javax.swing.SwingUtilities;

import static org.junit.Assert.*;

/**
 * 验证 Java 页面按文件大小选择解析/预览/大文件模式，且大文本关闭代码折叠。
 */
public class LargeTextJavaFilePageTest {

    static class SizedEntry extends TypePageCoreTest.FakeEntry {
        final long declaredSize;

        SizedEntry(String path, long declaredSize, Container container) {
            super(path, new byte[] {1, 2, 3}, container);
            this.declaredSize = declaredSize;
        }

        @Override public long length() { return declaredSize; }
    }

    static class ProbePage extends JavaFilePage {
        boolean analyzeCalled;
        boolean loadCalled;
        boolean lastForceFull;

        ProbePage(API api, Container.Entry entry) {
            super(api, entry);
        }

        @Override protected void analyze() {
            analyzeCalled = true;
        }

        @Override protected void loadPlainText(boolean forceFull) {
            loadCalled = true;
            lastForceFull = forceFull;
        }
    }

    private ProbePage createPage(long size) throws Exception {
        TypePageCoreTest.StubApi api = new TypePageCoreTest.StubApi();
        TypePageCoreTest.FakeContainer container = new TypePageCoreTest.FakeContainer();
        SizedEntry entry = new SizedEntry("demo/Demo.java", size, container);
        final ProbePage[] holder = new ProbePage[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new ProbePage(api, entry));
        return holder[0];
    }

    @Test
    public void smallAndMediumFilesKeepAutomaticAnalysis() throws Exception {
        ProbePage small = createPage(100_000L);
        assertTrue(small.analyzeCalled);
        assertFalse(small.loadCalled);
        assertEquals(TextSizePolicy.Mode.FULL, small.getTextMode());
        assertTrue(small.textArea.isCodeFoldingEnabled());
        SwingUtilities.invokeAndWait(small::dispose);

        ProbePage medium = createPage(2_000_000L);
        assertTrue(medium.analyzeCalled);
        assertFalse(medium.loadCalled);
        assertEquals(TextSizePolicy.Mode.MEDIUM, medium.getTextMode());
        assertFalse("1-5MB must disable folding", medium.textArea.isCodeFoldingEnabled());
        SwingUtilities.invokeAndWait(medium::dispose);
    }

    @Test
    public void plainPreviewAndLargeFileAvoidAutomaticAntlrAnalysis() throws Exception {
        ProbePage preview = createPage(6_000_000L);
        assertFalse(preview.analyzeCalled);
        assertTrue(preview.loadCalled);
        assertFalse(preview.lastForceFull);
        assertEquals(TextSizePolicy.Mode.PLAIN_PREVIEW, preview.getTextMode());
        assertFalse(preview.textArea.isCodeFoldingEnabled());
        SwingUtilities.invokeAndWait(preview::dispose);

        ProbePage large = createPage(12_000_000L);
        assertFalse(large.analyzeCalled);
        assertTrue(large.loadCalled);
        assertFalse(large.lastForceFull);
        assertEquals(TextSizePolicy.Mode.LARGE_FILE, large.getTextMode());
        assertFalse(large.textArea.isCodeFoldingEnabled());
        SwingUtilities.invokeAndWait(large::dispose);
    }
}
