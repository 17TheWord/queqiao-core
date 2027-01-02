package io.github.theword.queqiao.core.platform;

import java.nio.file.Path;

/** Runtime 必需的宿主信息。一个实例使用稳定、独立的数据目录。 */
public interface PlatformMetadata {
    String getServerType();
    String getServerVersion();
    Path getDataDirectory();
}
