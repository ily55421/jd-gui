package org.jd.gui.util.swing;

import org.jd.gui.view.component.panel.TreeTabbedPanel;
import org.junit.Test;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;

import static org.junit.Assert.*;

public class LayoutGeometryTest {

    @Test
    public void middleEllipsisKeepsPrefixSuffixAndBoundedLength() {
        String path = "C:\\very\\long\\project\\path\\with\\many\\segments\\and\\target-directory\\output";
        String out = TextUtil.middleEllipsis(path, 32);
        assertEquals(32, out.length());
        assertTrue(out.contains("..."));
        assertTrue(out.startsWith("C:\\very\\long"));
        assertTrue(out.endsWith("output"));

        assertEquals("short", TextUtil.middleEllipsis("short", 32));
        assertEquals("", TextUtil.middleEllipsis(null, 32));
        assertEquals("", TextUtil.middleEllipsis("abc", 0));
        assertEquals(3, TextUtil.middleEllipsis("abcdef", 3).length());
    }

    @Test
    public void limitSizeCapsToScreenRatioAndRespectsMinimum() {
        Dimension large = WindowGeometry.limitSize(new Dimension(1200, 900), new Dimension(240, 120),
                800, 600, 0.8d, 0.8d);
        assertEquals(640, large.width);
        assertEquals(480, large.height);

        Dimension small = WindowGeometry.limitSize(new Dimension(1200, 900), new Dimension(240, 120),
                300, 200, 0.8d, 0.8d);
        assertEquals(240, small.width);
        assertEquals(160, small.height);
    }

    @Test
    public void clampLocationHandlesPrimaryAndNegativeSecondaryScreen() {
        Point p = WindowGeometry.clampLocation(new Point(5000, 5000), new Dimension(400, 300),
                new Rectangle(0, 0, 1280, 800));
        assertEquals(new Point(880, 500), p);

        Point secondary = WindowGeometry.clampLocation(new Point(-3000, -50), new Dimension(400, 300),
                new Rectangle(-1920, 0, 1920, 1080));
        assertEquals(new Point(-1920, 0), secondary);

        Point topRight = WindowGeometry.clampLocation(new Point(1200, 50), new Dimension(400, 300),
                new Rectangle(0, 0, 1280, 800));
        assertEquals(new Point(880, 50), topRight);
    }

    @Test
    public void fitToAvailableAppliesSizeAndPositionLimits() {
        Rectangle fitted = WindowGeometry.fitToAvailable(
                new Rectangle(5000, 5000, 1200, 900), new Dimension(240, 120),
                new Rectangle(0, 0, 1280, 800), 0.8d, 0.8d);
        assertEquals(1024, fitted.width);
        assertEquals(640, fitted.height);
        assertEquals(256, fitted.x);
        assertEquals(160, fitted.y);
    }

    @Test
    public void dividerLocationClampsToMinAnd45PercentWithRightMinimum() {
        assertEquals(450, TreeTabbedPanel.computeDividerLocation(800, 1000));
        assertEquals(150, TreeTabbedPanel.computeDividerLocation(100, 1000));
        assertEquals(260, TreeTabbedPanel.computeDividerLocation(260, 600));
        assertEquals(270, TreeTabbedPanel.computeDividerLocation(500, 600));
        assertEquals(150, TreeTabbedPanel.computeDividerLocation(300, 400));
        assertEquals(300, TreeTabbedPanel.computeDividerLocation(300, 0));
    }
}
