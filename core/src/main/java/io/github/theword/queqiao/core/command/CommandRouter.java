package io.github.theword.queqiao.core.command;


import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.runtime.ReloadResult;
import io.github.theword.queqiao.core.utils.WebsocketManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 按预切分参数在命令树中路由执行和补全，权限与回执由 CommandExecutionContext 提供。允许装配期注册，首次派发前冻结树。
 *
 * @param <NCS> Native Command Source，平台原生命令来源类型
 */
public class CommandRouter<NCS> {

    private final RootCommand<NCS> rootCommand;

    /**
     * 构造使用空事件发布器的路由器（callback 不发布事件）。依赖需已就绪；启动前建树使用 Runtime 的延迟命令树。
     *
     * @param logger           日志实现，不得为 null
     * @param config           配置运行时状态，不得为 null
     * @param websocketManager WebSocket 管理器（须在 Runtime.start() 之后获取），不得为 null
     * @param reloadAction     触发 Runtime 重载的动作，返回重载结果，不得为 null
     */
    public CommandRouter(
            Logger logger,
            Config config,
            WebsocketManager websocketManager,
            Supplier<ReloadResult> reloadAction) {
        this(logger, config, websocketManager, reloadAction, event -> {
        });
    }

    /**
     * 构造带事件发布器的命令路由
     *
     * @param logger           日志实现，不得为 null
     * @param config           配置运行时状态，不得为 null
     * @param websocketManager WebSocket 管理器（须在 Runtime.start() 之后获取），不得为 null
     * @param reloadAction     触发 Runtime 重载的动作，返回重载结果，不得为 null
     * @param eventPublisher   事件发布器，不得为 null；供隐藏 callback 命令发布回调事件
     */
    public CommandRouter(
            Logger logger,
            Config config,
            WebsocketManager websocketManager,
            Supplier<ReloadResult> reloadAction,
            Consumer<BaseEvent> eventPublisher) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(
                websocketManager, "websocketManager 不能为 null：本构造器要求 Runtime 已启动");
        Objects.requireNonNull(eventPublisher, "eventPublisher");
        this.rootCommand = new RootCommand<>(
                logger, () -> config, () -> websocketManager, reloadAction, eventPublisher);
    }

    /**
     * 获取根命令节点
     *
     * <p>平台适配器用它把 Core 命令树映射到平台自己的命令 API；
     * 也可在 dispatch 开始前用它注册第三方命令。
     *
     * @return 根命令节点
     */
    public RootCommand<NCS> getRootCommand() {
        return rootCommand;
    }

    /**
     * 执行命令
     *
     * <p>首次调用会自动冻结命令树结构（见类级注册生命周期）。
     *
     * @param context 命令执行上下文，不得为 null
     * @param args    已切分的命令参数，不得为 null（无参数传空数组）
     * @return 执行信号
     * @throws NullPointerException context 或 args 为 null
     */
    public int execute(CommandExecutionContext<NCS> context, String[] args) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(args, "args");

        // 幂等：首次调用冻结整棵树，之后为 O(1) 早退
        rootCommand.freeze();

        if (args.length == 0) {
            return rootCommand.execute(context, new ArrayList<>());
        }

        CommandNode<NCS> current = rootCommand;
        int index = 0;

        // 尝试逐层向下查找匹配的子命令
        while (index < args.length) {
            String arg = args[index];
            CommandNode<NCS> next = null;

            for (CommandNode<NCS> child : current.getChildren()) {
                if (child.getName().equalsIgnoreCase(arg)) {
                    next = child;
                    break;
                }
            }

            if (next != null) {
                current = next;
                index++;
            } else {
                // 找不到匹配的子命令，停止查找
                break;
            }
        }

        // 剩余参数交给匹配到的最终命令节点。
        List<String> remainingArgs = new ArrayList<>();
        if (index < args.length) {
            remainingArgs.addAll(Arrays.asList(args).subList(index, args.length));
        }

        return current.execute(context, remainingArgs);
    }

    /**
     * Tab 补全
     *
     * <p>首次调用会自动冻结命令树结构（见类级注册生命周期）。
     *
     * @param context 命令执行上下文，不得为 null
     * @param args    已切分的命令参数，不得为 null
     * @return 补全候选列表；路径中断时返回空列表
     * @throws NullPointerException context 或 args 为 null
     */
    public List<String> tabComplete(CommandExecutionContext<NCS> context, String[] args) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(args, "args");

        rootCommand.freeze();

        if (args.length == 0) {
            return Collections.emptyList();
        }

        CommandNode<NCS> current = rootCommand;
        // 遍历到倒数第二个参数，找到“当前正在输入的参数”的父命令
        for (int i = 0; i < args.length - 1; i++) {
            String arg = args[i];
            boolean found = false;
            for (CommandNode<NCS> child : current.getChildren()) {
                if (child.getName().equalsIgnoreCase(arg)) {
                    if (!child.isListed()) {
                        // 未列出节点的子树不参与补全
                        return Collections.emptyList();
                    }
                    if (child.requiresPermission() && !context.hasPermission(child.getPermissionNode())) {
                        // 无权限的中间节点不可继续补全其子树
                        return Collections.emptyList();
                    }
                    current = child;
                    found = true;
                    break;
                }
            }
            if (!found) {
                // 路径中断，无法补全
                return Collections.emptyList();
            }
        }

        // 最后一个参数是用户正在输入的内容
        String lastArg = args[args.length - 1].toLowerCase(Locale.ROOT);

        // 返回匹配前缀的子命令名称，并过滤隐藏与无权限的命令
        return current.getChildren().stream()
                .filter(CommandNode::isListed)
                .filter(child -> !child.requiresPermission()
                        || context.hasPermission(child.getPermissionNode()))
                .map(CommandNode<NCS>::getName)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(lastArg))
                .collect(Collectors.toList());
    }
}
