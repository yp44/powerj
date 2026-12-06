package io.powerj.core.runtime;

/**
 * A line failed (specification FR-82, event {@code err}): its last statement that ran failed, and no {@code &&} or
 * {@code ||} after it tested it, as bash's {@code ERR}. It failed with a blocking error, a native command that returned a
 * code other than 0, or the line did not parse. A non-blocking error, such as an object that {@code where} skips, is not
 * this event.
 *
 * @param name     {@code err}
 * @param line     the failed line
 * @param exitCode the code of the native command that failed, otherwise {@code null}
 * @param error    the exception of the line, the one {@code $errors} keeps (FR-53), otherwise {@code null}
 */
public record ErrorEvent(String name, String line, Integer exitCode, Throwable error) implements Event {

    /** The event of the failed {@code line}. */
    public static ErrorEvent of(String line, Integer exitCode, Throwable error) {
        return new ErrorEvent(ShellEvent.ERR.text(), line, exitCode, error);
    }
}
