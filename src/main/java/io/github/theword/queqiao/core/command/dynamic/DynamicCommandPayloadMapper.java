package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import io.github.theword.queqiao.core.payload.ArgumentPayload;
import io.github.theword.queqiao.core.payload.CommandNodePayload;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 动态命令负载与领域对象转换
 *
 * <p>协议请求与持久化文件共用 {@link RegisterCommandPayload} 结构；本类负责在负载与
 * {@link DynamicCommandDefinition} 之间转换，并在转换时完成全部结构校验。
 *
 * @since 0.9.0
 */
public final class DynamicCommandPayloadMapper {

    private DynamicCommandPayloadMapper() {
    }

    /**
     * 把注册负载转换为命令定义
     *
     * @param payload 注册负载，不得为 null
     * @return 命令定义
     * @throws IllegalArgumentException 负载不合法时
     */
    public static DynamicCommandDefinition toDefinition(RegisterCommandPayload payload) {
        if (payload == null) {
            throw new IllegalArgumentException("注册负载不能为 null");
        }
        CommandLifecycle lifecycle = CommandLifecycle.fromString(payload.getLifecycle());
        DynamicCommandNode root = toNode(payload, 1);
        boolean listed = payload.getListed() == null || payload.getListed();
        boolean requiresPermission = payload.getRequiresPermission() != null
                && payload.getRequiresPermission();
        return DynamicCommandDefinition.of(root, listed, requiresPermission, lifecycle);
    }

    /**
     * 把命令定义转换为持久化 / 协议可序列化负载
     *
     * @param definition 命令定义，不得为 null
     * @return 注册负载
     */
    public static RegisterCommandPayload toPayload(DynamicCommandDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("命令定义不能为 null");
        }
        RegisterCommandPayload payload = new RegisterCommandPayload();
        fillNode(payload, definition.getRoot());
        payload.setListed(definition.isListed());
        payload.setRequiresPermission(definition.isRequiresPermission());
        payload.setLifecycle(definition.getLifecycle().name().toLowerCase(Locale.ROOT));
        return payload;
    }

    private static DynamicCommandNode toNode(CommandNodePayload payload, int depth) {
        if (depth > DynamicCommandDefinition.MAX_DEPTH + 1) {
            throw new IllegalArgumentException(
                    "命令嵌套层级过深（根节点以下最多 " + DynamicCommandDefinition.MAX_DEPTH + " 层）");
        }
        List<ArgumentSpec> arguments = toArguments(payload.getArguments());
        List<DynamicCommandNode> children = new ArrayList<>();
        if (payload.getChildren() != null) {
            for (CommandNodePayload child : payload.getChildren()) {
                if (child == null) {
                    throw new IllegalArgumentException("子命令不能包含 null");
                }
                children.add(toNode(child, depth + 1));
            }
        }
        return DynamicCommandNode.of(payload.getName(), payload.getDescription(), arguments, children);
    }

    private static List<ArgumentSpec> toArguments(List<ArgumentPayload> payloads) {
        if (payloads == null || payloads.isEmpty()) {
            return Collections.emptyList();
        }
        List<ArgumentSpec> arguments = new ArrayList<>(payloads.size());
        for (ArgumentPayload payload : payloads) {
            if (payload == null) {
                throw new IllegalArgumentException("参数声明不能包含 null");
            }
            ArgumentType type = parseType(payload.getType());
            if (payload.getRequired() != null && !payload.getRequired()) {
                throw new IllegalArgumentException("动态命令暂不支持可选参数：" + payload.getName());
            }
            List<String> suggestions = payload.getSuggestions() == null
                    ? Collections.<String>emptyList()
                    : payload.getSuggestions();
            arguments.add(ArgumentSpec.required(payload.getName(), type, suggestions));
        }
        return arguments;
    }

    private static ArgumentType parseType(String rawType) {
        if (rawType == null || rawType.trim().isEmpty()) {
            throw new IllegalArgumentException("参数类型不能为空");
        }
        String normalized = rawType.trim().toUpperCase(Locale.ROOT);
        for (ArgumentType type : ArgumentType.values()) {
            if (type.name().equals(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("未知参数类型：" + rawType);
    }

    private static void fillNode(CommandNodePayload target, DynamicCommandNode source) {
        target.setName(source.getName());
        target.setDescription(source.getDescription());
        List<ArgumentPayload> arguments = new ArrayList<>();
        for (ArgumentSpec spec : source.getArguments()) {
            arguments.add(new ArgumentPayload(
                    spec.getName(),
                    spec.getType().name(),
                    spec.isRequired(),
                    new ArrayList<>(spec.getSuggestions())));
        }
        target.setArguments(arguments.isEmpty() ? null : arguments);
        List<CommandNodePayload> children = new ArrayList<>();
        for (DynamicCommandNode child : source.getChildren()) {
            CommandNodePayload childPayload = new CommandNodePayload();
            fillNode(childPayload, child);
            children.add(childPayload);
        }
        target.setChildren(children.isEmpty() ? null : children);
    }
}
