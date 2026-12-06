package io.powerj.core.runtime;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import io.powerj.core.error.LoggedLine;
import io.powerj.core.error.PjError;
import io.powerj.core.error.PjException;
import io.powerj.core.i18n.Messages;

/**
 * Runs a command while catching any {@link Throwable} (specification FR-56), so that nothing a
 * line executes can bring down the shell.
 */
public final class Supervisor {

    private static final Logger LOG = Logger.getLogger(Supervisor.class.getName());

    /** Reserve released on {@link OutOfMemoryError} to leave the shell enough to keep going. */
    private static final int MEMORY_RESERVE_BYTES = 8 * 1024 * 1024;

    /** Work executed under supervision. */
    @FunctionalInterface
    public interface Task {
        List<Object> execute() throws Exception;
    }

    /** Stack of the execution threads: headroom for deeply nested expressions. */
    static final long STACK_SIZE = 16L * 1024 * 1024;

    /** Running command: its thread, its result, and the number of Ctrl+C received. */
    private record Running(Thread worker, CompletableFuture<Outcome> outcome, String commandLine, AtomicInteger cancels) { }

    /** The threads of the commands that a second Ctrl+C abandoned: they run on until they end by themselves. */
    private final Set<Thread> abandoned = ConcurrentHashMap.newKeySet();
    private byte[] memoryReserve = new byte[MEMORY_RESERVE_BYTES];
    private volatile Running running;
    /** A Ctrl+C came since {@link #interrupted()} last told it, whether or not a command was running. */
    private final AtomicBoolean interrupt = new AtomicBoolean();

    /**
     * Runs the task in a dedicated thread and returns its result; never throws an exception. If the task
     * does not react to the first Ctrl+C, the second one abandons it (FR-57): the result is
     * {@link Outcome.Abandoned} and the task keeps running in the background, without holding up the shell.
     *
     * @param commandLine line entered, for the log and messages
     */
    public Outcome run(String commandLine, Task task) {
        var outcome = new CompletableFuture<Outcome>();
        Thread worker = Thread.ofPlatform().name("powerj-command").daemon().stackSize(STACK_SIZE).unstarted(() -> {
            Outcome result;
            try {
                result = new Outcome.Success(task.execute());
            } catch (Throwable t) {
                result = failureOf(commandLine, t);
            } finally {
                restoreMemoryReserve();
            }
            outcome.complete(result);
        });
        running = new Running(worker, outcome, commandLine, new AtomicInteger());
        try {
            worker.start();
            return outcome.join();
        } finally {
            running = null;
        }
    }

    /**
     * Runs the task in the calling thread and returns its result as {@link #run} would; never throws an exception. For
     * the handlers of {@code on-event} that run inside a line ({@code cd}, FR-82) or on a thread of their own
     * ({@code job-end}): a second {@code run} would replace the command that Ctrl+C reaches. Ctrl+C interrupts the
     * thread: the task ends {@link Outcome.Cancelled}, and the thread stays interrupted, so the line stops too.
     *
     * @param commandLine what runs, for the log
     */
    public static Outcome inline(String commandLine, Task task) {
        try {
            return new Outcome.Success(task.execute());
        } catch (Throwable t) {
            Outcome outcome = classify(commandLine, t);
            if (outcome instanceof Outcome.Cancelled) {
                Thread.currentThread().interrupt();
            }
            return outcome;
        }
    }

    /**
     * Ctrl+C: the first one requests cancellation of the running command (interruption); the next one
     * abandons it if it has not stopped. No effect on the commands if none is running; {@link #interrupted()} still
     * tells that it came.
     */
    public void cancel() {
        interrupt.set(true);
        var current = running;
        if (current == null) {
            return;
        }
        if (current.cancels().incrementAndGet() == 1) {
            current.worker().interrupt();
        } else {
            LOG.warning(() -> "Command abandoned: " + LoggedLine.of(current.commandLine()));
            abandoned.add(current.worker());
            current.outcome().complete(new Outcome.Abandoned(current.commandLine()));
        }
    }

    /**
     * Whether a Ctrl+C came since the last call, and forgets it (FR-82: the {@code int} event). It tells that a line was
     * cancelled better than its {@link Outcome}: the {@code SIGINT} of the terminal reaches a native command too, which can
     * end before the thread of the line is interrupted, and the line then ends as if nothing had happened. Called before
     * a line, it forgets a Ctrl+C that came while nothing ran, or while {@code $prompt} was computed.
     */
    public boolean interrupted() {
        return interrupt.getAndSet(false);
    }

    /**
     * How many abandoned commands are still running (FR-57). Each holds a thread with a stack of 16 MB and, if it spins, a
     * processor core, and nothing else shows it: the prompt tells the user (audit v2, S-06).
     */
    public int abandonedRunning() {
        abandoned.removeIf(thread -> !thread.isAlive());
        return abandoned.size();
    }

    /**
     * The message for a failure that is not an error of the user, as a line that ran shows it: memory, recursion, an unusable
     * class, otherwise an internal error whose detail is in the log. The preview shows the same texts.
     */
    public static String messageOf(Throwable t) {
        return switch (t) {
            case OutOfMemoryError _ -> Messages.get("error.outOfMemory");
            case StackOverflowError _ -> Messages.get("error.stackOverflow");
            case LinkageError e -> Messages.get("error.linkage", e.getMessage() == null ? e.getClass().getName() : e.getMessage());
            default -> Messages.get("error.internal", t);
        };
    }

    private Outcome failureOf(String commandLine, Throwable t) {
        if (t instanceof OutOfMemoryError) {
            memoryReserve = null;
        }
        return classify(commandLine, t);
    }

    private static Outcome classify(String commandLine, Throwable t) {
        return switch (t) {
            case InterruptedException _, CancellationException _ -> new Outcome.Cancelled();
            case PjException e -> new Outcome.Failure(e.error());
            case OutOfMemoryError e -> new Outcome.Failure(PjError.of(messageOf(e), e));
            case StackOverflowError e -> new Outcome.Failure(PjError.of(messageOf(e), e));
            case LinkageError e -> new Outcome.Failure(PjError.of(messageOf(e), e));
            default -> {
                LOG.log(Level.SEVERE, "Internal error while running: " + LoggedLine.of(commandLine), t);
                yield new Outcome.Failure(PjError.of(messageOf(t), t));
            }
        };
    }

    private void restoreMemoryReserve() {
        if (memoryReserve == null) {
            try {
                memoryReserve = new byte[MEMORY_RESERVE_BYTES];
            } catch (OutOfMemoryError _) {
                // Still no memory: we will retry after the next command.
            }
        }
    }
}
