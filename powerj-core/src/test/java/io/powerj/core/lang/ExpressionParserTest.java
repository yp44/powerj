package io.powerj.core.lang;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.powerj.api.internal.LanguageSetting;

import io.powerj.core.lang.Ast.Binary;
import io.powerj.core.lang.Ast.Get;
import io.powerj.core.lang.Ast.Invoke;
import io.powerj.core.lang.Ast.Literal;
import io.powerj.core.lang.Ast.Operator;
import io.powerj.core.lang.Ast.VariableExpression;

class ExpressionParserTest {

    private static final VariableExpression CURRENT = new VariableExpression("_", List.of());

    @Test
    void precedence() {
        assertThat(ExpressionParser.parse("1 + 2 * 3")).isEqualTo(new Binary(Operator.ADD, new Literal(1),
                new Binary(Operator.MUL, new Literal(2), new Literal(3))));
        var parsed = (Binary) ExpressionParser.parse("$a || $b && $c");
        assertThat(parsed.operator()).isEqualTo(Operator.OR);
        assertThat(((Binary) parsed.right()).operator()).isEqualTo(Operator.AND);
        var comparison = (Binary) ExpressionParser.parse("$_.size > 1 + 1 == true");
        assertThat(comparison.operator()).isEqualTo(Operator.EQ);
    }

    @Test
    void postfixAccess() {
        assertThat(ExpressionParser.parse("$_.name.endsWith(\".java\")")).isEqualTo(new Invoke(
                new Get(CURRENT, "name"), "endsWith",
                List.of(new Ast.StringExpression(List.of(new StringPart.Text(".java"))))));
        assertThat(ExpressionParser.parse("$_.items[0]")).isEqualTo(new Ast.At(new Get(CURRENT, "items"), new Literal(0)));
        assertThat(ExpressionParser.parse("$_.f()")).isEqualTo(new Invoke(CURRENT, "f", List.of()));
    }

    @Test
    void aVariableFollowedByParenthesesCallsItsBlock() {
        var f = new VariableExpression("f", List.of());
        assertThat(ExpressionParser.parse("$f()")).isEqualTo(new Ast.CallBlock(f, List.of()));
        assertThat(ExpressionParser.parse("$f(1, $_)")).isEqualTo(new Ast.CallBlock(f, List.of(new Literal(1), CURRENT)));
        assertThat(ExpressionParser.parse("$f(x -> x * 2, 3)")).isEqualTo(new Ast.CallBlock(f, List.of(
                new Ast.Lambda("x -> x * 2", List.of("x"), new Binary(Operator.MUL, new Ast.Name("x"), new Literal(2))),
                new Literal(3))));
        assertThat(ExpressionParser.parse("$f(1).length()")).isEqualTo(
                new Invoke(new Ast.CallBlock(f, List.of(new Literal(1))), "length", List.of()));
        assertThat(ExpressionParser.parse("$f(1) + 1")).isEqualTo(
                new Binary(Operator.ADD, new Ast.CallBlock(f, List.of(new Literal(1))), new Literal(1)));
        assertThat(ExpressionParser.parse("$_(2)")).isEqualTo(new Ast.CallBlock(CURRENT, List.of(new Literal(2))));
        // A method stays a method, even if a property of the object holds a block.
        assertThat(ExpressionParser.parse("$o.handler(1)")).isEqualTo(
                new Invoke(new VariableExpression("o", List.of()), "handler", List.of(new Literal(1))));
    }

