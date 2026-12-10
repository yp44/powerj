package io.powerj.core.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.powerj.core.assist.Highlights.Kind;
import io.powerj.core.assist.Highlights.Span;
import io.powerj.core.runtime.CommandKind;

/** Input highlighting (FR-08). */
class HighlightsTest {

    private static List<Span> of(String line) {
        return Highlights.of(line, name -> switch (name) {
            case "ls", "where", "map" -> CommandKind.CMDLET;
            case "cd" -> CommandKind.BUILTIN;
            case "git", "^ls" -> CommandKind.NATIVE;
            default -> CommandKind.UNKNOWN;
        }, Set.of("Math.PI")::contains);
    }

    private static String colored(String line, Kind kind) {
        return String.join(",", of(line).stream().filter(s -> s.kind() == kind)
                .map(s -> line.substring(s.start(), s.end())).toList());
    }

    @Test
    void commandsByNature() {
        String line = "ls -r | where { $_.dir } ; git log && nope || cd ..";
        assertThat(colored(line, Kind.CMDLET)).isEqualTo("ls,where");
        assertThat(colored(line, Kind.NATIVE)).isEqualTo("git");
        assertThat(colored(line, Kind.UNKNOWN)).isEqualTo("nope");
        assertThat(colored(line, Kind.BUILTIN)).isEqualTo("cd");
        assertThat(colored(line, Kind.OPTION)).isEqualTo("-r");
        assertThat(colored(line, Kind.VARIABLE)).isEqualTo("$_");
        assertThat(colored("^ls", Kind.NATIVE)).isEqualTo("^ls");
    }

    @Test
    void stringsAndVariables() {
        String line = "$x = ls \"a b\" $y";
        assertThat(colored(line, Kind.VARIABLE)).isEqualTo("$x,$y");
        assertThat(colored(line, Kind.STRING)).isEqualTo("\"a b\"");
        assertThat(colored(line, Kind.CMDLET)).isEqualTo("ls");
        assertThat(colored("git commit -m \"non ferm", Kind.STRING)).isEqualTo("\"non ferm");
    }

    @Test
    void javaExpressionsAreNotUnknownCommands() {
        assertThat(colored("Math.max(1, 2)", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("Math.PI", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("new File(\"x\")", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("(ls)*.name", Kind.CMDLET)).isEqualTo("ls");
        assertThat(colored("ls | where { f -> f.size > 1 }", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("ls | where { f -> f.size > 1 }", Kind.OPTION)).isEmpty();
    }

    @Test
    void theStatementsOfASubshellAreCommands() {
        String line = "$b = $(cd sub && git log; nope) && ls";
        assertThat(colored(line, Kind.BUILTIN)).isEqualTo("cd");
        assertThat(colored(line, Kind.NATIVE)).isEqualTo("git");
        assertThat(colored(line, Kind.UNKNOWN)).isEqualTo("nope");
        assertThat(colored(line, Kind.CMDLET)).isEqualTo("ls");
        assertThat(colored(line, Kind.VARIABLE)).isEqualTo("$b");
    }

    @Test
    void aBlockCallIsColoredAsAJavaCall() {
        String line = "$apply(s -> (s.length()), \"abc\")";
        assertThat(colored(line, Kind.UNKNOWN)).isEmpty();
        assertThat(colored(line, Kind.VARIABLE)).isEqualTo("$apply");
        assertThat(colored(line, Kind.STRING)).isEqualTo("\"abc\"");
        assertThat(colored("ls | map { f -> $hello((f.name)) }", Kind.UNKNOWN)).isEmpty();
    }

    @Test
    void parenthesizedLambdaParametersAreNotCommands() {
        assertThat(colored("(ls -r) | map {f -> (f.size) + \": \" + f.name}", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("map { (a, b) -> (a) + (b.x) }", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("$l.stream().map(x -> (x.a)).toList()", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("$l.stream().reduce(0, (a, b) -> (a) + (b))", Kind.UNKNOWN)).isEmpty();
        // outside the lambda, f is no longer a parameter
        assertThat(colored("ls | map { f -> f.name } ; (f.size)", Kind.UNKNOWN)).isEqualTo("f.size");
    }

    /** FR-81: a local variable is an expression in parentheses, as a parameter is, until its block ends. */
    @Test
    void parenthesizedLocalVariablesAreNotCommands() {
        assertThat(colored("ls | map { f -> var s = f.name; (s.length) + (s) }", Kind.UNKNOWN)).isEmpty();
        assertThat(colored("ls | map { var n = $_.size;\n  (n) }", Kind.UNKNOWN)).isEmpty();
        // outside the block, or a word that only ends with var, is no local
        assertThat(colored("ls | map { var s = 1; s } ; (s.size)", Kind.UNKNOWN)).isEqualTo("s.size");
        assertThat(colored("ls | map { avar s = 1; (s.x) }", Kind.UNKNOWN)).isEqualTo("s.x");
        assertThat(colored("ls | map { var s == 1; (s.x) }", Kind.UNKNOWN)).isEqualTo("s.x");
        // a reassignment is no command either
        assertThat(colored("ls | map { f -> var s = f.name; s = s + \"!\"; f = 1; (s.length) }", Kind.UNKNOWN)).isEmpty();
    }

    @Test
    void aStringWithAnInterpolationOfStringsIsOneString() {
        String line = "git commit -m \"on $(f(\"y\")) done\" ; ls";

        assertThat(colored(line, Kind.STRING)).isEqualTo("\"on $(f(\"y\")) done\"");
        assertThat(colored(line, Kind.NATIVE)).isEqualTo("git");
        assertThat(colored(line, Kind.CMDLET)).isEqualTo("ls");
        assertThat(colored(line, Kind.UNKNOWN)).isEmpty();
    }

    @Test
    void aBraceInsideAnInterpolationDoesNotCloseTheBlock() {
        String line = "ls | map { \"x $(f(\"}\")) y\" } | where { $_.dir }";

        assertThat(colored(line, Kind.STRING)).isEqualTo("\"x $(f(\"}\")) y\"");
        assertThat(colored(line, Kind.CMDLET)).isEqualTo("ls,map,where");
        assertThat(colored(line, Kind.VARIABLE)).isEqualTo("$_");
    }

    @Test
    void anInterpolationThatIsNotClosedRunsToTheEndOfTheLine() {
        assertThat(colored("echo \"a $(f(\"y\"", Kind.STRING)).isEqualTo("\"a $(f(\"y\"");
    }
}
