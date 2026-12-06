package io.powerj.core.runtime;

import java.time.Duration;

/**
 * A line typed at the prompt has ended (specification FR-82, event {@code line-end}), as zsh's {@code precmd}: whatever
 * its outcome, after the {@code err} and {@code int} handlers of the line, before the prompt is computed. Not after
 * {@code exit}, nor for the lines of {@code profile.pj} or of a script.
 *
 * @param name      {@code line-end}
 * @param line      the line that ended
 * @param duration  from its start to its end, without the handlers
 * @param succeeded its {@code $?}: {@code false} after a failure, a line that does not parse, or Ctrl+C
 * @param cancelled {@code true} if Ctrl+C cancelled it
 */
public record LineEndEvent(String name, String line, Duration duration, boolean succeeded, boolean cancelled)
        implements Event {

    /** The event of {@code line}, which has ended. */
    public static LineEndEvent of(String line, Duration duration, boolean succeeded, boolean cancelled) {
        return new LineEndEvent(ShellEvent.LINE_END.text(), line, duration, succeeded, cancelled);
    }
}
