package io.github.theword.queqiao.core.runtime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 只读 Core 独有的构建资源。合并打包后外层 Manifest 可能属于宿主。 */
final class CoreVersion {
    private static final String RESOURCE = "/META-INF/io.github.17theword.queqiao/core/version.txt";
    static final String VALUE = load();

    private CoreVersion() {
    }

    private static String load() {
        try {
            return read(CoreVersion.class.getResourceAsStream(RESOURCE));
        } catch (RuntimeException unavailable) {
            // 宿主类加载器可能不允许访问资源。
            return null;
        }
    }

    static String read(InputStream input) {
        if (input == null) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()))) {
            String line = reader.readLine();
            if (line == null || reader.readLine() != null) {
                return null;
            }
            String version = line.trim();
            return version.isEmpty() || "${coreVersion}".equals(version) ? null : version;
        } catch (IOException unavailable) {
            return null;
        }
    }
}
