package io.powerj.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOError;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.jline.reader.EndOfFileException;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.BuildInfo;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.runtime.Supervisor;

/**
 * The read loop alone, fed by a script of events instead of a line editor: a line, Ctrl+C, Ctrl+D, a terminal that fails.
 * What the loop does around them: the exit code, the error shown, what runs after each read, the signal handler.
 */
@Timeout(30)
class ReplLoopTest {

    private static final BuildInfo BUILD = new BuildInfo("0.2.0", Runtime.Version.parse("25"));

    @TempDir
    Path tmp;

    private final Deque<Function<String, String>> events = new ArrayDeque<>();
    private final List<String> prompts = new ArrayList<>();
    private int afterInput;

    private void line(String text) {
        events.add(_ -> text);
    }

    private void ctrlC() {
        events.add(_ -> {
            throw new UserInterruptException("");
        });
    }

    private void ctrlD() {
        events.add(_ -> {
            throw new EndOfFileException();
        });
    }

    private void terminalFails() {
        events.add(_ -> {
            throw new IOError(new IOException("the terminal is gone"));
        });
    }

    private Supervisor supervisor = new Supervisor();

    private Repl repl(TestTerminal screen) {
        Terminal terminal = screen.terminal();
        var out = terminal.writer();
        var errors = new ErrorPrinter(terminal, out);
        var session = new Session(tmp, tmp, Map.of("PATH", ""));
        var interpreter = new Interpreter(session, new ShellIo(out, errors::print, false, () -> 120), Map.of(),
                CmdletRegistry.discover());
        var prompt = new PromptRenderer(session, new ModeController(), terminal, false);
        LineEditor editor = text -> {
            prompts.add(text);
            return events.removeFirst().apply(text);
        };
        return new Repl(editor, terminal, supervisor, session, interpreter, prompt, errors, () -> afterInput++);
    }

    private int run() throws Exception {
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            int code = repl.run(BUILD);
            lastScreen = screen.screen();
            return code;
        }
    }

    private String lastScreen;

    @Test
    void theBannerThePromptAndTheExitCodeOfExit() throws Exception {
        line("exit 3");

        assertThat(run()).isEqualTo(3);

        assertThat(lastScreen).contains("PowerJ 0.2.0 (Java 25)");
        assertThat(prompts).containsExactly("PJ " + tmp.toAbsolutePath().normalize() + "> ");
    }

    @Test
    void anErrorIsShownAndTheLoopGoesOn() throws Exception {
        line("nosuchcommand");
        line("exit 2");

        assertThat(run()).isEqualTo(2);

        assertThat(lastScreen).contains("unknown command: nosuchcommand");
        assertThat(prompts).hasSize(2);
    }

    @Test
    void ctrlCDuringInputDropsTheLineAndTheLoopGoesOn() throws Exception {
        ctrlC();
        line("exit 5");

        assertThat(run()).isEqualTo(5);
    }

    /** A command abandoned by a second Ctrl+C keeps its thread: the prompt says so while it runs (FR-57, #173). */
    @Test
    void thePromptSaysHowManyAbandonedCommandsAreStillRunning() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        var stop = new java.util.concurrent.atomic.AtomicBoolean();
        var caller = Thread.ofVirtual().start(() -> supervisor.run("spin", () -> {
            started.countDown();
            while (!stop.get()) {
                Thread.onSpinWait();
            }
            return List.of();
        }));
        started.await();
        supervisor.cancel();
        supervisor.cancel();
        caller.join(10_000);
        line("exit 0");

        try {
            run();

            assertThat(lastScreen).contains("1 abandoned command(s) still running");
        } finally {
            stop.set(true);
        }
    }

    @Test
    void ctrlDEndsTheShellWithZero() throws Exception {
        line("1 + 1");
        ctrlD();

        assertThat(run()).isZero();

        assertThat(lastScreen).contains("2");
    }

    @Test
    void aTerminalThatFailsEndsTheShellWithOneInsteadOfThrowing() throws Exception {
        line("1 + 1");
        terminalFails();

        assertThat(run()).isEqualTo(1);
    }

    @Test
    void whatIsShownBelowTheLineIsStoppedAfterEachReadWhateverHappens() throws Exception {
        line("1 + 1");
        ctrlC();
        ctrlD();

        run();

        assertThat(afterInput).isEqualTo(3);
    }

    @Test
    void aHistoryReferenceThatWasNotExpandedIsAnError() throws Exception {
        line("!nothing");
        line("exit");

        run();

        assertThat(lastScreen).contains("history: no command matches !nothing");
    }

    /** FR-82: the exit handlers run when the loop ends, the last declared first, and keep the exit code. */
    @Test
    void theExitHandlersRunAfterExit() throws Exception {
        line("on-event exit { e -> \"bye \" + e.exitCode }");
        line("on-event exit { \"first\" }");
        line("exit 3");

        assertThat(run()).isEqualTo(3);

        assertThat(lastScreen).contains("first");
        assertThat(lastScreen.indexOf("first")).isLessThan(lastScreen.indexOf("bye 3"));
    }

    /** FR-82: Ctrl+D ends the shell too, and {@code exit n} in a handler sets the code, as in bash. */
    @Test
    void theExitHandlersRunAfterCtrlDAndMaySetTheCode() throws Exception {
        line("on-event exit { (exit 4) }");
        ctrlD();

        assertThat(run()).isEqualTo(4);
    }

    /** FR-82: the handlers run once, even if the shutdown hook comes after the loop. */
    @Test
    void theExitHandlersRunOnce() throws Exception {
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            line("on-event exit { \"once\" }");
            ctrlD();

            repl.run(BUILD);
            repl.exitHandlers().atShutdown("TERM");
            ExitHandlersTest.settle();

            assertThat(screen.screen().split("once", -1)).hasSize(2);
        }
    }

    @Test
    void theSignalHandlerThatWasThereIsPutBackWhenTheLoopEnds() throws Exception {
        try (var screen = new TestTerminal("")) {
            Terminal.SignalHandler mine = _ -> { };
            screen.terminal().handle(Terminal.Signal.INT, mine);
            ctrlD();

            repl(screen).run(BUILD);

            assertThat(screen.terminal().handle(Terminal.Signal.INT, Terminal.SignalHandler.SIG_DFL)).isSameAs(mine);
        }
    }
}
