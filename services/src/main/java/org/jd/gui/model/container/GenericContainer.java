/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.model.container;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.spi.ContainerFactory;
import org.jd.gui.util.exception.ExceptionUtil;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class GenericContainer implements Container {
    protected static final long TIMESTAMP = System.currentTimeMillis();
    protected static final AtomicLong TMP_FILE_COUNTER = new AtomicLong();

    protected API api;
    protected int rootNameCount;
    protected Container.Entry root;
    protected final List<FileSystem> ownedFileSystems = new ArrayList<>();
    protected final List<Path> temporaryFiles = new ArrayList<>();
    protected volatile boolean disposed = false;

    public GenericContainer(API api, Container.Entry parentEntry, Path rootPath) {
        try {
            URI uri = parentEntry.getUri();

            this.api = api;
            this.rootNameCount = rootPath.getNameCount();
            this.root = new Entry(parentEntry, rootPath, new URI(uri.getScheme(), uri.getHost(), uri.getPath() + "!/", null)) {
                public Entry newChildEntry(Path fsPath) {
                    return new Entry(parent, fsPath, null);
                }
            };

            // 顶层归档容器负责关闭自己从 FileSystem 层创建的 ZIP 文件系统
            if (!(parentEntry.getContainer() instanceof GenericContainer)) {
                FileSystem fs = rootPath.getFileSystem();
                if ((fs != null) && (fs != FileSystems.getDefault())) {
                    registerOwnedFileSystem(fs, null);
                }
            }
        } catch (URISyntaxException e) {
            assert ExceptionUtil.printStackTrace(e);
        }
    }

    public String getType() { return "generic"; }
    public Container.Entry getRoot() { return root; }

    protected GenericContainer topContainer() {
        Container current = this;
        Container.Entry parent = root.getParent();

        while (parent != null) {
            Container parentContainer = parent.getContainer();
            if ((parentContainer instanceof GenericContainer) && (parentContainer != current)) {
                current = parentContainer;
                Container.Entry parentRoot = parentContainer.getRoot();
                parent = (parentRoot == null) ? null : parentRoot.getParent();
            } else {
                break;
            }
        }

        return (GenericContainer) current;
    }

    protected synchronized void registerOwnedFileSystem(FileSystem fileSystem, Path temporaryFile) {
        // 容器已关闭（异步树加载/嵌套归档创建晚于关闭）：立即释放，避免 FileSystem/临时文件泄漏
        if (disposed) {
            if ((fileSystem != null) && fileSystem.isOpen()) {
                try {
                    fileSystem.close();
                } catch (IOException ignore) {
                    // 忽略关闭失败
                }
            }
            if (temporaryFile != null) {
                try {
                    Files.deleteIfExists(temporaryFile);
                } catch (IOException ignore) {
                    // 忽略临时文件清理失败
                }
            }
            return;
        }
        if ((fileSystem != null) && !ownedFileSystems.contains(fileSystem)) {
            ownedFileSystems.add(fileSystem);
        }
        if ((temporaryFile != null) && !temporaryFiles.contains(temporaryFile)) {
            temporaryFiles.add(temporaryFile);
        }
    }

    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;

        List<FileSystem> fileSystems;
        List<Path> files;
        synchronized (this) {
            fileSystems = new ArrayList<>(ownedFileSystems);
            files = new ArrayList<>(temporaryFiles);
            ownedFileSystems.clear();
            temporaryFiles.clear();
        }

        for (FileSystem fileSystem : fileSystems) {
            try {
                if ((fileSystem != null) && fileSystem.isOpen()) {
                    fileSystem.close();
                }
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }

        for (Path path : files) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
    }

    protected class Entry implements Container.Entry {
        protected Container.Entry parent;
        protected Path fsPath;
        protected String strPath;
        protected URI uri;
        protected volatile Boolean isDirectory;
        protected volatile Collection<Container.Entry> children;

        public Entry(Container.Entry parent, Path fsPath, URI uri) {
            this.parent = parent;
            this.fsPath = fsPath;
            this.strPath = null;
            this.uri = uri;
            this.isDirectory = null;
            this.children = null;
        }

        public Entry newChildEntry(Path fsPath) { return new Entry(this, fsPath, null); }

        public Container getContainer() { return GenericContainer.this; }
        public Container.Entry getParent() { return parent; }

        public URI getUri() {
            if (uri == null) {
                try {
                    URI rootUri = root.getUri();
                    uri = new URI(rootUri.getScheme(), rootUri.getHost(), rootUri.getPath() + getPath(), null);
                } catch (URISyntaxException e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }
            return uri;
        }

        public String getPath() {
            if (strPath == null) {
                int nameCount = fsPath.getNameCount();

                if (rootNameCount == nameCount) {
                    strPath = "";
                } else {
                    strPath = fsPath.subpath(rootNameCount, nameCount).toString().replace(fsPath.getFileSystem().getSeparator(), "/");

                    int strPathLength = strPath.length();

                    if ((strPathLength > 0) && (strPath.charAt(strPathLength-1) == '/')) {
                        // Cut last separator
                        strPath = strPath.substring(0, strPathLength-1);
                    }
                }
            }
            return strPath;
        }

        public boolean isDirectory() {
            if (isDirectory == null) {
                isDirectory = Boolean.valueOf(Files.isDirectory(fsPath));
            }
            return isDirectory;
        }

        public long length() {
            try {
                return Files.size(fsPath);
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
                return -1L;
            }
        }

        public InputStream getInputStream() {
            try {
                return Files.newInputStream(fsPath);
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
                return null;
            }
        }

        public Collection<Container.Entry> getChildren() {
            Collection<Container.Entry> result = children;

            if (result == null) {
                synchronized (this) {
                    result = children;
                    if (result == null) {
                        try {
                            if (Files.isDirectory(fsPath)) {
                                result = loadChildrenFromDirectoryEntry();
                            } else {
                                result = loadChildrenFromFileEntry();
                            }
                        } catch (Throwable e) {
                            assert ExceptionUtil.printStackTrace(e);
                            result = Collections.emptyList();
                        }
                        children = result;
                    }
                }
            }

            return result;
        }

        protected Collection<Container.Entry> loadChildrenFromDirectoryEntry() throws IOException {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(fsPath)) {
                ArrayList<Container.Entry> children = new ArrayList<>();
                int parentNameCount = fsPath.getNameCount();

                for (Path subPath : stream) {
                    if (subPath.getNameCount() > parentNameCount) {
                        children.add(newChildEntry(subPath));
                    }
                }

                children.sort(ContainerEntryComparator.COMPARATOR);
                return Collections.unmodifiableCollection(children);
            }
        }

        protected Collection<Container.Entry> loadChildrenFromFileEntry() throws IOException {
            StringBuilder suffix = new StringBuilder(".").append(TIMESTAMP).append('.').append(TMP_FILE_COUNTER.getAndIncrement()).append('.').append(fsPath.getFileName().toString());
            File tmpFile = File.createTempFile("jd-gui.tmp.", suffix.toString());
            Path tmpPath = Paths.get(tmpFile.toURI());
            FileSystem subFileSystem = null;

            try {
                tmpFile.delete();
                Files.copy(fsPath, tmpPath, StandardCopyOption.REPLACE_EXISTING);
                subFileSystem = FileSystems.newFileSystem(tmpPath, (ClassLoader) null);

                if (subFileSystem != null) {
                    GenericContainer top = topContainer();
                    top.registerOwnedFileSystem(subFileSystem, tmpPath);

                    Iterator<Path> rootDirectories = subFileSystem.getRootDirectories().iterator();

                    if (rootDirectories.hasNext()) {
                        Path rootPath = rootDirectories.next();
                        ContainerFactory containerFactory = api.getContainerFactory(rootPath);

                        if (containerFactory != null) {
                            Container container = containerFactory.make(api, this, rootPath);

                            if (container != null) {
                                return container.getRoot().getChildren();
                            }
                        }
                    }
                }

                // 未能创建嵌套容器：立即关闭并清理临时文件
                if (subFileSystem != null) {
                    try {
                        subFileSystem.close();
                    } catch (IOException e) {
                        assert ExceptionUtil.printStackTrace(e);
                    }
                }
                Files.deleteIfExists(tmpPath);
            } catch (Throwable t) {
                if (subFileSystem != null) {
                    try {
                        subFileSystem.close();
                    } catch (IOException e) {
                        assert ExceptionUtil.printStackTrace(e);
                    }
                }
                try {
                    Files.deleteIfExists(tmpPath);
                } catch (IOException e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
                if (t instanceof IOException) {
                    throw (IOException)t;
                }
                assert ExceptionUtil.printStackTrace(t);
            }

            return Collections.emptyList();
        }
    }
}
