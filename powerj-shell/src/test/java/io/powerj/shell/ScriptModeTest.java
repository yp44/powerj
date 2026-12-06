package io.powerj.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Locale;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.api.internal.LanguageSetting;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Session;

/** Non-interactive mode: {@code powerj -c}, {@code .pj} file, standard input (FR-04d). */
class ScriptModeTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();

    private int run(Optional<Iterator<String>> input, String... lines) {
        var session = new Session(tmp, tmp, System.getenv());
        var script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                input);
        return script.run(List.of(lines));
    }

    private ScriptMode script;

    /** A script run from a file, as {@code powerj deploy.pj} does. */
    private int runFile(String file, String... lines) {
        var session = new Session(tmp, tmp, System.getenv());
        script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                Optional.empty());
        return script.run(List.of(lines), file);
    }

    private String output() {
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    @Test
    void successGivesZero() {
        assertThat(run(Optional.empty(), "# commentaire", "", "\"bonjour\"")).isZero();
        assertThat(output()).isEqualTo("bonjour\n");
    }

    @Test
    void exitCodeOfExit() {
        assertThat(run(Optional.empty(), "exit 7", "\"jamais\"")).isEqualTo(7);
        assertThat(output()).isEmpty();
    }

    @Test
    void blockingErrorStopsTheScriptWithOne() {
        assertThat(run(Optional.empty(), "commandeinconnue", "\"jamais\"")).isEqualTo(1);
        assertThat(errors).containsExactly("unknown command: commandeinconnue");
        assertThat(output()).isEmpty();
    }

    @Test
    void errorsInFrench() {
        LanguageSetting.set(Locale.FRENCH);
        try {
            assertThat(run(Optional.empty(), "commandeinconnue")).isEqualTo(1);
            assertThat(errors).containsExactly("commande inconnue : commandeinconnue");
        } finally {
            LanguageSetting.set(Locale.ENGLISH);
        }
    }

    @Test
    void syntaxErrorGivesOne() {
        assertThat(run(Optional.empty(), "ls |")).isEqualTo(1);
        assertThat(errors).singleElement().asString().contains("command expected");
    }

    @Test
    void recoveredFailureContinues() {
        assertThat(run(Optional.empty(), "commandeinconnue || \"secours\"", "\"suite\"")).isZero();
        assertThat(output()).isEqualTo("secours\nsuite\n");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS) // runs sh
    void failedNativeGivesItsExitCode() {
        assertThat(run(Optional.empty(), "sh -c \"exit 3\"")).isEqualTo(3);
        assertThat(run(Optional.empty(), "sh -c \"exit 3\"", "\"apres\"")).isZero();
    }

    @Test
    void standardInputFeedsWhere() {
        Iterator<String> lines = List.of("a.txt", "b.log", "c.txt").iterator();
        assertThat(run(Optional.of(lines), "where { $_.endsWith(\".txt\") }")).isZero();
        assertThat(output()).isEqualTo("a.txt\nc.txt\n");
    }

    @Test
    void moduleWarningsGoToTheErrorOutput() throws Exception {
        var modules = java.nio.file.Files.createDirectories(tmp.resolve("modules"));
        java.nio.file.Files.writeString(modules.resolve("broken.jar"), "not a jar");
        var session = new Session(tmp, tmp, System.getenv());
        var script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                Optional.empty());
        script.loadModules(modules);
        assertThat(errors).singleElement().asString().contains("broken.jar");
    }

    @Test
    void aNonBlockingErrorEndsWithOneButTheScriptGoesOn() {
        assertThat(run(Optional.empty(), "ls nope", "\"after\"")).isZero();
        assertThat(run(Optional.empty(), "\"before\"", "ls nope")).isEqualTo(1);
        assertThat(errors).hasSize(2);
    }

    // --- A command may span several lines, as it does in the interactive shell and in profile.pj (review C-20) ---

    @Test
    void aPipelineContinuedOnTheNextLineIsOneCommand() {
        assertThat(run(Optional.empty(), "\"b\" |", "map { $_ + \"!\" }")).isZero();
        assertThat(output()).isEqualTo("b!\n");
        assertThat(errors).isEmpty();
    }

    @Test
    void aBlockSpanningSeveralLinesIsOneCommand() {
        assertThat(run(Optional.empty(), "\"a\" | map {", "    $_ + \"?\"", "}", "\"next\"")).isZero();
        assertThat(output()).isEqualTo("a?\nnext\n");
    }

    @Test
    void commentsAndBlankLinesBetweenCommandsStillAreSkipped() {
        assertThat(run(Optional.empty(), "# one", "\"a\"", "", "  # two", "\"b\"")).isZero();
        assertThat(output()).isEqualTo("a\nb\n");
    }

    @Test
    void aCommandLeftIncompleteAtTheEndIsReportedAsAnError() {
        assertThat(run(Optional.empty(), "\"a\" |")).isEqualTo(1);
        assertThat(errors).hasSize(1);
    }

    @Test
    void theErrorOfAMultiLineCommandStopsTheScriptLikeAnyOther() {
        assertThat(run(Optional.empty(), "nope |", "count", "\"never\"")).isEqualTo(1);
        assertThat(output()).isEmpty();
    }

    /** FR-82: the exit handlers run at the end of the script, and see its exit code. */
    @Test
    void theExitHandlersRunAtTheEndOfTheScript() {
        assertThat(runFile("deploy.pj", "on-event exit { e -> \"bye \" + e.exitCode + \" \" + e.line }", "\"done\"")).isZero();

        assertThat(output()).isEqualTo("done\nbye 0 \"done\"\n");
    }

    /** FR-82: a blocking error stops the script: the handlers run and receive it, the original exception. */
    @Test
    void theExitHandlersReceiveTheBlockingErrorThatStoppedTheScript() {
        int code = runFile("deploy.pj", "on-event exit { e -> e.error.getClass().simpleName + \" \" + e.exitCode }",
                "Files.readString(Path.of(\"absent\"))", "\"never\"");

        assertThat(code).isEqualTo(1);
        assertThat(output()).isEqualTo("NoSuchFileException 1\n");
    }

    /** FR-82: a line that does not parse stops the script too; its error is the PowerJ one. */
    @Test
    void theExitHandlersReceiveASyntaxError() {
        int code = runFile("deploy.pj", "on-event exit { e -> e.error.message }", "1 +");

        assertThat(code).isEqualTo(1);
        assertThat(output()).isNotEmpty();
        assertThat(errors).hasSize(1);
    }

    /** FR-82: {@code exit n} in a handler sets the code of the script, as in bash. */
    @Test
    void exitInAHandlerSetsTheCodeOfTheScript() {
        assertThat(runFile("deploy.pj", "on-event exit { (exit 9) }", "exit 2")).isEqualTo(9);
    }

    /** FR-82: the origin of a handler is the file and the line, or -c. */
    @Test
    void theOriginOfAHandlerIsTheFileAndTheLine() {
        runFile("deploy.pj", "# setup", "on-event exit { null }", "(on-event).origin"); // one handler: the record itself
        assertThat(output()).isEqualTo("deploy.pj:2\n");

        out.getBuffer().setLength(0);
        run(Optional.empty(), "on-event exit { null }; (on-event).origin");
        assertThat(output()).isEqualTo("-c\n");
    }

    /** FR-82: the JVM runs its hooks after a normal end too: the handlers, which already ran, do not run again. */
    @Test
    void theShutdownHookDoesNotRunTheHandlersAgain() throws Exception {
        runFile("deploy.pj", "on-event exit { e -> \"bye \" + e.signal + \" \" + e.exitCode }", "exit 0");
        out.getBuffer().setLength(0);

        script.exitHandlers().atShutdown("TERM");
        ExitHandlersTest.settle();

        assertThat(output()).isEmpty(); // they ran at the end of the script
    }
}
