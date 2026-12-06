package io.powerj.shell;

import java.util.Map;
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
 *   <li>The shell ends by itself ({@code exit}, Ctrl+D, the end of a script, a blocking error that stops it): they run in
 *       the thread that ends it, under the supervisor, without a time limit; Ctrl+C stops the one that runs. A handler that
 *       calls {@code exit n} sets the exit code, as in bash.</li>
 *   <li>A signal ends the process ({@code SIGTERM}, {@code SIGHUP}, the console window closed): they run from the shutdown
 *       hook, within {@code POWERJ_EXIT_TIMEOUT_MS}. The code of the process is already decided (128 + the number of the
 *       signal): {@code exit n} cannot change it.</li>
 * </ul>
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
     * The shell ends by itself with {@code code}.
     *
     * @param error  the blocking error that stopped a script, or {@code null}
     * @param signal {@code INT} when Ctrl+C stopped a script that has no {@code int} handler, otherwise {@code null}
     * @return the exit code of the shell: {@code code}, unless a handler called {@code exit n}
     */
    int run(int code, Throwable error, String signal) {
        if (started.compareAndSet(false, true)) {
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
     *
     * @param signal the signal that ends the process, or {@code null} if it is not known (exit code 1)
     */
    void atShutdown(String signal) {
        int limit = timeoutMillis();
        if (started.compareAndSet(false, true)) {
            int code = signal == null ? 1 : 128 + SIGNALS.getOrDefault(signal, 0);
            // A thread of its own, which the JVM does not wait for: past the time limit, the process ends without it.
            Thread.ofPlatform().name("powerj-exit-handlers").daemon().start(() -> {
                try {
                    // a supervisor of its own: the shell's may still run the line that the signal interrupted
                    interpreter.fire(ExitEvent.of(interpreter.lastLine(), code, null, signal), new Supervisor());
                } finally {
                    finished.countDown();
                }
            });
        }
        try {
            if (!finished.await(limit, TimeUnit.MILLISECONDS)) {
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
