/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.model.configuration.Configuration;
import org.jd.gui.spi.PreferencesPanel;
import org.jd.gui.util.swing.SwingUtil;

import javax.swing.*;
import java.awt.*;
import org.jd.gui.util.swing.UiTokens;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.*;

public class PreferencesView implements PreferencesPanel.PreferencesPanelChangeListener {
    protected static final String DIALOG_WIDTH_KEY = "UiPreferences.preferencesDialogWidth";
    protected static final String DIALOG_HEIGHT_KEY = "UiPreferences.preferencesDialogHeight";
    protected static final int ADAPTIVE_MIN_WIDTH = UiTokens.DIALOG_MIN_WIDTH;
    protected static final int ADAPTIVE_DEFAULT_WIDTH = UiTokens.DIALOG_DEFAULT_WIDTH + 40;
    protected static final int ADAPTIVE_MAX_WIDTH = UiTokens.DIALOG_DEFAULT_WIDTH + 120;

    protected Map<String, String> preferences;
    protected Collection<PreferencesPanel> panels;
    protected HashMap<PreferencesPanel, Boolean> valids = new HashMap<>();
    protected JDialog preferencesDialog;
    protected JButton preferencesOkButton = new JButton();
    protected Runnable okCallback;
    public PreferencesView(Configuration configuration, JFrame mainFrame, Collection<PreferencesPanel> panels) {
        this.preferences = configuration.getPreferences();
        this.panels = panels;
        // Build GUI
        SwingUtil.invokeLater(() -> {
            preferencesDialog = new JDialog(mainFrame, "Preferences", false);

            JPanel panel = new JPanel();
            panel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
            panel.setLayout(new BorderLayout());
            preferencesDialog.add(panel);

            // Box for preferences panels
            Box preferencesPanels = Box.createVerticalBox();
            preferencesPanels.setBackground(panel.getBackground());
            preferencesPanels.setOpaque(true);
            Color errorBackgroundColor = Color.decode(configuration.getPreferences().get("JdGuiPreferences.errorBackgroundColor"));

            // Group "PreferencesPanel" by group name
            HashMap<String, ArrayList<PreferencesPanel>> groups = new HashMap<>();
            ArrayList<String> sortedGroupNames = new ArrayList<>();

            for (PreferencesPanel pp : panels) {
                ArrayList<PreferencesPanel> pps = groups.get(pp.getPreferencesGroupTitle());

                pp.init(errorBackgroundColor);
                pp.addPreferencesChangeListener(this);

                if (pps == null) {
                    String groupNames = pp.getPreferencesGroupTitle();
                    groups.put(groupNames, pps=new ArrayList<>());
                    sortedGroupNames.add(groupNames);
                }

                pps.add(pp);
            }

            Collections.sort(sortedGroupNames);

            // Add preferences panels
            for (String groupName : sortedGroupNames) {
                Box vbox = Box.createVerticalBox();
                vbox.setBorder(BorderFactory.createTitledBorder(groupName));

                ArrayList<PreferencesPanel> sortedPreferencesPanels = groups.get(groupName);
                Collections.sort(sortedPreferencesPanels, new PreferencesPanelComparator());

                for (PreferencesPanel pp : sortedPreferencesPanels) {
                    // Add title
                    Box hbox = Box.createHorizontalBox();
                    JLabel title = new JLabel(pp.getPreferencesPanelTitle());
                    title.setFont(title.getFont().deriveFont(Font.BOLD));
                    hbox.add(title);
                    hbox.add(Box.createHorizontalGlue());
                    hbox.setBorder(BorderFactory.createEmptyBorder(0, 0, 5, 0));
                    vbox.add(hbox);
                    // Add panel
                    JComponent component = pp.getPanel();
                    component.setMaximumSize(new Dimension(component.getMaximumSize().width, component.getPreferredSize().height));
                    vbox.add(component);
                }

                preferencesPanels.add(vbox);
            }

            JScrollPane preferencesScrollPane = new JScrollPane(preferencesPanels);
            // 长标签/高 DPI 缩放时允许横向滚动查看，避免被裁切
            preferencesScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            preferencesScrollPane.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
            panel.add(preferencesScrollPane, BorderLayout.CENTER);

            Box vbox = Box.createVerticalBox();
            panel.add(vbox, BorderLayout.SOUTH);

            vbox.add(Box.createVerticalStrut(15));

            // Buttons "Ok" and "Cancel"
            Box hbox = Box.createHorizontalBox();
            hbox.add(Box.createHorizontalGlue());
            preferencesOkButton.setText("   Ok   ");
            preferencesOkButton.addActionListener(e -> {
                for (PreferencesPanel pp : panels) {
                    pp.savePreferences(preferences);
                }
                preferencesDialog.setVisible(false);
                okCallback.run();
            });
            hbox.add(preferencesOkButton);
            hbox.add(Box.createHorizontalStrut(5));
            JButton preferencesCancelButton = new JButton("Cancel");
            Action preferencesCancelActionListener = new AbstractAction() {
                public void actionPerformed(ActionEvent actionEvent) { preferencesDialog.setVisible(false); }
            };
            preferencesCancelButton.addActionListener(preferencesCancelActionListener);
            hbox.add(preferencesCancelButton);
            vbox.add(hbox);

            // Last setup
            JRootPane rootPane = preferencesDialog.getRootPane();
            rootPane.setDefaultButton(preferencesOkButton);
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "PreferencesDescription.cancel");
            rootPane.getActionMap().put("PreferencesDescription.cancel", preferencesCancelActionListener);

            // 自适应宽度：不再固定 400px（高 DPI/长标签时避免拥挤与横向裁切）
            Rectangle available = org.jd.gui.util.swing.WindowGeometry.getAvailableBoundsFor(mainFrame);
            int maxWidth = Math.max(360, Math.min(ADAPTIVE_MAX_WIDTH, available.width - 40));
            int adaptiveWidth = Math.max(ADAPTIVE_MIN_WIDTH, Math.min(ADAPTIVE_MAX_WIDTH, Math.max(ADAPTIVE_DEFAULT_WIDTH, available.width - 120)));
            adaptiveWidth = Math.max(360, Math.min(adaptiveWidth, maxWidth));
            int maxHeight = Math.max(200, available.height - 60);
            int preferredHeight = Math.min(preferencesPanels.getPreferredSize().height + 2, maxHeight);

            int savedWidth = parsePreference(preferences.get(DIALOG_WIDTH_KEY), adaptiveWidth);
            int savedHeight = parsePreference(preferences.get(DIALOG_HEIGHT_KEY), preferredHeight);
            int width = Math.max(Math.min(ADAPTIVE_MIN_WIDTH, maxWidth), Math.min(savedWidth, maxWidth));
            int height = Math.max(Math.min(200, maxHeight), Math.min(savedHeight, maxHeight));

            preferencesScrollPane.setPreferredSize(new Dimension(width, Math.max(120, height - 80)));
            preferencesDialog.setMinimumSize(new Dimension(
                    Math.min(ADAPTIVE_MIN_WIDTH, maxWidth),
                    Math.min(200, maxHeight)));
            preferencesDialog.setResizable(true);
            preferencesDialog.addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override public void componentHidden(java.awt.event.ComponentEvent e) {
                    if (preferencesDialog.getWidth() > 0 && preferencesDialog.getHeight() > 0) {
                        preferences.put(DIALOG_WIDTH_KEY, String.valueOf(preferencesDialog.getWidth()));
                        preferences.put(DIALOG_HEIGHT_KEY, String.valueOf(preferencesDialog.getHeight()));
                    }
                }
            });

