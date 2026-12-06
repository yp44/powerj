package io.powerj.core.runtime;

/**
 * A background job has ended (specification FR-82, event {@code job-end}; FR-75): as soon as the JDK reports the end of
 * its process, without waiting for the next prompt. The notice {@code [1] done xeyes (exit 0)} is still printed before
 * the next prompt. A handler cannot start a job ({@code &} ends a statement, not a block), so no handler triggers this
 * event.
 *
 * @param name {@code job-end}
 * @param line the command of the job, as {@code jobs} shows it
 * @param job  the job, ended: its {@code id}, {@code pid}, {@code command}, {@code start} and {@code exitCode}
 */
public record JobEvent(String name, String line, Job job) implements Event {

    /** The event of {@code job}, which has ended. */
    public static JobEvent of(Job job) {
        return new JobEvent(ShellEvent.JOB_END.text(), job.command(), job);
    }
}
