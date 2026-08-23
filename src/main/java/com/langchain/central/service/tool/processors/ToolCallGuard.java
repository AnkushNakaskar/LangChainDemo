package com.langchain.central.service.tool.processors;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Stops a tool from running when the model did not get its arguments from the user.
 *
 * <p>Small models treat every turn as a reason to act: asked only "Hi", a 1B model happily calls
 * {@code gitStatus} with no repository at all and, once that is refused, calls it again with an
 * invented one such as {@code https://github.com/user/repo}. Nothing downstream can tell that
 * apart from a real request, so the check belongs before execution.
 *
 * <p>Two conditions veto a call:
 * <ol>
 *   <li>a required argument is missing or blank,</li>
 *   <li>a supplied text argument is not grounded in what the user said, that is not one of its
 *       words appears anywhere in the session's recent prompts.</li>
 * </ol>
 * A vetoed call is answered with a short refusal that tells the model to reply in plain sentences
 * instead of calling the tool again, so the turn ends with an answer rather than with a guess.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolCallGuard {

    /** Marks an output as a veto rather than as tool output, for callers that need to react. */
    public static final String VETO_MARKER = "No tool was run:";

    /** Words shorter than this carry too little meaning to prove that the user supplied a value. */
    private static final int MIN_SIGNIFICANT_WORD_LENGTH = 3;

    /** Splits a value into the words that are matched against the prompts. */
    private static final String WORD_SEPARATORS = "[^A-Za-z0-9]+";

    /**
     * @param request      the tool call, already repaired by {@link ToolArgumentSanitizer}
     * @param requirements the tool's required parameter names
     * @param prompts      the user's recent prompts for this session
     * @return the refusal to return instead of running the tool, or empty when the call may run
     */
    public static Optional<String> veto(final ToolExecutionRequest request,
                                        final List<String> requirements,
                                        final String prompts) {
        final ToolCallArguments supplied = ToolCallArguments.ofJson(request.arguments());
        final Map<String, Object> arguments = supplied.fields();

        final Optional<String> refusal = missingRequirement(arguments, requirements)
                .map(parameter -> refuseMissing(request.name(), parameter))
                .or(() -> ungroundedArgument(arguments, prompts)
                        .map(entry -> refuseInvented(request.name(), entry.getKey(), entry.getValue())))
                .or(() -> discoveryAfterVeto(request.name(), supplied));

        refusal.ifPresent(ignored -> ToolCallTurn.recordVeto());
        return refusal;
    }

    /** @return true when the text was produced by this guard rather than by a tool */
    public static boolean isVeto(final String output) {
        return output != null && output.startsWith(VETO_MARKER);
    }

    /** @return the required parameter names of a tool, in declaration order */
    public static List<String> requirementsOf(final ToolSpecification specification) {
        final JsonObjectSchema parameters = specification.parameters();
        if (parameters == null || parameters.required() == null) {
            return List.of();
        }
        return List.copyOf(parameters.required());
    }

    /**
     * A refused call sends a small model looking for material: it lists the repositories, takes a
     * name out of the listing, and calls the refused tool again with a repository the user never
     * mentioned. That second call is caught as invented, but the turn then loops through the same
     * three steps. Breaking the loop means closing the source, so once a call has been refused an
     * argument-less tool, which can only be a listing, is refused for the rest of the turn.
     *
     * <p>Only argument-less tools are closed off. A call that does carry the user's own arguments
     * is exactly what should still run, so a model that fumbles its first call and then gets it
     * right is not punished for the fumble.
     */
    private static Optional<String> discoveryAfterVeto(final String toolName,
                                                       final ToolCallArguments arguments) {
        if (arguments.hasValues() || !ToolCallTurn.isSpoiled()) {
            return Optional.empty();
        }
        return Optional.of(refuseAfterVeto(toolName));
    }

    private static Optional<String> missingRequirement(final Map<String, Object> arguments,
                                                       final List<String> requirements) {
        return requirements.stream()
                .filter(parameter -> isBlank(arguments.get(parameter)))
                .findFirst();
    }

    /** @return the first text argument whose words are absent from the prompts */
    private static Optional<Map.Entry<String, Object>> ungroundedArgument(
            final Map<String, Object> arguments, final String prompts) {

        final String haystack = prompts == null ? "" : prompts.toLowerCase(Locale.ROOT);
        return arguments.entrySet().stream()
                .filter(entry -> entry.getValue() instanceof String)
                .filter(entry -> !isBlank(entry.getValue()))
                .filter(entry -> !isGroundedIn(haystack, (String) entry.getValue()))
                .findFirst();
    }

    /**
     * A value counts as the user's own when any of its meaningful words was said by the user, so a
     * url the user pasted, a name they typed in another case, and a name they mentioned a turn ago
     * all pass, while a wholly invented value does not.
     *
     * <p>A value made only of very short words is accepted: there is nothing left to match on, and
     * refusing it would block harmless arguments rather than catch invented ones.
     */
    private static boolean isGroundedIn(final String prompts, final String value) {
        final List<String> words = List.of(value.toLowerCase(Locale.ROOT).split(WORD_SEPARATORS));
        final List<String> significant = words.stream()
                .filter(word -> word.length() >= MIN_SIGNIFICANT_WORD_LENGTH)
                .toList();

        return significant.isEmpty() || significant.stream().anyMatch(prompts::contains);
    }

    private static boolean isBlank(final Object value) {
        return value == null || String.valueOf(value).isBlank()
                || "null".equalsIgnoreCase(String.valueOf(value).strip());
    }

    private static String refuseMissing(final String toolName, final String parameter) {
        log.info("Vetoed tool {}: required argument {} was not supplied", toolName, parameter);
        return VETO_MARKER + " the user did not supply the '" + parameter + "' argument that "
                + toolName + " needs, so nothing was executed. Do not guess a value and do not call "
                + "a tool again. Reply to the user in plain sentences, asking for the missing "
                + "detail only if the user actually asked you to do something.";
    }

    private static String refuseInvented(final String toolName,
                                         final String parameter,
                                         final Object value) {
        log.info("Vetoed tool {}: argument {}='{}' was never mentioned by the user",
                toolName, parameter, value);
        return VETO_MARKER + " the value '" + value + "' for the '" + parameter + "' argument of "
                + toolName + " was never mentioned by the user, so nothing was executed. Do not "
                + "invent arguments and do not call a tool again. Reply to the user in plain "
                + "sentences, asking which value they mean only if the user actually asked you to "
                + "do something.";
    }

    /**
     * Once a call has been refused, a listing would only hand the model names to guess with, so it
     * is closed off for the rest of the turn.
     */
    private static String refuseAfterVeto(final String toolName) {
        log.info("Vetoed tool {}: it takes no arguments and an earlier call was already refused",
                toolName);
        return VETO_MARKER + " an earlier call in this reply was refused, so " + toolName
                + " was not run either. Stop calling tools and reply to the user in plain "
                + "sentences.";
    }
}
