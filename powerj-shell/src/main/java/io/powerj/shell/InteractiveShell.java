package io.powerj.shell;

import java.util.Map;
import java.util.function.Consumer;

import org.jline.terminal.Terminal;
import org.jline.utils.AttributedString;
import org.jline.utils.AttributedStyle;
import org.jline.utils.InfoCmp;

import io.powerj.core.assist.Completions;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.format.Ansi;
import io.powerj.core.perf.PerfMode;
import io.powerj.core.perf.Profiler;
import io.powerj.core.runtime.ConsoleInput;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.runtime.Supervisor;

/**
 * Assembles the interactive shell on a line reader: the interpreter with its output and its {@code history} command, the
 * assistance of the line editor (completion, highlighting, the parser that tells when a line is complete), the preview
 * and perf modes with their keys, the prompt, and the {@link Repl} that reads and executes. It is the one place that
 * knows how these fit; the {@code Repl} used to do it in its constructor, and to guess from the type of the reader which
 * features to leave out.
 */
final class InteractiveShell {

    /** The variable that holds the colors for the prompt (FR-79): {@code $ansi.green("main")}. */
    static final String ANSI_VARIABLE = "ansi";

    private InteractiveShell() {
    }

    static Repl create(PreviewLineReader reader, Supervisor supervisor, Session session, CmdletRegistry registry) {
        Terminal terminal = reader.getTerminal();
        var out = terminal.writer();
        boolean interactive = !terminal.getType().startsWith("dumb");
        boolean colors = interactive && colors(terminal, session);
        var errors = new ErrorPrinter(terminal, out);
        var io = new ShellIo(out, errors::print, interactive, terminal::getColumns, consoleInput(terminal),
                colors);
        var interpreter = new Interpreter(session, io, Map.of("history", new HistoryCommand(reader.getHistory())::run),
                registry, new PerfMode(session, io, Profiler.discover()));
        // Completion (Tab) and input highlighting (FR-08, FR-21 to FR-26).
        var completions = new Completions(interpreter);
        completions.warmUp();
        reader.setParser(new ShellParser(completions));
        reader.setCompleter(ShellCompletion.completer());
        reader.setHighlighter(ShellCompletion.highlighter(interpreter));
        var modes = new ModeController();
        session.setVariable(ANSI_VARIABLE, new Ansi(colors)); // colors for $prompt (FR-79)
        // Why the prompt is the default one: below the line being typed, or before the prompt without a line editor.
        Consumer<String> problems = interactive
                ? message -> reader.notice(message == null ? null : new AttributedString(message,
                        colors ? AttributedStyle.DEFAULT.foreground(AttributedStyle.RED) : AttributedStyle.DEFAULT))
                : message -> {
                    if (message != null) {
                        errors.print(message);
                    }
                };
        var prompt = new PromptRenderer(session, modes, terminal, colors, interpreter::callDetached, problems);
        Runnable afterInput = () -> { };
        if (interactive) {
            var previewer = new Previewer(reader, interpreter, completions, terminal::getColumns, colors, modes);
            previewer.bind(prompt::forJLine);
            new Perfer(interpreter, modes).bind(reader, prompt::forJLine);
            afterInput = () -> {
                previewer.reset(); // stops the evaluation of the line being previewed (FR-66)
                reader.notice(null);
            };
        }
        // The job-end handlers run while the shell waits for a line, under its supervisor: Ctrl+C at the prompt stops the
        // one that runs. What they show comes while the user types: above the line, as JLine does (FR-82).
        interpreter.jobEnds(supervisor, interactive ? reader::printAbove : null);
        return new Repl(reader::readLine, terminal, supervisor, session, interpreter, prompt, errors, afterInput);
    }

    /** {@code true} if the terminal displays ANSI colors (FR-64), unless {@code NO_COLOR} is set. */
    private static boolean colors(Terminal terminal, Session session) {
        Integer colors = terminal.getNumericCapability(InfoCmp.Capability.max_colors);
        String noColor = session.environment().get("NO_COLOR");
        return colors != null && colors >= 8 && (noColor == null || noColor.isEmpty());
    }

    /**
     * Suspends JLine's reading of the console while a native program reads it (vim…): under Windows its
     * pump thread reads the console permanently and would steal keys, and turn Ctrl+C into a cancellation.
     */
    private static ConsoleInput consoleInput(Terminal terminal) {
        if (!terminal.canPauseResume()) {
            return ConsoleInput.NONE;
        }
        return new ConsoleInput() {
            @Override
            public void pause() {
                // Never pause(true): it interrupts the pump thread, and an interrupt landing while the pump
                // hands over an input event makes JLine close the whole terminal. pause() only asks the
                // pump to stop at its next poll (at most 100 ms, during the program's start-up).
                terminal.pause();
            }

            @Override
            public void resume() {
                terminal.resume();
            }
        };
    }
}
