package io.github.theword.queqiao.core.platform;

/** 宿主负责控制台命令的调度及执行边界。 */
public interface ConsoleCommands {
    PlatformResult<Void> executeConsoleCommand(String command);
}
