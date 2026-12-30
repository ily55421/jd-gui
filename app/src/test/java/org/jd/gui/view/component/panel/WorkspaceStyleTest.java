package org.jd.gui.view.component.panel;

import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.controller.StubApi;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.component.WorkspaceSplitPane;
import org.junit.Test;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.util.Map;

import static org.junit.Assert.*;

public class WorkspaceStyleTest {
    private static class Page extends JPanel implements UriGettable {
        @Override public URI getUri() { return URI.create("file:///workspace/test.jar"); }
    }

    @Test
    public void activeUnderlineFollowsSelectionAndTabStillCloses() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TabbedPanel<Page> panel = new TabbedPanel<>(new StubApi());
            JTabbedPane tabs = panel.getTabbedPane();
            Page first = new Page();
            Page second = new Page();
            panel.addPage("First", null, null, first);
            panel.addPage("Second", null, null, second);
            panel.setSize(420, 180);
            layout(panel);
            for (int policy : new int[]{JTabbedPane.WRAP_TAB_LAYOUT, JTabbedPane.SCROLL_TAB_LAYOUT}) {
                tabs.setTabLayoutPolicy(policy);
                for (int active = 0; active < 2; active++) {
                    tabs.setSelectedIndex(active);
                    layout(panel);
                    BufferedImage rendered = paint(tabs);
                    assertEquals(UiTokens.workspaceAccent().getRGB(), underlinePixel(tabs, rendered, active));
                    assertNotEquals(UiTokens.workspaceAccent().getRGB(), underlinePixel(tabs, rendered, 1 - active));
                }
            }
            JButton close = (JButton) ((JPanel) tabs.getTabComponentAt(1)).getComponent(1);
            close.doClick(0);
            assertEquals(1, tabs.getTabCount());
            assertSame(first, tabs.getSelectedComponent());
        });
    }

    @Test
    public void scrollLayoutCanReachLastTabWhenHeadersOverflow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TabbedPanel<Page> panel = new TabbedPanel<>(new StubApi());
            panel.preferencesChanged(Map.of(TabbedPanel.TAB_LAYOUT, "true"));
            JTabbedPane tabs = panel.getTabbedPane();
            panel.setSize(245, 150);
            for (int i = 0; i < 10; i++) {
                panel.addPage("Very long filename " + i, null, null, new Page());
            }
            layout(panel);
            assertEquals(9, tabs.getSelectedIndex());
            Rectangle lastTab = tabs.getBoundsAt(9);
            assertTrue(lastTab.intersects(new Rectangle(0, 0, tabs.getWidth(), tabs.getHeight())));
            int x = Math.max(0, lastTab.x) + 8;
            int y = lastTab.y + lastTab.height / 2;
            assertEquals(9, tabs.indexAtLocation(x, y));
        });
    }

    @Test
    public void thinDividerKeepsWideDraggableTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WorkspaceSplitPane pane = new WorkspaceSplitPane(new JPanel(), new JPanel());
            pane.setSize(420, 160);
            pane.setDividerLocation(160);
            layout(pane);
            Component divider = ((BasicSplitPaneUI) pane.getUI()).getDivider();
            assertEquals(new Insets(0, 0, 0, 0), pane.getInsets());
            assertTrue(divider.getWidth() >= 6);
            BufferedImage rendered = new BufferedImage(divider.getWidth(), divider.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = rendered.createGraphics();
            try { divider.paint(graphics); } finally { graphics.dispose(); }
            assertEquals(UiTokens.workspaceSeparator().getRGB(), rendered.getRGB(divider.getWidth() / 2, 25));
            assertEquals(UiTokens.workspaceBackground().getRGB(), rendered.getRGB(0, 25));
            int middle = divider.getWidth() / 2;
            divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_PRESSED, 0, InputEvent.BUTTON1_DOWN_MASK,
                    middle, 25, 1, false, MouseEvent.BUTTON1));
            divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_DRAGGED, 0, InputEvent.BUTTON1_DOWN_MASK,
                    middle + 30, 25, 0, false, MouseEvent.NOBUTTON));
            divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_RELEASED, 0, 0,
                    middle + 30, 25, 1, false, MouseEvent.BUTTON1));
            assertEquals(190, pane.getDividerLocation());
        });
    }

    private static int underlinePixel(JTabbedPane tabs, BufferedImage image, int index) {
        Rectangle tab = tabs.getBoundsAt(index);
        return image.getRGB(tab.x + tab.width / 2, tab.y + tab.height - 2);
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) layout(nested);
        }
    }

    private static BufferedImage paint(Component component) {
        BufferedImage image = new BufferedImage(component.getWidth(), component.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try { component.printAll(g); } finally { g.dispose(); }
        return image;
    }
}
