/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.export;

import org.jd.core.v1.ClassFileToJavaSourceDecompiler;
import org.jd.core.v1.api.loader.Loader;
import org.jd.core.v1.api.loader.LoaderException;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.container.ContainerEntryUtil;
import org.jd.gui.util.decompiler.LineNumberStringBuilderPrinter;
import org.jd.gui.util.io.NewlineOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 将 WAR / JAR 容器导出为 Maven 项目：
 * <ul>
 * <li>WAR：WEB-INF/classes 与（可选）与 WAR 同名的“主 jar”中的 .class 反编译为源码；JAR：全部 .class 反编译为源码；</li>
 * <li>上述位置的资源文件复制到 src/main/resources（JAR 的 MANIFEST/签名文件除外）；</li>
 * <li>WAR 其余内容（包括 WEB-INF/lib 中的第三方依赖 jar）原样复制到 src/main/webapp；</li>
 * <li>生成 pom.xml：WAR 输出 war 工程并把依赖指向原 lib jar，JAR 输出 jar 工程。</li>
 * </ul>
 * 本类不涉及任何 Swing 组件，可在后台线程安全调用。
 */
public class JavaProjectExporter {
    protected static final String ESCAPE_UNICODE_CHARACTERS = "ClassFileDecompilerPreferences.escapeUnicodeCharacters";
    protected static final String WRITE_METADATA            = "ClassFileSaverPreferences.writeMetadata";
    protected static final String JD_CORE_VERSION           = "JdGuiPreferences.jdCoreVersion";

    protected static final String WEB_INF         = "WEB-INF";
    protected static final String WEB_INF_CLASSES = "WEB-INF/classes";
    protected static final String WEB_INF_LIB     = "WEB-INF/lib";

    public static final String SRC_MAIN_JAVA      = "src/main/java";
    public static final String SRC_MAIN_RESOURCES = "src/main/resources";
    public static final String SRC_MAIN_WEBAPP    = "src/main/webapp";

    protected static final Monitor NOOP_MONITOR = new Monitor() {
        @Override public boolean isCancelled() { return false; }
        @Override public void onTotal(int total) {}
        @Override public void onProgress(int done) {}
        @Override public void onStage(String stage) {}
    };

    /** 导出进度与取消回调。实现需线程安全（onProgress/onStage 可能从工作线程调用）。 */
    public interface Monitor {
        boolean isCancelled();
        void onTotal(int total);
        void onProgress(int done);
        default void onStage(String stage) {}
    }

    public static class Result {
        public String projectName;
        public Path outputDirectory;
        public int javaFileCount;
        public int resourceFileCount;
        public int copiedJarCount;
        public int webFileCount;
        public int errorCount;
        public boolean cancelled;
        public int workerCount;
        public long planMillis;
        public long exportMillis;
        public long cancelWaitMillis;
        public long peakHeapBytes;
        /** 前 20 条错误，用于界面摘要展示。 */
        public final List<String> errors = new ArrayList<>();
        /** 完整错误列表，用于“复制完整日志”。 */
        public final List<String> allErrors = new ArrayList<>();
    }

    protected enum Kind { JAVA, RESOURCE, LIB_JAR, WEB }

    protected static class ExportTask {
        final Kind kind;
        final Container.Entry entry;
        final Path target;
        final Map<String, Container.Entry> siblings;

        ExportTask(Kind kind, Container.Entry entry, Path target, Map<String, Container.Entry> siblings) {
            this.kind = kind;
            this.entry = entry;
            this.target = target;
            this.siblings = siblings;
        }
    }

    protected static class Plan {
        final List<ExportTask> tasks = new ArrayList<>();
        final List<String> dependencyJars = new ArrayList<>();
        int javaRelease = 8;
        String packaging = "war";
        boolean javaReleaseDetected = false;
    }

    protected final boolean unicodeEscape;
    protected final boolean writeMetadata;
    protected final String jdCoreVersion;
    protected final int workerCount;

    public JavaProjectExporter(Map<String, String> preferences) {
        this(preferences, defaultWorkerCount());
    }

    public JavaProjectExporter(Map<String, String> preferences, int workerCount) {
        Map<String, String> p = (preferences != null) ? preferences : Collections.emptyMap();
        this.unicodeEscape = getPreferenceValue(p, ESCAPE_UNICODE_CHARACTERS, false);
        this.writeMetadata = getPreferenceValue(p, WRITE_METADATA, true);
        this.jdCoreVersion = p.get(JD_CORE_VERSION);
        this.workerCount = Math.max(1, Math.min(32, workerCount));
    }

