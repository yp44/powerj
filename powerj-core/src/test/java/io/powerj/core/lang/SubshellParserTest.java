package io.powerj.core.lang;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.powerj.core.lang.Ast.Command;
import io.powerj.core.lang.Ast.ExpressionArgument;
import io.powerj.core.lang.Ast.ExpressionBody;
import io.powerj.core.lang.Ast.Script;
import io.powerj.core.lang.Ast.Subshell;

/**
 * How a subshell {@code $( … )} is read (specification FR-83): a list of statements chained as on a line, where a line
 * break ends a statement, or one expression read as in parentheses.
 */
class SubshellParserTest {

    /** The script of the subshell that the line {@code line} is made of. */
    private static Script subshell(String line) {
        var steps = Parser.parse(line).steps();
        assertThat(steps).hasSize(1);
        var body = steps.getFirst().statement().body();
        assertThat(body).isInstanceOf(ExpressionBody.class);
        assertThat(((ExpressionBody) body).expression()).isInstanceOf(Subshell.class);
        return ((Subshell) ((ExpressionBody) body).expression()).script();
    }

    private static List<Connector> connectors(Script script) {
        return script.steps().stream().map(Ast.Step::connector).toList();
    }

    private static String commandName(Ast.Step step) {
        return ((Command) step.statement().body()).name();
    }

    @Test
    void statementsAreChainedAsOnALine() {
        Script script = subshell("$(cd sub; pwd)");
        assertThat(script.steps()).extracting(SubshellParserTest::commandName).containsExactly("cd", "pwd");

        assertThat(connectors(subshell("$(a && b || c; d)"))).containsExactly(Connector.ALWAYS, Connector.IF_SUCCESS,
                Connector.IF_FAILURE, Connector.ALWAYS);
        assertThat(subshell("$(cd \\YIE\\tmp\\ && $pwd)").steps()).hasSize(2); // the line of the request
    }

    @Test
    void anAssignmentAndARedirectionAreStatementsOfTheSubshell() {
        Script script = subshell("$($a = 1; \"x\" > out.txt)");
        assertThat(script.steps().getFirst().statement().assignTo()).contains("a");
        assertThat(script.steps().get(1).statement().redirects()).hasSize(1);
    }

    @Test
    void aLineBreakEndsAStatementUnlessTheLineEndsWithAPipeOrAChain() {
        assertThat(subshell("$(\n  cd sub\n  pwd\n)").steps()).hasSize(2);
        Script piped = subshell("$(ls |\n  where x)");
        assertThat(piped.steps()).singleElement().satisfies(step ->
                assertThat(step.statement().pipeline().stages()).hasSize(2));
        assertThat(connectors(subshell("$(a &&\n b ||\n c)"))).containsExactly(Connector.ALWAYS,
                Connector.IF_SUCCESS, Connector.IF_FAILURE);
        assertThat(subshell("$(\n\n a\n\n)").steps()).hasSize(1); // blank lines are empty statements
        // review of #270: a blank line after | or && does not end the statement, as at the top level
        Script blank = subshell("$(ls |\n\n  where x\n b &&\n   \n c)");
        assertThat(connectors(blank)).containsExactly(Connector.ALWAYS, Connector.ALWAYS, Connector.IF_SUCCESS);
        assertThat(blank.steps().getFirst().statement().pipeline().stages()).hasSize(2);
    }

    @Test
    void aLineBreakInsideABlockAStringOrAGroupIsABlank() {
        assertThat(subshell("$(map {\n $_ \n})").steps()).hasSize(1);
        assertThat(subshell("$(\"a\nb\")").steps()).hasSize(1);
        assertThat(subshell("$((ls\n | where x))").steps()).hasSize(1);
        assertThat(subshell("$(echo it's\n pwd)").steps()).hasSize(2); // a lone ' is not a quote
    }

