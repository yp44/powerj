package io.powerj.shell;

import java.util.Optional;

/**
 * The end of the process, as the shell sees it: what runs when the JVM ends (FR-59), and which signal ended it (FR-82).
 * The real one is {@link SystemProcessEnd}; the tests use {@link #NONE}, so that they never add a hook to the JVM that
 * runs them nor catch its signals.
 */
interface ProcessEnd {

    /** No hook and no signal: for the tests, and for a shell that is not the process. */
    ProcessEnd NONE = new ProcessEnd() {
        @Override
        public void atShutdown(Runnable task) {
        }

        @Override
        public void watch(String... signals) {
        }

        @Override
        public boolean handle(String signal, Runnable handler) {
            return false;
        }

        @Override
        public Optional<String> signal() {
            return Optional.empty();
        }
    };

    /**
     * Runs {@code task} when the JVM ends, even after a signal or a fatal error. The JVM starts its hooks together and in no
     * order; these tasks run in one hook, one after the other, <strong>the last added first</strong>: what was set up last
     * is undone first. The terminal, opened before the shell, is therefore restored after the {@code exit} handlers have
     * written to it.
     */
    void atShutdown(Runnable task);

    /**
     * Records which of these signals ends the process ({@code TERM}, {@code HUP}), then lets the JVM end it as it would
     * have: with the code 128 + the number of the signal, after the shutdown hooks. A signal that the platform does not
     * have, or that the process ignores ({@code nohup}), is left alone.
     */
    void watch(String... signals);

    /**
     * Runs {@code handler} when the signal comes, instead of ending the process: a script takes Ctrl+C ({@code INT}) this
     * way, to cancel its line. A signal that the process ignores stays ignored.
     *
     * @return {@code false} if the signal keeps its effect
     */
    boolean handle(String signal, Runnable handler);

    /** The signal that ends the process, once it came. */
    Optional<String> signal();
}
