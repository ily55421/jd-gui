/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component;

import org.jd.core.v1.ClassFileToJavaSourceDecompiler;
import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.decompiler.ContainerLoader;
import org.jd.gui.util.decompiler.LineNumberStringBuilderPrinter;
import org.jd.gui.util.decompiler.NopPrinter;
import org.jd.gui.util.decompiler.StringBuilderPrinter;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.io.NewlineOutputStream;

import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import java.awt.*;
import java.io.*;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Future;

public class ClassFilePage extends TypePage {
    protected static final String ESCAPE_UNICODE_CHARACTERS   = "ClassFileDecompilerPreferences.escapeUnicodeCharacters";
    protected static final String REALIGN_LINE_NUMBERS        = "ClassFileDecompilerPreferences.realignLineNumbers";
    protected static final String WRITE_LINE_NUMBERS          = "ClassFileSaverPreferences.writeLineNumbers";
    protected static final String WRITE_METADATA              = "ClassFileSaverPreferences.writeMetadata";
    protected static final String JD_CORE_VERSION             = "JdGuiPreferences.jdCoreVersion";

    protected static final ClassFileToJavaSourceDecompiler DECOMPILER = new ClassFileToJavaSourceDecompiler();

    protected int maximumLineNumber = -1;
    protected volatile long decompileVersion = 0L;
    protected volatile TaskHandle<Void> decompileFuture;
    protected volatile String lastDecompilePreferenceKey;

    static {
        // Early class loading
        try {
            String internalTypeName = ClassFilePage.class.getName().replace('.', '/');
            DECOMPILER.decompile(new org.jd.gui.util.decompiler.ClassPathLoader(), new NopPrinter(), internalTypeName);
        } catch (Throwable t) {
            assert ExceptionUtil.printStackTrace(t);
        }
    }

