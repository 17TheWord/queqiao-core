package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.model.PlayerSummaryModel;
import java.util.List;

/** 通过平台快照查询玩家，不暴露原生玩家对象。 */
public interface PlayerQueries {
    PlatformResult<PlayerModel> findPlayerModel(String name, String uuid);
    List<PlayerSummaryModel> getPlayerSummaries();
}