    @Test
    void onlyAVariableIsCalledWithParentheses() {
        assertThatThrownBy(() -> ExpressionParser.parse("$f(1)(2)")).hasMessageContaining("only a variable can be called");
        assertThatThrownBy(() -> ExpressionParser.parse("$f (1)")).hasMessageContaining("unexpected \"(\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$f(1, 2,)")).hasMessageContaining("unexpected \")\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$f(1")).hasMessageContaining("missing \")\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$m[0](1)")).hasMessageContaining("unexpected \"(\"");
        assertThatThrownBy(() -> ExpressionParser.parse("($f)(1)")).hasMessageContaining("unexpected \"(\"");
        assertThatThrownBy(() -> ExpressionParser.function("(g, x) -> g(x)", _ -> false))
                .hasMessageContaining("unexpected \"(\""); // a lambda parameter is called with its $: $g(x)
    }

    @Test
    void literals() {
        assertThat(ExpressionParser.parse("10kb")).isEqualTo(new Literal(10_240L));
        assertThat(ExpressionParser.parse("7d")).isEqualTo(new Literal(Duration.ofDays(7)));
        assertThat(ExpressionParser.parse("250ms")).isEqualTo(new Literal(Duration.ofMillis(250)));
        assertThat(ExpressionParser.parse("5000000000")).isEqualTo(new Literal(5_000_000_000L));
        assertThat(ExpressionParser.parse("3L")).isEqualTo(new Literal(3L));
        assertThat(ExpressionParser.parse("1.25")).isEqualTo(new Literal(1.25));
        assertThat(ExpressionParser.parse("'\\n'")).isEqualTo(new Literal('\n'));
        assertThat(ExpressionParser.parse("'\\''")).isEqualTo(new Literal('\''));
        assertThat(ExpressionParser.parse("null")).isEqualTo(new Literal(null));
        assertThat(ExpressionParser.parse("now")).isEqualTo(new Ast.Now());
        assertThat(ExpressionParser.parse("[]")).isEqualTo(new Ast.ListLiteral(List.of()));
    }

    @Test
    void ternaryAndUnary() {
        assertThat(ExpressionParser.parse("!$_.dir ? 1 : -1")).isEqualTo(new Ast.Conditional(
                new Ast.Unary(Operator.NOT, new Get(CURRENT, "dir")), new Literal(1),
                new Ast.Unary(Operator.NEG, new Literal(1))));
    }

    @Test
    void errors() {
        assertThatThrownBy(() -> ExpressionParser.parse("")).hasMessageContaining("empty block");
        assertThatThrownBy(() -> ExpressionParser.parse("1 +")).hasMessageContaining("incomplete expression");
        assertThatThrownBy(() -> ExpressionParser.parse("(1")).hasMessageContaining("missing \")\"");
        assertThatThrownBy(() -> ExpressionParser.parse("1 2")).hasMessageContaining("unexpected \"2\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$_.")).hasMessageContaining("name expected after \".\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$_ like \"b\"")).hasMessageContaining("unexpected \"like\"");
        assertThatThrownBy(() -> ExpressionParser.parse("$_.size = 1")).hasMessageContaining("use ==");
        assertThatThrownBy(() -> ExpressionParser.parse("new File")).hasMessageContaining("\"(\" expected after new File");
        assertThatThrownBy(() -> ExpressionParser.parse("$")).hasMessageContaining("variable name expected");
        assertThatThrownBy(() -> ExpressionParser.parse("1 # 2")).hasMessageContaining("unexpected \"#\"");
        assertThatThrownBy(() -> ExpressionParser.parse("\"abc")).hasMessageContaining("unclosed string");
    }

    @AfterEach
    void englishAgain() {
        LanguageSetting.set(Locale.ENGLISH);
    }

    @Test
    void positionedErrorsAreCompleteSentences() {
        assertThatThrownBy(() -> ExpressionParser.parse("$_."))
                .hasMessage("syntax: name expected after \".\" at end of expression");
        assertThatThrownBy(() -> ExpressionParser.parse("$_. 1"))
                .hasMessage("syntax: name expected after \".\" (position 5)");
        assertThatThrownBy(() -> ExpressionParser.parse("1 +")).hasMessage("syntax: incomplete expression in { 1 + }");
        assertThatThrownBy(() -> ExpressionParser.parse("[1, 2 3]"))
                .hasMessage("syntax: \"]\" expected (position 7)");
    }

    @Test
    void errorsInFrench() {
        LanguageSetting.set(Locale.FRENCH);
        assertThatThrownBy(() -> ExpressionParser.parse("$_."))
                .hasMessage("syntaxe : nom attendu après « . » en fin d'expression");
        assertThatThrownBy(() -> ExpressionParser.parse("$_.size = 1"))
                .hasMessage("syntaxe : « = » dans une expression : pour comparer, utiliser == (position 9)");
        assertThatThrownBy(() -> Parser.parse("ls |")).hasMessage("syntaxe : commande attendue après « | »");
    }

    @Test
    void javaSyntax() {
        assertThat(ExpressionParser.parse("java.util.List.of(\"a\")")).isEqualTo(new Invoke(
                new Get(new Get(new Ast.Name("java"), "util"), "List"), "of",
                List.of(new Ast.StringExpression(List.of(new StringPart.Text("a"))))));
        assertThat(ExpressionParser.parse("new StringBuilder(\"ab\").reverse()")).isEqualTo(new Invoke(
                new Ast.New("StringBuilder", List.of(new Ast.StringExpression(List.of(new StringPart.Text("ab"))))),
                "reverse", List.of()));
        assertThat(ExpressionParser.parse("[java.util.ArrayList] $l")).isEqualTo(
                new Ast.Cast("java.util.ArrayList", new VariableExpression("l", List.of())));
        assertThat(ExpressionParser.parse("[x]")).isEqualTo(new Ast.ListLiteral(List.of(new Ast.Name("x"))));
        assertThat(ExpressionParser.parse("$l.sort({ $a.length() - $b.length() })"))
                .isInstanceOf(Invoke.class)
                .extracting(e -> ((Invoke) e).arguments().getFirst()).isInstanceOf(Ast.BlockExpression.class);
        // In a block, member accesses may be separated by spaces.
        assertThat(ExpressionParser.parse("$_ .name")).isEqualTo(new Get(CURRENT, "name"));
    }

    @Test
    void parenthesizedLambdaParameterIsAnExpression() {
        var f = new Ast.Name("f");
        assertThat(ExpressionParser.function("f -> (f.size) + 1", _ -> false)).isEqualTo(new Ast.Lambda(
                "f -> (f.size) + 1", List.of("f"), new Binary(Operator.ADD, new Get(f, "size"), new Literal(1))));
        assertThat(ExpressionParser.function("(a, b) -> (a) + (b.x)", _ -> false)).isEqualTo(new Ast.Lambda(
                "(a, b) -> (a) + (b.x)", List.of("a", "b"),
                new Binary(Operator.ADD, new Ast.Name("a"), new Get(new Ast.Name("b"), "x"))));
        var nested = (Ast.Lambda) ExpressionParser.function("f -> $l.stream().map(x -> (f.size) + (x)).toList()", _ -> false);
        assertThat(nested.body().toString()).doesNotContain("SubExpression");
        // outside a lambda, (f.size) remains a command
        assertThat(ExpressionParser.parse("(f.size)")).isInstanceOf(Ast.SubExpression.class);
    }

    @Test
    void spreadOperator() {
        assertThat(ExpressionParser.parse("$l*.name")).isEqualTo(new Ast.SpreadGet(new VariableExpression("l", List.of()), "name"));
        assertThat(ExpressionParser.parse("$l*.name.size()")).isEqualTo(new Invoke(
                new Ast.SpreadGet(new VariableExpression("l", List.of()), "name"), "size", List.of()));
        assertThat(ExpressionParser.parse("$l*.trim()")).isEqualTo(
                new Ast.SpreadInvoke(new VariableExpression("l", List.of()), "trim", List.of()));
        assertThat(ExpressionParser.parse("2 * 3")).isInstanceOf(Binary.class);
    }

    @Test
    void units() {
        assertThat(Units.parse("2gb")).contains(2L * 1024 * 1024 * 1024);
        assertThat(Units.parse("30s")).contains(Duration.ofSeconds(30));
        assertThat(Units.parse("5m")).contains(Duration.ofMinutes(5));
        assertThat(Units.parse("10kb")).contains(10_240L);
        assertThat(Units.parse("10KB")).as("the case of a unit matters").isEmpty();
        assertThat(Units.parse("10")).isEmpty();
        assertThat(Units.parse("abc")).isEmpty();
    }

    @Test
    void characterLiteralsWithEscapes() {
        assertThat(ExpressionParser.parse("'\\\\'")).isEqualTo(new Literal('\\'));
        assertThat(ExpressionParser.parse("'\\\"'")).isEqualTo(new Literal('"'));
        assertThat(ExpressionParser.parse("'\\t'")).isEqualTo(new Literal('\t'));
        assertThat(ExpressionParser.parse("'\\r'")).isEqualTo(new Literal('\r'));
        assertThat(ExpressionParser.parse("'\\b'")).isEqualTo(new Literal('\b'));
        assertThat(ExpressionParser.parse("'\\f'")).isEqualTo(new Literal('\f'));
        assertThat(ExpressionParser.parse("'\\0'")).isEqualTo(new Literal('\0'));
        assertThat(ExpressionParser.parse("'\\u0041'")).isEqualTo(new Literal('A'));
    }

    @Test
    void characterLiteralErrors() {
        assertThatThrownBy(() -> ExpressionParser.parse("'\\u00'")).hasMessage("syntax: incomplete \\u escape");
        assertThatThrownBy(() -> ExpressionParser.parse("'\\uZZZZ'")).hasMessage("syntax: invalid \\uZZZZ escape");
        assertThatThrownBy(() -> ExpressionParser.parse("'\\q'")).hasMessage("syntax: unknown escape \\q");
        assertThatThrownBy(() -> ExpressionParser.parse("''")).hasMessage("syntax: empty character '' (position 1)");
        assertThatThrownBy(() -> ExpressionParser.parse("'ab'")).hasMessageContaining("between single quotes");
        assertThatThrownBy(() -> ExpressionParser.parse("'")).hasMessage("syntax: unclosed character (position 1)");
        assertThatThrownBy(() -> ExpressionParser.parse("'\\")).hasMessage("syntax: unclosed character (position 1)");
    }

    @Test
    void numberErrors() {
        assertThatThrownBy(() -> ExpressionParser.parse("99999999999999999999"))
                .hasMessage("syntax: number too large: 99999999999999999999");
        assertThatThrownBy(() -> ExpressionParser.parse("1.5L")).hasMessageContaining("invalid number: 1.5L");
    }

    @Test
    void unaryPlusAndAllComparisons() {
        assertThat(ExpressionParser.parse("+3")).isEqualTo(new Literal(3));
        assertThat(ExpressionParser.parse("1 <= 2")).isEqualTo(new Binary(Operator.LE, new Literal(1), new Literal(2)));
        assertThat(ExpressionParser.parse("1 >= 2")).isEqualTo(new Binary(Operator.GE, new Literal(1), new Literal(2)));
        assertThat(ExpressionParser.parse("1 < 2")).isEqualTo(new Binary(Operator.LT, new Literal(1), new Literal(2)));
    }

    @Test
    void spreadAndMethodReferences() {
        var list = new VariableExpression("l", List.of());
        assertThat(ExpressionParser.parse("$l*.name")).isEqualTo(new Ast.SpreadGet(list, "name"));
        assertThat(ExpressionParser.parse("$l*.trim()")).isEqualTo(new Ast.SpreadInvoke(list, "trim", List.of()));
        assertThat(ExpressionParser.parse("String::length")).isEqualTo(new Ast.MethodRef(new Ast.Name("String"), "length"));
        assertThatThrownBy(() -> ExpressionParser.parse("String::"))
                .hasMessage("syntax: method name expected after \"::\" at end of expression");
        assertThatThrownBy(() -> ExpressionParser.parse("String:: 1"))
                .hasMessage("syntax: method name expected after \"::\" (position 10)");
    }

    @Test
    void instantiationErrors() {
        assertThat(ExpressionParser.parse("new java.util.ArrayList()")).isEqualTo(new Ast.New("java.util.ArrayList", List.of()));
        assertThatThrownBy(() -> ExpressionParser.parse("new"))
                .hasMessage("syntax: class name expected after new at end of expression");
        assertThatThrownBy(() -> ExpressionParser.parse("new 1"))
                .hasMessage("syntax: class name expected after new (position 5)");
        assertThatThrownBy(() -> ExpressionParser.parse("new java."))
                .hasMessage("syntax: name expected after \".\" at end of expression");
    }

    @Test
    void groupsCastsAndLists() {
        assertThatThrownBy(() -> ExpressionParser.parse("( )")).hasMessage("syntax: empty parentheses");
        assertThatThrownBy(() -> ExpressionParser.parse(")")).hasMessage("syntax: unexpected \")\" (position 1)");
        assertThat(ExpressionParser.parse("[int] -1")).isEqualTo(new Ast.Cast("int", new Ast.Unary(Operator.NEG, new Literal(1))));
        assertThat(ExpressionParser.parse("[String] 'a'")).isEqualTo(new Ast.Cast("String", new Literal('a')));
        assertThat(ExpressionParser.parse("[String]")).isEqualTo(new Ast.ListLiteral(List.of(new Ast.Name("String"))));
        assertThat(ExpressionParser.parse("[x] + 1")).isInstanceOf(Binary.class);
        assertThat(ExpressionParser.parse("(\"a $(1 + 2) b\")")).isInstanceOf(Ast.StringExpression.class);
        assertThat(ExpressionParser.parse("('\\n')")).isEqualTo(new Literal('\n'));
        assertThat(ExpressionParser.parse("('\\u0029')")).isEqualTo(new Literal(')'));
        assertThat(ExpressionParser.parse("(')')")).isEqualTo(new Literal(')'));
        assertThatThrownBy(() -> ExpressionParser.parse("(\"a $(1\")")).hasMessageContaining("missing \")\"");
    }

    @Test
    void blocksAndLambdaHeaders() {
        assertThat(ExpressionParser.block("$_.x")).isEqualTo(new Ast.BlockExpression("$_.x", new Get(CURRENT, "x")));
        assertThat(ExpressionParser.lambdaHeader("(a, a) -> 1", 0)).isEmpty();
        assertThat(ExpressionParser.lambdaHeader("a -> 1", 0)).get().extracting(e -> e.getKey()).isEqualTo(List.of("a"));
        assertThat(ExpressionParser.lambdaHeader("1 + 2", 0)).isEmpty();
        var lambda = (Ast.Lambda) ExpressionParser.function("f -> (Math.max(1, 2))", name -> name.equals("Math.max"));
        assertThat(lambda.body()).isInstanceOf(Invoke.class);
    }

    @Test
    void anIncompleteExpressionOutsideABlockHasNoBlockContext() {
        assertThatThrownBy(() -> Parser.parse("$x = 1 +")).hasMessage("syntax: incomplete expression");
    }
}