    /** 默认并行度：min(4, CPU 核数)，可通过 -Djdgui.export.workers=N 或构造器覆盖。 */
    public static int defaultWorkerCount() {
        try {
            String configured = System.getProperty("jdgui.export.workers");
            if (configured != null) {
                int value = Integer.parseInt(configured.trim());
                if (value > 0) {
                    return Math.max(1, Math.min(32, value));
                }
            }
        } catch (NumberFormatException ignore) {
            // 非法配置回退默认值
        }
        return Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
    }

    public int getWorkerCount() {
        return workerCount;
    }

    /**
     * 导出 WAR / JAR 容器到目标目录（目标目录作为 Maven 项目根目录）。
     * 使用固定数量 worker 共享任务游标，不为每个文件创建 Future；取消采用协作式标记，不中断 ZipFS 读取线程。
     */
    public Result export(Container container, Path outputDir, Monitor monitorCallback) throws IOException {
        if (container == null) {
            throw new IllegalArgumentException("container == null");
        }
        String containerType = container.getType();
        if (!"war".equals(containerType) && !"jar".equals(containerType)) {
            throw new IllegalArgumentException("Unsupported container type: " + containerType);
        }
        if (outputDir == null) {
            throw new IllegalArgumentException("outputDir == null");
        }
        final Monitor monitor = (monitorCallback != null) ? monitorCallback : NOOP_MONITOR;

        Result result = new Result();
        result.outputDirectory = outputDir;
        result.projectName = getProjectName(container);

        Path javaRoot = outputDir.resolve(SRC_MAIN_JAVA);
        Path resourcesRoot = outputDir.resolve(SRC_MAIN_RESOURCES);
        boolean war = "war".equals(containerType);
        Path webappRoot = war ? outputDir.resolve(SRC_MAIN_WEBAPP) : null;
        Files.createDirectories(javaRoot);
        Files.createDirectories(resourcesRoot);

        if (webappRoot != null) {
            Files.createDirectories(webappRoot);
        }

        long planStart = System.nanoTime();
        monitor.onStage("Scanning container");
        Plan plan = new Plan();
        plan.packaging = war ? "war" : "jar";

        if (war) {
            collect(container, plan, javaRoot, resourcesRoot, webappRoot);
        } else {
            collectJar(container, plan, javaRoot, resourcesRoot);
        }
        result.planMillis = (System.nanoTime() - planStart) / 1_000_000L;

        final List<ExportTask> tasks = plan.tasks;
        final int taskCount = tasks.size();
        final int total = taskCount + 1; // 任务 + pom.xml
        final int activeWorkers = Math.min(workerCount, taskCount);
        result.workerCount = activeWorkers;
        monitor.onTotal(total);

        final List<String> taskErrors = Collections.synchronizedList(new ArrayList<>());
        final int step = Math.max(1, total / 200);
        final AtomicInteger done = new AtomicInteger();
        final AtomicInteger cursor = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicLong peakHeap = new java.util.concurrent.atomic.AtomicLong(currentHeapUsed());
        boolean cancelled = false;
        boolean interrupted = false;
        long cancelWaitStart = 0L;
        long exportStart = System.nanoTime();

        Thread[] workers = new Thread[activeWorkers];
        monitor.onStage((taskCount == 0) ? "Preparing pom.xml" : "Exporting files");
        for (int i = 0; i < activeWorkers; i++) {
            final int workerIndex = i + 1;
            Thread thread = new Thread(
                    () -> runWorkerLoop(tasks, cursor, done, step, total, result, taskErrors, monitor, peakHeap),
                    "jd-gui-project-export-" + workerIndex);
            thread.setDaemon(true);
            workers[i] = thread;
        }
        for (Thread worker : workers) {
            worker.start();
        }

        // 等待 worker 自然到达检查点：不调用 Future.cancel(true) / shutdownNow()，避免中断共享 ZipFS 读取
        for (Thread worker : workers) {
            while (worker.isAlive()) {
                if (!cancelled && monitor.isCancelled()) {
                    cancelled = true;
                    cancelWaitStart = System.nanoTime();
                }
                try {
                    worker.join(200L);
                } catch (InterruptedException ie) {
                    interrupted = true;
                    if (!cancelled) {
                        cancelled = true;
                        cancelWaitStart = System.nanoTime();
                    }
                    // 继续等待当前文件自然结束，不向 worker 传播中断
                }
            }
        }
        if (!cancelled && monitor.isCancelled()) {
            cancelled = true;
            cancelWaitStart = System.nanoTime();
        }
        if (cancelWaitStart > 0L) {
            result.cancelWaitMillis = Math.max(0L, (System.nanoTime() - cancelWaitStart) / 1_000_000L);
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        result.exportMillis = (System.nanoTime() - exportStart) / 1_000_000L;
        result.peakHeapBytes = Math.max(peakHeap.get(), currentHeapUsed());

        result.errorCount = taskErrors.size();
        synchronized (taskErrors) {
            result.allErrors.addAll(taskErrors);
            for (int i = 0; (i < taskErrors.size()) && (i < 20); i++) {
                result.errors.add(taskErrors.get(i));
            }
        }

        if (cancelled || monitor.isCancelled()) {
            result.cancelled = true;
            return result;
        }

        monitor.onStage("Writing pom.xml");
        String pom = buildPom(result.projectName, plan.dependencyJars, plan.javaRelease, plan.packaging);
        Path pomPath = outputDir.resolve("pom.xml");
        Files.write(pomPath, pom.getBytes(StandardCharsets.UTF_8));
        monitor.onProgress(total);

        return result;
    }

    /** 固定 worker 共享任务游标的工作循环。 */
    protected void runWorkerLoop(
            List<ExportTask> tasks, AtomicInteger cursor, AtomicInteger done, int step, int total,
            Result result, List<String> taskErrors, Monitor monitor,
            java.util.concurrent.atomic.AtomicLong peakHeap) {
        while (true) {
            if (monitor.isCancelled()) {
                return;
            }
            int index = cursor.getAndIncrement();
            if (index >= tasks.size()) {
                return;
            }
            ExportTask task = tasks.get(index);
            if (monitor.isCancelled()) {
                return;
            }
            try {
                boolean completed = runTask(task, monitor);
                if (completed) {
                    synchronized (result) {
                        switch (task.kind) {
                            case JAVA: result.javaFileCount++; break;
                            case RESOURCE: result.resourceFileCount++; break;
                            case LIB_JAR: result.copiedJarCount++; break;
                            case WEB: result.webFileCount++; break;
                        }
                    }
                }
            } catch (Throwable t) {
                if (monitor.isCancelled()) {
                    return;
                }
                taskErrors.add(task.entry.getPath() + ": " + t);
            }
            int n = done.incrementAndGet();
            if ((n & 63) == 0) {
                peakHeap.accumulateAndGet(currentHeapUsed(), Math::max);
            }
            if ((n % step == 0) || (n == total) || (n == tasks.size())) {
                monitor.onProgress(n);
            }
        }
    }

    protected static long currentHeapUsed() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    protected void runTask(ExportTask task) throws Exception {
        runTask(task, NOOP_MONITOR);
    }

    /** @return true 表示任务完整完成；false 表示因协作式取消中途停止（不计数、不写半成品结果）。 */
    protected boolean runTask(ExportTask task, Monitor monitor) throws Exception {
        if (monitor.isCancelled()) {
            return false;
        }
        if (task.kind == Kind.JAVA) {
            return decompileClass(task, monitor);
        }
        return copyFile(task.entry, task.target, monitor);
    }

    // --- 收集（阶段 1） --- //

    protected void collect(Container container, Plan plan, Path javaRoot, Path resourcesRoot, Path webappRoot) {
        Collection<Container.Entry> topEntries = container.getRoot().getChildren();
        if (topEntries == null) {
            return;
        }
        String projectName = getProjectName(container);

        Container.Entry webInf = null;
        Container.Entry webInfClasses = null;
        Container.Entry webInfLib = null;

        for (Container.Entry entry : topEntries) {
            if (WEB_INF.equals(entry.getPath()) && entry.isDirectory()) {
                webInf = entry;
                break;
            }
        }
        if (webInf != null) {
            Collection<Container.Entry> children = webInf.getChildren();
            if (children != null) {
                for (Container.Entry entry : children) {
                    String path = entry.getPath();
                    if (WEB_INF_CLASSES.equals(path) && entry.isDirectory()) {
                        webInfClasses = entry;
                    } else if (WEB_INF_LIB.equals(path) && entry.isDirectory()) {
                        webInfLib = entry;
                    }
                }
            }
        }

        // 主 jar：与 war 同名（dem.jar）或同前缀带版本（dem-1.0.jar）；其余 lib jar 原样保留
        Container.Entry mainJar = null;
        if (webInfLib != null) {
            Collection<Container.Entry> children = webInfLib.getChildren();
            if (children != null) {
                List<Container.Entry> sorted = new ArrayList<>(children);
                for (Container.Entry entry : sorted) {
                    if (!entry.isDirectory() && isMainJar(fileName(entry.getPath()), projectName)) {
                        mainJar = entry;
                        if (fileName(entry.getPath()).equalsIgnoreCase(projectName + ".jar")) {
                            break;
                        }
                    }
                }
                for (Container.Entry entry : sorted) {
                    if (!entry.isDirectory() && (entry != mainJar) && fileName(entry.getPath()).toLowerCase(Locale.ROOT).endsWith(".jar")) {
                        plan.dependencyJars.add(fileName(entry.getPath()));
                    }
                }
                Collections.sort(plan.dependencyJars);
            }
        }

        // WAR 其余内容 → src/main/webapp（除 WEB-INF/classes 与主 jar）
        String mainJarPath = (mainJar == null) ? null : mainJar.getPath();
        for (Container.Entry entry : topEntries) {
            collectWebappCopy(entry, plan, webappRoot, mainJarPath);
        }

        // WEB-INF/classes → src/main/java + src/main/resources
        if (webInfClasses != null) {
            collectCode(webInfClasses, WEB_INF_CLASSES + "/", plan, javaRoot, resourcesRoot, false);
        }
        // 主 jar → src/main/java + src/main/resources
        if (mainJar != null) {
            collectCode(mainJar, "", plan, javaRoot, resourcesRoot, true);
        }
    }

    protected void collectJar(Container container, Plan plan, Path javaRoot, Path resourcesRoot) {
        Container.Entry root = container.getRoot();
        if (root != null) {
            collectCode(root, "", plan, javaRoot, resourcesRoot, true);
        }
    }

    protected void collectWebappCopy(Container.Entry entry, Plan plan, Path webappRoot, String mainJarPath) {
        String path = entry.getPath();
        if (WEB_INF_CLASSES.equals(path)) {
            return; // 单独处理
        }
        if ((mainJarPath != null) && mainJarPath.equals(path)) {
            return; // 主 jar 展开为源码
        }
        if (entry.isDirectory()) {
            Collection<Container.Entry> children = entry.getChildren();
            if (children != null) {
                for (Container.Entry child : children) {
                    collectWebappCopy(child, plan, webappRoot, mainJarPath);
                }
            }
        } else {
            Kind kind = (path.startsWith(WEB_INF_LIB + "/") && path.toLowerCase(Locale.ROOT).endsWith(".jar")) ? Kind.LIB_JAR : Kind.WEB;
            plan.tasks.add(new ExportTask(kind, entry, webappRoot.resolve(path), null));
        }
    }

    protected void collectCode(Container.Entry directory, String pathPrefix, Plan plan, Path javaRoot, Path resourcesRoot, boolean skipJarMetadata) {
        Collection<Container.Entry> children = directory.getChildren();
        if (children == null) {
            return;
        }
        Map<String, Container.Entry> siblings = null;

        for (Container.Entry child : children) {
            if (child.isDirectory()) {
                collectCode(child, pathPrefix, plan, javaRoot, resourcesRoot, skipJarMetadata);
                continue;
            }
            String path = child.getPath();
            String relative = path.startsWith(pathPrefix) ? path.substring(pathPrefix.length()) : path;
            boolean classFile = path.endsWith(".class") && !relative.startsWith("META-INF/");

            if (classFile) {
                if (isSkippedClass(path)) {
                    continue;
                }
                if (!plan.javaReleaseDetected) {
                    plan.javaRelease = detectJavaRelease(child);
                    plan.javaReleaseDetected = true;
                }
                if (siblings == null) {
                    siblings = buildSiblingIndex(children);
                }
                String internalName = ContainerEntryUtil.getInternalName(child);
                plan.tasks.add(new ExportTask(Kind.JAVA, child, javaRoot.resolve(internalName + ".java"), siblings));
            } else {
                if (skipJarMetadata && isJarMetadata(relative)) {
                    continue;
                }
                plan.tasks.add(new ExportTask(Kind.RESOURCE, child, resourcesRoot.resolve(relative), null));
            }
        }
    }

    /** 导出为 Maven jar 项目时，原 MANIFEST 与签名文件由构建工具重新生成，不复制到源码资源目录。 */
    protected static boolean isJarMetadata(String relativePath) {
        if (relativePath.startsWith("META-INF/")) {
            String upper = relativePath.toUpperCase(Locale.ROOT);
            return upper.equals("META-INF/MANIFEST.MF") || upper.endsWith(".SF")
                    || upper.endsWith(".DSA") || upper.endsWith(".RSA") || upper.endsWith(".EC");
        }
        return false;
    }

    protected static Map<String, Container.Entry> buildSiblingIndex(Collection<Container.Entry> children) {
        Map<String, Container.Entry> index = new HashMap<>();
        for (Container.Entry entry : children) {
            if (!entry.isDirectory() && entry.getPath().endsWith(".class")) {
                String internalName = ContainerEntryUtil.getInternalName(entry);
                if ((internalName != null) && !index.containsKey(internalName)) {
                    index.put(internalName, entry);
                }
            }
        }
        return index;
    }

    // --- 执行（阶段 2） --- //

    protected void decompileClass(ExportTask task) throws Exception {
        decompileClass(task, NOOP_MONITOR);
    }

    protected boolean decompileClass(ExportTask task, Monitor monitor) throws Exception {
        if (monitor.isCancelled()) {
            return false;
        }
        Container.Entry entry = task.entry;

        try {
            Map<String, Object> configuration = new HashMap<>();
            // 导出的是项目源码：不打印行号注释（/* n */），也不插入行号对齐空行
            configuration.put("realignLineNumbers", false);

            LineNumberStringBuilderPrinter printer = new LineNumberStringBuilderPrinter();
            printer.setRealignmentLineNumber(false);
            printer.setUnicodeEscape(unicodeEscape);
            printer.setShowLineNumbers(false);

            String entryInternalName = ContainerEntryUtil.getInternalName(entry);
            Loader loader = new SiblingLoader(entry, entryInternalName, task.siblings);

            new ClassFileToJavaSourceDecompiler().decompile(loader, printer, entryInternalName, configuration);

            // 反编译是 CPU 密集但不可安全中断的阶段；结束后在写文件前检查取消标记
            if (monitor.isCancelled()) {
                return false;
            }

            StringBuilder stringBuffer = printer.getStringBuffer();

            if (writeMetadata) {
                String location =
                        new File(entry.getUri()).getPath()
                        // Escape "\ u" sequence to prevent "Invalid unicode" errors
                        .replaceAll("(^|[^\\\\])\\\\u", "\\\\\\\\u");
                stringBuffer.append("\n\n/* Location:              ");
                stringBuffer.append(location);
                int majorVersion = printer.getMajorVersion();

                if (majorVersion >= 45) {
                    stringBuffer.append("\n * Java compiler version: ");

                    if (majorVersion >= 49) {
                        stringBuffer.append(majorVersion - (49 - 5));
                    } else {
                        stringBuffer.append(majorVersion - (45 - 1));
                    }

                    stringBuffer.append(" (");
                    stringBuffer.append(majorVersion);
                    stringBuffer.append('.');
                    stringBuffer.append(printer.getMinorVersion());
                    stringBuffer.append(')');
                }
                stringBuffer.append("\n * JD-Core Version:       ");
                stringBuffer.append((jdCoreVersion == null) ? "" : jdCoreVersion);
                stringBuffer.append("\n */");
            }

            if (monitor.isCancelled()) {
                return false;
            }
            writeSource(task.target, stringBuffer.toString());
            return true;
        } catch (Throwable t) {
            if (monitor.isCancelled()) {
                return false;
            }
            try {
                writeSource(task.target, "// INTERNAL ERROR //");
            } catch (IOException ignore) {
                // 忽略兜底写入失败，原始异常更重要
            }
            if (t instanceof Exception) {
                throw (Exception)t;
            }
            throw new RuntimeException(t);
        }
    }

    protected static void writeSource(Path path, String source) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (PrintStream ps = new PrintStream(new NewlineOutputStream(Files.newOutputStream(path)), true, "UTF-8")) {
            ps.print(source);
        }
    }

