package io.powerj.core.lang;

import java.util.ArrayList;
import java.util.List;

/**
 * The reading of a line that needs no syntax tree: where a string ends, which symbol closes a group, where the
 * blanks stop. The parser, the highlighting and the completion read strings and groups through this class, so a
 * string with an interpolation of strings of its own ({@code "a $(f("b")) c"}) ends at the same place for all of them.
 */
public final class Scanning {

    private Scanning() {
    }

    /**
     * Is there a {@code |} (a pipe, not the {@code ||} operator) between {@code from} and {@code to} that is neither in a string,
     * nor in a group, a block or an index? Such a text is a pipeline, never one expression: the parser need not try the
     * expression first, which for groups nested in groups doubled the work at each level (audit v2, S-08).
     */
    public static boolean hasTopLevelPipe(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                int end = quotedEnd(text, i);
                if (end < 0) {
                    return false;
                }
                i = end - 1;
            } else if (c == '(' || c == '{' || c == '[') {
                int close = matching(text, i);
                if (close < 0) {
                    return false;
                }
                i = close;
            } else if (c == '|') {
                boolean doubled = i + 1 < to && text.charAt(i + 1) == '|' || i > from && text.charAt(i - 1) == '|';
                if (!doubled) {
                    return true;
                }
                if (i + 1 < to && text.charAt(i + 1) == '|') {
                    i++; // the second | of ||
                }
            }
        }
        return false;
    }

    /**
     * Does {@code text} hold a {@code ;} between {@code from} and {@code to} that is not inside a string, a character,
     * a block, a group or a list: a separator of statements?
     */
    public static boolean hasTopLevelSemicolon(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                int end = quotedEnd(text, i);
                if (end < 0) {
                    return false;
                }
                i = end - 1;
            } else if (c == '(' || c == '{' || c == '[') {
                int close = matching(text, i);
                if (close < 0) {
                    return false;
                }
                i = close;
            } else if (c == ';') {
                return true;
            }
        }
        return false;
    }

    /** Position of the first character at or after {@code from} that is not a blank. */
    public static int skipBlanks(String text, int from) {
        int at = from;
        while (at < text.length() && Lexer.isBlank(text.charAt(at))) {
            at++;
        }
        return at;
    }

    /**
     * {@code text} with each line break that ends a statement replaced by {@code ;}, for the content of a subshell
     * {@code $( … )} (FR-83): a line break outside strings, characters, groups, blocks and lists, unless the line ends with
     * {@code |}, {@code &&} or {@code ||}, which go on on the next line as at the prompt (FR-02). A line whose first
     * character that is not a blank is {@code #} is a comment, as in a script: it becomes blanks. The text keeps its length,
     * so that a position in it is one in {@code text}.
     */
    public static String statementBreaks(String text) {
        char[] chars = text.toCharArray();
        int at = 0;
        boolean lineStart = true; // only blanks since the start of the line
        while (at < chars.length) {
            char c = chars[at];
            if (lineStart && c == '#') {
                while (at < chars.length && chars[at] != '\n') {
                    chars[at++] = ' '; // a comment line, as in a script: a blank of the same length
                }
                continue;
            }
            lineStart = c == '\n' || lineStart && Character.isWhitespace(c);
            if (c == '"' || c == '\'') {
                int end = quotedEnd(text, at);
                if (end < 0 && c == '"') {
                    break; // the lexer reports the unclosed string
                }
                at = end < 0 ? at + 1 : end; // a lone ' is an ordinary character (echo it's)
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                int close = matching(text, at);
                if (close < 0) {
                    break; // the lexer reports the unclosed bracket
                }
                at = close + 1;
                continue;
            }
            if (c == '\n' && !continuesOnNextLine(chars, at)) {
                chars[at] = ';';
            }
            at++;
        }
        return new String(chars);
    }

    /**
     * The line that ends at {@code lineBreak} ends with {@code |}, {@code &&} or {@code ||}, blank lines after it
     * included, as at the top level (a line break kept goes on the line before it; one that ended a statement is a
     * {@code ;} by now).
     */
    private static boolean continuesOnNextLine(char[] chars, int lineBreak) {
        int last = lineBreak - 1;
        while (last >= 0 && Character.isWhitespace(chars[last])) {
            last--;
        }
        return last >= 0 && (chars[last] == '|' || chars[last] == '&' && last > 0 && chars[last - 1] == '&');
    }

    /**
     * Position following the string opened at {@code open}; -1 if it is not closed. A {@code $( … )} interpolation
     * may hold strings and groups of its own, and what is in them does not end the string.
     */
    public static int stringEnd(String text, int open) {
        int at = open + 1;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == '\\') {
                at += 2;
            } else if (c == '"') {
                return at + 1;
            } else if (c == '$' && at + 1 < text.length() && text.charAt(at + 1) == '(') {
                int close = matching(text, at + 1);
                if (close < 0) {
                    return -1;
                }
                at = close + 1;
            } else {
                at++;
            }
        }
        return -1;
    }

    /**
     * Position following the quoted text that starts at {@code start}: a string ({@code "…"}), a text block
     * ({@code """…"""}, FR-33b) or a character literal ({@code 'a'}, {@code '\n'}); -1 if the character at
     * {@code start} does not open one that ends. A lone {@code '} (an apostrophe in a word, {@code echo it's}) is not a
     * literal: the caller treats it as an ordinary character, as the {@link Lexer} does for a word.
     */
    public static int quotedEnd(String text, int start) {
        char quote = text.charAt(start);
        if (quote == '\'') {
            return characterEnd(text, start);
        }
        if (quote != '"') {
            return -1;
        }
        if (text.startsWith("\"\"\"", start)) {
            int close = start + 3;
            while ((close = text.indexOf("\"\"\"", close)) >= 0) {
                if (!escaped(text, close)) {
                    return close + 3;
                }
                close++;
            }
            return -1;
        }
        return stringEnd(text, start);
    }

    /** Is the character at {@code at} preceded by an odd number of backslashes? */
    private static boolean escaped(String text, int at) {
        int count = 0;
        for (int i = at - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            count++;
        }
        return count % 2 == 1;
    }

    /**
     * Position of the closing symbol matching the one opened at {@code open} ({@code (}, {@code [} or
     * {@code {}), ignoring the content of strings and characters; -1 if it is missing.
     */
    public static int matching(String text, int open) {
        List<Character> expected = new ArrayList<>();
        int at = open;
        while (at < text.length()) {
            char c = text.charAt(at);
            switch (c) {
                case '(' -> expected.add(')');
                case '[' -> expected.add(']');
                case '{' -> expected.add('}');
                case ')', ']', '}' -> {
                    if (!expected.isEmpty() && expected.getLast() == c) {
                        expected.removeLast();
                        if (expected.isEmpty()) {
                            return at;
                        }
                    }
                }
                case '"' -> {
                    at = quotedEnd(text, at);
                    if (at < 0) {
                        return -1;
                    }
                    continue;
                }
                case '\'' -> {
                    int end = quotedEnd(text, at);
                    if (end > 0) {
                        at = end;
                        continue;
                    }
                }
                default -> { }
            }
            at++;
        }
        return -1;
    }

    /** End of a character literal ({@code 'a'}, {@code '\n'}, {@code 'é'}) at {@code open}, otherwise -1. */
    private static int characterEnd(String text, int open) {
        if (open + 2 < text.length() && text.charAt(open + 1) != '\\' && text.charAt(open + 2) == '\'') {
            return open + 3;
        }
        if (open + 3 < text.length() && text.charAt(open + 1) == '\\' && text.charAt(open + 3) == '\'') {
            return open + 4;
        }
        if (open + 7 < text.length() && text.startsWith("\\u", open + 1) && text.charAt(open + 7) == '\'') {
            return open + 8;
        }
        return -1;
    }
}
