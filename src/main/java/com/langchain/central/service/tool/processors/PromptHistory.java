package com.langchain.central.service.tool.processors;

import com.google.inject.Singleton;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Remembers the last few prompts of every chat session so that a tool call can be checked against
 * what the user actually asked for.
 *
 * <p>Only the user's own words are kept, never the model's answers: the point of the history is to
 * tell an argument the user supplied apart from one the model made up, and an argument the model
 * invented one turn ago must not become evidence for itself on the next turn.
 *
 * <p>A handful of turns is kept rather than only the current one, because a follow up such as
 * "and pull it now" carries the repository name from an earlier turn.
 *
 * @author ankush.nakaskar
 */
@Singleton
public class PromptHistory {

    /** Turns kept per session; enough for a short follow up chain, small enough to stay cheap. */
    private static final int MAX_PROMPTS_PER_SESSION = 5;

    /** Sessions kept before the least recently used one is dropped. */
    private static final int MAX_SESSIONS = 500;

    private final Map<String, Deque<String>> bySession = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<String, Deque<String>> eldest) {
                    return size() > MAX_SESSIONS;
                }
            });

    /** Records a prompt as the newest turn of the session. */
    public void record(final String sessionId, final String prompt) {
        if (sessionId == null || prompt == null || prompt.isBlank()) {
            return;
        }
        final Deque<String> prompts =
                bySession.computeIfAbsent(sessionId, ignored -> new ArrayDeque<>());
        synchronized (prompts) {
            prompts.addLast(prompt);
            while (prompts.size() > MAX_PROMPTS_PER_SESSION) {
                prompts.removeFirst();
            }
        }
    }

    /**
     * @param sessionId the memory id a tool was executed under
     * @return the remembered prompts of that session joined into one text, empty when unknown
     */
    public String recentFor(final Object sessionId) {
        if (sessionId == null) {
            return "";
        }
        final Deque<String> prompts = bySession.get(String.valueOf(sessionId));
        if (prompts == null) {
            return "";
        }
        synchronized (prompts) {
            return String.join("\n", prompts);
        }
    }
}
