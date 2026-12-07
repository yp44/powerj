package io.powerj.shell;

import java.io.IOError;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jline.reader.EndOfFileException;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;

import io.powerj.core.BuildInfo;
import io.powerj.core.error.ErrorLocation;
import io.powerj.core.error.PjException;
import io.powerj.core.runtime.InterruptEvent;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.LineEndEvent;
import io.powerj.core.runtime.LineStartEvent;
import io.powerj.core.runtime.Outcome;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellEvent;
import io.powerj.core.runtime.Supervisor;

/**
 * Read-execute loop of the shell: reads a line (history, Ctrl+R… are the line editor's business), executes it under
 * {@link Supervisor} and displays the result. Never lets an exception escape. It does not build anything it uses:
 * {@link InteractiveShell} assembles the interpreter, the assistance, the modes and the prompt.
 */
public final class Repl {

    private static final Logger LOG = Logger.getLogger(Repl.class.getName());

    private final LineEditor editor;
    private final Supervisor supervisor;
    private final Session session;
    private final Interpreter interpreter;
    private final Terminal terminal;
    private final PrintWriter out;
    private final PromptRenderer prompt;
    private final ErrorPrinter errors;
    private final ProfileRunner profileRunner;
    private final ExitHandlers exitHandlers;
    /** Run after each line is read: what the line editor showed below the line (the preview) is stopped (FR-66). */
    private final Runnable afterInput;
    private List<String> moduleWarnings = List.of();
    private Path profile;
    private boolean runProfile;

    Repl(LineEditor editor, Terminal terminal, Supervisor supervisor, Session session, Interpreter interpreter,
         PromptRenderer prompt, ErrorPrinter errors, Runnable afterInput) {
        this.editor = Objects.requireNonNull(editor, "editor");
        this.terminal = Objects.requireNonNull(terminal, "terminal");
        this.supervisor = Objects.requireNonNull(supervisor, "supervisor");
        this.session = Objects.requireNonNull(session, "session");
        this.interpreter = Objects.requireNonNull(interpreter, "interpreter");
        this.prompt = Objects.requireNonNull(prompt, "prompt");
        this.errors = Objects.requireNonNull(errors, "errors");
        this.afterInput = Objects.requireNonNull(afterInput, "afterInput");
        this.out = terminal.writer();
        this.profileRunner = new ProfileRunner(supervisor, session, this::execute, errors, out, this::interrupted,
                this::ended, interpreter::turn, interpreter::ending);
        this.exitHandlers = new ExitHandlers(interpreter, supervisor, errors::print);
    }

    /**
     * Consent for the modules that use native code (FR-77): answers recorded in {@code configFile}. On a real terminal
     * the user is asked for the missing ones; on a "dumb" terminal (JLine's type for input and output that are not a
     * terminal: a pipe, a file, a script) nobody is asked and the module is not loaded without a recorded answer.
     */
    public void nativeAccess(Path configFile) {
        boolean interactive = !terminal.getType().startsWith("dumb");
        interpreter.nativeAccess(new NativeAccessConsent(new ConfigFile(configFile),
                interactive ? new TerminalAsker(terminal) : null, line -> {
                    out.println(line);
                    out.flush();
                }));
    }

    /** The {@code exit} handlers of the shell, which the shutdown hook also runs if a signal ends it (FR-82). */
    ExitHandlers exitHandlers() {
        return exitHandlers;
    }

    /** Loads third-party modules (§4.4); warnings are displayed below the banner. */
    public void loadModules(Path dir) {
        moduleWarnings = interpreter.loadModules(dir);
    }

    /**
     * Startup profile (FR-63): {@code $profile} designates {@code file}, which is run before the first prompt
     * if {@code run} ({@code false} with {@code --no-profile}).
     */
    public void useProfile(Path file, boolean run) {
        this.profile = file;
        this.runProfile = run;
    }

