/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.*;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.model.configuration.Configuration;
import org.jd.gui.model.history.History;
import org.jd.gui.service.actions.ContextualActionsFactoryService;
import org.jd.gui.service.container.ContainerFactoryService;
import org.jd.gui.service.fileloader.FileLoaderService;
import org.jd.gui.service.indexer.IndexerService;
import org.jd.gui.service.mainpanel.PanelFactoryService;
import org.jd.gui.service.pastehandler.PasteHandlerService;
import org.jd.gui.service.platform.PlatformService;
import org.jd.gui.service.preferencespanel.PreferencesPanelService;
import org.jd.gui.service.sourceloader.SourceLoaderService;
import org.jd.gui.service.sourcesaver.SourceSaverService;
import org.jd.gui.service.treenode.TreeNodeFactoryService;
import org.jd.gui.service.type.TypeFactoryService;
import org.jd.gui.service.uriloader.UriLoaderService;
import org.jd.gui.spi.*;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.net.UriUtil;
import org.jd.gui.util.swing.SwingUtil;
import org.jd.gui.view.MainView;
import org.jd.gui.view.component.LoadingPage;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.filechooser.FileSystemView;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class MainController implements API {
    protected Configuration configuration;
    protected MainView mainView;

    protected GoToController goToController;
    protected OpenTypeController openTypeController;
    protected OpenTypeHierarchyController openTypeHierarchyController;
    protected PreferencesController preferencesController;
    protected SearchInConstantPoolsController searchInConstantPoolsController;
    protected SaveAllSourcesController saveAllSourcesController;
    protected ExportJavaProjectController exportJavaProjectController;
    protected SelectLocationController selectLocationController;
    protected AboutController aboutController;
    protected SourceLoaderService sourceLoaderService;

    protected History history = new History();
    protected JComponent currentPage = null;
    protected final TaskManager taskManager = TaskManager.getInstance();
    protected final TaskGroup appTaskGroup = taskManager.scope("main-window");
    protected ScheduledExecutorService executor = taskManager.searchExecutor();
    protected ArrayList<IndexesChangeListener> containerChangeListeners = new ArrayList<>();
    /** 异步打开流程的占位页记录：按完整 URI 归档，避免同名文件互相替换占位页。 */
    protected final Map<String, PendingOpen> pendingLoadingPages = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    public MainController(Configuration configuration) {
        this.configuration = configuration;

        SwingUtil.invokeLater(() -> {
            if (PlatformService.getInstance().isLinux()) {
                // Fix for GTKLookAndFeel
                SwingUtil.installGtkPopupBugWorkaround();
            }

            // Create main frame
            mainView = new MainView(
                configuration, this, history,
                e -> onOpen(),
                e -> onClose(),
                e -> onSaveSource(),
                e -> onSaveAllSources(),
                e -> onExportJavaProject(),
                e -> onExit(),
                e -> onCopy(),
                e -> onPaste(),
                e -> onSelectAll(),
                e -> onFind(),
                e -> onFindPrevious(),
                e -> onFindNext(),
                e -> onFindCriteriaChanged(),
                () -> onFindCriteriaChanged(),
                e -> onOpenType(),
                e -> onOpenTypeHierarchy(),
                e -> onGoTo(),
                e -> openURI(history.backward()),
                e -> openURI(history.forward()),
                e -> onSearch(),
                e -> onJdWebSite(),
                e -> onJdGuiIssues(),
                e -> onJdCoreIssues(),
                e -> onPreferences(),
                e -> onAbout(),
                () -> panelClosed(),
                page -> onCurrentPageChanged((JComponent)page),
                file -> openFile((File)file),
                e -> onResetWindowLayout());
        });
	}

	// --- Show GUI --- //
    @SuppressWarnings("unchecked")
	public void show(List<File> files) {
        SwingUtil.invokeLater(() -> {
            Point location = configuration.getMainWindowLocation();
            Dimension size = configuration.getMainWindowSize();
            Rectangle saved = ((location != null) && (size != null)) ? new Rectangle(location, size) : null;
            Rectangle bounds = org.jd.gui.util.swing.WindowGeometry.normalizeWindowBounds(
                saved,
                org.jd.gui.util.swing.WindowGeometry.getAvailableScreenBounds(),
                org.jd.gui.Constants.DEFAULT_WIDTH, org.jd.gui.Constants.DEFAULT_HEIGHT,
                org.jd.gui.Constants.MINIMAL_WIDTH, org.jd.gui.Constants.MINIMAL_HEIGHT);
            configuration.setMainWindowLocation(bounds.getLocation());
            configuration.setMainWindowSize(bounds.getSize());
            // Show main frame
            mainView.show(bounds.getLocation(), bounds.getSize(), configuration.isMainWindowMaximize());
            if (!files.isEmpty()) {
                openFiles(files);
            }
        });

        // Background initializations
        executor.schedule(() -> {
            // Background service initialization
            UriLoaderService.getInstance();
            FileLoaderService.getInstance();
            ContainerFactoryService.getInstance();
            IndexerService.getInstance();
            TreeNodeFactoryService.getInstance();
            TypeFactoryService.getInstance();

            SwingUtil.invokeLater(() -> {
                // Populate recent files menu
                mainView.updateRecentFilesMenu(configuration.getRecentFiles());
                // Background controller creation
                JFrame mainFrame = mainView.getMainFrame();
                saveAllSourcesController = new SaveAllSourcesController(MainController.this, mainFrame);
                exportJavaProjectController = new ExportJavaProjectController(MainController.this, mainFrame, (message, error) -> mainView.setStatus(message, error));
                containerChangeListeners.add(openTypeController = new OpenTypeController(MainController.this, executor, mainFrame));
                containerChangeListeners.add(openTypeHierarchyController = new OpenTypeHierarchyController(MainController.this, executor, mainFrame));
                goToController = new GoToController(configuration, mainFrame);
                containerChangeListeners.add(searchInConstantPoolsController = new SearchInConstantPoolsController(MainController.this, executor, mainFrame));
                preferencesController = new PreferencesController(configuration, mainFrame, PreferencesPanelService.getInstance().getProviders());
                selectLocationController = new SelectLocationController(MainController.this, mainFrame);
                aboutController = new AboutController(mainFrame);
                sourceLoaderService = new SourceLoaderService();
                // Add listeners
                mainFrame.addComponentListener(new MainFrameListener(configuration));
                // Set drop files transfer handler
                mainFrame.setTransferHandler(new FilesTransferHandler());
                // Background class loading
                new JFileChooser().addChoosableFileFilter(new FileNameExtensionFilter("", "dummy"));
                FileSystemView.getFileSystemView().isFileSystemRoot(new File("dummy"));
                new JLayer();
            });
        }, 400, TimeUnit.MILLISECONDS);

        PasteHandlerService.getInstance();
        PreferencesPanelService.getInstance();
        ContextualActionsFactoryService.getInstance();
        SourceSaverService.getInstance();
    }

	// --- Actions --- //
    protected void onOpen() {
        Map<String, FileLoader> loaders = FileLoaderService.getInstance().getMapProviders();
        StringBuilder sb = new StringBuilder();
        ArrayList<String> extensions = new ArrayList<>(loaders.keySet());

        extensions.sort(null);

        for (String extension : extensions) {
            sb.append("*.").append(extension).append(", ");
        }

        sb.setLength(sb.length()-2);

        String description = sb.toString();
        String[] array = extensions.toArray(new String[0]);
        JFileChooser chooser = new JFileChooser();

        chooser.removeChoosableFileFilter(chooser.getFileFilter());
        chooser.addChoosableFileFilter(new FileNameExtensionFilter("All files (" + description + ")", array));

        for (String extension : extensions) {
            FileLoader loader = loaders.get(extension);
            chooser.addChoosableFileFilter(new FileNameExtensionFilter(loader.getDescription(), loader.getExtensions()));
        }

        chooser.setCurrentDirectory(configuration.getRecentLoadDirectory());

        if (chooser.showOpenDialog(mainView.getMainFrame()) == JFileChooser.APPROVE_OPTION) {
            configuration.setRecentLoadDirectory(chooser.getCurrentDirectory());
            openFile(chooser.getSelectedFile());
        }
	}

    protected void onClose() {
        mainView.closeCurrentTab();
    }

    protected void onSaveSource() {
        if (currentPage instanceof ContentSavable) {
            JFileChooser chooser = new JFileChooser();
            JFrame mainFrame = mainView.getMainFrame();

            chooser.setSelectedFile(new File(configuration.getRecentSaveDirectory(), ((ContentSavable)currentPage).getFileName()));

            if (chooser.showSaveDialog(mainFrame) == JFileChooser.APPROVE_OPTION) {
                File selectedFile = chooser.getSelectedFile();

                configuration.setRecentSaveDirectory(chooser.getCurrentDirectory());

                if (selectedFile.exists()) {
                    String title = "Are you sure?";
                    String message = "The file '" + selectedFile.getAbsolutePath() + "' already isContainsIn.\n Do you want to replace the existing file?";

                    if (JOptionPane.showConfirmDialog(mainFrame, message, title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                        save(selectedFile);
                    }
                } else {
                    save(selectedFile);
                }
            }
        }
    }

    protected void save(final File selectedFile) {
        final ContentSavable page = (ContentSavable)currentPage;
        mainView.setStatus("Saving " + selectedFile.getName() + "...", false);
        // 保存任务绑定到来源容器的任务作用域：关闭容器时由 disposeScope 等待保存结束（或先取消未开始的任务），
        // 容器不会在读取过程中被释放；写入先落到同目录临时文件再原子替换，失败不会截断已有目标文件。
        TaskHandle<Void> handle = taskManager.submit(scopeGroupFor(currentPage), "save:" + System.nanoTime(), TaskType.SAVE, ctx -> {
            if (ctx.isCancellationRequested()) {
                return null;
            }
            try {
                saveContentToFile(MainController.this, page, selectedFile);
                String message = "Saved " + selectedFile.getAbsolutePath();
                SwingUtilities.invokeLater(() -> mainView.setStatus(message, false));
            } catch (Throwable e) {
                if (!ctx.isCancellationRequested()) {
                    assert ExceptionUtil.printStackTrace(e);
                    String message = "Save failed: " + e.getMessage();
                    SwingUtilities.invokeLater(() -> mainView.setStatus(message, true));
                }
            }
            return null;
        });
        if (handle.isRejected()) {
            mainView.setStatus("Save queue busy; please retry.", true);
        }
    }

    /**
     * 把页面内容写入安全临时文件后替换目标文件（保存入口，使用默认的访问控制复制实现）。
     */
    protected static void saveContentToFile(API api, ContentSavable page, File selectedFile) throws IOException {
        saveContentToFile(api, page, selectedFile, MainController::copyAccessControl);
    }

    /**
     * 保存页面内容，保证内容生成失败不会破坏已有目标文件，且不会改变目标的访问范围：
     * <ol>
     *   <li>先解析符号链接：旧实现的 FileOutputStream 会跟随链接写入最终文件，保存必须落在链接指向的目标上，链接本身保持不变；</li>
     *   <li>同目录临时文件创建时即限定为仅属主可读写（POSIX）；覆盖已有文件时在写入内容前先复制并校验目标的访问控制，
     *       复制或校验失败（{@link AccessControlCopier} 抛出异常）会在写入内容前中止保存；</li>
     *   <li>支持 ACL 的文件系统（Windows NTFS 等）与新建文件用原子改名替换；
     *       POSIX 文件系统缺少扩展 ACL 的 Java 接口，覆盖已有文件时改为把内容原位写入同一 inode，
     *       从而完整保留目标的扩展 ACL、属主/属组/权限位与硬链接（写入失败时用备份恢复原内容）。</li>
     * </ol>
     */
    protected static void saveContentToFile(API api, ContentSavable page, File selectedFile, AccessControlCopier copier) throws IOException {
        Path target = resolveSaveTarget(selectedFile.toPath());
        if (Files.isDirectory(target)) {
            throw new IOException("Cannot save to directory: " + target);
        }
        Path parent = target.getParent();
        if (parent == null) {
            throw new IOException("Cannot save to " + target);
        }
        boolean targetExists = Files.exists(target);
        FileStore store = Files.getFileStore(parent);
        boolean posixSupported = store.supportsFileAttributeView(PosixFileAttributeView.class);
        boolean aclSupported = store.supportsFileAttributeView(AclFileAttributeView.class);
        // POSIX 扩展 ACL 无法通过 Java API 读取/复制：覆盖已有文件时改写同一 inode，避免替换 inode 丢失 ACL
        boolean replaceInPlace = targetExists && posixSupported && !aclSupported;

        Path temp = null;
        Path backup = null;
        try {
            // 覆盖已有文件时临时文件从创建起仅属主可读写，内容不会以目录继承权限暴露；新建文件沿用默认权限
            temp = createSiblingFile(target, "saving", targetExists && posixSupported);
            if (targetExists && !replaceInPlace) {
                // 写入内容前先复制并校验目标访问控制：失败会抛出异常中止保存，此时临时文件为空、目标未被改动
                copier.copy(target, temp);
            }
            try (OutputStream os = Files.newOutputStream(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                page.save(api, os);
            }
            if (replaceInPlace) {
                // 备份原内容后原位写入同一 inode：保留扩展 ACL、属主/属组/权限位与硬链接
                backup = createSiblingFile(target, "backup", true);
                Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
                try {
                    copyInPlace(temp, target);
                } catch (IOException e) {
                    // 原位写入中途失败：尽力用备份恢复原内容后再抛出原始异常
                    try {
                        copyInPlace(backup, target);
                    } catch (IOException restoreError) {
                        e.addSuppressed(restoreError);
                    }
                    throw e;
                }
            } else {
                // 原子替换生成新的文件实体（访问控制已在写入内容前复制并校验）
                replaceFile(temp, target);
                temp = null;
            }
        } finally {
            deleteQuietly(temp);
            deleteQuietly(backup);
        }
    }

    /** 符号链接解析的最大层数（与常见系统的 SYMLOOP_MAX 一致），用于检测循环链接。 */
    protected static final int MAX_SYMLINK_DEPTH = 40;

    /**
     * 解析保存路径上的符号链接链：旧实现的 FileOutputStream 会跟随链接写入最终文件，
     * 保存必须作用于链接指向的目标，链接本身保持不变（悬空链接在其指向处创建新文件）。
     */
    protected static Path resolveSaveTarget(Path path) throws IOException {
        Path current = path.toAbsolutePath().normalize();
        for (int depth = 0; (depth < MAX_SYMLINK_DEPTH) && Files.isSymbolicLink(current); depth++) {
            Path link = Files.readSymbolicLink(current);
            Path parent = current.getParent();
            current = ((parent == null) ? link : parent.resolve(link)).normalize();
        }
        if (Files.isSymbolicLink(current)) {
            throw new IOException("Too many levels of symbolic links: " + path);
        }
        return current;
    }

    /**
     * 在目标同目录创建隐藏临时文件；ownerOnly 为 true 时在创建时即限定仅属主可读写（POSIX），
     * 避免内容写入期间被其他用户读取。
     */
    protected static Path createSiblingFile(Path target, String suffix, boolean ownerOnly) throws IOException {
        Path dir = target.getParent();
        String name = target.getFileName().toString();
        for (int attempt = 0; attempt < 64; attempt++) {
            Path file = dir.resolve("." + name + "." + Long.toHexString(System.nanoTime()) + "-" + attempt + "." + suffix);
            try {
                if (ownerOnly) {
                    return Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                }
                return Files.createFile(file);
            } catch (FileAlreadyExistsException e) {
                // 随机名冲突，换名重试
            }
        }
        throw new IOException("Cannot create temporary file for " + target);
    }

    protected static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignore) {
            // 忽略临时文件清理失败
        }
    }

    /**
     * 把已有目标文件的访问控制完整复制到临时文件并读回校验：
     * POSIX 复制权限位、属组、属主；支持 ACL 的文件系统（Windows NTFS 等）复制 DACL 与属主。
     * 任何一步复制或校验失败都抛出 IOException，由调用方在写入内容前中止保存，不再静默继续替换。
     */
    protected static void copyAccessControl(Path target, Path temp) throws IOException {
        PosixFileAttributeView sourcePosix = Files.getFileAttributeView(target, PosixFileAttributeView.class);
        PosixFileAttributeView tempPosix = Files.getFileAttributeView(temp, PosixFileAttributeView.class);
        if ((sourcePosix != null) && (tempPosix != null)) {
            PosixFileAttributes source = sourcePosix.readAttributes();
            tempPosix.setPermissions(source.permissions());
            tempPosix.setGroup(source.group());
            if (!source.owner().equals(tempPosix.getOwner())) {
                tempPosix.setOwner(source.owner());
            }
            PosixFileAttributes copied = tempPosix.readAttributes();
            if (!copied.permissions().equals(source.permissions())
                    || !copied.group().equals(source.group())
                    || !copied.owner().equals(source.owner())) {
                throw new IOException("Cannot preserve POSIX permissions of " + target);
            }
        }
        AclFileAttributeView sourceAcl = Files.getFileAttributeView(target, AclFileAttributeView.class);
        AclFileAttributeView tempAcl = Files.getFileAttributeView(temp, AclFileAttributeView.class);
        if ((sourceAcl != null) && (tempAcl != null)) {
            List<AclEntry> acl = sourceAcl.getAcl();
            tempAcl.setAcl(acl);
            UserPrincipal owner = sourceAcl.getOwner();
            if (!owner.equals(tempAcl.getOwner())) {
                tempAcl.setOwner(owner);
            }
            if (!tempAcl.getAcl().equals(acl) || !tempAcl.getOwner().equals(owner)) {
                throw new IOException("Cannot preserve ACL of " + target);
            }
        }
    }

    /**
     * 把 source 的内容原位写入 target：保留 target 的 inode 及其扩展 ACL、属主/属组/权限位与硬链接。
     * 仅在 POSIX 文件系统覆盖已有文件时使用（Java 无扩展 ACL 复制接口）。
     */
    protected static void copyInPlace(Path source, Path target) throws IOException {
        try (FileChannel in = FileChannel.open(source, StandardOpenOption.READ);
             FileChannel out = FileChannel.open(target, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
            while (in.read(buffer) != -1) {
                buffer.flip();
                while (buffer.hasRemaining()) {
                    out.write(buffer);
                }
                buffer.clear();
            }
            out.force(true);
        }
    }

    /** 用同目录临时文件原子替换目标文件；文件系统不支持原子移动时退化为普通替换。 */
    protected static void replaceFile(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 写入内容前复制目标文件访问控制的策略；失败必须抛出异常以中止保存。 */
    @FunctionalInterface
    protected interface AccessControlCopier {
        void copy(Path target, Path temp) throws IOException;
    }

    protected void onSaveAllSources() {
        if (! saveAllSourcesController.isActivated()) {
            JComponent currentPanel = mainView.getSelectedMainPanel();

            if (currentPanel instanceof SourcesSavable) {
                SourcesSavable sourcesSavable = (SourcesSavable)currentPanel;
                JFileChooser chooser = new JFileChooser();
                JFrame mainFrame = mainView.getMainFrame();

                chooser.setSelectedFile(new File(configuration.getRecentSaveDirectory(), sourcesSavable.getSourceFileName()));

                if (chooser.showSaveDialog(mainFrame) == JFileChooser.APPROVE_OPTION) {
                    File selectedFile = chooser.getSelectedFile();

                    configuration.setRecentSaveDirectory(chooser.getCurrentDirectory());

                    if (selectedFile.exists()) {
                        String title = "Are you sure?";
                        String message = "The file '" + selectedFile.getAbsolutePath() + "' already isContainsIn.\n Do you want to replace the existing file?";

                        if (JOptionPane.showConfirmDialog(mainFrame, message, title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                            saveAllSourcesController.show(scopeGroupFor(currentPanel), sourcesSavable, selectedFile);
                        }
                    } else {
                        saveAllSourcesController.show(scopeGroupFor(currentPanel), sourcesSavable, selectedFile);
                    }
                }
            }
        }
    }

    protected void onExportJavaProject() {
        if ((exportJavaProjectController != null) && !exportJavaProjectController.isActivated()) {
            JComponent currentPanel = mainView.getSelectedMainPanel();

            if (currentPanel instanceof JavaProjectExportable) {
                Container container = ((JavaProjectExportable)currentPanel).getContainer();
                JFrame mainFrame = mainView.getMainFrame();

                String containerType = (container == null) ? null : container.getType();
                if (!"war".equals(containerType) && !"jar".equals(containerType)) {
                    JOptionPane.showMessageDialog(mainFrame, "Export Java Project only supports WAR and JAR containers.", "Export Java Project", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }

                JFileChooser chooser = new JFileChooser();

                chooser.setDialogTitle("Export Java Project: select destination directory");
                chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                chooser.setAcceptAllFileFilterUsed(false);
                chooser.setCurrentDirectory(configuration.getRecentSaveDirectory());

                if (chooser.showSaveDialog(mainFrame) == JFileChooser.APPROVE_OPTION) {
                    File selectedFile = chooser.getSelectedFile();

                    if (selectedFile.exists() && !selectedFile.isDirectory()) {
                        JOptionPane.showMessageDialog(mainFrame, "The selected path is not a directory:\n" + selectedFile.getAbsolutePath(), "Export Java Project", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    if (selectedFile.isDirectory()) {
                        String[] children = selectedFile.list();

                        if ((children != null) && (children.length > 0)) {
                            String message = "The directory '" + selectedFile.getAbsolutePath() + "' is not empty.\nFiles with the same names will be overwritten.\nDo you want to continue?";

                            if (JOptionPane.showConfirmDialog(mainFrame, message, "Are you sure?", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                                return;
                            }
                        }
                    }

                    configuration.setRecentSaveDirectory(chooser.getCurrentDirectory());
                    exportJavaProjectController.show(scopeGroupFor(currentPanel), container, selectedFile);
                }
            }
        }
    }

    protected void onCopy() {
        if (currentPage instanceof ContentCopyable) {
            ((ContentCopyable)currentPage).copy();
        }
    }

    protected void onPaste() {
        try {
            Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);

            if ((transferable != null) && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                Object obj = transferable.getTransferData(DataFlavor.stringFlavor);
                PasteHandler pasteHandler = PasteHandlerService.getInstance().get(obj);

                if (pasteHandler != null) {
                    pasteHandler.paste(this, obj);
                }
            }
        } catch (Exception e) {
            assert ExceptionUtil.printStackTrace(e);
        }
    }

    protected void onSelectAll() {
        if (currentPage instanceof ContentSelectable) {
            ((ContentSelectable)currentPage).selectAll();
        }
    }

    protected void onFind() {
        if (currentPage instanceof ContentSearchable) {
            mainView.showFindPanel();
        }
    }

    protected void onFindCriteriaChanged() {
        if (currentPage instanceof ContentSearchable) {
            String text = mainView.getFindText();
            boolean caseSensitive = mainView.getFindCaseSensitive();
            boolean found = ((ContentSearchable)currentPage).highlightText(text, caseSensitive);
            mainView.setFindBackgroundColor(found);
            if ((text == null) || (text.length() <= 1)) {
                mainView.setFindStatus("", false);
            } else {
                mainView.setFindStatus(found ? "Match highlighted" : "No results", !found);
            }
        }
    }

    protected void onFindNext() {
        if (currentPage instanceof ContentSearchable) {
            ((ContentSearchable)currentPage).findNext(mainView.getFindText(), mainView.getFindCaseSensitive());
        }
    }

    protected void onOpenType() {
        openTypeController.show(getCollectionOfFutureIndexes(), uri -> openURI(uri));
    }

    protected void onOpenTypeHierarchy() {
        if (currentPage instanceof FocusedTypeGettable) {
            FocusedTypeGettable ftg = (FocusedTypeGettable)currentPage;
            openTypeHierarchyController.show(getCollectionOfFutureIndexes(), ftg.getEntry(), ftg.getFocusedTypeName(), uri -> openURI(uri));
        }
    }

    protected void onGoTo() {
        if (currentPage instanceof LineNumberNavigable) {
            LineNumberNavigable lnn = (LineNumberNavigable)currentPage;
            goToController.show(lnn, lineNumber -> lnn.goToLineNumber(lineNumber));
        }
    }

    protected void onSearch() {
        searchInConstantPoolsController.show(getCollectionOfFutureIndexes(), uri -> openURI(uri));
    }

    protected void onFindPrevious() {
        if (currentPage instanceof ContentSearchable) {
            ContentSearchable cs = (ContentSearchable)currentPage;
            cs.findPrevious(mainView.getFindText(), mainView.getFindCaseSensitive());
        }
    }

    protected void onJdWebSite() {
        if (Desktop.isDesktopSupported()) {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                try {
                    desktop.browse(URI.create("http://java-decompiler.github.io"));
                } catch (IOException e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
        }
    }

    protected void onJdGuiIssues() {
        if (Desktop.isDesktopSupported()) {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                try {
                    desktop.browse(URI.create("https://github.com/java-decompiler/jd-gui/issues"));
                } catch (IOException e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
        }
    }

    protected void onJdCoreIssues() {
        if (Desktop.isDesktopSupported()) {
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                try {
                    desktop.browse(URI.create("https://github.com/java-decompiler/jd-core/issues"));
                } catch (IOException e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    protected void onPreferences() {
        preferencesController.show(() -> {
            checkPreferencesChange(currentPage);
            mainView.preferencesChanged(getPreferences());
        });
    }

    protected void onResetWindowLayout() {
        Rectangle bounds = org.jd.gui.util.swing.WindowGeometry.createDefaultWindowBounds(
                org.jd.gui.Constants.DEFAULT_WIDTH, org.jd.gui.Constants.DEFAULT_HEIGHT);
        JFrame mainFrame = mainView.getMainFrame();
        if (mainFrame != null) {
            mainFrame.setExtendedState(JFrame.NORMAL);
            mainFrame.setBounds(bounds);
        }
        configuration.setMainWindowLocation(bounds.getLocation());
        configuration.setMainWindowSize(bounds.getSize());
        configuration.setMainWindowMaximize(false);
        Map<String, String> preferences = configuration.getPreferences();
        if (preferences != null) {
            preferences.put("MainWindow.treeDividerLocation", String.valueOf(org.jd.gui.Constants.DEFAULT_TREE_DIVIDER_WIDTH));
        }
        mainView.resetWindowLayout();
        mainView.setStatus("Window layout reset", false);
    }

    protected void onAbout() {
        aboutController.show();
    }

    protected void onCurrentPageChanged(JComponent page) {
        currentPage = page;
        checkPreferencesChange(page);
        checkIndexesChange(page);
    }

    protected void checkPreferencesChange(JComponent page) {
        if (page instanceof PreferencesChangeListener) {
            Map<String, String> preferences = configuration.getPreferences();
            Integer currentHashcode = Integer.valueOf(preferences.hashCode());
            Integer lastHashcode = (Integer)page.getClientProperty("preferences-hashCode");

            if (!currentHashcode.equals(lastHashcode)) {
                ((PreferencesChangeListener)page).preferencesChanged(preferences);
                page.putClientProperty("preferences-hashCode", currentHashcode);
            }
        }
    }

    protected void checkIndexesChange(JComponent page) {
        if (page instanceof IndexesChangeListener) {
            Collection<Future<Indexes>> collectionOfFutureIndexes = getCollectionOfFutureIndexes();
            Long currentVersion = Long.valueOf(Indexes.collectionVersion(collectionOfFutureIndexes));
            Long lastVersion = (Long)page.getClientProperty("collectionOfFutureIndexes-version");

            if (!currentVersion.equals(lastVersion)) {
                ((IndexesChangeListener)page).indexesChanged(collectionOfFutureIndexes);
                page.putClientProperty("collectionOfFutureIndexes-version", currentVersion);
            }
        }
    }

    // --- Operations --- //
    public void openFile(File file) {
        openFiles(Collections.singletonList(file));
    }

    @SuppressWarnings("unchecked")
    public void openFiles(List<File> files) {
        ArrayList<String> errors = new ArrayList<>();

        for (File file : files) {
            // Check input file
            if (file.exists()) {
                FileLoader loader = getFileLoader(file);
                if ((loader != null) && !loader.accept(this, file)) {
                    errors.add("Invalid input fileloader: '" + file.getAbsolutePath() + "'");
                }
            } else {
                errors.add("File not found: '" + file.getAbsolutePath() + "'");
            }
        }

        if (errors.isEmpty()) {
            for (File file : files) {
                if (openURI(file.toURI())) {
                    configuration.addRecentFile(file);
                    mainView.updateRecentFilesMenu(configuration.getRecentFiles());
                }
            }
        } else {
            StringBuilder messages = new StringBuilder();
            int index = 0;

            for (String error : errors) {
                if (index > 0) {
                    messages.append('\n');
                }
                if (index >= 20) {
                    messages.append("...");
                    break;
                }
                messages.append(error);
                index++;
            }

            JOptionPane.showMessageDialog(mainView.getMainFrame(), messages.toString(), "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // --- Drop files transfer handler --- //
    protected class FilesTransferHandler extends TransferHandler {
        @Override
        public boolean canImport(TransferHandler.TransferSupport info) {
            return info.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean importData(TransferHandler.TransferSupport info) {
            if (info.isDrop() && info.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                try {
                    openFiles((List<File>)info.getTransferable().getTransferData(DataFlavor.javaFileListFlavor));
                    return true;
                } catch (Exception e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
            return false;
        }
    }

    // --- ComponentListener --- //
    protected class MainFrameListener extends ComponentAdapter {
        protected Configuration configuration;

        public MainFrameListener(Configuration configuration) {
            this.configuration = configuration;
        }

        @Override
        public void componentMoved(ComponentEvent e) {
            JFrame mainFrame = mainView.getMainFrame();

            if ((mainFrame.getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH) {
                configuration.setMainWindowMaximize(true);
            } else {
                configuration.setMainWindowLocation(mainFrame.getLocation());
                configuration.setMainWindowMaximize(false);
            }
        }

        @Override
        public void componentResized(ComponentEvent e) {
            JFrame mainFrame = mainView.getMainFrame();

            if ((mainFrame.getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH) {
                configuration.setMainWindowMaximize(true);
            } else {
                configuration.setMainWindowSize(mainFrame.getSize());
                configuration.setMainWindowMaximize(false);
            }
        }
    }

    protected void panelClosed() {
        SwingUtil.invokeLater(() -> {
            // Fire 'indexesChanged' event
            Collection<Future<Indexes>> collectionOfFutureIndexes = getCollectionOfFutureIndexes();
            for (IndexesChangeListener listener : containerChangeListeners) {
                listener.indexesChanged(collectionOfFutureIndexes);
            }
            if (currentPage instanceof IndexesChangeListener) {
                ((IndexesChangeListener)currentPage).indexesChanged(collectionOfFutureIndexes);
            }
        });
    }

    protected volatile boolean disposed = false;

    protected void onExit() {
        dispose();
        System.exit(0);
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;

        if (mainView != null) {
            mainView.dispose();
        }
        if (openTypeController != null) {
            openTypeController.dispose();
        }
        if (openTypeHierarchyController != null) {
            openTypeHierarchyController.dispose();
        }
        if (searchInConstantPoolsController != null) {
            searchInConstantPoolsController.dispose();
        }
        appTaskGroup.cancelAll();
    }

    // --- API --- //
    @Override
    @SuppressWarnings("unchecked")
    public boolean openURI(URI uri) {
        if (uri != null) {
            boolean success = mainView.openUri(uri);

            if (success == false) {
                UriLoader uriLoader = getUriLoader(uri);
                if (uriLoader != null) {
                    if (isTopLevelLocalFile(uri)) {
                        File file = new File(uri.getPath());
                        FileLoader fileLoader = getFileLoader(file);
                        if (fileLoader != null) {
                            success = openFileAsync(file, fileLoader, uri);
                        } else {
                            success = uriLoader.load(this, uri);
                        }
                    } else {
                        success = uriLoader.load(this, uri);
                    }
                }
            }

            if (success) {
                addURI(uri);
            }

            return success;
        }

        return false;
    }

    protected static boolean isTopLevelLocalFile(URI uri) {
        if ((uri == null) || !"file".equalsIgnoreCase(uri.getScheme()) || (uri.getPath() == null)) {
            return false;
        }
        String path = uri.getPath();
        return !path.contains("!") && new File(path).isFile();
    }

    /**
     * 文件加载后台化：EDT 先挂载轻量 LoadingPage，后台线程执行容器创建/根 children 读取，
     * EDT 只负责创建/挂载真实 Swing 面板；失败时原地切换为可重试错误状态。
     * <p>占位页按完整 URI 归档；关闭占位页会取消对应的后台任务，迟到的加载结果不会再打开标签页。</p>
     */
    protected boolean openFileAsync(final File file, final FileLoader fileLoader, final URI uri) {
        final String title = file.getName();
        final PendingOpen[] holder = new PendingOpen[1];
        final LoadingPage page = new LoadingPage(uri, title,
                () -> {
                    // 重试：取消（已结束的）原任务并移除占位页后重新打开
                    closePendingOpen(holder[0]);
                    openFileAsync(file, fileLoader, uri);
                },
                () -> closePendingOpen(holder[0])) {
            @Override
            public void dispose() {
                if (disposed) {
                    return;
                }
                super.dispose();
                PendingOpen pending = holder[0];
                if ((pending != null) && !pending.consumed.get()) {
                    // 通过标签页关闭按钮移除占位页时同样取消后台打开任务
                    closePendingOpen(pending);
                }
            }
        };
        final PendingOpen pending = new PendingOpen(pendingKey(uri), page);
        holder[0] = pending;
        pendingLoadingPages.put(pending.key, pending);
        mainView.addMainPanel(title, null, "Location: " + file.getPath(), page);
        mainView.setStatus("Opening " + title + "...", false);

        TaskHandle<Void> handle = taskManager.submit(appTaskGroup, "open:" + System.nanoTime(), TaskType.FILE_OPEN, ctx -> {
            if (pending.cancelled.get() || ctx.isCancellationRequested()) {
                return null;
            }
            boolean ok = false;
            String errorMessage = null;
            try {
                ok = fileLoader.load(MainController.this, file);
                if (!ok) {
                    errorMessage = "Unsupported or unreadable file: " + file.getPath();
                }
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
                errorMessage = (t.getMessage() == null) ? t.toString() : t.getMessage();
            }
            final boolean success = ok;
            final String message = errorMessage;
            if (!pending.cancelled.get() && !ctx.isCancellationRequested()) {
                SwingUtilities.invokeLater(() -> {
                    if (success) {
                        mainView.setStatus("Opened " + file.getAbsolutePath(), false);
                    } else if (!pending.cancelled.get()) {
                        page.showError(message);
                        mainView.setStatus("Failed to open " + title + ": " + message, true);
                    }
                });
            }
            return null;
        });
        pending.handle = handle;
        // 任务结束（成功/失败/取消/被拒绝）后移除记录，避免遗留占用
        handle.whenComplete(() -> pendingLoadingPages.remove(pending.key, pending));
        if (handle.isRejected()) {
            page.showError("Task queue busy; please retry.");
            mainView.setStatus("Failed to open " + title + ": task queue busy", true);
        }
        return true;
    }

    protected static String pendingKey(URI uri) {
        return (uri == null) ? null : uri.toString();
    }

    /** 释放已创建但不会被挂载的面板（占位页已被关闭的迟到加载结果）。 */
    protected static void disposePanel(JComponent component) {
        if (component instanceof Disposable) {
            try {
                ((Disposable)component).dispose();
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
    }

    /**
     * 标记占位页已关闭并取消对应的后台打开任务：记录保留到任务结束，
     * 期间的迟到加载结果由 {@link #addPanel} 丢弃。
     */
    protected void closePendingOpen(PendingOpen pending) {
        if (pending == null) {
            return;
        }
        pending.cancelled.set(true);
        TaskHandle<Void> handle = pending.handle;
        if (handle != null) {
            handle.cancel(false);
        }
        if (pending.closed.compareAndSet(false, true)) {
            mainView.removeMainPanel(pending.page);
        }
    }

    /**
     * 来源面板所属的任务作用域：容器面板/子页面与索引、树加载共享 {@link TaskManager#containerScopeKey(URI)} 作用域，
     * 关闭容器时由 disposeScope 统一取消并等待作用域内任务（含单文件保存、导出、批量保存）结束。
     * 不属于任何容器（或作用域已关闭）时退回应用级任务组。
     */
    protected TaskGroup scopeGroupFor(JComponent panel) {
        if (panel instanceof UriGettable) {
            URI uri = ((UriGettable) panel).getUri();
            if (uri != null) {
                TaskGroup group = taskManager.findScope(TaskManager.containerScopeKey(uri));
                if (group != null) {
                    return group;
                }
            }
        }
        return appTaskGroup;
    }

    /** 一次异步文件打开的占位页与任务句柄。 */
    protected static final class PendingOpen {
        protected final String key;
        protected final LoadingPage page;
        protected final AtomicBoolean cancelled = new AtomicBoolean(false);
        protected final AtomicBoolean consumed = new AtomicBoolean(false);
        protected final AtomicBoolean closed = new AtomicBoolean(false);
        protected volatile TaskHandle<Void> handle;

        protected PendingOpen(String key, LoadingPage page) {
            this.key = key;
            this.page = page;
        }
    }

    @Override
    public boolean openURI(int x, int y, Collection<Container.Entry> entries, String query, String fragment) {
        if (entries != null) {
            if (entries.size() == 1) {
                // Open the single entry uri
                Container.Entry entry = entries.iterator().next();
                return openURI(UriUtil.createURI(this, getCollectionOfFutureIndexes(), entry, query, fragment));
            } else {
                // Multiple entries -> Open a "Select location" popup
                Collection<Future<Indexes>> collectionOfFutureIndexes = getCollectionOfFutureIndexes();
                selectLocationController.show(
                    new Point(x+(16+2), y+2),
                    entries,
                    entry -> openURI(UriUtil.createURI(this, collectionOfFutureIndexes, entry, query, fragment)), // entry selected closure
                    () -> {});                                                                                    // popup close closure
                return true;
            }
        }

        return false;
    }

    @Override
    public void addURI(URI uri) {
        history.add(uri);
        SwingUtil.invokeLater(() -> {
            mainView.updateHistoryActions();
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends JComponent & UriGettable> void addPanel(String title, Icon icon, String tip, T component) {
        String key = pendingKey(component.getUri());
        PendingOpen pending = (key == null) ? null : pendingLoadingPages.get(key);
        if (pending != null) {
            if (pending.cancelled.get()) {
                // 占位页已被关闭：丢弃迟到的加载结果并释放已创建的容器
                disposePanel(component);
                return;
            }
            pending.consumed.set(true);
            mainView.replaceMainPanel(pending.page, title, icon, tip, component);
        } else {
            mainView.addMainPanel(title, icon, tip, component);
        }
        if (Boolean.TRUE.equals(component.getClientProperty("disposed"))) {
            // 面板在等待 EDT 期间已被关闭/释放：不再提交索引任务
            return;
        }
        if (component instanceof ContentIndexable) {
            String scopeId;
            if ((component instanceof UriGettable) && (((UriGettable) component).getUri() != null)) {
                scopeId = TaskManager.containerScopeKey(((UriGettable) component).getUri());
            } else {
                scopeId = "panel:" + System.identityHashCode(component);
            }
            TaskGroup group = taskManager.scope(scopeId);
            TaskHandle<Indexes> handle = taskManager.submit(group, "index:" + scopeId, TaskType.INDEX, ctx -> {
                if (ctx.isCancellationRequested()) {
                    return null;
                }
                Indexes indexes = ((ContentIndexable)component).index(this);
                if (ctx.isCancellationRequested()) {
                    return indexes;
                }

                SwingUtil.invokeLater(() -> {
                    if (Boolean.TRUE.equals(component.getClientProperty("disposed"))) {
                        return;
                    }
                    // Fire 'indexesChanged' event
                    Collection<Future<Indexes>> collectionOfFutureIndexes = getCollectionOfFutureIndexes();
                    for (IndexesChangeListener listener : containerChangeListeners) {
                        listener.indexesChanged(collectionOfFutureIndexes);
                    }
                    if (currentPage instanceof IndexesChangeListener) {
                        ((IndexesChangeListener) currentPage).indexesChanged(collectionOfFutureIndexes);
                    }
                });

                return indexes;
            });

            component.putClientProperty("indexes", handle);
            if (handle.isRejected()) {
                mainView.setStatus("Indexing queue busy; reopen the container to retry.", true);
            }
        }
    }

    @Override public Collection<Action> getContextualActions(Container.Entry entry, String fragment) { return ContextualActionsFactoryService.getInstance().get(this, entry, fragment); }

    @Override public FileLoader getFileLoader(File file) { return FileLoaderService.getInstance().get(this, file); }

    @Override public UriLoader getUriLoader(URI uri) { return UriLoaderService.getInstance().get(this, uri); }

    @Override public PanelFactory getMainPanelFactory(Container container) { return PanelFactoryService.getInstance().get(container); }

    @Override public ContainerFactory getContainerFactory(Path rootPath) { return ContainerFactoryService.getInstance().get(this, rootPath); }

    @Override public TreeNodeFactory getTreeNodeFactory(Container.Entry entry) { return TreeNodeFactoryService.getInstance().get(entry); }

    @Override public TypeFactory getTypeFactory(Container.Entry entry) { return TypeFactoryService.getInstance().get(entry); }

    @Override public Indexer getIndexer(Container.Entry entry) { return IndexerService.getInstance().get(entry); }

    @Override public SourceSaver getSourceSaver(Container.Entry entry) { return SourceSaverService.getInstance().get(entry); }

    @Override public Map<String, String> getPreferences() { return configuration.getPreferences(); }

    @Override
    @SuppressWarnings("unchecked")
    public Collection<Future<Indexes>> getCollectionOfFutureIndexes() {
        List<JComponent> mainPanels = mainView.getMainPanels();
        ArrayList<Future<Indexes>> list = new ArrayList<Future<Indexes>>(mainPanels.size()) {
            @Override
            public int hashCode() {
                int hashCode = 1;

                try {
                    for (Future<Indexes> futureIndexes : this) {
                        hashCode *= 31;

                        if (futureIndexes.isDone() && !futureIndexes.isCancelled()) {
                            Indexes indexes = futureIndexes.get();
                            if (indexes != null) {
                                hashCode += indexes.hashCode();
                            }
                        }
                    }
                } catch (Exception e) {
                    assert ExceptionUtil.printStackTrace(e);
                }

                return hashCode;
            }
        };

        for (JComponent panel : mainPanels) {
            Future<Indexes> futureIndexes = (Future<Indexes>)panel.getClientProperty("indexes");
            if (futureIndexes != null) {
                list.add(futureIndexes);
            }
        }

        return list;
    }

    @Override
    public String getSource(Container.Entry entry) {
        return sourceLoaderService.getSource(this, entry);
    }

    @Override
    public void loadSource(Container.Entry entry, LoadSourceListener listener) {
        if ((entry != null) && (sourceLoaderService != null)) {
            taskManager.submit(appTaskGroup, "source:" + entry.getUri(), TaskType.NETWORK, ctx -> {
                if (ctx.isCancellationRequested()) {
                    return null;
                }
                String source = sourceLoaderService.loadSource(this, entry);
                if ((source != null) && !source.isEmpty() && !ctx.isCancellationRequested()) {
                    listener.sourceLoaded(source);
                }
                return null;
            });
        }
    }

    @Override
    public File loadSourceFile(Container.Entry entry) {
        return sourceLoaderService.getSourceFile(this, entry);
    }
}
