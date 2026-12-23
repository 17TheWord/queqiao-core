package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.support.FakeCommandExecutionContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        private List<ArgumentSpec> arguments = Collections.emptyList();
        private final List<String> executions = new ArrayList<>();
        private final boolean throwing;

        private ProbeNode(String name) {
            this(name, false);
        }

        private ProbeNode(String name, boolean throwing) {
            super(LOGGER);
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

        private ProbeNode arguments(ArgumentSpec... specs) {
            this.arguments = Arrays.asList(specs);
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
        public List<ArgumentSpec> getArguments() {
            return arguments;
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
     * 按权限集合判定的测试上下文；未授权时直接返回 false，不抛异常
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

    // ------------------------------------------------------------------
    // 默认值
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
        ProbeNode child = new ProbeNode("callback")
                .arguments(
                        ArgumentSpec.required("token", ArgumentType.WORD),
                        ArgumentSpec.optional("note", ArgumentType.GREEDY_STRING));
        parent.addChild(child);

        assertEquals("/queqiao callback <token> [note...]", child.getUsage());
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
    @DisplayName("静默节点异常：不输出错误提示但返回失败并写日志")
    void silentNodeSuppressesErrorReply() {
        ProbeNode node = new ProbeNode("boom", true).silent(true);
        FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(new Object(), true);

        int signal = node.execute(context, Collections.<String>emptyList());

        assertEquals(CommandConstant.FAIL_SIGNAL, signal);
        assertTrue(context.getReplies().isEmpty(), "静默节点异常时不应输出通用错误提示");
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
}
