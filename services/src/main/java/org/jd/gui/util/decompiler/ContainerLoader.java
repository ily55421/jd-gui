/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.decompiler;

import org.jd.core.v1.api.loader.Loader;
import org.jd.core.v1.api.loader.LoaderException;
import org.jd.gui.api.model.Container;
import org.jd.gui.util.container.ContainerEntryUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class ContainerLoader implements Loader {
    protected static final String INTERNAL_NAME_KEY_PREFIX = "\u0000";
    protected byte[] buffer = new byte[1024 * 4];
    protected Container.Entry entry;
    protected volatile Map<String, Container.Entry> siblingIndex;

    public ContainerLoader() { this.entry = null; }
    public ContainerLoader(Container.Entry entry) {
        this.entry = entry;
    }

    public void setEntry(Container.Entry e) {
        this.entry = e;
        this.siblingIndex = null;
    }

    protected Container.Entry getEntry(String internalPath) {
        if (entry == null) {
            return null;
        }
        String path = internalPath + ".class";

        if (entry.getPath().equals(path) || internalPath.equals(ContainerEntryUtil.getInternalName(entry))) {
            return entry;
        }

        Map<String, Container.Entry> index = getSiblingIndex();
        Container.Entry found = index.get(path);
        if (found == null) {
            found = index.get(INTERNAL_NAME_KEY_PREFIX + internalPath);
        }
        return found;
    }

    /**
     * 第一次查询时按同包目录建立一次映射，之后 canLoad/load 为近似 O(1) 查询，
     * 不再每次线性扫描父节点的全部 children。
     */
    protected Map<String, Container.Entry> getSiblingIndex() {
        Map<String, Container.Entry> index = siblingIndex;
        if (index == null) {
            synchronized (this) {
                index = siblingIndex;
                if (index == null) {
                    index = buildSiblingIndex(entry);
                    siblingIndex = index;
                }
            }
        }
        return index;
    }

    protected static Map<String, Container.Entry> buildSiblingIndex(Container.Entry entry) {
        if (entry == null) {
            return Collections.emptyMap();
        }
        Container.Entry parent = entry.getParent();
        if (parent == null) {
            return Collections.emptyMap();
        }
        Collection<Container.Entry> children = parent.getChildren();
        if (children == null || children.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Container.Entry> index = new HashMap<>(children.size() * 2);
        for (Container.Entry child : children) {
            if ((child == null) || child.isDirectory() || !child.getPath().endsWith(".class")) {
                continue;
            }
            // 保持原有“首个匹配条目生效”的语义
            index.putIfAbsent(child.getPath(), child);
            String internalName = ContainerEntryUtil.getInternalName(child);
            if (internalName != null) {
                index.putIfAbsent(INTERNAL_NAME_KEY_PREFIX + internalName, child);
            }
        }
        return index;
    }

    // --- Loader --- //
    @Override
    public boolean canLoad(String internalName) {
        return getEntry(internalName) != null;
    }

    @Override
    public byte[] load(String internalName) throws LoaderException {
        Container.Entry entry = getEntry(internalName);

        if (entry == null) {
            return null;
        } else {
            try (InputStream input=entry.getInputStream(); ByteArrayOutputStream output=new ByteArrayOutputStream()) {
                if (input == null) {
                    throw new LoaderException("Cannot open input stream: " + entry.getPath());
                }
                int len = input.read(buffer);

                while (len > 0) {
                    output.write(buffer, 0, len);
                    len = input.read(buffer);
                }

                return output.toByteArray();
            } catch (IOException e) {
                throw new LoaderException(e);
            }
        }
    }
}
