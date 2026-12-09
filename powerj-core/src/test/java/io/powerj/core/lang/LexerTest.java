package io.powerj.core.lang;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.powerj.core.lang.Ast.Expression;

class LexerTest {

    private static Token.Word w(String text) {
        return new Token.Word(text);
    }

    private static Token.Expr s(String text) {
        return new Token.Expr(new Ast.StringExpression(List.of(new StringPart.Text(text))));
    }

    private static Token.Expr e(Expression expression) {
        return new Token.Expr(expression);
    }

    private static Ast.VariableExpression v(String name) {
        return new Ast.VariableExpression(name, List.of());
    }

    @Test
    void wordsKeepBackslashesLiterally() {
        assertThat(Lexer.tokenize("cd C:\\Users\\yves")).containsExactly(w("cd"), w("C:\\Users\\yves"));
        assertThat(Lexer.tokenize("ls C:\\")).containsExactly(w("ls"), w("C:\\"));
    }

    @Test
    void stringsUseJavaEscapes() {
        assertThat(Lexer.tokenize("\"C:\\\\Program Files\"")).containsExactly(s("C:\\Program Files"));
        assertThat(Lexer.tokenize("\"a\\tb\\n\\\"c\\\" \\u00e9\"")).containsExactly(s("a\tb\n\"c\" é"));
        assertThat(Lexer.tokenize("\"\"")).containsExactly(s(""));
    }

    @Test
    void unknownEscapeIsAnError() {
        assertThatThrownBy(() -> Lexer.tokenize("\"C:\\dev\"")).hasMessageContaining("unknown escape \\d");
        assertThatThrownBy(() -> Lexer.tokenize("\"C:\\Users\"")).hasMessageContaining("unknown escape \\U");
    }

    @Test
    void unclosedStringIsAnError() {
        assertThatThrownBy(() -> Lexer.tokenize("echo \"abc")).hasMessageContaining("unclosed string");
    }

    @Test
    void stringsInterpolateVariablesAndGroups() {
        assertThat(Lexer.tokenize("\"code $exit, duration $last.duration $ alone \\$x\"")).containsExactly(e(
                new Ast.StringExpression(List.of(
                        new StringPart.Text("code "),
                        new StringPart.Interpolation("exit", List.of()),
                        new StringPart.Text(", duration "),
                        new StringPart.Interpolation("last", List.of(new Accessor.Property("duration"))),
                        new StringPart.Text(" $ alone $x")))));
        var parts = ((Ast.StringExpression) ((Token.Expr) Lexer.tokenize("\"n=$(1 + 2) $(ls).\"").getFirst())
                .expression()).parts();
        assertThat(parts).hasSize(5);
        // a $( ) of a string is a subshell (FR-83); one expression is its only statement
        assertThat(((StringPart.Embedded) parts.get(1)).expression()).isInstanceOfSatisfying(Ast.Subshell.class,
                sub -> assertThat(sub.script().steps()).singleElement().satisfies(step ->
                        assertThat(step.statement().body()).isEqualTo(new Ast.ExpressionBody(new Ast.Binary(
                                Ast.Operator.ADD, new Ast.Literal(1), new Ast.Literal(2))))));
        assertThat(((StringPart.Embedded) parts.get(3)).expression()).isInstanceOf(Ast.Subshell.class);
    }

    @Test
    void variablesWithAccessorsAndCalls() {
        assertThat(Lexer.tokenize("echo $l[0] $last.exitCode $x.size() $? $_")).containsExactly(
                w("echo"),
                e(new Ast.At(v("l"), new Ast.Literal(0))),
                e(new Ast.Get(v("last"), "exitCode")),
                e(new Ast.Invoke(v("x"), "size", List.of())),
                e(v("?")),
                e(v("_")));
    }

