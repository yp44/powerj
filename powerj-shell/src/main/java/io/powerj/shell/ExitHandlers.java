package io.powerj.shell;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.powerj.core.runtime.ExitEvent;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Supervisor;

/**
 * The {@code exit} handlers of {@code on-event} (specification FR-82): they run <strong>once</strong> when the shell ends,
 * whatever the way, even if two of them meet (a {@code SIGTERM} while the last line of a script ends).
 * <ul>
 *   <li>The shell ends by itself ({@code exit}, Ctrl+D, the end of a script, a blocking error that stops it): the
 *       {@code job-end} handlers of the jobs that have already ended run first, then these, in the thread that ends it,
 *       under the supervisor, without a time limit; Ctrl+C stops the one that runs. A handler that calls {@code exit n}
 *       sets the exit code, as in bash.</li>
 *   <li>A signal ends the process ({@code SIGTERM}, {@code SIGHUP}, the console window closed): they run from the shutdown
 *       hook, within {@code POWERJ_EXIT_TIMEOUT_MS}, once the line that runs has stopped. The code of the process is
 *       already decided (128 + the number of the signal): {@code exit n} cannot change it.</li>
 * </ul>
 * Once they start, the shell ends ({@link Interpreter#end()}): no other handler runs, and the loops run no other line.
 */
final class ExitHandlers {

    /** Variable of the session environment: how long the handlers run from a signal may take, in milliseconds. */
    static final String TIMEOUT_VARIABLE = "POWERJ_EXIT_TIMEOUT_MS";
    static final int DEFAULT_TIMEOUT_MILLIS = 3_000;
    /** systemd and Docker send {@code SIGKILL} 10 s after {@code SIGTERM} by default; a longer wait is cut to this. */
    static final int MAX_TIMEOUT_MILLIS = 30_000;

    /** The numbers of the signals that {@link ProcessEnd#watch} records, for the code 128 + n. */
    private static final Map<String, Integer> SIGNALS = Map.of("HUP", 1, "TERM", 15);

    private final Interpreter interpreter;
    private final Supervisor supervisor;
    private final Consumer<String> errors;
    private final AtomicBoolean started = new AtomicBoolean();
    private final CountDownLatch finished = new CountDownLatch(1);
    private volatile ProcessEnd process = ProcessEnd.NONE;

    /**
     * @param supervisor the shell's, which Ctrl+C reaches
     * @param errors     where a handler that did not end in time is reported
     */
    ExitHandlers(Interpreter interpreter, Supervisor supervisor, Consumer<String> errors) {
        this.interpreter = interpreter;
        this.supervisor = supervisor;
        this.errors = errors;
    }

    /**
     * A signal that ends {@code process} runs the handlers from its shutdown hook ({@link #atShutdown}). The tasks of the
     * hook run the last added first: a task added before this one (the terminal restored, the outputs flushed) runs after
     * the handlers.
     */
    void endWith(ProcessEnd process) {
        this.process = process;
        process.atShutdown(() -> atShutdown(process.signal().orElse(null)));
    }

    /**
     * The shell ends by itself with {@code code}: the {@code job-end} handlers of the jobs that have already ended run
     * first ({@link Interpreter#awaitJobEnds()}), then the {@code exit} handlers. Neither has a time limit: Ctrl+C stops
     * the one that runs, and a handler that never ends keeps a script without a terminal from ending (FR-82).
     * <p>
     * If a signal came first, the hook runs the handlers, with its code, and this waits for them: the process ends with the
     * hook. One case remains, as with any shell: a signal that comes after the end of the input was read (Ctrl+D, the
     * terminal closed), but before this looks at it. Then the handlers run here, with {@code code}, and the hook waits for
     * them within its time limit.
     *
     * @param error  the blocking error that stopped a script, or {@code null}
     * @param signal {@code INT} when Ctrl+C stopped a script that has no {@code int} handler, otherwise {@code null}
     * @return the exit code of the shell: {@code code}, unless a handler called {@code exit n}
     */
    int run(int code, Throwable error, String signal) {
        if (process.signal().isEmpty()) {
            // before the handlers start: a signal that comes meanwhile runs them from the hook, and stops the job-end
            // handler that runs as it stops a line (atShutdown)
            interpreter.awaitJobEnds();
        }
        // before the turn: the hook holds it while the handlers run, so waiting for it would wait for them
        if (process.signal().isEmpty() && started.compareAndSet(false, true)) {
            interpreter.end();
            try (var _ = interpreter.turn()) { // a job-end handler that runs ends first, under Ctrl+C (FR-82)
                interpreter.fire(ExitEvent.of(interpreter.lastLine(), code, error, signal), supervisor);
            } finally {
                finished.countDown();
            }
        } else {
            awaitFinished(); // a signal came first: the hook runs them, and the process ends with it
        }
        return interpreter.session().exitRequest().orElse(code);
    }

