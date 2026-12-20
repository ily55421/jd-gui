/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.io;

import org.jd.gui.api.model.Container;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 按原始字节复制容器条目内容：用于大文件预览模式的保存，
 * 绝不复用截断后的预览文本。
 */
public final class RawEntryCopier {
    protected static final int BUFFER_SIZE = 8192;

    private RawEntryCopier() {}

    /**
     * 把条目的完整原始字节写入输出流。
     * 输入流缺失或读取/写入失败会抛出 {@link IOException}，由调用方判定保存失败，
     * 避免把空文件或部分内容当作完整文件覆盖已有目标。
     */
    public static void copy(Container.Entry entry, OutputStream os) throws IOException {
        if (entry == null) {
            throw new IOException("Missing entry");
        }
        try (InputStream is = entry.getInputStream()) {
            if (is == null) {
                throw new IOException("Cannot open input stream for " + entry.getPath());
            }
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = is.read(buffer)) != -1) {
                os.write(buffer, 0, read);
            }
            os.flush();
        }
    }
}
