package io.github.theword.queqiao.core.support;

import io.github.theword.queqiao.core.command.CommandExecutionContext;
import io.github.theword.queqiao.core.event.model.PlayerModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 记录回执、使用固定权限结果并保存原生命令来源的测试替身。
 *
 * @param <NCS> Native Command Source，平台原生命令来源类型
 */
public final class FakeCommandExecutionContext<NCS> extends CommandExecutionContext<NCS> {

    private final boolean permissionGranted;
    private final List<String> replies = Collections.synchronizedList(new ArrayList<>());
    private PlayerModel playerModel;

    /**
     * 构造默认允许全部权限的命令执行上下文
     *
     * @param nativeSource 平台原生命令来源，不得为 null
     */
    public FakeCommandExecutionContext(NCS nativeSource) {
        this(nativeSource, true);
    }

    /**
     * @param nativeSource      平台原生命令来源，不得为 null
     * @param permissionGranted {@link #hasPermission(String)} 的固定返回值
     */
    public FakeCommandExecutionContext(NCS nativeSource, boolean permissionGranted) {
        super(nativeSource);
        this.permissionGranted = permissionGranted;
    }

    @Override
    public void reply(String message) {
        replies.add(message);
    }

    @Override
    public boolean hasPermission(String permission) {
        return permissionGranted;
    }

    @Override
    public PlayerModel getPlayerModel() {
        return playerModel;
    }

    /**
     * 设置本次命令调用的玩家快照
     *
     * @param playerModel 玩家快照；{@code null} 表示非玩家来源
     */
    public void setPlayerModel(PlayerModel playerModel) {
        this.playerModel = playerModel;
    }

    /**
     * @return 收到的全部回执快照
     */
    public List<String> getReplies() {
        synchronized (replies) {
            return new ArrayList<>(replies);
        }
    }

    /**
     * @return 收到的回执条数
     */
    public int getReplyCount() {
        synchronized (replies) {
            return replies.size();
        }
    }

    /**
     * @param fragment 片段
     * @return 是否存在包含该片段的回执
     */
    public boolean hasReplyContaining(String fragment) {
        synchronized (replies) {
            return replies.stream().anyMatch(reply -> reply.contains(fragment));
        }
    }

    /** 清空已记录的回执 */
    public void clearReplies() {
        replies.clear();
    }
}
