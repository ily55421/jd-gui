package org.jd.gui.util.io;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class TextSizePolicyTest {

    @Test
    public void modeBoundariesMatchLargeTextPolicy() {
        assertEquals(TextSizePolicy.Mode.FULL, TextSizePolicy.modeFor(-1L));
        assertEquals(TextSizePolicy.Mode.FULL, TextSizePolicy.modeFor(1_000_000L));
        assertEquals(TextSizePolicy.Mode.MEDIUM, TextSizePolicy.modeFor(1_000_001L));
        assertEquals(TextSizePolicy.Mode.MEDIUM, TextSizePolicy.modeFor(5_000_000L));
        assertEquals(TextSizePolicy.Mode.PLAIN_PREVIEW, TextSizePolicy.modeFor(5_000_001L));
        assertEquals(TextSizePolicy.Mode.PLAIN_PREVIEW, TextSizePolicy.modeFor(10_000_000L));
        assertEquals(TextSizePolicy.Mode.LARGE_FILE, TextSizePolicy.modeFor(10_000_001L));

        assertTrue(TextSizePolicy.isFoldingAllowed(TextSizePolicy.Mode.FULL));
        assertFalse(TextSizePolicy.isFoldingAllowed(TextSizePolicy.Mode.MEDIUM));
        assertFalse(TextSizePolicy.isFoldingAllowed(TextSizePolicy.Mode.PLAIN_PREVIEW));
        assertFalse(TextSizePolicy.isFoldingAllowed(TextSizePolicy.Mode.LARGE_FILE));

        assertTrue(TextSizePolicy.isMarkAllAllowed(TextSizePolicy.Mode.FULL));
        assertFalse(TextSizePolicy.isMarkAllAllowed(TextSizePolicy.Mode.MEDIUM));
        assertFalse(TextSizePolicy.isMarkAllAllowed(TextSizePolicy.Mode.LARGE_FILE));

        assertTrue(TextSizePolicy.isAutoAnalysisAllowed(TextSizePolicy.Mode.MEDIUM));
        assertFalse(TextSizePolicy.isAutoAnalysisAllowed(TextSizePolicy.Mode.PLAIN_PREVIEW));
        assertTrue(TextSizePolicy.isPreviewOnly(TextSizePolicy.Mode.LARGE_FILE));
    }

    @Test
    public void normalizedTextReaderHandlesCrLfAndBoundedPreview() {
        byte[] bytes = "a\r\nb\rc\nd".getBytes(StandardCharsets.UTF_8);
        TextReader.Preview all = TextReader.readNormalizedPreview(new ByteArrayInputStream(bytes), 100);
        assertEquals("a\nb\nc\nd", all.text);
        assertFalse(all.truncated);

        TextReader.Preview cut = TextReader.readNormalizedPreview(new ByteArrayInputStream(bytes), 3);
        assertEquals("a\nb", cut.text);
        assertTrue(cut.truncated);

        TextReader.Preview exact = TextReader.readNormalizedPreview(
                new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)), 3);
        assertEquals("abc", exact.text);
        assertFalse(exact.truncated);

        assertEquals("a\nb\nc\nd", TextReader.getNormalizedText(new ByteArrayInputStream(bytes)));
    }
}
