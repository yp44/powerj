package io.powerj.core.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits a line into {@link Token}s. Rules (specification §3.8, §12.1):
 * <ul>
 *   <li>unquoted words are taken as is, backslashes included ({@code cd C:\Users});</li>
 *   <li>{@code ;}, {@code &&}, {@code ||}, {@code |}, {@code >}, {@code >>}, {@code 2>}, {@code 2>>},
 *       {@code 2>&1} are operators, even when attached to a word;</li>
 *   <li>{@code &} alone runs the statement in the background (FR-75); attached to a word, it ends the word
 *       only if a blank, {@code ;} or the end of the line follows ({@code xeyes&}, but {@code ?a=1&b=2});</li>
 *   <li>{@code $x =} at the start of a statement marks an assignment;</li>
 *   <li>expressions are handed to {@link ExpressionParser}: strings {@code "…"}, variables, blocks
 *       {@code { … }}, groups {@code ( … )}, and at the start of a statement literals, {@code new},
 *       {@code [type]} conversions and Java names ({@link #expressionAt});</li>
 *   <li>{@code ==} and {@code >=} are words (short form of {@code where}).</li>
 * </ul>
 */
public final class Lexer {

    /** Method reference {@code Class::method} or {@code qualified.Name::method}. */
    private static final Pattern METHOD_REFERENCE = Pattern.compile(
            "[\\p{L}_][\\p{L}\\p{N}_]*(?:\\.[\\p{L}_][\\p{L}\\p{N}_]*)*::[\\p{L}_]");

    /** Qualified name {@code ident(.ident)+}, optionally followed by {@code (}. */
    private static final Pattern QUALIFIED = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*(?:\\.[\\p{L}_][\\p{L}\\p{N}_]*)+");

    private static final Set<String> KEYWORDS = Set.of("true", "false", "null", "now");

    private final String input;
    private final ParseContext context;
    private int pos;

    private Lexer(String input, ParseContext context) {
        this.input = input;
        this.context = context;
    }

    public static List<Token> tokenize(String input) {
        return tokenize(input, ParseContext.NONE);
    }

    /**
     * @param staticNames recognizes qualified names designating a Java class or static field
     *                    ({@code Math.PI}): at the start of a statement, they are expressions (FR-46)
     */
    public static List<Token> tokenize(String input, Predicate<String> staticNames) {
        return tokenize(input, ParseContext.of(staticNames));
    }

    public static List<Token> tokenize(String input, ParseContext context) {
        return tokenizeWithStarts(input, context).tokens();
    }

    /** The tokens of a line and where each one starts in it (UTF-16 index), for the errors that say where. */
    record Tokens(List<Token> tokens, int[] starts, int length) {
    }

    static Tokens tokenizeWithStarts(String input, ParseContext context) {
        var lexer = new Lexer(input, context);
        List<Token> tokens = lexer.run();
        return new Tokens(tokens, lexer.starts.stream().mapToInt(Integer::intValue).toArray(), input.length());
    }

    private final List<Integer> starts = new ArrayList<>();

    private List<Token> run() {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            skipWhitespace();
            if (atEnd()) {
                return tokens;
            }
            starts.add(pos);
            boolean statement = tokens.isEmpty() || tokens.getLast() instanceof Token.Separator
                    || tokens.getLast() instanceof Token.Background;
            boolean head = statement || tokens.getLast() instanceof Token.Pipe || tokens.getLast() instanceof Token.AssignTo;
            tokens.add(next(head, statement));
        }
    }

    /**
     * @param head      command position (start of statement, after {@code |} or an assignment)
     * @param statement start of statement: an assignment is possible
     */
    private Token next(boolean head, boolean statement) {
        char c = peek();
        if (startsWith("&&")) {
            pos += 2;
            return new Token.Separator(Connector.IF_SUCCESS);
        }
        if (startsWith("||")) {
            pos += 2;
            return new Token.Separator(Connector.IF_FAILURE);
        }
        if (startsWith("->")) {
            throw new SyntaxException(Messages.get("syntax.arrowOutsideBlock"));
        }
        if (startsWith("2>&1")) {
            pos += 4;
            return new Token.Redirection(RedirectedStream.ERR_TO_OUT, false);
        }
        if (startsWith(">=") || startsWith("==")) {
            pos += 2;
            return new Token.Word(input.substring(pos - 2, pos)); // operators of the short form of where
        }
        if (startsWith("2>>") || startsWith(">>")) {
            var stream = c == '2' ? RedirectedStream.ERR : RedirectedStream.OUT;
            pos += c == '2' ? 3 : 2;
            return new Token.Redirection(stream, true);
        }
        if (startsWith("2>") || c == '>') {
            var stream = c == '2' ? RedirectedStream.ERR : RedirectedStream.OUT;
            pos += c == '2' ? 2 : 1;
            return new Token.Redirection(stream, false);
        }
        switch (c) {
            case ';' -> {
                pos++;
                return new Token.Separator(Connector.ALWAYS);
            }
            case '|' -> {
                pos++;
                return new Token.Pipe();
            }
            case '&' -> {
                pos++;
                return new Token.Background();
            }
            case ')' -> throw new SyntaxException(Messages.get("syntax.unexpectedAt", ")", column(pos)), pos);
            case '}' -> throw new SyntaxException(Messages.get("syntax.unmatchedBrace", column(pos)), pos);
            case '=' -> throw new SyntaxException(Messages.get("syntax.unexpectedEquals", column(pos)), pos);
            default -> { }
        }
        if (statement) {
            var assignment = assignment();
            if (assignment != null) {
                return assignment;
            }
        }
        Token token;
        if (head ? expressionAt(input, pos, context) : argumentExpressionAt()) {
            var scanned = ExpressionParser.scan(input, pos,
                    head ? ExpressionParser.Mode.STATEMENT : ExpressionParser.Mode.ARGUMENT, context);
            pos = scanned.end();
            token = new Token.Expr(scanned.value());
        } else {
            token = word(!head);
        }
        return head ? token : glue(token);
    }

    /**
     * The pieces written without a blank after {@code first} are one word (FR-32c): {@code "my docs"/*},
     * {@code $dir/*.txt}, {@code --message="a b"}, {@code x"y"z}. Only plain text, a quoted text and a variable
     * start or go on a compound word, and a subshell {@code $( … )} (FR-83); a group, a block or a Java call ends the
     * word, as before.
     */
    private Token glue(Token first) {
        if (!isPiece(first) || !continues()) {
            return first;
        }
        List<Token> pieces = new ArrayList<>();
        pieces.add(first);
        while (continues()) {
            pieces.add(piece(pieces.getLast()));
        }
        return new Token.Compound(pieces);
    }

    private static boolean isPiece(Token token) {
        return token instanceof Token.Word || token instanceof Token.Expr(var expression)
                && (expression instanceof Ast.StringExpression || expression instanceof Ast.VariableExpression
                    || expression instanceof Ast.Subshell); // $(cd build; $pwd)/out is one path (FR-83)
    }

    /** The word goes on at the current position: not at a blank, a separator, an operator or a bracket. */
    private boolean continues() {
        return !atEnd() && (peek() == '"' || !isWordEnd(input, pos));
    }

    /**
     * The piece at the current position: a quoted text, a subshell, a variable (only right after a quoted text, a
     * variable or a subshell: in the middle of plain text, {@code $name} is plain text as before, {@code grep foo$}), or
     * plain text.
     */
    private Token piece(Token previous) {
        // in plain text, $name stays text (grep foo$, a$b), but $( … ) is a subshell wherever it is: x$(pwd)
        if (peek() == '"' || isSubshellStart(pos) || !(previous instanceof Token.Word) && peek() == '$'
                && isVariableStart(pos + 1)) {
            var scanned = ExpressionParser.scan(input, pos, ExpressionParser.Mode.ARGUMENT, context);
            pos = scanned.end();
            return new Token.Expr(scanned.value());
        }
        return word(true);
    }

    private boolean isSubshellStart(int at) {
        return input.startsWith("$(", at);
    }

    /** {@code $name =} (but not {@code $name ==}). */
    private Token.AssignTo assignment() {
        if (peek() != '$' || !isVariableStart(pos + 1)) {
            return null;
        }
        int end = pos + 1;
        while (end < input.length() && (Character.isLetterOrDigit(input.charAt(end)) || input.charAt(end) == '_')) {
            end++;
        }
        int after = Scanning.skipBlanks(input, end);
        if (after < input.length() && input.charAt(after) == '=' && !input.startsWith("==", after)) {
            String name = input.substring(pos + 1, end);
            pos = after + 1;
            return new Token.AssignTo(name);
        }
        return null;
    }

    /**
     * Does an expression start at {@code at}, in command position? Variables, strings, groups,
     * blocks, lists and conversions, characters, numbers and unit literals (a word such as {@code 7z} that only starts with a
     * digit is a command), {@code true}/{@code false}/{@code null}/{@code now},
     * {@code new Class(…)}, and qualified names attached to {@code (} or designating a class or a static
     * field ({@code Math.max(3, 7)}, {@code java.lang.Math.PI}). Otherwise it is a command
     * ({@code java -version}, {@code notepad.exe x}).
     */
    public static boolean expressionAt(String input, int at, Predicate<String> staticNames) {
        return expressionAt(input, at, ParseContext.of(staticNames));
    }

    public static boolean expressionAt(String input, int at, ParseContext context) {
        if (at >= input.length()) {
            return false;
        }
        char c = input.charAt(at);
        if (c == '$') {
            return at + 1 < input.length()
                    && (isIdentifierStart(input.charAt(at + 1)) || input.charAt(at + 1) == '?' || input.charAt(at + 1) == '(');
        }
        if (c == '"' || c == '(' || c == '{' || c == '[' || c == '\'') {
            return true;
        }
        if (Character.isDigit(c)) {
            // A number, or a unit literal; a word that only starts with a digit is a program (7z, 2to3, 7z.exe). Only the run of
            // letters, digits, '_' and '.' is looked at: an operator ends it, so 3+4 and 10*2 are still expressions.
            int end = at;
            while (end < input.length() && (Character.isLetterOrDigit(input.charAt(end))
                    || input.charAt(end) == '_' || input.charAt(end) == '.')) {
                end++;
            }
            return Units.looksLikeLiteral(input.substring(at, end));
        }
        if (!isIdentifierStart(c)) {
            return false;
        }
        int end = at;
        while (end < input.length() && !isWordEnd(input, end)) {
            end++;
        }
        String word = input.substring(at, end);
        if (KEYWORDS.contains(word) || METHOD_REFERENCE.matcher(input).region(at, input.length()).lookingAt()) {
            return true;
        }
        if (word.equals("new") && end < input.length() && isBlank(input.charAt(end))) {
            int next = Scanning.skipBlanks(input, end);
            return next < input.length() && isIdentifierStart(input.charAt(next));
        }
        Matcher qualified = QUALIFIED.matcher(input).region(at, input.length());
        if (qualified.lookingAt()) {
            int chainEnd = qualified.end();
            if (chainEnd < input.length() && input.charAt(chainEnd) == '(') {
                return true;
            }
            return chainEnd == end && context.startsExpression(input.substring(at, chainEnd));
        }
        return context.isParameter(word);
    }

    /** As an argument: variable, string, group, block, or attached Java call ({@code Path.of("x")}). */
    private boolean argumentExpressionAt() {
        char c = peek();
        if (c == '$') {
            return isVariableStart(pos + 1) || pos + 1 < input.length() && input.charAt(pos + 1) == '('; // $( … ), FR-83
        }
        if (c == '"' || c == '(' || c == '{') {
            return true;
        }
        if (METHOD_REFERENCE.matcher(input).region(pos, input.length()).lookingAt()) {
            return true; // map FileEntry::name
        }
        Matcher qualified = QUALIFIED.matcher(input).region(pos, input.length());
        return qualified.lookingAt() && qualified.end() < input.length() && input.charAt(qualified.end()) == '(';
    }

    /** @param beforeSubshell an argument: the text ends before a {@code $(}, which is the next piece of the word (FR-83) */
    private Token.Word word(boolean beforeSubshell) {
        int start = pos;
        while (!atEnd() && !isWordEnd(input, pos) && !(beforeSubshell && pos > start && isSubshellStart(pos))) {
            pos++;
        }
        return new Token.Word(input.substring(start, pos));
    }

    private static boolean isWordEnd(String input, int at) {
        char c = input.charAt(at);
        return isBlank(c) || c == ';' || c == '|' || c == '"' || c == '>' || c == '(' || c == ')'
                || c == '{' || c == '}'
                || input.startsWith("&&", at) || isBackground(input, at)
                || (c == '2' && input.startsWith("2>", at) && (at == 0 || isBlank(input.charAt(at - 1))));
    }

    /** {@code &} followed by a blank, {@code ;} or the end of the line: background (FR-75). */
    private static boolean isBackground(String input, int at) {
        if (input.charAt(at) != '&' || at > 0 && input.charAt(at - 1) == '&') {
            return false;
        }
        int next = at + 1;
        return next == input.length() || isBlank(input.charAt(next)) || input.charAt(next) == ';';
    }

    /**
     * Separator: space, tab, end of line, but also non-breaking spaces (U+00A0, U+202F), which
     * the French keyboard easily produces when typing AltGr+Space right after {@code |} (AltGr+6).
     */
    public static boolean isBlank(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private List<Accessor> accessors() {
        List<Accessor> accessors = new ArrayList<>();
        while (!atEnd()) {
            if (peek() == '.' && pos + 1 < input.length() && isIdentifierStart(input.charAt(pos + 1))) {
                pos++;
                accessors.add(new Accessor.Property(identifier()));
            } else if (peek() == '[') {
                accessors.add(new Accessor.Index(index()));
            } else {
                break;
            }
        }
        return List.copyOf(accessors);
    }

    private int index() {
        int open = pos++;
        int start = pos;
        if (!atEnd() && peek() == '-') {
            pos++;
        }
        while (!atEnd() && Character.isDigit(peek())) {
            pos++;
        }
        if (atEnd() || peek() != ']' || pos == start || input.substring(start, pos).equals("-")) {
            throw new SyntaxException(Messages.get("syntax.invalidIndex", column(open)), open);
        }
        int value;
        try {
            value = Integer.parseInt(input.substring(start, pos));
        } catch (NumberFormatException _) {
            throw new SyntaxException(Messages.get("syntax.numberTooLarge", input.substring(start, pos)));
        }
        pos++; // ]
        return value;
    }

    private String identifier() {
        int start = pos;
        if (!atEnd() && (peek() == '?' || peek() == '_') && (pos + 1 >= input.length()
                || !Character.isLetterOrDigit(input.charAt(pos + 1)))) {
            pos++;
            return input.substring(start, pos); // $? and $_
        }
        while (!atEnd() && (Character.isLetterOrDigit(peek()) || peek() == '_')) {
            pos++;
        }
        return input.substring(start, pos);
    }

    private boolean isVariableStart(int at) {
        return at < input.length() && (isIdentifierStart(input.charAt(at)) || input.charAt(at) == '?');
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    /** String starting at {@code start}, with its parts, and the position following it. */
    static Scanned<List<StringPart>> stringAt(String input, int start, ParseContext context) {
        var lexer = new Lexer(input, context);
        lexer.pos = start;
        List<StringPart> parts = lexer.string();
        return new Scanned<>(parts, lexer.pos);
    }

    /** Element read and the position following it. */
    record Scanned<T>(T value, int end) { }

    /** {@code "…"}: Java escapes, {@code $var.prop[0]} and {@code $( … )} interpolated. */
    private List<StringPart> string() {
        if (startsWith("\"\"\"")) {
            return textBlock();
        }
        int open = pos++;
        List<StringPart> parts = new ArrayList<>();
        var text = new StringBuilder();
        while (true) {
            if (atEnd()) {
                throw new SyntaxException(Messages.get("syntax.unclosedString", column(open)), open);
            }
            char c = input.charAt(pos++);
            switch (c) {
                case '"' -> {
                    if (!text.isEmpty() || parts.isEmpty()) {
                        parts.add(new StringPart.Text(text.toString()));
                    }
                    return List.copyOf(parts);
                }
                case '\\' -> text.append(escape());
                case '$' -> {
                    if (isVariableStart(pos) || (!atEnd() && peek() == '(')) {
                        if (!text.isEmpty()) {
                            parts.add(new StringPart.Text(text.toString()));
                            text.setLength(0);
                        }
                        if (peek() == '(') {
                            var group = ExpressionParser.subshell(input, pos - 1, context); // FR-83
                            pos = group.end();
                            parts.add(new StringPart.Embedded(group.value()));
                        } else {
                            String name = identifier();
                            parts.add(new StringPart.Interpolation(name, accessors()));
                        }
                    } else {
                        text.append('$');
                    }
                }
                default -> text.append(c);
            }
        }
    }

    /**
     * Text block {@code """…"""} (FR-33b): as in Java, it starts with a line break and
     * the common indentation is removed; escapes and interpolations apply within it.
     */
    private List<StringPart> textBlock() {
        int open = pos;
        int at = pos + 3;
        while (at < input.length() && (input.charAt(at) == ' ' || input.charAt(at) == '\t')) {
            at++;
        }
        if (at < input.length() && input.charAt(at) == '\r') {
            at++;
        }
        if (at >= input.length() || input.charAt(at) != '\n') {
            throw new SyntaxException(Messages.get("syntax.textBlockOpening", column(open)), open);
        }
        int contentStart = at + 1;
        int close = contentStart;
        while (true) {
            close = input.indexOf("\"\"\"", close);
            if (close < 0) {
                throw new SyntaxException(Messages.get("syntax.unclosedTextBlock", column(open)), open);
            }
            if (!escaped(close)) {
                break;
            }
            close++;
        }
        String content = input.substring(contentStart, close).replace("\r\n", "\n").stripIndent();
        pos = close + 3;
        // Quotes in the content are text: escape them to reuse the string parsing.
        var quoted = new StringBuilder("\"");
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '"' && !escaped(content, i)) {
                quoted.append('\\');
            }
            quoted.append(c);
        }
        quoted.append('"');
        return stringAt(quoted.toString(), 0, context).value();
    }

    private boolean escaped(int at) {
        return escaped(input, at);
    }

    /** Is the character at {@code at} preceded by an odd number of backslashes? */
    private static boolean escaped(String text, int at) {
        int count = 0;
        for (int i = at - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            count++;
        }
        return count % 2 == 1;
    }

    private String escape() {
        if (atEnd()) {
            throw new SyntaxException(Messages.get("syntax.trailingBackslash"));
        }
        char c = input.charAt(pos++);
        return switch (c) {
            case '\\' -> "\\";
            case '"' -> "\"";
            case '$' -> "$";
            case 'n' -> "\n";
            case 't' -> "\t";
            case 'r' -> "\r";
            case 'b' -> "\b";
            case 'f' -> "\f";
            case '0' -> "\0";
            case 'u' -> unicodeEscape();
            default -> throw new SyntaxException(Messages.get("syntax.unknownEscape.string", c));
        };
    }

    private String unicodeEscape() {
        if (pos + 4 > input.length()) {
            throw new SyntaxException(Messages.get("syntax.incompleteUnicodeEscape"));
        }
        String hex = input.substring(pos, pos + 4);
        int value = hex4(hex);
        if (value < 0) {
            throw new SyntaxException(Messages.get("syntax.invalidUnicodeEscape", hex));
        }
        pos += 4;
        return String.valueOf((char) value);
    }

    /** The value of four hexadecimal digits, and nothing else ({@code Integer.parseInt} accepts a sign); -1 if it is not. */
    static int hex4(String hex) {
        int value = 0;
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            int digit = c < 128 ? Character.digit(c, 16) : -1;
            if (digit < 0) {
                return -1;
            }
            value = value * 16 + digit;
        }
        return hex.length() == 4 ? value : -1;
    }

    private void skipWhitespace() {
        while (!atEnd() && isBlank(peek())) {
            pos++;
        }
    }

    private boolean startsWith(String s) {
        return input.startsWith(s, pos);
    }

    private char peek() {
        return input.charAt(pos);
    }

    private boolean atEnd() {
        return pos >= input.length();
    }

    /** The position that a message gives: the column in characters, not in UTF-16 units (an emoji is one). */
    private int column(int index) {
        return input.codePointCount(0, Math.min(index, input.length())) + 1;
    }
}
