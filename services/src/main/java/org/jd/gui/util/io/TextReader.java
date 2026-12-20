/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.io;

import org.jd.gui.util.exception.ExceptionUtil;

import java.io.*;

public class TextReader {
    public static final class Preview {
        public final String text;
        public final boolean truncated;

        public Preview(String text, boolean truncated) {
            this.text = (text == null) ? "" : text;
            this.truncated = truncated;
        }
    }

    public static String getText(File file) {
        try {
            return getText(new FileInputStream(file));
        } catch (IOException e) {
            assert ExceptionUtil.printStackTrace(e);
            return "";
        }
    }

    public static String getText(InputStream is) {
        StringBuilder sb = new StringBuilder();
        char[] charBuffer = new char[8192];
        int nbCharRead;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
            while ((nbCharRead = reader.read(charBuffer)) != -1) {
                // appends buffer
                sb.append(charBuffer, 0, nbCharRead);
            }
        } catch (IOException e) {
            assert ExceptionUtil.printStackTrace(e);
        }

        return sb.toString();
    }

    /**
     * 流式读取并一次性完成 \r\n / \r -> \n 规范化，避免 replace() 链产生额外整串副本。
     */
    public static String getNormalizedText(InputStream is) {
        return readNormalizedPreview(is, Integer.MAX_VALUE).text;
    }

    /**
     * 读取至多 maxChars 个规范化字符，并明确报告是否仍有未读取内容（不伪装为完整文件）。
     */
    public static Preview readNormalizedPreview(InputStream is, int maxChars) {
        int limit = Math.max(0, maxChars);
        StringBuilder sb = new StringBuilder(Math.min(limit, 8192));
        char[] charBuffer = new char[8192];
        boolean pendingCarriageReturn = false;
        boolean truncated = false;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
            int read;
            while (!truncated && ((read = reader.read(charBuffer)) != -1)) {
                for (int i = 0; i < read; i++) {
                    char c = charBuffer[i];
                    if (pendingCarriageReturn) {
                        pendingCarriageReturn = false;
                        if (c == '\n') {
                            if (sb.length() >= limit) {
                                truncated = true;
                                break;
                            }
                            sb.append('\n');
                            continue;
                        }
                        if (sb.length() >= limit) {
                            truncated = true;
                            break;
                        }
                        sb.append('\n');
                    }
                    if (c == '\r') {
                        pendingCarriageReturn = true;
                    } else {
                        if (sb.length() >= limit) {
                            truncated = true;
                            break;
                        }
                        sb.append(c);
                    }
                }
            }
            if (!truncated && pendingCarriageReturn) {
                if (sb.length() >= limit) {
                    truncated = true;
                } else {
                    sb.append('\n');
                }
            }
        } catch (IOException e) {
            assert ExceptionUtil.printStackTrace(e);
        }

        return new Preview(sb.toString(), truncated);
    }
}
