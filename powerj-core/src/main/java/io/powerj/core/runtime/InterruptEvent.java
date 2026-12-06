package io.powerj.core.runtime;

/**
 * Ctrl+C cancelled a line (specification FR-82, event {@code int}): the handlers run after the cancellation, once per
 * line, not again on the second Ctrl+C that abandons it. Ctrl+C while a line is typed only clears it, and is not this
 * event.
 *
 * @param name {@code int}
 * @param line the cancelled line
 */
public record InterruptEvent(String name, String line) implements Event {

    /** The event of the cancelled {@code line}. */
    public static InterruptEvent of(String line) {
        return new InterruptEvent(ShellEvent.INT.text(), line);
    }
}
