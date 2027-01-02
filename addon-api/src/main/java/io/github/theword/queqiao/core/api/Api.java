package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;
import io.github.theword.queqiao.core.utils.GsonUtils;

/**
 * 协议 API 基类。execute 统一解析负载和映射错误，子类实现 doExecute。实例跨连接和线程复用，不得保存请求状态；依赖通过构造器注入。
 *
 * @param <P> 负载类型
 * @param <R> 返回类型
 */
public abstract class Api<P, R> {

    /**
     * 日志实现
     *
     * <p>基类<b>唯一</b>持有的非负载依赖，由创建方注入。
     * 子类直接使用本字段，<b>不应</b>再自己保存一份。
     */
    protected final Logger logger;

    private final Class<P> payloadType;

    /**
     * @param payloadType 负载类型，不得为 null
     * @param logger      日志实现，不得为 null
     */
    protected Api(Class<P> payloadType, Logger logger) {
        this.payloadType = Objects.requireNonNull(payloadType, "payloadType");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * 协议 {@code api} 字段的主名字，例如 {@code "broadcast"}
     *
     * @return api 名字
     */
    public abstract String name();

    /**
     * 别名
     *
     * <p>
     * 用于"同一操作有多个协议名"的情况，例如 {@code broadcast} 与 {@code send_msg}
     * 由同一个 Api 实例服务。
     *
     * @return 别名集合，默认空集合
     */
    public Set<String> aliases() {
        return Collections.emptySet();
    }

    /**
     * 处理一个请求
     *
     * <p>
     * 模板方法：解析负载 → 委托 {@link #doExecute(Object)}。子类不应覆盖。
     *
     * @param data 原始 JSON 负载，可为 null
     * @return 处理结果
     * @throws ProtocolException 请求不合法或处理失败
     */
    public final R execute(JsonElement data) throws ProtocolException {
        return execute(data, ProtocolRequestContext.EMPTY);
    }

    /**
     * 处理一个请求（带请求上下文）
     *
     * <p>
     * 模板方法：解析负载 → 委托 {@link #doExecute(Object, ProtocolRequestContext)}。
     * 子类不应覆盖。
     *
     * @param data    原始 JSON 负载，可为 null
     * @param context 请求上下文，可为 null（按空上下文处理）
     * @return 处理结果
     * @throws ProtocolException 请求不合法或处理失败
     */
    public final R execute(JsonElement data, ProtocolRequestContext context) throws ProtocolException {
        ProtocolRequestContext effectiveContext = context == null ? ProtocolRequestContext.EMPTY : context;
        if (payloadType == EmptyPayload.class) {
            // 无负载 API 忽略 data，兼容客户端发送空对象或 null。
            return doExecute(payloadType.cast(EmptyPayload.INSTANCE), effectiveContext);
        }
        P payload;
        try {
            payload = GsonUtils.getGson().fromJson(data, payloadType);
        } catch (JsonParseException | IllegalStateException e) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.PARSE_DATA_FAILED, data);
        }
        if (payload == null) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.PARSE_DATA_FAILED, data);
        }
        return doExecute(payload, effectiveContext);
    }

    /**
     * 处理已经解析好的负载
     *
     * @param payload 负载，永不为 null
     * @return 处理结果
     * @throws ProtocolException 处理失败
     */
    protected abstract R doExecute(P payload) throws ProtocolException;

    /**
     * 处理已经解析好的负载（带请求上下文）
     *
     * <p>默认委托给 {@link #doExecute(Object)}，不关心请求来源的子类无需覆盖。
     *
     * @param payload 负载，永不为 null
     * @param context 请求上下文，永不为 null
     * @return 处理结果
     * @throws ProtocolException 处理失败
     */
    protected R doExecute(P payload, ProtocolRequestContext context) throws ProtocolException {
        return doExecute(payload);
    }

    // PlatformResult 统一转换

    /**
     * 取出平台操作的成功数据；失败时抛出由 {@link #mapPlatformResult(PlatformResult)} 映射的协议异常
     *
     * @param result 平台结果，不得为 null
     * @param <T>    数据类型
     * @return 成功数据（可能为 null，{@link Void} 场景）
     * @throws ProtocolException 平台结果非成功时
     */
    protected final <T> T requireSuccess(PlatformResult<T> result) throws ProtocolException {
        if (result.isSuccess()) {
            return result.getData();
        }
        throw mapPlatformResult(result);
    }

    /**
     * 将平台失败结果映射为协议异常：INVALID_ARGUMENT 为 400，UNSUPPORTED 为 503，其余默认 500。子类可覆盖特殊映射，其余交给 super。
     *
     * @param result 平台失败结果，不得为 null
     * @return 对应的协议异常
     */
    protected ProtocolException mapPlatformResult(PlatformResult<?> result) {
        String message = result.getMessage() != null
                ? result.getMessage()
                : result.getCode().name();

        switch (result.getCode()) {
            case INVALID_ARGUMENT:
                return ProtocolException.badRequest(message);
            case UNSUPPORTED:
                return ProtocolException.serviceUnavailable(message, null);
            case FAILED:
            case PLAYER_NOT_FOUND:
            default:
                return ProtocolException.internalError(message);
        }
    }
}
