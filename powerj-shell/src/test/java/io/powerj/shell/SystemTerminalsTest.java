package io.powerj.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;

import org.jline.utils.ShutdownHooks;
import org.junit.jupiter.api.Test;

/**
 * The terminal restored when the process ends (FR-59, FR-82). JLine's own hook is turned off, so that it does not close the
 * terminal while the {@code exit} handlers write to it: ours runs JLine's tasks after them, those of the terminals that a
 * module built included.
 */
class SystemTerminalsTest {

    /** Review of #268: the property that turns JLine's hook off is global; its tasks still run, from ours. */
    @Test
    void restoreClosesTheTerminalThenRunsTheTasksOfJLine() throws Exception {
        var ran = new AtomicInteger();
        ShutdownHooks.Task task = ShutdownHooks.add(ran::incrementAndGet); // as a terminal built by a module adds one
        try (var screen = new TestTerminal("")) {
            SystemTerminals.restore(screen.terminal());

            assertThat(ran).hasValue(1);
        } finally {
            ShutdownHooks.remove(task);
        }
    }
}
