package io.powerj.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.runtime.Supervisor;

/**
 * The {@code exit} handlers when a signal ends the process (FR-82): the shutdown hook runs them once, with the code of the
 * signal, within {@code POWERJ_EXIT_TIMEOUT_MS}. The hook is called directly: no signal is sent to the test JVM.
 */
@Timeout(30)
class ExitHandlersTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new CopyOnWriteArrayList<>();
    private Interpreter interpreter;
    private ExitHandlers handlers;

    @BeforeEach
    void setUp() {
        var session = new Session(tmp, tmp, Map.of());
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.discover());
        handlers = new ExitHandlers(interpreter, new Supervisor(), errors::add);
    }

    private void declare(String line) throws Exception {
        interpreter.execute(line);
    }

    /** A second run would start on a thread of its own, which nothing waits for: it is given the time to show. */
    static void settle() throws InterruptedException {
        Thread.sleep(500);
    }

    private String output() {
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    @Test
    void aSignalGivesItsNameAndTheCodeOfTheProcess() throws Exception {
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name h1");

        handlers.atShutdown("TERM");

        assertThat(output()).isEqualTo("TERM 143\n");
    }

    @Test
    void theCodeOfSigHup() throws Exception {
        declare("on-event exit { e -> e.exitCode } --name h2");

        handlers.atShutdown("HUP");

        assertThat(output()).isEqualTo("129\n");
    }

    /** Ctrl+C stopped a script without an {@code int} handler: the script ends by itself, with the signal in the event. */
    @Test
    void theShellEndsByItselfAfterASignal() throws Exception {
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name h3");

        assertThat(handlers.run(130, null, "INT")).isEqualTo(130);

        assertThat(output()).isEqualTo("INT 130\n");
    }

    @Test
    void anEndWhoseCauseIsNotKnownGivesOne() throws Exception {
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name h4");

        handlers.atShutdown(null);

        assertThat(output()).isEqualTo("null 1\n");
    }

    @Test
    void theHandlersRunOnceWhicheverWayComesFirst() throws Exception {
        declare("on-event exit { \"once\" } --name h5");

        handlers.atShutdown("TERM");
        int code = handlers.run(0, null, null);
        handlers.atShutdown("TERM");
        settle();

        assertThat(output()).isEqualTo("once\n");
        assertThat(code).isZero();
    }

    @Test
    void aHandlerThatDoesNotEndInTimeIsLeftBehind() throws Exception {
        interpreter.session().environment().put(ExitHandlers.TIMEOUT_VARIABLE, "200");
        declare("on-event exit { Thread.sleep(20000) } --name h6");
        long start = System.nanoTime();

        handlers.atShutdown("TERM");

        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(10_000);
        assertThat(errors).containsExactly("the exit handlers did not end within 200 ms, the limit set by "
                + "POWERJ_EXIT_TIMEOUT_MS: the shell ends without waiting for them");
    }

    @Test
    void theTimeLimitIsReadFromTheEnvironmentOfTheSessionWithADefault() throws Exception {
        declare("on-event exit { Thread.sleep(20000) } --name h7");
        interpreter.session().environment().put(ExitHandlers.TIMEOUT_VARIABLE, "not a number");

        handlers.atShutdown("TERM");

        assertThat(errors).singleElement().asString().contains(ExitHandlers.DEFAULT_TIMEOUT_MILLIS + " ms");
    }
}