    @Test
    void aVariableFollowedByParenthesesIsOneCallAsAnArgument() {
        var peter = s("Peter").expression();
        var call = new Ast.CallBlock(v("f"), List.of(peter));
        assertThat(Lexer.tokenize("cmd /c echo $f(\"Peter\")")).containsExactly(w("cmd"), w("/c"), w("echo"), e(call));
        assertThat(Lexer.tokenize("cmd /c echo $f(\"Peter\").length() x")).containsExactly(w("cmd"), w("/c"),
                w("echo"), e(new Ast.Invoke(call, "length", List.of())), w("x"));
        assertThat(Lexer.tokenize("cat $f(\"Peter\")/x")).containsExactly(w("cat"), e(call), w("/x")); // ends the word
        // With a blank, as before: the variable, then a group.
        assertThat(Lexer.tokenize("cmd /c echo $f (\"Peter\")")).containsExactly(w("cmd"), w("/c"), w("echo"),
                e(v("f")), e(peter));
        assertThat(Lexer.tokenize("cmd /c echo ($f)(1)")).containsExactly(w("cmd"), w("/c"), w("echo"),
                e(v("f")), e(new Ast.Literal(1))); // a group is not called: as before
        // After a quoted text or a variable, the word goes on (FR-32c), as after a Java call.
        assertThat(Lexer.tokenize("cat \"a\"$f(\"Peter\")/x")).containsExactly(w("cat"), new Token.Compound(List.of(
                s("a"), e(call), w("/x"))));
        assertThat(Lexer.tokenize("$f(\"Peter\")")).containsExactly(e(call));
        assertThat(Lexer.tokenize("$f(\"Peter\") | count")).first().isEqualTo(e(call));
        assertThatThrownBy(() -> Lexer.tokenize("cmd /c echo $f(1)(2)")).hasMessageContaining("only a variable can be called");
        // In a string, nothing changes: $f, then the text.
        assertThat(Lexer.tokenize("\"$f(1)\"")).containsExactly(e(new Ast.StringExpression(List.of(
                new StringPart.Interpolation("f", List.of()), new StringPart.Text("(1)")))));
    }

    @Test
    void argumentExpressionsStopAtWhitespace() {
        assertThat(Lexer.tokenize("echo $a + 1")).containsExactly(w("echo"), e(v("a")), w("+"), w("1"));
    }

    @Test
    void statementExpressionsAllowOperatorsButNotCommandSyntax() {
        assertThat(Lexer.tokenize("$a + 1 > out.txt")).containsExactly(
                e(new Ast.Binary(Ast.Operator.ADD, v("a"), new Ast.Literal(1))),
                new Token.Redirection(RedirectedStream.OUT, false), w("out.txt"));
        assertThat(Lexer.tokenize("$a && $b")).containsExactly(e(v("a")), new Token.Separator(Connector.IF_SUCCESS),
                e(v("b")));
        assertThat(Lexer.tokenize("($a > 1 && $b)")).hasSize(1);
    }

    @Test
    void javaNamesAtCommandPosition() {
        assertThat(Lexer.tokenize("Math.max(3, 7)")).singleElement().isInstanceOf(Token.Expr.class);
        assertThat(Lexer.tokenize("new java.io.File(\"x\")")).singleElement().isInstanceOf(Token.Expr.class);
        assertThat(Lexer.tokenize("[long] 5")).singleElement().isEqualTo(e(new Ast.Cast("long", new Ast.Literal(5))));
        // Without attached parentheses, a qualified name is an expression only if it denotes a class or a field.
        assertThat(Lexer.tokenize("notepad.exe fichier.txt")).containsExactly(w("notepad.exe"), w("fichier.txt"));
        assertThat(Lexer.tokenize("java -version")).containsExactly(w("java"), w("-version"));
        assertThat(Lexer.tokenize("Math.PI", Set.of("Math.PI")::contains)).singleElement()
                .isEqualTo(e(new Ast.Get(new Ast.Name("Math"), "PI")));
        assertThat(Lexer.tokenize("Math.PI")).containsExactly(w("Math.PI"));
        // As an argument: only attached calls.
        assertThat(Lexer.tokenize("cat Path.of(\"a\") a.b")).containsExactly(w("cat"),
                e(new Ast.Invoke(new Ast.Name("Path"), "of", List.of(new Ast.StringExpression(
                        List.of(new StringPart.Text("a")))))), w("a.b"));
    }

