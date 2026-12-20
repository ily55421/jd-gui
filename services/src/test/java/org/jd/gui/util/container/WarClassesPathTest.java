package org.jd.gui.util.container;

import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Type;
import org.jd.gui.model.container.WarContainer;
import org.jd.gui.service.type.ClassFileTypeFactoryProvider;
import org.jd.gui.util.decompiler.ContainerLoader;
import org.jd.gui.view.component.ClassFilePage;
import org.jd.gui.view.component.TypePageData;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * WAR 自身 class 位于 WEB-INF/classes/ 时，容器路径前缀不能进入 Java 包名或内部类名查找。
 */
public class WarClassesPathTest {

    static class TopEntry implements Container.Entry {
        final File file;
        final URI uri;
        final String path;
        static final Container PARENT = new Container() {
            @Override public String getType() { return "generic"; }
            @Override public Entry getRoot() { return null; }
        };

        TopEntry(File file) {
            this.file = file;
            this.uri = file.toURI();
            String p = uri.getPath();
            if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
            this.path = p;
        }

        @Override public Container getContainer() { return PARENT; }
        @Override public Container.Entry getParent() { return null; }
        @Override public URI getUri() { return uri; }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return file.length(); }
        @Override public InputStream getInputStream() { return null; }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    private static byte[] resourceBytes(Class<?> clazz) throws Exception {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            assertNotNull("resource not found: " + path, is);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static Path createWar() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-war-classes-");
        Path war = dir.resolve("test.war");
        byte[] matcher = resourceBytes(org.jd.gui.util.matcher.DescriptorMatcher.class);
        byte[] outer = resourceBytes(ClassFilePage.class);
        byte[] inner = resourceBytes(Class.forName("org.jd.gui.view.component.ClassFilePage$DataPrinter"));
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(war))) {
            put(zos, "WEB-INF/classes/org/jd/gui/util/matcher/DescriptorMatcher.class", matcher);
            put(zos, "WEB-INF/classes/org/jd/gui/util/matcher/Other.class", "other".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/classes/org/jd/gui/view/component/ClassFilePage.class", outer);
            put(zos, "WEB-INF/classes/org/jd/gui/view/component/ClassFilePage$DataPrinter.class", inner);
            put(zos, "WEB-INF/web.xml", "<web-app/>".getBytes(StandardCharsets.UTF_8));
        }
        return war;
    }

    private static void put(ZipOutputStream zos, String name, byte[] bytes) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
    }

    private static Container.Entry find(Container.Entry dir, String target) {
        Collection<Container.Entry> children = dir.getChildren();
        if (children == null) return null;
        for (Container.Entry e : children) {
            if (target.equals(e.getPath())) return e;
            if (e.isDirectory() && target.startsWith(e.getPath() + "/")) {
                Container.Entry found = find(e, target);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignore) {}
            });
        } catch (Exception ignore) {
        }
    }

    @Test
    public void warClassesUseInternalNameWithoutWebInfPrefix() throws Exception {
        Path war = createWar();
        Path warDir = war.getParent();
        URI fileUri = war.toUri();
        URI uri = new URI("jar:" + fileUri.getScheme(), fileUri.getHost(), fileUri.getPath() + "!/", null);
        FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap());
        try {
            Path rootPath = fs.getRootDirectories().iterator().next();
            WarContainer container = new WarContainer(null, new TopEntry(war.toFile()), rootPath);
            try {
                Container.Entry matcherEntry = find(container.getRoot(),
                        "WEB-INF/classes/org/jd/gui/util/matcher/DescriptorMatcher.class");
                assertNotNull("WAR class entry not found", matcherEntry);
                assertEquals("org/jd/gui/util/matcher/DescriptorMatcher",
                        ContainerEntryUtil.getInternalName(matcherEntry));

                Map<String, String> prefs = new HashMap<>();
                prefs.put("ClassFileDecompilerPreferences.realignLineNumbers", "false");
                prefs.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");
                TypePageData data = ClassFilePage.decompileToData(matcherEntry, prefs);
                assertFalse("decompile should succeed: " + data.text, data.text.startsWith("// INTERNAL ERROR"));
                assertTrue("expected correct package declaration, got: "
                                + data.text.substring(0, Math.min(120, data.text.length())),
                        data.text.contains("package org.jd.gui.util.matcher;"));
                assertFalse("container prefix must not become package name",
                        data.text.contains("WEB-INF.classes"));

                ContainerLoader loader = new ContainerLoader(matcherEntry);
                assertTrue("loader should resolve sibling class with WEB-INF/classes prefix",
                        loader.canLoad("org/jd/gui/util/matcher/Other"));
                assertArrayEquals("other".getBytes(StandardCharsets.UTF_8),
                        loader.load("org/jd/gui/util/matcher/Other"));

                Container.Entry pageEntry = find(container.getRoot(),
                        "WEB-INF/classes/org/jd/gui/view/component/ClassFilePage.class");
                assertNotNull("outer class entry not found", pageEntry);
                ClassFileTypeFactoryProvider typeFactory = new ClassFileTypeFactoryProvider();
                Type outerType = typeFactory.make(null, pageEntry, null);
                assertNotNull(outerType);
                assertEquals("org/jd/gui/view/component/ClassFilePage", outerType.getName());
                assertNotNull("inner type lookup should support WEB-INF/classes prefix", outerType.getInnerTypes());
                assertTrue(outerType.getInnerTypes().stream()
                        .anyMatch(t -> "org/jd/gui/view/component/ClassFilePage$DataPrinter".equals(t.getName())));
            } finally {
                container.dispose();
            }
            assertFalse("WAR zip file system should be closed after dispose", fs.isOpen());
        } finally {
            deleteRecursively(warDir);
        }
    }
}
