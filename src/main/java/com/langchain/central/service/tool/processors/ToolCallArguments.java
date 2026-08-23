package com.langchain.central.service.tool.processors;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;

/**
 * The argument list of a tool call, held as ordered name/value pairs.
 *
 * <p>Models write arguments in two shapes: inline JSON ({@code "parameters": {"a": 1}}) and, in the
 * OpenAI convention, a JSON encoded string ({@code "arguments": "{\"a\":1}"}). Both are accepted on
 * the way in and normalised to a single representation, so callers only ever deal with a
 * {@link Map} or with {@link #asJson()}.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@EqualsAndHashCode
@JsonDeserialize(using = ToolCallArguments.AnyShapeDeserializer.class)
public final class ToolCallArguments {

    private static final String EMPTY_JSON = "{}";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() { };
    private static final ToolCallArguments NONE = new ToolCallArguments(Map.of());

    private final Map<String, Object> fields;

    private ToolCallArguments(final Map<String, Object> fields) {
        this.fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /** @return the shared empty argument list */
    public static ToolCallArguments none() {
        return NONE;
    }

    public static ToolCallArguments of(final Map<String, Object> fields) {
        return fields == null || fields.isEmpty() ? NONE : new ToolCallArguments(fields);
    }

    /** @param json a JSON object encoded as a string, as OpenAI style tool calls carry it */
    public static ToolCallArguments ofJson(final String json) {
        return tryParse(json).orElse(NONE);
    }

    /**
     * @param json a JSON object encoded as a string
     * @return the arguments, or empty when the text is not a JSON object at all
     */
    public static Optional<ToolCallArguments> tryParse(final String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            final Map<String, Object> fields = MAPPER.readValue(json, FIELDS);
            return fields == null ? Optional.empty() : Optional.of(of(fields));
        } catch (JsonProcessingException e) {
            log.debug("Tool call arguments {} are not a JSON object", json);
            return Optional.empty();
        }
    }

    public Map<String, Object> fields() {
        return fields;
    }

    public boolean isEmpty() {
        return fields.isEmpty();
    }

    /**
     * @return true when at least one field carries an actual value. Empty containers do not count:
     *         a model asked for a tool that takes no arguments still tends to send
     *         {@code {"type":"object","properties":{}}}, which carries nothing.
     */
    public boolean hasValues() {
        return fields.values().stream().anyMatch(ToolCallArguments::isValue);
    }

    private static boolean isValue(final Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Map<?, ?> nested) {
            return nested.values().stream().anyMatch(ToolCallArguments::isValue);
        }
        if (value instanceof Collection<?> items) {
            return items.stream().anyMatch(ToolCallArguments::isValue);
        }
        return !String.valueOf(value).isBlank();
    }

    /** @return the arguments as the JSON object a {@code ToolExecutionRequest} expects */
    public String asJson() {
        if (fields.isEmpty()) {
            return EMPTY_JSON;
        }
        try {
            return MAPPER.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            log.warn("Could not serialise tool call arguments {}", fields, e);
            return EMPTY_JSON;
        }
    }

    @Override
    public String toString() {
        return asJson();
    }

    /** Reads whichever of the two argument shapes the model happened to produce. */
    static final class AnyShapeDeserializer extends JsonDeserializer<ToolCallArguments> {

        @Override
        public ToolCallArguments deserialize(final JsonParser parser,
                                             final DeserializationContext context)
                throws IOException {

            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                return ofJson(parser.getText());
            }
            if (parser.currentToken() == JsonToken.START_OBJECT) {
                return of(parser.readValueAs(FIELDS));
            }
            parser.skipChildren();
            return NONE;
        }
    }
}
