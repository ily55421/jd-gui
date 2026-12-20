package org.jd.gui.view.component;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * 回归：JDK 21 ZipFileSystem 的 FileChannel 会因线程中断而关闭，导致同 JAR 后续所有 class 反编译失败。
 * ClassFilePage 取消旧任务必须协作式丢弃结果，不能中断正在读取共享 ZIP FileSystem 的线程。
 */
public class ClassFilePageCancellationTest {

    static final CountDownLatch FIRST_STARTED = new CountDownLatch(1);
    static final CountDownLatch RELEASE_FIRST = new CountDownLatch(1);
    static final AtomicBoolean FIRST_INTERRUPTED = new AtomicBoolean(false);
    static final AtomicInteger CALLS = new AtomicInteger();

    static class TestPage extends ClassFilePage {
        TestPage(API api, Container.Entry entry) {
            super(api, entry);
        }

        @Override
        protected TypePageData computeDecompilation(Container.Entry targetEntry, Map<String, String> preferences) {
            if (CALLS.getAndIncrement() == 0) {
                FIRST_STARTED.countDown();
                try {
                    RELEASE_FIRST.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    FIRST_INTERRUPTED.set(true);
                    Thread.currentThread().interrupt();
                }
                TypePageData old = new TypePageData();
                old.text = "old";
                return old;
            }
            TypePageData data = new TypePageData();
            data.text = "package demo;\nfinal class Demo {}\n";
            data.lineNumbersEnabled = true;
            data.maxLineNumber = 2;
            return data;
        }
    }

    @Test
    public void preferencesChangeCancelsWithoutInterruptingRunningDecompile() throws Exception {
        TypePageCoreTest.StubApi api = new TypePageCoreTest.StubApi();
        api.preferences.put("ClassFileDecompilerPreferences.realignLineNumbers", "false");
        api.preferences.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");
        TypePageCoreTest.FakeContainer container = new TypePageCoreTest.FakeContainer();
        TypePageCoreTest.FakeEntry entry = new TypePageCoreTest.FakeEntry("demo/Demo.class", new byte[] {1, 2, 3}, container);

        final TestPage[] holder = new TestPage[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new TestPage(api, entry));
        assertTrue("initial decompile should start", FIRST_STARTED.await(5, TimeUnit.SECONDS));

        Map<String, String> changed = new HashMap<>(api.preferences);
        changed.put("ClassFileDecompilerPreferences.realignLineNumbers", "true");
        SwingUtilities.invokeAndWait(() -> holder[0].preferencesChanged(changed));
        RELEASE_FIRST.countDown();

        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            final String[] text = new String[1];
            SwingUtilities.invokeAndWait(() -> text[0] = holder[0].getText());
            if (text[0] != null && text[0].contains("package demo;")) {
                break;
            }
            Thread.sleep(20);
        }

        final String[] finalText = new String[1];
        SwingUtilities.invokeAndWait(() -> finalText[0] = holder[0].getText());
        assertFalse("running decompile task must not be interrupted", FIRST_INTERRUPTED.get());
        assertTrue("new decompile result should be applied to cached text",
                finalText[0] != null && finalText[0].contains("package demo;"));
        assertFalse("page must not show INTERNAL ERROR", finalText[0].startsWith("// INTERNAL ERROR"));

        SwingUtilities.invokeAndWait(() -> holder[0].dispose());
    }
}
