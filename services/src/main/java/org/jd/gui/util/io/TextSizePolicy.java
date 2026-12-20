/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.io;

/**
 * 大文本分级策略：
 * <ul>
 * <li>≤1MB：完整语法、折叠、链接与全量匹配高亮；</li>
 * <li>1–5MB：关闭折叠与实时全量标记，延迟链接分析；</li>
 * <li>5–10MB：默认纯文本预览，语法分析由用户手动触发；</li>
 * <li>&gt;10MB：大文件模式，仅加载有界预览，不静默截断并提供显式加载全文/原样保存。</li>
 * </ul>
 */
public final class TextSizePolicy {
    public static final int FULL_LIMIT_BYTES = 1_000_000;
    public static final int MEDIUM_LIMIT_BYTES = 5_000_000;
    public static final int LARGE_LIMIT_BYTES = 10_000_000;
    public static final int PREVIEW_CHAR_LIMIT = 1_000_000;

    public enum Mode {
        FULL,
        MEDIUM,
        PLAIN_PREVIEW,
        LARGE_FILE
    }

    private TextSizePolicy() {
    }

    public static Mode modeFor(long sizeBytes) {
        if ((sizeBytes < 0L) || (sizeBytes <= FULL_LIMIT_BYTES)) {
            return Mode.FULL;
        }
        if (sizeBytes <= MEDIUM_LIMIT_BYTES) {
            return Mode.MEDIUM;
        }
        if (sizeBytes <= LARGE_LIMIT_BYTES) {
            return Mode.PLAIN_PREVIEW;
        }
        return Mode.LARGE_FILE;
    }

    public static Mode modeForTextLength(int textLength) {
        return modeFor((long) Math.max(0, textLength));
    }

    public static boolean isFoldingAllowed(Mode mode) {
        return mode == Mode.FULL;
    }

    public static boolean isMarkAllAllowed(Mode mode) {
        return mode == Mode.FULL;
    }

    public static boolean isAutoLinkAllowed(Mode mode) {
        return mode == Mode.FULL;
    }

    public static boolean isAutoAnalysisAllowed(Mode mode) {
        return (mode == Mode.FULL) || (mode == Mode.MEDIUM);
    }

    public static boolean isPreviewOnly(Mode mode) {
        return mode == Mode.LARGE_FILE;
    }

    public static int previewCharLimit() {
        return PREVIEW_CHAR_LIMIT;
    }
}
