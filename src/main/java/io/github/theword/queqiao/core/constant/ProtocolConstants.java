package io.github.theword.queqiao.core.constant;

public final class ProtocolConstants {
    private ProtocolConstants() {
    }

    public static final class Api {
        public static final String BROADCAST = "broadcast";
        public static final String SEND_MSG = "send_msg";
        public static final String SEND_TITLE = "send_title";
        public static final String SEND_ACTIONBAR = "send_actionbar";
        public static final String SEND_PRIVATE_MSG = "send_private_msg";
        public static final String SEND_COMMAND = "send_command";
        public static final String SEND_RCON_COMMAND = "send_rcon_command";
        public static final String GET_STATUS = "get_status";
        public static final String GET_PLAYER = "get_player";
        public static final String GET_PLAYER_LIST = "get_player_list";
        public static final String GET_WORLD_LIST = "get_world_list";
        public static final String GET_WORLD = "get_world";
        public static final String REGISTER_COMMAND = "register_command";
        public static final String UNREGISTER_COMMAND = "unregister_command";

        private Api() {
        }
    }

    public static final class Message {
        public static final String FAILED = "failed";

        /**
         * 未预期内部异常的对外文案
         *
         * <p>固定的通用文案：不携带异常信息、堆栈、文件路径、URI 或 token。
         * 完整异常只写服务端日志。
         */
        public static final String INTERNAL_ERROR = "服务端内部错误";
        public static final String TITLE_AND_SUBTITLE_EMPTY = "Title and Subtitle cannot both be null";
        public static final String TITLE_DURATION_NEGATIVE = "Title 的 fade_in / stay / fade_out 不能为负数";
        public static final String TITLE_DURATION_TOO_LARGE = "Title 的 fade_in / stay / fade_out 超出允许上限（72000 ticks）";
        public static final String SEND_COMMAND_DISABLED = "send_command 未启用（需在配置中开启 command.enable）";
        public static final String COMMAND_EMPTY = "命令不能为空";
        public static final String PARSE_MESSAGE_FAILED = "解析消息失败";
        public static final String PARSE_DATA_FAILED = "解析请求数据失败";
        public static final String MISSING_API = "请求缺少 api 字段";
        public static final String RCON_COMMAND_EMPTY = "Rcon 命令不能为空";

        /**
         * 查询玩家时既没给昵称也没给 UUID
         *
         * <p>纯空白字符串按"未提供"处理，因此 {@code "   "} 也会命中该文案。
         */
        public static final String PLAYER_QUERY_EMPTY = "nickname 与 uuid 至少要提供一个";
        public static final String WORLD_NAME_EMPTY = "世界名称不能为空";
        public static final String WORLD_NOT_FOUND = "Target world not found.";
        public static final String COMMAND_NAME_EMPTY = "命令名称不能为空";
        public static final String DYNAMIC_COMMAND_CONFLICT = "动态命令名冲突或属于保留名";
        public static final String DYNAMIC_COMMAND_NOT_FOUND = "动态命令不存在";
        public static final String DYNAMIC_COMMAND_UNAVAILABLE = "当前平台无法同步动态命令";

        private Message() {
        }
    }

    public static final class Status {
        /**
         * 请求处理成功
         */
        public static final int SUCCESS = 200;
        public static final int BAD_REQUEST = 400;
        public static final int NOT_FOUND = 404;
        /**
         * 资源冲突（如动态命令名冲突或属于保留名）
         */
        public static final int CONFLICT = 409;
        public static final int INTERNAL_ERROR = 500;
        /**
         * 服务暂不可用（如 Rcon 未启用 / 未连接）
         */
        public static final int SERVICE_UNAVAILABLE = 503;

        private Status() {
        }
    }
}
