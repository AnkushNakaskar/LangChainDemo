package com.langchain.central.service.tool.processors;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Collection;
import lombok.Data;

/**
 * A tool call as a model wrote it into its text answer.
 *
 * <p>The field names are deliberately forgiving, because small models copy whichever convention
 * they were trained on:
 * <pre>
 * {"name": "gitPull", "parameters": {"repositoryName": "demo"}}
 * {"tool": "gitPull", "args": {"repositoryName": "demo"}}
 * {"type": "function", "function": {"name": "gitPull", "arguments": "{\"repositoryName\":\"demo\"}"}}
 * </pre>
 * Unknown fields such as {@code type} or {@code id} are ignored.
 *
 * @author ankush.nakaskar
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TextToolCall {

    @JsonAlias({"tool", "tool_name", "function_name"})
    private String name;

    @JsonAlias({"arguments", "args", "input"})
    private ToolCallArguments parameters;

    /** Present when the call is wrapped, as in {@code {"type":"function","function":{...}}}. */
    private TextToolCall function;

    /** @return the innermost call, unwrapping any {@code function} envelope around it */
    public TextToolCall unwrapped() {
        return isWrapper() ? function.unwrapped() : this;
    }

    /** @return whether this is a call to one of the tools the assistant actually has */
    public boolean isCallToAnyOf(final Collection<String> toolNames) {
        return name != null && !name.isBlank() && toolNames.contains(name);
    }

    public ToolCallArguments arguments() {
        return parameters == null ? ToolCallArguments.none() : parameters;
    }

    private boolean isWrapper() {
        return function != null && function.getName() != null && !function.getName().isBlank();
    }
}
