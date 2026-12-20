package org.jd.gui.view;

import org.junit.Test;

import static org.junit.Assert.*;

public class PreferencesSizingTest {

    @Test
    public void parsePreferenceFallsBackOnInvalidValues() {
        assertEquals(680, PreferencesView.parsePreference(null, 680));
        assertEquals(680, PreferencesView.parsePreference("", 680));
        assertEquals(680, PreferencesView.parsePreference("not-a-number", 680));
        assertEquals(720, PreferencesView.parsePreference(" 720 ", 680));
        assertTrue(PreferencesView.ADAPTIVE_DEFAULT_WIDTH >= 640 && PreferencesView.ADAPTIVE_DEFAULT_WIDTH <= 760);
        assertTrue(PreferencesView.ADAPTIVE_MAX_WIDTH <= 760);
    }
}
