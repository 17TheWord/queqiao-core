package io.github.theword.queqiao.core.response;

/** 仅供旧客户端解析历史错误。V2 服务端不再回显命令或底层错误。 */
public class RconCommandError {
    private String command;
    private String error;

    public RconCommandError() {
    }

    public RconCommandError(String command, String error) {
        this.command = command;
        this.error = error;
    }

    public String getCommand() {
        return command;
    }

    public void setCommand(String command) {
        this.command = command;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }
}
