package com.langchain.central.service.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Repairs tool arguments produced by small models.
 *
 * <p>Instead of a plain arguments object such as {@code {"movieTitle":"Inception"}}, small models
 * frequently echo part of the JSON Schema they were shown, for example
 * {@code {"type":"object","required":["movieTitle"],"properties":{"movieTitle":"Inception"}}} or
 * {@code {"name":"gitPull","parameters":{"repositoryName":"demo"}}}. The real value is present but
 * nested, so binding by parameter name yields {@code null} and the tool call is wasted.
 *
 * <p>This unwraps those envelopes and drops schema fragments that carry no value.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolArgumentSanitizer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Wrapper keys a model may nest the real arguments under. */
    private static final List<String> WRAPPER_KEYS = List.of("parameters", "properties", "arguments");

    /** Schema bookkeeping that is never a tool parameter. */
    private static final Set<String> SCHEMA_KEYS =
            Set.of("type", "required", "name", "description", "$schema", "additionalProperties",
                    "title", "function");

    /**
     * @param arguments raw JSON arguments from the model
     * @return equivalent JSON with schema envelopes removed, or the input when nothing needed fixing
     */
    public static String sanitize(final String arguments) {
        log.info("sanitize arguments: {}", arguments);
        if (arguments == null || arguments.isBlank()) {
            return arguments;
        }
        try {
            final JsonNode root = MAPPER.readTree(arguments);
            if (!root.isObject()) {
                return arguments;
            }

            final ObjectNode unwrapped = unwrap((ObjectNode) root, 0);
            final ObjectNode cleaned = MAPPER.createObjectNode();
            unwrapped.fields().forEachRemaining(entry -> {
                if (!isSchemaNoise(entry.getKey(), entry.getValue())) {
                    cleaned.set(entry.getKey(), entry.getValue());
                }
            });

            final String result = MAPPER.writeValueAsString(cleaned);
            if (!result.equals(arguments)) {
                log.debug("Rewrote tool arguments {} as {}", arguments, result);
            }
            return result;
        } catch (Exception e) {
            log.debug("Could not sanitize tool arguments {}", arguments, e);
            return arguments;
        }
    }

    /** Descends through wrapper keys until the node holding the real arguments is reached. */
    private static ObjectNode unwrap(final ObjectNode node, final int depth) {
        if (depth >= 5) {
            return node;
        }
        for (final String wrapperKey : WRAPPER_KEYS) {
            final JsonNode nested = node.get(wrapperKey);
            if (nested != null && nested.isObject() && hasUsableValue((ObjectNode) nested)) {
                return unwrap((ObjectNode) nested, depth + 1);
            }
        }
        return node;
    }

    /** True when the node carries at least one entry that is an actual value rather than schema. */
    private static boolean hasUsableValue(final ObjectNode node) {
        final var fields = node.fields();
        while (fields.hasNext()) {
            final var entry = fields.next();
            if (!isSchemaNoise(entry.getKey(), entry.getValue())) {
                return true;
            }
            if (entry.getValue().isObject() && WRAPPER_KEYS.contains(entry.getKey())) {
                return true;
            }
        }
        return false;
    }

    /**
     * A field is noise when it is schema bookkeeping, or when its value is a schema description
     * such as {@code {"description":"...","type":"string"}} rather than a real value.
     */
    private static boolean isSchemaNoise(final String key, final JsonNode value) {
        if (SCHEMA_KEYS.contains(key)) {
            return true;
        }
        return value.isObject() && (value.has("description") || value.has("type"))
                && !value.has("value");
    }
}
