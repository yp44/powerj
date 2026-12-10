package io.powerj.core.lang;

import java.util.List;
import java.util.Optional;

/** Syntax tree of a line. */
public final class Ast {

    private Ast() {
    }

    /** Complete line: sequence of statements chained by {@code ;}, {@code &&}, {@code ||}, {@code &}. */
    public record Script(List<Step> steps) {
        public Script {
            steps = List.copyOf(steps);
        }
    }

    /** Statement and how it is chained to the previous one. */
    public record Step(Connector connector, Statement statement) { }

    /**
     * Statement: optional assignment and pipeline.
     *
     * @param assignTo   assigned variable ({@code $x = …}), if present
     * @param background ended by {@code &}: runs in the background (FR-75)
     */
    public record Statement(Optional<String> assignTo, Pipeline pipeline, boolean background) {

        public Statement(Optional<String> assignTo, Pipeline pipeline) {
            this(assignTo, pipeline, false);
        }

        /** Body of the first stage (shortcut for a statement without a pipeline). */
        public Body body() {
            return pipeline.stages().getFirst().body();
        }

        public List<Redirect> redirects() {
            return pipeline.redirects();
        }
    }

    /**
     * Stages connected by {@code |}, and redirections of the whole ({@code >} applies to the last stage,
     * {@code 2>} to the errors of all stages).
     */
    public record Pipeline(List<Stage> stages, List<Redirect> redirects) {
        public Pipeline {
            stages = List.copyOf(stages);
            redirects = List.copyOf(redirects);
        }
    }

    /**
     * Stage of a pipeline.
     *
     * @param errorsToOutput {@code 2>&1}: the stage's error stream joins its output
     */
    public record Stage(Body body, boolean errorsToOutput) { }

    /** Body of a statement: command or expression. */
    public sealed interface Body { }

    /**
     * Command and its arguments.
     *
     * @param forceNative {@code true} if prefixed with {@code ^} (FR-14)
     */
    public record Command(String name, boolean forceNative, List<Argument> arguments) implements Body {
        public Command {
            arguments = List.copyOf(arguments);
        }
    }

    /** Expression alone on the line: {@code $exit}, {@code "text"}, {@code 42}. */
    public record ExpressionBody(Expression expression) implements Body { }

    /** Command argument. */
    public sealed interface Argument { }

    /** Unquoted word, taken as is. */
    public record WordArgument(String text) implements Argument { }

    /** Computed argument: quoted string or variable. */
    public record ExpressionArgument(Expression expression) implements Argument { }

    /**
     * Argument made of pieces written without a blank between them: {@code "my docs"/*}, {@code $dir/*.txt},
     * {@code --message="a b"} (FR-32c). Its text is the concatenation of the text of its pieces.
     */
    public record CompoundArgument(List<Piece> pieces) implements Argument {
        public CompoundArgument {
            pieces = List.copyOf(pieces);
        }
    }

    /** One piece of a {@link CompoundArgument}. */
    public sealed interface Piece { }

    /** Unquoted text, taken as is: its wildcards are wildcards, and a leading {@code ~} is the home folder. */
    public record TextPiece(String text) implements Piece { }

    /** Quoted text, variable or other expression: its text is literal, never a wildcard. */
    public record ExpressionPiece(Expression expression) implements Piece { }

    /** Expression: value of an argument, of a statement or of a block {@code { … }}. */
    public sealed interface Expression { }

    public record Literal(Object value) implements Expression { }

    public record StringExpression(List<StringPart> parts) implements Expression { }

    public record VariableExpression(String name, List<Accessor> accessors) implements Expression { }

    /** Parenthesized pipeline whose value is taken: {@code (ls)}, {@code (ls | where {…})}. */
    public record SubExpression(Pipeline pipeline) implements Expression { }

    /**
     * {@code $( … )}: a subshell (FR-83). Its statements run on a copy of the session, and what they emit is its value. A
     * content that is one expression is a script of one statement, read as in parentheses ({@code $($n > 1)}).
     */
    public record Subshell(Script script) implements Expression { }

    /**
     * Bare name in an expression: class ({@code Math}, {@code LocalDate}) or start of a qualified name
     * ({@code java} in {@code java.util.List.of(…)}), resolved at evaluation time (FR-46, FR-47).
     */
    public record Name(String name) implements Expression { }

    /** {@code new Class(arguments)} (FR-48). */
    public record New(String type, List<Expression> arguments) implements Expression {
        public New {
            arguments = List.copyOf(arguments);
        }
    }

