package io.powerj.shell;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import io.powerj.core.runtime.ProcessSignals;

/**
 * The end of this process (FR-59, FR-82): one JVM shutdown hook for every task of the shell, and the signals that end it
 * ({@link ProcessSignals}). Nothing here ends the JVM: a signal ends it as it would have, after it is recorded.
 */
final class SystemProcessEnd implements ProcessEnd {

    private static final Logger LOG = Logger.getLogger(SystemProcessEnd.class.getName());

    /** The tasks, the last added first. Guarded by {@code this}. */
    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private boolean hooked;
    private volatile String signal;

    @Override
    public synchronized void atShutdown(Runnable task) {
        tasks.push(task);
        if (!hooked) {
            Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("powerj-shutdown").unstarted(this::shutdown));
            hooked = true;
        }
    }

    private void shutdown() {
        List<Runnable> run;
        synchronized (this) {
            run = List.copyOf(tasks);
        }
        for (Runnable task : run) {
            try {
                task.run();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "A shutdown task failed", t); // the next ones still run: the terminal is restored
            }
        }
    }

    @Override
    public void watch(String... signals) {
        for (String name : signals) {
            ProcessSignals.watch(name, () -> signal = name);
        }
    }

    @Override
    public boolean handle(String name, Runnable handler) {
        return ProcessSignals.handle(name, handler);
    }

    @Override
    public Optional<String> signal() {
        return Optional.ofNullable(signal);
    }
}
