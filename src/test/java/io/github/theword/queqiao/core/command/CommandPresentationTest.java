package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.support.FakeCommandExecutionContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命令展示与权限元数据测试：listed / silent / requiresPermission / arguments
 */
class CommandPresentationTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandPresentationTest.class);

    /**
     * 可配置元数据的探针节点
     */
    private static final class ProbeNode extends CommandNode<Object> {

        private final String name;
        private boolean listed = true;
        private boolean silent = false;
        private boolean permissionRequired = true;
        private final List<String> executions = new ArrayList<>();
        private final boolean throwing;

        private ProbeNode(String name) {
            this(name, false, LOGGER, Collections.<ArgumentSpec>emptyList());
        }

        private ProbeNode(String name, List<ArgumentSpec> arguments) {
            this(name, false, LOGGER, arguments);
        }

        private ProbeNode(String name, boolean throwing, Logger logger, List<ArgumentSpec> arguments) {
            super(logger, arguments);
            this.name = name;
            this.throwing = throwing;
        }

        private ProbeNode listed(boolean value) {
            this.listed = value;
            return this;
        }

        private ProbeNode silent(boolean value) {
            this.silent = value;
            return this;
        }

        private ProbeNode publicAccess() {
            this.permissionRequired = false;
            return this;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getDescription() {
            return "探针 " + name;
        }

        @Override
        public boolean isListed() {
            return listed;
        }

        @Override
        public boolean isSilent() {
            return silent;
        }

        @Override
        public boolean requiresPermission() {
            return permissionRequired;
        }

        @Override
        protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
            if (throwing) {
                throw new IllegalStateException("probe failure");
            }
            executions.add(String.join(",", args));
        }
    }

    /**
     * 按权限集合判定的测试上下文
     */
    private static final class SelectiveContext extends CommandExecutionContext<Object> {

        private final Set<String> granted;
        private final List<String> replies = new ArrayList<>();

        private SelectiveContext(String... granted) {
            super(new Object());
            this.granted = new HashSet<>(Arrays.asList(granted));
        }

        @Override
        public void reply(String message) {
            replies.add(message);
        }

        @Override
        public boolean hasPermission(String permission) {
            return granted.contains(permission);
        }
    }

    private static Logger recordingErrorLogger(final List<String> errors) {
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                if ("error".equals(method.getName())) {
                    Object message = args != null && args.length > 0 ? args[0] : null;
                    errors.add(String.valueOf(message));
                }
                Class<?> returnType = method.getReturnType();
                if (returnType == boolean.class) {
                    return Boolean.FALSE;
                }
                if (returnType == int.class) {
                    return Integer.valueOf(0);
                }
                if (returnType == long.class) {
                    return Long.valueOf(0L);
                }
                if (returnType == String.class && "getName".equals(method.getName())) {
                    return "recording";
                }
                return null;
            }
        };
        return (Logger) Proxy.newProxyInstance(
                Logger.class.getClassLoader(), new Class<?>[] {Logger.class}, handler);
    }

    // ------------------------------------------------------------------
    // 默认值 / 参数声明
    // ------------------------------------------------------------------

    @Test
    @DisplayName("默认元数据：列出、非静默、需要权限、无参数")
    void defaults() {
        ProbeNode node = new ProbeNode("probe");
        assertTrue(node.isListed());
        assertFalse(node.isSilent());
        assertTrue(node.requiresPermission());
        assertTrue(node.getArguments().isEmpty());
        assertEquals("/probe", node.getUsage());
    }

    @Test
    @DisplayName("默认用法会拼接声明的参数片段")
    void usageIncludesDeclaredArguments() {
        ProbeNode parent = new ProbeNode("queqiao");
        ProbeNode child = new ProbeNode(
                "callback",
                Arrays.asList(
                        ArgumentSpec.required("token", ArgumentType.WORD),
                        ArgumentSpec.optional("note", ArgumentType.GREEDY_STRING)));
        parent.addChild(child);

        assertEquals("/queqiao callback <token> [note...]", child.getUsage());
    }

    @Test
    @DisplayName("参数声明列表防御性复制且只读")
    void argumentsAreDefensivelyCopiedAndUnmodifiable() {
        List<ArgumentSpec> source = new ArrayList<>();
        source.add(ArgumentSpec.required("token", ArgumentType.WORD));
        ProbeNode node = new ProbeNode("callback", source);

        source.add(ArgumentSpec.optional("extra", ArgumentType.STRING));

        assertEquals(1, node.getArguments().size(), "构造后修改原列表不得影响节点声明");
        assertThrows(UnsupportedOperationException.class, () -> node.getArguments().clear());
    }

    @Test
    @DisplayName("非法参数顺序在构造期 fail-fast：必填不能位于可选之后")
    void requiredAfterOptionalIsRejected() {
        List<ArgumentSpec> arguments = Arrays.asList(
                ArgumentSpec.optional("reason", ArgumentType.WORD),
                ArgumentSpec.required("token", ArgumentType.WORD));

        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class, () -> new ProbeNode("bad", arguments));
        assertTrue(e.getMessage().contains("token"), "错误信息应指出非法参数：" + e.getMessage());
    }

    @Test
    @DisplayName("非法参数顺序在构造期 fail-fast：贪婪参数必须是最后一个")
    void greedyArgumentBeforeOthersIsRejected() {
        List<ArgumentSpec> arguments = Arrays.asList(
                ArgumentSpec.required("message", ArgumentType.GREEDY_STRING),
                ArgumentSpec.optional("tail", ArgumentType.WORD));

        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class, () -> new ProbeNode("bad", arguments));
        assertTrue(e.getMessage().contains("message"), "错误信息应指出非法参数：" + e.getMessage());
    }

    @Test
    @DisplayName("参数声明包含 null 元素时 fail-fast")
    void nullArgumentIsRejected() {
        List<ArgumentSpec> arguments = new ArrayList<>();
        arguments.add(null);

        assertThrows(IllegalArgumentException.class, () -> new ProbeNode("bad", arguments));
    }

    // ------------------------------------------------------------------
    // silent
    // ------------------------------------------------------------------

    @Test
    @DisplayName("静默节点：成功执行且不输出任何自动回执")
    void silentNodeSuppressesAutomaticReplies() {
        ProbeNode node = new ProbeNode("silent").silent(true);
        FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(new Object(), true);

        int signal = node.execute(context, Collections.singletonList("arg"));

        assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
        assertEquals(Collections.singletonList("arg"), node.executions);
        assertTrue(context.getReplies().isEmpty(), "静默节点不应输出分隔线或其它自动回执");
    }

    @Test
    @DisplayName("静默节点异常：不输出错误提示，但返回失败并写入错误日志")
    void silentNodeSuppressesErrorReplyButLogs() {
        List<String> errors = new ArrayList<>();
        ProbeNode node = new ProbeNode(
                        "boom",
                        true,
                        recordingErrorLogger(errors),
                        Collections.<ArgumentSpec>emptyList())
                .silent(true);
        FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(new Object(), true);

        int signal = node.execute(context, Collections.<String>emptyList());

        assertEquals(CommandConstant.FAIL_SIGNAL, signal);
        assertTrue(context.getReplies().isEmpty(), "静默节点异常时不应输出通用错误提示");
        assertFalse(errors.isEmpty(), "静默节点异常时仍应写入错误日志");
        assertTrue(errors.stream().anyMatch(message -> message.contains("命令执行出错")),
                "错误日志应包含统一错误提示，实际=" + errors);
    }

    @Test
    @DisplayName("isSilent 重写抛异常时被捕获：记录日志并返回失败信号")
    void exceptionFromIsSilentIsCaughtByExecute() {
        List<String> errors = new ArrayList<>();
        CommandNode<Object> node = new CommandNode<Object>(recordingErrorLogger(errors)) {
            @Override
            public String getName() {
                return "bad_silent";
            }

            @Override
            public String getDescription() {
                return "isSilent 会抛异常的节点";
            }

            @Override
            public boolean isSilent() {
                throw new IllegalStateException("silent boom");
            }

            @Override
            protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
                throw new AssertionError("isSilent 抛异常时不应进入命令体");
            }
        };
        FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(new Object(), true);

        int signal = node.execute(context, Collections.<String>emptyList());

        assertEquals(CommandConstant.FAIL_SIGNAL, signal);
        assertFalse(errors.isEmpty(), "应记录命令执行出错日志");
        assertTrue(context.hasReplyContaining("命令执行出错"),
                "isSilent 尚未求值为 true 时按普通节点输出错误提示");
    }

    @Test
    @DisplayName("静默且需要权限的节点：无权限时静默失败")
    void silentNodePermissionDeniedIsSilent() {
        ProbeNode node = new ProbeNode("silent").silent(true);
        FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(new Object(), false);

        int signal = node.execute(context, Collections.<String>emptyList());

        assertEquals(CommandConstant.FAIL_SIGNAL, signal);
        assertTrue(node.executions.isEmpty());
        assertTrue(context.getReplies().isEmpty());
    }

    // ------------------------------------------------------------------
    // requiresPermission
    // ------------------------------------------------------------------

    @Test
    @DisplayName("公开节点：不查询权限即可执行")
    void publicNodeSkipsPermissionCheck() {
        ProbeNode node = new ProbeNode("open").publicAccess();
        CommandExecutionContext<Object> context = new CommandExecutionContext<Object>(new Object()) {
            @Override
            public void reply(String message) {
            }

            @Override
            public boolean hasPermission(String permission) {
                throw new AssertionError("公开节点不应查询权限：" + permission);
            }
        };

        int signal = node.execute(context, Collections.<String>emptyList());

        assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
        assertEquals(Collections.singletonList(""), node.executions);
    }

    // ------------------------------------------------------------------
    // 帮助树过滤
    // ------------------------------------------------------------------

    @Test
    @DisplayName("帮助树：根始终展示，未列出节点整棵子树隐藏，权限过滤，公开节点放行")
    void helpTreeFiltersListedAndPermissions() {
        ProbeNode root = new ProbeNode("queqiao");
        ProbeNode allowed = new ProbeNode("allowed");
        ProbeNode allowedChild = new ProbeNode("child");
        allowed.addChild(allowedChild);
        ProbeNode denied = new ProbeNode("denied");
        ProbeNode deniedChild = new ProbeNode("secret");
        denied.addChild(deniedChild);
        ProbeNode hidden = new ProbeNode("hidden").listed(false);
        ProbeNode hiddenChild = new ProbeNode("hidden_child");
        hidden.addChild(hiddenChild);
        ProbeNode open = new ProbeNode("open").publicAccess();
        root.addChild(allowed);
        root.addChild(denied);
        root.addChild(hidden);
        root.addChild(open);

        SelectiveContext context = new SelectiveContext("queqiao.allowed", "queqiao.allowed.child");

        root.sendCommandTree(context, root);

        assertTrue(context.replies.stream().anyMatch(r -> r.contains("/queqiao - ")), "根节点始终展示");
        assertTrue(context.replies.stream().anyMatch(r -> r.contains("/queqiao allowed")), "有权限节点应展示");
        assertTrue(context.replies.stream().anyMatch(r -> r.contains("/queqiao allowed child")), "有权限子节点应展示");
        assertTrue(context.replies.stream().anyMatch(r -> r.contains("/queqiao open")), "公开节点应展示");
        assertFalse(context.replies.stream().anyMatch(r -> r.contains("denied")), "无权限节点不应展示");
        assertFalse(context.replies.stream().anyMatch(r -> r.contains("secret")), "无权限节点的子树不应展示");
        assertFalse(context.replies.stream().anyMatch(r -> r.contains("hidden")), "未列出节点及其子树不应展示");
    }

    @Test
    @DisplayName("非根起始节点：隐藏或无权时 sendCommandTree 不输出任何内容")
    void sendCommandTreeFiltersNonRootStartingNode() {
        ProbeNode root = new ProbeNode("queqiao");
        ProbeNode hidden = new ProbeNode("hidden").listed(false);
        ProbeNode denied = new ProbeNode("denied");
        root.addChild(hidden);
        root.addChild(denied);
        SelectiveContext context = new SelectiveContext();

        hidden.sendCommandTree(context, hidden);

        assertTrue(context.replies.isEmpty(), "隐藏节点作为起始节点也不应输出标题");

        denied.sendCommandTree(context, denied);

        assertTrue(context.replies.isEmpty(), "无权节点作为起始节点也不应输出标题");
    }
}
