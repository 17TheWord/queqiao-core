package io.github.theword.queqiao.core.utils;

import io.github.theword.queqiao.core.constant.BaseConstant;

/** 不依赖 Runtime 的通用工具。需要 Runtime 配置或日志时使用 RuntimeUtils。 */
public class Tool {

    /**
     * 按旧前缀规则过滤登录、注册与鹊桥命令；返回空串表示忽略，否则返回去除前导斜杠的命令。
     *
     * @param command 命令
     * @return 忽略的命令返回空串，否则返回移除前导斜杠的文本
     * @deprecated 0.4.2，请使用 {@code RuntimeUtils.isIgnoredCommand(String)} 代替
     */
    @Deprecated
    public static String isRegisterOrLoginCommand(String command) {
        if (command.startsWith("/")) command = command.substring(1);
        if (command.startsWith("l ") || command.startsWith("login ") || command.startsWith("register ") || command.startsWith("reg ") || command.startsWith(BaseConstant.COMMAND_HEADER + " "))
            return "";
        return command;
    }

    /**
     * 按顺序替换 {} 占位符，缺少参数时保留占位符，多余参数忽略，null 输出字符串 "null"。Minecraft 翻译模板使用 String.format。
     *
     * @param template 模板，允许为 null
     * @param args     替换参数
     * @return 替换后的文本
     */
    public static String format(String template, Object... args) {
        if (template == null) {
            return "null";
        }
        if (args == null || args.length == 0 || !template.contains("{}")) {
            return template;
        }

        StringBuilder builder = new StringBuilder(template.length() + 32);
        int cursor = 0;
        int argIndex = 0;
        while (argIndex < args.length) {
            int placeholder = template.indexOf("{}", cursor);
            if (placeholder < 0) {
                break;
            }
            builder.append(template, cursor, placeholder);
            builder.append(args[argIndex++]);
            cursor = placeholder + 2;
        }
        builder.append(template, cursor, template.length());
        return builder.toString();
    }
}
