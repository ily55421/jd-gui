/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

/**
 * 后台任务体。任务应通过 context.isCancelled() 做协作式取消检查，禁止依赖线程中断。
 */
@FunctionalInterface
public interface TaskBody<T> {
    T call(TaskContext context) throws Exception;
}
