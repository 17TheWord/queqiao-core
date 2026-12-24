package io.github.theword.queqiao.core.payload;

import java.util.List;

/**
 * 动态命令参数负载
 *
 * <p>协议 {@code register_command} 与持久化文件共用的参数描述。
 *
 * @since 0.9.0
 */
public class ArgumentPayload {

    private String name;
    private String type;
    private Boolean required;
    private List<String> suggestions;

    public ArgumentPayload() {
    }

    public ArgumentPayload(String name, String type, Boolean required, List<String> suggestions) {
        this.name = name;
        this.type = type;
        this.required = required;
        this.suggestions = suggestions;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Boolean getRequired() {
        return required;
    }

    public void setRequired(Boolean required) {
        this.required = required;
    }

    public List<String> getSuggestions() {
        return suggestions;
    }

    public void setSuggestions(List<String> suggestions) {
        this.suggestions = suggestions;
    }
}
