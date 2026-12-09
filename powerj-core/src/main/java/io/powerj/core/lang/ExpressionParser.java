package io.powerj.core.lang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.powerj.core.lang.Ast.Expression;
import io.powerj.core.lang.Ast.Operator;

/**
 * Parses expressions with Java syntax (specification FR-32, FR-33, §3.13): content of a block
 * {@code { … }}, with its local variables (FR-81), and expressions placed in a command line ({@code Math.max(3, 7)},
 * {@code $l.size()}, {@code new File("x")}, {@code (ls).name}).
 * <p>
 * Precedence, from lowest to highest: ternary, {@code ||}, {@code &&}, equality, comparison,
 * addition, multiplication, unary and {@code [type]} conversion, access ({@code .name}, {@code .method(…)},
 * {@code [i]}, and {@code $f(…)}: the call of the block held by a variable, FR-80).
 * <p>
 * In a command line, outside parentheses, an expression stops where the command syntax resumes:
 * {@code |}, {@code ;}, {@code &&}, {@code ||}, {@code >} (redirection), or a word that is not
 * an operator. Accesses are written attached there ({@code $l.size()}, not {@code $l .size()}).
 */
public final class ExpressionParser {

    /** Context of the expression. */
    public enum Mode {
        /** Content of a block or of parentheses: full grammar. */
        BLOCK,
        /** Start of statement: operators allowed, except those that have a command meaning. */
        STATEMENT,
        /** Command argument: a value and its accesses, without operators. */
        ARGUMENT
    }

    /** Lexical element of an expression; {@code at} and {@code end} delimit its text. */
    private sealed interface Tok {
        int at();

        int end();
    }

    private record Value(Object value, int at, int end) implements Tok { }

    private record Text(List<StringPart> parts, int at, int end) implements Tok { }

    private record Ident(String name, int at, int end) implements Tok { }

    private record Variable(String name, int at, int end) implements Tok { }

    private record Symbol(String text, int at, int end) implements Tok { }

    /** Symbols, longest first. */
    private static final List<String> SYMBOLS = List.of("->", "::", "==", "!=", "<=", ">=", "&&", "||",
            "<", ">", "+", "-", "*", "/", "%", "!", "?", ":", "(", ")", "[", "]", "{", "}", ",", ".");

    /** Operators that, outside parentheses in a command line, belong to the command syntax. */
    private static final Set<String> COMMAND_OPERATORS = Set.of("&&", "||", ">", ">=");

    private static final Set<String> PRIMITIVES = Set.of("boolean", "byte", "char", "short", "int", "long",
            "float", "double");

    private final String input;
    private final Mode mode;
    private ParseContext context;
    private int pos;
    private int depth;
    /**
     * A bare name that is neither a class nor a parameter was read: a command, as a line would read it. Set while the
     * content of a {@code $( … )} is tried as one expression ({@link #wholeExpression}).
     */
    private boolean unknownName;
    private Tok lookahead;

    private ExpressionParser(String input, int start, Mode mode, ParseContext context) {
        this.input = input;
        this.pos = start;
        this.mode = mode;
        this.context = context;
    }

    /** Parses the complete content of a block. */
    public static Expression parse(String source) {
        return parse(source, ParseContext.NONE);
    }

    /**
     * Parses the complete content of a block.
     *
     * @param staticNames recognizes qualified names designating a class or a static field
     *                    ({@code Math.PI}), for commands placed in parentheses
     */
    public static Expression parse(String source, Predicate<String> staticNames) {
        return parse(source, ParseContext.of(staticNames));
    }

    /**
     * Parses the complete content of a block: an expression, or local variables and expressions separated by {@code ;}
     * followed by the value of the block (FR-81).
     */
    public static Expression parse(String source, ParseContext context) {
        return parse(source, context, List.of());
    }

    /** The body of a lambda that has these parameters: it may reassign them, not those of an enclosing lambda. */
    private static Expression parse(String source, ParseContext context, List<String> parameters) {
        var parser = new ExpressionParser(source, 0, Mode.BLOCK, context.withParameters(parameters));
        if (parser.atEnd()) {
            throw new SyntaxException(Messages.get("syntax.emptyBlock"));
        }
        try {
            return parser.body(parameters);
        } catch (SyntaxException e) {
            throw e.withoutOffset(); // the positions are those of the block, not of the line
        }
    }

    /** Parsed block {@code { source }}: lambda ({@code f -> …}) or {@code $_} block. */
    public static Expression block(String source) {
        return function(source, ParseContext.NONE);
    }

    /** Content of a block: lambda if the text starts with parameters and {@code ->}, otherwise {@code $_} block. */
    public static Expression function(String source, Predicate<String> staticNames) {
        return function(source, ParseContext.of(staticNames));
    }

    public static Expression function(String source, ParseContext context) {
        Matcher header = LAMBDA_HEADER.matcher(source);
        if (header.lookingAt()) {
            List<String> parameters = parameters(header);
            String body = source.substring(header.end());
            if (body.isBlank()) {
                throw new SyntaxException(Messages.get("syntax.lambdaBodyExpected"));
            }
            return new Ast.Lambda(source.strip(), parameters, parse(body, context, parameters));
        }
        return new Ast.BlockExpression(source.strip(), parse(source, context));
    }