    /** Explicit conversion {@code [type] value} (FR-50). */
    public record Cast(String type, Expression operand) implements Expression { }

    /**
     * Block {@code { … }} with no declared parameter: its value is a {@link io.powerj.api.ScriptBlock} evaluated
     * later, the received object being {@code $_}.
     */
    public record BlockExpression(String source, Expression body) implements Expression { }

    /**
     * Java-style lambda (FR-33b): {@code { f -> f.size > 1mb }}, {@code (a, b) -> a.compareTo(b)} within the
     * parentheses of a Java call.
     */
    public record Lambda(String source, List<String> parameters, Expression body) implements Expression {
        public Lambda {
            parameters = List.copyOf(parameters);
        }
    }

    /**
     * Body of a block or a lambda that holds more than its value (FR-81): local variables {@code var s = …;}, their
     * reassignments {@code s = …;} and expressions evaluated for their effect {@code e;}, in order, then
     * {@code result}, the value of the block. A body that is a single expression is that expression, not a
     * {@code BlockBody}.
     */
    public record BlockBody(List<BlockItem> items, Expression result) implements Expression {
        public BlockBody {
            items = List.copyOf(items);
        }
    }

    /** Item of a {@link BlockBody} before its value. */
    public sealed interface BlockItem { }

    /**
     * {@code var name = value;}: a local variable, read as {@code name} or {@code $name} from the next item to the end
     * of the body, as a lambda parameter is (FR-81).
     */
    public record LocalVariable(String name, Expression value) implements BlockItem { }

    /** {@code expression;}: evaluated for its effect, its value dropped (FR-81). */
    public record Effect(Expression expression) implements BlockItem { }

    /**
     * {@code name = value;}: gives a new value to a local variable or a parameter of the block, as in Java; one that is
     * reassigned is used by no block or lambda made in the body (FR-81).
     */
    public record Assignment(String name, Expression value) implements BlockItem { }

    /** Method reference: {@code String::length}, {@code $x::equals}, {@code ArrayList::new} (FR-33b). */
    public record MethodRef(Expression target, String method) implements Expression { }

    /** {@code target.name}: property (FR-28). */
    public record Get(Expression target, String name) implements Expression { }

    /** {@code list*.name}: the property of each element ("spread" operator, as in Groovy). */
    public record SpreadGet(Expression target, String name) implements Expression { }

    /** {@code list*.method(arguments)}: the method called on each element. */
    public record SpreadInvoke(Expression target, String method, List<Expression> arguments) implements Expression {
        public SpreadInvoke {
            arguments = List.copyOf(arguments);
        }
    }

    /** {@code target[index]}. */
    public record At(Expression target, Expression index) implements Expression { }

    /** {@code target.method(arguments)}: Java instance method call. */
    public record Invoke(Expression target, String method, List<Expression> arguments) implements Expression {
        public Invoke {
            arguments = List.copyOf(arguments);
        }
    }

    /**
     * {@code $f(arguments)}: the block held by a variable, called with these arguments (FR-80), as
     * {@code $f.invoke(arguments)} would; only a {@link io.powerj.api.ScriptBlock} can be called so.
     */
    public record CallBlock(Expression target, List<Expression> arguments) implements Expression {
        public CallBlock {
            arguments = List.copyOf(arguments);
        }
    }

    /** Java binary operation (FR-33). */
    public record Binary(Operator operator, Expression left, Expression right) implements Expression { }

    /** {@code !x} or {@code -x}. */
    public record Unary(Operator operator, Expression operand) implements Expression { }

    /** {@code condition ? ifTrue : ifFalse}. */
    public record Conditional(Expression condition, Expression whenTrue, Expression whenFalse) implements Expression { }

    /** List {@code [1, 2, 3]}. */
    public record ListLiteral(List<Expression> elements) implements Expression {
        public ListLiteral {
            elements = List.copyOf(elements);
        }
    }

    /** {@code now}: instant of evaluation. */
    public record Now() implements Expression { }

    /** Expression operators, with their symbol. */
    public enum Operator {
        OR("||"), AND("&&"), EQ("=="), NE("!="), LT("<"), LE("<="), GT(">"), GE(">="),
        ADD("+"), SUB("-"), MUL("*"), DIV("/"), REM("%"), NOT("!"), NEG("-");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }
    }

    /** Redirection of a stream to a file. */
    public record Redirect(RedirectedStream stream, boolean append, Argument target) { }
}
