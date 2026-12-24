package io.github.theword.queqiao.core.payload;

import java.util.List;

/**
 * 动态命令节点负载
 *
 * <p>描述命令树中的普通节点（子命令或根命令节点）。
 *
 * @since 0.9.0
 */
public class CommandNodePayload {

    private String name;
    private String description;
    private List<ArgumentPayload> arguments;
    private List<CommandNodePayload> children;

    public CommandNodePayload() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public List<ArgumentPayload> getArguments() {
        return arguments;
    }

    public void setArguments(List<ArgumentPayload> arguments) {
        this.arguments = arguments;
    }

    public List<CommandNodePayload> getChildren() {
        return children;
    }

    public void setChildren(List<CommandNodePayload> children) {
        this.children = children;
    }
}
