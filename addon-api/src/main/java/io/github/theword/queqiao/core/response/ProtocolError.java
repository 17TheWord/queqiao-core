package io.github.theword.queqiao.core.response;

import io.github.theword.queqiao.core.constant.ProtocolConstants.Message;
import io.github.theword.queqiao.core.constant.ProtocolConstants.Status;
import io.github.theword.queqiao.core.platform.PlatformResultCode;

/** V2 内置错误。枚举名是稳定的线协议标识，文案只供人阅读。 */
public enum ProtocolError {
    INVALID_ARGUMENT(Status.BAD_REQUEST, "请求参数不合法"),
    PERMISSION_DENIED(Status.FORBIDDEN, "权限不足"),
    API_NOT_FOUND(Status.NOT_FOUND, "请求的 API 不存在"),
    RESOURCE_NOT_FOUND(Status.NOT_FOUND, "目标资源不存在"),
    PLAYER_NOT_FOUND(Status.NOT_FOUND, "目标玩家不存在"),
    WORLD_NOT_FOUND(Status.NOT_FOUND, Message.WORLD_NOT_FOUND),
    COMMAND_NOT_FOUND(Status.NOT_FOUND, Message.DYNAMIC_COMMAND_NOT_FOUND),
    CONFLICT(Status.CONFLICT, "请求与当前状态冲突"),
    INTERNAL_ERROR(Status.INTERNAL_ERROR, Message.INTERNAL_ERROR),
    API_DISABLED(Status.SERVICE_UNAVAILABLE, "功能未启用"),
    PLATFORM_UNSUPPORTED(Status.SERVICE_UNAVAILABLE, "当前平台不支持该功能"),
    SERVICE_UNAVAILABLE(Status.SERVICE_UNAVAILABLE, "服务暂不可用");

    private final int code;
    private final String message;

    ProtocolError(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() { return code; }
    public String getMessage() { return message; }

    /** 只映射失败类别。平台提供的诊断文本不能直接对外发送。 */
    public static ProtocolError fromPlatform(PlatformResultCode result) {
        switch (result) {
            case INVALID_ARGUMENT: return INVALID_ARGUMENT;
            case PERMISSION_DENIED: return PERMISSION_DENIED;
            case PLAYER_NOT_FOUND: return PLAYER_NOT_FOUND;
            case CONFLICT: return CONFLICT;
            case DISABLED: return API_DISABLED;
            case UNSUPPORTED: return PLATFORM_UNSUPPORTED;
            case UNAVAILABLE: return SERVICE_UNAVAILABLE;
            case FAILED: return INTERNAL_ERROR;
            default: throw new IllegalArgumentException("Expected platform failure");
        }
    }

    /** 旧整数入口只按状态码分类，未约定的 4xx/5xx 没有默认标识。 */
    public static ProtocolError forCode(int code) {
        switch (code) {
            case Status.BAD_REQUEST: return INVALID_ARGUMENT;
            case Status.FORBIDDEN: return PERMISSION_DENIED;
            case Status.NOT_FOUND: return RESOURCE_NOT_FOUND;
            case Status.CONFLICT: return CONFLICT;
            case Status.INTERNAL_ERROR: return INTERNAL_ERROR;
            case Status.SERVICE_UNAVAILABLE: return SERVICE_UNAVAILABLE;
            default:
                if (code >= 400 && code < 600) return null;
                throw new IllegalArgumentException("Invalid error status: " + code);
        }
    }
}
