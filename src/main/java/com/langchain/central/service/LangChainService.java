package com.langchain.central.service;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import com.langchain.central.assistance.Assistance;
import com.langchain.central.assistance.AssistanceType;
import com.langchain.central.assistance.GitAssistance;
import com.langchain.central.assistance.MovieAssistance;
import com.langchain.central.config.LLMConfig;
import com.langchain.central.model.AIRequest;
import com.langchain.central.model.AIResponse;
import com.langchain.central.model.ToolResponse;
import com.langchain.central.service.tool.processors.TextToolCallParser;
import com.langchain.central.service.tool.processors.ToolExecutors;
import com.langchain.central.service.tool.ToolService;
import com.langchain.central.util.LLMConvertors;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolExecutor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * Serves chat requests by routing them to the assistant named in the request. Assistants are
 * built once per assistant / model / tool combination and reused, since each one carries an HTTP
 * client and the conversation memory.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
public class LangChainService {

    public static final String MOVIE_TOOLS = "movieTools";
    public static final String GIT_TOOLS = "gitTools";

    /** How many times a tool call written as plain text is replayed before giving up. */
    private static final int MAX_TEXT_TOOL_CALL_RETRIES = 2;

    private final LLMConfig llmConfig;
    private final TextToolCallParser textToolCallParser;
    private final Map<AssistanceType, Set<ToolService>> toolsByAssistance =
            new EnumMap<>(AssistanceType.class);
    private final Map<String, Assistant> assistants = new ConcurrentHashMap<>();

    @Inject
    public LangChainService(final LLMConfig llmConfig,
                            final TextToolCallParser textToolCallParser,
                            @Named(MOVIE_TOOLS) final Set<ToolService> movieToolServices,
                            @Named(GIT_TOOLS) final Set<ToolService> gitToolServices) {
        this.llmConfig = llmConfig;
        this.textToolCallParser = textToolCallParser;
        this.toolsByAssistance.put(AssistanceType.MOVIE, movieToolServices);
        this.toolsByAssistance.put(AssistanceType.GIT, gitToolServices);

        log.info("LLM configured as {} model {} at {}",
                llmConfig.getType(), llmConfig.getModelName(), llmConfig.getBaseUrl());
        toolsByAssistance.forEach((type, tools) -> log.info("Assistant {} registered tools {}",
                type, tools.stream().map(ToolService::name).collect(Collectors.toList())));
    }

    public void process() {
        log.info("Service log in langchain service...!!!");
    }

    /**
     * Sends the prompt to the configured LLM and maps the outcome onto {@link AIResponse}.
     */
    public AIResponse chat(final AIRequest request) {
        final AssistanceType assistanceType = request.getAssistant();
        final String modelName = request.getModelOrDefault(llmConfig.getModelName());
        final String sessionId = request.getSessionId();
        final long startedAt = System.nanoTime();

        log.info("Chat request on session {} for assistant {} using model {}",
                sessionId, assistanceType, modelName);

        final Assistant assistant = assistantFor(assistanceType, modelName, request.isUseTools());
        final List<ToolResponse> recovered = new ArrayList<>();
        Result<String> result = assistant.assistance().chat(sessionId, request.getPrompt());

        for (int attempt = 0; attempt < MAX_TEXT_TOOL_CALL_RETRIES && !hasToolCalls(result); attempt++) {
            final Optional<ToolExecutionRequest> recoveredCall =
                    textToolCallParser.parse(result.content(), assistant.toolNames());
            if (recoveredCall.isEmpty()) {
                break;
            }
            final ToolResponse toolResponse = assistant.execute(recoveredCall.get(), sessionId);
            recovered.add(toolResponse);
            result = assistant.assistance().chat(sessionId, followUpFor(toolResponse));
        }

        final long elapsedNanos = System.nanoTime() - startedAt;
        return LLMConvertors.toAIResponse(result, modelName, sessionId, elapsedNanos, recovered);
    }

    private static boolean hasToolCalls(final Result<String> result) {
        return result.toolExecutions() != null && !result.toolExecutions().isEmpty();
    }

    /** Hands the recovered tool output back to the model so it can answer, or correct its call. */
    private static String followUpFor(final ToolResponse toolResponse) {
        return """
                The tool %s was executed with arguments %s and returned:
                %s
                Answer my previous request using only that output. If the output says the call was \
                rejected or that an argument was missing, call the tool again with the corrected \
                arguments. Reply in plain sentences and never reply with JSON.""".formatted(
                toolResponse.getName(), toolResponse.getArguments(), toolResponse.getResult());
    }

    private Assistant assistantFor(final AssistanceType assistanceType,
                                   final String modelName,
                                   final boolean useTools) {
        final String key = assistanceType + "|" + modelName + "|tools=" + useTools;
        return assistants.computeIfAbsent(key,
                ignored -> buildAssistant(assistanceType, modelName, useTools));
    }

    private Assistant buildAssistant(final AssistanceType assistanceType,
                                     final String modelName,
                                     final boolean useTools) {
        final ChatModel model = LLMConvertors.toChatModel(llmConfig, modelName);
        final Collection<Object> toolServices = useTools
                ? new ArrayList<>(toolsByAssistance.getOrDefault(assistanceType, Set.of()))
                : List.of();
        // executors are wrapped so malformed arguments from small models are repaired
        final Map<ToolSpecification, ToolExecutor> tools = ToolExecutors.from(toolServices);

        final Assistance assistance = switch (assistanceType) {
            case GIT -> build(GitAssistance.class, model, tools);
            case MOVIE -> build(MovieAssistance.class, model, tools);
        };
        return new Assistant(assistance, tools);
    }

    private <T extends Assistance> T build(final Class<T> assistanceType,
                                           final ChatModel model,
                                           final Map<ToolSpecification, ToolExecutor> tools) {
        final AiServices<T> builder = AiServices.builder(assistanceType)
                .chatModel(model)
                .chatMemoryProvider(sessionId ->
                        MessageWindowChatMemory.withMaxMessages(llmConfig.getMaxMemoryMessages()));

        if (!tools.isEmpty()) {
            builder.tools(tools);
        }
        return builder.build();
    }

    /** An assistant together with the executors it was built with, so text calls can be replayed. */
    private record Assistant(Assistance assistance, Map<ToolSpecification, ToolExecutor> tools) {

        Set<String> toolNames() {
            return tools.keySet().stream().map(ToolSpecification::name).collect(Collectors.toSet());
        }

        ToolResponse execute(final ToolExecutionRequest request, final Object memoryId) {
            final String output = tools.entrySet().stream()
                    .filter(entry -> entry.getKey().name().equals(request.name()))
                    .findFirst()
                    .map(entry -> entry.getValue().execute(request, memoryId))
                    .orElse("Unknown tool '" + request.name() + "'.");

            return ToolResponse.builder()
                    .name(request.name())
                    .arguments(request.arguments())
                    .result(output)
                    .build();
        }
    }
}
