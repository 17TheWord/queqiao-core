package io.github.theword.queqiao.core.response;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.response.ResponseException;

public enum ResponseEnum {
    SUCCESS, FAILED;

    public String getValue() {
        return name();
    }

    static ResponseEnum forCode(int code) {
        if (code == ProtocolConstants.Status.SUCCESS) return SUCCESS;
        if (code >= 400 && code < 600) return FAILED;
        throw new IllegalArgumentException("Invalid V2 status: " + code);
    }

    public static ResponseEnum fromString(String value) throws ResponseException {
        for (ResponseEnum response : ResponseEnum.values()) {
            if (response.name().equalsIgnoreCase(value)) {
                return response;
            }
        }
        throw ResponseException.unknownValue(value);
    }
}
