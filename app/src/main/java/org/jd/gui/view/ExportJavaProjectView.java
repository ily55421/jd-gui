/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.util.swing.SwingUtil;

import javax.swing.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;

public class ExportJavaProjectView {
    protected JDialog exportJavaProjectDialog;
    protected JLabel exportJavaProjectLabel;
    protected JProgressBar exportJavaProjectProgressBar;

    public ExportJavaProjectView(JFrame mainFrame, Runnable cancelCallback) {
        // Build GUI
        SwingUtil.invokeLater(() -> {
            exportJavaProjectDialog = new JDialog(mainFrame, "Export Java Project", false);
            exportJavaProjectDialog.setResizable(false);
            exportJavaProjectDialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent e) {
                    cancelCallback.run();
                }
            });

            Box vbox = Box.createVerticalBox();
            vbox.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
            exportJavaProjectDialog.add(vbox);

            // First label "Exporting to 'directory' ..."
            Box hbox = Box.createHorizontalBox();
            hbox.add(exportJavaProjectLabel = new JLabel());
            hbox.add(Box.createHorizontalGlue());
            vbox.add(hbox);

            vbox.add(Box.createVerticalStrut(10));

            vbox.add(exportJavaProjectProgressBar = new JProgressBar());

            vbox.add(Box.createVerticalStrut(15));

            // Button "Cancel"
            hbox = Box.createHorizontalBox();
            hbox.add(Box.createHorizontalGlue());
            JButton exportJavaProjectCancelButton = new JButton("Cancel");
            Action exportJavaProjectCancelActionListener = new AbstractAction() {
                public void actionPerformed(ActionEvent actionEvent) {
                    cancelCallback.run();
                    exportJavaProjectDialog.setVisible(false);
                }
            };
            exportJavaProjectCancelButton.addActionListener(exportJavaProjectCancelActionListener);
            hbox.add(exportJavaProjectCancelButton);
            vbox.add(hbox);

            // Last setup
            JRootPane rootPane = exportJavaProjectDialog.getRootPane();
            rootPane.setDefaultButton(exportJavaProjectCancelButton);
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ExportJavaProjectView.cancel");
            rootPane.getActionMap().put("ExportJavaProjectView.cancel", exportJavaProjectCancelActionListener);

            // Prepare to display
            exportJavaProjectDialog.pack();
        });
    }

    public void show(File directory) {
        SwingUtil.invokeLater(() -> {
            // Init
            exportJavaProjectLabel.setText("Exporting to '" + directory.getAbsolutePath() + "'...");
            exportJavaProjectProgressBar.setValue(0);
            exportJavaProjectProgressBar.setMaximum(10);
            exportJavaProjectProgressBar.setIndeterminate(true);
            exportJavaProjectDialog.pack();
            // Show
            exportJavaProjectDialog.setLocationRelativeTo(exportJavaProjectDialog.getParent());
            exportJavaProjectDialog.setVisible(true);
        });
    }

    public boolean isVisible() { return exportJavaProjectDialog.isVisible(); }

    public void setMaxValue(int maxValue) {
        SwingUtil.invokeLater(() -> {
            if (maxValue > 0) {
                exportJavaProjectProgressBar.setMaximum(maxValue);
                exportJavaProjectProgressBar.setIndeterminate(false);
            } else {
                exportJavaProjectProgressBar.setIndeterminate(true);
            }
        });
    }

    public void updateProgressBar(int value) {
        SwingUtil.invokeLater(() -> {
            exportJavaProjectProgressBar.setValue(value);
        });
    }

    public void hide() {
        SwingUtil.invokeLater(() -> {
            exportJavaProjectDialog.setVisible(false);
        });
    }

    public void showActionFailedDialog() {
        SwingUtil.invokeLater(() -> {
            JOptionPane.showMessageDialog(exportJavaProjectDialog, "'Export Java Project' action failed.", "Error", JOptionPane.ERROR_MESSAGE);
        });
    }
}
