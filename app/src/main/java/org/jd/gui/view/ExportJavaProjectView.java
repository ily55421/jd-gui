/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.TextUtil;
import org.jd.gui.util.swing.UiTokens;
import org.jd.gui.util.swing.WindowGeometry;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.List;

public class ExportJavaProjectView {
    protected static final int MAX_LABEL_CHARS = 64;

    protected JDialog exportJavaProjectDialog;
    protected JLabel exportJavaProjectLabel;
    protected JLabel stageLabel;
    protected JLabel progressLabel;
    protected JProgressBar exportJavaProjectProgressBar;
    protected JButton cancelButton;
    protected Runnable cancelCallback;
    protected String targetPath = "";

    public ExportJavaProjectView(JFrame mainFrame, Runnable cancelCallback) {
        this.cancelCallback = cancelCallback;
        // Build GUI
        SwingUtil.invokeLater(() -> {
            exportJavaProjectDialog = new JDialog(mainFrame, "Export Java Project", false);
            exportJavaProjectDialog.setResizable(false);
            exportJavaProjectDialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            exportJavaProjectDialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent e) {
                    requestCancel();
                }
            });

            JPanel panel = new JPanel(new BorderLayout(0, UiTokens.SPACE_SM));
            panel.setBorder(UiTokens.dialogBorder());
            exportJavaProjectDialog.add(panel);

            // 长路径中间省略，完整路径放入 tooltip，避免撑宽窗口
            exportJavaProjectLabel = new JLabel();
            panel.add(exportJavaProjectLabel, BorderLayout.NORTH);

            JPanel centerPanel = new JPanel();
            centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
            stageLabel = new JLabel(" ");
            stageLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            centerPanel.add(stageLabel);
            centerPanel.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

            exportJavaProjectProgressBar = new JProgressBar();
            exportJavaProjectProgressBar.setAlignmentX(Component.LEFT_ALIGNMENT);
            centerPanel.add(exportJavaProjectProgressBar);
            centerPanel.add(Box.createVerticalStrut(UiTokens.SPACE_XS));

            progressLabel = new JLabel(" ");
            progressLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            centerPanel.add(progressLabel);
            panel.add(centerPanel, BorderLayout.CENTER);

            // Button "Cancel"
            JPanel buttonPanel = new JPanel(new BorderLayout());
            cancelButton = new JButton("Cancel");
            cancelButton.addActionListener(e -> requestCancel());
            buttonPanel.add(cancelButton, BorderLayout.EAST);
            panel.add(buttonPanel, BorderLayout.SOUTH);