    protected static void copyFile(Container.Entry entry, Path target) throws IOException {
        copyFile(entry, target, NOOP_MONITOR);
    }

    /**
     * 按缓冲区复制文件，每个缓冲区后检查协作式取消标记。
     * 取消时删除已写入的部分文件并返回 false，不向读取 ZipFS 的线程传播中断。
     */
    protected static boolean copyFile(Container.Entry entry, Path target, Monitor monitor) throws IOException {
        if (monitor.isCancelled()) {
            return false;
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        boolean cancelledDuringCopy = false;
        try (InputStream is = entry.getInputStream()) {
            if (is == null) {
                throw new IOException("Cannot open input stream: " + entry.getPath());
            }
            try (OutputStream os = Files.newOutputStream(target)) {
                byte[] buffer = new byte[8 * 1024];
                int length;
                while ((length = is.read(buffer)) >= 0) {
                    if (length > 0) {
                        os.write(buffer, 0, length);
                    }
                    if (monitor.isCancelled()) {
                        cancelledDuringCopy = true;
                        break;
                    }
                }
            }
        }
        if (cancelledDuringCopy || monitor.isCancelled()) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignore) {
                // 清理部分文件失败不覆盖取消语义
            }
            return false;
        }
        return true;
    }

    // --- 反编译加载器（按包目录建立索引，避免 ContainerLoader 每次线性扫描同级条目） --- //

    protected static class SiblingLoader implements Loader {
        protected final Container.Entry entry;
        protected final String internalName;
        protected final Map<String, Container.Entry> siblings;

        SiblingLoader(Container.Entry entry, String internalName, Map<String, Container.Entry> siblings) {
            this.entry = entry;
            this.internalName = internalName;
            this.siblings = (siblings == null) ? Collections.emptyMap() : siblings;
        }

        protected Container.Entry getEntry(String name) {
            if (internalName.equals(name)) {
                return entry;
            }
            return siblings.get(name);
        }

        @Override public boolean canLoad(String name) {
            return getEntry(name) != null;
        }

        @Override public byte[] load(String name) throws LoaderException {
            Container.Entry target = getEntry(name);
            if (target == null) {
                return null;
            }
            try (InputStream is = target.getInputStream(); ByteArrayOutputStream os = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int length;
                while ((length = is.read(buffer)) > 0) {
                    os.write(buffer, 0, length);
                }
                return os.toByteArray();
            } catch (IOException e) {
                throw new LoaderException(e);
            }
        }
    }

    // --- 工具 --- //

    protected static boolean getPreferenceValue(Map<String, String> preferences, String key, boolean defaultValue) {
        String value = preferences.get(key);
        return (value == null) ? defaultValue : Boolean.parseBoolean(value);
    }

    protected static String fileName(String path) {
        int index = path.lastIndexOf('/');
        return (index == -1) ? path : path.substring(index + 1);
    }

    protected static boolean isMainJar(String fileName, String projectName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jar")) {
            return false;
        }
        String base = lower.substring(0, lower.length() - 4);
        String project = projectName.toLowerCase(Locale.ROOT);
        return base.equals(project) || base.startsWith(project + "-");
    }

    protected static boolean isSkippedClass(String path) {
        // 与 ClassFileSourceSaverProvider.getFileCount 一致：内部类由外部类反编译结果包含
        return path.indexOf('$') != -1;
    }

    protected static int detectJavaRelease(Container.Entry entry) {
        try (InputStream is = entry.getInputStream()) {
            byte[] header = new byte[8];
            int read = 0;
            while (read < 8) {
                int n = is.read(header, read, 8 - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            if ((read == 8) && ((header[0] & 0xFF) == 0xCA) && ((header[1] & 0xFF) == 0xFE)
                    && ((header[2] & 0xFF) == 0xBA) && ((header[3] & 0xFF) == 0xBE)) {
                int major = ((header[6] & 0xFF) << 8) | (header[7] & 0xFF);
                if (major >= 45) {
                    // maven-compiler-plugin 在 JDK 21 下最低支持 release 8
                    return Math.max(8, major - 44);
                }
            }
        } catch (IOException ignore) {
            // fall through
        }
        return 8;
    }

    protected static String getProjectName(Container container) {
        String name = null;
        Container.Entry root = container.getRoot();
        if (root != null) {
            Container.Entry parent = root.getParent();
            if (parent != null) {
                String path = parent.getPath();
                if (path == null) {
                    path = String.valueOf(parent.getUri());
                }
                int index = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
                name = (index >= 0) ? path.substring(index + 1) : path;
            }
        }
        if ((name == null) || name.isEmpty()) {
            name = "project";
        }
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return sanitizeName(name);
    }

    protected static String sanitizeName(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append((Character.isLetterOrDigit(c) || (c == '_') || (c == '-') || (c == '.')) ? c : '_');
        }
        String result = sb.toString();
        return result.isEmpty() ? "project" : result;
    }

    protected static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    /**
     * 解析 jar 文件名：artifactId-version.jar。
     * 若最后一个“-”后以数字开头则作为版本号拆分，否则 version 记为 1.0。
     */
    protected static String[] parseJarFileName(String jarFileName) {
        String base = jarFileName.toLowerCase(Locale.ROOT).endsWith(".jar")
                ? jarFileName.substring(0, jarFileName.length() - 4) : jarFileName;
        String artifactId = base;
        String version = "1.0";
        for (int i = base.length() - 1; i > 0; i--) {
            if ((base.charAt(i) == '-') && (i + 1 < base.length()) && Character.isDigit(base.charAt(i + 1))) {
                artifactId = base.substring(0, i);
                version = base.substring(i + 1);
                break;
            }
        }
        return new String[] { artifactId, version };
    }

    protected static String buildPom(String projectName, List<String> dependencyJarNames, int javaRelease, String packaging) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<project xmlns=\"http://maven.apache.org/POM/4.0.0\"\n");
        sb.append("         xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n");
        sb.append("         xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd\">\n");
        sb.append("  <modelVersion>4.0.0</modelVersion>\n");
        sb.append("  <groupId>exported</groupId>\n");
        sb.append("  <artifactId>").append(escapeXml(projectName)).append("</artifactId>\n");
        sb.append("  <version>1.0.0</version>\n");
        sb.append("  <packaging>").append(escapeXml(packaging)).append("</packaging>\n");
        sb.append("  <properties>\n");
        sb.append("    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>\n");
        sb.append("    <maven.compiler.release>").append(javaRelease).append("</maven.compiler.release>\n");
        sb.append("  </properties>\n");

        if ((dependencyJarNames != null) && !dependencyJarNames.isEmpty()) {
            sb.append("  <dependencies>\n");
            for (String jarName : dependencyJarNames) {
                String[] id = parseJarFileName(jarName);
                sb.append("    <dependency>\n");
                sb.append("      <groupId>lib</groupId>\n");
                sb.append("      <artifactId>").append(escapeXml(id[0])).append("</artifactId>\n");
                sb.append("      <version>").append(escapeXml(id[1])).append("</version>\n");
                sb.append("      <scope>system</scope>\n");
                sb.append("      <systemPath>${project.basedir}/").append(SRC_MAIN_WEBAPP).append("/")
                        .append(WEB_INF_LIB).append("/").append(escapeXml(jarName)).append("</systemPath>\n");
                sb.append("    </dependency>\n");
            }
            sb.append("  </dependencies>\n");
        }

        sb.append("  <build>\n");
        sb.append("    <plugins>\n");
        sb.append("      <plugin>\n");
        sb.append("        <groupId>org.apache.maven.plugins</groupId>\n");
        sb.append("        <artifactId>maven-compiler-plugin</artifactId>\n");
        sb.append("        <version>3.13.0</version>\n");
        sb.append("      </plugin>\n");
        if ("war".equals(packaging)) {
            sb.append("      <plugin>\n");
            sb.append("        <groupId>org.apache.maven.plugins</groupId>\n");
            sb.append("        <artifactId>maven-war-plugin</artifactId>\n");
            sb.append("        <version>3.4.0</version>\n");
            sb.append("        <configuration>\n");
            sb.append("          <failOnMissingWebXml>false</failOnMissingWebXml>\n");
            sb.append("        </configuration>\n");
            sb.append("      </plugin>\n");
        }
        sb.append("    </plugins>\n");
        sb.append("  </build>\n");
        sb.append("</project>\n");
        return sb.toString();
    }
}
