package org.jd.gui.view.component;

import org.junit.Test;

import javax.swing.SwingUtilities;

import static org.junit.Assert.assertEquals;

public class CustomLineNumbersPageTest {
    static class TestPage extends CustomLineNumbersPage {
        @Override protected boolean isHyperlinkEnabled(HyperlinkData hyperlinkData) { return false; }
        @Override protected void openHyperlink(int x, int y, HyperlinkData hyperlinkData) {}
        int[] map() { return lineNumberMap; }
        void applyMap(final int[] map, final int max) {
            setLineNumberMap(map, max);
        }
        void clear() {
            clearLineNumbers();
        }
        void putLine(int textAreaLine, int originalLine) {
            setLineNumber(textAreaLine, originalLine);
        }
        int lookup(int originalLine) {
            return getTextAreaLineNumber(originalLine);
        }
    }

    private static TestPage newPage() throws Exception {
        final TestPage[] holder = new TestPage[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new TestPage());
        return holder[0];
    }

    private static int linearReference(int[] map, int target) {
        if (map == null || map.length == 0) {
            return 1;
        }
        int textAreaLineNumber = 1;
        int greatestLowerSourceLineNumber = 0;
        int i = map.length;
        while (i-- > 0) {
            int sln = map[i];
            if (sln <= target) {
                if (greatestLowerSourceLineNumber < sln) {
                    greatestLowerSourceLineNumber = sln;
                    textAreaLineNumber = i;
                }
            }
        }
        return textAreaLineNumber;
    }

    @Test
    public void binarySearchMatchesLegacyLinearScan() throws Exception {
        TestPage page = newPage();
        int[][] maps = {
            {0, 1, 2, 3, 4, 5},
            {0, 1, 0, 1, 5, 0, 5, 10, 42, 0},
            {0, 0, 7, 0, 9, 0, 15, 0, 0, 100},
            {0, 5, 3, 7}, // non-monotonic fallback
            {0}
        };

        for (int[] map : maps) {
            final int[] copy = map.clone();
            SwingUtilities.invokeAndWait(() -> page.applyMap(copy.clone(), map.length - 1));
            for (int target = 0; target <= 60; target++) {
                assertEquals("map=" + java.util.Arrays.toString(map) + " target=" + target,
                        linearReference(map, target), page.lookup(target));
            }
        }
    }

    @Test
    public void incrementalSetLineNumberMatchesLegacyLinearScan() throws Exception {
        TestPage page = newPage();
        SwingUtilities.invokeAndWait(() -> {
            page.clear();
            page.putLine(1, 3);
            page.putLine(2, 3);
            page.putLine(3, 8);
            page.putLine(5, 8);
            page.putLine(7, 20);
        });

        SwingUtilities.invokeAndWait(() -> {
            int[] snapshot = page.map().clone();
            for (int target = 0; target <= 30; target++) {
                assertEquals(linearReference(snapshot, target), page.lookup(target));
            }
        });
    }
}