            // Last setup
            JRootPane rootPane = exportJavaProjectDialog.getRootPane();
            rootPane.setDefaultButton(cancelButton);
            Action cancelAction = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent actionEvent) {
                    requestCancel();
                }
            };
            rootPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ExportJavaProjectView.cancel");
            rootPane.getActionMap().put("ExportJavaProjectView.cancel", cancelAction);

            exportJavaProjectDialog.setMinimumSize(new Dimension(380, 150));
            // Prepare to display
            exportJavaProjectDialog.pack();
        });
    }

    public void show(File directory) {
        targetPath = (directory == null) ? "" : directory.getAbsolutePath();
        SwingUtil.invokeLater(() -> {
            // Init
            String abbreviated = TextUtil.middleEllipsis(targetPath, MAX_LABEL_CHARS);
            exportJavaProjectLabel.setText("Exporting to '" + abbreviated + "'");
            exportJavaProjectLabel.setToolTipText("Exporting to '" + targetPath + "'");
            stageLabel.setText("Preparing...");
            progressLabel.setText(" ");
            cancelButton.setText("Cancel");
            cancelButton.setEnabled(true);
            exportJavaProjectProgressBar.setValue(0);
            exportJavaProjectProgressBar.setMaximum(10);
            exportJavaProjectProgressBar.setIndeterminate(true);
            exportJavaProjectDialog.pack();
            capDialogWidth();
            // Show
            exportJavaProjectDialog.setLocationRelativeTo(exportJavaProjectDialog.getParent());
            exportJavaProjectDialog.setVisible(true);
        });
    }

    protected void capDialogWidth() {
        Rectangle available = WindowGeometry.getAvailableBoundsFor(exportJavaProjectDialog.getParent());
        int maxWidth = Math.max(360, Math.min(620, available.width - 40));
        if (exportJavaProjectDialog.getWidth() > maxWidth) {
            exportJavaProjectDialog.setSize(maxWidth, exportJavaProjectDialog.getHeight());
        }
        int maxHeight = Math.max(150, available.height - 40);
        if (exportJavaProjectDialog.getHeight() > maxHeight) {
            exportJavaProjectDialog.setSize(exportJavaProjectDialog.getWidth(), maxHeight);
        }
    }

    public boolean isVisible() {
        return (exportJavaProjectDialog != null) && exportJavaProjectDialog.isVisible();
    }

    public void showCancelling() {
        SwingUtil.invokeLater(() -> {
            if (cancelButton != null) {
                cancelButton.setEnabled(false);
                cancelButton.setText("Cancelling...");
            }
            if (stageLabel != null) {
                stageLabel.setText("Cancelling... waiting for current file to finish");
            }
        });
    }

    public void setStage(String stage) {
        SwingUtil.invokeLater(() -> {
            if (stageLabel != null) {
                stageLabel.setText((stage == null || stage.isEmpty()) ? " " : stage);
            }
        });
    }

    public void setMaxValue(int maxValue) {
        SwingUtil.invokeLater(() -> {
            if (maxValue > 0) {
                exportJavaProjectProgressBar.setMaximum(maxValue);
                exportJavaProjectProgressBar.setValue(0);
                exportJavaProjectProgressBar.setIndeterminate(false);
                progressLabel.setText("0 / " + maxValue);
            } else {
                exportJavaProjectProgressBar.setIndeterminate(true);
                progressLabel.setText(" ");
            }
        });
    }

    public void updateProgressBar(int value) {
        SwingUtil.invokeLater(() -> {
            exportJavaProjectProgressBar.setValue(value);
            int max = exportJavaProjectProgressBar.getMaximum();
            if (max > 0 && !exportJavaProjectProgressBar.isIndeterminate()) {
                progressLabel.setText(value + " / " + max);
            }
        });
    }

    public void hide() {
        SwingUtil.invokeLater(() -> {
            if (exportJavaProjectDialog != null) {
                exportJavaProjectDialog.setVisible(false);
            }
        });
    }

    public void showActionFailedDialog() {
        SwingUtil.invokeLater(() -> {
            JOptionPane.showMessageDialog(exportJavaProjectDialog, "'Export Java Project' action failed.", "Error", JOptionPane.ERROR_MESSAGE);
        });
    }

    /**
     * 部分失败时展示前 20 条错误，并支持复制完整错误日志。
     */
    public void showErrorsDialog(int errorCount, List<String> displayErrors, List<String> allErrors) {
        SwingUtil.invokeLater(() -> {
            StringBuilder summary = new StringBuilder();
            summary.append("Export finished with ").append(errorCount).append(" error(s).");
            if (displayErrors != null && !displayErrors.isEmpty()) {
                summary.append("\n\nFirst ").append(displayErrors.size()).append(" error(s):\n");
                for (String error : displayErrors) {
                    summary.append(error).append('\n');
                }
            }
            if (errorCount > ((displayErrors == null) ? 0 : displayErrors.size())) {
                summary.append("\n... ").append(errorCount - displayErrors.size()).append(" more error(s).");
            }
            JTextArea textArea = new JTextArea(summary.toString(), 12, 56);
            textArea.setEditable(false);
            JScrollPane scrollPane = new JScrollPane(textArea);
            Object[] options = { "Copy all errors", "Close" };
            int choice = JOptionPane.showOptionDialog(
                    exportJavaProjectDialog,
                    scrollPane,
                    "Export Java Project - Errors",
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.ERROR_MESSAGE,
                    null,
                    options,
                    options[1]);
            if (choice == JOptionPane.YES_OPTION) {
                StringBuilder all = new StringBuilder();
                if (allErrors != null) {
                    for (String error : allErrors) {
                        all.append(error).append(System.lineSeparator());
                    }
                }
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(all.toString()), null);
            }
        });
    }

    protected void requestCancel() {
        if (cancelButton != null) {
            if (!cancelButton.isEnabled()) {
                return;
            }
            cancelButton.setEnabled(false);
            cancelButton.setText("Cancelling...");
        }
        if (stageLabel != null) {
            stageLabel.setText("Cancelling... waiting for current file to finish");
        }
        cancelCallback.run();
    }
}
