/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

/**
 * 任务语义分类；每类任务映射到独立有界线程池，避免慢网络或反编译占满公共线程。
 */
public enum TaskType {
    SEARCH(Pool.SEARCH),
    DECOMPILE(Pool.CPU),
    ANALYSIS(Pool.CPU),
    IMAGE_LOAD(Pool.CPU),
    TREE_LOAD(Pool.IO),
    TEXT_LOAD(Pool.IO),
    FILE_OPEN(Pool.IO),
    INDEX(Pool.INDEX),
    SAVE(Pool.SAVE),
    EXPORT(Pool.EXPORT),
    NETWORK(Pool.NETWORK),
    GENERAL(Pool.IO);

    public enum Pool {
        SEARCH,
        CPU,
        IO,
        INDEX,
        SAVE,
        EXPORT,
        NETWORK,
        CLEANUP
    }

    private final Pool pool;

    TaskType(Pool pool) {
        this.pool = pool;
    }

    public Pool getPool() {
        return pool;
    }
}
