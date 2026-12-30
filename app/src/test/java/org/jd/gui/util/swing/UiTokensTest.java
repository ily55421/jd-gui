package org.jd.gui.util.swing;

import org.junit.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.Assert.*;

public class UiTokensTest {

    private static Object putAndReturn(String key, Object value) {
        Object old = UIManager.get(key);
        UIManager.put(key, value);
        return old;
    }

    private static void restore(String key, Object value) {
        UIManager.put(key, value);
    }

    @Test
    public void lightAndDarkTokensMaintainContrastAndEditorTheme() {
        Object oldPanelBg = UIManager.get("Panel.background");
        Object oldLabelBg = UIManager.get("Label.background");
        Object oldLabelFg = UIManager.get("Label.foreground");
        Object oldTextBg = UIManager.get("TextArea.background");
        Object oldTextFg = UIManager.get("TextArea.foreground");
        try {
            UIManager.put("Panel.background", Color.WHITE);
            UIManager.put("Label.background", Color.WHITE);
            UIManager.put("Label.foreground", Color.BLACK);
            UIManager.put("TextArea.background", Color.WHITE);
            UIManager.put("TextArea.foreground", Color.BLACK);

            assertFalse(UiTokens.isDark());
            assertEquals("rsyntaxtextarea/themes/eclipse.xml", UiTokens.editorThemeResource());
            assertTrue(UiTokens.contrastRatio(UiTokens.foreground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.mutedForeground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.errorForeground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.focusRing(), UiTokens.background()) >= 3.0);
            assertWorkspaceContrast();

            Color darkPanel = new Color(0x1E1E1E);
            UIManager.put("Panel.background", darkPanel);
            UIManager.put("Label.background", darkPanel);
            UIManager.put("Label.foreground", new Color(0xE6E6E6));
            UIManager.put("TextArea.background", darkPanel);
            UIManager.put("TextArea.foreground", new Color(0xE6E6E6));

            assertTrue(UiTokens.isDark());
            assertEquals("rsyntaxtextarea/themes/dark.xml", UiTokens.editorThemeResource());
            assertTrue(UiTokens.contrastRatio(UiTokens.foreground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.mutedForeground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.errorForeground(), UiTokens.background()) >= 4.5);
            assertTrue(UiTokens.contrastRatio(UiTokens.focusRing(), UiTokens.background()) >= 3.0);
            assertTrue(UiTokens.contrastRatio(UiTokens.editorForeground(), UiTokens.editorBackground()) >= 4.5);
            assertWorkspaceContrast();
        } finally {
            restore("Panel.background", oldPanelBg);
            restore("Label.background", oldLabelBg);
            restore("Label.foreground", oldLabelFg);
            restore("TextArea.background", oldTextBg);
            restore("TextArea.foreground", oldTextFg);
        }
    }

    private static void assertWorkspaceContrast() {
        assertTrue(UiTokens.contrastRatio(UiTokens.workspaceAccent(), UiTokens.workspaceBackground()) >= 3.0);
        assertTrue(UiTokens.contrastRatio(UiTokens.foreground(), UiTokens.workspaceChrome()) >= 4.5);
        assertTrue(UiTokens.contrastRatio(UiTokens.foreground(), UiTokens.workspaceSelection()) >= 4.5);
    }

    @Test
    public void ensureContrastAndFontDerivedSizesWork() {
        Color adjusted = UiTokens.ensureContrast(new Color(0x333333), Color.BLACK, 7.0);
        assertTrue("ensureContrast should reach target contrast",
                UiTokens.contrastRatio(adjusted, Color.BLACK) >= 7.0);

        JLabel small = new JLabel("x");
        small.setFont(new Font(Font.DIALOG, Font.PLAIN, 12));
        JLabel large = new JLabel("x");
        large.setFont(new Font(Font.DIALOG, Font.PLAIN, 24));
        assertTrue(UiTokens.controlHeight(large) > UiTokens.controlHeight(small));
        assertTrue(UiTokens.toolbarButtonSize() >= UiTokens.TOOLBAR_BUTTON_SIZE);
    }
}
