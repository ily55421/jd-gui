/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.api.feature;

import org.jd.gui.api.model.Container;

/**
 * 可导出为完整 Java 项目的容器页面（主要针对 WAR 容器）。
 */
public interface JavaProjectExportable {
    Container getContainer();
}
