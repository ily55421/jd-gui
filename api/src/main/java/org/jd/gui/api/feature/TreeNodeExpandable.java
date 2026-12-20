/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.api.feature;

import org.jd.gui.api.API;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.List;

public interface TreeNodeExpandable {
    /**
     * 同步加载并挂载子节点（兼容旧调用路径与测试）。
     */
    void populateTreeNode(API api);

    /**
     * 后台线程调用：只计算子节点模型列表，不修改当前节点/Swing 模型。
     * 返回 null 表示该节点未实现异步计算，调用方可退化到同步 populateTreeNode。
     */
    default List<DefaultMutableTreeNode> computeChildNodes(API api) {
        return null;
    }

    /**
     * 异步挂载子节点完成后由加载器调用，标记节点不再重复加载。
     */
    default void markPopulated() {
    }

    default boolean isPopulated() {
        return false;
    }
}
