package com.langchain.central.service.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Recovers a tool call that a model wrote into its plain text answer instead of into the
 * {@code tool_calls} field of the response.
 *
 * <p>Small models are inconsistent about this: the same model may emit a proper tool call for one
 * assistant and, for another, answer with the literal text
 * {@code {"type":"function","name":"gitPull","parameters":{...}}}. When that happens langchain4j has
 * nothing to execute, so the tool silently never runs and the raw JSON is returned to the caller.
 * This parser detects that shape so the call can still be honoured.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TextToolCallParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Keys a model may put the tool name under. */
    private static final List<String> NAME_KEYS = List.of("name", "tool", "function_name");

    /** Keys a model may put the arguments under. */
    private static final List<String> ARGUMENT_KEYS =
            List.of("parameters", "arguments", "args", "input");

    /**
     * @param text      the assistant's textual answer
     * @param toolNames tool names that are actually registered for this assistant
     * @return the recovered request, or {@code null} when the text is a normal answer
     */
    public static ToolExecutionRequest parse(final String text, final Collection<String> toolNames) {
        final String json = extractJson(text);
        if (json == null || toolNames.isEmpty()) {
            return null;
        }
        try {
            final JsonNode root = MAPPER.readTree(json);
            final JsonNode call = root.isArray() && !root.isEmpty() ? root.get(0) : root;
            if (!call.isObject()) {
                return null;
            }

            // some models nest the whole call under "function"
            final JsonNode body = call.has("function") && call.get("function").isObject()
                    ? call.get("function")
                    : call;

            final String name = firstTextValue(body, NAME_KEYS);
            if (name == null || !toolNames.contains(name)) {
                return null;
            }

            final JsonNode arguments = firstNode(body, ARGUMENT_KEYS);
            final String rawArguments = arguments == null
                    ? "{}"
                    : (arguments.isTextual() ? arguments.asText() : arguments.toString());

            log.info("Recovered tool call {} that the model wrote as text", name);
            return ToolExecutionRequest.builder()
                    .id(UUID.randomUUID().toString())
                    .name(name)
                    .arguments(rawArguments)
                    .build();
        } catch (Exception e) {
            log.debug("Text answer is not a tool call: {}", text, e);
            return null;
        }
    }

    /**
     * Pulls the outermost JSON value out of the answer, tolerating prose around it and appending
     * the closing brackets small models routinely truncate.
     */
    private static String extractJson(final String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        final String trimmed = text.strip();
        final int start = indexOfFirst(trimmed, '{', '[');
        if (start < 0) {
            return null;
        }

        final Deque<Character> open = new ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;

        for (int i = start; i < trimmed.length(); i++) {
            final char c = trimmed.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{' -> open.push('}');
                case '[' -> open.push(']');
                case '}', ']' -> {
                    if (!open.isEmpty()) {
                        open.pop();
                    }
                    if (open.isEmpty()) {
                        return trimmed.substring(start, i + 1);
                    }
                }
                default -> { }
            }
        }

        final StringBuilder json = new StringBuilder(trimmed.substring(start));
        if (inString) {
            json.append('"');
        }
        open.forEach(json::append);
        return json.toString();
    }

    private static int indexOfFirst(final String text, final char first, final char second) {
        final int a = text.indexOf(first);
        final int b = text.indexOf(second);
        if (a < 0) {
            return b;
        }
        return b < 0 ? a : Math.min(a, b);
    }

    private static String firstTextValue(final JsonNode node, final List<String> keys) {
        for (final String key : keys) {
            final JsonNode value = node.get(key);
            if (value != null && value.isTextual() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return null;
    }

    private static JsonNode firstNode(final JsonNode node, final List<String> keys) {
        for (final String key : keys) {
            final JsonNode value = node.get(key);
            if (value != null && !value.isNull()) {
                return value;
            }
        }
        return null;
    }
}
