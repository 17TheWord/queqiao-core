package io.github.theword.queqiao.core.response;

import com.google.gson.annotations.SerializedName;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;

/**
 * Response
 *
 * <p>code：返回值
 *
 * <p>message：返回信息
 *
 * <p>data：数据
 *
 * <p>echo：请求的echo，从请求中获取
 */
public class Response {
    private String api;
    private Integer code;

    @SerializedName("post_type")
    private String postType = "response";

    private ResponseEnum status;
    @SerializedName("error_code")
    private String errorCode;
    private String message;
    private Object data = null;
    private String echo;

    public Response() {
    }

    /**
     * 全参构造器
     *
     * @param code    HTTP 风格的返回码或状态码
     * @param status  响应状态枚举
     * @param message 响应信息
     * @param data    响应数据负载
     * @param echo    请求的 echo 值（回声）
     */
    public Response(Integer code, ResponseEnum status, String message, Object data, String echo) {
        this.message = message;
        this.data = data;
        assignCode(code);
        if (status != this.status) throw new IllegalArgumentException("V2 code/status mismatch");
        this.echo = echo;
    }

    public String getApi() {
        return api;
    }

    public void setApi(String api) {
        this.api = api;
    }

    public Integer getCode() {
        return code;
    }

    public void setCode(Integer code) {
        if (!code.equals(this.code)) assignCode(code);
    }

    private void assignCode(int code) {
        this.status = ResponseEnum.forCode(code);
        this.code = code;
        if (code == ProtocolConstants.Status.INTERNAL_ERROR) {
            message = ProtocolConstants.Message.INTERNAL_ERROR;
            data = null;
        }
        ProtocolError error = status == ResponseEnum.SUCCESS ? null : ProtocolError.forCode(code);
        this.errorCode = error == null ? null : error.name();
    }

    public String getPostType() {
        return postType;
    }

    public void setPostType(String postType) {
        this.postType = postType;
    }

    public ResponseEnum getStatus() {
        return status;
    }

    public void setStatus(ResponseEnum status) {
        if (code != null && status != ResponseEnum.forCode(code)) {
            throw new IllegalArgumentException("V2 code/status mismatch");
        }
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Object getData() {
        return data;
    }

    public void setData(Object data) {
        this.data = data;
    }

    public String getEcho() {
        return echo;
    }

    public void setEcho(String echo) {
        this.echo = echo;
    }

    public static Response success(Object data, String echo) {
        return success("success", data, echo);
    }

    public static Response success(String message, Object data, String echo) {
        return new Response(ProtocolConstants.Status.SUCCESS, ResponseEnum.SUCCESS, message, data, echo);
    }

    public static Response failure(ProtocolError error) {
        return new Response(error.getCode(), ResponseEnum.FAILED, error.getMessage(), null, null)
                .withErrorCode(error.name());
    }

    /** 不向调用者暴露内部故障的原因和上下文。 */
    public static Response failure(ProtocolException error) {
        return new Response(error.getCode(), ResponseEnum.FAILED, error.getMessage(), error.getData(), null)
                .withErrorCode(error.getErrorCode());
    }

    private Response withErrorCode(String id) {
        this.errorCode = id;
        return this;
    }

    /** 保留旧三参数 String 重载，第三个参数是 echo。 */
    public static Response failed(int code, String message, String echo) {
        return failed(code, message, null, echo);
    }

    public static Response failed(int code, String message, Object data) {
        return failed(code, message, data, null);
    }

    public static Response failed(int code, String message, Object data, String echo) {
        return new Response(code, ResponseEnum.FAILED, message, data, echo);
    }

    public static Response success() {
        return success(null, null);
    }

    public static Response success(Object data) {
        return success(data, null);
    }

    public static Response successMessage(String message) {
        return success(message, null, null);
    }

    public static Response failed(int code, String message) {
        return failed(code, message, null, null);
    }

    public static Response failed(String message) {
        return failed(ProtocolConstants.Status.INTERNAL_ERROR, message, null, null);
    }
}
