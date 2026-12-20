/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.swing;

/**
 * 轻量文本显示工具：用于长路径/长文本的中间省略，避免撑宽对话框。
 */
public final class TextUtil {
    private TextUtil() {
    }

    /**
     * 将超长文本按中间省略为 "前缀...后缀"，结果长度不超过 maxLength。
     * 纯函数，便于单元测试。
     */
    public static String middleEllipsis(String text, int maxLength) {
        if (text == null || text.isEmpty() || maxLength <= 0) {
            return "";
        }
        if (text.length() <= maxLength) {
            return text;
        }
        if (maxLength <= 3) {
            return text.substring(0, maxLength);
        }
        int keep = maxLength - 3;
        int left = (keep + 1) / 2;
        int right = keep - left;
        return text.substring(0, left) + "..." + text.substring(text.length() - right);
    }
}
