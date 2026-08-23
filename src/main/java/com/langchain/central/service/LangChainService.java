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
import com.langchain.central.service.tool.processors.PromptHistory;
import com.langchain.central.service.tool.processors.TextToolCallParser;
import com.langchain.central.service.tool.processors.ToolCallGuard;
import com.langchain.central.service.tool.processors.ToolCallTurn;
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
    private final PromptHistory promptHistory;
    private final Map<AssistanceType, Set<ToolService>> toolsByAssistance =
            new EnumMap<>(AssistanceType.class);
    private final Map<String, Assistant> assistants = new ConcurrentHashMap<>();

    @Inject
    public LangChainService(final LLMConfig llmConfig,
                            final TextToolCallParser textToolCallParser,
                            final PromptHistory promptHistory,
                            @Named(MOVIE_TOOLS) final Set<ToolService> movieToolServices,
                            @Named(GIT_TOOLS) final Set<ToolService> gitToolServices) {
        this.llmConfig = llmConfig;
        this.textToolCallParser = textToolCallParser;
        this.promptHistory = promptHistory;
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

        // recorded before the model runs, so a tool it calls can be checked against the user's words
        promptHistory.record(sessionId, request.getPrompt());

        final Assistant assistant = assistantFor(assistanceType, modelName, request.isUseTools());
        final List<ToolResponse> toolResponses = new ArrayList<>();
        boolean answerIsGuesswork;
        Result<String> result = null;

        ToolCallTurn.begin();
        try {
            result = assistant.assistance().chat(sessionId, request.getPrompt());

            for (int attempt = 0; attempt < MAX_TEXT_TOOL_CALL_RETRIES && !hasToolCalls(result); attempt++) {
                final Optional<ToolExecutionRequest> recoveredCall =
                        textToolCallParser.parse(result.content(), assistant.toolNames());
                if (recoveredCall.isEmpty()) {
                    break;
                }
                final ToolResponse toolResponse = assistant.execute(recoveredCall.get(), sessionId);
                toolResponses.add(toolResponse);
                result = assistant.assistance().chat(sessionId, followUpFor(toolResponse));
                if (ToolCallGuard.isVeto(toolResponse.getResult())) {
                    // the call was refused because its arguments were not the user's; replaying it
                    // would only invite the model to invent different ones
                    break;
                }
            }
            answerIsGuesswork = ToolCallTurn.producedNothingUsable();
        } catch (RuntimeException e) {
            if (!ToolCallTurn.isSpoiled()) {
                throw e;
            }
            // the model spent its whole tool budget on calls that were refused, and langchain4j
            // gave up on it. There is still a user waiting for an answer, so one is produced.
            log.warn("Session {} exhausted its tool calls without a usable one: {}",
                    sessionId, e.getMessage());
            result = null;
            answerIsGuesswork = true;
        } finally {
            ToolCallTurn.end();
        }

        if (answerIsGuesswork) {
            // every tool call this turn was refused, so whatever the model just wrote is built on
            // its own guesses; the question is answered again with no tools in reach
            toolResponses.addAll(executedToolsOf(result));
            result = plainAnswer(assistanceType, modelName, sessionId, request.getPrompt());
        } else if (looksLikeJson(result.content())) {
            // the tools ran, but the model signed off with another tool call instead of an answer
            toolResponses.addAll(executedToolsOf(result));
            result = restated(assistant, sessionId, result);
        }

        final long elapsedNanos = System.nanoTime() - startedAt;
        return LLMConvertors.toAIResponse(result, modelName, sessionId, elapsedNanos, toolResponses);
    }

    /**
     * Asks the model to say in words what it already has, when it answered with JSON instead.
     *
     * <p>Having run its tools, a small model often ends the turn with one more call written as
     * text, for a tool that may not even exist. The tool output is in its memory, so it only has to
     * be told to use it. The original answer is kept if the retry is no better.
     */
    private static Result<String> restated(final Assistant assistant,
                                           final String sessionId,
                                           final Result<String> jsonAnswer) {
        log.info("Session {} answered with JSON; asking for the answer in words", sessionId);
        final Result<String> restated = assistant.assistance().chat(sessionId, """
                That reply was JSON, not an answer, and no further tool call is wanted. Using only \
                the tool output already in this conversation, answer my request in one or two plain \
                sentences.""");

        return looksLikeJson(restated.content()) ? jsonAnswer : restated;
    }

    /** @return true when the answer is a JSON value rather than something written for a person */
    private static boolean looksLikeJson(final String answer) {
        final String trimmed = answer == null ? "" : answer.strip();
        return trimmed.startsWith("{") || trimmed.startsWith("[");
    }

    /**
     * Answers with an assistant that has no tools at all, so no tool call can be attempted, and
     * with the tools taken out of the model's reach the question has to be answered in words.
     */
    private Result<String> plainAnswer(final AssistanceType assistanceType,
                                       final String modelName,
                                       final String sessionId,
                                       final String prompt) {
        log.info("Every tool call on session {} was refused; answering without tools", sessionId);
        return assistantFor(assistanceType, modelName, false)
                .assistance().chat(sessionId, plainAnswerPrompt(prompt));
    }

    /**
     * Wraps the prompt for the tools-less retry. A small model that has just been refused keeps
     * reaching for the tool vocabulary, answering a greeting with something like
     * {@code git config --get user.name}, so it is told plainly that this reply is a conversation.
     */
    private static String plainAnswerPrompt(final String prompt) {
        return """
                The user wrote: %s

                Answer them yourself in one or two short sentences. No tool is available for this \
                reply, so do not call one, do not print or suggest a command, and do not mention \
                any repository. If the user was only greeting you or making small talk, greet them \
                back and offer your help. If they asked for something you would need a tool for, \
                say what detail you need from them.""".formatted(prompt);
    }

    private static List<ToolResponse> executedToolsOf(final Result<String> result) {
        final List<ToolResponse> executed =
                result == null ? null : LLMConvertors.toToolResponses(result);
        return executed == null ? List.of() : executed;
    }

    private static boolean hasToolCalls(final Result<String> result) {
        return result.toolExecutions() != null && !result.toolExecutions().isEmpty();
    }

    /** Hands the recovered tool output back to the model so it can answer, or correct its call. */
    private static String followUpFor(final ToolResponse toolResponse) {
        if (ToolCallGuard.isVeto(toolResponse.getResult())) {
            return """
                    Your call to %s was not executed: %s
                    Answer my previous request in plain sentences, never with JSON, and do not call \
                    a tool again in this reply.""".formatted(
                    toolResponse.getName(), toolResponse.getResult());
        }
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
        // executors are wrapped so malformed arguments from small models are repaired, and so a
        // call the user never asked for is refused instead of executed
        final Map<ToolSpecification, ToolExecutor> tools =
                ToolExecutors.from(toolServices, promptHistory);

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
            // a refused model keeps trying; without a cap langchain4j lets it run a hundred rounds
            builder.maxToolCallingRoundTrips(llmConfig.getMaxToolCallingRoundTrips());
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
                    .map(entry ->{
                        log.info("Executing tool {} with arguments {}", entry.getKey().name(), entry.getValue());
                     return entry.getValue().execute(request, memoryId);
                    })
                    .orElse("Unknown tool '" + request.name() + "'.");

            return ToolResponse.builder()
                    .name(request.name())
                    .arguments(request.arguments())
                    .result(output)
                    .build();
        }
    }
}
