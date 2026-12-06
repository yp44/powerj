package io.powerj.core.runtime;

import java.nio.file.Path;

/**
 * The current directory has changed (specification FR-82, event {@code cd}; FR-04b): a {@code cd}, {@code cd -} or
 * {@code cd ~} at the prompt, in the profile or in a script, or a command of a module that changes it
 * ({@code Session.changeDirectory}). The handlers run right after the change, before the next statement of the line:
 * {@code cd proj && mvn package} already sees what they set. A {@code cd} to the current directory, a {@code cd} that
 * fails, and a {@code cd} made by {@code $prompt} or by a handler are not this event.
 * <p>
 * The interactive shell also gives it once when it starts, after the profile, for the directory where it starts, to
 * each handler that the profile did not run: {@code previous} and {@code line} are then {@code null}
 * ({@code e.previous == null ? null : …}). On the first prompt, every handler has run once for the current directory.
 *
 * @param name      {@code cd}
 * @param line      the line that changed the directory; {@code null} when the shell starts
 * @param directory the new current directory
 * @param previous  the one before; {@code null} when the shell starts
 */
public record CdEvent(String name, String line, Path directory, Path previous) implements Event {

    /** The event of {@code line}, which went from {@code previous} to {@code directory}. */
    public static CdEvent of(String line, Path directory, Path previous) {
        return new CdEvent(ShellEvent.CD.text(), line, directory, previous);
    }
}
