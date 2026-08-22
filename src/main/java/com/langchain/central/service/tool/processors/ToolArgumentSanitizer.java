package com.langchain.central.service.tool.processors;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * nested, or filed under a schema keyword, so binding by parameter name yields {@code null} and the
 * tool call is wasted.
 *
 * <p>Repair runs in three steps over the {@link ToolCallArguments} name/value pairs:
 * <ol>
 *   <li>{@link #unwrap} descends through wrapper keys to the map holding the real arguments,</li>
 *   <li>{@link #withoutSchemaNoise} drops entries that are schema bookkeeping,</li>
 *   <li>{@link #bindToParameters} keys whatever survived by the tool's real parameter names.</li>
 * </ol>
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolArgumentSanitizer {

    /** Wrapper keys a model may nest the real arguments under. */
    private static final List<String> WRAPPER_KEYS = List.of("parameters", "properties", "arguments");

    /** Schema bookkeeping that is never a tool parameter. */
    private static final Set<String> SCHEMA_KEYS =
            Set.of("type", "required", "name", "description", "$schema", "additionalProperties",
                    "title", "function");

    /** Keys that mark a nested map as a parameter's schema rather than as its value. */
    private static final Set<String> SCHEMA_MARKERS = Set.of("description", "type");

    /** Key that makes a nested map a real value even though it carries a schema marker. */
    private static final String VALUE_KEY = "value";

    private static final int MAX_UNWRAP_DEPTH = 5;

    /**
     * @param argumentsJson raw JSON arguments from the model
     * @return equivalent JSON with schema envelopes removed, or the input when nothing needed fixing
     */
    public static String sanitize(final String argumentsJson) {
        return sanitize(argumentsJson, List.of());
    }

    /**
     * @param argumentsJson  raw JSON arguments from the model
     * @param parameterNames the tool's declared parameter names, in declaration order
     * @return equivalent JSON keyed by the tool's real parameter names, or the input when it is not
     *         a JSON object and therefore nothing can be repaired
     */
    public static String sanitize(final String argumentsJson, final List<String> parameterNames) {
        final Optional<ToolCallArguments> arguments = ToolCallArguments.tryParse(argumentsJson);
        if (arguments.isEmpty()) {
            return argumentsJson;
        }

        final String repaired = repair(arguments.get(), parameterNames).asJson();
        if (!repaired.equals(argumentsJson)) {
            log.debug("Rewrote tool arguments {} as {}", argumentsJson, repaired);
        }
        return repaired;
    }

    private static ToolCallArguments repair(final ToolCallArguments arguments,
                                            final List<String> parameterNames) {
        final Map<String, Object> supplied = arguments.fields();
        final Map<String, Object> cleaned = withoutSchemaNoise(unwrap(supplied, 0));

        return bindToParameters(supplied, cleaned, parameterNames);
    }

    /** Descends through wrapper keys until the map holding the real arguments is reached. */
    private static Map<String, Object> unwrap(final Map<String, Object> fields, final int depth) {
        if (depth >= MAX_UNWRAP_DEPTH) {
            return fields;
        }
        for (final String wrapperKey : WRAPPER_KEYS) {
            final Optional<Map<String, Object>> nested = asObject(fields.get(wrapperKey));
            if (nested.filter(ToolArgumentSanitizer::hasUsableValue).isPresent()) {
                return unwrap(nested.get(), depth + 1);
            }
        }
        return fields;
    }

    private static Map<String, Object> withoutSchemaNoise(final Map<String, Object> fields) {
        final Map<String, Object> cleaned = new LinkedHashMap<>();
        fields.forEach((key, value) -> {
            if (!isSchemaNoise(key, value)) {
                cleaned.put(key, value);
            }
        });
        return cleaned;
    }

    /**
     * Keys the surviving values by the tool's real parameter names.
     *
     * <p>A model may hand back the right value under the wrong key, for example
     * {@code {"type":"function","properties":"Inception"}} for a {@code movieTitle} parameter.
     * Binding by name then yields {@code null} and the tool call is wasted, so when no cleaned key
     * matches a parameter the plain values are assigned to the parameters positionally.
     */
    private static ToolCallArguments bindToParameters(final Map<String, Object> supplied,
                                                      final Map<String, Object> cleaned,
                                                      final List<String> parameterNames) {
        if (parameterNames.isEmpty() || parameterNames.stream().anyMatch(cleaned::containsKey)) {
            return ToolCallArguments.of(cleaned);
        }

        final List<Object> values = plainValuesOf(cleaned);
        final List<Object> candidates = values.isEmpty() ? plainValuesOf(supplied) : values;
        if (candidates.isEmpty()) {
            return ToolCallArguments.of(cleaned);
        }

        final Map<String, Object> bound = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(parameterNames.size(), candidates.size()); i++) {
            bound.put(parameterNames.get(i), candidates.get(i));
        }
        return ToolCallArguments.of(bound.isEmpty() ? cleaned : bound);
    }

    /** @return the plain values reachable from the arguments, in document order */
    private static List<Object> plainValuesOf(final Map<String, Object> fields) {
        final List<Object> values = new ArrayList<>();
        collectPlainValues(fields, values);
        return values;
    }

    /** Walks the arguments depth first, keeping scalars and skipping anything that is schema. */
    private static void collectPlainValues(final Object value, final List<Object> values) {
        if (value == null) {
            return;
        }

        final Optional<Map<String, Object>> object = asObject(value);
        if (object.isPresent()) {
            object.get().forEach((key, nested) -> {
                if (!isSchemaNoise(key, nested)) {
                    collectPlainValues(nested, values);
                }
            });
            return;
        }
        if (value instanceof Collection<?> items) {
            items.forEach(item -> collectPlainValues(item, values));
            return;
        }
        if (!String.valueOf(value).isBlank()) {
            values.add(value);
        }
    }

    /** True when the map holds at least one entry that is an actual value rather than schema. */
    private static boolean hasUsableValue(final Map<String, Object> fields) {
        return fields.entrySet().stream().anyMatch(entry ->
                !isSchemaNoise(entry.getKey(), entry.getValue())
                        || isNestedWrapper(entry.getKey(), entry.getValue()));
    }

    private static boolean isNestedWrapper(final String key, final Object value) {
        return WRAPPER_KEYS.contains(key) && asObject(value).isPresent();
    }

    /**
     * A field is noise when it is schema bookkeeping, or when its value is a parameter's schema
     * such as {@code {"description":"...","type":"string"}} rather than a real value.
     */
    private static boolean isSchemaNoise(final String key, final Object value) {
        return SCHEMA_KEYS.contains(key)
                || asObject(value).filter(ToolArgumentSanitizer::isParameterSchema).isPresent();
    }

    private static boolean isParameterSchema(final Map<String, Object> fields) {
        return SCHEMA_MARKERS.stream().anyMatch(fields::containsKey) && !fields.containsKey(VALUE_KEY);
    }

    /**
     * @return the value as a JSON object, or empty when it is a scalar or an array. Jackson always
     *         reads JSON objects as {@code Map} with {@code String} keys, so the cast is safe.
     */
    @SuppressWarnings("unchecked")
    private static Optional<Map<String, Object>> asObject(final Object value) {
        return value instanceof Map<?, ?> map
                ? Optional.of((Map<String, Object>) map)
                : Optional.empty();
    }
}
