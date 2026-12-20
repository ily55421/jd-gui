/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.TreeMap;

/**
 * 页面解析/反编译的纯数据结果，可在后台线程构建，再在 EDT 一次性应用。
 */
public class TypePageData {
    public String text = "";
    public HashMap<String, TypePage.DeclarationData> declarations = new HashMap<>();
    public TreeMap<Integer, TypePage.DeclarationData> typeDeclarations = new TreeMap<>();
    public ArrayList<TypePage.ReferenceData> references = new ArrayList<>();
    public ArrayList<TypePage.StringData> strings = new ArrayList<>();
    public TreeMap<Integer, HyperlinkPage.HyperlinkData> hyperlinks = new TreeMap<>();
    public int[] lineNumberMap;
    public int maxLineNumber;
    public boolean lineNumbersEnabled = true;
    public boolean showMisalignment = true;

    public void setMaxLineNumber(int maxLineNumber) {
        if (maxLineNumber > 0) {
            if (lineNumberMap == null) {
                lineNumberMap = new int[maxLineNumber + 1];
            } else if (lineNumberMap.length <= maxLineNumber) {
                int[] tmp = new int[maxLineNumber + 1];
                System.arraycopy(lineNumberMap, 0, tmp, 0, lineNumberMap.length);
                lineNumberMap = tmp;
            }
            this.maxLineNumber = maxLineNumber;
        }
    }

    public void setLineNumber(int textAreaLineNumber, int originalLineNumber) {
        if (originalLineNumber > 0) {
            setMaxLineNumber(textAreaLineNumber);
            lineNumberMap[textAreaLineNumber] = originalLineNumber;
        }
    }

    /**
     * 对应 CustomLineNumbersPage.initLineNumbers() 的纯数据版本。
     */
    public static void initLineNumbersFromText(String text, TypePageData data) {
        if (text == null) {
            text = "";
        }
        int len = text.length();
        data.lineNumbersEnabled = true;

        if (len == 0) {
            data.maxLineNumber = 0;
            data.lineNumberMap = null;
            return;
        }

        int mln = len - text.replace("\n", "").length();
        if (text.charAt(len - 1) != '\n') {
            mln++;
        }

        int[] map = new int[mln + 1];
        for (int i = 1; i <= mln; i++) {
            map[i] = i;
        }
        data.lineNumberMap = map;
        data.maxLineNumber = mln;
    }
}
