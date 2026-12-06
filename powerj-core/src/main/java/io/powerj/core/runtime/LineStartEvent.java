package io.powerj.core.runtime;

/**
 * A line typed at the prompt begins (specification FR-82, event {@code line-start}), as zsh's {@code preexec}: after the
 * history expansion ({@code !!}, FR-11), before the line runs. Not the lines of {@code profile.pj} nor of a script, nor
 * the preview or {@code $prompt}; not a blank line.
 *
 * @param name {@code line-start}
 * @param line the line about to run
 */
public record LineStartEvent(String name, String line) implements Event {

    /** The event of {@code line}, about to run. */
    public static LineStartEvent of(String line) {
        return new LineStartEvent(ShellEvent.LINE_START.text(), line);
    }
}
