package io.powerj.core.runtime;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Which line the interpreter is executing. A line abandoned by a second Ctrl+C (FR-03) is not stopped: its thread goes
 * on, and when it ends it would write what the interpreter keeps for the line that runs now: {@code $?}, {@code $last},
 * {@code $errors}, the blocking-error flag, who measures the line (audit v2, S-02). Each line runs inside a scope that
 * holds its number; the writes of a thread whose line has been overtaken are ignored ({@link #stale()}).
 */
final class Lines {

    /** The number of the line that the current thread (or the stage thread it started) runs; unbound outside a line. */
    private static final ScopedValue<Long> RUNNING = ScopedValue.newInstance();

    /** The number of what runs {@link #detached}: never a line, since lines are numbered from 1. */
    private static final long DETACHED = -1;

    private final AtomicLong latest = new AtomicLong();

    /** A new line begins; the one that was running, if it still is, is stale from now on. */
    long begin() {
        return latest.incrementAndGet();
    }

    /** Runs {@code body} as the line {@code line}. */
    <X extends Throwable> void run(long line, ScopedValue.CallableOp<Void, X> body) throws X {
        ScopedValue.where(RUNNING, line).call(body);
    }

    /**
     * Runs {@code body} outside of any line typed: as a line that is always stale, so nothing it writes is kept
     * ({@code $?}, {@code $exit}, {@code $last}, {@code $errors}). The prompt is computed this way (FR-79).
     */
    <T, X extends Throwable> T detached(ScopedValue.CallableOp<T, X> body) throws X {
        return ScopedValue.where(RUNNING, DETACHED).call(body);
    }

    /** {@code true} if {@code line} is the line of the interpreter. */
    boolean isLatest(long line) {
        return latest.get() == line;
    }

    /** {@code true} if the current thread runs a line that a later line has overtaken: its writes belong to nothing. */
    boolean stale() {
        return RUNNING.isBound() && RUNNING.get() != latest.get();
    }

    /**
     * {@code task}, which will run as the line of the current thread (a pipeline stage thread), and in the subshell the
     * current thread runs, if any ({@link Evaluator#ACTIVE}, FR-83).
     */
    Runnable propagate(Runnable task) {
        Runnable inSubshell = task;
        if (Evaluator.ACTIVE.isBound()) {
            Evaluator active = Evaluator.ACTIVE.get();
            inSubshell = () -> ScopedValue.where(Evaluator.ACTIVE, active).run(task);
        }
        if (!RUNNING.isBound()) {
            return inSubshell;
        }
        long line = RUNNING.get();
        Runnable bound = inSubshell;
        return () -> ScopedValue.where(RUNNING, line).run(bound);
    }
}
