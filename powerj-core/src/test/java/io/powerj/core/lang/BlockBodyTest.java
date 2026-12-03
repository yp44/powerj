package io.powerj.core.lang;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.powerj.api.internal.LanguageSetting;
import io.powerj.core.lang.Ast.Assignment;
import io.powerj.core.lang.Ast.Binary;
import io.powerj.core.lang.Ast.BlockBody;
import io.powerj.core.lang.Ast.Effect;
import io.powerj.core.lang.Ast.Expression;
import io.powerj.core.lang.Ast.Get;
import io.powerj.core.lang.Ast.Invoke;
import io.powerj.core.lang.Ast.Lambda;
import io.powerj.core.lang.Ast.Literal;
import io.powerj.core.lang.Ast.LocalVariable;
import io.powerj.core.lang.Ast.Name;
import io.powerj.core.lang.Ast.Operator;
import io.powerj.core.lang.Ast.VariableExpression;

/** The body of a block or a lambda: local variables, expressions run for their effect, then the value (FR-81). */
class BlockBodyTest {

    private static final Name S = new Name("s");
    private static final Name P = new Name("p");

    @AfterEach
    void englishAgain() {
        LanguageSetting.set(Locale.ENGLISH);
    }

    private static Expression bodyOf(String lambda) {
        return ((Lambda) ExpressionParser.function(lambda, _ -> false)).body();
    }

    private static Ast.StringExpression text(String text) {
        return new Ast.StringExpression(List.of(new StringPart.Text(text)));
    }

    @Test
    void aBodyWithLocalVariablesEndsWithItsValue() {
        String source = "p -> var s = \"Hello \" + p + \"!\"; s.toUpperCase()";
        var hello = new Binary(Operator.ADD, new Binary(Operator.ADD, text("Hello "), P), text("!"));
        assertThat(ExpressionParser.function(source, _ -> false)).isEqualTo(new Lambda(source, List.of("p"),
                new BlockBody(List.of(new LocalVariable("s", hello)), new Invoke(S, "toUpperCase", List.of()))));
        // A newline is a blank: the same body written on three lines.
        assertThat(bodyOf("p -> var s = \"Hello \" + p + \"!\";\n s.toUpperCase()\n")).isEqualTo(bodyOf(source));
        assertThat(bodyOf("p -> var a = p; var b = a + 1; b * 2")).isEqualTo(new BlockBody(
                List.of(new LocalVariable("a", P), new LocalVariable("b", new Binary(Operator.ADD, new Name("a"), new Literal(1)))),
                new Binary(Operator.MUL, new Name("b"), new Literal(2))));
    }

    @Test
    void anExpressionFollowedBySemicolonIsRunForItsEffect() {
        var print = new Invoke(new Get(new Name("System"), "out"), "println", List.of(P));
        assertThat(bodyOf("p -> System.out.println(p); p")).isEqualTo(new BlockBody(List.of(new Effect(print)), P));
    }

    @Test
    void aSingleExpressionIsThatExpressionWithOrWithoutReturnAndFinalSemicolon() {
        var length = new Invoke(P, "length", List.of());
        assertThat(bodyOf("p -> p.length()")).isEqualTo(length);
        assertThat(bodyOf("p -> p.length();")).isEqualTo(length);
        assertThat(bodyOf("p -> return p.length()")).isEqualTo(length);
        assertThat(bodyOf("p -> return p.length();")).isEqualTo(length);
        assertThat(bodyOf("p -> var n = p.length(); return n;"))
                .isEqualTo(new BlockBody(List.of(new LocalVariable("n", length)), new Name("n")));
    }

    @Test
    void aBlockWithoutParametersHasLocalsToo() {
        var name = new Get(new VariableExpression("_", List.of()), "name");
        assertThat(ExpressionParser.block("var n = $_.name; n.length()")).isEqualTo(new Ast.BlockExpression(
                "var n = $_.name; n.length()",
                new BlockBody(List.of(new LocalVariable("n", name)), new Invoke(new Name("n"), "length", List.of()))));
    }

    @Test
    void aLocalIsAnExpressionInParenthesesFromTheNextItemOn() {
        assertThat(bodyOf("p -> var s = p; (s.size)")).isEqualTo(new BlockBody(List.of(new LocalVariable("s", P)), new Get(S, "size")));
        assertThat(bodyOf("p -> var s = p; $l.stream().map(x -> (s.size) + x).toList()").toString())
                .doesNotContain("SubExpression");
        // Not in its own value: (s.size) is still a command there.
        assertThat(((BlockBody) bodyOf("p -> var s = (s.size); s")).items().getFirst())
                .isInstanceOfSatisfying(LocalVariable.class, local -> assertThat(local.value()).isInstanceOf(Ast.SubExpression.class));
    }