            // Prepare to display
            preferencesDialog.pack();
            preferencesDialog.setLocationRelativeTo(mainFrame);
        });
    }

    protected static int parsePreference(String value, int defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignore) {
            return defaultValue;
        }
    }

    public void show(Runnable okCallback) {
        this.okCallback = okCallback;

        SwingUtilities.invokeLater(() -> {
            // Init
            for (PreferencesPanel pp : panels) {
                pp.loadPreferences(preferences);
            }
            // Show
            preferencesDialog.setVisible(true);
        });
    }

    // --- PreferencesPanel.PreferencesChangeListener --- //
    public void preferencesPanelChanged(PreferencesPanel source) {
        SwingUtil.invokeLater(() -> {
            boolean valid = source.arePreferencesValid();

            valids.put(source, Boolean.valueOf(valid));

            if (valid) {
                for (PreferencesPanel pp : panels) {
                    if (valids.get(pp) == Boolean.FALSE) {
                        preferencesOkButton.setEnabled(false);
                        return;
                    }
                }
                preferencesOkButton.setEnabled(true);
            } else {
                preferencesOkButton.setEnabled(false);
            }
        });
    }

    protected static class PreferencesPanelComparator implements Comparator<PreferencesPanel> {
        @Override
        public int compare(PreferencesPanel pp1, PreferencesPanel pp2) {
            return pp1.getPreferencesPanelTitle().compareTo(pp2.getPreferencesPanelTitle());
        }
    }
}
