package io.powerj.core.runtime;

/**
 * The shell ends (specification FR-82, event {@code exit}): {@code exit}, Ctrl+D, the end of a script, a blocking error
 * that stops one, or a signal that ends the process.
 *
 * @param name     {@code exit}
 * @param line     the last line run, or {@code null} if none ran
 * @param exitCode the exit code of the shell
 * @param error    the blocking error that stopped a script, otherwise {@code null}
 * @param signal   {@code TERM}, {@code HUP} or {@code INT} when a signal ended the shell, otherwise {@code null}
 */
public record ExitEvent(String name, String line, int exitCode, Throwable error, String signal) implements Event {

    /** The event of a shell that ends with {@code exitCode}. */
    public static ExitEvent of(String line, int exitCode, Throwable error, String signal) {
        return new ExitEvent(ShellEvent.EXIT.text(), line, exitCode, error, signal);
    }
}
