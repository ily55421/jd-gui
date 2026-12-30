/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view;

import org.jd.gui.Constants;
import org.jd.gui.api.API;
import org.jd.gui.api.feature.*;
import org.jd.gui.model.configuration.Configuration;
import org.jd.gui.model.history.History;
import org.jd.gui.service.platform.PlatformService;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.component.FindPanel;
import org.jd.gui.view.component.IconButton;
import org.jd.gui.view.component.WorkspaceIcon;
import org.jd.gui.view.component.panel.MainTabbedPanel;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.io.File;
import java.net.URI;
import java.util.Arrays;
import org.jd.gui.util.swing.UiTokens;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.jd.gui.util.swing.SwingUtil.*;

@SuppressWarnings("unchecked")
public class MainView<T extends JComponent & UriGettable> implements UriOpenable, PreferencesChangeListener {
    protected History history;
    protected Consumer<File> openFilesCallback;
    protected JFrame mainFrame;
    protected JMenu recentFiles = new JMenu("Recent Files");
    protected Action closeAction;
    protected Action openTypeAction;
    protected Action backwardAction;
    protected Action forwardAction;
    protected MainTabbedPanel mainTabbedPanel;
    protected FindPanel findPanel;
    protected JLabel statusLabel;

    public MainView(
            Configuration configuration, API api, History history,
            ActionListener openActionListener,
            ActionListener closeActionListener,
            ActionListener saveActionListener,
            ActionListener saveAllSourcesActionListener,
            ActionListener exportJavaProjectActionListener,
            ActionListener exitActionListener,
            ActionListener copyActionListener,
            ActionListener pasteActionListener,
            ActionListener selectAllActionListener,
            ActionListener findActionListener,
            ActionListener findPreviousActionListener,
            ActionListener findNextActionListener,
            ActionListener findCaseSensitiveActionListener,
            Runnable findCriteriaChangedCallback,
            ActionListener openTypeActionListener,
            ActionListener openTypeHierarchyActionListener,
            ActionListener goToActionListener,
            ActionListener backwardActionListener,
            ActionListener forwardActionListener,
            ActionListener searchActionListener,
            ActionListener jdWebSiteActionListener,
            ActionListener jdGuiIssuesActionListener,
            ActionListener jdCoreIssuesActionListener,
            ActionListener preferencesActionListener,
            ActionListener aboutActionListener,
            Runnable panelClosedCallback,
            Consumer<T> currentPageChangedCallback,
            Consumer<File> openFilesCallback,
            ActionListener resetWindowLayoutActionListener) {
        this.history = history;
        this.openFilesCallback = openFilesCallback;
        // Build GUI
        invokeLater(() -> {
            mainFrame = new JFrame("Java Decompiler");
            mainFrame.setIconImages(Arrays.asList(getImage("/org/jd/gui/images/jd_icon_32.png"), getImage("/org/jd/gui/images/jd_icon_64.png"), getImage("/org/jd/gui/images/jd_icon_128.png")));
            mainFrame.getAccessibleContext().setAccessibleName("Java Decompiler");
            mainFrame.setMinimumSize(new Dimension(Constants.MINIMAL_WIDTH, Constants.MINIMAL_HEIGHT));
            mainFrame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            mainFrame.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override public void windowClosing(java.awt.event.WindowEvent e) {
                    exitActionListener.actionPerformed(new java.awt.event.ActionEvent(mainFrame, java.awt.event.ActionEvent.ACTION_PERFORMED, "exit"));
                }
            });

            // Find panel //
            Color findErrorBackgroundColor = Color.decode(configuration.getPreferences().get("JdGuiPreferences.errorBackgroundColor"));
            findPanel = new FindPanel(
                    findNextActionListener, findPreviousActionListener, findCaseSensitiveActionListener,
                    findCriteriaChangedCallback, findErrorBackgroundColor, this::hideFindPanelAndRestoreFocus);
            // Actions //
            boolean browser = Desktop.isDesktopSupported() ? Desktop.getDesktop().isSupported(Desktop.Action.BROWSE) : false;
            Action openAction = newAction("Open File...", newImageIcon("/org/jd/gui/images/open.png"), true, "Open a file", openActionListener);
            closeAction = newAction("Close", false, closeActionListener);
            JToolBar toolBar;
            Action saveAction = newAction("Save", newImageIcon("/org/jd/gui/images/save.png"), false, saveActionListener);
            Action saveAllSourcesAction = newAction("Save All Sources", newImageIcon("/org/jd/gui/images/save_all.png"), false, saveAllSourcesActionListener);
            Action exportJavaProjectAction = newAction("Export Java Project...", newImageIcon("/org/jd/gui/images/war_obj.gif"), false, "Export the current WAR/JAR as a Maven project", exportJavaProjectActionListener);
            Action exitAction = newAction("Exit", true, "Quit this program", exitActionListener);
            Action copyAction = newAction("Copy", newImageIcon("/org/jd/gui/images/copy.png"), false, copyActionListener);
            Action pasteAction = newAction("Paste Log", newImageIcon("/org/jd/gui/images/paste.png"), true, pasteActionListener);
            Action selectAllAction = newAction("Select all", false, selectAllActionListener);
            Action findAction = newAction("Find...", false, findActionListener);
            openTypeAction = newAction("Open Type...", newImageIcon("/org/jd/gui/images/open_type.png"), false, openTypeActionListener);
            Action openTypeHierarchyAction = newAction("Open Type Hierarchy...", false, openTypeHierarchyActionListener);
            Action goToAction = newAction("Go to Line...", false, goToActionListener);
            backwardAction = newAction("Back", newImageIcon("/org/jd/gui/images/backward_nav.png"), false, backwardActionListener);
            forwardAction = newAction("Forward", newImageIcon("/org/jd/gui/images/forward_nav.png"), false, forwardActionListener);
            Action searchAction = newAction("Search...", newImageIcon("/org/jd/gui/images/search_src.png"), false, searchActionListener);
            Action jdWebSiteAction = newAction("JD Web site", browser, "Open JD Web site", jdWebSiteActionListener);
            Action jdGuiIssuesActionAction = newAction("JD-GUI issues", browser, "Open JD-GUI issues page", jdGuiIssuesActionListener);
            Action jdCoreIssuesActionAction = newAction("JD-Core issues", browser, "Open JD-Core issues page", jdCoreIssuesActionListener);
            Action preferencesAction = newAction("Preferences...", newImageIcon("/org/jd/gui/images/preferences.png"), true, "Open the preferences panel", preferencesActionListener);
            Action aboutAction = newAction("About...", true, "About JD-GUI", aboutActionListener);
            Action resetWindowLayoutAction = newAction("Reset Window Layout", true, "Reset window size and tree divider", resetWindowLayoutActionListener);

            // Menu //
            int menuShortcutKeyMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();
            JMenuBar menuBar = new JMenuBar();
            JMenu menu = new JMenu("File");
            menuBar.add(menu);
            menu.add(openAction).setAccelerator(KeyStroke.getKeyStroke('O', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(closeAction).setAccelerator(KeyStroke.getKeyStroke('W', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(saveAction).setAccelerator(KeyStroke.getKeyStroke('S', menuShortcutKeyMask));
            menu.add(saveAllSourcesAction).setAccelerator(KeyStroke.getKeyStroke('S', menuShortcutKeyMask|InputEvent.ALT_MASK));
            menu.add(exportJavaProjectAction);
            menu.addSeparator();
            menu.add(recentFiles);
            if (!PlatformService.getInstance().isMac()) {
                menu.addSeparator();
                menu.add(exitAction).setAccelerator(KeyStroke.getKeyStroke('X', InputEvent.ALT_MASK));
            }
            menu = new JMenu("Edit");
            menuBar.add(menu);
            menu.add(copyAction).setAccelerator(KeyStroke.getKeyStroke('C', menuShortcutKeyMask));
            menu.add(pasteAction).setAccelerator(KeyStroke.getKeyStroke('V', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(selectAllAction).setAccelerator(KeyStroke.getKeyStroke('A', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(findAction).setAccelerator(KeyStroke.getKeyStroke('F', menuShortcutKeyMask));
            menu = new JMenu("Navigation");
            menuBar.add(menu);
            menu.add(openTypeAction).setAccelerator(KeyStroke.getKeyStroke('T', menuShortcutKeyMask));
            menu.add(openTypeHierarchyAction).setAccelerator(KeyStroke.getKeyStroke('H', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(goToAction).setAccelerator(KeyStroke.getKeyStroke('L', menuShortcutKeyMask));
            menu.addSeparator();
            menu.add(backwardAction).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.ALT_MASK));
            menu.add(forwardAction).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_MASK));
            menu = new JMenu("Search");
            menuBar.add(menu);
            menu.add(searchAction).setAccelerator(KeyStroke.getKeyStroke('S', menuShortcutKeyMask|InputEvent.SHIFT_MASK));
            menu = new JMenu("Help");
            menuBar.add(menu);
            if (browser) {
                menu.add(jdWebSiteAction);
                menu.add(jdGuiIssuesActionAction);
                menu.add(jdCoreIssuesActionAction);
                menu.addSeparator();
            }
            menu.add(preferencesAction).setAccelerator(KeyStroke.getKeyStroke('P', menuShortcutKeyMask|InputEvent.SHIFT_MASK));
            if (!PlatformService.getInstance().isMac()) {
                menu.addSeparator();
                menu.add(aboutAction).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0));
            }
            menu = new JMenu("Window");
            menuBar.add(menu);
            menu.add(resetWindowLayoutAction);
            mainFrame.setJMenuBar(menuBar);

            // Icon bar //
            JPanel panel = new JPanel();
            panel.setLayout(new BorderLayout());
            toolBar = new JToolBar();
            toolBar.setBackground(UiTokens.workspaceChrome());
            toolBar.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, UiTokens.workspaceSeparator()),
                    BorderFactory.createEmptyBorder(UiTokens.SPACE_XS, UiTokens.SPACE_SM, UiTokens.SPACE_XS, UiTokens.SPACE_SM)));
            toolBar.setFloatable(false);
            toolBar.setRollover(true);
            toolBar.getAccessibleContext().setAccessibleName("Main toolbar");
            toolBar.add(toolbarButton(null, openAction, WorkspaceIcon.OPEN));
            toolBar.addSeparator(new Dimension(8, 1));
            toolBar.add(toolbarButton(null, openTypeAction, WorkspaceIcon.TYPE));
            toolBar.add(toolbarButton(null, searchAction, WorkspaceIcon.SEARCH));
            toolBar.addSeparator(new Dimension(8, 1));
            IconButton exportButton = toolbarButton("Export Java Project", exportJavaProjectAction, WorkspaceIcon.EXPORT);
            exportButton.setToolTipText("Export the current WAR/JAR as a Maven project");
            toolBar.add(exportButton);
            toolBar.addSeparator(new Dimension(8, 1));
            toolBar.add(toolbarButton(null, backwardAction, WorkspaceIcon.BACK));
            toolBar.add(toolbarButton(null, forwardAction, WorkspaceIcon.FORWARD));
            panel.add(toolBar, BorderLayout.PAGE_START);

            mainTabbedPanel = new MainTabbedPanel(api);
            mainTabbedPanel.getTabbedPane().getAccessibleContext().setAccessibleName("Main tabs");
            mainTabbedPanel.getPageChangedListeners().add(new PageChangeListener() {
                protected JComponent currentPage = null;

                @Override public <U extends JComponent & UriGettable> void pageChanged(U page) {
                    if (currentPage != page) {
                        // Update current page
                        currentPage = page;
                        currentPageChangedCallback.accept((T)page);

                        invokeLater(() -> {
                            if (page == null) {
                                // Update title
                                mainFrame.setTitle("Java Decompiler");
                                // Update menu
                                saveAction.setEnabled(false);
                                copyAction.setEnabled(false);
                                selectAllAction.setEnabled(false);
                                openTypeHierarchyAction.setEnabled(false);
                                goToAction.setEnabled(false);
                                // Update find panel
                                findPanel.setVisible(false);
                            } else {
                                // Update title
                                String path = page.getUri().getPath();
                                int index = path.lastIndexOf('/');
                                String name = (index == -1) ? path : path.substring(index + 1);
                                mainFrame.setTitle((name != null) ? name + " - Java Decompiler" : "Java Decompiler");
                                // Update history
                                history.add(page.getUri());
                                // Update history actions
                                updateHistoryActions();
                                // Update menu
                                saveAction.setEnabled(page instanceof ContentSavable);
                                copyAction.setEnabled(page instanceof ContentCopyable);
                                selectAllAction.setEnabled(page instanceof ContentSelectable);
                                findAction.setEnabled(page instanceof ContentSearchable);
                                openTypeHierarchyAction.setEnabled(page instanceof FocusedTypeGettable);
                                goToAction.setEnabled(page instanceof LineNumberNavigable);
                                // Update find panel
                                if (findPanel.isVisible()) {
                                    findPanel.setVisible(page instanceof ContentSearchable);
                                }
                            }
                        });
                    }
                }
            });
            mainTabbedPanel.getTabbedPane().addChangeListener(new ChangeListener() {
                protected int lastTabCount = 0;

                @Override
                public void stateChanged(ChangeEvent e) {
                    int tabCount = mainTabbedPanel.getTabbedPane().getTabCount();
                    boolean enabled = (tabCount > 0);

                    closeAction.setEnabled(enabled);
                    openTypeAction.setEnabled(enabled);
                    searchAction.setEnabled(enabled);
                    saveAllSourcesAction.setEnabled((mainTabbedPanel.getTabbedPane().getSelectedComponent() instanceof SourcesSavable));
                    exportJavaProjectAction.setEnabled(mainTabbedPanel.getTabbedPane().getSelectedComponent() instanceof JavaProjectExportable);

                    if (tabCount < lastTabCount) {
                        panelClosedCallback.run();
                    }

                    lastTabCount = tabCount;
                }
            });
            mainTabbedPanel.preferencesChanged(configuration.getPreferences());
            panel.add(mainTabbedPanel, BorderLayout.CENTER);

            panel.add(findPanel, BorderLayout.PAGE_END);
            mainFrame.add(panel, BorderLayout.CENTER);
            statusLabel = new JLabel(" ");
            statusLabel.setBorder(org.jd.gui.util.swing.UiTokens.statusBarBorder());
            statusLabel.setBackground(UiTokens.workspaceChrome());
            statusLabel.setForeground(org.jd.gui.util.swing.UiTokens.mutedForeground());
            statusLabel.setOpaque(true);
            statusLabel.getAccessibleContext().setAccessibleName("Status");
            mainFrame.add(statusLabel, BorderLayout.SOUTH);
        });
    }

    private static IconButton toolbarButton(String text, Action action, WorkspaceIcon icon) {
        IconButton button = new IconButton(text, action);
        button.setIcon(icon);
        return button;
    }

    public void show(Point location, Dimension size, boolean maximize) {
        invokeLater(() -> {
            // Set position, resize and show
            mainFrame.setLocation(location);
            mainFrame.setSize(size);
            mainFrame.setExtendedState(maximize ? JFrame.MAXIMIZED_BOTH : 0);
            mainFrame.setVisible(true);
        });
    }

    public JFrame getMainFrame() {
        return mainFrame;
    }

    public void dispose() {
        if (mainTabbedPanel != null) {
            java.util.List<?> pages = new java.util.ArrayList<>(mainTabbedPanel.getPages());
            for (Object page : pages) {
                if (page instanceof Disposable) {
                    try {
                        ((Disposable) page).dispose();
                    } catch (Exception e) {
                        assert ExceptionUtil.printStackTrace(e);
                    }
                }
            }
            mainTabbedPanel.getTabbedPane().removeAll();
        }
    }

    public void showFindPanel() {
        invokeLater(() -> findPanel.showAndFocus());
    }

    public void setFindBackgroundColor(boolean wasFound) {
        invokeLater(() -> findPanel.setFound(wasFound));
    }

    public void setFindStatus(String message, boolean error) {
        invokeLater(() -> findPanel.setMatchStatus(message, error));
    }

    protected void hideFindPanelAndRestoreFocus() {
        invokeLater(() -> {
            findPanel.setVisible(false);
            T page = getSelectedMainPanel();
            if (page != null) {
                page.requestFocusInWindow();
            }
        });
    }

    public <T extends JComponent & UriGettable> void addMainPanel(String title, Icon icon, String tip, T component) {
        invokeLater(() -> {
            mainTabbedPanel.addPage(title, icon, tip, component);
        });
    }

    /**
     * 用真实内容面板替换加载占位页（同一 EDT 任务内完成，避免闪烁）。
     * 占位页已被用户关闭时放弃替换并释放新面板，避免后台加载重新打开标签页。
     */
    public <T extends JComponent & UriGettable> void replaceMainPanel(JComponent oldPanel, String title, Icon icon, String tip, T component) {
        invokeLater(() -> {
            if ((oldPanel != null) && (mainTabbedPanel.getTabbedPane().indexOfComponent(oldPanel) < 0)) {
                if (component instanceof Disposable) {
                    try {
                        ((Disposable)component).dispose();
                    } catch (Exception e) {
                        assert ExceptionUtil.printStackTrace(e);
                    }
                }
                return;
            }
            if (oldPanel != null) {
                mainTabbedPanel.removeComponent(oldPanel);
            }
            mainTabbedPanel.addPage(title, icon, tip, component);
        });
    }

    public void removeMainPanel(Component component) {
        invokeLater(() -> {
            if (component != null) {
                mainTabbedPanel.removeComponent(component);
            }
        });
    }

    public <T extends JComponent & UriGettable> List<T> getMainPanels() {
        return mainTabbedPanel.getPages();
    }

    public <T extends JComponent & UriGettable> T getSelectedMainPanel() {
        return (T)mainTabbedPanel.getTabbedPane().getSelectedComponent();
    }

    public void closeCurrentTab() {
        invokeLater(() -> {
            Component component = mainTabbedPanel.getTabbedPane().getSelectedComponent();
            if (component instanceof PageClosable) {
                if (!((PageClosable)component).closePage()) {
                    mainTabbedPanel.removeComponent(component);
                }
            } else {
                mainTabbedPanel.removeComponent(component);
            }
        });
    }

    public void updateRecentFilesMenu(List<File> files) {
        invokeLater(() -> {
            recentFiles.removeAll();

            for (File file : files) {
                JMenuItem menuItem = new JMenuItem(reduceRecentFilePath(file.getAbsolutePath()));
                menuItem.addActionListener(e -> openFilesCallback.accept(file));
                recentFiles.add(menuItem);
            }
        });
    }

    public String getFindText() {
        return findPanel.getText();
    }

    public boolean getFindCaseSensitive() {
        return findPanel.getCaseSensitive();
    }

    public void updateHistoryActions() {
        invokeLater(() -> {
            backwardAction.setEnabled(history.canBackward());
            forwardAction.setEnabled(history.canForward());
        });
    }

    // --- Utils --- //
    static String reduceRecentFilePath(String path) {
        int lastSeparatorPosition = path.lastIndexOf(File.separatorChar);

        if ((lastSeparatorPosition == -1) || (lastSeparatorPosition < Constants.RECENT_FILE_MAX_LENGTH)) {
            return path;
        }

        int length = Constants.RECENT_FILE_MAX_LENGTH/2 - 2;
        String left = path.substring(0, length);
        String right = path.substring(path.length() - length);

        return left + "..." + right;
    }

    // --- URIOpener --- //
    @Override
    public boolean openUri(URI uri) {
        boolean success = mainTabbedPanel.openUri(uri);

        if (success) {
            closeAction.setEnabled(true);
            openTypeAction.setEnabled(true);
        }

        return success;
    }

    // --- PreferencesChangeListener --- //
    @Override
    public void preferencesChanged(Map<String, String> preferences) {
        mainTabbedPanel.preferencesChanged(preferences);
    }

    public void setStatus(final String message, final boolean error) {
        invokeLater(() -> {
            if (statusLabel != null) {
                statusLabel.setText(((message == null) || message.isEmpty()) ? " " : message);
                statusLabel.setForeground(error
                        ? org.jd.gui.util.swing.UiTokens.errorForeground()
                        : org.jd.gui.util.swing.UiTokens.mutedForeground());
            }
        });
    }

    public void resetWindowLayout() {
        invokeLater(() -> {
            if (mainTabbedPanel != null) {
                for (Object page : mainTabbedPanel.getPages()) {
                    if (page instanceof org.jd.gui.view.component.panel.TreeTabbedPanel) {
                        ((org.jd.gui.view.component.panel.TreeTabbedPanel<?>)page).resetDividerLocation();
                    }
                }
            }
            if (findPanel != null) {
                findPanel.setVisible(false);
            }
            if (mainFrame != null) {
                mainFrame.validate();
                mainFrame.repaint();
            }
        });
    }
}
