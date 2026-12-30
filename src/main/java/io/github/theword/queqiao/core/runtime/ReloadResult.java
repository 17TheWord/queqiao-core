package io.github.theword.queqiao.core.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Runtime 重载进度消息的只读副本，由调用方负责展示。
 *
 * @since 0.7.0
 */
public final class ReloadResult {

    private final List<String> messages;

    /**
     * @param messages 重载过程中的进度消息，不得为 null（可为空列表）
     */
    public ReloadResult(List<String> messages) {
        this.messages = Collections.unmodifiableList(new ArrayList<>(messages));
    }

    /**
     * @return 重载过程中的进度消息（只读），按发生顺序排列
     */
    public List<String> getMessages() {
        return messages;
    }
}
