package org.jd.gui.view.component;

import org.jd.gui.util.swing.UiTokens;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/** 主工具栏的同尺寸线框图标，随 Swing 用户空间缩放绘制。 */
public enum WorkspaceIcon implements Icon {
    OPEN, TYPE, SEARCH, EXPORT, BACK, FORWARD;

    @Override public int getIconWidth() { return 16; }
    @Override public int getIconHeight() { return 16; }

    @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(component.isEnabled() ? UiTokens.mutedForeground() : UiTokens.disabledForeground());
        switch (this) {
            case OPEN -> {
                line(g, 2, 12, 2, 4, 6, 4, 7.5, 5.5, 13, 5.5, 13, 7.5);
                line(g, 2, 12, 4, 7.5, 15, 7.5, 13, 13, 2, 13, 2, 12);
            }
            case TYPE -> {
                g.drawRoundRect(2, 2, 12, 12, 4, 4);
                line(g, 5, 5, 11, 5);
                line(g, 8, 5, 8, 11);
            }
            case SEARCH -> {
                g.drawOval(2, 2, 8, 8);
                line(g, 9, 9, 14, 14);
            }
            case EXPORT -> {
                line(g, 7, 3, 3, 3, 3, 13, 13, 13, 13, 9);
                line(g, 8, 8, 14, 2);
                line(g, 10, 2, 14, 2, 14, 6);
            }
            case BACK -> {
                line(g, 13, 8, 3, 8);
                line(g, 7, 4, 3, 8, 7, 12);
            }
            case FORWARD -> {
                line(g, 3, 8, 13, 8);
                line(g, 9, 4, 13, 8, 9, 12);
            }
        }
        g.dispose();
    }

    private static void line(Graphics2D g, double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) {
            path.lineTo(xy[i], xy[i + 1]);
        }
        g.draw(path);
    }
}
