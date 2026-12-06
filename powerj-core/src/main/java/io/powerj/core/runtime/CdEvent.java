package io.powerj.core.runtime;

import java.nio.file.Path;

/**
 * The current directory has changed (specification FR-82, event {@code cd}; FR-04b): a {@code cd}, {@code cd -} or
 * {@code cd ~} at the prompt, in the profile or in a script. The handlers run right after the change, before the next
 * statement of the line: {@code cd proj && mvn package} already sees what they set. A {@code cd} to the current
 * directory, a {@code cd} that fails, the start-up directory {@code --cd}, and a {@code cd} made by {@code $prompt} or by
 * a handler are not this event.
 *
 * @param name      {@code cd}
 * @param line      the line that ran the {@code cd}
 * @param directory the new current directory
 * @param previous  the one before
 */
public record CdEvent(String name, String line, Path directory, Path previous) implements Event {

    /** The event of {@code line}, which went from {@code previous} to {@code directory}. */
    public static CdEvent of(String line, Path directory, Path previous) {
        return new CdEvent(ShellEvent.CD.text(), line, directory, previous);
    }
}
