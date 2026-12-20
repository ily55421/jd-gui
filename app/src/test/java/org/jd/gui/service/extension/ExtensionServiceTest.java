package org.jd.gui.service.extension;

import org.junit.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * 验证 ext/*.jar 扩展目录中的 ServiceLoader 服务能够被真实加载（回归 ExtensionService 类加载器被覆盖的缺陷）。
 */
public class ExtensionServiceTest {

    public interface TestService {
        String describe();
    }

    @Test
    public void loadsServiceProviderFromExtJar() throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("JDK compiler is required", compiler);

        Path tempDir = Files.createTempDirectory("jd-gui-ext-test-");
        try {
            Path baseDir = tempDir.resolve("base");
            Path extDir = baseDir.resolve("ext");
            Path classesDir = tempDir.resolve("classes");
            Path sourceDir = tempDir.resolve("src/ext");
            Files.createDirectories(extDir);
            Files.createDirectories(classesDir);
            Files.createDirectories(sourceDir);

            Path providerSource = sourceDir.resolve("ExtensionTestServiceProvider.java");
            String source = "package ext;\n"
                    + "public class ExtensionTestServiceProvider implements "
                    + TestService.class.getCanonicalName() + " {\n"
                    + "    public String describe() { return \"extension\"; }\n"
                    + "}\n";
            Files.write(providerSource, source.getBytes(StandardCharsets.UTF_8));

            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int rc = compiler.run(null, null, err,
                    "-classpath", System.getProperty("java.class.path"),
                    "-d", classesDir.toString(),
                    providerSource.toString());
            assertEquals("javac failed: " + err.toString("UTF-8"), 0, rc);

            Path serviceFile = tempDir.resolve("META-INF/services/" + TestService.class.getName());
            Files.createDirectories(serviceFile.getParent());
            Files.write(serviceFile, "ext.ExtensionTestServiceProvider\n".getBytes(StandardCharsets.UTF_8));

            Path jarPath = extDir.resolve("extension-test.jar");
            try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
                Files.walk(classesDir).filter(Files::isRegularFile).forEach(p -> {
                    try {
                        String name = classesDir.relativize(p).toString().replace('\\', '/');
                        jos.putNextEntry(new JarEntry(name));
                        jos.write(Files.readAllBytes(p));
                        jos.closeEntry();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                jos.putNextEntry(new JarEntry("META-INF/services/" + TestService.class.getName()));
                jos.write("ext.ExtensionTestServiceProvider\n".getBytes(StandardCharsets.UTF_8));
                jos.closeEntry();
            }

            ExtensionService extensionService = new ExtensionService(baseDir.toFile());
            Collection<TestService> providers = extensionService.load(TestService.class);
            assertEquals("extension provider should be loaded from ext jar", 1, providers.size());
            assertEquals("extension", providers.iterator().next().describe());
        } finally {
            deleteRecursively(tempDir);
        }
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignore) {}
            });
        } catch (Exception ignore) {
        }
    }
}
