package org.jd.gui.view.component;

import org.junit.Test;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.event.KeyEvent;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class FindPanelTest {

    private static void onEdt(Runnable runnable) throws Exception {
        SwingUtilities.invokeAndWait(runnable);
    }

    @Test
    public void documentChangesAreDebouncedAndEnterEscapeWork() throws Exception {
        final AtomicInteger criteriaCalls = new AtomicInteger();
        final AtomicInteger nextCalls = new AtomicInteger();
        final AtomicInteger closeCalls = new AtomicInteger();
        final CountDownLatch firstCriteria = new CountDownLatch(1);
        final FindPanel[] holder = new FindPanel[1];

        onEdt(() -> {
            FindPanel panel = new FindPanel(
                    e -> nextCalls.incrementAndGet(),
                    e -> {},
                    e -> {},
                    () -> {
                        criteriaCalls.incrementAndGet();
                        firstCriteria.countDown();
                    },
                    Color.RED,
                    closeCalls::incrementAndGet);
            panel.setVisible(true);
            holder[0] = panel;
        });
        FindPanel panel = holder[0];

        onEdt(() -> {
            JTextField editor = (JTextField) panel.findComboBox.getEditor().getEditorComponent();
            editor.setText("needle");
        });
        assertTrue("debounced criteria callback should fire", firstCriteria.await(2, TimeUnit.SECONDS));
        Thread.sleep(280);
        assertEquals("rapid text changes should be coalesced into one callback", 1, criteriaCalls.get());

        onEdt(() -> {
            JTextField editor = (JTextField) panel.findComboBox.getEditor().getEditorComponent();
            editor.setText("needle2");
        });
        long deadline = System.currentTimeMillis() + 2000;
        while (criteriaCalls.get() < 2 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(2, criteriaCalls.get());

        // Enter 触发下一个并写入历史
        onEdt(() -> {
            JTextField editor = (JTextField) panel.findComboBox.getEditor().getEditorComponent();
            KeyEvent enter = new KeyEvent(editor, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0,
                    KeyEvent.VK_ENTER, KeyEvent.CHAR_UNDEFINED);
            for (java.awt.event.KeyListener listener : editor.getKeyListeners()) {
                listener.keyPressed(enter);
            }
        });
        assertEquals(1, nextCalls.get());
        assertEquals("needle2", panel.findComboBox.getItemAt(0));

        // Escape 关闭并回调焦点恢复入口
        onEdt(() -> {
            JTextField editor = (JTextField) panel.findComboBox.getEditor().getEditorComponent();
            KeyEvent escape = new KeyEvent(editor, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0,
                    KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED);
            for (java.awt.event.KeyListener listener : editor.getKeyListeners()) {
                listener.keyPressed(escape);
            }
        });
        assertFalse(panel.isVisible());
        assertEquals(1, closeCalls.get());
    }
}