    public ClassFilePage(API api, Container.Entry entry) {
        super(api, entry);
        Map<String, String> preferences = api.getPreferences();
        // Init view
        String errorColor = (preferences == null) ? null : preferences.get("JdGuiPreferences.errorBackgroundColor");
        if (errorColor != null) {
            try {
                setErrorForeground(Color.decode(errorColor));
            } catch (NumberFormatException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
        // 先显示轻量加载状态，反编译在后台完成
        setText("// Decompiling...");
        decompile(preferences);
    }

    public void decompile(Map<String, String> preferences) {
        final Map<String, String> prefs = (preferences == null)
                ? Collections.<String, String>emptyMap()
                : new HashMap<>(preferences);
        String preferenceKey = getPreferenceValue(prefs, REALIGN_LINE_NUMBERS, false)
                + "|" + getPreferenceValue(prefs, ESCAPE_UNICODE_CHARACTERS, false);
        if (preferenceKey.equals(lastDecompilePreferenceKey)) {
            return;
        }
        lastDecompilePreferenceKey = preferenceKey;
        final long version = ++decompileVersion;
        TaskHandle<Void> previous = decompileFuture;
        decompileFuture = null;
        if (previous != null) {
            // 协作式取消：避免中断正在读取共享 ZIP FileSystem 的任务
            previous.cancel(false);
        }
        final Container.Entry targetEntry = entry;

        if (disposed) {
            return;
        }

        TaskHandle<Void> handle = TaskManager.getInstance().submit(taskGroup, taskScopeKey + "#decompile",
                TaskType.DECOMPILE, ctx -> {
            TypePageData data = computeDecompilation(targetEntry, prefs);

            if (ctx.isCancellationRequested() || disposed || version != decompileVersion) {
                return null;
            }

            SwingUtilities.invokeLater(() -> applyDecompilation(version, data));
            return null;
        });
        decompileFuture = handle;
        if (handle.isRejected()) {
            setText("// Task queue busy; reopen this class to retry.");
        }
    }

    /**
     * 纯计算阶段：不访问任何 Swing 组件，可在后台线程安全执行。
     */
    protected TypePageData computeDecompilation(Container.Entry targetEntry, Map<String, String> preferences) {
        return decompileToData(targetEntry, preferences);
    }

    public static TypePageData decompileToData(Container.Entry targetEntry, Map<String, String> preferences) {
        TypePageData data = new TypePageData();

        try {
            // Init preferences
            boolean realignmentLineNumbers = getPreferenceValue(preferences, REALIGN_LINE_NUMBERS, false);
            boolean unicodeEscape = getPreferenceValue(preferences, ESCAPE_UNICODE_CHARACTERS, false);
            data.lineNumbersEnabled = true;
            data.showMisalignment = realignmentLineNumbers;

            Map<String, Object> configuration = new HashMap<>();
            configuration.put("realignLineNumbers", realignmentLineNumbers);

            // Init loader
            ContainerLoader loader = new ContainerLoader(targetEntry);

            // Init data printer
            DataPrinter printer = new DataPrinter(data);
            printer.setRealignmentLineNumber(realignmentLineNumbers);
            printer.setUnicodeEscape(unicodeEscape);

            // Format internal name
            String entryPath = targetEntry.getPath();
            assert entryPath.endsWith(".class");
            String entryInternalName = org.jd.gui.util.container.ContainerEntryUtil.getInternalName(targetEntry);

            // 每个任务使用独立反编译器实例，避免共享状态
            new ClassFileToJavaSourceDecompiler().decompile(loader, printer, entryInternalName, configuration);
        } catch (Throwable t) {
            assert ExceptionUtil.printStackTrace(t);
            data = new TypePageData();
            data.text = "// INTERNAL ERROR //";
            data.lineNumbersEnabled = true;
        }

        return data;
    }

    /**
     * EDT 应用阶段：一次性替换文档、声明、链接与行号映射。
     */
    protected void applyDecompilation(long version, TypePageData data) {
        if (disposed || version != decompileVersion || data == null) {
            return;
        }

        DefaultCaret caret = (DefaultCaret)textArea.getCaret();
        int updatePolicy = caret.getUpdatePolicy();

        try {
            caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
            clearHyperlinks();
            applyTypePageData(data);
            setShowMisalignment(data.showMisalignment);
            scrollPane.setLineNumbersEnabled(data.lineNumbersEnabled);
            maximumLineNumber = data.maxLineNumber;
            setText(data.text);
        } finally {
            caret.setUpdatePolicy(updatePolicy);
        }

        revalidate();
        repaint();

        if ((collectionOfFutureIndexes != null) && !collectionOfFutureIndexes.isEmpty()) {
            indexesChanged(collectionOfFutureIndexes);
        }
    }

    protected static boolean getPreferenceValue(Map<String, String> preferences, String key, boolean defaultValue) {
        String v = (preferences == null) ? null : preferences.get(key);
        return (v == null) ? defaultValue : Boolean.valueOf(v);
    }

    @Override
    public String getSyntaxStyle() { return org.fife.ui.rsyntaxtextarea.SyntaxConstants.SYNTAX_STYLE_JAVA; }

    // --- ContentSavable --- //
    @Override
    public String getFileName() {
        String path = entry.getPath();
        int index = path.lastIndexOf('.');
        return path.substring(0, index) + ".java";
    }

    @Override
    public void save(API api, OutputStream os) {
        try {
            // Init preferences
            Map<String, String> preferences = api.getPreferences();
            boolean realignmentLineNumbers = getPreferenceValue(preferences, REALIGN_LINE_NUMBERS, false);
            boolean unicodeEscape = getPreferenceValue(preferences, ESCAPE_UNICODE_CHARACTERS, false);
            boolean showLineNumbers = getPreferenceValue(preferences, WRITE_LINE_NUMBERS, true);

            Map<String, Object> configuration = new HashMap<>();
            configuration.put("realignLineNumbers", realignmentLineNumbers);

            // Init loader
            ContainerLoader loader = new ContainerLoader(entry);

            // Init printer
            LineNumberStringBuilderPrinter printer = new LineNumberStringBuilderPrinter();
            printer.setRealignmentLineNumber(realignmentLineNumbers);
            printer.setUnicodeEscape(unicodeEscape);
            printer.setShowLineNumbers(showLineNumbers);

            // Format internal name
            String entryPath = entry.getPath();
            assert entryPath.endsWith(".class");
            String entryInternalName = org.jd.gui.util.container.ContainerEntryUtil.getInternalName(entry);

            // Decompile class file
            new ClassFileToJavaSourceDecompiler().decompile(loader, printer, entryInternalName, configuration);

            StringBuilder stringBuffer = printer.getStringBuffer();

            // Metadata
            if (getPreferenceValue(preferences, WRITE_METADATA, true)) {
                // Add location
                String location =
                        new File(entry.getUri()).getPath()
                                // Escape "\ u" sequence to prevent "Invalid unicode" errors
                                .replaceAll("(^|[^\\\\])\\\\u", "\\\\\\\\u");
                stringBuffer.append("\n\n/* Location:              ");
                stringBuffer.append(location);
                // Add Java compiler version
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
                // Add JD-Core version
                stringBuffer.append("\n * JD-Core Version:       ");
                stringBuffer.append((preferences == null) ? null : preferences.get(JD_CORE_VERSION));
                stringBuffer.append("\n */");
            }

            try (PrintStream ps = new PrintStream(new NewlineOutputStream(os), true, "UTF-8")) {
                ps.print(stringBuffer.toString());
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        } catch (Throwable t) {
            assert ExceptionUtil.printStackTrace(t);

            try (OutputStreamWriter writer = new OutputStreamWriter(os, Charset.defaultCharset())) {
                writer.write("// INTERNAL ERROR //");
            } catch (IOException ee) {
                assert ExceptionUtil.printStackTrace(ee);
            }
        }
    }

    // --- LineNumberNavigable --- //
    @Override
    public int getMaximumLineNumber() { return maximumLineNumber; }

    @Override
    public void goToLineNumber(int lineNumber) {
        int textAreaLineNumber = getTextAreaLineNumber(lineNumber);
        if (textAreaLineNumber > 0) {
            try {
                if (textAreaLineNumber > textArea.getLineCount()) {
                    return;
                }
                int start = textArea.getLineStartOffset(textAreaLineNumber - 1);
                int end = textArea.getLineEndOffset(textAreaLineNumber - 1);
                setCaretPositionAndCenter(new org.fife.ui.rsyntaxtextarea.DocumentRange(start, end));
            } catch (BadLocationException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
    }

    @Override
    public boolean checkLineNumber(int lineNumber) { return lineNumber <= maximumLineNumber; }

    // --- PreferencesChangeListener --- //
    @Override
    public void preferencesChanged(Map<String, String> preferences) {
        // 复用同一异步管线；旧任务取消或按版本丢弃
        decompile(preferences);
        super.preferencesChanged(preferences);
    }

    @Override
    public void dispose() {
        decompileVersion++;
        TaskHandle<Void> future = decompileFuture;
        decompileFuture = null;
        if (future != null) {
            future.cancel(false);
        }
        super.dispose();
    }

    /**
     * 纯数据收集器：不触碰 Swing 组件，可在后台线程安全运行。
     */
    protected static class DataPrinter extends StringBuilderPrinter {
        protected final TypePageData data;
        protected HashMap<String, ReferenceData> referencesCache = new HashMap<>();

        // Manage line number and misalignment
        int textAreaLineNumber = 1;

        public DataPrinter(TypePageData data) {
            this.data = data;
        }

        @Override
        public void start(int maxLineNumber, int majorVersion, int minorVersion) {
            super.start(maxLineNumber, majorVersion, minorVersion);

            if (maxLineNumber == 0) {
                data.lineNumbersEnabled = false;
            } else {
                data.lineNumbersEnabled = true;
                data.setMaxLineNumber(maxLineNumber);
            }
        }

        @Override
        public void end() {
            data.text = stringBuffer.toString();
        }

        // --- Add strings ---
        @Override
        public void printStringConstant(String constant, String ownerInternalName) {
            if (constant == null) constant = "null";
            if (ownerInternalName == null) ownerInternalName = "null";

            data.strings.add(new TypePage.StringData(stringBuffer.length(), constant.length(), constant, ownerInternalName));
            super.printStringConstant(constant, ownerInternalName);
        }

        @Override
        public void printDeclaration(int type, String internalTypeName, String name, String descriptor) {
            if (internalTypeName == null) internalTypeName = "null";
            if (name == null) name = "null";
            if (descriptor == null) descriptor = "null";

            switch (type) {
                case TYPE:
                    TypePage.DeclarationData declarationData = new TypePage.DeclarationData(stringBuffer.length(), name.length(), internalTypeName, null, null);
                    data.declarations.put(internalTypeName, declarationData);
                    data.typeDeclarations.put(stringBuffer.length(), declarationData);
                    break;
                case CONSTRUCTOR:
                    data.declarations.put(internalTypeName + "-<init>-" + descriptor, new TypePage.DeclarationData(stringBuffer.length(), name.length(), internalTypeName, "<init>", descriptor));
                    break;
                default:
                    data.declarations.put(internalTypeName + '-' + name + '-' + descriptor, new TypePage.DeclarationData(stringBuffer.length(), name.length(), internalTypeName, name, descriptor));
                    break;
            }
            super.printDeclaration(type, internalTypeName, name, descriptor);
        }

        @Override
        public void printReference(int type, String internalTypeName, String name, String descriptor, String ownerInternalName) {
            if (internalTypeName == null) internalTypeName = "null";
            if (name == null) name = "null";
            if (descriptor == null) descriptor = "null";

            int position = stringBuffer.length();
            TypePage.HyperlinkReferenceData hyperlink;

            switch (type) {
                case TYPE:
                    hyperlink = new TypePage.HyperlinkReferenceData(position, name.length(), newReferenceData(internalTypeName, null, null, ownerInternalName));
                    break;
                case CONSTRUCTOR:
                    hyperlink = new TypePage.HyperlinkReferenceData(position, name.length(), newReferenceData(internalTypeName, "<init>", descriptor, ownerInternalName));
                    break;
                default:
                    hyperlink = new TypePage.HyperlinkReferenceData(position, name.length(), newReferenceData(internalTypeName, name, descriptor, ownerInternalName));
                    break;
            }

            data.hyperlinks.put(hyperlink.startPosition, hyperlink);
            super.printReference(type, internalTypeName, name, descriptor, ownerInternalName);
        }

        @Override
        public void startLine(int lineNumber) {
            super.startLine(lineNumber);
            data.setLineNumber(textAreaLineNumber, lineNumber);
        }
        @Override
        public void endLine() {
            super.endLine();
            textAreaLineNumber++;
        }
        @Override
        public void extraLine(int count) {
            super.extraLine(count);
            if (realignmentLineNumber) {
                textAreaLineNumber += count;
            }
        }

        // --- Add references ---
        public TypePage.ReferenceData newReferenceData(String internalName, String name, String descriptor, String scopeInternalName) {
            String key = internalName + '-' + name + '-'+ descriptor + '-' + scopeInternalName;
            TypePage.ReferenceData reference = referencesCache.get(key);

            if (reference == null) {
                reference = new TypePage.ReferenceData(internalName, name, descriptor, scopeInternalName);
                referencesCache.put(key, reference);
                data.references.add(reference);
            }

            return reference;
        }
    }
}
