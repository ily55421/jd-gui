package org.jd.gui.view.component;

import org.junit.Test;

import javax.swing.SwingUtilities;
import java.awt.event.ActionEvent;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LoadingPageTest {

    @Test
    public void loadingStateTransitionsToErrorWithRetryAndClose() throws Exception {
        final AtomicInteger retried = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final LoadingPage[] holder = new LoadingPage[1];
        SwingUtilities.invokeAndWait(() -> {
            LoadingPage page = new LoadingPage(URI.create("file:/tmp/demo.war"), "demo.war",
                    retried::incrementAndGet, closed::incrementAndGet);
            holder[0] = page;
        });
        LoadingPage page = holder[0];
        assertEquals(URI.create("file:/tmp/demo.war"), page.getUri());
        assertTrue(page.progressBar.isVisible());
        assertFalse(page.retryButton.isVisible());

        SwingUtilities.invokeAndWait(() -> page.showError("corrupted zip"));
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals("corrupted zip", page.getErrorMessage());
        assertFalse(page.progressBar.isVisible());
        assertTrue(page.retryButton.isVisible());
        assertTrue(page.copyButton.isVisible());
        assertTrue(page.closeButton.isVisible());

        SwingUtilities.invokeAndWait(() -> page.retryButton.doClick());
        assertEquals(1, retried.get());
        SwingUtilities.invokeAndWait(() -> page.closeButton.doClick());
        assertEquals(1, closed.get());
    }
}