    /**
     * Lambda header ({@code f ->}, {@code (a, b) ->}) starting at {@code at}: its parameters and the
     * position following {@code ->}.
     */
    public static Optional<Map.Entry<List<String>, Integer>> lambdaHeader(String input, int at) {
        Matcher header = LAMBDA_HEADER.matcher(input).region(at, input.length());
        if (!header.lookingAt()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Map.entry(parameters(header), header.end()));
        } catch (SyntaxException e) {
            return Optional.empty();
        }
    }

    /** {@code f ->}, {@code (a, b) ->}, {@code () ->} at the start of the text. */
    private static final Pattern LAMBDA_HEADER = Pattern.compile(
            "\\s*(?:([\\p{L}_][\\p{L}\\p{N}_]*)|\\(\\s*([\\p{L}_][\\p{L}\\p{N}_]*(?:\\s*,\\s*[\\p{L}_][\\p{L}\\p{N}_]*)*)?\\s*\\))\\s*->");

    private static List<String> parameters(Matcher header) {
        if (header.group(1) != null) {
            return List.of(header.group(1));
        }
        if (header.group(2) == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (String name : header.group(2).split(",")) {
            String trimmed = name.strip();
            if (names.contains(trimmed)) {
                throw new SyntaxException(Messages.get("syntax.duplicateLambdaParameter", trimmed));
            }
            names.add(trimmed);
        }
        return names;
    }

    /**
     * Parses the expression starting at {@code start} in a command line, and indicates where it
     * stops.
     */
    static Lexer.Scanned<Expression> scan(String input, int start, Mode mode, ParseContext context) {
        var parser = new ExpressionParser(input, start, mode, context);
        Expression expression = mode == Mode.ARGUMENT ? parser.postfix(parser.primary()) : parser.expression();
        return new Lexer.Scanned<>(expression, parser.pos);
    }

    /** Subshell {@code $( … )} whose {@code $} is at {@code dollar} (FR-83); used for the {@code $( … )} of a string. */
    static Lexer.Scanned<Expression> subshell(String input, int dollar, ParseContext context) {
        var parser = new ExpressionParser(input, dollar, Mode.BLOCK, context);
        Tok token = parser.next();
        Expression expression = parser.subshell(token);
        return new Lexer.Scanned<>(expression, parser.pos);
    }

    // --- Grammar ---

    /**
     * Content of a block (FR-81): {@code { item ";" } [ "return" ] expression [ ";" ]}, an item being a local variable
     * {@code var name = expression}, the reassignment {@code name = expression} of a local or of a parameter of the
     * lambda, or an expression evaluated for its effect. A newline is a blank: only {@code ;} ends an item. Each local
     * is known to what follows it as a lambda parameter is ({@link ParseContext#isParameter}), so that
     * {@code (s.length())} is an expression, not a command.
     *
     * @param parameters those of the lambda whose body this is, which it may reassign
     */
    private Expression body(List<String> parameters) {
        ParseContext enclosing = context;
        var variables = new Variables(parameters);
        try {
            List<Ast.BlockItem> items = new ArrayList<>();
            while (true) {
                Tok first = peek();
                refuseStatement(first);
                if (isWord(first, "var") && declares(first)) {
                    Ast.LocalVariable local = localVariable();
                    variables.use(local.value(), first.at());
                    variables.declare(local.name());
                    items.add(local);
                    continue;
                }
                if (first instanceof Ident(var name, var at, _) && isSymbol(tokenAfter(first), "=")
                        && context.isParameter(name)) {
                    items.add(assignment(name, at, variables));
                    continue;
                }
                if (isWord(first, "return")) {
                    Tok keyword = next();
                    if (atEnd() || isSymbol(peek(), ";")) {
                        throw new SyntaxException(Messages.get("syntax.returnValueExpected", column(keyword.at())),
                                keyword.at());
                    }
                    Expression result = expression();
                    accept(";");
                    if (!atEnd()) {
                        throw new SyntaxException(Messages.get("syntax.codeAfterReturn", column(peek().at())), peek().at());
                    }
                    variables.use(result, first.at());
                    return withItems(items, result);
                }
                Expression expression = expression();
                variables.use(expression, first.at());
                if (atEnd()) {
                    return withItems(items, expression);
                }
                if (!accept(";")) {
                    throw misplaced(expression, peek(), variables);
                }
                if (atEnd()) {
                    return withItems(items, expression);
                }
                items.add(new Ast.Effect(expression));
            }
        } finally {
            context = enclosing;
        }
    }

    /**
     * The variables of a body, for the rule of Java (FR-81): a variable that the body reassigns is used by none of the
     * blocks and lambdas written in it, whether they come before or after the reassignment.
     */
    private final class Variables {

        /** The parameters of the lambda and the locals declared so far: those the body may reassign. */
        private final Set<String> own;
        private final Set<String> reassigned = new HashSet<>();
        private final Set<String> captured = new HashSet<>();

        Variables(List<String> parameters) {
            own = new HashSet<>(parameters);
        }

        boolean owns(String name) {
            return own.contains(name);
        }

        void declare(String name) {
            own.add(name);
        }

        /** The item that starts at {@code at} holds {@code expression}: the variables that its blocks use. */
        void use(Expression expression, int at) {
            for (String name : Captures.in(expression, own)) {
                if (reassigned.contains(name)) {
                    throw reassignedCaptured(name, at);
                }
                captured.add(name);
            }
        }

        /** {@code name = …}, the name being at {@code at}. */
        void reassign(String name, int at) {
            if (captured.contains(name)) {
                throw reassignedCaptured(name, at);
            }
            reassigned.add(name);
        }

        private SyntaxException reassignedCaptured(String name, int at) {
            return new SyntaxException(Messages.get("syntax.reassignedCaptured", name, column(at)), at);
        }
    }

    /**
     * {@code name = value;}: a new value for a local or a parameter of the lambda, as in Java (FR-81). A variable of an
     * enclosing block is read, not reassigned.
     */
    private Ast.Assignment assignment(String name, int at, Variables variables) {
        if (!variables.owns(name)) {
            throw new SyntaxException(Messages.get("syntax.reassignEnclosing", name, column(at)), at);
        }
        next(); // name
        expect("=");
        variables.reassign(name, at);
        Expression value = expression();
        if (!atEnd() && !accept(";")) {
            throw unexpected(peek());
        }
        if (atEnd()) {
            throw new SyntaxException(Messages.get("syntax.blockEndsWithAssignment", name));
        }
        variables.use(value, at);
        return new Ast.Assignment(name, value);
    }

    /** The body: its value alone if it has no item, so that a body of one expression is that expression. */
    private static Expression withItems(List<Ast.BlockItem> items, Expression result) {
        return items.isEmpty() ? result : new Ast.BlockBody(items, result);
    }

    /** {@code var name = value;}: the local is known from the next item on, not in its own value. */
    private Ast.LocalVariable localVariable() {
        next(); // var
        Tok token = peek(); // there is one: declares() saw it
        if (token instanceof Variable(var name, var at, _)) {
            throw new SyntaxException(Messages.get("syntax.localVariableDollar", name, column(at)), at);
        }
        if (!(token instanceof Ident(var name, var at, _))) { // var =
            throw new SyntaxException(Messages.get("syntax.localVariableNameExpected", column(token.at())), token.at());
        }
        if (RESERVED_NAMES.contains(name)) {
            throw new SyntaxException(Messages.get("syntax.localVariableReserved", name, column(at)), at);
        }
        if (context.isParameter(name)) {
            throw new SyntaxException(Messages.get("syntax.localVariableDefined", name, column(at)), at);
        }
        next();
        expect("=");
        Expression value = expression();
        if (!atEnd() && !accept(";")) {
            throw unexpected(peek());
        }
        if (atEnd()) {
            throw new SyntaxException(Messages.get("syntax.blockEndsWithDeclaration", name));
        }
        context = context.withParameters(List.of(name));
        return new Ast.LocalVariable(name, value);
    }

    /** Words that cannot name a local: they would never be read as one. */
    private static final Set<String> RESERVED_NAMES = Set.of("var", "return", "true", "false", "null", "now", "new", "_",
            "if", "else", "for", "while", "do");

    /** Statements of Java that a block does not have (FR-81). */
    private static final Set<String> STATEMENTS = Set.of("if", "for", "while", "do");

    /** {@code if}, {@code for}, {@code while}, {@code do} at the start of an item; {@code String s =} (a typed local). */
    private void refuseStatement(Tok token) {
        if (!(token instanceof Ident(var word, var at, _))) {
            return;
        }
        if (STATEMENTS.contains(word)) {
            throw new SyntaxException(Messages.get("syntax.statementNotSupported", word, column(at)), at);
        }
        if (!word.equals("var") && !word.equals("return") && tokenAfter(token) instanceof Ident(var name, _, _)
                && isSymbol(tokenAfter(tokenAfter(token)), "=")) {
            throw new SyntaxException(Messages.get("syntax.typedLocalVariable", name, column(at)), at);
        }
    }

    /** {@code var} that starts a declaration ({@code var s =}, {@code var $s}, {@code var =}), not a name {@code var}. */
    private boolean declares(Tok var) {
        Tok after = tokenAfter(var);
        return after instanceof Ident || after instanceof Variable || isSymbol(after, "=");
    }

    /** The token after {@code token}, without moving; {@code null} at the end or if it cannot be read. */
    private Tok tokenAfter(Tok token) {
        if (token == null) {
            return null;
        }
        try {
            return scanToken(Scanning.skipBlanks(input, token.end()));
        } catch (SyntaxException e) {
            return null; // reported where it is read
        }
    }

    private static boolean isWord(Tok token, String word) {
        return token instanceof Ident(var name, _, _) && name.equals(word);
    }

    /**
     * What follows an item that is neither {@code ;} nor the end: {@code $s = …} on a local or a parameter is a
     * reassignment written with {@code $}, refused with its own message; anything else is unexpected.
     */
    private SyntaxException misplaced(Expression item, Tok token, Variables variables) {
        if (item instanceof Ast.VariableExpression(var name, var accessors) && accessors.isEmpty()
                && isSymbol(token, "=") && context.isParameter(name)) {
            String message = variables.owns(name)
                    ? Messages.get("syntax.reassignDollar", name, column(token.at()))
                    : Messages.get("syntax.reassignEnclosing", name, column(token.at()));
            return new SyntaxException(message, token.at());
        }
        return unexpected(token);
    }

    private Expression expression() {
        Expression condition = or();
        if (accept("?")) {
            depth++;
            Expression whenTrue = expression();
            expect(":");
            depth--;
            Expression whenFalse = expression();
            return new Ast.Conditional(condition, whenTrue, whenFalse);
        }
        return condition;
    }

    private Expression or() {
        Expression left = and();
        while (accept("||")) {
            left = new Ast.Binary(Operator.OR, left, and());
        }
        return left;
    }

    private Expression and() {
        Expression left = equality();
        while (accept("&&")) {
            left = new Ast.Binary(Operator.AND, left, equality());
        }
        return left;
    }

    private Expression equality() {
        Expression left = relational();
        while (true) {
            if (accept("==")) {
                left = new Ast.Binary(Operator.EQ, left, relational());
            } else if (accept("!=")) {
                left = new Ast.Binary(Operator.NE, left, relational());
            } else {
                return left;
            }
        }
    }

    private Expression relational() {
        Expression left = additive();
        while (true) {
            Operator op = accept("<") ? Operator.LT : accept("<=") ? Operator.LE
                    : accept(">") ? Operator.GT : accept(">=") ? Operator.GE : null;
            if (op == null) {
                return left;
            }
            left = new Ast.Binary(op, left, additive());
        }
    }

    private Expression additive() {
        Expression left = multiplicative();
        while (true) {
            Operator op = accept("+") ? Operator.ADD : accept("-") ? Operator.SUB : null;
            if (op == null) {
                return left;
            }
            left = new Ast.Binary(op, left, multiplicative());
        }
    }

    private Expression multiplicative() {
        Expression left = unary();
        while (true) {
            Operator op = accept("*") ? Operator.MUL : accept("/") ? Operator.DIV : accept("%") ? Operator.REM : null;
            if (op == null) {
                return left;
            }
            left = new Ast.Binary(op, left, unary());
        }
    }

    private Expression unary() {
        if (accept("!")) {
            return new Ast.Unary(Operator.NOT, unary());
        }
        if (accept("-")) {
            return new Ast.Unary(Operator.NEG, unary());
        }
        if (accept("+")) {
            return unary();
        }
        return postfix(primary());
    }

    private Expression postfix(Expression target) {
        Expression current = target;
        while (!atEnd()) {
            Tok token = peek();
            if (restricted() && token.at() != pos) {
                return current; // in a command line, a space ends the expression
            }
            if (isSymbol(token, ".")) {
                next();
                if (atEnd() || !(peek() instanceof Ident(var name, var at, _)) || restricted() && at != pos) {
                    throw located("syntax.nameExpectedAfterDot");
                }
                next();
                if (!atEnd() && isSymbol(peek(), "(") && peek().at() == pos) {
                    next();
                    current = new Ast.Invoke(current, name, callArguments());
                } else {
                    current = new Ast.Get(current, name);
                }
            } else if (isSpread(token)) {
                next(); // *
                next(); // .
                if (atEnd() || !(peek() instanceof Ident(var name, var at, _)) || at != pos) {
                    throw located("syntax.nameExpectedAfterSpread");
                }
                next();
                if (!atEnd() && isSymbol(peek(), "(") && peek().at() == pos) {
                    next();
                    current = new Ast.SpreadInvoke(current, name, callArguments());
                } else {
                    current = new Ast.SpreadGet(current, name);
                }
            } else if (isSymbol(token, "::")) {
                next();
                if (atEnd() || !(peek() instanceof Ident(var name, var at, _)) || restricted() && at != pos) {
                    throw located("syntax.methodNameExpected");
                }
                next();
                current = new Ast.MethodRef(current, name);
            } else if (isSymbol(token, "[")) {
                next();
                depth++;
                Expression index = expression();
                expect("]");
                depth--;
                current = new Ast.At(current, index);
            } else if (isSymbol(token, "(") && token.at() == pos && current instanceof Ast.CallBlock) {
                throw new SyntaxException(Messages.get("syntax.callOnCall", column(token.at())), token.at());
            } else {
                return current;
            }
        }
        return current;
    }

    /**
     * Arguments of a Java call, up to {@code )}: expressions or lambdas without braces
     * ({@code s -> s.length()}, {@code (a, b) -> a - b}).
     */
    private List<Expression> callArguments() {
        depth++;
        List<Expression> arguments = new ArrayList<>();
        if (!accept(")")) {
            do {
                arguments.add(lambdaOrExpression());
            } while (accept(","));
            expect(")");
        }
        depth--;
        return arguments;
    }

    private Expression lambdaOrExpression() {
        int start = Scanning.skipBlanks(input, pos);
        Matcher header = LAMBDA_HEADER.matcher(input).region(start, input.length());
        if (!header.lookingAt()) {
            return expression();
        }
        List<String> parameters = parameters(header);
        reset(header.end());
        ParseContext enclosing = context;
        context = enclosing.withParameters(parameters);
        Expression body;
        try {
            body = !atEnd() && isSymbol(peek(), "{") ? statementBody(peek(), parameters) : expression();
        } finally {
            context = enclosing;
        }
        return new Ast.Lambda(input.substring(start, pos).strip(), parameters, body);
    }

    /**
     * {@code s -> { … }} in a Java call: a statement lambda, as in Java, whose body is read as the content of a block
     * (FR-81); its value is that of the body, not a block. A lambda that returns a block writes {@code s -> ({ … })}.
     */
    private Expression statementBody(Tok brace, List<String> parameters) {
        int close = Scanning.matching(input, brace.at());
        if (close < 0) {
            throw new SyntaxException(Messages.get("syntax.unclosedBlock", column(brace.at())), brace.at());
        }
        String source = input.substring(brace.at() + 1, close);
        reset(close + 1);
        return parse(source, context, parameters);
    }

    /** Comma-separated arguments up to the closing symbol (the opening symbol has been consumed). */
    private List<Expression> arguments(String close) {
        depth++;
        List<Expression> arguments = new ArrayList<>();
        if (!accept(close)) {
            do {
                arguments.add(expression());
            } while (accept(","));
            expect(close);
        }
        depth--;
        return arguments;
    }

    private Expression primary() {
        if (atEnd()) {
            throw inContext("syntax.incompleteExpression");
        }
        Tok token = next();
        return switch (token) {
            case Value(var value, _, _) -> new Ast.Literal(value);
            case Text(var parts, _, _) -> new Ast.StringExpression(parts);
            case Variable(var name, _, var end) -> variableOrCall(name, end);
            case Ident(var name, _, _) when name.equals("true") -> new Ast.Literal(Boolean.TRUE);
            case Ident(var name, _, _) when name.equals("false") -> new Ast.Literal(Boolean.FALSE);
            case Ident(var name, _, _) when name.equals("null") -> new Ast.Literal(null);
            case Ident(var name, _, _) when name.equals("now") -> new Ast.Now();
            case Ident(var name, _, _) when name.equals("new") -> instantiation();
            case Ident(var name, var at, var end) -> {
                unknownName |= isCommandName(name, at, end);
                yield new Ast.Name(name);
            }
            case Symbol(var text, _, _) when text.equals("(") -> group(token);
            case Symbol(var text, _, _) when text.equals("$(") -> subshell(token);
            case Symbol(var text, _, _) when text.equals("[") -> castOrList(token);
            case Symbol(var text, _, _) when text.equals("{") -> block(token);
            case Symbol _ -> throw unexpected(token);
        };
    }

    /**
     * {@code $f}, or {@code $f(…)} if a {@code (} is written right after the name (FR-80): only a variable as written is
     * called, not {@code ($f)(…)}.
     */
    private Expression variableOrCall(String name, int end) {
        var variable = new Ast.VariableExpression(name, List.of());
        if (!atEnd() && isSymbol(peek(), "(") && peek().at() == end) {
            next();
            return new Ast.CallBlock(variable, callArguments());
        }
        return variable;
    }

    /** {@code new qualified.Name(arguments)}. */
    private Expression instantiation() {
        String type = qualifiedName();
        if (atEnd() || !isSymbol(peek(), "(")) {
            throw new SyntaxException(Messages.get("syntax.openParenExpectedAfterNew", type));
        }
        next();
        return new Ast.New(type, callArguments());
    }

    /** Class name after {@code new}. */
    private String qualifiedName() {
        if (atEnd() || !(peek() instanceof Ident(var first, _, _))) {
            throw located("syntax.classNameExpected");
        }
        next();
        var name = new StringBuilder(first);
        while (!atEnd() && isSymbol(peek(), ".") && peek().at() == pos) {
            next();
            if (atEnd() || !(peek() instanceof Ident(var part, _, _))) {
                throw located("syntax.nameExpectedAfterDot");
            }
            next();
            name.append('.').append(part);
        }
        return name.toString();
    }

    /**
     * {@code ( … )}: an expression ({@code (1 + 2)}, {@code (Math.max(1, 2))}) or a command pipeline
     * ({@code (ls)}, {@code (ls -r | where size > 1mb)}), as at the start of a line (FR-46).
     */
    private Expression group(Tok paren) {
        int open = paren.at();
        int close = Scanning.matching(input, open);
        if (close < 0) {
            throw new SyntaxException(Messages.get("syntax.missingCloseParen", column(open)), open);
        }
        int contentStart = Scanning.skipBlanks(input, open + 1);
        if (contentStart == close) {
            throw new SyntaxException(Messages.get("syntax.emptyParentheses"));
        }
        Expression inner = wholeExpression(contentStart, close, false);
        if (inner != null) {
            return inner;
        }
        Ast.Pipeline pipeline;
        try {
            pipeline = Parser.pipeline(input.substring(open + 1, close), context);
        } catch (SyntaxException e) {
            throw e.within(input, open + 1); // its positions are those of the group: move them into the line
        }
        reset(close + 1);
        return new Ast.SubExpression(pipeline);
    }

    /**
     * The content of a group that ends at {@code close} read as one expression, as Java reads it ({@code (1 + 2)},
     * {@code ($a > 1 && $b)}): its value, with the position after the {@code )}; {@code null}, with the position unknown,
     * if it is not one (a command, a value followed by a pipeline: {@code ($l | where { … })}).
     *
     * @param noCommand not one either if it holds a bare name that a line would read as a command
     *                  ({@code $($ok && pwd)}, FR-83); a group keeps its Java reading
     */
    private Expression wholeExpression(int contentStart, int close, boolean noCommand) {
        if (!Lexer.expressionAt(input, contentStart, context) || Scanning.hasTopLevelPipe(input, contentStart, close)) {
            return null;
        }
        depth++;
        boolean outer = unknownName;
        unknownName = false;
        try {
            Expression inner = expression();
            if (!(noCommand && unknownName) && !atEnd() && isSymbol(peek(), ")") && peek().at() == close) {
                next();
                return inner;
            }
            return null;
        } finally {
            depth--;
            unknownName = outer;
        }
    }

    /**
     * {@code $( … )}: a subshell (FR-83), whose statements run on a copy of the session. A content that is one expression
     * is read as in parentheses, so that {@code "$($n > 1)"} compares and {@code $($a && $b)} is a logical and, as before;
     * otherwise it is a list of statements, chained as on a line ({@link Parser#script}). It is not one expression when it
     * spans several statements of a line ({@code $(\n$x\n-1\n)} is {@code $x}, then {@code -1}) or holds a bare name that a
     * line would read as a command ({@code $($ok && pwd)} chains).
     */
    private Expression subshell(Tok dollar) {
        int open = dollar.at() + 1;
        int close = Scanning.matching(input, open);
        if (close < 0) {
            throw new SyntaxException(Messages.get("syntax.missingCloseParen", column(open)), open);
        }
        int contentStart = Scanning.skipBlanks(input, open + 1);
        if (contentStart == close) {
            throw new SyntaxException(Messages.get("syntax.emptyParentheses"));
        }
        // the subshells of one line are parsed once each: the outer one may read its content twice (as an expression,
        // then as statements), and without the memo each level would double the work of the ones inside it
        if (!SUBSHELLS.isBound()) {
            return ScopedValue.where(SUBSHELLS, new HashMap<>()).call(() -> subshell(dollar));
        }
        var key = new SubshellText(input.substring(open, close + 1), context);
        Object parsed = SUBSHELLS.get().get(key);
        if (parsed == null) {
            parsed = subshellContent(open, contentStart, close);
            SUBSHELLS.get().put(key, parsed);
        }
        reset(close + 1);
        if (parsed instanceof SyntaxException e) {
            throw e.within(input, open + 1); // its positions are those of the content: move them into the line
        }
        return (Ast.Subshell) parsed;
    }

    /** The subshells already parsed, by their text and what the parser knew, while a line is parsed. */
    private static final ScopedValue<Map<SubshellText, Object>> SUBSHELLS = ScopedValue.newInstance();

    /** A subshell {@code $( … )}, parentheses included, read with {@code context}. */
    private record SubshellText(String text, ParseContext context) {}

    /**
     * The content of the subshell {@code $(} at {@code open}: its {@link Ast.Subshell}, or the {@link SyntaxException}
     * that it holds, whose positions are those of the content, from {@code open + 1}.
     */
    private Object subshellContent(int open, int contentStart, int close) {
        reset(open + 1);
        Expression single = null;
        String content = input.substring(contentStart, close).stripTrailing();
        // several statements, separated by ; or by lines, are never one expression: not tried
        if (!Scanning.hasTopLevelSemicolon(input, contentStart, close) && Scanning.statementBreaks(content).equals(content)) {
            try {
                single = wholeExpression(contentStart, close, true);
            } catch (SyntaxException e) {
                single = null; // not an expression: the statements say what is wrong
            }
        }
        if (single != null) {
            var statement = new Ast.Statement(Optional.empty(),
                    new Ast.Pipeline(List.of(new Ast.Stage(new Ast.ExpressionBody(single), false)), List.of()));
            return new Ast.Subshell(new Ast.Script(List.of(new Ast.Step(Connector.ALWAYS, statement))));
        }
        try {
            return new Ast.Subshell(Parser.script(input.substring(open + 1, close), context));
        } catch (SyntaxException e) {
            return e;
        }
    }

    /**
     * Would a line read the name {@code name} at {@code [at, end[} as a command (FR-83)? Not a class or a static field,
     * not a parameter, not a call ({@code f(…)}, {@code a.b.c(…)}), not a method reference: {@code pwd}, {@code ls -l},
     * {@code out.txt} after a {@code >}, as {@link Lexer#expressionAt} reads a dotted name.
     */
    private boolean isCommandName(String name, int at, int end) {
        if (context.startsExpression(name) || end < input.length() && "(:".indexOf(input.charAt(end)) >= 0) {
            return false;
        }
        if (end >= input.length() || input.charAt(end) != '.') {
            return true;
        }
        int chainEnd = end;
        while (chainEnd < input.length() && (Character.isLetterOrDigit(input.charAt(chainEnd))
                || input.charAt(chainEnd) == '_' || input.charAt(chainEnd) == '.')) {
            chainEnd++;
        }
        String chain = input.substring(at, chainEnd);
        boolean called = chainEnd < input.length() && input.charAt(chainEnd) == '(';
        return !called && !context.startsExpression(chain);
    }

    /** {@code [type] value} (conversion) or {@code [1, 2, 3]} (list). */
    private Expression castOrList(Tok bracket) {
        int start = Scanning.skipBlanks(input, bracket.at() + 1);
        int end = start;
        while (end < input.length() && (Character.isJavaIdentifierPart(input.charAt(end)) || input.charAt(end) == '.')) {
            end++;
        }
        int closing = Scanning.skipBlanks(input, end);
        if (end > start && Character.isJavaIdentifierStart(input.charAt(start))
                && closing < input.length() && input.charAt(closing) == ']') {
            String type = input.substring(start, end);
            int after = Scanning.skipBlanks(input, closing + 1);
            String simpleName = lastPart(type); // empty for "[a.] x", which is not a type
            if (isOperandStart(after) && (PRIMITIVES.contains(type)
                    || !simpleName.isEmpty() && Character.isUpperCase(simpleName.charAt(0)))) {
                reset(closing + 1);
                return new Ast.Cast(type, unary());
            }
        }
        return new Ast.ListLiteral(arguments("]"));
    }

    private boolean isOperandStart(int at) {
        if (at >= input.length()) {
            return false;
        }
        char c = input.charAt(at);
        return c == '$' || c == '"' || c == '\'' || c == '(' || c == '[' || c == '{' || c == '!' || c == '-'
                || Character.isLetterOrDigit(c) || c == '_';
    }

    private static String lastPart(String qualified) {
        return qualified.substring(qualified.lastIndexOf('.') + 1);
    }

    /** {@code { … }}: block evaluated later ({@code ScriptBlock}). */
    private Expression block(Tok brace) {
        int close = Scanning.matching(input, brace.at());
        if (close < 0) {
            throw new SyntaxException(Messages.get("syntax.unclosedBlock", column(brace.at())), brace.at());
        }
        String source = input.substring(brace.at() + 1, close);
        reset(close + 1);
        return function(source, context);
    }

    // --- Utilities ---

    /** Outside parentheses in a command line. */
    private boolean restricted() {
        return depth == 0 && mode != Mode.BLOCK;
    }

    private boolean accept(String symbol) {
        if (atEnd() || !isSymbol(peek(), symbol)) {
            return false;
        }
        if (restricted() && (mode == Mode.ARGUMENT || COMMAND_OPERATORS.contains(symbol))) {
            return false; // command syntax: redirection, chaining
        }
        next();
        return true;
    }

    private void expect(String symbol) {
        if (atEnd() || !isSymbol(peek(), symbol)) {
            throw atEnd() ? inContext("syntax.missing", symbol) : located("syntax.expected", symbol);
        }
        next();
    }

    /** {@code *.} attached to a name: "spread" operator ({@code $f*.name}), not a multiplication. */
    private boolean isSpread(Tok token) {
        int at = token.at();
        return isSymbol(token, "*") && at + 2 < input.length() && input.charAt(at + 1) == '.'
                && Character.isJavaIdentifierStart(input.charAt(at + 2));
    }

    private static boolean isSymbol(Tok token, String symbol) {
        return token instanceof Symbol(var text, _, _) && text.equals(symbol);
    }

    private SyntaxException unexpected(Tok token) {
        if (isSymbol(token, "=")) {
            return new SyntaxException(Messages.get("syntax.equalsInExpression", column(token.at())), token.at());
        }
        String text = input.substring(token.at(), token.end());
        return new SyntaxException(Messages.get("syntax.unexpectedAt", text, column(token.at())), token.at());
    }

    /**
     * Error {@code key + ".end"} at the end of the expression, otherwise {@code key + ".at"} with the
     * position of the next token as last argument.
     */
    private SyntaxException located(String key, Object... args) {
        if (atEnd()) {
            return new SyntaxException(Messages.get(key + ".end", args));
        }
        Object[] withPosition = Arrays.copyOf(args, args.length + 1);
        withPosition[args.length] = peek().at() + 1;
        return new SyntaxException(Messages.get(key + ".at", withPosition));
    }

    /** Error {@code key}, or {@code key + ".block"} with the block source as last argument in a block. */
    private SyntaxException inContext(String key, Object... args) {
        if (mode != Mode.BLOCK) {
            return new SyntaxException(Messages.get(key, args));
        }
        Object[] withSource = Arrays.copyOf(args, args.length + 1);
        withSource[args.length] = input.strip();
        return new SyntaxException(Messages.get(key + ".block", withSource));
    }

    private void reset(int position) {
        pos = position;
        lookahead = null;
    }

    private boolean atEnd() {
        return peek() == null;
    }

    private Tok peek() {
        if (lookahead == null) {
            lookahead = scanToken(Scanning.skipBlanks(input, pos));
        }
        return lookahead;
    }

    private Tok next() {
        Tok token = peek();
        pos = token.end();
        lookahead = null;
        return token;
    }

    // --- Tokenizing ---

    private Tok scanToken(int start) {
        if (start >= input.length()) {
            return null;
        }
        char c = input.charAt(start);
        if (c == '"') {
            var scanned = Lexer.stringAt(input, start, context);
            return new Text(scanned.value(), start, scanned.end());
        }
        if (c == '\'') {
            var scanned = character(start);
            return new Value(scanned.value(), start, scanned.end());
        }
        if (c == '$' && start + 1 < input.length() && input.charAt(start + 1) == '(') {
            return new Symbol("$(", start, start + 1); // a subshell (FR-83): its ( is read with its content
        }
        if (c == '$') {
            return variable(start);
        }
        if (Character.isDigit(c)) {
            return number(start);
        }
        if (Character.isJavaIdentifierStart(c)) {
            int end = start;
            while (end < input.length() && Character.isJavaIdentifierPart(input.charAt(end))) {
                end++;
            }
            return new Ident(input.substring(start, end), start, end);
        }
        for (String symbol : SYMBOLS) {
            if (input.startsWith(symbol, start)) {
                return new Symbol(symbol, start, start + symbol.length());
            }
        }
        // Character outside an expression (|, ;, =…): depending on context, end of the expression or error.
        return new Symbol(String.valueOf(c), start, start + 1);
    }

    private Tok variable(int dollar) {
        int start = dollar + 1;
        int end = start;
        if (end < input.length() && (input.charAt(end) == '_' || input.charAt(end) == '?')
                && (end + 1 >= input.length() || !Character.isLetterOrDigit(input.charAt(end + 1)))) {
            return new Variable(input.substring(start, end + 1), dollar, end + 1); // $_ and $?
        }
        while (end < input.length() && (Character.isLetterOrDigit(input.charAt(end)) || input.charAt(end) == '_')) {
            end++;
        }
        if (end == start) {
            throw new SyntaxException(Messages.get("syntax.variableNameExpected", column(dollar)), dollar);
        }
        return new Variable(input.substring(start, end), dollar, end);
    }

    /** Integer, decimal, {@code L} suffix, or unit literal ({@code 10kb}, {@code 7d}). */
    private Tok number(int start) {
        int end = start;
        while (end < input.length() && Character.isDigit(input.charAt(end))) {
            end++;
        }
        if (end + 1 < input.length() && input.charAt(end) == '.' && Character.isDigit(input.charAt(end + 1))) {
            end++;
            while (end < input.length() && Character.isDigit(input.charAt(end))) {
                end++;
            }
        }
        String digits = input.substring(start, end);
        int suffixStart = end;
        while (end < input.length() && Character.isLetter(input.charAt(end))) {
            end++;
        }
        String suffix = input.substring(suffixStart, end);
        try {
            if (suffix.isEmpty()) {
                if (digits.contains(".")) {
                    return new Value(Double.valueOf(digits), start, end);
                }
                long value = Long.parseLong(digits);
                return new Value(value == (int) value ? (Object) (int) value : (Object) value, start, end);
            }
            if (suffix.equals("L") && !digits.contains(".")) {
                return new Value(Long.valueOf(digits), start, end);
            }
        } catch (NumberFormatException _) {
            throw new SyntaxException(Messages.get("syntax.numberTooLarge", digits));
        }
        Object value;
        try {
            value = Units.parse(digits + suffix).orElseThrow(() -> new SyntaxException(
                    Messages.get("syntax.invalidNumber", digits + suffix)));
        } catch (ArithmeticException _) {
            throw new SyntaxException(Messages.get("syntax.numberTooLarge", digits + suffix)); // 200000d does not fit a Duration
        }
        return new Value(value, start, end);
    }

    private Lexer.Scanned<Character> character(int open) {
        int at = open + 1;
        if (at >= input.length()) {
            throw new SyntaxException(Messages.get("syntax.unclosedCharacter", column(open)), open);
        }
        char value = input.charAt(at++);
        if (Character.isHighSurrogate(value) && at < input.length() && Character.isLowSurrogate(input.charAt(at))) {
            throw new SyntaxException(Messages.get("syntax.characterOutsideBmp", column(open)), open); // a char holds half of it
        }
        if (value == '\\') {
            if (at >= input.length()) {
                throw new SyntaxException(Messages.get("syntax.unclosedCharacter", column(open)), open);
            }
            char e = input.charAt(at++);
            value = switch (e) {
                case '\\' -> '\\';
                case '\'' -> '\'';
                case '"' -> '"';
                case 'n' -> '\n';
                case 't' -> '\t';
                case 'r' -> '\r';
                case 'b' -> '\b';
                case 'f' -> '\f';
                case '0' -> '\0';
                case 'u' -> {
                    if (at + 4 > input.length()) {
                        throw new SyntaxException(Messages.get("syntax.incompleteUnicodeEscape"));
                    }
                    int u = Lexer.hex4(input.substring(at, at + 4));
                    if (u < 0) {
                        throw new SyntaxException(Messages.get("syntax.invalidUnicodeEscape", input.substring(at, at + 4)));
                    }
                    at += 4;
                    yield (char) u;
                }
                default -> throw new SyntaxException(Messages.get("syntax.unknownEscape", e));
            };
        } else if (value == '\'') {
            throw new SyntaxException(Messages.get("syntax.emptyCharacter", column(open)), open);
        }
        if (at >= input.length() || input.charAt(at) != '\'') {
            throw new SyntaxException(Messages.get("syntax.characterQuotes", column(open)), open);
        }
        return new Lexer.Scanned<>(value, at + 1);
    }

    /** The position that a message gives: the column in characters, not in UTF-16 units (an emoji is one). */
    private int column(int index) {
        return input.codePointCount(0, Math.min(index, input.length())) + 1;
    }
}
