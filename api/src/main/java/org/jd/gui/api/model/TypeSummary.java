/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.api.model;

import javax.swing.Icon;

/**
 * 轻量类型摘要：仅包含列表展示/索引判断需要的元数据，不构造字段、方法与内部类完整模型。
 */
public final class TypeSummary {
    private final int flags;
    private final String name;
    private final String superName;
    private final String outerName;
    private final String displayTypeName;
    private final String displayInnerTypeName;
    private final String displayPackageName;
    private final Icon icon;

    public TypeSummary(int flags, String name, String superName, String outerName,
                       String displayTypeName, String displayInnerTypeName, String displayPackageName,
                       Icon icon) {
        this.flags = flags;
        this.name = name;
        this.superName = superName;
        this.outerName = outerName;
        this.displayTypeName = displayTypeName;
        this.displayInnerTypeName = displayInnerTypeName;
        this.displayPackageName = displayPackageName;
        this.icon = icon;
    }

    public static TypeSummary from(Type type) {
        if (type == null) {
            return null;
        }
        return new TypeSummary(
                type.getFlags(),
                type.getName(),
                type.getSuperName(),
                type.getOuterName(),
                type.getDisplayTypeName(),
                type.getDisplayInnerTypeName(),
                type.getDisplayPackageName(),
                type.getIcon());
    }

    public int getFlags() { return flags; }
    public String getName() { return name; }
    public String getSuperName() { return superName; }
    public String getOuterName() { return outerName; }
    public String getDisplayTypeName() { return displayTypeName; }
    public String getDisplayInnerTypeName() { return displayInnerTypeName; }
    public String getDisplayPackageName() { return displayPackageName; }
    public Icon getIcon() { return icon; }
}
