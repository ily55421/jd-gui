package org.jd.gui.view.component;

import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.controller.StubApi;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.view.component.panel.TabbedPanel;
import org.junit.Test;

import javax.swing.*;
import java.awt.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AccessibilityUiTest {

    static class DummyPage extends JPanel implements UriGettable {
        @Override public URI getUri() { return URI.create("file:///test!/Dummy.class"); }
    }

    private static List<Component> flatten(Component component) {
        List<Component> all = new ArrayList<>();
        all.add(component);
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                all.addAll(flatten(child));
            }
        }
        return all;
    }

    @Test
    public void tabCloseButtonIsFocusableAndAccessible() throws Exception {
        final TabbedPanel<DummyPage>[] holder = new TabbedPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            TabbedPanel<DummyPage> panel = new TabbedPanel<>(new StubApi());
            panel.addPage("Demo.java", null, "Demo tooltip", new DummyPage());
            holder[0] = panel;
        });

        JPanel tabComponent = (JPanel) holder[0].getTabbedPane().getTabComponentAt(0);
        JButton closeButton = null;
        for (Component component : flatten(tabComponent)) {
            if (component instanceof JButton) {
                closeButton = (JButton) component;
                break;
            }
        }
        assertNotNull("tab must use a focusable JButton close control", closeButton);
        assertTrue(closeButton.isFocusable());
        assertNotNull(closeButton.getAccessibleContext().getAccessibleName());
        assertTrue(closeButton.getAccessibleContext().getAccessibleName().contains("Close"));
        assertEquals("Close this panel", closeButton.getToolTipText());
    }

    @Test
    public void iconButtonHasAccessibleNameTooltipAndTokenHeight() throws Exception {
        final AtomicInteger clicks = new AtomicInteger();
        final IconButton[] holder = new IconButton[1];
        SwingUtilities.invokeAndWait(() -> {
            Action action = new AbstractAction("Search") {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                    clicks.incrementAndGet();
                }
            };
            action.putValue(Action.SHORT_DESCRIPTION, "Search in container");
            IconButton button = new IconButton(action);
            holder[0] = button;
        });
        IconButton button = holder[0];
        assertEquals("Search", button.getAccessibleContext().getAccessibleName());
        assertEquals("Search in container", button.getToolTipText());
        assertTrue(button.getPreferredSize().height >= UiTokens.toolbarButtonSize());
        assertNotNull(button.getBorder());
        button.doClick();
        assertEquals(1, clicks.get());
    }
}