    /**
     * Runs the loop until {@code exit} or Ctrl+D on an empty line, then the {@code exit} handlers of {@code on-event}
     * (FR-82). Ctrl+C during execution cancels the command without leaving the shell (FR-03), then the {@code int}
     * handlers run; during a handler, it stops that handler; during input, the line editor reports it and the line is
     * only cleared. The handler of the signal that was there is put back when the exit handlers have run.
     * <p>
     * Before the first prompt, after the profile, the {@code cd} handlers that the profile did not run run for the
     * directory where the shell starts, with {@code previous} {@code null} (FR-82): {@link Interpreter#started}.
     * <p>
     * Around each line typed that is not blank, the {@code line-start} handlers run before it and the {@code line-end}
     * handlers after it, after those of {@code int} or {@code err} and before the next prompt (FR-82). Not after
     * {@code exit}: the {@code exit} handlers come then. Ctrl+C during the {@code line-start} handlers cancels the line
     * before it starts: it does not run, and counts as cancelled.
     * <p>
     * The shell holds the {@linkplain Interpreter#turn() turn} from the end of the input of a line to its last handler:
     * the {@code job-end} handlers run only while it waits for a line (FR-82), and a line typed meanwhile waits for them.
     * Ctrl+C, at the prompt or while the line waits, stops the one that runs. {@code $prompt} and the preview are
     * evaluated outside of the turn, since they must never wait: they may read a state that such a handler is changing.
     * <p>
     * A signal that ends the process stops the line that runs ({@link ExitHandlers#atShutdown}): the loop then ends, without
     * the handlers of the line, and the {@code exit} handlers run from the shutdown hook.
     *
     * @return the shell's exit code: that of {@code exit n}, possibly called by a handler
     */
    public int run(BuildInfo buildInfo) {
        var previous = terminal.handle(Terminal.Signal.INT, _ -> {
            supervisor.cancel();
            prompt.cancel(); // Ctrl+C while $prompt is evaluated: the default prompt at once (FR-79)
        });
        try {
            int code = loop(buildInfo);
            return exitHandlers.run(code, null, null);
        } finally {
            terminal.handle(Terminal.Signal.INT, previous);
        }
    }

    private int loop(BuildInfo buildInfo) {
        out.println(buildInfo.banner()); // the banner, then the prompt (FR-01)
        moduleWarnings.forEach(errors::print);
        out.flush();
        interpreter.startup(); // the cd handlers that the profile runs are remembered
        profileRunner.run(profile, runProfile);
        try (var _ = interpreter.turn()) {
            interpreter.started(supervisor); // the others, for the directory where the shell starts (FR-82)
            out.flush();
        }
        while (session.exitRequest().isEmpty() && !interpreter.ending()) {
            String line;
            if (terminal.paused()) {
                terminal.resume(); // a command abandoned with a second Ctrl+C may still hold the console
            }
            session.jobs().drainFinished().forEach(out::println); // FR-75: background jobs ended meanwhile
            int stale = supervisor.abandonedRunning();
            if (stale > 0) {
                out.println(Messages.get("command.abandoned.running", stale)); // FR-57: they hold a thread, maybe a core
            }
            out.flush();
            try {
                line = editor.readLine(prompt.forJLine());
            } catch (UserInterruptException _) {
                supervisor.cancel(); // Ctrl+C during input: the line is cleared, and a job-end handler that runs stops
                continue;
            } catch (EndOfFileException _) {
                return 0; // Ctrl+D on an empty line, or end of input
            } catch (IOError e) {
                LOG.log(Level.WARNING, "The terminal failed while a line was read", e);
                return 1; // the terminal is gone (closed, disconnected): there is nobody to talk to
            } finally {
                afterInput.run();
            }
            if (interpreter.ending()) {
                break; // a signal came while the line was typed: the shell ends (FR-82)
            }
            try (var _ = turn()) {
                runTyped(line);
            }
        }
        // after a signal, the code of the process is that of the signal, whatever this says (FR-82)
        return session.exitRequest().orElse(1);
    }

