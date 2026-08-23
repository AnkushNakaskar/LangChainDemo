package com.langchain.central.service.tool.processors;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * What happened to the tools during one chat turn.
 *
 * <p>{@link ToolCallGuard} refuses a single call, but a small model reacts to a refusal by trying
 * again: refused a {@code gitStatus} without a repository, it calls {@code listRepositories}, picks
 * a name out of that listing, and calls {@code gitStatus} once more with a repository the user
 * never asked about. Every one of those calls is fine when judged on its own, so the loop can only
 * be broken by remembering the refusal that came before it.
 *
 * <p>The state is per thread because a turn is served on one request thread and langchain4j runs
 * the tools it schedules on that same thread. If that ever stops holding, the state is simply
 * absent and each call is judged on its own again, which is the behaviour without this class.
 *
 * @author ankush.nakaskar
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolCallTurn {

    private static final ThreadLocal<int[]> CURRENT = new ThreadLocal<>();

    private static final int VETOES = 0;
    private static final int GROUNDED_EXECUTIONS = 1;

    /** Starts a turn. Must be paired with {@link #end()} in a finally block. */
    public static void begin() {
        CURRENT.set(new int[2]);
    }

    public static void end() {
        CURRENT.remove();
    }

    /** @return true when a call was already refused in this turn */
    public static boolean isSpoiled() {
        final int[] counts = CURRENT.get();
        return counts != null && counts[VETOES] > 0;
    }

    /**
     * @return true when the model called tools this turn but never once with arguments the user
     *         supplied, so its answer is built on nothing and is better replaced
     */
    public static boolean producedNothingUsable() {
        final int[] counts = CURRENT.get();
        return counts != null && counts[VETOES] > 0 && counts[GROUNDED_EXECUTIONS] == 0;
    }

    static void recordVeto() {
        increment(VETOES);
    }

    /**
     * @param hadArguments whether the executed call carried arguments. A call without arguments,
     *                     such as listing the repositories, tells us nothing about whether the user
     *                     asked for anything, so it does not count as a grounded execution.
     */
    static void recordExecution(final boolean hadArguments) {
        if (hadArguments) {
            increment(GROUNDED_EXECUTIONS);
        }
    }

    private static void increment(final int index) {
        final int[] counts = CURRENT.get();
        if (counts != null) {
            counts[index]++;
        }
    }
}
