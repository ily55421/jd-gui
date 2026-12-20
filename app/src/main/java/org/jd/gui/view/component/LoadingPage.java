/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component;

import org.jd.gui.api.feature.Disposable;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.util.swing.UiTokens;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.net.URI;

/**
 * 容器打开占位页：100ms 内给出加载反馈；失败时展示可读错误与重试、复制错误、关闭操作。
 */
public class LoadingPage extends JPanel implements UriGettable, Disposable {
    protected final URI uri;
    protected final String fileName;
    protected final JLabel titleLabel;
    protected final JTextArea detailArea;
    protected final JProgressBar progressBar;
    protected final JButton retryButton;
    protected final JButton copyButton;
    protected final JButton closeButton;
    protected volatile String errorMessage = "";
    protected volatile boolean disposed = false;

    public LoadingPage(URI uri, String fileName, Runnable retryAction, Runnable closeAction) {
        super(new BorderLayout());
        this.uri = uri;
        this.fileName = fileName;

        JPanel center = new JPanel();
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        center.setBorder(UiTokens.dialogBorder());

        titleLabel = new JLabel("Opening " + fileName + "...");
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(titleLabel);
        center.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

        progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 20));
        center.add(progressBar);
        center.add(Box.createVerticalStrut(UiTokens.SPACE_SM));

        detailArea = new JTextArea();
        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setVisible(false);
        JScrollPane detailScroll = new JScrollPane(detailArea);
        detailScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        detailScroll.setPreferredSize(new Dimension(480, 120));
        detailScroll.setVisible(false);
        detailScroll.setName("loadingDetailScroll");
        center.add(detailScroll);
        center.add(Box.createVerticalGlue());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, UiTokens.SPACE_SM, 0));
        retryButton = new JButton("Retry");
        retryButton.setVisible(false);
        retryButton.addActionListener(e -> {
            if (retryAction != null) {
                retryAction.run();
            }
        });
        copyButton = new JButton("Copy error");
        copyButton.setVisible(false);
        copyButton.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(errorMessage), null));
        closeButton = new JButton("Close");
        closeButton.setVisible(false);
        closeButton.addActionListener(e -> {
            if (closeAction != null) {
                closeAction.run();
            }
        });
        buttons.add(retryButton);
        buttons.add(copyButton);
        buttons.add(closeButton);
        center.add(buttons);

        add(center, BorderLayout.CENTER);
    }

    @Override
    public URI getUri() {
        return uri;
    }

    public void showError(String message) {
        final String text = (message == null || message.isEmpty()) ? "Unknown error" : message;
        SwingUtil.invokeLater(() -> {
            if (disposed) {
                return;
            }
            errorMessage = text;
            titleLabel.setText("Failed to open " + fileName);
            titleLabel.setForeground(UiTokens.errorForeground());
            detailArea.setText(text);
            detailArea.setCaretPosition(0);
            detailArea.setVisible(true);
            if (getComponentCount() > 0 && getComponent(0) instanceof Container) {
                for (Component component : ((Container) getComponent(0)).getComponents()) {
                    if (component instanceof JScrollPane && "loadingDetailScroll".equals(component.getName())) {
                        component.setVisible(true);
                        break;
                    }
                }
            }
            progressBar.setVisible(false);
            retryButton.setVisible(true);
            copyButton.setVisible(true);
            closeButton.setVisible(true);
            revalidate();
            repaint();
        });
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    @Override
    public void dispose() {
        disposed = true;
    }
}
