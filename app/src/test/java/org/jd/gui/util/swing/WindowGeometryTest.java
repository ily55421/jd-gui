package org.jd.gui.util.swing;

import org.junit.Test;

import java.awt.*;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class WindowGeometryTest {

    @Test
    public void restoresNegativeCoordinatesOnSecondaryMonitor() {
        List<Rectangle> screens = Arrays.asList(
            new Rectangle(0, 0, 1920, 1040),
            new Rectangle(-1920, 0, 1920, 1040));

        Rectangle result = WindowGeometry.normalizeWindowBounds(
            new Rectangle(-1800, 100, 800, 600), screens, 1000, 700, 760, 480);

        assertEquals(new Rectangle(-1800, 100, 800, 600), result);
    }

    @Test
    public void offscreenWindowFallsBackToCenteredDefault() {
        List<Rectangle> screens = Arrays.asList(new Rectangle(0, 0, 1920, 1040));

        Rectangle result = WindowGeometry.normalizeWindowBounds(
            new Rectangle(5000, 5000, 800, 600), screens, 1000, 700, 760, 480);

        assertEquals(new Rectangle(460, 170, 1000, 700), result);
    }

    @Test
    public void enforcesMinimumSizeAndClampsToScreen() {
        List<Rectangle> screens = Arrays.asList(new Rectangle(0, 0, 1920, 1040));

        Rectangle small = WindowGeometry.normalizeWindowBounds(
            new Rectangle(10, 10, 200, 100), screens, 1000, 700, 760, 480);
        assertEquals(new Dimension(760, 480), small.getSize());
        assertEquals(new Point(10, 10), small.getLocation());

        Rectangle huge = WindowGeometry.normalizeWindowBounds(
            new Rectangle(100, 100, 4000, 3000), screens, 1000, 700, 760, 480);
        assertEquals(new Dimension(1920, 1040), huge.getSize());
        assertEquals(new Point(0, 0), huge.getLocation());
    }

    @Test
    public void smallScreenShrinksDefaultAndMinimumSizes() {
        List<Rectangle> screens = Arrays.asList(new Rectangle(0, 0, 800, 600));

        Rectangle result = WindowGeometry.normalizeWindowBounds(
            new Rectangle(10, 10, 1000, 700), screens, 1000, 700, 760, 480);
        assertEquals(new Dimension(800, 600), result.getSize());

        Rectangle defaultBounds = WindowGeometry.createDefaultBounds(screens.get(0), 1000, 700);
        assertEquals(new Dimension(800, 600), defaultBounds.getSize());
        assertEquals(new Point(0, 0), defaultBounds.getLocation());
    }
}
