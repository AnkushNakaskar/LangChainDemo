package com.langchain.central.service.tool.processors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.google.inject.Singleton;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

/**
 * Recovers a tool call that a model wrote into its plain text answer instead of into the
 * {@code tool_calls} field of the response.
 *
 * <p>Small models are inconsistent about this: the same model may emit a proper tool call for one
 * assistant and, for another, answer with the literal text
 * {@code {"type":"function","name":"gitPull","parameters":{...}}}. When that happens langchain4j has
 * nothing to execute, so the tool silently never runs and the raw JSON is returned to the caller.
 *
 * <p>Recovery runs as a pipeline: {@link JsonFragmentExtractor} isolates the JSON, it is read into a
 * {@link TextToolCall}, the call is unwrapped and checked against the tools the assistant really
 * has, and only then is it turned into a {@link ToolExecutionRequest}. Anything that does not make
 * it through the pipeline is a normal answer and yields an empty result.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
public class TextToolCallParser {

    private static final String ARRAY_START = "[";
    private static final TypeReference<List<TextToolCall>> CALL_LIST = new TypeReference<>() { };

    private final ObjectMapper objectMapper;

    public TextToolCallParser() {
        // owns its mapper: recovery must not change behaviour when the application mapper is tuned,
        // and it reads deliberately loosely, because a model that writes a call as text tends to
        // write it as sloppy JSON too
        this.objectMapper = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(JsonReadFeature.ALLOW_UNQUOTED_FIELD_NAMES)
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
                .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
                .enable(JsonReadFeature.ALLOW_MISSING_VALUES)
                .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                .build();
    }

    /**
     * @param answer    the assistant's textual answer
     * @param toolNames tool names that are actually registered for this assistant
     * @return the recovered request, or empty when the answer is not a tool call
     */
    public Optional<ToolExecutionRequest> parse(final String answer,
                                                final Collection<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) {
            return Optional.empty();
        }
        return readCall(answer)
                .map(TextToolCall::unwrapped)
                .filter(call -> call.isCallToAnyOf(toolNames))
                .map(TextToolCallParser::toExecutionRequest);
    }

    /**
     * Reads the answer as written and, only if that fails, once more after repairing it.
     *
     * <p>The repair is applied to the answer rather than to the extracted fragment because an
     * unquoted value throws the extractor off as well: the stray quote that ends such a value looks
     * like the start of a string, so every bracket after it is counted as string content and the
     * fragment is closed in the wrong place. Quoting the values first gives the extractor something
     * it can track. Trying the untouched answer first keeps well formed calls on the plain path, so
     * the repair can never change how they are understood.
     */
    private Optional<TextToolCall> readCall(final String answer) {
        return extractCall(answer).or(() -> extractCall(MalformedJsonRepairer.repair(answer)));
    }

    private Optional<TextToolCall> extractCall(final String text) {
        return JsonFragmentExtractor.firstJsonValue(text).flatMap(this::readExactly);
    }

    /** Reads a single call, or the first of a list when the model batched its calls. */
    private Optional<TextToolCall> readExactly(final String json) {
        try {
            return json.startsWith(ARRAY_START)
                    ? objectMapper.readValue(json, CALL_LIST).stream()
                            .filter(Objects::nonNull)
                            .findFirst()
                    : Optional.ofNullable(objectMapper.readValue(json, TextToolCall.class));
        } catch (JsonProcessingException e) {
            log.debug("Answer fragment {} is not a tool call", json);
            return Optional.empty();
        }
    }

    private static ToolExecutionRequest toExecutionRequest(final TextToolCall call) {
        log.info("Recovered tool call {} that the model wrote as text", call.getName());

        return ToolExecutionRequest.builder()
                .id(UUID.randomUUID().toString())
                .name(call.getName())
                .arguments(call.arguments().asJson())
                .build();
    }
}
