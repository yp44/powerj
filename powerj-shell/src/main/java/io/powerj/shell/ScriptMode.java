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
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.nativeexec.NativeRun;
import io.powerj.core.runtime.Outcome;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.runtime.Supervisor;

/**
 * Non-interactive mode (specification FR-04d): {@code powerj -c "line"} or {@code powerj file.pj}. No
 * prompt or history; a blocking error stops execution.
 * <p>
 * Exit code: that of {@code exit n} if it is called, by the script or by one of its {@code exit} handlers (FR-82);
 * otherwise 0 if the last line succeeded, the code of the last native command if it is the one that failed, 1 for a
 * blocking PowerJ error.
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
        return exitHandlers.run(end.code(), end.error());
    }

    /** How the script ended: its exit code, and the blocking error that stopped it, if one did. */
    private record End(int code, Throwable error) { }

    private End execute(List<String> lines, String file) {
        int code = 0;
        for (Profile.Command command : Profile.commands(lines)) {
            String line = command.text();
            String origin = file == null ? "-c" : file + ":" + command.line();
            NativeRun nativeBefore = session.lastNative().orElse(null);
            Outcome outcome = supervisor.run(line, () -> {
                interpreter.execute(line, origin);
                return List.of();
            });
            if (session.exitRequest().isPresent()) {
                return new End(session.exitRequest().getAsInt(), null);
            }
            switch (outcome) {
                case Outcome.Success _ -> { }
                case Outcome.Failure(var error) -> {
                    errors.accept(error.message());
                    return new End(1, error.cause().orElseGet(() -> new PjException(error)));
                }
                case Outcome.Cancelled() -> {
                    return new End(130, null);
                }
                case Outcome.Abandoned _ -> {
                    return new End(1, null);
                }
            }
            if (session.lastSucceeded()) {
                code = 0;
            } else if (interpreter.hadBlockingError()) {
                return new End(1, interpreter.blockingError().orElse(null));
            } else {
                NativeRun nativeAfter = session.lastNative().orElse(null);
                code = nativeAfter != null && nativeAfter != nativeBefore && nativeAfter.exitCode() != null
                        && nativeAfter.exitCode() != 0 ? nativeAfter.exitCode() : 1;
            }
        }
        return new End(code, null);
    }
}
