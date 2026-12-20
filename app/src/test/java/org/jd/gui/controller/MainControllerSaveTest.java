package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.ContentSavable;
import org.junit.After;
import org.junit.Assume;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/** 单文件保存：失败不替换目标文件、成功替换后保留目标文件权限与 ACL。 */
public class MainControllerSaveTest {
    protected final List<Path> createdDirs = new ArrayList<>();

    @After
    public void cleanup() {
        for (Path dir : createdDirs) {
            try (Stream<Path> paths = Files.walk(dir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignore) {
                        // 忽略清理失败
                    }
                });
            } catch (IOException ignore) {
                // 忽略清理失败
            }
        }
    }

    @Test
    public void saveFailureKeepsExistingTargetAndRemovesTempFile() throws Exception {
        Path dir = createTempDir();
        Path target = dir.resolve("target.txt");
        Files.write(target, "original".getBytes(StandardCharsets.UTF_8));

        // 模拟预览条目读取中途失败：写出部分内容后抛出，调用方必须判定保存失败
        ContentSavable failing = new ContentSavable() {
            @Override public String getFileName() { return "target.txt"; }
            @Override public void save(API api, OutputStream os) {
                try {
                    os.write("partial".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                throw new UncheckedIOException(new IOException("simulated read failure"));
            }
        };

        try {
            MainController.saveContentToFile(new StubApi(), failing, target.toFile());
            fail("保存失败必须抛出异常，不能报告保存成功");
        } catch (UncheckedIOException expected) {
            // 预期：保存失败向上抛出
        }

        assertEquals("失败不能替换已有目标文件", "original", readString(target));
        assertEquals("失败后必须清理临时文件", Collections.singletonList("target.txt"), listNames(dir));
    }

    @Test
    public void saveSuccessReplacesTargetAndPreservesPosixPermissions() throws Exception {
        Path dir = createTempDir();
        Path target = dir.resolve("target.txt");
        Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
        Assume.assumeTrue("需要 POSIX 文件系统",
                Files.getFileStore(target).supportsFileAttributeView(PosixFileAttributeView.class));

        Set<PosixFilePermission> ownerOnly = PosixFilePermissions.fromString("rw-------");
        Files.setPosixFilePermissions(target, ownerOnly);

        saveSucceeding("new content", target);

        assertEquals("new content", readString(target));
        assertEquals("替换后必须保留目标文件权限位", ownerOnly, Files.getPosixFilePermissions(target));
        assertEquals(Collections.singletonList("target.txt"), listNames(dir));
    }

    @Test
    public void saveSuccessReplacesTargetAndPreservesAcl() throws Exception {
        Path dir = createTempDir();
        Path target = dir.resolve("target.txt");
        Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
        AclFileAttributeView view = Files.getFileAttributeView(target, AclFileAttributeView.class);
        Assume.assumeTrue("需要 ACL 文件系统", view != null);

        // 给目标文件追加一条显式 ACE，模拟用户自定义权限
        List<AclEntry> before = new ArrayList<>(view.getAcl());
        List<AclEntry> acl = new ArrayList<>(before);
        acl.add(AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(view.getOwner())
                .setPermissions(EnumSet.of(AclEntryPermission.READ_DATA, AclEntryPermission.WRITE_DATA))
                .build());
        view.setAcl(acl);
        List<AclEntry> expected = Files.getFileAttributeView(target, AclFileAttributeView.class).getAcl();
        assertNotEquals("测试前置条件：显式 ACE 必须写入成功", before, expected);

        saveSucceeding("new content", target);

        assertEquals("new content", readString(target));
        assertEquals("替换后必须保留目标文件的显式 ACL",
                expected, Files.getFileAttributeView(target, AclFileAttributeView.class).getAcl());
    }

    @Test
    public void accessControlIsCopiedBeforeContentIsWritten() throws Exception {
        Path dir = createTempDir();
        FileStore store = Files.getFileStore(dir);
        Assume.assumeFalse("POSIX 覆盖已存在文件走原位写入，无需复制访问控制",
                store.supportsFileAttributeView(PosixFileAttributeView.class)
                        && !store.supportsFileAttributeView(AclFileAttributeView.class));
        Path target = dir.resolve("target.txt");
        Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean copied = new AtomicBoolean(false);

        ContentSavable page = new ContentSavable() {
            @Override public String getFileName() { return "target.txt"; }
            @Override public void save(API api, OutputStream os) {
                assertTrue("访问控制必须在写入内容前复制完成", copied.get());
                try {
                    try (Stream<Path> paths = Files.list(dir)) {
                        Path temp = paths.filter(path -> !path.getFileName().toString().equals("target.txt"))
                                .findFirst().orElse(null);
                        assertNotNull("保存期间必须存在临时文件", temp);
                        AclFileAttributeView tempView = Files.getFileAttributeView(temp, AclFileAttributeView.class);
                        if (tempView != null) {
                            assertEquals("写入内容前临时文件的 ACL 必须已与目标一致",
                                    Files.getFileAttributeView(target, AclFileAttributeView.class).getAcl(),
                                    tempView.getAcl());
                        }
                    }
                    os.write("new content".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        MainController.AccessControlCopier copier = (source, temp) -> {
            assertEquals("复制访问控制时临时文件必须还是空的", 0L, Files.size(temp));
            MainController.copyAccessControl(source, temp);
            copied.set(true);
        };

        MainController.saveContentToFile(new StubApi(), page, target.toFile(), copier);

        assertTrue("访问控制复制必须执行", copied.get());
        assertEquals("new content", readString(target));
        assertEquals(Collections.singletonList("target.txt"), listNames(dir));
    }

    @Test
    public void accessControlCopyFailureStopsSaveBeforeWritingContent() throws Exception {
        Path dir = createTempDir();
        FileStore store = Files.getFileStore(dir);
        Assume.assumeFalse("POSIX 覆盖已存在文件走原位写入，无需复制访问控制",
                store.supportsFileAttributeView(PosixFileAttributeView.class)
                        && !store.supportsFileAttributeView(AclFileAttributeView.class));
        Path target = dir.resolve("target.txt");
        Files.write(target, "original".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean saveInvoked = new AtomicBoolean(false);

        ContentSavable page = new ContentSavable() {
            @Override public String getFileName() { return "target.txt"; }
            @Override public void save(API api, OutputStream os) {
                saveInvoked.set(true);
            }
        };
        MainController.AccessControlCopier failing = (source, temp) -> {
            throw new IOException("simulated ACL copy failure");
        };

        try {
            MainController.saveContentToFile(new StubApi(), page, target.toFile(), failing);
            fail("访问控制复制失败必须在写入内容前中止保存");
        } catch (IOException expected) {
            // 预期：中止保存
        }

        assertFalse("访问控制复制失败时不能写入内容", saveInvoked.get());
        assertEquals("访问控制复制失败时不能替换目标文件", "original", readString(target));
        assertEquals("失败后必须清理临时文件", Collections.singletonList("target.txt"), listNames(dir));
    }

    @Test
    public void savingToSymbolicLinkUpdatesTargetAndKeepsLink() throws Exception {
        Path dir = createTempDir();
        Path real = dir.resolve("real.txt");
        Files.write(real, "old".getBytes(StandardCharsets.UTF_8));
        Path link = dir.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, real.getFileName());
        } catch (UnsupportedOperationException | IOException e) {
            Assume.assumeNoException("当前环境无法创建符号链接", e);
        }

        saveSucceeding("new content", link);

        assertTrue("符号链接本身必须保留", Files.isSymbolicLink(link));
        assertEquals(real.getFileName(), Files.readSymbolicLink(link));
        assertEquals("链接指向的文件内容必须更新", "new content", readString(real));
        assertEquals(Arrays.asList("link.txt", "real.txt"), listNames(dir));
    }

    @Test
    public void savingToDanglingSymbolicLinkCreatesLinkTarget() throws Exception {
        Path dir = createTempDir();
        Path real = dir.resolve("created.txt");
        Path link = dir.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, real.getFileName());
        } catch (UnsupportedOperationException | IOException e) {
            Assume.assumeNoException("当前环境无法创建符号链接", e);
        }

        saveSucceeding("new content", link);

        assertTrue("符号链接本身必须保留", Files.isSymbolicLink(link));
        assertTrue("悬空链接指向的文件必须被创建", Files.isRegularFile(real));
        assertEquals("new content", readString(real));
        assertEquals(Arrays.asList("created.txt", "link.txt"), listNames(dir));
    }

    @Test
    public void posixSaveOverExistingTargetKeepsInodeAndPermissions() throws Exception {
        Path dir = createTempDir();
        Path target = dir.resolve("target.txt");
        Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
        Assume.assumeTrue("需要 POSIX 文件系统",
                Files.getFileStore(target).supportsFileAttributeView(PosixFileAttributeView.class));
        Set<PosixFilePermission> permissions = PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(target, permissions);
        Object inodeBefore = Files.getAttribute(target, "unix:ino");

        saveSucceeding("new content", target);

        assertEquals("new content", readString(target));
        assertEquals("原位写入必须保留同一 inode（扩展 ACL 与硬链接随之保留）",
                inodeBefore, Files.getAttribute(target, "unix:ino"));
        assertEquals(permissions, Files.getPosixFilePermissions(target));
        assertEquals(Collections.singletonList("target.txt"), listNames(dir));
    }

    @Test
    public void posixTempFileIsOwnerOnlyWhileContentIsWritten() throws Exception {
        Path dir = createTempDir();
        Path target = dir.resolve("target.txt");
        Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
        Assume.assumeTrue("需要 POSIX 文件系统",
                Files.getFileStore(target).supportsFileAttributeView(PosixFileAttributeView.class));
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r--r--"));
        AtomicReference<String> tempPermissions = new AtomicReference<>();

        ContentSavable page = new ContentSavable() {
            @Override public String getFileName() { return "target.txt"; }
            @Override public void save(API api, OutputStream os) {
                try {
                    try (Stream<Path> paths = Files.list(dir)) {
                        Path temp = paths.filter(path -> !path.getFileName().toString().equals("target.txt"))
                                .findFirst().orElse(null);
                        assertNotNull("保存期间必须存在临时文件", temp);
                        tempPermissions.set(PosixFilePermissions.toString(Files.getPosixFilePermissions(temp)));
                    }
                    os.write("new content".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };

        MainController.saveContentToFile(new StubApi(), page, target.toFile());

        assertEquals("临时文件在写入内容时必须仅属主可读写", "rw-------", tempPermissions.get());
        assertEquals("new content", readString(target));
    }

    protected void saveSucceeding(String content, Path target) throws IOException {
        ContentSavable page = new ContentSavable() {
            @Override public String getFileName() { return target.getFileName().toString(); }
            @Override public void save(API api, OutputStream os) {
                try {
                    os.write(content.getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        MainController.saveContentToFile(new StubApi(), page, target.toFile());
    }

    protected Path createTempDir() throws IOException {
        String tmpProp = System.getProperty("jdgui.test.tmpdir");
        Path root = Paths.get((tmpProp == null) ? "build/tmp/integration" : tmpProp);
        Files.createDirectories(root);
        Path dir = Files.createTempDirectory(root, "save-test-");
        createdDirs.add(dir);
        return dir;
    }

    protected static String readString(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    protected static List<String> listNames(Path dir) throws IOException {
        try (Stream<Path> paths = Files.list(dir)) {
            return paths.map(path -> path.getFileName().toString()).sorted().collect(Collectors.toList());
        }
    }
}
