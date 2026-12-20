/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.api.feature;

/**
 * 页面、容器等资源的统一释放入口，用于取消后台任务并关闭文件句柄。
 */
public interface Disposable {
    void dispose();
}