    @Test
    void separatorsAndRedirections() {
        assertThat(Lexer.tokenize("a;b && c||d > f >> g 2> h 2>> i")).containsExactly(
                w("a"), new Token.Separator(Connector.ALWAYS), w("b"),
                new Token.Separator(Connector.IF_SUCCESS), w("c"),
                new Token.Separator(Connector.IF_FAILURE), w("d"),
                new Token.Redirection(RedirectedStream.OUT, false), w("f"),
                new Token.Redirection(RedirectedStream.OUT, true), w("g"),
                new Token.Redirection(RedirectedStream.ERR, false), w("h"),
                new Token.Redirection(RedirectedStream.ERR, true), w("i"));
    }

    @Test
    void loneAmpersandRunsInTheBackground() {
        assertThat(Lexer.tokenize("xeyes &")).containsExactly(w("xeyes"), new Token.Background());
        assertThat(Lexer.tokenize("xeyes& xclock")).containsExactly(w("xeyes"), new Token.Background(), w("xclock"));
        assertThat(Lexer.tokenize("a &; b")).containsExactly(w("a"), new Token.Background(),
                new Token.Separator(Connector.ALWAYS), w("b"));
        assertThat(Lexer.tokenize("a && b")).containsExactly(w("a"), new Token.Separator(Connector.IF_SUCCESS), w("b"));
        assertThat(Lexer.tokenize("cmd 2>&1 &")).containsExactly(w("cmd"),
                new Token.Redirection(RedirectedStream.ERR_TO_OUT, false), new Token.Background());
        // Inside a word, & followed by something else stays in the word (URL parameters).
        assertThat(Lexer.tokenize("curl http://x?a=1&b=2")).containsExactly(w("curl"), w("http://x?a=1&b=2"));
        assertThat(Lexer.tokenize("echo \"a & b\"")).hasSize(2);
    }

    @Test
    void assignmentAndOptionsWithEquals() {
        assertThat(Lexer.tokenize("$x = ls --count=5")).containsExactly(
                new Token.AssignTo("x"), w("ls"), w("--count=5"));
        assertThat(Lexer.tokenize("$x == 1")).singleElement().isInstanceOf(Token.Expr.class);
    }

    @Test
    void dollarNotFollowedByANameIsAWord() {
        assertThat(Lexer.tokenize("echo $ 5$")).containsExactly(w("echo"), w("$"), w("5$"));
    }

    private static List<StringPart> parts(String line) {
        return ((Ast.StringExpression) ((Token.Expr) Lexer.tokenize(line).getFirst()).expression()).parts();
    }

    @Test
    void interpolatedVariablesWithIndexes() {
        assertThat(parts("\"$l[0] $l[-1].name $? $_\"")).containsExactly(
                new StringPart.Interpolation("l", List.of(new Accessor.Index(0))),
                new StringPart.Text(" "),
                new StringPart.Interpolation("l", List.of(new Accessor.Index(-1), new Accessor.Property("name"))),
                new StringPart.Text(" "),
                new StringPart.Interpolation("?", List.of()),
                new StringPart.Text(" "),
                new StringPart.Interpolation("_", List.of()));
        assertThatThrownBy(() -> Lexer.tokenize("\"$l[x]\"")).hasMessage("syntax: invalid index (position 4), expected: [number]");
        assertThatThrownBy(() -> Lexer.tokenize("\"$l[-]\"")).hasMessageContaining("invalid index");
        assertThatThrownBy(() -> Lexer.tokenize("\"$l[")).hasMessageContaining("invalid index");
    }

