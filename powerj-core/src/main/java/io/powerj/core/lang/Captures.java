package io.powerj.core.lang;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.powerj.core.lang.Ast.Expression;

/**
 * The variables of a body that the blocks and lambdas written in one of its items use (FR-81): as in Java, where a lambda
 * only uses a variable that is effectively final, a variable that the body reassigns cannot be one of them. A variable
 * is used when it is read ({@code s}, {@code $s}, {@code "$s"}) or reassigned; a parameter of a lambda of the same name
 * hides it inside that lambda.
 */
final class Captures {

    private final Set<String> found = new LinkedHashSet<>();

    private Captures() {
    }

    /** Those of {@code names} that a block or a lambda written in {@code expression} uses, in the order met. */
    static Set<String> in(Expression expression, Set<String> names) {
        var captures = new Captures();
        captures.expression(expression, names, false);
        return captures.found;
    }

    /** {@code inner}: in a block or a lambda written in the item, where a use of one of {@code names} is a capture. */
    private void expression(Expression expression, Set<String> names, boolean inner) {
        if (names.isEmpty()) {
            return;
        }
        switch (expression) {
            case Ast.Literal _, Ast.Now _ -> { }
            case Ast.Name(var name) -> use(name, names, inner);
            case Ast.VariableExpression(var name, _) -> use(name, names, inner);
            case Ast.StringExpression(var parts) -> parts.forEach(part -> part(part, names, inner));
            case Ast.SubExpression(var pipeline) -> pipeline(pipeline, names, inner);
            case Ast.Subshell(var script) ->
                    script.steps().forEach(step -> pipeline(step.statement().pipeline(), names, inner));
            case Ast.New(_, var arguments) -> all(arguments, names, inner);
            case Ast.Cast(_, var operand) -> expression(operand, names, inner);
            case Ast.BlockExpression(_, var body) -> expression(body, names, true);
            case Ast.Lambda(_, var parameters, var body) -> expression(body, without(names, parameters), true);
            case Ast.BlockBody(var items, var result) -> body(items, result, names, inner);
            case Ast.MethodRef(var target, _) -> expression(target, names, inner);
            case Ast.Get(var target, _) -> expression(target, names, inner);
            case Ast.SpreadGet(var target, _) -> expression(target, names, inner);
            case Ast.SpreadInvoke(var target, _, var arguments) -> {
                expression(target, names, inner);
                all(arguments, names, inner);
            }
            case Ast.At(var target, var index) -> {
                expression(target, names, inner);
                expression(index, names, inner);
            }
            case Ast.Invoke(var target, _, var arguments) -> {
                expression(target, names, inner);
                all(arguments, names, inner);
            }
            case Ast.CallBlock(var target, var arguments) -> {
                expression(target, names, inner);
                all(arguments, names, inner);
            }
            case Ast.Binary(_, var left, var right) -> {
                expression(left, names, inner);
                expression(right, names, inner);
            }
            case Ast.Unary(_, var operand) -> expression(operand, names, inner);
            case Ast.Conditional(var condition, var whenTrue, var whenFalse) -> {
                expression(condition, names, inner);
                expression(whenTrue, names, inner);
                expression(whenFalse, names, inner);
            }
            case Ast.ListLiteral(var elements) -> all(elements, names, inner);
        }
    }

    /** A local declared in a body hides, from the next item on, a variable of the same name. */
    private void body(List<Ast.BlockItem> items, Expression result, Set<String> names, boolean inner) {
        Set<String> visible = names;
        for (Ast.BlockItem item : items) {
            switch (item) {
                case Ast.LocalVariable(var name, var value) -> {
                    expression(value, visible, inner);
                    visible = without(visible, List.of(name));
                }
                case Ast.Assignment(var name, var value) -> {
                    use(name, visible, inner);
                    expression(value, visible, inner);
                }
                case Ast.Effect(var effect) -> expression(effect, visible, inner);
            }
        }
        expression(result, visible, inner);
    }

    private void pipeline(Ast.Pipeline pipeline, Set<String> names, boolean inner) {
        for (Ast.Stage stage : pipeline.stages()) {
            switch (stage.body()) {
                case Ast.Command(_, _, var arguments) -> arguments.forEach(argument -> argument(argument, names, inner));
                case Ast.ExpressionBody(var body) -> expression(body, names, inner);
            }
        }
        pipeline.redirects().forEach(redirect -> argument(redirect.target(), names, inner));
    }

    private void argument(Ast.Argument argument, Set<String> names, boolean inner) {
        switch (argument) {
            case Ast.WordArgument _ -> { }
            case Ast.ExpressionArgument(var value) -> expression(value, names, inner);
            case Ast.CompoundArgument(var pieces) -> {
                for (Ast.Piece piece : pieces) {
                    if (piece instanceof Ast.ExpressionPiece(var value)) {
                        expression(value, names, inner);
                    }
                }
            }
        }
    }

    private void part(StringPart part, Set<String> names, boolean inner) {
        switch (part) {
            case StringPart.Text _ -> { }
            case StringPart.Interpolation(var variable, _) -> use(variable, names, inner);
            case StringPart.Embedded(var embedded) -> expression(embedded, names, inner);
        }
    }

    private void all(List<Expression> expressions, Set<String> names, boolean inner) {
        expressions.forEach(expression -> expression(expression, names, inner));
    }

    private void use(String name, Set<String> names, boolean inner) {
        if (inner && names.contains(name)) {
            found.add(name);
        }
    }

    private static Set<String> without(Set<String> names, List<String> hidden) {
        if (hidden.stream().noneMatch(names::contains)) {
            return names;
        }
        Set<String> visible = new HashSet<>(names);
        hidden.forEach(visible::remove);
        return visible;
    }
}
