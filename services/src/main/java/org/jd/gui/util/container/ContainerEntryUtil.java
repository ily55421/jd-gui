/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.container;

import org.jd.gui.api.model.Container;

/**
 * 容器条目路径与 JVM 内部类名转换工具。
 * WAR 的 WEB-INF/classes/ 与 JMOD 的 classes/ 是容器路径前缀，不属于 Java 包名。
 */
public class ContainerEntryUtil {

    public static String getInternalName(Container.Entry entry) {
        String path = entry.getPath();
        if (path.endsWith(".class")) {
            path = path.substring(0, path.length() - 6);
        }
        Container container = entry.getContainer();
        String type = (container == null) ? null : container.getType();
        if ("war".equals(type) && path.startsWith("WEB-INF/classes/")) {
            return path.substring("WEB-INF/classes/".length());
        }
        if ("jmod".equals(type) && path.startsWith("classes/")) {
            return path.substring("classes/".length());
        }
        return path;
    }
}
