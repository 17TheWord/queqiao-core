package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 只在所属 Runtime 的生命周期锁内修改。连接回调只遍历启动前就已固定的清单。 */
final class RuntimeLifecycle {
    private final List<RuntimeService> services = new ArrayList<>();
    private int entered;

    void add(RuntimeService service) {
        services.add(service);
    }

    void start() {
        while (entered < services.size()) {
            // 先记账，部分启动后抛异常也必须清理。
            services.get(entered++).start();
        }
    }

    void reload() {
        Throwable first = null;
        for (RuntimeService service : services) {
            try {
                service.reload();
            } catch (RuntimeException | Error failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof Error) throw (Error) first;
        if (first != null) throw (RuntimeException) first;
    }

    void connectionClosed(String id, Logger logger) {
        for (RuntimeService service : services) {
            try {
                service.onConnectionClosed(id);
            } catch (RuntimeException e) {
                logger.warn("连接清理失败：{} ({})", service.getClass().getName(), e.getClass().getSimpleName());
            }
        }
    }

    List<String> stop(Logger logger, Throwable startupFailure) {
        List<String> failures = new ArrayList<>();
        while (entered > 0) {
            RuntimeService service = services.get(--entered);
            try {
                service.stop();
            } catch (RuntimeException | Error error) {
                if (startupFailure != null && error != startupFailure) startupFailure.addSuppressed(error);
                String detail = service.getClass().getName() + ": " + error;
                failures.add(detail);
                logger.error("关闭资源失败：{} ({})", service.getClass().getName(), error.getClass().getSimpleName());
            }
        }
        return Collections.unmodifiableList(failures);
    }
}
