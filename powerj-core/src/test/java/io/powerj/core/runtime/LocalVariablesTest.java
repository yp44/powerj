package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.support.FakeCmdlets;

/** Local variables and expressions run for their effect in the body of a block or a lambda (FR-81). */
class LocalVariablesTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private Session session;
    private Interpreter interpreter;

    @BeforeEach
    void setUp() {
        session = new Session(tmp, tmp, Map.of("PATH", ""));
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.of(FakeCmdlets.all()));
    }

    private String run(String line) throws Exception {
        out.getBuffer().setLength(0);
        errors.clear();
        interpreter.execute(line);
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    private Object value(String expression) throws Exception {
        run("$r = " + expression);
        assertThat(errors).isEmpty();
        return session.variable("r");
    }

    @Test
    void aLocalHoldsAnIntermediateValue() throws Exception {
        run("$aa = { p -> var s = \"Hello \" + p + \"!\";\n    s.toUpperCase()\n}");
        assertThat(value("$aa(\"bob\")")).isEqualTo("HELLO BOB!");
        assertThat(value("$aa.invoke(\"bob\")")).isEqualTo("HELLO BOB!");
        assertThat(value("{ p -> var a = p; var b = a + 1; return b * 2; }.invoke(3)")).isEqualTo(8);
        assertThat(value("{ p -> var a = null; a == null }.invoke(1)")).isEqualTo(true);
    }

    @Test
    void eachItemRunsInOrderAndOnlyTheLastGivesTheValue() throws Exception {
        run("$log = new java.util.ArrayList()");
        run("$f = { p -> $log.add(\"a\"); $log.add(p); $log.size() }");
        assertThat(value("$f(\"b\")")).isEqualTo(2);
        assertThat(value("$log")).asString().isEqualTo("[a, b]");
    }

    @Test
    void localsInThePipeline() throws Exception {
        assertThat(run("items | eval-each { f -> var n = f.name; n.length() }")).isEqualTo("5\n5\n5\n");
        assertThat(run("items | eval-each { var n = $_.size; n + 1 }")).isEqualTo("11\n21\n31\n");
        assertThat(run("items | filter { f -> var big = f.size > 10; big } | count")).isEqualTo("2\n");
        // A block compiled from a text by a cmdlet (CmdletContext.compile) has the same body.
        assertThat(run("items | filter \"var s = \\$_.size; s > 10\" | count")).isEqualTo("2\n");
        assertThat(errors).isEmpty();
    }

    @Test
    void aLocalIsCapturedByTheBlocksAndLambdasCreatedAfterIt() throws Exception {
        assertThat(value("{ p -> var suffix = \"!\"; List.of(\"a\", \"b\").stream().map(x -> x + suffix).toList() }.invoke(1)"))
                .asString().isEqualTo("[a!, b!]");
        assertThat(value("{ p -> var suffix = \"!\"; var g = { x -> x + suffix }; $g(\"a\") }.invoke(1)")).isEqualTo("a!");
        // The block keeps the value after the call that made it has ended, as a Java lambda does.
        run("$suffixer = { s -> var suffix = s; { x -> x + suffix } }");
        run("$bang = $suffixer(\"!\")");
        run("$ask = $suffixer(\"?\")");
        assertThat(value("$bang(\"a\") + $ask(\"b\")")).isEqualTo("a!b?");
    }

    @Test
    void aLocalIsReadWithItsDollarAsAParameterIs() throws Exception {
        assertThat(value("{ p -> var s = p + \"!\"; \"<$s>\" }.invoke(\"x\")")).isEqualTo("<x!>");
        assertThat(value("{ p -> var s = p; $s.length() }.invoke(\"abc\")")).isEqualTo(3);
        run("$hello = { p -> \"Hello \" + p }");
        assertThat(value("{ p -> var g = $hello; $g(p) }.invoke(\"x\")")).isEqualTo("Hello x");
        // Inside the body it hides the shell variable of the same name, which does not change.
        run("$s = \"shell\"");
        assertThat(value("{ p -> var s = \"local\"; \"$s\" }.invoke(1)")).isEqualTo("local");
        assertThat(session.variable("s")).isEqualTo("shell");
        // Its value may read the shell variable it is about to hide.
        assertThat(value("{ p -> var s = $s + \"!\"; s }.invoke(1)")).isEqualTo("shell!");
    }

    @Test
    void eachCallHasItsOwnLocals() throws Exception {
        run("$fact = { n -> var m = n - 1; n <= 1 ? 1L : n * $fact(m) }");
        assertThat(value("$fact(20)")).isEqualTo(2_432_902_008_176_640_000L);
        // mine is declared before the recursive call: shared locals would give it the value of the innermost call.
        run("$sum = { n -> var mine = n; var rest = n == 0 ? 0 : $sum(n - 1); mine + rest }");
        assertThat(value("$sum(10)")).isEqualTo(55);
    }

    @Test
    void aLocalOrAParameterIsReassignedAsInJava() throws Exception {
        run("$zz = { p -> var s = \"Hello\";\n s = s + \" \" + p;\n return s.toUpperCase();\n}");
        assertThat(value("$zz(\"bob\")")).isEqualTo("HELLO BOB");
        assertThat(value("{ p -> p = p * 2; p = p + 1; p }.invoke(5)")).isEqualTo(11);
        assertThat(value("{ p -> var s = 1; s = 2; \"$s\" }.invoke(1)")).isEqualTo("2");
        assertThat(value("{ p -> var s = p; s = null; s == null }.invoke(1)")).isEqualTo(true);
        // A block uses a copy that is not reassigned, as in Java.
        assertThat(value("{ p -> var n = p; n = n * 10; var m = n; List.of(1, 2).stream().map(x -> x + m).toList() }.invoke(1)"))
                .asString().isEqualTo("[11, 12]");
        // Each call starts again from its own values.
        run("$twice = { n -> var total = 0; total = total + n; total = total + n; total }");
        assertThat(value("$twice(1) + $twice(5)")).isEqualTo(12);
        run("$sum = { n -> var total = n; total = total + (n == 0 ? 0 : $sum(n - 1)); total }");
        assertThat(value("$sum(10)")).isEqualTo(55);
        // A shell variable of the same name does not change.
        run("$s = \"shell\"");
        assertThat(value("{ p -> var s = 1; s = 2; s }.invoke(1)")).isEqualTo(2);
        assertThat(session.variable("s")).isEqualTo("shell");
    }

    @Test
    void aLocalHidesAClassOfTheSameName() throws Exception {
        assertThat(value("{ var Math = 2; Math * 3 }.invoke(null)")).isEqualTo(6);
        assertThat(value("Math.max(1, 2)")).isEqualTo(2);
    }

    @Test
    void anItemThatFailsEndsTheBlockWithItsError() throws Exception {
        run("$log = new java.util.ArrayList()");
        assertThat(run("items | eval-each { f -> var c = f.name.charAt(10); $log.add(c); c } | count")).isEqualTo("0\n");
        assertThat(errors).hasSize(3).allSatisfy(error -> assertThat(error).startsWith("eval-each: "));
        assertThat(value("$log.size()")).isEqualTo(0);
        run("{ p -> nothing; 1 }.invoke(1)");
        assertThat(errors).singleElement().asString().contains("nothing");
    }

    /** In a Java call, s -> { … } gives the value of its body, as in Java; it used to give a block. */
    @Test
    void aStatementLambdaInAJavaCallGivesItsValue() throws Exception {
        run("$l = [\"a\", \"bb\"]");
        assertThat(value("$l.stream().map(s -> { s.length() }).toList()")).asString().isEqualTo("[1, 2]");
        assertThat(value("$l.stream().map(s -> { var t = s + \"x\"; return t.length(); }).toList()")).asString()
                .isEqualTo("[2, 3]");
        run("$seen = new java.util.ArrayList()");
        run("$l.forEach(s -> { $seen.add(s.toUpperCase()); })");
        assertThat(value("$seen")).asString().isEqualTo("[A, BB]");
        run("$apply = { (f, x) -> f.invoke(x) }");
        assertThat(value("$apply(s -> { var n = s.length(); n * 10 }, \"abc\")")).isEqualTo(30);
        // A lambda that has to return a block puts it in parentheses.
        assertThat(value("$l.stream().map(s -> ({ s.length() })).toList().getFirst()")).isInstanceOf(CompiledBlock.class);
    }
}
