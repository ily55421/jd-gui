/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.sourceloader;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.service.preferencespanel.MavenOrgSourceLoaderPreferencesProvider;
import org.jd.gui.spi.SourceLoader;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.concurrent.SingleFlightCache;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.*;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MavenOrgSourceLoaderProvider implements SourceLoader {
    protected static final String MAVENORG_SEARCH_URL_PREFIX = "https://search.maven.org/solrsearch/select?q=1:%22";
    protected static final String MAVENORG_SEARCH_URL_SUFFIX = "%22&rows=20&wt=xml";

    protected static final String MAVENORG_LOAD_URL_PREFIX = "https://search.maven.org/classic/remotecontent?filepath=";
    protected static final String MAVENORG_LOAD_URL_SUFFIX = "-sources.jar";

    protected static final int DEFAULT_CONNECT_TIMEOUT_MS = 5_000;
    protected static final int DEFAULT_READ_TIMEOUT_MS = 15_000;
    protected static final long DEFAULT_MAX_DOWNLOAD_BYTES = 64L * 1024L * 1024L;
    protected static final int DEFAULT_MAX_RETRIES = 1;
    protected static final int MAX_SEARCH_RESPONSE_BYTES = 1024 * 1024;

    // key = entry URI 字符串，不长期持有 Container.Entry，避免容器关闭后无法释放
    protected final Map<String, File> cache = new ConcurrentHashMap<>();
    protected final Set<String> failed = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    protected final SingleFlightCache<String, File> singleFlight = new SingleFlightCache<>();

    @Override
    public String getSource(API api, Container.Entry entry) {
        if (isActivated(api)) {
            String filters = api.getPreferences().get(MavenOrgSourceLoaderPreferencesProvider.FILTERS);

            if ((filters == null) || filters.isEmpty()) {
                filters = MavenOrgSourceLoaderPreferencesProvider.DEFAULT_FILTERS_VALUE;
            }

            if (accepted(filters, entry.getPath())) {
                Container.Entry rootParent = entry.getContainer().getRoot().getParent();
                File sourceJarFile = (rootParent == null || rootParent.getUri() == null)
                        ? null : cache.get(rootParent.getUri().toString());
                return searchSource(entry, sourceJarFile);
            }
        }

        return null;
    }

    @Override
    public String loadSource(API api, Container.Entry entry) {
        if (isActivated(api)) {
            String filters = api.getPreferences().get(MavenOrgSourceLoaderPreferencesProvider.FILTERS);

            if ((filters == null) || filters.isEmpty()) {
                filters = MavenOrgSourceLoaderPreferencesProvider.DEFAULT_FILTERS_VALUE;
            }

            if (accepted(filters, entry.getPath())) {
                Container.Entry rootParent = entry.getContainer().getRoot().getParent();
                return searchSource(entry, downloadSourceJarFile(rootParent, NetworkOptions.from(api)));
            }
        }

        return null;
    }

    @Override
    public File loadSourceFile(API api, Container.Entry entry) {
        return isActivated(api) ? downloadSourceJarFile(entry, NetworkOptions.from(api)) : null;
    }

    private static boolean isActivated(API api) {
        return !"false".equals(api.getPreferences().get(MavenOrgSourceLoaderPreferencesProvider.ACTIVATED));
    }

    protected String searchSource(Container.Entry entry, File sourceJarFile) {
        if (sourceJarFile != null) {
            byte[] buffer = new byte[1024 * 2];

            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(sourceJarFile)))) {
                ZipEntry ze = zis.getNextEntry();
                String name = entry.getPath();

                name = name.substring(0, name.length()-6) + ".java"; // 6 = ".class".length()

                while (ze != null) {
                    if (ze.getName().equals(name)) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        int read = zis.read(buffer);

                        while (read > 0) {
                            out.write(buffer, 0, read);
                            read = zis.read(buffer);
                        }

                        return new String(out.toByteArray(), "UTF-8");
                    }

                    ze = zis.getNextEntry();
                }

                zis.closeEntry();
            } catch (IOException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }

        return null;
    }

    protected File downloadSourceJarFile(Container.Entry entry, NetworkOptions options) {
        if (entry == null || entry.getUri() == null) {
            return null;
        }
        final String key = entry.getUri().toString();
        File cached = cache.get(key);
        if (cached != null && cached.isFile()) {
            return cached;
        }
        if (failed.contains(key) || entry.isDirectory()) {
            return null;
        }

        // 同一个 entry 的并发请求共享一次 SHA-1 / 搜索 / 下载
        File result = singleFlight.getOrLoad(null, key, k -> downloadSourceJarFileOnce(entry, k, options));
        if (result == null) {
            failed.add(key);
            return null;
        }
        cache.put(key, result);
        return result;
    }

    protected File downloadSourceJarFileOnce(Container.Entry entry, String key, NetworkOptions options) {
        if (entry == null || entry.isDirectory() || Thread.currentThread().isInterrupted()) {
            return null;
        }
        File tmpFile = null;
        try {
            // SHA-1
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[1024 * 2];

            try (InputStream in = entry.getInputStream()) {
                if (in == null) {
                    return null;
                }
                try (DigestInputStream is = new DigestInputStream(in, messageDigest)) {
                    while (is.read(buffer) > -1);
                }
            }

            byte[] array = messageDigest.digest();
            StringBuilder sb = new StringBuilder();

            for (byte b : array) {
                sb.append(hexa((b & 255) >> 4));
                sb.append(hexa(b & 15));
            }

            String sha1 = sb.toString();

            // Search artifact on maven.org
            URL searchUrl = new URL(searchUrl(sha1));
            boolean sourceAvailable = false;
            String id = null;
            String numFound = null;

            InputStream searchStream = openSearchStream(openConnection(searchUrl, options), options);
            try (InputStream is = searchStream) {
                XMLStreamReader reader = XMLInputFactory.newInstance().createXMLStreamReader(is);
                String name = "";

                while (reader.hasNext()) {
                    switch (reader.next()) {
                        case XMLStreamConstants.START_ELEMENT:
                            if ("str".equals(reader.getLocalName())) {
                                if ("id".equals(reader.getAttributeValue(null, "name"))) {
                                    name = "id";
                                } else {
                                    name = "str";
                                }
                            } else if ("result".equals(reader.getLocalName())) {
                                numFound = reader.getAttributeValue(null, "numFound");
                            } else {
                                name = "";
                            }
                            break;
                        case XMLStreamConstants.CHARACTERS:
                            switch (name) {
                                case "id":
                                    id = reader.getText().trim();
                                    break;
                                case "str":
                                    sourceAvailable |= "-sources.jar".equals(reader.getText().trim());
                                    break;
                            }
                            break;
                    }
                }

                reader.close();
            }

            String groupId=null, artifactId=null, version=null;

            if ("0".equals(numFound)) {
                // File not indexed by Apache Solr of maven.org -> Try to found groupId, artifactId, version in 'pom.properties'
                Properties pomProperties = getPomProperties(entry);

                if (pomProperties != null) {
                    groupId = pomProperties.getProperty("groupId");
                    artifactId = pomProperties.getProperty("artifactId");
                    version = pomProperties.getProperty("version");
                }
            } else if ("1".equals(numFound) && sourceAvailable) {
                int index1 = id.indexOf(':');
                int index2 = id.lastIndexOf(':');

                groupId = id.substring(0, index1);
                artifactId = id.substring(index1+1, index2);
                version = id.substring(index2+1);
            }

            if (artifactId != null) {
                // Load source
                String filePath = groupId.replace('.', '/') + '/' + artifactId + '/' + version + '/' + artifactId + '-' + version;
                URL loadUrl = new URL(loadUrl(filePath));
                File tmp = File.createTempFile("jd-gui.tmp.", '.' + groupId + '_' + artifactId + '_' + version + "-sources.jar");
                tmpFile = tmp;
                tmp.delete();

                downloadWithRetry(loadUrl, tmp, options);
                cache.put(key, tmp);
                return tmp;
            }
        } catch (Exception e) {
            assert ExceptionUtil.printStackTrace(e);
        }
        if (tmpFile != null) {
            try {
                Files.deleteIfExists(tmpFile.toPath());
            } catch (IOException ignore) {
                // 忽略临时文件清理失败
            }
        }
        return null;
    }

    protected String searchUrl(String sha1) {
        return MAVENORG_SEARCH_URL_PREFIX + sha1 + MAVENORG_SEARCH_URL_SUFFIX;
    }

    protected String loadUrl(String filePath) {
        return MAVENORG_LOAD_URL_PREFIX + filePath + MAVENORG_LOAD_URL_SUFFIX;
    }

    protected URLConnection openConnection(URL url, NetworkOptions options) throws IOException {
        URLConnection connection = url.openConnection();
        connection.setConnectTimeout(options.connectTimeoutMs);
        connection.setReadTimeout(options.readTimeoutMs);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", "JD-GUI");
        return connection;
    }

    protected InputStream openSearchStream(URLConnection connection, NetworkOptions options) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream is = connection.getInputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            int total = 0;
            while ((read = is.read(buffer)) > 0) {
                total += read;
                if (total > MAX_SEARCH_RESPONSE_BYTES) {
                    throw new IOException("Maven search response exceeds " + MAX_SEARCH_RESPONSE_BYTES + " bytes");
                }
                out.write(buffer, 0, read);
            }
        }
        return new ByteArrayInputStream(out.toByteArray());
    }

    protected void downloadWithRetry(URL url, File target, NetworkOptions options) throws IOException {
        int attempts = Math.max(1, options.maxRetries + 1);
        IOException lastError = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("Download interrupted");
            }
            try {
                downloadOnce(url, target, options);
                return;
            } catch (IOException e) {
                lastError = e;
                try {
                    Files.deleteIfExists(target.toPath());
                } catch (IOException ignore) {
                    // 清空残留文件，重试会重新创建
                }
                if (attempt + 1 < attempts) {
                    try {
                        Thread.sleep(150L * (attempt + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Download interrupted", ie);
                    }
                }
            }
        }
        throw (lastError != null) ? lastError : new IOException("Download failed");
    }

    protected void downloadOnce(URL url, File target, NetworkOptions options) throws IOException {
        URLConnection connection = openConnection(url, options);
        try (InputStream is = new BufferedInputStream(connection.getInputStream());
             OutputStream os = new BufferedOutputStream(new FileOutputStream(target))) {
            byte[] buffer = new byte[8 * 1024];
            long total = 0L;
            int read;
            while ((read = is.read(buffer)) > 0) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Download interrupted");
                }
                total += read;
                if (total > options.maxDownloadBytes) {
                    throw new IOException("Download exceeds max bytes: " + options.maxDownloadBytes);
                }
                os.write(buffer, 0, read);
            }
        }
    }

    private static Properties getPomProperties(Container.Entry parent) {
        // Search 'META-INF/maven/*/*/pom.properties'
        for (Container.Entry child1 : parent.getChildren()) {
            if (child1.isDirectory() && child1.getPath().equals("META-INF")) {
                for (Container.Entry child2 : child1.getChildren()) {
                    if (child2.isDirectory() && child2.getPath().equals("META-INF/maven")) {
                        if (child2.isDirectory()) {
                            Collection<Container.Entry> children = child2.getChildren();
                            if (children.size() == 1) {
                                Container.Entry entry = children.iterator().next();
                                if (entry.isDirectory()) {
                                    children = entry.getChildren();
                                    if (children.size() == 1) {
                                        entry = children.iterator().next();
                                        for (Container.Entry child3 : entry.getChildren()) {
                                            if (!child3.isDirectory() && child3.getPath().endsWith("/pom.properties")) {
                                                // Load properties
                                                try (InputStream is = child3.getInputStream()) {
                                                    Properties properties = new Properties();
                                                    properties.load(is);
                                                    return properties;
                                                } catch (Exception e) {
                                                    assert ExceptionUtil.printStackTrace(e);
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return null;
    }

    private static char hexa(int i) { return (char)( (i <= 9) ? ('0' + i) : (('a' - 10) + i) ); }

    protected boolean accepted(String filters, String path) {
        // 'filters' example : '+org +com.google +com.ibm +com.jcraft +com.springsource +com.sun -com +java +javax +sun +sunw'
        StringTokenizer tokenizer = new StringTokenizer(filters);

        while (tokenizer.hasMoreTokens()) {
            String filter = tokenizer.nextToken();

            if (filter.length() > 1) {
                String prefix = filter.substring(1).replace('.', '/');

                if (prefix.charAt(prefix.length() - 1) != '/') {
                    prefix += '/';
                }

                if (path.startsWith(prefix)) {
                    return (filter.charAt(0) == '+');
                }
            }
        }

        return false;
    }

    @Override
    public void dispose(Container container) {
        if (container == null || container.getRoot() == null) {
            return;
        }
        Container.Entry parent = container.getRoot().getParent();
        if (parent == null || parent.getUri() == null) {
            return;
        }
        String rootKey = parent.getUri().toString();
        Set<File> files = new HashSet<>();
        ArrayList<String> cacheKeys = new ArrayList<>(cache.keySet());
        for (String key : cacheKeys) {
            if (matchesContainerKey(key, rootKey)) {
                File file = cache.remove(key);
                if (file != null) {
                    files.add(file);
                }
            }
        }
        ArrayList<String> failedKeys = new ArrayList<>(failed);
        for (String key : failedKeys) {
            if (matchesContainerKey(key, rootKey)) {
                failed.remove(key);
            }
        }
        for (File file : files) {
            try {
                Files.deleteIfExists(file.toPath());
            } catch (IOException ignore) {
                // 忽略临时文件清理失败
            }
        }
    }

    protected static boolean matchesContainerKey(String key, String rootKey) {
        return key.equals(rootKey) || key.startsWith(rootKey + "!");
    }

    /** 网络参数：优先读取偏好，其次系统属性，最后使用默认值。 */
    protected static class NetworkOptions {
        final int connectTimeoutMs;
        final int readTimeoutMs;
        final long maxDownloadBytes;
        final int maxRetries;

        NetworkOptions(int connectTimeoutMs, int readTimeoutMs, long maxDownloadBytes, int maxRetries) {
            this.connectTimeoutMs = Math.max(1, connectTimeoutMs);
            this.readTimeoutMs = Math.max(1, readTimeoutMs);
            this.maxDownloadBytes = Math.max(1L, maxDownloadBytes);
            this.maxRetries = Math.max(0, Math.min(5, maxRetries));
        }

        static NetworkOptions from(API api) {
            Map<String, String> prefs = (api == null || api.getPreferences() == null)
                    ? Collections.emptyMap() : api.getPreferences();
            int connect = parseInt(prefs, MavenOrgSourceLoaderPreferencesProvider.CONNECT_TIMEOUT_MS,
                    "jdgui.maven.connectTimeoutMs", DEFAULT_CONNECT_TIMEOUT_MS);
            int read = parseInt(prefs, MavenOrgSourceLoaderPreferencesProvider.READ_TIMEOUT_MS,
                    "jdgui.maven.readTimeoutMs", DEFAULT_READ_TIMEOUT_MS);
            long maxBytes = parseLong(prefs, MavenOrgSourceLoaderPreferencesProvider.MAX_DOWNLOAD_BYTES,
                    "jdgui.maven.maxDownloadBytes", DEFAULT_MAX_DOWNLOAD_BYTES);
            int retries = parseInt(prefs, MavenOrgSourceLoaderPreferencesProvider.MAX_RETRIES,
                    "jdgui.maven.maxRetries", DEFAULT_MAX_RETRIES);
            return new NetworkOptions(connect, read, maxBytes, retries);
        }

        private static int parseInt(Map<String, String> prefs, String prefKey, String sysKey, int defaultValue) {
            String value = prefs.get(prefKey);
            if (value == null || value.isEmpty()) {
                value = System.getProperty(sysKey);
            }
            if (value != null && !value.isEmpty()) {
                try {
                    return Integer.parseInt(value.trim());
                } catch (NumberFormatException ignore) {
                    // fall back to default
                }
            }
            return defaultValue;
        }

        private static long parseLong(Map<String, String> prefs, String prefKey, String sysKey, long defaultValue) {
            String value = prefs.get(prefKey);
            if (value == null || value.isEmpty()) {
                value = System.getProperty(sysKey);
            }
            if (value != null && !value.isEmpty()) {
                try {
                    return Long.parseLong(value.trim());
                } catch (NumberFormatException ignore) {
                    // fall back to default
                }
            }
            return defaultValue;
        }
    }
}
