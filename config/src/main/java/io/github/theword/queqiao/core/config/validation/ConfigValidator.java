package io.github.theword.queqiao.core.config.validation;

import io.github.theword.queqiao.core.exception.config.ConfigValidationException;

/**
 * 配置项的独立取值校验契约。
 *
 * @param <T> 目标类型
 * @since 0.6.12
 */
public interface ConfigValidator<T> {

    /**
     * 校验配置值
     *
     * @param path  配置路径（用于报错）
     * @param value 已解析的值
     * @throws ConfigValidationException 校验不通过
     */
    void validate(String path, T value);
}
