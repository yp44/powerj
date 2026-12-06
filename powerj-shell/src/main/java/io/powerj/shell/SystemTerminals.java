package io.powerj.shell;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.ShutdownHooks;
import org.jline.utils.WriterOutputStream;

/** The terminal of the process: JLine's system terminal, which also takes over {@code System.out} and {@code System.err}. */
final class SystemTerminals {

    private SystemTerminals() {
    }

    /** @param process where the terminal is restored when the process ends, after the {@code exit} handlers (FR-82) */
    static Terminal open(Environment environment, ProcessEnd process) throws IOException {
        var builder = TerminalBuilder.builder().system(true).name("PowerJ");
        // Redirected input or output (file, pipe): UTF-8, whatever the system code page.
        if (!environment.console()) {
            builder.encoding(StandardCharsets.UTF_8).stdinEncoding(StandardCharsets.UTF_8)
                    .stdoutEncoding(StandardCharsets.UTF_8).stderrEncoding(StandardCharsets.UTF_8);
        }
        // JLine closes its terminals in a shutdown hook of its own, which the JVM would run together with ours, while the
        // exit handlers write to the terminal (FR-82): ours runs JLine's tasks, after them (restore). JLine reads the
        // property each time it is given a task, until its hook is added: it stays set for the life of the process, so
        // that a terminal built later, by a module, adds no hook either; that hook would close ours too.
        System.setProperty(ShutdownHooks.PROP_DISABLE_SHUTDOWN_HOOK, "true");
        Terminal terminal = builder.build();
        // The terminal is restored (raw mode disabled) even on an abrupt shutdown (FR-59), once the exit handlers that
        // the shell adds later have written to it: the tasks of the hook run the last added first.
        process.atShutdown(() -> restore(terminal));
        // System.out.println(…) called from a Java expression goes through the JLine terminal (FR-58).
        System.setOut(stream(terminal));
        System.setErr(stream(terminal));
        return terminal;
    }

    /**
     * When the process ends: closes {@code terminal}, then runs the tasks that JLine keeps for the terminals that others
     * built (a module), which its own hook, turned off, would have run.
     */
    static void restore(Terminal terminal) {
        InteractiveRun.close(terminal);
        ShutdownHooks.runTasks();
    }

    private static PrintStream stream(Terminal terminal) {
        return new PrintStream(new WriterOutputStream(terminal.writer(), terminal.encoding()), true,
                terminal.encoding());
    }
}
