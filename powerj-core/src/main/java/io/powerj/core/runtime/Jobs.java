package io.powerj.core.runtime;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import io.powerj.core.i18n.Messages;

/**
 * Background jobs of a session (specification FR-75). A job is tracked from its launch until its end has been
 * reported, by the notification before the prompt or by {@code jobs}. Thread-safe: the end of a process is recorded
 * by a JDK thread.
 */
public final class Jobs {

    private final Map<Integer, Job> jobs = new TreeMap<>();
    /** Told of the end of each job, on the thread that sees it end (FR-82, {@code job-end}). */
    private volatile Consumer<Job> ended = _ -> { };

    /**
     * Who is told of the end of a job, on the JDK thread that sees its process end. One only, which replaces the one before:
     * the {@code job-end} handlers belong to the session, so a second listener would run them twice. Each
     * {@link Interpreter} sets itself, so the last one built on the session runs them (FR-82); a nested interpreter would
     * have to give the listener back.
     */
    void onEnd(Consumer<Job> listener) {
        this.ended = listener;
    }

    /**
     * Records a job, numbered with the smallest free number, and follows the end of its last process. Only a line runs a
     * job: a block cannot ({@code &} ends a statement), so no handler of {@code on-event} starts one whose end would run
     * the handlers again (FR-82).
     */
    Job add(String command, List<Process> processes) {
        Process last = processes.getLast();
        Job job;
        synchronized (jobs) {
            int id = 1;
            while (jobs.containsKey(id)) {
                id++;
            }
            job = new Job(id, last.pid(), command, Instant.now(), true, null);
            jobs.put(id, job);
        }
        last.onExit().thenAccept(process -> {
            Job done = new Job(job.id(), job.pid(), job.command(), job.start(), false, process.exitValue());
            finished(done);
            ended.accept(done);
        });
        return job;
    }

    private void finished(Job done) {
        synchronized (jobs) {
            jobs.computeIfPresent(done.id(), (_, _) -> done);
        }
    }

    /** {@code true} while a job is running. */
    boolean anyRunning() {
        synchronized (jobs) {
            return jobs.values().stream().anyMatch(Job::running);
        }
    }

    /** Jobs tracked, by number; the ended ones are then forgotten, as they have been reported. */
    public List<Job> list() {
        synchronized (jobs) {
            List<Job> listed = new ArrayList<>(jobs.values());
            jobs.values().removeIf(job -> !job.running());
            return listed;
        }
    }

    /** Notifications of the jobs ended since the last call ({@code [1] done xeyes (exit 0)}); forgets them. */
    public List<String> drainFinished() {
        List<String> messages = new ArrayList<>();
        synchronized (jobs) {
            var it = jobs.values().iterator();
            while (it.hasNext()) {
                Job job = it.next();
                if (!job.running()) {
                    messages.add(Messages.get("background.done", job.id(), job.command(), job.exitCode()));
                    it.remove();
                }
            }
        }
        return messages;
    }
}
