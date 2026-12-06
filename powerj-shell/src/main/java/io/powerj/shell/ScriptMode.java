package io.powerj.shell;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.error.PjException;
import io.powerj.core.runtime.InterruptEvent;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.nativeexec.NativeRun;
import io.powerj.core.runtime.Outcome;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellEvent;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.runtime.Supervisor;

/**
 * Non-interactive mode (specification FR-04d): {@code powerj -c "line"} or {@code powerj file.pj}. No
 * prompt or history; a blocking error stops execution.
 * <p>
 * Exit code: that of {@code exit n} if it is called, by the script or by one of its handlers (FR-82); otherwise 0 if
 * the last line succeeded, the code of the last native command if it is the one that failed, 1 for a blocking PowerJ
 * error, 130 for a line cancelled by Ctrl+C.
 * <p>
 * Ctrl+C cancels the line that runs, as in the interactive shell (FR-03). Without an {@code int} handler the script stops
 * with 130; with one, the handlers run and the script goes on with the next line, as bash does after a {@code trap … INT},
 * unless one of them calls {@code exit} (FR-82). After a line that failed, the {@code err} handlers run, before the
 * {@code exit} handlers if the failure stops the script; one that calls {@code exit n} sets the code.
 */
final class ScriptMode {

    private final Session session;
    private final Interpreter interpreter;
    private final Consumer<String> errors;
    private final Supervisor supervisor = new Supervisor();
    private final ExitHandlers exitHandlers;

    /**
     * @param input lines of standard input when it is not a terminal: they feed the first
     *              stage that reads objects ({@code dir /b | powerj -c "where { … }"})
     */
    ScriptMode(Session session, CmdletRegistry registry, PrintWriter out, Consumer<String> errors, int width,
               Optional<Iterator<String>> input) {
        this.session = session;
        this.errors = errors;
        // Native commands write directly to the process output, even when redirected.
        this.interpreter = new Interpreter(session, new ShellIo(out, errors, true, () -> width), Map.of(), registry);
        input.ifPresent(interpreter::useStandardInput);
        // The job-end handlers run between two lines, under the supervisor that Ctrl+C reaches (FR-82).
        interpreter.jobEnds(supervisor, null);
        this.exitHandlers = new ExitHandlers(interpreter, supervisor, errors);
    }

    /** The {@code exit} handlers of the script, which the shutdown hook also runs if a signal ends it (FR-82). */
    ExitHandlers exitHandlers() {
        return exitHandlers;
    }

    /** Consent for the modules that use native code (FR-77): a script never asks, only the recorded answers count. */
    void nativeAccess(Path configFile) {
        interpreter.nativeAccess(new NativeAccessConsent(new ConfigFile(configFile), null, errors));
    }

    /** Loads third-party modules (§4.4); warnings go to the error output. */
    void loadModules(Path dir) {
        interpreter.loadModules(dir).forEach(errors);
    }

    /**
     * Ctrl+C, which the script takes instead of ending (FR-82): cancels the line that runs, and a second one abandons it,
     * as in the interactive shell (FR-03, FR-57); while handlers run, it stops the one that runs. The line then counts as
     * cancelled even if it ended by itself meanwhile: the {@code SIGINT} of the terminal reaches its native command too.
     * Between two lines, it cancels the next one, which does not run.
     */
    void interrupt() {
        supervisor.cancel();
    }

    /** Runs the commands of {@code powerj -c "line"}: as {@link #run(List, String)} without a file. */
    int run(List<String> lines) {
        return run(lines, null);
    }

    /**
     * Executes the commands in order; blank lines and {@code #} comments are ignored, and a command may span several
     * lines with the rule of the interactive shell and of the profile (FR-02): {@code ls |} continues on the next line.
     * Then the {@code exit} handlers run (FR-82), whatever stopped the script.
     *
     * @param file the name of the script, for the origin of the handlers it declares ({@code deploy.pj:12}); {@code null}
     *             for {@code -c}
     */
    int run(List<String> lines, String file) {
        End end = execute(lines, file);
        return exitHandlers.run(end.code(), end.error(), end.signal());
    }

    /**
     * How the script ended: its exit code, the blocking error that stopped it, if one did, and {@code INT} if Ctrl+C
     * stopped it.
     */
    private record End(int code, Throwable error, String signal) {

        End(int code) {
            this(code, null, null);
        }
    }

    private End execute(List<String> lines, String file) {
        int code = 0;
        for (Profile.Command command : Profile.commands(lines)) {
            String line = command.text();
            String origin = file == null ? "-c" : file + ":" + command.line();
            // each line holds the turn with its handlers: the job-end handlers run between two lines (FR-82)
            try (var _ = interpreter.turn()) {
                if (interpreter.ending()) {
                    // a signal ends the script: no other line, and the handlers of the line before did not run, since
                    // the interpreter runs only the exit handlers now; those run from the hook (FR-82)
                    return new End(code);
                }
                NativeRun nativeBefore = session.lastNative().orElse(null);
                // A Ctrl+C that came between two lines, once the line before had been seen to the end, cancels this
                // one before it starts: it does not run (FR-82). Otherwise it would run in full and count as cancelled.
                Outcome outcome = supervisor.interrupted() ? new Outcome.Cancelled() : supervisor.run(line, () -> {
                    interpreter.execute(line, origin);
                    return List.of();
                });
                if (session.exitRequest().isPresent()) {
                    return new End(session.exitRequest().getAsInt());
                }
                if (supervisor.interrupted() || outcome instanceof Outcome.Cancelled) {
                    if (!session.eventHandlers().has(ShellEvent.INT)) {
                        return new End(130, null, "INT");
                    }
                    interpreter.fire(InterruptEvent.of(line), supervisor);
                    supervisor.interrupted(); // a Ctrl+C during the handlers stopped one of them, not the next line
                    if (session.exitRequest().isPresent()) {
                        return new End(session.exitRequest().getAsInt());
                    }
                    code = 130;
                    continue;
                }
                if (outcome instanceof Outcome.Failure(var error)) {
                    errors.accept(error.message());
                }
                var failed = interpreter.failure(line, outcome);
                if (failed.isPresent()) { // before the exit handlers, if the failure stops the script
                    interpreter.fire(failed.get(), supervisor);
                    supervisor.interrupted(); // a Ctrl+C during the handlers stopped one of them, not the next line
                    if (session.exitRequest().isPresent()) {
                        return new End(session.exitRequest().getAsInt());
                    }
                }
                if (outcome instanceof Outcome.Failure(var error)) {
                    return new End(1, error.cause().orElseGet(() -> new PjException(error)), null);
                }
                if (session.lastSucceeded()) {
                    code = 0;
                } else if (interpreter.hadBlockingError()) {
                    return new End(1, interpreter.blockingError().orElse(null), null);
                } else {
                    NativeRun nativeAfter = session.lastNative().orElse(null);
                    code = nativeAfter != null && nativeAfter != nativeBefore && nativeAfter.exitCode() != null
                            && nativeAfter.exitCode() != 0 ? nativeAfter.exitCode() : 1;
                }
            }
        }
        return new End(code);
    }
}