    @Test
    void allStringEscapes() {
        assertThat(Lexer.tokenize("\"\\r\\b\\f\\0\\$x\"")).containsExactly(s("\r\b\f\0$x"));
        assertThatThrownBy(() -> Lexer.tokenize("\"abc\\")).hasMessage("syntax: backslash at end of string");
        assertThatThrownBy(() -> Lexer.tokenize("\"\\u00\"")).hasMessage("syntax: incomplete \\u escape");
        assertThatThrownBy(() -> Lexer.tokenize("\"\\uZZZZ\"")).hasMessage("syntax: invalid \\uZZZZ escape");
    }

    @Test
    void textBlocks() {
        assertThat(Lexer.tokenize("\"\"\"\n    one\n      two\n    \"\"\"")).containsExactly(s("one\n  two\n"));
        assertThat(Lexer.tokenize("\"\"\" \t\r\n  say \"hi\"\r\n  \"\"\"")).containsExactly(s("say \"hi\"\n"));
        assertThat(Lexer.tokenize("\"\"\"\n  a \\\"\"\" b\n  \"\"\"")).containsExactly(s("a \"\"\" b\n"));
        assertThatThrownBy(() -> Lexer.tokenize("\"\"\"abc\"\"\""))
                .hasMessage("syntax: a text block opens with \"\"\" followed by a line break (position 1)");
        assertThatThrownBy(() -> Lexer.tokenize("x \"\"\"\n abc"))
                .hasMessage("syntax: unclosed text block (position 3)");
    }