    /**
     * The JVM ends: runs the handlers if nobody did, otherwise waits for those that run, within the time limit. After a
     * normal end they have already run, and this returns at once.
     * <p>
     * The line that runs stops first, as Ctrl+C would stop it, its native command killed (FR-57): the handlers never run
     * beside it. It has a third of the time limit; then it is abandoned, as with a second Ctrl+C, and the line gives the
     * turn back within another third. A line that holds it still (a {@code job-end} handler that ignores the interruption)
     * leaves the handlers the time that remains, beside it.
     *
     * @param signal the signal that ends the process, or {@code null} if it is not known (exit code 1)
     */
    void atShutdown(String signal) {
        int limit = timeoutMillis();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limit);
        if (!started.compareAndSet(false, true)) {
            await(deadline, limit);
            return;
        }
        interpreter.end(); // no other handler, no other line
        int code = signal == null ? 1 : 128 + SIGNALS.getOrDefault(signal, 0);
        Optional<Interpreter.Turn> turn = stopTheLine(Duration.ofMillis(limit / 3));
        try {
            // A thread of its own, which the JVM does not wait for: past the time limit, the process ends without it.
            Thread.ofPlatform().name("powerj-exit-handlers").daemon().start(() -> {
                try {
                    // a supervisor of its own: the shell's may still hold the line abandoned
                    interpreter.fire(ExitEvent.of(interpreter.lastLine(), code, null, signal), new Supervisor());
                } finally {
                    finished.countDown();
                }
            });
            await(deadline, limit);
        } finally {
            turn.ifPresent(Interpreter.Turn::close); // held for the handlers, which run on the thread above
        }
    }

    /**
     * Stops the line that runs, with {@code third} to give the turn back after each {@code cancel()}.
     *
     * @return the turn, empty if the line still holds it
     */
    private Optional<Interpreter.Turn> stopTheLine(Duration third) {
        try {
            supervisor.cancel(); // as Ctrl+C: the line is interrupted, its native command killed (FR-57)
            Optional<Interpreter.Turn> turn = interpreter.turn(third);
            if (turn.isEmpty()) {
                supervisor.cancel(); // as a second Ctrl+C: the line is abandoned, and the loop gives the turn back
                turn = interpreter.turn(third);
            }
            return turn;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Waits for the handlers until {@code deadline}; past it, says that the process ends without them. */
    private void await(long deadline, int limit) {
        try {
            if (!finished.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                errors.accept(Messages.get("exit.handlers.timeout", limit, TIMEOUT_VARIABLE));
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    private void awaitFinished() {
        try {
            finished.await();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** {@code POWERJ_EXIT_TIMEOUT_MS}: a positive whole number, at most {@link #MAX_TIMEOUT_MILLIS}; otherwise the default. */
    private int timeoutMillis() {
        String text = interpreter.session().environment().get(TIMEOUT_VARIABLE);
        if (text == null) {
            return DEFAULT_TIMEOUT_MILLIS;
        }
        try {
            int value = Integer.parseInt(text.strip());
            return value > 0 ? Math.min(value, MAX_TIMEOUT_MILLIS) : DEFAULT_TIMEOUT_MILLIS;
        } catch (NumberFormatException _) {
            return DEFAULT_TIMEOUT_MILLIS;
        }
    }
}
