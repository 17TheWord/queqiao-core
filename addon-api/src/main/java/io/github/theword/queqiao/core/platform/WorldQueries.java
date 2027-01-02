package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.event.model.WorldModel;
import java.util.List;

/** 供单世界和世界列表操作共享的世界快照。 */
public interface WorldQueries {
    PlatformResult<List<WorldModel>> getWorlds();
}
