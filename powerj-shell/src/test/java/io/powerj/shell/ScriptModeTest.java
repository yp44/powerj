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
import org.junit.jupiter.api.Timeout;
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
        assertThat(runFile("deploy.pj", "on-event exit { e -> \"bye \" + e.exitCode + \" \" + e.line } --name h1", "\"done\"")).isZero();

        assertThat(output()).isEqualTo("done\nbye 0 \"done\"\n");
    }

    /** FR-82: a blocking error stops the script: the handlers run and receive it, the original exception. */
    @Test
    void theExitHandlersReceiveTheBlockingErrorThatStoppedTheScript() {
        int code = runFile("deploy.pj", "on-event exit { e -> e.error.getClass().simpleName + \" \" + e.exitCode } --name h2",
                "Files.readString(Path.of(\"absent\"))", "\"never\"");

        assertThat(code).isEqualTo(1);
        assertThat(output()).isEqualTo("NoSuchFileException 1\n");
    }

    /** FR-82: a line that does not parse stops the script too; its error is the PowerJ one. */
    @Test
    void theExitHandlersReceiveASyntaxError() {
        int code = runFile("deploy.pj", "on-event exit { e -> e.error.message } --name h3", "1 +");

        assertThat(code).isEqualTo(1);
        assertThat(output()).isNotEmpty();
        assertThat(errors).hasSize(1);
    }

    /** FR-82: {@code exit n} in a handler sets the code of the script, as in bash. */
    @Test
    void exitInAHandlerSetsTheCodeOfTheScript() {
        assertThat(runFile("deploy.pj", "on-event exit { (exit 9) } --name h4", "exit 2")).isEqualTo(9);
    }

    /** FR-82: the origin of a handler is the file and the line, or -c. */
    @Test
    void theOriginOfAHandlerIsTheFileAndTheLine() {
        runFile("deploy.pj", "# setup", "on-event exit { null } --name h5", "(on-event).origin"); // one handler: the record itself
        assertThat(output()).isEqualTo("deploy.pj:2\n");

        out.getBuffer().setLength(0);
        run(Optional.empty(), "on-event exit { null } --name h6; (on-event).origin");
        assertThat(output()).isEqualTo("-c\n");
    }

    /** Review of #268: a job-end handler waits for the line that runs, then runs before the next one (FR-82). */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aJobEndHandlerRunsBetweenTwoLinesNeverDuringOne() {
        int code = runFile("deploy.pj", "on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name told",
                "sleep 0.1 &", "\"line starts\"; Thread.sleep(1500); \"line ends\"", "\"next line\"");

        assertThat(code).isZero();
        assertThat(output()).startsWith("[1] ").endsWith("\nline starts\nline ends\njob 1 ended\nnext line\n");
    }

    /**
     * Second review of #268: a job that ends during the last line runs its job-end handler when the script ends, before the
     * exit handlers (FR-82). Its handler waited for the turn, and the end of the script skipped it.
     */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aJobThatEndsDuringTheLastLineRunsItsHandlerBeforeTheExitHandlers() {
        int code = runFile("deploy.pj", "on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name told",
                "on-event exit { \"exit handlers\" } --name bye", "sleep 0.1 &", "Thread.sleep(1500)");

        assertThat(code).isZero();
        assertThat(output()).startsWith("[1] ").endsWith("\njob 1 ended\nexit handlers\n");
    }

    /** Amendment 1 of #265: a script can always remove what it may have declared, and goes on. */
    @Test
    void aScriptRemovesAHandlerThatDoesNotExistAndGoesOn() {
        assertThat(runFile("deploy.pj", "on-event --remove tmp,other", "\"next\"")).isZero();

        assertThat(output()).isEqualTo("next\n");
        assertThat(errors).isEmpty();
    }

    /** A declaration that runs twice, as in a script run again or a loop, replaces the handler: one, and no error. */
    @Test
    void aDeclarationThatRunsTwiceGivesOneHandler() {
        assertThat(runFile("deploy.pj", "on-event exit { null } --name bye", "on-event exit { null } --name bye",
                "on-event | map { h -> h.name + \" \" + h.origin }")).isZero();

        assertThat(output()).isEqualTo("bye deploy.pj:2\n");
        assertThat(errors).isEmpty();
    }

    @Test
    void envSetAsksForTheWarningOfAReplacementFromTheNextDeclaration() {
        int code = runFile("deploy.pj", "on-event exit { null } --name tmp", "on-event exit { null } --name tmp",
                "env --set " + io.powerj.core.runtime.OnEvent.WARN_REPLACE_VARIABLE + " true",
                "on-event exit { null } --name tmp", "\"next\"");

        assertThat(code).isZero(); // a warning does not stop the script
        assertThat(errors).containsExactly("on-event: the handler tmp (deploy.pj:2) is replaced (deploy.pj:4)");
        assertThat(output()).isEqualTo("next\n");
    }

    @Test
    void whereFindsTheHandlersOfAnEvent() {
        runFile("deploy.pj", "on-event exit { null } --name a", "on-event int { null } --name b",
                "on-event --event int,exit --action { null } --name c",
                "on-event | where { $_.events.contains(\"exit\") } | map { h -> h.name + \": \" + h.events }");

        assertThat(output()).isEqualTo("a: exit\nc: int, exit\n");
        assertThat(errors).isEmpty();
    }

    /** FR-82: the JVM runs its hooks after a normal end too: the handlers, which already ran, do not run again. */
    @Test
    void theShutdownHookDoesNotRunTheHandlersAgain() throws Exception {
        runFile("deploy.pj", "on-event exit { e -> \"bye \" + e.signal + \" \" + e.exitCode } --name h7", "exit 0");
        out.getBuffer().setLength(0);

        script.exitHandlers().atShutdown("TERM");
        ExitHandlersTest.settle();

        assertThat(output()).isEmpty(); // they ran at the end of the script
    }

    /** FR-82: the error that stops a script runs the err handlers, then the exit handlers. */
    @Test
    void aBlockingErrorRunsTheErrHandlersThenTheExitHandlers() {
        int code = runFile("deploy.pj", "on-event exit { e -> \"exit \" + e.exitCode } --name h8",
                "on-event err { e -> \"err \" + e.error.getClass().simpleName } --name h9", "Files.readString(Path.of(\"absent\"))",
                "\"never\"");

        assertThat(code).isEqualTo(1);
        assertThat(output()).isEqualTo("err NoSuchFileException\nexit 1\n");
    }

    /** FR-82: exit in an err handler sets the code of the script, as {@code trap 'exit 5' ERR} in bash. */
    @Test
    void exitInAnErrHandlerSetsTheCode() {
        assertThat(runFile("deploy.pj", "on-event err { (exit 5) } --name h10", "1 +", "\"never\"")).isEqualTo(5);
        assertThat(output()).isEmpty();
    }

    /** FR-82: a native command that fails does not stop the script; the err handlers run and the script goes on. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aNativeCommandThatFailsRunsTheErrHandlersAndTheScriptGoesOn() {
        int code = runFile("deploy.pj", "on-event err { e -> \"err \" + e.exitCode } --name h11", "sh -c \"exit 3\"", "\"next\"");

        assertThat(code).isZero();
        assertThat(output()).isEqualTo("err 3\nnext\n");
    }

    /** FR-82: a non-blocking error (an object that a stage skips) is not the err event. */
    @Test
    void aNonBlockingErrorIsNotAFailure() {
        int code = runFile("deploy.pj", "on-event err { \"err\" } --name h12", "ls nope"); // a path that does not exist

        assertThat(code).isEqualTo(1); // $? is false
        assertThat(output()).doesNotContain("err");
        assertThat(errors).isNotEmpty();
    }

    /** A line that writes {@code name} in the temporary folder, then sleeps a minute; it displays nothing. */
    private String sleeper(String name) {
        return "$s = Files.writeString(Path.of(\"" + tmp.resolve(name).toString().replace('\\', '/')
                + "\"), \"\"); Thread.sleep(60000)";
    }

    /** Runs the script {@code deploy.pj}, pressing Ctrl+C as soon as each of {@code files} exists, one after the other. */
    private int runInterrupted(List<String> files, String... lines) {
        var session = new Session(tmp, tmp, System.getenv());
        script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                Optional.empty());
        Thread.ofVirtual().start(() -> {
            for (String file : files) {
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!java.nio.file.Files.exists(tmp.resolve(file)) && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                script.interrupt();
            }
        });
        return script.run(List.of(lines), "deploy.pj");
    }

    /**
     * Review of #268: a signal stops the line that runs, then only the exit handlers run, from the hook: no int or err
     * handler for the line, and no other line.
     */
    @Test
    @Timeout(30)
    void aSignalStopsTheLineThenOnlyTheExitHandlersRun() {
        var session = new Session(tmp, tmp, System.getenv());
        script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                Optional.empty());
        Thread.ofVirtual().start(() -> {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!java.nio.file.Files.exists(tmp.resolve("started")) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            script.exitHandlers().atShutdown("TERM"); // as the shutdown hook does after SIGTERM
        });

        script.run(List.of("on-event int { \"int\" } --name h30", "on-event err { \"err\" } --name h31",
                "on-event exit { e -> e.signal + \" \" + e.exitCode } --name h32", sleeper("started"), "\"never\""),
                "deploy.pj");

        assertThat(output()).isEqualTo("TERM 143\n");
        assertThat(errors).isEmpty();
    }

    /**
     * Review of #268: a Ctrl+C that comes between two lines cancels the next one before it starts; it does not run, as
     * here the first, the Ctrl+C having come while the modules loaded. Without an int handler, the script stops with 130.
     */
    @Test
    @Timeout(30)
    void aCtrlCBetweenTwoLinesCancelsTheNextOneBeforeItStarts() {
        var session = new Session(tmp, tmp, System.getenv());
        script = new ScriptMode(session, CmdletRegistry.discover(), new PrintWriter(out, true), errors::add, 120,
                Optional.empty());
        script.interrupt(); // Ctrl+C before the first line

        int code = script.run(List.of("\"first\"", "\"second\""), "deploy.pj");

        assertThat(code).isEqualTo(130);
        assertThat(output()).isEmpty();
        assertThat(errors).isEmpty();
    }

    /** Amendment 2 of #265: a script, as -c, runs no cd handler for the directory where it starts. */
    @Test
    void aScriptRunsNoCdHandlerWhenItStarts() {
        assertThat(runFile("deploy.pj", "on-event cd { \"ran\" } --name h33", "\"end\"")).isZero();

        assertThat(output()).isEqualTo("end\n");
    }

    /** FR-82: without an int handler, Ctrl+C stops the script with 130, and the exit handlers know it was SIGINT. */
    @Test
    @Timeout(30)
    void ctrlCWithoutAnIntHandlerStopsTheScriptWith130() {
        int code = runInterrupted(List.of("started"), "on-event exit { e -> e.signal + \" \" + e.exitCode } --name h13",
                sleeper("started"), "\"never\"");

        assertThat(code).isEqualTo(130);
        assertThat(output()).isEqualTo("INT 130\n");
    }

    /** FR-82, open question 1: as bash, the int handlers run, then the script goes on with the next line. */
    @Test
    @Timeout(30)
    void ctrlCWithAnIntHandlerRunsItThenTheNextLines() {
        int code = runInterrupted(List.of("started"), "on-event int { e -> \"int \" + e.line.endsWith(\"sleep(60000)\") } --name h14",
                sleeper("started"), "\"next\"");

        assertThat(code).isZero();
        assertThat(output()).isEqualTo("int true\nnext\n");
    }

    /** FR-82: the code of a script whose last line was cancelled is 130, as the code of a native command it ran. */
    @Test
    @Timeout(30)
    void aCancelledLastLineGives130() {
        assertThat(runInterrupted(List.of("started"), "on-event int { \"int\" } --name h15", sleeper("started"))).isEqualTo(130);
        assertThat(output()).isEqualTo("int\n");
    }

    /** FR-82: an int handler that calls exit ends the script with that code; the exit handlers run. */
    @Test
    @Timeout(30)
    void anIntHandlerThatCallsExitEndsTheScript() {
        int code = runInterrupted(List.of("started"), "on-event int { (exit 5) } --name h16",
                "on-event exit { e -> \"bye \" + e.exitCode + \" \" + e.signal } --name h17", sleeper("started"), "\"never\"");

        assertThat(code).isEqualTo(5);
        assertThat(output()).isEqualTo("bye 5 null\n");
    }

    /** FR-82: Ctrl+C during an int handler stops that handler; it does not count as cancelling the next line. */
    @Test
    @Timeout(30)
    void ctrlCDuringAnIntHandlerStopsTheHandlerOnly() {
        String handler = "on-event int { var w = Files.writeString(Path.of(\""
                + tmp.resolve("handler").toString().replace('\\', '/') + "\"), \"\"); Thread.sleep(60000) } --name slow";
        int code = runInterrupted(List.of("started", "handler"), handler, sleeper("started"), "\"next\"");

        assertThat(code).isZero();
        assertThat(errors).singleElement().asString().startsWith("on-event int slow (deploy.pj:1): ");
        assertThat(output()).isEqualTo("next\n");
    }

    /** FR-82: a cd of a script runs the cd handlers; a script runs no line-start or line-end handler (decision 5). */
    @Test
    void aScriptRunsTheCdHandlersButNoLineHandler() throws Exception {
        java.nio.file.Files.createDirectories(tmp.resolve("sub"));

        int code = runFile("deploy.pj", "on-event line-start { \"start\" } --name h18", "on-event line-end { \"end\" } --name h19",
                "on-event cd { e -> \"in \" + e.directory.fileName } --name h20", "cd sub", "\"done\"");

        assertThat(code).isZero();
        assertThat(output()).isEqualTo("in sub\ndone\n");
        assertThat(errors).isEmpty();
    }
}
