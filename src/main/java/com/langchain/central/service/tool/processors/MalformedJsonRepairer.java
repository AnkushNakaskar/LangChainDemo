package com.langchain.central.service.tool.processors;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Puts quotes back around scalar values a model forgot to quote, and turns an assignment written
 * with {@code =} into a proper field.
 *
 * <p>A small model that writes a tool call as text also tends to write it as invalid JSON. The
 * common failure is an unquoted value, most often a url, because the model copies it straight out of
 * the user's sentence:
 *
 * <pre>{@code {"properties":{"repositoryName":https://github.com/acme/demo"}}}</pre>
 *
 * <p>No Jackson read feature covers this: the lenient options allow unquoted field <em>names</em>,
 * never unquoted values. So the fragment is rewritten first. The scanner walks the text, and
 * wherever a value is expected but does not start with {@code &#123;}, {@code [} or a quote, it
 * consumes the bare token up to the next delimiter and re-emits it as a proper JSON string. Tokens
 * that are already valid JSON scalars - numbers and {@code true}, {@code false}, {@code null} - are
 * left exactly as they are, so well formed input is returned unchanged.
 *
 * <p>The second failure is the model assigning to the schema instead of filling it in, as in
 * {@code "required":["repositoryName"]="LangChainDemo"}. That is handled before the scanner runs,
 * by {@link #withAssignmentsAsFields}.
 *
 * @author ankush.nakaskar
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MalformedJsonRepairer {

    private static final Pattern JSON_NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?");

    /** A quoted string, kept as one group so it can be reused as a field name. */
    private static final String QUOTED = "(\"(?:[^\"\\\\]|\\\\.)*\")";

    /** {@code ["name"] = } - the model assigns to the list of required parameters. */
    private static final Pattern ASSIGNED_TO_LIST =
            Pattern.compile("\\[\\s*" + QUOTED + "\\s*]\\s*=\\s*");

    /** {@code "name" = } - the model assigns to a field instead of writing a JSON pair. */
    private static final Pattern ASSIGNED_TO_FIELD =
            Pattern.compile(QUOTED + "\\s*=\\s*");

    private static final String NULL_LITERAL = "null";
    private static final String TRUE_LITERAL = "true";
    private static final String FALSE_LITERAL = "false";

    private static final char QUOTE = '"';
    private static final char ESCAPE = '\\';
    private static final char OBJECT_START = '{';
    private static final char OBJECT_END = '}';
    private static final char ARRAY_START = '[';
    private static final char ARRAY_END = ']';
    private static final char COLON = ':';
    private static final char COMMA = ',';

    /**
     * @param json a JSON fragment, valid or not, possibly {@code null}
     * @return the same fragment with assignments turned into fields and every bare scalar quoted
     */
    static String repair(final String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        return quoteBareValues(withAssignmentsAsFields(json));
    }

    /**
     * Rewrites an assignment to a parameter name as the field the model meant to write.
     *
     * <p>A 1B model asked for the status of a repository answers with
     * {@code {"parameters":{"type":"object","required":["repositoryName"]="LangChainDemo"}}}: it
     * has the tool right and the value right, but it assigns the value to the schema entry that
     * names the parameter instead of supplying the parameter. The name is there to be read, so the
     * assignment becomes {@code "required":["repositoryName"],"repositoryName":"LangChainDemo"} and
     * the schema half is dropped later as noise by {@link ToolArgumentSanitizer}.
     */
    private static String withAssignmentsAsFields(final String json) {
        final String withoutListAssignments =
                ASSIGNED_TO_LIST.matcher(json).replaceAll("[$1],$1:");
        return ASSIGNED_TO_FIELD.matcher(withoutListAssignments).replaceAll("$1:");
    }

    private static String quoteBareValues(final String json) {
        final StringBuilder repaired = new StringBuilder(json.length());
        final Deque<Character> containers = new ArrayDeque<>();
        boolean expectingValue = false;
        boolean insideString = false;
        boolean escaped = false;

        for (int index = 0; index < json.length(); index++) {
            final char current = json.charAt(index);

            if (insideString) {
                repaired.append(current);
                escaped = !escaped && current == ESCAPE;
                insideString = escaped || current != QUOTE;
                continue;
            }

            if (expectingValue && !Character.isWhitespace(current) && startsBareToken(current)) {
                final int end = endOfBareToken(json, index);
                repaired.append(asJsonScalar(json.substring(index, end)));
                index = end - 1;
                expectingValue = false;
                continue;
            }

            switch (current) {
                case QUOTE -> {
                    insideString = true;
                    expectingValue = false;
                }
                case OBJECT_START -> {
                    containers.push(OBJECT_START);
                    expectingValue = false;
                }
                case ARRAY_START -> {
                    containers.push(ARRAY_START);
                    expectingValue = true;
                }
                case OBJECT_END, ARRAY_END -> {
                    containers.poll();
                    expectingValue = false;
                }
                case COLON -> expectingValue = true;
                // a comma introduces the next element of an array, but only a key inside an object
                case COMMA -> expectingValue = isInsideArray(containers);
                default -> { }
            }
            repaired.append(current);
        }
        return repaired.toString();
    }

    private static boolean isInsideArray(final Deque<Character> containers) {
        return !containers.isEmpty() && containers.peek() == ARRAY_START;
    }

    /** A value that is neither an object, an array nor a string was written without quotes. */
    private static boolean startsBareToken(final char current) {
        return current != OBJECT_START && current != ARRAY_START && current != QUOTE
                && current != COMMA && current != OBJECT_END && current != ARRAY_END;
    }

    /** Bare tokens are unquoted, so the first structural character ends them. */
    private static int endOfBareToken(final String json, final int start) {
        for (int index = start; index < json.length(); index++) {
            final char current = json.charAt(index);
            if (current == COMMA || current == OBJECT_END || current == ARRAY_END) {
                return index;
            }
        }
        return json.length();
    }

    /** Keeps real JSON scalars untouched and turns everything else into a string. */
    private static String asJsonScalar(final String rawToken) {
        final String token = rawToken.strip();

        if (token.isEmpty()) {
            return NULL_LITERAL;
        }
        if (NULL_LITERAL.equals(token) || TRUE_LITERAL.equals(token) || FALSE_LITERAL.equals(token)
                || JSON_NUMBER.matcher(token).matches()) {
            return token;
        }
        return QUOTE + escape(stripStrayQuotes(token)) + QUOTE;
    }

    /** Drops the dangling quote a model leaves when it closes a value it never opened. */
    private static String stripStrayQuotes(final String token) {
        int start = 0;
        int end = token.length();

        while (start < end && token.charAt(start) == QUOTE) {
            start++;
        }
        while (end > start && token.charAt(end - 1) == QUOTE) {
            end--;
        }
        return token.substring(start, end);
    }

    private static String escape(final String token) {
        return token.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