    @Test
    void varIsAKeywordOnlyBeforeADeclaration() {
        assertThat(bodyOf("var -> var.size")).isEqualTo(new Get(new Name("var"), "size"));
        assertThat(ExpressionParser.parse("var")).isEqualTo(new Name("var"));
    }

    /** In a Java call, s -> { … } is a statement lambda, as in Java: its value is that of its body, not a block. */
    @Test
    void aLambdaWithABracedBodyInAJavaCallIsAStatementLambda() {
        var call = (Invoke) ExpressionParser.parse("$l.stream().map(s -> { var t = s.strip(); return t.length(); })");
        var strip = new Invoke(S, "strip", List.of());
        assertThat(call.arguments()).containsExactly(new Lambda("s -> { var t = s.strip(); return t.length(); }", List.of("s"),
                new BlockBody(List.of(new LocalVariable("t", strip)), new Invoke(new Name("t"), "length", List.of()))));
        var length = new Invoke(S, "length", List.of());
        assertThat(((Invoke) ExpressionParser.parse("$l.map(s -> { s.length() })")).arguments())
                .containsExactly(new Lambda("s -> { s.length() }", List.of("s"), length));
        assertThat(ExpressionParser.parse("$f(s -> {\n  s.length();\n}, 1)")).isEqualTo(new Ast.CallBlock(
                new VariableExpression("f", List.of()),
                List.of(new Lambda("s -> {\n  s.length();\n}", List.of("s"), length), new Literal(1))));
        // A lambda that returns a block says so with parentheses.
        assertThat(((Lambda) ((Invoke) ExpressionParser.parse("$l.map(s -> ({ s.length() }))")).arguments().getFirst()).body())
                .isInstanceOf(Ast.BlockExpression.class);
        assertThatThrownBy(() -> ExpressionParser.parse("$l.map(s -> { s.length() )")).hasMessageContaining("unclosed block");
        assertThatThrownBy(() -> ExpressionParser.parse("$l.map(s -> { })")).hasMessageContaining("empty block");
    }

    @Test
    void aBlockInALineKeepsItsSemicolons() {
        var steps = Parser.parse("$aa = { p -> var s = \"Hello \" + p; s.toUpperCase() }; $aa(1)").steps();
        assertThat(steps).hasSize(2);
        var assignment = steps.getFirst().statement();
        assertThat(assignment.assignTo()).isEqualTo(Optional.of("aa"));
        assertThat(((Ast.ExpressionBody) assignment.body()).expression())
                .isInstanceOfSatisfying(Lambda.class, lambda -> assertThat(lambda.body()).isInstanceOf(BlockBody.class));
    }

