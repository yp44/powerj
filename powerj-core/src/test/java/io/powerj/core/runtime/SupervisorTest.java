package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.powerj.core.error.PjException;
import io.powerj.core.support.LogCapture;

class SupervisorTest {

    private final Supervisor supervisor = new Supervisor();

    @Test
    void successCarriesTheValues() {
        assertThat(supervisor.run("ok", () -> List.of("a", 1)))
                .isEqualTo(new Outcome.Success(List.of("a", 1)));
    }

    @Test
    void expectedErrorKeepsItsMessage() {
        var outcome = supervisor.run("x", () -> {
            throw new PjException("commande inconnue : x");
        });

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Failure.class,
                f -> assertThat(f.error().message()).isEqualTo("commande inconnue : x"));
    }

    @Test
    void stackOverflowDoesNotEscape() {
        var outcome = supervisor.run("rec", () -> List.of(recurse(0)));

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Failure.class,
                f -> assertThat(f.error().message()).isEqualTo("recursion too deep"));
    }

    @Test
    void outOfMemoryDoesNotEscapeAndShellCanContinue() {
        var outcome = supervisor.run("oom", () -> {
            throw new OutOfMemoryError("Java heap space");
        });

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Failure.class,
                f -> assertThat(f.error().message()).startsWith("out of memory"));
        assertThat(supervisor.run("next", List::of)).isEqualTo(new Outcome.Success(List.of()));
    }

    @Test
    void unexpectedExceptionBecomesAnInternalError() {
        var outcome = supervisor.run("bug", () -> {
            throw new IllegalStateException("boom");
        });

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Failure.class, f -> {
            assertThat(f.error().message()).contains("internal error", "boom");
            assertThat(f.error().cause()).containsInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void cancelInterruptsTheRunningCommand() throws Exception {
        var started = new CountDownLatch(1);
        var result = new AtomicReference<Outcome>();
        var worker = Thread.ofVirtual().start(() -> result.set(supervisor.run("sleep", () -> {
            started.countDown();
            Thread.sleep(TimeUnit.MINUTES.toMillis(1));
            return List.of();
        })));

        started.await();
        supervisor.cancel();
        worker.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(result.get()).isEqualTo(new Outcome.Cancelled());
    }

    @Test
    void secondCancelAbandonsACommandThatIgnoresInterruption() throws Exception {
        var started = new CountDownLatch(1);
        var stop = new java.util.concurrent.atomic.AtomicBoolean();
        var result = new AtomicReference<Outcome>();
        var caller = Thread.ofVirtual().start(() -> result.set(supervisor.run("boucle", () -> {
            started.countDown();
            while (!stop.get()) {
                Thread.onSpinWait(); // ignores the interruption, like a JDK computation
            }
            return List.of();
        })));

        started.await();
        supervisor.cancel();
        caller.join(300);
        assertThat(caller.isAlive()).isTrue();
        supervisor.cancel();
        caller.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(result.get()).isEqualTo(new Outcome.Abandoned("boucle"));
        stop.set(true);
    }

    // --- what the log says about the line (#91) ---

    /** A line that starts with a space is kept out of the history on purpose: it must not reach the log either. */
    @Test
    void anInternalErrorIsLoggedWithTheNameOfTheCommandNotItsLine() {
        try (var log = new LogCapture(Supervisor.class)) {
            supervisor.run(" curl -u user:s3cret https://example.org", () -> {
                throw new IllegalStateException("boom");
            });

            assertThat(log.records()).hasSize(1);
            assertThat(log.records().getFirst().getLevel()).isEqualTo(java.util.logging.Level.SEVERE);
            assertThat(log.text()).contains("Internal error while running: curl [truncated...]", "boom")
                    .doesNotContain("s3cret", "user:", "example.org");
        }
    }

    @Test
    void anAbandonedCommandIsLoggedWithTheNameOfTheCommandNotItsLine() throws Exception {
        try (var log = new LogCapture(Supervisor.class)) {
            var started = new CountDownLatch(1);
            var stop = new java.util.concurrent.atomic.AtomicBoolean();
            var result = new AtomicReference<Outcome>();
            var caller = Thread.ofVirtual().start(() -> result.set(supervisor.run(" curl -u user:s3cret", () -> {
                started.countDown();
                while (!stop.get()) {
                    Thread.onSpinWait();
                }
                return List.of();
            })));
            started.await();
            supervisor.cancel();
            caller.join(300);
            supervisor.cancel();
            caller.join(TimeUnit.SECONDS.toMillis(10));
            stop.set(true);

            // the terminal is told which line was abandoned (the user typed it); the log is not
            assertThat(result.get()).isEqualTo(new Outcome.Abandoned(" curl -u user:s3cret"));
            assertThat(log.text()).contains("Command abandoned: curl [truncated...]").doesNotContain("s3cret", "user:");
        }
    }

    @Test
    void anAbandonedCommandIsCountedWhileItRunsAndNotAfter() throws Exception {
        var started = new CountDownLatch(1);
        var stop = new java.util.concurrent.atomic.AtomicBoolean();
        var caller = Thread.ofVirtual().start(() -> supervisor.run("boucle", () -> {
            started.countDown();
            while (!stop.get()) {
                Thread.onSpinWait();
            }
            return List.of();
        }));
        started.await();
        assertThat(supervisor.abandonedRunning()).isZero();
        supervisor.cancel();
        assertThat(supervisor.abandonedRunning()).as("interrupted, not abandoned").isZero();
        supervisor.cancel();
        caller.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(supervisor.abandonedRunning()).isEqualTo(1);

        stop.set(true);
        io.powerj.core.support.Waits.until("the abandoned command to end", () -> supervisor.abandonedRunning() == 0);
    }

    @Test
    void cancelWithoutRunningCommandIsHarmless() {
        supervisor.cancel();

        assertThat(supervisor.run("ok", List::of)).isEqualTo(new Outcome.Success(List.of()));
    }

    /** FR-82: a Ctrl+C is remembered until it is asked for, once, even if no command was running when it came. */
    @Test
    void interruptedTellsOnceThatACtrlCCame() {
        assertThat(supervisor.interrupted()).isFalse();

        supervisor.cancel();

        assertThat(supervisor.interrupted()).isTrue();
        assertThat(supervisor.interrupted()).isFalse();
    }

    /** FR-82: a handler that runs in the line ({@code cd}) runs in the calling thread, with the outcomes of {@code run}. */
    @Test
    void inlineRunsInTheCallingThread() {
        Thread caller = Thread.currentThread();

        assertThat(Supervisor.inline("ok", () -> List.of(Thread.currentThread() == caller)))
                .isEqualTo(new Outcome.Success(List.of(true)));
        assertThat(Supervisor.inline("ko", () -> {
            throw new PjException("broken");
        })).isInstanceOfSatisfying(Outcome.Failure.class, f -> assertThat(f.error().message()).isEqualTo("broken"));
        assertThat(Supervisor.inline("deep", () -> List.of(recurse(0)))).isInstanceOf(Outcome.Failure.class);
    }

    /** FR-82: Ctrl+C stops a handler run inline, and the thread stays interrupted, so that its line stops too. */
    @Test
    void aHandlerCancelledInlineLeavesTheThreadInterrupted() {
        try {
            Outcome outcome = Supervisor.inline("sleep", () -> {
                throw new InterruptedException(); // as Thread.sleep throws it: the flag cleared
            });

            assertThat(outcome).isEqualTo(new Outcome.Cancelled());
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    /** Deliberate: the test needs a {@link StackOverflowError} (FR-56). */
    @SuppressWarnings("InfiniteRecursion")
    private static int recurse(int depth) {
        return recurse(depth + 1) + 1;
    }
}
