package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.nativeexec.BackgroundLauncher;
import io.powerj.fs.Host;

/**
 * The subshell {@code $( … )} (specification FR-83): a list of statements that runs on a copy of the session, in the
 * same process and the same thread, and whose value is what its statements emit.
 */
class SubshellTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private final List<Object> seen = new ArrayList<>();
    private final Supervisor supervisor = new Supervisor();
    private Session session;
    private Interpreter interpreter;
    private Path sub;

    @BeforeEach
    void setUp() throws Exception {
        tmp = tmp.toRealPath();
        sub = Files.createDirectories(tmp.resolve("sub")).toRealPath();
        session = new Session(tmp, tmp, System.getenv()); // the PATH, for sh
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false),
                java.util.Map.of(), CmdletRegistry.of(List.of()));
        session.setVariable("seen", seen);
    }

    private void run(String line) throws Exception {
        out.getBuffer().setLength(0);
        errors.clear();
        interpreter.execute(line);
    }

    /** Runs {@code line} as the shell does, then the shell's err handlers if it failed. */
    private Optional<ErrorEvent> line(String line) {
        out.getBuffer().setLength(0);
        errors.clear();
        Outcome outcome = supervisor.run(line, () -> {
            interpreter.execute(line);
            return List.of();
        });
        Optional<ErrorEvent> failed = interpreter.failure(line, outcome);
        failed.ifPresent(event -> interpreter.fire(event, supervisor));
        return failed;
    }

    private String output() {
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    private Object variable(String name) {
        return session.variable(name);
    }

    private static void needsSh() {
        assumeFalse(Host.windows(), "sh");
    }

    // --- isolation ---------------------------------------------------------------------------------------------

    @Test
    void aCdInsideStaysInside() throws Exception {
        run("$d = $(cd sub && $pwd)");

        assertThat(variable("d")).isEqualTo(sub);
        assertThat(session.currentDirectory()).isEqualTo(tmp);
        assertThat(session.previousDirectory()).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    void aChainOfStatementsPrintsItsValueAndLeavesTheDirectory() throws Exception {
        run("$(cd sub && $pwd)");

        assertThat(output()).isEqualTo(sub + "\n");
        assertThat(session.currentDirectory()).isEqualTo(tmp);
    }

    @Test
    void variablesAreCopiedAndTheirObjectsShared() throws Exception {
        run("$a = \"Hello.txt\"");
        run("$list = new ArrayList()");

        run("$b = $($c = $a; $a = \"goodbye.txt\"; $y = $list.add($a); $c; $a)");

        assertThat(variable("a")).isEqualTo("Hello.txt");
        assertThat(variable("b")).isEqualTo(List.of("Hello.txt", "goodbye.txt"));
        assertThat(session.variableNames()).doesNotContain("c", "y");
        assertThat(variable("list")).isEqualTo(List.of("goodbye.txt"));
    }

    @Test
    void anImportInsideStaysInside() throws Exception {
        run("$n = $(import java.util.zip.*; new CRC32().getValue())");

        assertThat(variable("n")).isEqualTo(0L);
        assertThat(session.java().imports()).doesNotContain("java.util.zip.*");
        run("new CRC32()");
        assertThat(errors).isNotEmpty();
    }

    @Test
    void theShellIsNotStoppedByAnExitInside() throws Exception {
        run("$v = $(\"a\"; exit 4; \"b\")");

        assertThat(variable("v")).isEqualTo("a");
        assertThat(session.lastSucceeded()).isFalse();
        assertThat(session.exitRequest()).isEmpty();

        run("$(exit 0) && \"next\"");

        assertThat(output()).isEqualTo("next\n");
        assertThat(session.exitRequest()).isEmpty();
    }

    @Test
    void modLoadIsRefused() throws Exception {
        run("$(mod-load x.jar) || \"refused\"");

        assertThat(errors).singleElement().asString().contains("mod-load cannot run in a subshell");
        assertThat(output()).isEqualTo("refused\n");
    }

    // --- value and success -------------------------------------------------------------------------------------

    @Test
    void theValueIsWhatTheStatementsEmitInOrder() throws Exception {
        run("$many = $(1; 2; 3)");
        run("$one = $(\"x\")");
        run("$none = $(cd sub)");
        run("$lines = $(\n  \"a\"\n  \"b\"\n)");
        run("$text = \"in $(cd sub; $pwd.fileName)!\"");
        run("$nested = $($(cd sub; $(\"deep\")))");
        run("$test = $(1 > 0)"); // one expression: > compares

        assertThat(variable("many")).isEqualTo(List.of(1, 2, 3));
        assertThat(variable("one")).isEqualTo("x");
        assertThat(variable("none")).isNull();
        assertThat(variable("lines")).isEqualTo(List.of("a", "b"));
        assertThat(variable("text")).isEqualTo("in sub!");
        assertThat(variable("nested")).isEqualTo("deep");
        assertThat(variable("test")).isEqualTo(true);
        assertThat(tmp.resolve("0")).doesNotExist();
    }

    @Test
    void anOutputRedirectedInsideIsNotPartOfTheValue() throws Exception {
        run("$v = $(\"kept\" > out.txt; \"value\")");

        assertThat(variable("v")).isEqualTo("value");
        assertThat(tmp.resolve("out.txt")).hasContent("kept");
    }

    @Test
    void theSuccessIsThatOfTheLastStatement() throws Exception {
        needsSh();

        run("$(sh -c \"exit 3\") || \"failed\"");
        assertThat(output()).isEqualTo("failed\n");
        assertThat(session.lastNative()).hasValueSatisfying(run -> assertThat(run.exitCode()).isEqualTo(3));

        run("$(sh -c \"exit 3\"; \"then\") && \"ok\"");
        assertThat(output()).isEqualTo("then\nok\n");

        run("$(\"x\"; exit 1) || \"exited\"");
        assertThat(output()).isEqualTo("x\nexited\n");
    }

    @Test
    void anErrorInsideFailsTheSubshellNotTheLine() throws Exception {
        run("$(1 / 0) || \"caught\"");

        assertThat(output()).isEqualTo("caught\n");
        assertThat(session.recentErrors()).isNotEmpty();
    }

    // --- blocks ------------------------------------------------------------------------------------------------

    @Test
    void aBlockOfTheShellRunsInTheSubshellWhenCalledThere() throws Exception {
        run("$f = { $pwd.fileName }");

        run("$in = $(cd sub; $f())");
        run("$out = $f()");

        assertThat(variable("in")).hasToString("sub");
        assertThat(variable("out")).isEqualTo(tmp.getFileName());
    }

    @Test
    void aBlockMadeInTheSubshellRunsInTheShellWhenCalledThere() throws Exception {
        run("$g = $(cd sub; { $pwd.fileName })");

        run("$where = $g()");

        assertThat(variable("where")).isEqualTo(tmp.getFileName());
    }

    @Test
    void aSubshellSeesTheLocalsOfTheBlockAroundIt() throws Exception {
        run("$h = { x -> $(cd sub; \"$x \" + $pwd.fileName) }");
        run("$r = $h(1)");

        assertThat(variable("r")).isEqualTo("1 sub");
        assertThat(session.currentDirectory()).isEqualTo(tmp);
    }

    // --- handlers of the shell ---------------------------------------------------------------------------------

    @Test
    void theHandlersOfTheShellDoNotRunInTheSubshell() throws Exception {
        needsSh();
        run("on-event cd { e -> var a = $seen.add(e); \"cd!\" } --name c");
        run("on-event exit { e -> var a = $seen.add(e); \"exit!\" } --name x");
        run("on-event err { e -> var a = $seen.add(e); \"err!\" } --name r");

        Optional<ErrorEvent> failed = line("$(cd sub; sh -c \"exit 2\" || \"ok\"; exit 0)");

        assertThat(seen).isEmpty();
        assertThat(failed).isEmpty();
        assertThat(output()).isEqualTo("ok\n");
        assertThat(session.eventHandlers().toRun(new ExitEvent("exit", "", 0, null, null))).hasSize(1);
    }

    @Test
    void theLineThatHoldsAFailedSubshellRunsTheErrHandlersOfTheShell() throws Exception {
        needsSh();
        run("on-event err { e -> \"err of the shell\" } --name r");

        Optional<ErrorEvent> failed = line("$(sh -c \"exit 2\")");

        assertThat(failed).isPresent();
        assertThat(output()).isEqualTo("err of the shell\n");
    }

    // --- handlers of the subshell ------------------------------------------------------------------------------

    @Test
    void anExitHandlerOfTheSubshellRunsAtItsEndAndIsNotPartOfTheValue() throws Exception {
        run("$v = $(on-event exit { e -> var a = $seen.add(e); \"bye\" } --name b; \"x\")");

        assertThat(variable("v")).isEqualTo("x");
        assertThat(output()).isEqualTo("bye\n");
        assertThat(seen).singleElement().isInstanceOfSatisfying(ExitEvent.class, e -> {
            assertThat(e.exitCode()).isZero();
            assertThat(e.signal()).isNull();
            assertThat(e.error()).isNull();
            assertThat(e.line()).contains("$(on-event");
        });
        run("on-event");
        assertThat(output()).doesNotContain("b");
    }

    @Test
    void anExitHandlerRunsWhateverTheWayTheSubshellEnds() throws Exception {
        needsSh();
        String handler = "on-event exit { e -> $seen.add(e.exitCode) } --name b; ";

        run("$(" + handler + "exit 3; \"never\")");
        run("$(" + handler + "1 / 0)");
        run("$(" + handler + "sh -c \"exit 5\")");
        run("$(" + handler + "1 / 0 || \"handled\")");

        assertThat(seen).containsExactly(3, 1, 5, 0);
    }

    @Test
    void anExitHandlerSeesTheBlockingError() throws Exception {
        run("$(on-event exit { e -> $seen.add(e.error) } --name b; 1 / 0)");

        assertThat(seen).singleElement().isInstanceOf(Throwable.class);
    }

    @Test
    void theExitHandlersRunTheLastDeclaredFirst() throws Exception {
        run("$(on-event exit { \"one\" } --name a; on-event exit { \"two\" } --name b)");

        assertThat(output()).isEqualTo("two\none\n");
    }

    @Test
    void aTemporaryFolderIsRemovedAtTheEndOfTheSubshell() throws Exception {
        run("$v = $($t = Files.createTempDirectory(\"pj\"); on-event exit { Files.delete($t) } --name c; $t)");

        assertThat((Path) variable("v")).doesNotExist();
    }

    @Test
    void anErrHandlerOfTheSubshellRunsForAnUntestedFailure() throws Exception {
        needsSh();
        run("on-event err { e -> \"err of the shell\" } --name r");

        Optional<ErrorEvent> failed = line("$(on-event err { e -> \"oops \" + e.exitCode } --name e; sh -c \"exit 2\")");

        assertThat(failed).isPresent();
        assertThat(output()).isEqualTo("oops 2\nerr of the shell\n");

        line("$(on-event err { e -> \"oops\" } --name e; sh -c \"exit 2\" || \"ok\")");
        assertThat(output()).isEqualTo("ok\n");
    }

    @Test
    void theErrHandlersRunBeforeTheExitHandlers() throws Exception {
        run("$(on-event exit { \"exit\" } --name x; on-event err { \"err\" } --name e; 1 / 0)");

        assertThat(output()).isEqualTo("err\nexit\n");
    }

    @Test
    void aCdHandlerOfTheSubshellRunsForItsCd() throws Exception {
        run("$v = $(on-event cd { e -> \"in \" + e.directory.fileName } --name c; cd sub; \"done\")");

        assertThat(output()).isEqualTo("in sub\n");
        assertThat(variable("v")).isEqualTo("done");
        run("cd sub");
        assertThat(output()).isEmpty(); // the handler was the subshell's
    }

    @Test
    void theSubshellListsOnlyItsOwnHandlers() throws Exception {
        run("on-event cd { \"shell\" } --name shellHandler");

        run("$v = $(on-event exit { \"x\" } --name mine; on-event)");

        assertThat(String.valueOf(variable("v"))).contains("mine").doesNotContain("shellHandler");
    }

    @Test
    void eventsThatNeverHappenInASubshellAreRefused() throws Exception {
        for (String event : List.of("line-start", "line-end", "job-end", "int")) {
            run("$(on-event " + event + " { \"x\" } --name h)");
            assertThat(errors).as(event).singleElement().asString().contains(event).contains("subshell");
        }
        assertThat(session.eventHandlers().toRun(new ExitEvent("exit", "", 0, null, null))).isEmpty();
    }

    @Test
    @Timeout(30)
    void ctrlCRunsTheExitHandlersOfTheSubshellWithTheSignal() throws Exception {
        needsSh();
        var worker = Thread.ofVirtual().start(() -> supervisor.run("sleep", () -> {
            interpreter.execute("$(on-event exit { e -> $seen.add(e) } --name b; sleep 30)");
            return List.of();
        }));
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (ProcessHandle.current().children().noneMatch(p -> p.info().command().orElse("").endsWith("sleep"))) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("sleep did not start");
            }
            Thread.sleep(20);
        }

        supervisor.cancel();
        worker.join(10_000);

        assertThat(worker.isAlive()).isFalse();
        assertThat(seen).singleElement().isInstanceOfSatisfying(ExitEvent.class, e -> {
            assertThat(e.signal()).isEqualTo("INT");
            assertThat(e.exitCode()).isEqualTo(130);
        });
    }

    // --- jobs ----------------------------------------------------------------------------------------------------

    @Test
    @Timeout(30)
    void aJobStartedInsideIsAJobOfTheShell() throws Exception {
        assumeFalse(Host.windows(), "Unix commands");
        assumeTrue(BackgroundLauncher.available(), "a system with the functions of posix_spawn in its libc");
        var done = new CountDownLatch(1);
        session.setVariable("done", done);
        run("on-event job-end { e -> $done.countDown() } --name h");

        run("$(cd sub; sh -c \"sleep 0.2\" &)");

        assertThat(session.jobs().list()).hasSize(1);
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
    }
}