    @Test
    void theErrorsOfABodySayWhatToWrite() {
        assertThatThrownBy(() -> bodyOf("p -> var s = p;")).hasMessage(
                "syntax: a block ends with an expression, its value: after var s = …; write what the block gives, e.g. s");
        assertThatThrownBy(() -> bodyOf("p -> var s = p")).hasMessageContaining("a block ends with an expression");
        assertThatThrownBy(() -> bodyOf("p -> return 1; 2"))
                .hasMessage("syntax: return gives the value of the block: nothing may follow it (position 12)");
        assertThatThrownBy(() -> bodyOf("p -> return;")).hasMessage("syntax: value expected after return (position 2)");
        assertThatThrownBy(() -> bodyOf("p -> return")).hasMessage("syntax: value expected after return (position 2)");
        assertThatThrownBy(() -> bodyOf("p -> var s = 1; var s = 2; s"))
                .hasMessage("syntax: variable s is already defined (position 17)");
        assertThatThrownBy(() -> bodyOf("p -> var p = 1; p")).hasMessage("syntax: variable p is already defined (position 6)");
        assertThatThrownBy(() -> bodyOf("f -> List.of(1).stream().map(x -> { var f = 1; f }).toList()"))
                .hasMessage("syntax: variable f is already defined (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var $x = 1; $x"))
                .hasMessage("syntax: a local variable is written without $: var x = … (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var = 1; 2")).hasMessage("syntax: name expected after var (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var true = 0; 1"))
                .hasMessage("syntax: true cannot name a local variable (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var _ = 0; 1")).hasMessageContaining("_ cannot name a local variable");
        assertThatThrownBy(() -> bodyOf("p -> var x 1; 2")).hasMessage("syntax: \"=\" expected (position 8)");
        assertThatThrownBy(() -> bodyOf("p -> var x = ; 2")).hasMessageContaining("unexpected \";\"");
        assertThatThrownBy(() -> bodyOf("p -> var x = 1 2; x")).hasMessageContaining("unexpected \"2\"");
        assertThatThrownBy(() -> bodyOf("p -> String s = p; s"))
                .hasMessage("syntax: a local variable is declared with var, without a type: var s = … (position 2)");
        assertThatThrownBy(() -> bodyOf("p -> 1 2")).hasMessageContaining("unexpected \"2\"");
    }

    @Test
    void aLocalOrAParameterIsReassignedAsInJava() {
        assertThat(bodyOf("p -> var s = \"Hello\";\n s = s + \" \" + p;\n return s.toUpperCase();")).isEqualTo(new BlockBody(
                List.of(new LocalVariable("s", text("Hello")),
                        new Assignment("s", new Binary(Operator.ADD, new Binary(Operator.ADD, S, text(" ")), P))),
                new Invoke(S, "toUpperCase", List.of())));
        assertThat(bodyOf("p -> p = p + 1; p = p * 2; p")).isEqualTo(new BlockBody(
                List.of(new Assignment("p", new Binary(Operator.ADD, P, new Literal(1))),
                        new Assignment("p", new Binary(Operator.MUL, P, new Literal(2)))),
                P));
        // A block that does not use it, before or after; a lambda whose parameter of the same name hides it.
        assertThat(bodyOf("p -> var s = 0; var f = { x -> x + 1 }; s = 1; { x -> x + p }")).isInstanceOf(BlockBody.class);
        assertThat(bodyOf("p -> var s = 0; s = 1; List.of(1).stream().map(s -> s + 1)")).isInstanceOf(BlockBody.class);
        // Neither is a block that names it only as a command, a word, a string or the parameter of its own lambda.
        for (String use : List.of("{ (echo s a$s \"s\") }", "{ s -> s }", "{ x -> var f = { s -> s }; 1 }",
                "List.of(1).stream().map((x, s) -> s)", "{ x -> 1 }", "{ x -> \"text\" + now }")) {
            assertThat(bodyOf("p -> var s = 0; s = 1; " + use)).as(use).isInstanceOf(BlockBody.class);
        }
        // A block reassigns its own variables.
        assertThat(bodyOf("p -> var f = { x -> var y = x; y = y + x; x = y; x }; $f(p)")).isInstanceOf(BlockBody.class);
        assertThat(bodyOf("p -> List.of(1).forEach(x -> { x = x + 1; x }); p")).isInstanceOf(BlockBody.class);
    }

    @Test
    void aVariableThatIsReassignedIsUsedByNoBlockOrLambda() {
        String message = "syntax: %s is reassigned in this block: as in Java, a block or a lambda inside it cannot use it"
                + " (position %d); copy it into a local variable that is not reassigned, var t = %1$s, and use t";
        // The block comes first: the error is on the reassignment; it comes after: on the item that holds it.
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; var f = { x -> x + s }; s = 1; s"))
                .hasMessage(message.formatted("s", 37));
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; s = 1; { x -> x + s }")).hasMessage(message.formatted("s", 20));
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; s = { x -> s }; s")).hasMessage(message.formatted("s", 13));
        assertThatThrownBy(() -> bodyOf("p -> var f = { x -> p }; p = 2; p")).hasMessage(message.formatted("p", 22));
        // Every way a block or a lambda uses it, however deep.
        for (String use : List.of("{ x -> s }", "{ x -> $s }", "{ x -> \"<$s>\" }", "{ x -> $s.length() }",
                "List.of(1).stream().map(x -> s)", "List.of(1).forEach(x -> { var t = s; t })", "{ x -> { y -> s } }",
                "{ (ls | where { f -> f.name == s }) }", "{ x -> var t = 1; s }", "{ x -> var t = 1; t = s; t }",
                "{ x -> new StringBuilder(s) }", "{ x -> [String] s }", "{ x -> [1, s][0] }", "{ x -> x ? s : 0 }",
                "{ x -> x ? 0 : -s }", "{ x -> s ? 0 : 1 }", "{ x -> s::toString }", "{ x -> s.length }", "{ x -> s*.length }",
                "{ x -> x*.compareTo(s) }", "{ x -> $f(s) }", "{ x -> \"$(s)\" }", "{ x -> (echo $s) }",
                "{ x -> (echo $s/x b) }", "{ (s) }", "{ x -> (echo a > $s) }", "{ x -> ($s | where { $_ }) }")) {
            assertThatThrownBy(() -> bodyOf("p -> var s = 0; s = 1; " + use)).as(use)
                    .hasMessageContaining("s is reassigned in this block");
        }
    }

    @Test
    void aBlockReadsTheVariablesOfAnEnclosingBlockWithoutReassigningThem() {
        String message = "syntax: %s belongs to an enclosing block: as in Java, a block or a lambda inside it can read it,"
                + " not reassign it (position %d); declare a local variable, var t = …";
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; var f = { x -> s = x; x }; s"))
                .hasMessage(message.formatted("s", 2));
        assertThatThrownBy(() -> bodyOf("p -> List.of(1).forEach(x -> { p = x; }); p")).hasMessage(message.formatted("p", 2));
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; { x -> $s = 1; x }")).hasMessage(message.formatted("s", 5));
        // $s = … in the body: the hint to write it without $.
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; $s = 1; s"))
                .hasMessage("syntax: a variable is reassigned without $: s = … (position 16)");
        // A shell variable, a name that is not a variable or a property keep the message of = in an expression.
        assertThatThrownBy(() -> bodyOf("p -> $x = 1; p")).hasMessageContaining("to compare, use ==");
        assertThatThrownBy(() -> bodyOf("p -> x = 1; p")).hasMessageContaining("to compare, use ==");
        assertThatThrownBy(() -> bodyOf("p -> var s = p; s.x = 1; s")).hasMessageContaining("to compare, use ==");
        // A reassignment is not the value of the block.
        for (String body : List.of("p -> var s = 0; s = 1", "p -> var s = 0; s = 1;")) {
            assertThatThrownBy(() -> bodyOf(body)).hasMessage(
                    "syntax: a block ends with an expression, its value: after s = …; write what the block gives, e.g. s");
        }
    }

    @Test
    void ifAndLoopsAreNotPartOfABlock() {
        for (String statement : List.of("if (p) 1", "for (x : p) 1", "while (p) 1", "do { 1 } while (p)")) {
            String word = statement.substring(0, statement.indexOf(' '));
            assertThatThrownBy(() -> bodyOf("p -> " + statement)).hasMessage("syntax: " + word
                    + " is not supported in a block (position 2): write a condition as cond ? a : b, a loop with a stream");
        }
        assertThatThrownBy(() -> bodyOf("p -> var a = 1; if (p) a")).hasMessageContaining("if is not supported in a block (position 13)");
        // Elsewhere than at the start of an item, they are names, as any other word.
        assertThat(bodyOf("p -> p.get(do)")).isEqualTo(new Invoke(P, "get", List.of(new Name("do"))));
    }

    @Test
    void theErrorsOfABodyInFrench() {
        LanguageSetting.set(Locale.FRENCH);
        assertThatThrownBy(() -> bodyOf("p -> var s = p;")).hasMessage(
                "syntaxe : un bloc se termine par une expression, sa valeur : après var s = …; écrire ce que donne le bloc, ex. s");
        assertThatThrownBy(() -> bodyOf("p -> return 1; 2"))
                .hasMessage("syntaxe : return donne la valeur du bloc : rien ne peut le suivre (position 12)");
        assertThatThrownBy(() -> bodyOf("p -> return;")).hasMessage("syntaxe : valeur attendue après return (position 2)");
        assertThatThrownBy(() -> bodyOf("p -> var s = 1; var s = 2; s"))
                .hasMessage("syntaxe : la variable s est déjà définie (position 17)");
        assertThatThrownBy(() -> bodyOf("p -> var $x = 1; $x"))
                .hasMessage("syntaxe : une variable locale s'écrit sans $ : var x = … (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var = 1; 2")).hasMessage("syntaxe : nom attendu après var (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var null = 0; 1"))
                .hasMessage("syntaxe : null ne peut pas nommer une variable locale (position 6)");
        assertThatThrownBy(() -> bodyOf("p -> var s = 0; s = 1; { x -> s }")).hasMessage("syntaxe : s est réaffectée dans ce bloc :"
                + " comme en Java, un bloc ou une lambda qu'il contient ne peut pas l'utiliser (position 20) ; la copier dans une"
                + " variable locale non réaffectée, var t = s, et utiliser t");
        assertThatThrownBy(() -> bodyOf("p -> { x -> p = x; x }")).hasMessage("syntaxe : p appartient à un bloc englobant :"
                + " comme en Java, un bloc ou une lambda qu'il contient peut la lire, pas la réaffecter (position 2) ;"
                + " déclarer une variable locale, var t = …");
        assertThatThrownBy(() -> bodyOf("p -> $p = 1; p")).hasMessage("syntaxe : une variable se réaffecte sans $ : p = … (position 5)");
        assertThatThrownBy(() -> bodyOf("p -> p = 1")).hasMessage(
                "syntaxe : un bloc se termine par une expression, sa valeur : après p = …; écrire ce que donne le bloc, ex. p");
        assertThatThrownBy(() -> bodyOf("p -> String s = p; s"))
                .hasMessage("syntaxe : une variable locale se déclare avec var, sans type : var s = … (position 2)");
        assertThatThrownBy(() -> bodyOf("p -> while (p) 1")).hasMessage("syntaxe : while n'est pas pris en charge dans un bloc"
                + " (position 2) : écrire une condition cond ? a : b, une boucle avec un stream");
    }
}
