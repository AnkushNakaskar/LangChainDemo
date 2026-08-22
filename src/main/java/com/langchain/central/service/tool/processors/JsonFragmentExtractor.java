package com.langchain.central.service.tool.processors;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Finds the first complete JSON object or array inside free text.
 *
 * <p>Model answers are rarely clean JSON: they come wrapped in prose, in markdown fences, or with
 * the trailing brackets cut off when the model hits its token limit. This scanner locates the first
 * bracket, tracks nesting while ignoring brackets that appear inside string literals, and closes
 * anything the model left open so the fragment can still be parsed.
 *
 * @author ankush.nakaskar
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class JsonFragmentExtractor {

    private static final char QUOTE = '"';
    private static final char ESCAPE = '\\';
    private static final char OBJECT_START = '{';
    private static final char OBJECT_END = '}';
    private static final char ARRAY_START = '[';
    private static final char ARRAY_END = ']';

    /**
     * @param text any text, possibly containing a JSON value
     * @return the JSON fragment, closed if it was truncated, or empty when the text has none
     */
    static Optional<String> firstJsonValue(final String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        final String trimmed = text.strip();
        final int start = firstOpeningBracket(trimmed);

        return start < 0 ? Optional.empty() : Optional.of(scanFrom(trimmed, start));
    }

    /** @return the index of the first {@code &#123;} or {@code [}, or {@code -1} when there is none */
    private static int firstOpeningBracket(final String text) {
        final int object = text.indexOf(OBJECT_START);
        final int array = text.indexOf(ARRAY_START);

        if (object < 0 || array < 0) {
            return Math.max(object, array);
        }
        return Math.min(object, array);
    }

    /** Walks forward from the opening bracket until its matching close, or until the text ends. */
    private static String scanFrom(final String text, final int start) {
        final Deque<Character> pendingClosers = new ArrayDeque<>();
        boolean insideString = false;
        boolean escaped = false;

        for (int index = start; index < text.length(); index++) {
            final char current = text.charAt(index);

            if (insideString) {
                if (escaped) {
                    escaped = false;
                } else if (current == ESCAPE) {
                    escaped = true;
                } else if (current == QUOTE) {
                    insideString = false;
                }
                continue;
            }

            switch (current) {
                case QUOTE -> insideString = true;
                case OBJECT_START -> pendingClosers.push(OBJECT_END);
                case ARRAY_START -> pendingClosers.push(ARRAY_END);
                case OBJECT_END, ARRAY_END -> {
                    pendingClosers.poll();
                    if (pendingClosers.isEmpty()) {
                        return text.substring(start, index + 1);
                    }
                }
                default -> { }
            }
        }
        return closeTruncated(text.substring(start), insideString, pendingClosers);
    }

    /** Appends the quote and brackets a truncated answer never got around to writing. */
    private static String closeTruncated(final String fragment,
                                         final boolean insideString,
                                         final Deque<Character> pendingClosers) {
        final StringBuilder closed = new StringBuilder(fragment);
        if (insideString) {
            closed.append(QUOTE);
        }
        pendingClosers.forEach(closed::append);
        return closed.toString();
    }
}
