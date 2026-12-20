/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.swing;

import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 多显示器窗口几何工具：按“可用区域（扣除任务栏等屏幕插入区）”计算默认尺寸、居中位置，
 * 并校验保存的位置是否仍与任一屏幕有可见交集。
 */
public final class WindowGeometry {
    private WindowGeometry() {
    }

    public static List<Rectangle> getAvailableScreenBounds() {
        try {
            GraphicsEnvironment environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
            GraphicsDevice[] devices = environment.getScreenDevices();
            Toolkit toolkit = Toolkit.getDefaultToolkit();
            ArrayList<Rectangle> bounds = new ArrayList<>(devices.length);

            for (GraphicsDevice device : devices) {
                GraphicsConfiguration configuration = device.getDefaultConfiguration();
                Rectangle screen = configuration.getBounds();
                Insets insets = toolkit.getScreenInsets(configuration);
                bounds.add(new Rectangle(
                    screen.x + insets.left,
                    screen.y + insets.top,
                    Math.max(1, screen.width - insets.left - insets.right),
                    Math.max(1, screen.height - insets.top - insets.bottom)));
            }

            if (!bounds.isEmpty()) {
                return bounds;
            }
        } catch (HeadlessException ignore) {
            // 无图形环境时返回一个安全默认区域
        }

        return Collections.singletonList(new Rectangle(0, 0, 1280, 800));
    }

    public static Rectangle getPrimaryAvailableBounds() {
        return getAvailableScreenBounds().get(0);
    }

    public static Rectangle getAvailableBoundsFor(Component component) {
        List<Rectangle> screens = getAvailableScreenBounds();

        if (component != null && component.isDisplayable()) {
            try {
                GraphicsConfiguration configuration = component.getGraphicsConfiguration();
                if (configuration != null) {
                    Rectangle screenBounds = configuration.getBounds();
                    for (Rectangle screen : screens) {
                        if (screen.intersects(screenBounds) || screen.equals(screenBounds)) {
                            return screen;
                        }
                    }
                }
            } catch (HeadlessException ignore) {
                // 继续使用第一个屏幕
            }
        }

        return screens.get(0);
    }

    /**
     * 纯函数形式便于单元测试：校验/修正保存的窗口区域。
     */
    public static Rectangle normalizeWindowBounds(
            Rectangle saved, List<Rectangle> screens,
            int defaultWidth, int defaultHeight,
            int minimalWidth, int minimalHeight) {

        if ((screens == null) || screens.isEmpty()) {
            screens = Collections.singletonList(new Rectangle(0, 0, 1280, 800));
        }

        Rectangle primary = screens.get(0);
        if (saved == null || saved.width <= 0 || saved.height <= 0) {
            return createDefaultBounds(primary, defaultWidth, defaultHeight);
        }

        Rectangle bestScreen = null;
        long bestArea = 0L;
        for (Rectangle screen : screens) {
            Rectangle intersection = screen.intersection(saved);
            long area = (intersection.width <= 0 || intersection.height <= 0) ? 0L
                    : (long) intersection.width * (long) intersection.height;
            if (area > bestArea) {
                bestArea = area;
                bestScreen = screen;
            }
        }

        // 与任一屏幕都没有足够的可见交集 -> 回退到主屏安全默认布局
        if (bestScreen == null || bestArea < 40L * 20L) {
            return createDefaultBounds(primary, defaultWidth, defaultHeight);
        }

        int minimalW = Math.min(minimalWidth, bestScreen.width);
        int minimalH = Math.min(minimalHeight, bestScreen.height);
        int width = Math.max(minimalW, Math.min(saved.width, bestScreen.width));
        int height = Math.max(minimalH, Math.min(saved.height, bestScreen.height));
        int x = Math.max(bestScreen.x, Math.min(saved.x, bestScreen.x + bestScreen.width - width));
        int y = Math.max(bestScreen.y, Math.min(saved.y, bestScreen.y + bestScreen.height - height));

        return new Rectangle(x, y, width, height);
    }

    public static Rectangle createDefaultBounds(Rectangle screen, int defaultWidth, int defaultHeight) {
        int width = Math.max(1, Math.min(defaultWidth, screen.width));
        int height = Math.max(1, Math.min(defaultHeight, screen.height));
        int x = screen.x + Math.max(0, (screen.width - width) / 2);
        int y = screen.y + Math.max(0, (screen.height - height) / 2);
        return new Rectangle(x, y, width, height);
    }

    public static Rectangle createDefaultWindowBounds(int defaultWidth, int defaultHeight) {
        return createDefaultBounds(getPrimaryAvailableBounds(), defaultWidth, defaultHeight);
    }

    public static Rectangle createCenteredBounds(Component parent, int defaultWidth, int defaultHeight) {
        return createDefaultBounds(getAvailableBoundsFor(parent), defaultWidth, defaultHeight);
    }

    public static boolean isVisibleOnAnyScreen(Rectangle bounds) {
        if (bounds == null) {
            return false;
        }
        for (Rectangle screen : getAvailableScreenBounds()) {
            Rectangle intersection = screen.intersection(bounds);
            if (intersection.width > 0 && intersection.height > 0) {
                return true;
            }
        }
        return false;
    }
}
