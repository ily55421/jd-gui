package org.jd.gui.view.component;

import org.jd.gui.util.swing.UiTokens;

import javax.swing.BorderFactory;
import javax.swing.JSplitPane;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.Component;
import java.awt.Graphics;

/** 工作区分隔线只画一像素，拖拽命中区仍保留足够宽度。 */
public final class WorkspaceSplitPane extends JSplitPane {
    public WorkspaceSplitPane(Component left, Component right) {
        super(HORIZONTAL_SPLIT, left, right);
        setContinuousLayout(true);
        setDividerSize(7);
        setBorder(BorderFactory.createEmptyBorder());
    }

    @Override public void updateUI() {
        setUI(new BasicSplitPaneUI() {
            @Override public BasicSplitPaneDivider createDefaultDivider() {
                return new BasicSplitPaneDivider(this) {
                    @Override public void paint(Graphics g) {
                        g.setColor(UiTokens.workspaceBackground());
                        g.fillRect(0, 0, getWidth(), getHeight());
                        g.setColor(isMouseOver() ? UiTokens.workspaceAccent() : UiTokens.workspaceSeparator());
                        g.fillRect(getWidth() / 2, 0, 1, getHeight());
                    }

                    @Override protected void setMouseOver(boolean mouseOver) {
                        super.setMouseOver(mouseOver);
                        repaint();
                    }
                };
            }
        });
    }
}
