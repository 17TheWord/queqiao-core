package io.github.theword.queqiao.core.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 NCS 与命令执行上下文仅在命令子系统内传播，Runtime 方法级工厂除外。 */
class CommandArchitectureBoundaryTest {

    private static final String COMMAND_PACKAGE_DIR =
            "src/main/java/io/github/theword/queqiao/core/command";

    /** 从工作目录向上寻找构建根目录，避免依赖 Gradle 的测试工作目录。 */
    private static Path projectRoot() {
        Path current = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("settings.gradle.kts"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException(
                "未找到项目根目录（应含 settings.gradle.kts），起始目录=" + Paths.get("").toAbsolutePath());
    }

    private static String read(String relativePath) throws IOException {
        return new String(
                Files.readAllBytes(projectRoot().resolve(relativePath)), StandardCharsets.UTF_8);
    }

    /** 去掉注释，避免 javadoc 里"提到"某个类型被误判为"依赖"该类型 */
    private static String stripComments(String source) {
        return source
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "");
    }

    private static List<Path> javaFilesUnder(String dir) throws IOException {
        List<Path> result = new ArrayList<>();
        try (java.nio.file.DirectoryStream<Path> modules = Files.newDirectoryStream(projectRoot())) {
            for (Path module : modules) {
                Path sources = module.resolve(dir);
                if (!Files.isDirectory(sources)) {
                    continue;
                }
                try (Stream<Path> walk = Files.walk(sources)) {
                    walk.filter(p -> p.toString().endsWith(".java")).forEach(result::add);
                }
            }
        }
        assertTrue(!result.isEmpty(), "未找到待检查的 Java 源码：" + dir);
        return result;
    }

    private static void assertNoReference(String dir, String forbidden, String reason) throws IOException {
        for (Path file : javaFilesUnder(dir)) {
            String body = stripComments(read(file.toString()));
            assertTrue(
                    !body.contains(forbidden),
                    file + " 不得引用 " + forbidden + " —— " + reason);
        }
    }

    @Test
    @DisplayName("Runtime 不知道命令上下文的存在")
    void runtimeDoesNotReferenceCommandContext() throws IOException {
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/runtime",
                "CommandExecutionContext",
                "命令上下文只能存在于 Command 子系统内部");
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/runtime",
                "CommandNode",
                "命令树属于 Command 子系统");
    }

    @Test
    @DisplayName("WebsocketManager 不知道命令上下文的存在")
    void websocketManagerDoesNotReferenceCommandContext() throws IOException {
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/utils",
                "CommandExecutionContext",
                "WebSocket 生命周期操作只返回结果，不负责回执");
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/utils",
                "CommandNode",
                "WebSocket 不属于 Command 子系统");
    }

    @Test
    @DisplayName("AbstractPlatformContext 不知道命令上下文的存在")
    void platformContextDoesNotReferenceCommandContext() throws IOException {
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/platform",
                "CommandExecutionContext",
                "平台上下文只负责平台公共能力");
        assertNoReference(
                "src/main/java/io/github/theword/queqiao/core/platform",
                "CommandNode",
                "平台上下文不属于 Command 子系统");
    }

    /** Runtime 的方法级泛型工厂是允许使用 NCS 的唯一例外。 */
    private static final String NCS_FACTORY_EXCEPTION = "runtime/QueQiaoRuntime.java";

    /** 形如 {@code private final CommandRouter<NCS> xxx;} 的字段声明 */
    private static final java.util.regex.Pattern NCS_FIELD =
            java.util.regex.Pattern.compile(
                    "(?m)^\\s*(?:private|protected|public)\\s+(?:static\\s+)?(?:final\\s+)?[\\w.]*<NCS>\\s+\\w+\\s*[;=]");

    @Test
    @DisplayName("NCS 只出现在 Command 包内（泛型红线）")
    void ncsIsConfinedToCommandPackage() throws IOException {
        Path root = projectRoot();

        for (Path file : javaFilesUnder("src/main/java")) {
            String relative = root.relativize(file).toString().replace('\\', '/');
            // COMMAND_PACKAGE_DIR 是相对路径，因此这里必须用 relative 比较
            if (relative.contains("/" + COMMAND_PACKAGE_DIR + "/")
                    || relative.endsWith(NCS_FACTORY_EXCEPTION)) {
                continue;
            }
            String body = stripComments(read(relative));
            assertTrue(
                    !body.contains("<NCS>") && !body.contains("<NCS,"),
                    file + " 位于 Command 包之外，不得出现 NCS 泛型参数");
        }
    }

    @Test
    @DisplayName("QueQiaoRuntime 不被 NCS 参数化，也不持有 NCS 字段（工厂例外的补偿断言）")
    void runtimeIsNotParameterizedByNcs() throws IOException {
        String body = stripComments(
                read("core/src/main/java/io/github/theword/queqiao/core/" + NCS_FACTORY_EXCEPTION));

        assertTrue(
                !body.contains("class QueQiaoRuntime<"),
                "QueQiaoRuntime 不得被 NCS 参数化 —— 泛型只允许出现在 createCommandRouter 的方法签名里");
        assertTrue(
                !NCS_FIELD.matcher(body).find(),
                "QueQiaoRuntime 不得持有 NCS 类型的字段");
    }

    /** 匹配 CommandExecutionContext 强制转换，不误将方法参数声明视为转换。 */
    private static final java.util.regex.Pattern CONTEXT_CAST =
            java.util.regex.Pattern.compile("\\(\\s*CommandExecutionContext(\\s*<[^>]*>)?\\s*\\)");

    @Test
    @DisplayName("命令主执行链不含通配符或强制转换")
    void dispatchChainHasNoWildcardOrCast() throws IOException {
        for (Path file : javaFilesUnder(COMMAND_PACKAGE_DIR)) {
            String body = stripComments(read(file.toString()));
            assertTrue(
                    !body.contains("CommandExecutionContext<?"),
                    file + " 不得在分派主链使用 CommandExecutionContext<?>");
            assertTrue(
                    !CONTEXT_CAST.matcher(body).find(),
                    file + " 不得对 CommandExecutionContext 做强制转换");
        }
    }

    @Test
    @DisplayName("命令包内不出现平台类型（保持平台无关）")
    void commandPackageStaysPlatformFree() throws IOException {
        String[] platformImports = {
                "import net.minecraft",
                "import org.bukkit",
                "import com.velocitypowered",
                "import net.neoforged",
                "import net.minecraftforge",
        };
        for (Path file : javaFilesUnder(COMMAND_PACKAGE_DIR)) {
            String body = read(file.toString());
            for (String forbidden : platformImports) {
                assertTrue(
                        !body.contains(forbidden),
                        file + " 不得引入平台类型：" + forbidden);
            }
        }
    }
}