    @Test
    void oneExpressionIsReadAsInParentheses() {
        // > compares and && is a logical and: "$($n > 1)" and $($a && $b) keep their meaning
        assertThat(subshell("$($n > 1)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().body()).isEqualTo(new ExpressionBody(new Ast.Binary(Ast.Operator.GT,
                        new Ast.VariableExpression("n", List.of()), new Ast.Literal(1)))));
        assertThat(subshell("$($a && $b)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().redirects()).isEmpty());
        assertThat(subshell("$(\n  $n > 1\n)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().redirects()).isEmpty()); // one expression between line breaks
        // not one expression: statements
        assertThat(subshell("$(\n$x\n-1\n)").steps()).hasSize(2); // two lines are two statements, as on a line
        assertThat(subshell("$($ok && pwd)").steps()).hasSize(2); // review of #270: pwd is a command here
        assertThat(subshell("$($x || ls -l)").steps()).hasSize(2);
        assertThat(subshell("$([1].stream().map(x -> x + 1).toList())").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().body()).isInstanceOf(ExpressionBody.class)); // x is a parameter
        assertThat(subshell("$($ok && mvn package)").steps()).hasSize(2);
        assertThat(subshell("$(Files.exists(p) || mkdir build)").steps()).hasSize(2);
        assertThat(subshell("$(Math.max(1, 2))").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().body()).isInstanceOf(ExpressionBody.class)); // a call, not a command
    }

    @Test
    void aSubshellIsAnArgumentAValueAndAPartOfAString() {
        var args = ((Command) Parser.parse("echo $(pwd) x").steps().getFirst().statement().body()).arguments();
        assertThat(args).hasSize(2);
        assertThat(args.getFirst()).isInstanceOfSatisfying(ExpressionArgument.class, argument ->
                assertThat(argument.expression()).isInstanceOf(Subshell.class));

        var text = (Ast.StringExpression) ((ExpressionBody) Parser.parse("\"x$(cd a; pwd)y\"").steps().getFirst()
                .statement().body()).expression();
        assertThat(text.parts()).hasSize(3).element(1).isInstanceOfSatisfying(StringPart.Embedded.class, part ->
                assertThat(part.expression()).isInstanceOfSatisfying(Subshell.class, sub ->
                        assertThat(sub.script().steps()).hasSize(2)));

        assertThat(subshell("$($(a; b); c)").steps().getFirst().statement().body())
                .isInstanceOfSatisfying(ExpressionBody.class, body ->
                        assertThat(body.expression()).isInstanceOf(Subshell.class));
        assertThat(Parser.parse("$(ls).name").steps().getFirst().statement().body())
                .isInstanceOfSatisfying(ExpressionBody.class, body ->
                        assertThat(body.expression()).isInstanceOf(Ast.Get.class));
    }

    /** Review of #270: $(…)/x is one word, as $dir/x is (FR-32c): rm -r $(cd build; $pwd)/out removes out only. */
    @Test
    void aSubshellIsAPieceOfACompoundWord() {
        var args = ((Command) Parser.parse("rm -r $(cd build; $pwd)/out \"a\"$(pwd)").steps().getFirst().statement()
                .body()).arguments();
        assertThat(args).hasSize(3);
        assertThat(args.get(1)).isInstanceOfSatisfying(Ast.CompoundArgument.class, word -> {
            assertThat(word.pieces()).hasSize(2);
            assertThat(word.pieces().getFirst()).isInstanceOfSatisfying(Ast.ExpressionPiece.class, piece ->
                    assertThat(piece.expression()).isInstanceOf(Subshell.class));
            assertThat(word.pieces().get(1)).isEqualTo(new Ast.TextPiece("/out"));
        });
        assertThat(args.get(2)).isInstanceOf(Ast.CompoundArgument.class); // after a quoted text too

        // in the middle of plain text too: written without a blank, it is one argument, wherever $( is
        var glued = ((Command) Parser.parse("echo x$(pwd)/y a$b foo$ log-$(1 + 1)-x").steps().getFirst().statement()
                .body()).arguments();
        assertThat(glued).hasSize(4);
        assertThat(glued.getFirst()).isInstanceOfSatisfying(Ast.CompoundArgument.class, word -> {
            assertThat(word.pieces()).hasSize(3);
            assertThat(word.pieces().getFirst()).isEqualTo(new Ast.TextPiece("x"));
            assertThat(word.pieces().get(2)).isEqualTo(new Ast.TextPiece("/y"));
        });
        assertThat(glued.get(1)).isEqualTo(new Ast.WordArgument("a$b")); // $name in plain text stays text (FR-32c)
        assertThat(glued.get(2)).isEqualTo(new Ast.WordArgument("foo$"));
        assertThat(glued.get(3)).isInstanceOfSatisfying(Ast.CompoundArgument.class, word ->
                assertThat(word.pieces()).hasSize(3));
    }

    /** Review of #270: a > before a file name redirects, as on a line; before a value it compares. */
    @Test
    void aDottedNameThatIsNotAClassIsAFileName() {
        assertThat(subshell("$($x > out.txt)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().redirects()).hasSize(1));
        assertThat(subshell("$(\"hello\" > hello.txt)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().redirects()).hasSize(1));
        assertThat(subshell("$($x > a.b.size())").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().redirects()).isEmpty()); // a call
    }

    /** Review of #270: as in a script, a line that starts with # is a comment. */
    @Test
    void aCommentLineIsIgnored() {
        assertThat(subshell("$(\n  # go there (or not)\n  cd sub\n  # then\n  pwd\n)").steps())
                .extracting(SubshellParserTest::commandName).containsExactly("cd", "pwd");
        assertThat(subshell("$(ls |\n  # filter\n  where x)").steps()).singleElement().satisfies(step ->
                assertThat(step.statement().pipeline().stages()).hasSize(2));
        assertThat(subshell("$(echo \"a\n# not a comment\")").steps()).hasSize(1); // in a string, text
        assertThat(Scanning.statementBreaks("a\n # c\nb")).isEqualTo("a;    ;b");
    }

    /**
     * Review of #270: $( $( $( … ; 1); 1); 1) used to be parsed twice per level, and so was $( $( … && pwd) && pwd),
     * which is read as an expression first, then as statements because of pwd.
     */
    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // a regression fails, never hangs the build
    void deepSubshellsAreParsedInLinearTime() {
        for (String end : List.of("; 1)", " && pwd)", " || pwd)", " && $x)")) {
            String line = "1";
            for (int i = 0; i < 40; i++) {
                line = "$(" + line + end;
            }
            assertThat(subshell(line).steps()).as(end).isNotEmpty();
        }
    }

    /** The same subshell, read twice by the one that holds it, gives the same error at the same place. */
    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // a regression fails, never hangs the build
    void anErrorDeepInsideIsReportedOnceWhereItIs() {
        String line = "$(a &&)";
        for (int i = 0; i < 40; i++) {
            line = "$(" + line + " && pwd)";
        }
        int alone = offset("$(a &&)");
        assertThat(alone).isNotNegative();
        assertThat(offset(line)).isEqualTo(alone + 2 * 40); // the same place, after the 40 "$(" before it
    }

    private static int offset(String line) {
        try {
            Parser.parse(line);
            throw new AssertionError("no syntax error in " + line);
        } catch (SyntaxException e) {
            return e.offset();
        }
    }

    @Test
    void errorsSayWhatIsWrongWhereItIsInTheLine() {
        assertThatThrownBy(() -> Parser.parse("$()")).hasMessageContaining("empty parentheses");
        assertThatThrownBy(() -> Parser.parse("$( ; )")).hasMessageContaining("empty parentheses");
        assertThatThrownBy(() -> Parser.parse("$(a")).hasMessageContaining("position 2");
        assertThatThrownBy(() -> Parser.parse("x; $(a &&)")).isInstanceOfSatisfying(SyntaxException.class, e -> {
            assertThat(e.getMessage()).contains("&&");
            assertThat(e.offset()).isGreaterThanOrEqualTo(5); // in the line, not in the subshell
        });
        assertThat(subshell("$(a; )").steps()).hasSize(1); // a ; after the last statement is allowed
        // review of #270: a line break is named as such, not as the ; it stands for
        assertThatThrownBy(() -> Parser.parse("$(\n  $x = 3 +\n  4\n)")).isInstanceOfSatisfying(SyntaxException.class,
                e -> assertThat(e.getMessage()).contains("line break").doesNotContain("\";\""));

    }

    @Test
    void aGroupStillHoldsOnePipeline() {
        assertThatThrownBy(() -> Parser.parse("(cd sub && $pwd)")).hasMessageContaining("unexpected \"&&\"");
        assertThatThrownBy(() -> Parser.parse("(a; b)")).isInstanceOf(SyntaxException.class);
    }

    @Test
    void statementBreaksKeepTheLengthOfTheText() {
        String text = "a\n\"b\nc\" {\n}\n";
        String separated = Scanning.statementBreaks(text);
        assertThat(separated).hasSameSizeAs(text).isEqualTo("a;\"b\nc\" {\n};");
        assertThat(Scanning.statementBreaks("a |\nb &&\nc ||\nd &\ne")).isEqualTo("a |\nb &&\nc ||\nd &;e");
    }
}
