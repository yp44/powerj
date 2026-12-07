package io.powerj.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Outcome;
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
    private final Supervisor supervisor = new Supervisor();
    private Interpreter interpreter;
    private ExitHandlers handlers;

    @BeforeEach
    void setUp() {
        var session = new Session(tmp, tmp, Map.of());
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.discover());
        handlers = new ExitHandlers(interpreter, supervisor, errors::add);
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

    /** A process whose signal is known, whose hook the test runs: {@link #hook()}. */
    private static final class Signalled implements ProcessEnd {

        private final String signal;
        private Runnable task;

        Signalled(String signal) {
            this.signal = signal;
        }

        @Override
        public void atShutdown(Runnable added) {
            task = added;
        }

        @Override
        public void watch(String... signals) {
        }

        @Override
        public boolean handle(String name, Runnable handler) {
            return false;
        }

        @Override
        public Optional<String> signal() {
            return Optional.ofNullable(signal);
        }

        void hook() {
            task.run();
        }
    }

    /** Review of #268: the hook that endWith adds runs the handlers with the signal of the process. */
    @Test
    void theHookAddedByEndWithRunsTheHandlersWithTheSignal() throws Exception {
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name h8");
        var process = new Signalled("HUP");
        handlers.endWith(process);

        process.hook();

        assertThat(output()).isEqualTo("HUP 129\n");
    }

    /**
     * Review of #268: SIGHUP closes the terminal, so the shell may end by itself while the hook starts. Once the signal is
     * recorded, the shell waits for the hook, which runs the handlers with the code of the signal, once.
     */
    @Test
    void aShellThatEndsAfterASignalWaitsForTheHook() throws Exception {
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name h9");
        var process = new Signalled("HUP");
        handlers.endWith(process);
        var returned = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            handlers.run(0, null, null); // the end of input read: Ctrl+D, or the terminal closed
            returned.countDown();
        });

        assertThat(returned.await(300, TimeUnit.MILLISECONDS)).as("it waits for the hook").isFalse();
        process.hook();

        assertThat(returned.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(output()).isEqualTo("HUP 129\n");
    }

    /**
     * Review of #268: a signal stops the line that runs, its native command killed (FR-57), before the handlers run: they
     * never run beside it. The line sees that the shell ends, and runs no handler of its own.
     */
    @Test
    void aSignalStopsTheLineThatRunsBeforeTheHandlers() throws Exception {
        var order = new CopyOnWriteArrayList<String>();
        interpreter.session().setVariable("order", order);
        declare("on-event exit { $order.add(\"exit handlers\") } --name h10");
        var started = new CountDownLatch(1);
        var line = Thread.ofVirtual().start(() -> { // the loop of the shell, as Repl and ScriptMode run a line
            try (var _ = interpreter.turn()) {
                Outcome outcome = supervisor.run("Thread.sleep(60000)", () -> {
                    started.countDown();
                    Thread.sleep(60_000);
                    return List.of();
                });
                order.add((outcome instanceof Outcome.Cancelled ? "line cancelled" : "line " + outcome)
                        + (interpreter.ending() ? ", the shell ends" : ""));
            }
        });
        started.await();

        handlers.atShutdown("TERM");

        line.join();
        assertThat(order).containsExactly("line cancelled, the shell ends", "exit handlers");
        assertThat(errors).isEmpty();
    }

    /**
     * Review of #268: a line that holds the turn whatever comes (a job-end handler that ignores the interruption) leaves
     * the handlers the last third of the time limit, beside it: they still run.
     */
    @Test
    void aLineThatKeepsTheTurnLeavesTheHandlersTheLastThird() throws Exception {
        interpreter.session().environment().put(ExitHandlers.TIMEOUT_VARIABLE, "900");
        declare("on-event exit { \"bye\" } --name h11");
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            try (var _ = interpreter.turn()) {
                held.countDown();
                release.await();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        held.await();
        long start = System.nanoTime();

        handlers.atShutdown("TERM");

        long took = (System.nanoTime() - start) / 1_000_000;
        release.countDown();
        assertThat(output()).isEqualTo("bye\n");
        assertThat(took).as("two thirds waited for the turn").isBetween(550L, 5_000L);
        assertThat(errors).isEmpty();
    }

    /**
     * Second review of #268: the shell ends by itself while the job-end handler of a job that ended runs, and it waits for
     * it; a signal that comes then stops that handler, as it stops a line, and runs the exit handlers with its code. The end
     * by itself then waits for them.
     */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aSignalWhileTheJobEndHandlersOfTheEndRunStopsThemThenRunsTheExitHandlers() throws Exception {
        interpreter.jobEnds(supervisor, null); // as the shell does: Ctrl+C, and the hook, reach them
        var started = new CountDownLatch(1);
        interpreter.session().setVariable("started", started);
        declare("on-event job-end { e -> $started.countDown(); Thread.sleep(60000) } --name slow");
        declare("on-event exit { e -> e.signal + \" \" + e.exitCode } --name bye");
        declare("/bin/sleep 0.1 &"); // the session has no PATH
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();
        var returned = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            handlers.run(0, null, null); // the end of the input: the job-end handler that runs comes first
            returned.countDown();
        });
        assertThat(returned.await(300, TimeUnit.MILLISECONDS)).as("it waits for the job-end handler").isFalse();

        handlers.atShutdown("TERM");

        assertThat(returned.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(output()).endsWith("TERM 143\n");
        assertThat(errors).containsExactly("on-event job-end slow (prompt): interrupted");
    }

    /** Once the handlers start, the shell ends: the handlers of other events no longer run (review of #268). */
    @Test
    void onceTheHandlersStartNoOtherHandlerRuns() throws Exception {
        declare("on-event int { \"int\" } --name h12");
        declare("on-event exit { \"exit\" } --name h13");

        handlers.run(0, null, null);
        interpreter.fire(io.powerj.core.runtime.InterruptEvent.of("1"), supervisor);

        assertThat(interpreter.ending()).isTrue();
        assertThat(output()).isEqualTo("exit\n");
    }
}
