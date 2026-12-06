package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.java.Applicable;

/**
 * The event {@code cd} of {@code on-event} (specification FR-82, FR-04b): it comes when {@code cd} changes the current
 * directory, at once, before the next statement of the line, and never from code that runs outside of a line.
 */
class OnCdEventTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private final List<Object> seen = new ArrayList<>();
    private Session session;
    private Interpreter interpreter;
    private Path sub;

    @BeforeEach
    void setUp() throws Exception {
        sub = Files.createDirectories(tmp.resolve("sub")).toRealPath();
        tmp = tmp.toRealPath();
        session = new Session(tmp, tmp, Map.of());
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.of(List.of()));
        session.setVariable("seen", seen);
    }

    private void run(String line) throws Exception {
        out.getBuffer().setLength(0);
        interpreter.execute(line);
    }

    private String output() {
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    @Test
    void aCdThatChangesTheDirectoryRunsTheHandlerWithBothDirectories() throws Exception {
        run("on-event cd { e -> var a = $seen.add(e); \"now \" + e.directory.fileName + \", \" + $? } --name h1");

        run("cd sub");

        assertThat(seen).singleElement().isEqualTo(new CdEvent("cd", "cd sub", sub, tmp));
        assertThat(output()).isEqualTo("now sub, true\n");
        assertThat(session.currentDirectory()).isEqualTo(sub);
        assertThat(session.lastSucceeded()).isTrue();
        assertThat(errors).isEmpty();
    }

    /** Review of #268: the event is the session's, not the command's: a command of a module that changes it runs them. */
    @Test
    void aChangeOfTheDirectoryOfTheSessionRunsTheHandlersWhoeverMakesIt() throws Exception {
        run("on-event cd { e -> var a = $seen.add(e); \"now \" + e.directory.fileName } --name h0");
        run("1 + 1");
        out.getBuffer().setLength(0);

        session.changeDirectory(Path.of("sub")); // as a command of a module does, through the session

        assertThat(seen).singleElement().isEqualTo(new CdEvent("cd", "1 + 1", sub, tmp));
        assertThat(output()).isEqualTo("now sub\n");
    }

    /** Amendment 2 of #265: without startup(), as in a script or with -c, started() runs nothing. */
    @Test
    void startedRunsNothingWithoutStartup() throws Exception {
        run("on-event cd { e -> $seen.add(e) } --name h0");

        interpreter.started(new Supervisor());

        assertThat(seen).isEmpty();
    }

    /**
     * Amendment 2 of #265: the handlers that ran since startup() do not run again; the others run once, with previous and
     * line null; then the shell forgets which ran.
     */
    @Test
    void startedRunsOnceTheHandlersThatHaveNotRunSinceStartup() throws Exception {
        interpreter.startup();
        run("on-event cd { e -> $seen.add(\"before \" + e.previous) } --name before");
        run("cd sub");
        run("on-event cd { e -> $seen.add(\"after \" + e.previous + \" \" + e.line) } --name after");

        interpreter.started(new Supervisor());
        interpreter.started(new Supervisor());

        assertThat(seen).containsExactly("before " + tmp, "after null null");
    }

    @Test
    void cdBackAndHomeAreChangesToo() throws Exception {
        run("on-event cd { e -> $seen.add(e.directory) } --name h2");

        run("cd sub");
        run("cd -");
        run("cd sub");
        run("cd"); // home: tmp

        assertThat(seen).containsExactly(sub, tmp, sub, tmp);
    }

    @Test
    void aCdToTheCurrentDirectoryRunsNothing() throws Exception {
        run("on-event cd { e -> $seen.add(e) } --name h3");

        run("cd .");
        run("cd " + tmp);

        assertThat(seen).isEmpty();
    }

    @Test
    void aCdThatFailsRunsNothing() throws Exception {
        run("on-event cd { e -> $seen.add(e) } --name h4");

        run("cd absent");

        assertThat(seen).isEmpty();
        assertThat(errors).isNotEmpty();
    }

    @Test
    void theNextStatementOfTheLineSeesWhatTheHandlerDid() throws Exception {
        run("on-event cd { e -> var a = $seen.add(e.directory); null } --name h5");

        run("cd sub && $seen.size()");

        assertThat(output()).isEqualTo("1\n");
    }

    @Test
    void aCdOfAHandlerRunsNoHandler() throws Exception {
        run("on-event cd { e -> var a = $seen.add(e); (cd ..) } --name h6");

        run("cd sub");

        assertThat(seen).hasSize(1); // the handler's own cd .. ran no handler
        assertThat(session.currentDirectory()).isEqualTo(tmp);
    }

    @Test
    void aCdOfCodeOutsideOfALineRunsNoHandler() throws Exception { // the cd of $prompt (FR-79)
        run("on-event cd { e -> $seen.add(e) } --name h7");
        run("$move = { (cd sub) }");

        interpreter.callDetached((Applicable) session.variable("move"));

        assertThat(session.currentDirectory()).isEqualTo(sub);
        assertThat(seen).isEmpty();
    }

    @Test
    void aHandlerThatFailsIsReportedAndTheLineGoesOn() throws Exception {
        run("on-event cd --name boom { e -> 1 / 0 }");

        run("cd sub && \"after\"");

        assertThat(errors).singleElement().asString().startsWith("on-event cd boom (prompt): ");
        assertThat(output()).isEqualTo("after\n");
        assertThat(session.currentDirectory()).isEqualTo(sub);
    }

    @Test
    @Timeout(30)
    void ctrlCInAHandlerStopsTheLineThatRunsIt() throws Exception {
        var started = new CountDownLatch(1);
        session.setVariable("started", started);
        run("on-event cd { e -> $seen.add(\"first declared\") } --name h8");
        run("on-event cd { e -> var a = $started.countDown(); Thread.sleep(60000) } --name slow");
        var supervisor = new Supervisor();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                if (started.await(20, TimeUnit.SECONDS)) {
                    supervisor.cancel();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });

        Outcome outcome = supervisor.run("cd sub && \"after\"", () -> {
            run("cd sub && \"after\"");
            return List.of();
        });

        assertThat(outcome).isInstanceOf(Outcome.Cancelled.class);
        assertThat(errors).containsExactly("on-event cd slow (prompt): interrupted");
        assertThat(output()).doesNotContain("after");
        assertThat(seen).isEmpty(); // the handlers after the one stopped do not run
    }
}