    @Test
    void whatStartsAnExpressionAtCommandPosition() {
        assertThat(Lexer.expressionAt("", 0, _ -> false)).isFalse();
        assertThat(Lexer.expressionAt("$", 0, _ -> false)).isFalse();
        assertThat(Lexer.expressionAt("$?", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("'a'", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("42", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("-x", 0, _ -> false)).isFalse();
        assertThat(Lexer.expressionAt("null", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("String::valueOf", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("new File(\"x\")", 0, _ -> false)).isTrue();
        assertThat(Lexer.expressionAt("new 1", 0, _ -> false)).isFalse();
        assertThat(Lexer.expressionAt("new", 0, _ -> false)).isFalse();
        assertThat(Lexer.expressionAt("java.lang.Math.PI", 0, "java.lang.Math.PI"::equals)).isTrue();
        assertThat(Lexer.expressionAt("java.lang.Math.PI x", 0, _ -> false)).isFalse();
    }

    @Test
    void aWordThatOnlyStartsWithADigitIsACommand() {
        for (String command : new String[] {"7z", "7z a x.zip", "7za", "7z.exe", "2to3", "1password", "7z-x"}) {
            assertThat(Lexer.expressionAt(command, 0, _ -> false)).as(command).isFalse();
        }
        for (String literal : new String[] {"42", "1.5", "3L", "7d", "10kb", "250ms", "3+4", "10*2", "7d + 1", "5S", "2MB", "(1)"}) {
            assertThat(Lexer.expressionAt(literal, 0, _ -> false)).as(literal).isTrue();
        }
        assertThat(Lexer.tokenize("7z a x.zip")).containsExactly(w("7z"), w("a"), w("x.zip"));
    }

    @Test
    void errorRedirectionOnlyAfterABlank() {
        assertThat(Lexer.tokenize("a2>b")).containsExactly(w("a2"), new Token.Redirection(RedirectedStream.OUT, false), w("b"));
        assertThat(Lexer.tokenize("2>x")).containsExactly(new Token.Redirection(RedirectedStream.ERR, false), w("x"));
    }

    // --- Compound words: pieces written without a blank (FR-32c, issue #73) ---

    private static Token.Compound c(Token... pieces) {
        return new Token.Compound(List.of(pieces));
    }

    @Test
    void aQuotedTextFollowedByPlainTextIsOneWord() {
        assertThat(Lexer.tokenize("echo \"my docs\"/*")).containsExactly(w("echo"), c(s("my docs"), w("/*")));
    }

    @Test
    void aVariableFollowedByPlainTextIsOneWord() {
        assertThat(Lexer.tokenize("ls $d/*.txt")).containsExactly(w("ls"), c(e(v("d")), w("/*.txt")));
    }

    @Test
    void anOptionWithAQuotedValueIsOneWord() {
        assertThat(Lexer.tokenize("git --message=\"a b\"")).containsExactly(w("git"), c(w("--message="), s("a b")));
    }

    @Test
    void plainTextQuotedTextPlainTextIsOneWord() {
        assertThat(Lexer.tokenize("echo x\"y\"z")).containsExactly(w("echo"), c(w("x"), s("y"), w("z")));
        assertThat(Lexer.tokenize("echo \"a\"\"b\"")).containsExactly(w("echo"), c(s("a"), s("b")));
    }

    @Test
    void aVariableRightAfterAQuotedTextOrAVariableIsAVariable() {
        assertThat(Lexer.tokenize("echo \"a\"$b")).containsExactly(w("echo"), c(s("a"), e(v("b"))));
        assertThat(Lexer.tokenize("echo $a$b")).containsExactly(w("echo"), c(e(v("a")), e(v("b"))));
    }

    @Test
    void aDollarInTheMiddleOfPlainTextIsAPlainCharacter() {
        assertThat(Lexer.tokenize("grep foo$ f")).containsExactly(w("grep"), w("foo$"), w("f"));
        assertThat(Lexer.tokenize("echo a$b")).containsExactly(w("echo"), w("a$b"));
    }

    @Test
    void aBlankEndsTheWord() {
        assertThat(Lexer.tokenize("echo \"a\" b")).containsExactly(w("echo"), s("a"), w("b"));
        assertThat(Lexer.tokenize("echo $d /x")).containsExactly(w("echo"), e(v("d")), w("/x"));
    }

    @Test
    void aLoneQuotedTextOrVariableIsNotACompoundWord() {
        assertThat(Lexer.tokenize("echo \"a\"")).containsExactly(w("echo"), s("a"));
        assertThat(Lexer.tokenize("echo $d")).containsExactly(w("echo"), e(v("d")));
        assertThat(Lexer.tokenize("echo abc")).containsExactly(w("echo"), w("abc"));
    }

    @Test
    void operatorsAndSeparatorsStillEndAWord() {
        assertThat(Lexer.tokenize("echo \"a\"|count")).containsExactly(w("echo"), s("a"), new Token.Pipe(), w("count"));
        assertThat(Lexer.tokenize("echo \"a\">out.txt")).containsExactly(w("echo"), s("a"),
                new Token.Redirection(RedirectedStream.OUT, false), w("out.txt"));
        assertThat(Lexer.tokenize("echo \"a\";echo b")).containsExactly(w("echo"), s("a"),
                new Token.Separator(Connector.ALWAYS), w("echo"), w("b"));
        assertThat(Lexer.tokenize("echo x\"y\"&&echo")).containsExactly(w("echo"), c(w("x"), s("y")),
                new Token.Separator(Connector.IF_SUCCESS), w("echo"));
    }

    @Test
    void theNameOfACommandIsNeverGlued() {
        assertThat(Lexer.tokenize("x\"y\"")).containsExactly(w("x"), s("y"));
    }

    @Test
    void theTargetOfARedirectionCanBeACompoundWord() {
        assertThat(Lexer.tokenize("echo x > \"my docs\"/out.txt")).containsExactly(w("echo"), w("x"),
                new Token.Redirection(RedirectedStream.OUT, false), c(s("my docs"), w("/out.txt")));
    }
}
