package io.github.theword.queqiao.core.protocol;

import io.github.theword.queqiao.core.exception.rcon.RconException;

/**
 * 由 Runtime 提供的 RCON 命令执行接口，使协议层不依赖客户端实现。
 *
 * @since 0.6.11
 */
@FunctionalInterface
public interface RconCommandExecutor {

    /**
     * 执行一条 RCON 命令
     *
     * @param command 命令内容
     * @return 命令执行结果
     * @throws RconException 未启用、未连接或执行失败
     */
    String execute(String command) throws RconException;
}
