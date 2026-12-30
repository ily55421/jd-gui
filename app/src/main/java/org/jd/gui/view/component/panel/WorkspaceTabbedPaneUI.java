package org.jd.gui.view.component.panel;

import org.jd.gui.util.swing.UiTokens;

import javax.swing.SwingConstants;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;

/** 仅为工作区顶部标签换一层绘制，保留 Swing 的滚动、多行布局和键盘行为。 */
final class WorkspaceTabbedPaneUI extends BasicTabbedPaneUI {
    @Override protected void installDefaults() {
        super.installDefaults();
        tabPane.setBackground(UiTokens.workspaceChrome());
        tabPane.setOpaque(true);
        tabInsets = new Insets(1, 10, 1, 8);
        selectedTabPadInsets = new Insets(0, 0, 0, 0);
        tabAreaInsets = new Insets(0, 4, 0, 0);
        contentBorderInsets = new Insets(0, 0, 0, 0);
    }

    @Override protected int getTabRunOverlay(int placement) {
        return 0;
    }

    @Override protected void paintTabBackground(Graphics g, int placement, int index,
                                                  int x, int y, int width, int height, boolean selected) {
        g.setColor(selected ? UiTokens.workspaceBackground()
                : index == getRolloverTab() ? UiTokens.workspaceHover() : UiTokens.workspaceChrome());
        g.fillRect(x, y, width, height);
        if (selected) {
            g.setColor(UiTokens.workspaceAccent());
            g.fillRect(x, y + height - 2, width, 2);
        }
    }

    @Override protected void paintTabBorder(Graphics g, int placement, int index,
                                              int x, int y, int width, int height, boolean selected) {
        g.setColor(UiTokens.workspaceSeparator());
        g.fillRect(x + width - 1, y + 6, 1, Math.max(0, height - 12));
    }

    @Override protected void paintContentBorder(Graphics g, int placement, int selectedIndex) {
        Insets insets = tabPane.getInsets();
        int y = insets.top + calculateTabAreaHeight(SwingConstants.TOP, runCount, maxTabHeight);
        g.setColor(UiTokens.workspaceSeparator());
        g.drawLine(insets.left, y, tabPane.getWidth() - insets.right - 1, y);
    }

    @Override protected void paintFocusIndicator(Graphics g, int placement, Rectangle[] rects,
                                                   int index, Rectangle iconRect, Rectangle textRect, boolean selected) {
        if (tabPane.hasFocus() && getFocusIndex() == index) {
            Rectangle r = rects[index];
            g.setColor(UiTokens.focusRing());
            g.drawRoundRect(r.x + 2, r.y + 2, r.width - 5, r.height - 6, 5, 5);
        }
    }

    @Override protected void setRolloverTab(int index) {
        int previous = getRolloverTab();
        super.setRolloverTab(index);
        if (index != previous) {
            repaintTab(previous);
            repaintTab(index);
        }
    }

    private void repaintTab(int index) {
        if (index >= 0 && index < tabPane.getTabCount()) {
            tabPane.repaint(getTabBounds(tabPane, index));
        }
    }
}
