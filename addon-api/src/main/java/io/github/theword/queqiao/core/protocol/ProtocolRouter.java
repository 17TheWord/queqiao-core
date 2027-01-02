package io.github.theword.queqiao.core.protocol;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.payload.BasePayload;
import io.github.theword.queqiao.core.response.Response;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 按 api 字段查找并调用 API。由装配方提供实例，构造时建立不可变路由表，可并发分发；API 不得保存请求状态。
 *
 * @since 0.6.11
 */
public class ProtocolRouter {

    private static final Pattern LOG_NAME = Pattern.compile("[a-zA-Z0-9_.:-]{1,96}");
    private final Logger logger;

    /** api 名 → Api 实例（含别名），构造后只读 */
    private final Map<String, Api<?, ?>> apis;
    private final Map<String, String> routeNames;

    /**
     * 构造路由器
     *
     * @param logger 日志实现，不得为 null
     * @param apis   Api 集合，不得为 null；名字为空或重复时抛 {@link IllegalArgumentException}
     */
    public ProtocolRouter(Logger logger, Collection<Api<?, ?>> apis) {
        this.logger = Objects.requireNonNull(logger, "logger");
        Map<String, String> names = new LinkedHashMap<>();
        this.apis = buildApiMap(apis, names);
        this.routeNames = Collections.unmodifiableMap(names);
    }

    /** @return 注册名到主名的只读映射，包含主名自身及别名，不暴露 API 实例 */
    public Map<String, String> registeredRouteNames() {
        return routeNames;
    }

    /**
     * 建立 api 名 → 实例的只读映射
     *
     * <p>名字重复时<b>快速失败</b>，而不是静默覆盖——后者会让"注册了两个同名的 api"
     * 这种装配错误一直潜伏到运行期才以"行为不符合预期"的形式暴露。
     */
    private static Map<String, Api<?, ?>> buildApiMap(Collection<Api<?, ?>> apis, Map<String, String> names) {
        Objects.requireNonNull(apis, "apis");
        Map<String, Api<?, ?>> mutable = new HashMap<>();
        for (Api<?, ?> api : apis) {
            String primary = api.name();
            putUnique(mutable, primary, api);
            names.put(primary, primary);
            for (String alias : api.aliases()) {
                putUnique(mutable, alias, api);
                names.put(alias, primary);
            }
        }
        return Collections.unmodifiableMap(mutable);
    }

    private static void putUnique(Map<String, Api<?, ?>> target, String name, Api<?, ?> api) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("api 名称不能为空：" + api.getClass().getName());
        }
        if (target.containsKey(name)) {
            throw new IllegalArgumentException("重复注册的 api 名称：" + name);
        }
        target.put(name, api);
    }

    /**
     * 分发请求：非法请求 400，API 不存在 404，ProtocolException 使用其状态码，未预期异常 500。
     *
     * @param payload 请求负载，允许为 null
     * @return 响应，永不为 null
     */
    public Response route(BasePayload payload) {
        return route(payload, ProtocolRequestContext.EMPTY);
    }

    /**
     * 路由并处理一个请求（带请求上下文）
     *
     * @param payload 请求负载，允许为 null
     * @param context 请求上下文，可为 null（按空上下文处理）
     * @return 响应，永不为 null
     */
    public Response route(BasePayload payload, ProtocolRequestContext context) {
        boolean debug = logger.isDebugEnabled();
        long started = debug ? System.nanoTime() : 0;
        String requested = payload == null ? null : payload.getApi();
        String primary = routeNames.get(requested);
        Response response;
        String cause = null;
        if (payload == null) {
            response = Response.failed(ProtocolConstants.Status.BAD_REQUEST, ProtocolConstants.Message.PARSE_MESSAGE_FAILED);
        } else if (requested == null || requested.trim().isEmpty()) {
            response = Response.failed(ProtocolConstants.Status.BAD_REQUEST, ProtocolConstants.Message.MISSING_API);
        } else if (primary == null) {
            response = Response.failure(ProtocolError.API_NOT_FOUND);
        } else {
            try {
                response = Response.success(apis.get(primary).execute(payload.getData(), context));
            } catch (ProtocolException e) {
                response = Response.failure(e);
            } catch (Exception e) {
                cause = e.getClass().getSimpleName();
                response = Response.failure(ProtocolError.INTERNAL_ERROR);
            }
        }
        if (payload != null) {
            response.setApi(requested);
            response.setEcho(payload.getEcho());
        }
        record(primary, response, cause, debug, started);
        return response;
    }

    /** 每次分发只记一次。只使用装配时注册的主名，不记录用户提供的路由、正文或异常消息。 */
    private void record(String primary, Response response, String cause, boolean debug, long started) {
        Logger.Level level = Logger.Level.DEBUG;
        if (response.getCode() == ProtocolConstants.Status.INTERNAL_ERROR) {
            level = Logger.Level.ERROR;
        } else if (ProtocolError.SERVICE_UNAVAILABLE.name().equals(response.getErrorCode())) {
            level = Logger.Level.WARN;
        }
        if (!debug && (level == Logger.Level.DEBUG || !logger.isEnabled(level))) return;
        String name = primary != null && LOG_NAME.matcher(primary).matches() ? primary : "-";
        String reason = cause == null ? response.getErrorCode() : cause;
        if (debug) {
            logger.write(level, "API 请求 api={} code={} 原因={} 耗时={}μs",
                    name, response.getCode(), reason == null ? "-" : reason, (System.nanoTime() - started) / 1000);
        } else {
            logger.write(level, "API 请求 api={} code={} 原因={}", name, response.getCode(), reason);
        }
    }
}
