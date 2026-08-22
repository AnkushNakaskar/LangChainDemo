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
import com.langchain.central.service.tool.ToolExecutors;
import com.langchain.central.service.tool.ToolService;
import com.langchain.central.util.LLMConvertors;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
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

    private final LLMConfig llmConfig;
    private final Map<AssistanceType, Set<ToolService>> toolsByAssistance =
            new EnumMap<>(AssistanceType.class);
    private final Map<String, Assistance> assistants = new ConcurrentHashMap<>();

    @Inject
    public LangChainService(final LLMConfig llmConfig,
                            @Named(MOVIE_TOOLS) final Set<ToolService> movieToolServices,
                            @Named(GIT_TOOLS) final Set<ToolService> gitToolServices) {
        this.llmConfig = llmConfig;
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
        final Result<String> result = assistantFor(assistanceType, modelName, request.isUseTools())
                .chat(sessionId, request.getPrompt());
        final long elapsedNanos = System.nanoTime() - startedAt;

        return LLMConvertors.toAIResponse(result, modelName, sessionId, elapsedNanos);
    }

    private Assistance assistantFor(final AssistanceType assistanceType,
                                    final String modelName,
                                    final boolean useTools) {
        final String key = assistanceType + "|" + modelName + "|tools=" + useTools;
        return assistants.computeIfAbsent(key,
                ignored -> buildAssistant(assistanceType, modelName, useTools));
    }

    private Assistance buildAssistant(final AssistanceType assistanceType,
                                      final String modelName,
                                      final boolean useTools) {
        final ChatModel model = LLMConvertors.toChatModel(llmConfig, modelName);
        final Collection<Object> tools = useTools
                ? new ArrayList<>(toolsByAssistance.getOrDefault(assistanceType, Set.of()))
                : List.of();

        return switch (assistanceType) {
            case GIT -> build(GitAssistance.class, model, tools);
            case MOVIE -> build(MovieAssistance.class, model, tools);
        };
    }

    private <T extends Assistance> T build(final Class<T> assistanceType,
                                           final ChatModel model,
                                           final Collection<Object> tools) {
        final AiServices<T> builder = AiServices.builder(assistanceType)
                .chatModel(model)
                .chatMemoryProvider(sessionId ->
                        MessageWindowChatMemory.withMaxMessages(llmConfig.getMaxMemoryMessages()));

        if (!tools.isEmpty()) {
            // executors are wrapped so malformed arguments from small models are repaired
            builder.tools(ToolExecutors.from(tools));
        }
        return builder.build();
    }
}
