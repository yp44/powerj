package io.powerj.shell;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import io.powerj.core.runtime.Outcome;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.Supervisor;

/**
 * Startup profile (FR-63): runs the commands of {@code profile.pj} like typed lines; their errors are prefixed with the
 * file and the line, and do not stop the following commands. Ctrl+C stops the whole profile, then the {@code int} handlers
 * that it declared before run; after a line that failed, the {@code err} handlers run (FR-82).
 */
final class ProfileRunner {

    private final Supervisor supervisor;
    private final Session session;
    private final LineRunner lines;
    private final ErrorPrinter errors;
    private final PrintWriter out;
    private final Consumer<String> interrupted;
    private final BiConsumer<String, Outcome> ended;

    /**
     * @param interrupted runs the {@code int} handlers for the line that Ctrl+C cancelled
     * @param ended       runs the {@code err} handlers for a line that ended otherwise, if it failed
     */
    ProfileRunner(Supervisor supervisor, Session session, LineRunner lines, ErrorPrinter errors, PrintWriter out,
                  Consumer<String> interrupted, BiConsumer<String, Outcome> ended) {
        this.supervisor = supervisor;
        this.session = session;
        this.lines = lines;
        this.errors = errors;
        this.out = out;
        this.interrupted = interrupted;
        this.ended = ended;
    }

    /** {@code $profile} designates {@code file}, which is run if {@code run} ({@code false} with {@code --no-profile}). */
    void run(Path file, boolean run) {
        if (file == null) {
            return;
        }
        session.setVariable("profile", file);
        if (!run) {
            return;
        }
        List<Profile.Command> commands;
        try {
            commands = Profile.read(file);
        } catch (IOException e) {
            errors.print(Messages.get("profile.readFailed", file, e.getMessage()));
            return;
        }
        String name = file.getFileName().toString();
        String cancelled = null;
        try {
            supervisor.interrupted(); // a Ctrl+C that came before the profile is not one of its lines'
            for (var command : commands) {
                errors.prefix(name + ":" + command.line() + ": ");
                var outcome = supervisor.run(command.text(), () -> {
                    lines.run(command.text(), name + ":" + command.line());
                    return List.of();
                });
                boolean interrupt = supervisor.interrupted() || outcome instanceof Outcome.Cancelled;
                switch (outcome) {
                    case Outcome.Success _, Outcome.Cancelled _ -> { }
                    case Outcome.Failure(var error) -> errors.print(error.message());
                    case Outcome.Abandoned(var commandLine) -> errors.print(Messages.get("command.abandoned", commandLine));
                }
                if (interrupt) {
                    if (!(outcome instanceof Outcome.Abandoned)) {
                        errors.print(Messages.get("profile.cancelled"));
                    }
                    cancelled = command.text();
                    break;
                }
                out.flush();
                errors.prefix(null); // a handler's errors say where it was declared, not the line of the profile
                ended.accept(command.text(), outcome);
                if (session.exitRequest().isPresent()) {
                    return;
                }
            }
        } finally {
            errors.prefix(null);
            out.flush();
        }
        if (cancelled != null) {
            interrupted.accept(cancelled); // without the prefix of the line: a handler's errors say where it was declared
        }
    }
}