    /** The turn of the session, for a line typed: if {@code job-end} handlers run, the line waits for them, and says so. */
    private Interpreter.Turn turn() {
        if (interpreter.turnTaken()) {
            errors.print(Messages.get("line.waitsForJobEnd")); // Ctrl+C stops the handler that runs (FR-82)
        }
        return interpreter.turn();
    }

    /** Runs a line read at the prompt, with its handlers (FR-82), holding the turn. */
    private void runTyped(String line) {
        if (interpreter.ending()) {
            return; // a signal came while the line waited for the turn: it does not run (FR-82)
        }
        boolean typed = !line.isBlank();
        // a Ctrl+C that came before the line, while $prompt or a job-end handler ran, is not the line's
        supervisor.interrupted();
        boolean cancelledBefore = false;
        if (typed && session.eventHandlers().has(ShellEvent.LINE_START)) {
            interpreter.fire(LineStartEvent.of(line), supervisor); // a handler that fails does not prevent the line
            if (session.exitRequest().isPresent()) {
                return;
            }
            // Ctrl+C while the line-start handlers ran: the user wants the line cancelled before it starts (FR-82)
            cancelledBefore = supervisor.interrupted();
        }
        long start = System.nanoTime();
        Outcome outcome = cancelledBefore ? new Outcome.Cancelled() : supervisor.run(line, () -> {
            execute(line, Interpreter.PROMPT);
            return List.of();
        });
        Duration duration = cancelledBefore ? Duration.ZERO : Duration.ofNanos(System.nanoTime() - start);
        if (interpreter.ending()) {
            return; // a signal stopped the line: the shell ends, without its handlers (FR-82)
        }
        boolean interrupted = supervisor.interrupted() || outcome instanceof Outcome.Cancelled;
        switch (outcome) {
            case Outcome.Success _ -> { }
            case Outcome.Failure(var error) -> {
                errors.print(error.message());
                if (error.offset() >= 0) {
                    ErrorLocation.show(line, error.offset()).forEach(errors::print); // the line and a ^ under the place
                }
            }
            case Outcome.Cancelled() -> errors.print("^C");
            case Outcome.Abandoned(var commandLine) ->
                    errors.print(Messages.get("command.abandoned", commandLine));
        }
        out.flush();
        if (interrupted) {
            interrupted(line);
        } else {
            ended(line, outcome);
        }
        if (typed && session.exitRequest().isEmpty() && session.eventHandlers().has(ShellEvent.LINE_END)) {
            boolean succeeded = !interrupted && outcome instanceof Outcome.Success && session.lastSucceeded();
            interpreter.fire(LineEndEvent.of(line, duration, succeeded, interrupted), supervisor);
        }
    }

    /** {@code line}, typed or of the profile, ended with {@code outcome}: if it failed, the {@code err} handlers run (FR-82). */
    private void ended(String line, Outcome outcome) {
        interpreter.failure(line, outcome).ifPresent(failed -> {
            interpreter.fire(failed, supervisor);
            out.flush();
        });
    }

    /**
     * Ctrl+C cancelled {@code line}, typed or of the profile: the {@code int} handlers run, once, even if a second Ctrl+C
     * abandoned it (FR-82).
     */
    private void interrupted(String line) {
        interpreter.fire(InterruptEvent.of(line), supervisor);
        out.flush();
    }

    private void execute(String line, String origin) throws InterruptedException {
        var trimmed = line.strip();
        // A successful history expansion never leaves a "!" at the start of the line (FR-11).
        if (trimmed.startsWith("!") && trimmed.length() > 1 && !Character.isWhitespace(trimmed.charAt(1))) {
            throw new PjException(Messages.get("history.noMatch", trimmed.split("\\s+")[0]));
        }
        interpreter.execute(line, origin);
    }
}
