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
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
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
        interpreter.jobEnds(supervisor, null); // as InteractiveShell does, without a line editor to print above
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
        line("on-event exit { e -> \"bye \" + e.exitCode } --name h1");
        line("on-event exit { \"first\" } --name h2");
        line("exit 3");

        assertThat(run()).isEqualTo(3);

        assertThat(lastScreen).contains("first");
        assertThat(lastScreen.indexOf("first")).isLessThan(lastScreen.indexOf("bye 3"));
    }

    /** FR-82: Ctrl+D ends the shell too, and {@code exit n} in a handler sets the code, as in bash. */
    @Test
    void theExitHandlersRunAfterCtrlDAndMaySetTheCode() throws Exception {
        line("on-event exit { (exit 4) } --name h3");
        ctrlD();

        assertThat(run()).isEqualTo(4);
    }

    /** FR-82: the handlers run once, even if the shutdown hook comes after the loop. */
    @Test
    void theExitHandlersRunOnce() throws Exception {
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            line("on-event exit { \"once\" } --name h4");
            ctrlD();

            repl.run(BUILD);
            repl.exitHandlers().atShutdown("TERM");
            ExitHandlersTest.settle();

            assertThat(screen.screen().split("once", -1)).hasSize(2);
        }
    }

    /** A line that writes {@code started}, then sleeps a minute: Ctrl+C is raised once it runs. */
    private String sleeper(Path started) {
        return "Files.writeString(Path.of(\"" + started.toString().replace('\\', '/') + "\"), \"\"); Thread.sleep(60000)";
    }

    /** Raises Ctrl+C in the terminal as soon as {@code started} exists, as the line editor does when the key is typed. */
    private static void ctrlCWhenStarted(Terminal terminal, Path started) {
        Thread.ofVirtual().start(() -> {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            terminal.raise(Terminal.Signal.INT);
        });
    }

    /** Review of #268: a job-end handler waits for the line that runs, then runs before the next prompt (FR-82). */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aJobEndHandlerRunsWhileTheShellWaitsForALineNeverDuringOne() throws Exception {
        line("on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name told");
        line("/bin/sleep 0.1 &"); // the session has no PATH
        line("\"line starts\"; Thread.sleep(1500); \"line ends\"");
        line("exit 0");

        assertThat(run()).isZero();

        int ends = lastScreen.indexOf("line ends");
        assertThat(ends).isPositive();
        assertThat(lastScreen.indexOf("job 1 ended")).isGreaterThan(ends);
    }

    /**
     * Second review of #268: a job that ends during the last line, Ctrl+D right after it, still runs its job-end handlers,
     * all of them, before the exit handlers (FR-82). The slow one runs first, so the shell ends while the other waits.
     */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aJobThatEndsDuringTheLastLineRunsItsHandlerBeforeTheExitHandlers() throws Exception {
        line("on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name told");
        line("on-event job-end { e -> Thread.sleep(500) } --name slow"); // the last declared runs first
        line("on-event exit { \"exit handlers\" } --name bye");
        line("/bin/sleep 0.1 &"); // the session has no PATH
        line("Thread.sleep(1500)");
        ctrlD();

        assertThat(run()).isZero();

        int ended = lastScreen.indexOf("job 1 ended");
        assertThat(ended).as(lastScreen).isPositive();
        assertThat(lastScreen.indexOf("exit handlers")).isGreaterThan(ended);
    }

    /** Ctrl+C while a line is typed stops a job-end handler that runs, and cancels no line (review of #268, FR-82). */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void ctrlCAtThePromptStopsAJobEndHandlerThatRuns() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event job-end { e -> var w = " + sleeper(started) + " } --name slow");
        line("/bin/sleep 0.1 &"); // the session has no PATH
        events.add(_ -> {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            throw new UserInterruptException(""); // Ctrl+C while the handler sleeps, the user being at the prompt
        });
        line("\"next line\"");
        line("exit 0");

        assertThat(run()).isZero();

        assertThat(lastScreen).contains("on-event job-end slow (prompt): interrupted", "next line")
                .doesNotContain("^C"); // the Ctrl+C that stopped the handler did not cancel the next line
        assertThat(lastScreen.indexOf("interrupted")).isLessThan(lastScreen.indexOf("next line"));
    }

    /** A line typed while a job-end handler runs waits for it and says so; Ctrl+C then stops the handler, not the line. */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aLineTypedWhileAJobEndHandlerRunsWaitsForIt() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event job-end { e -> var w = " + sleeper(started) + " } --name slow");
        line("/bin/sleep 0.1 &"); // the session has no PATH
        events.add(_ -> {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            return "\"next line\""; // typed while the handler sleeps
        });
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            Thread.ofVirtual().start(() -> { // Ctrl+C once the line says that it waits
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!screen.screen().contains("the line waits") && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                screen.terminal().raise(Terminal.Signal.INT);
            });

            assertThat(repl.run(BUILD)).isZero();

            String shown = screen.screen();
            assertThat(shown).contains("the line waits for the job-end handlers that run (Ctrl+C stops the one that runs)",
                    "on-event job-end slow (prompt): interrupted", "next line").doesNotContain("^C");
            assertThat(shown.indexOf("the line waits")).isLessThan(shown.indexOf("interrupted"));
            assertThat(shown.indexOf("interrupted")).isLessThan(shown.lastIndexOf("next line"));
        }
    }

    /**
     * Review of #268: a signal stops the line that runs; the loop ends without the handlers of the line, and the exit
     * handlers run once, from the hook.
     */
    @Test
    void aSignalStopsTheLineAndEndsTheLoopWithoutItsHandlers() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event int { \"int handler\" } --name h20");
        line("on-event line-end { e -> e.line.startsWith(\"Files.\") ? \"line-end of the sleeper\" : null } --name h21");
        line("on-event exit { e -> \"exit \" + e.signal } --name h22");
        line(sleeper(started));
        line("\"never\"");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            Thread.ofVirtual().start(() -> {
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                repl.exitHandlers().atShutdown("TERM"); // as the shutdown hook does after SIGTERM
            });

            repl.run(BUILD);

            String shown = screen.screen();
            assertThat(shown).contains("exit TERM")
                    .doesNotContain("^C", "int handler", "line-end of the sleeper", "interrupted", "never");
            assertThat(shown.split("exit TERM", -1)).hasSize(2);
            assertThat(events).as("no other line is read").hasSize(1);
        }
    }

    /**
     * Review of #268: a signal that comes while a line is typed ends the shell: the line does not run, nor waits for the
     * turn that the exit handlers hold.
     */
    @Test
    void aSignalWhileALineIsTypedEndsTheShellWithoutTheLine() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event exit { e -> var w = " + sleeper(started).replace("60000", "1000") + "; \"exit \" + e.signal }"
                + " --name h23");
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            events.add(_ -> {
                Thread.ofVirtual().start(() -> repl.exitHandlers().atShutdown("TERM")); // the hook
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                return "\"typed\""; // Enter while the exit handlers run
            });
            line("\"never\"");

            repl.run(BUILD);

            assertThat(screen.screen()).contains("exit TERM").doesNotContain("typed", "never", "the line waits");
        }
    }

    /** Review of #268: a line that waits for a job-end handler when a signal comes does not run, then the shell ends. */
    @Test
    @DisabledOnOs(OS.WINDOWS) // sleep
    void aLineThatWaitsForTheTurnWhenASignalComesDoesNotRun() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event job-end { e -> var w = " + sleeper(started) + " } --name slow");
        line("on-event exit { e -> \"exit \" + e.signal } --name h24");
        line("/bin/sleep 0.1 &"); // the session has no PATH
        events.add(_ -> {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            return "\"typed\""; // waits for the handler
        });
        line("\"never\"");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            Thread.ofVirtual().start(() -> { // the signal, once the line says that it waits
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!screen.screen().contains("the line waits") && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                repl.exitHandlers().atShutdown("TERM");
            });

            repl.run(BUILD);

            assertThat(screen.screen()).contains("the line waits", "exit TERM").doesNotContain("typed", "never");
        }
    }

    /** Review of #268: a signal stops the line of the profile that runs, and the profile, without the int handlers. */
    @Test
    void aSignalStopsTheProfileWithoutItsHandlers() throws Exception {
        Path started = tmp.resolve("started");
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.write(profile, List.of("on-event int { \"int handler\" } --name h25",
                "on-event exit { e -> \"exit \" + e.signal } --name h26", sleeper(started), "\"never\""));
        line("\"typed\"");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);
            Thread.ofVirtual().start(() -> {
                long deadline = System.nanoTime() + 20_000_000_000L;
                while (!java.nio.file.Files.exists(started) && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                repl.exitHandlers().atShutdown("TERM");
            });

            repl.run(BUILD);

            assertThat(screen.screen()).contains("exit TERM")
                    .doesNotContain("int handler", "never", "typed", "interrupted", "^C");
        }
    }

    /**
     * Review of #268: Ctrl+C during the line-start handlers cancels the line before it starts: it does not run; ^C, the int
     * handlers with the line, then the line-end handlers, cancelled, not succeeded, of no duration.
     */
    @Test
    void ctrlCDuringTheLineStartHandlersCancelsTheLineBeforeItStarts() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event int { e -> \"int for \" + e.line } --name h27");
        line("on-event line-end { e -> \"end \" + e.cancelled + \" \" + e.succeeded + \" \" + e.duration.isZero() }"
                + " --name h28");
        // sleeps on the line "LINE" + "RAN" only: the line exit 0 that follows runs at once
        line("on-event line-start { e -> var w = "
                + sleeper(started).replace("60000", "e.line.startsWith(\"\\\"LINE\") ? 60000 : 0") + " } --name h29");
        line("\"LINE\" + \"RAN\"");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            ctrlCWhenStarted(screen.terminal(), started);

            assertThat(repl.run(BUILD)).isZero();

            String shown = screen.screen();
            assertThat(shown).contains("on-event line-start h29 (prompt): interrupted", "^C",
                    "int for \"LINE\" + \"RAN\"", "end true false true").doesNotContain("LINERAN");
            assertThat(shown.indexOf("^C")).isLessThan(shown.indexOf("int for"));
            assertThat(shown.indexOf("int for")).isLessThan(shown.indexOf("end true false true"));
        }
    }

    /** Runs the shell with these lines as its profile, then {@code exit 0}; gives what it showed. */
    private String startWithProfile(String... profileLines) throws Exception {
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.write(profile, List.of(profileLines));
        line("exit 0");
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);
            repl.run(BUILD);
            return screen.screen();
        }
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    /** Amendment 2 of #265: before the first prompt, a cd handler runs once for the directory, without previous nor line. */
    @Test
    void aCdHandlerOfTheProfileRunsOnceBeforeTheFirstPrompt() throws Exception {
        String shown = startWithProfile(
                "on-event cd { e -> \"cd \" + e.directory.fileName + \" \" + e.previous + \" \" + e.line } --name where");

        assertThat(count(shown, "cd " + tmp.getFileName() + " null null")).isEqualTo(1);
    }

    /**
     * Amendment 2 of #265: a handler that a cd of the profile ran does not run again at startup; one declared after that
     * cd runs then, once. A handler replaced after it ran is a new handler: it runs at startup.
     */
    @Test
    void aHandlerThatTheProfileRanDoesNotRunAgainOneDeclaredAfterRunsOnce() throws Exception {
        java.nio.file.Files.createDirectories(tmp.resolve("sub"));

        String shown = startWithProfile(
                "on-event cd { e -> e.previous == null ? \"before at startup\" : \"before on cd\" } --name before",
                "on-event cd { \"old action\" } --name replaced",
                "cd sub",
                "on-event cd { e -> e.previous == null ? \"after at startup\" : \"after on cd\" } --name after",
                "on-event cd { e -> \"new action \" + e.previous } --name replaced");

        assertThat(count(shown, "before on cd")).isEqualTo(1);
        assertThat(count(shown, "before at startup")).isZero();
        assertThat(count(shown, "after at startup")).isEqualTo(1);
        assertThat(count(shown, "after on cd")).isZero();
        assertThat(count(shown, "old action")).isEqualTo(1);
        assertThat(count(shown, "new action null")).isEqualTo(1);
    }

    /** Amendment 2 of #265: a handler that failed in the profile has run: it does not run again, its error shows once. */
    @Test
    void aHandlerThatFailedInTheProfileDoesNotRunAgain() throws Exception {
        java.nio.file.Files.createDirectories(tmp.resolve("sub"));

        String shown = startWithProfile("on-event cd { 1 / 0 } --name fails", "cd sub");

        assertThat(count(shown, "on-event cd fails (profile.pj:1)")).isEqualTo(1);
    }

    /**
     * Amendment 2 of #265: at startup, the last declared runs first; one that fails is reported, the next ones run, and
     * the prompt comes.
     */
    @Test
    void atStartupTheLastDeclaredRunsFirstAndAFailureStopsNothing() throws Exception {
        String shown = startWithProfile("on-event cd { \"first declared\" } --name first",
                "on-event cd { 1 / 0 } --name fails", "on-event cd { \"last declared\" } --name last");

        assertThat(shown).contains("last declared", "on-event cd fails (profile.pj:2)", "first declared");
        assertThat(shown.indexOf("last declared")).isLessThan(shown.indexOf("on-event cd fails"));
        assertThat(shown.indexOf("on-event cd fails")).isLessThan(shown.indexOf("first declared"));
        assertThat(prompts).hasSize(1);
    }

    /** Amendment 2 of #265: after an exit of the profile, nothing runs: the shell ends. */
    @Test
    void nothingRunsAtStartupAfterAnExitOfTheProfile() throws Exception {
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.write(profile, List.of("on-event cd { \"ran\" } --name h", "exit 3"));
        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);

            assertThat(repl.run(BUILD)).isEqualTo(3);

            assertThat(screen.screen()).doesNotContain("ran");
        }
    }

    /** FR-82: Ctrl+C cancels the line, then the int handlers run, the last declared first, with the cancelled line. */
    @Test
    void ctrlCDuringALineRunsTheIntHandlersAfterTheCancellation() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event int { e -> \"cancelled: \" + e.line.length() } --name h5");
        line("on-event int { \"last declared\" } --name h6");
        line(sleeper(started));
        line("\"next line\"");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            ctrlCWhenStarted(screen.terminal(), started);

            assertThat(repl.run(BUILD)).isZero();

            String shown = screen.screen();
            assertThat(shown).contains("^C", "last declared", "cancelled: " + sleeper(started).length(), "next line");
            assertThat(shown.indexOf("^C")).isLessThan(shown.indexOf("last declared"));
            assertThat(shown.indexOf("last declared")).isLessThan(shown.indexOf("cancelled: "));
        }
    }

    /** FR-82: Ctrl+C while a line is typed only clears it; a line that ends by itself runs no int handler. */
    @Test
    void ctrlCDuringInputRunsNoIntHandler() throws Exception {
        line("on-event int { \"interrupted\" } --name h7");
        ctrlC();
        line("1 + 1");
        line("exit 0");

        run();

        assertThat(lastScreen).doesNotContain("interrupted");
    }

    /** FR-82: a Ctrl+C that came while nothing ran (while $prompt was computed) is not the next line's. */
    @Test
    void aCtrlCBeforeTheLineIsNotTheLines() throws Exception {
        try (var screen = new TestTerminal("")) {
            line("on-event int { \"interrupted\" } --name h8");
            events.add(_ -> {
                screen.terminal().raise(Terminal.Signal.INT); // the handler of the shell, while no line runs
                return "1 + 1";
            });
            line("exit 0");
            var repl = repl(screen);

            repl.run(BUILD);

            assertThat(screen.screen()).contains("2").doesNotContain("interrupted");
        }
    }

    /** FR-82: Ctrl+C stops the profile, then the int handlers that it declared before run, without its prefix. */
    @Test
    void ctrlCInTheProfileStopsItThenRunsTheIntHandlers() throws Exception {
        Path started = tmp.resolve("started");
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.writeString(profile, "$x = \"before\"\non-event int { \"cleaned \" + $x } --name h9\n" + sleeper(started)
                + "\n$x = \"after\"\n");
        line("\"x: \" + $x");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);
            ctrlCWhenStarted(screen.terminal(), started);

            repl.run(BUILD);

            String shown = screen.screen();
            assertThat(shown).contains("profile.pj:3: profile interrupted", "cleaned before", "x: before");
            assertThat(shown).doesNotContain("profile.pj:3: cleaned");
            assertThat(shown.indexOf("profile.pj:3: ")).isLessThan(shown.indexOf("cleaned before"));
        }
    }

    /** FR-82: after a line that failed, the err handlers run, after its error; a line that succeeds runs none. */
    @Test
    void theErrHandlersRunAfterTheErrorOfTheLine() throws Exception {
        line("on-event err { e -> \"failed: \" + e.error.getClass().simpleName } --name h10");
        line("Files.readString(Path.of(\"absent\"))");
        line("1 +");
        line("\"fine\"");
        line("exit 0");

        run();

        assertThat(lastScreen).contains("failed: NoSuchFileException", "failed: PjException", "fine");
        assertThat(lastScreen.indexOf("absent")).isLessThan(lastScreen.indexOf("failed: NoSuchFileException"));
        assertThat(lastScreen.split("failed: ", -1)).hasSize(3);
    }

    /** FR-82: a line of the profile that fails runs the err handlers too, without the prefix of the line. */
    @Test
    void aFailedLineOfTheProfileRunsTheErrHandlers() throws Exception {
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.writeString(profile, "on-event err { \"abc\".charAt(10) } --name bad\n"
                + "on-event err { e -> \"profile failed: \" + e.line } --name h11\nFiles.readString(Path.of(\"absent\"))\n$x = 1\n");
        line("$x");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);

            repl.run(BUILD);

            String shown = screen.screen();
            assertThat(shown).contains("profile.pj:3: ", "profile failed: Files.readString", "on-event err bad (profile.pj:1): ");
            assertThat(shown).doesNotContain("profile.pj:3: on-event");
        }
    }

    /** FR-82: an int handler that calls exit ends the shell, and its exit handlers run. */
    @Test
    void anIntHandlerThatCallsExitEndsTheShell() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event int { (exit 7) } --name h12");
        line("on-event exit { e -> \"bye \" + e.exitCode } --name h13");
        line(sleeper(started));
        line("\"never\"");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            ctrlCWhenStarted(screen.terminal(), started);

            assertThat(repl.run(BUILD)).isEqualTo(7);

            assertThat(screen.screen()).contains("bye 7").doesNotContain("never");
        }
    }

    /** FR-82: line-start before each line typed that is not blank, line-end after it and before the next prompt. */
    @Test
    void theLineHandlersRunAroundEachLineTyped() throws Exception {
        line("on-event line-start { e -> \"start: \" + e.line } --name h14");
        line("on-event line-end { e -> \"end: \" + e.line + \" \" + e.succeeded + \" \" + e.cancelled + \" \" + "
                + "(e.duration.toNanos() > 0) + \" \" + $? } --name end");
        line("40 + 2");
        line("   ");
        line("exit 0");

        assertThat(run()).isZero();

        assertThat(lastScreen).contains("start: 40 + 2", "42", "end: 40 + 2 true false true true");
        assertThat(lastScreen.indexOf("start: 40 + 2")).isLessThan(lastScreen.indexOf("42"));
        assertThat(lastScreen.indexOf("42")).isLessThan(lastScreen.indexOf("end: 40 + 2"));
        // the line that declares line-end, 40 + 2 and exit 0; not the blank line
        assertThat(lastScreen.split("start: ", -1)).hasSize(4);
        assertThat(lastScreen).contains("start: exit 0").doesNotContain("end: exit 0"); // the exit handlers come then
    }

    /** FR-82: after a line that failed, line-end comes after the err handlers, and the line did not succeed. */
    @Test
    void lineEndComesAfterTheErrHandlers() throws Exception {
        line("on-event err { \"err handler\" } --name h15");
        line("on-event line-end { e -> \"end \" + e.succeeded + \" \" + e.cancelled } --name h16");
        line("Files.readString(Path.of(\"absent\"))");
        line("exit 0");

        run();

        assertThat(lastScreen).contains("err handler", "end false false");
        assertThat(lastScreen.indexOf("err handler")).isLessThan(lastScreen.indexOf("end false"));
    }

    /** FR-82: after Ctrl+C, line-end comes after the int handlers, and the line was cancelled. */
    @Test
    void lineEndComesAfterTheIntHandlers() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event int { \"int handler\" } --name h17");
        line("on-event line-end { e -> \"end \" + e.succeeded + \" \" + e.cancelled } --name h18");
        line(sleeper(started));
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            ctrlCWhenStarted(screen.terminal(), started);

            repl.run(BUILD);

            String shown = screen.screen();
            assertThat(shown).contains("^C", "int handler", "end false true");
            assertThat(shown.indexOf("^C")).isLessThan(shown.indexOf("int handler"));
            assertThat(shown.indexOf("int handler")).isLessThan(shown.indexOf("end false true"));
        }
    }

    /** FR-82: a line-start handler that fails is reported, and the line runs all the same. */
    @Test
    void aLineStartHandlerThatFailsDoesNotPreventTheLine() throws Exception {
        line("on-event line-start { 1 / 0 } --name boom");
        line("40 + 2");
        line("exit 0");

        run();

        assertThat(lastScreen).contains("on-event line-start boom (prompt): ", "42");
        assertThat(lastScreen.indexOf("on-event line-start")).isLessThan(lastScreen.indexOf("42"));
    }

    /** FR-82: a line-start handler that calls exit ends the shell before the line: not even its syntax error shows. */
    @Test
    void aLineStartHandlerThatCallsExitEndsTheShellBeforeTheLine() throws Exception {
        line("on-event line-start { (exit 5) } --name h20");
        line("\"never\" +");

        assertThat(run()).isEqualTo(5);

        assertThat(lastScreen).doesNotContain("syntax");
    }

    /**
     * FR-82, decision 7: a line-end handler that does not end delays the prompt until Ctrl+C stops it; the next handler
     * still runs, then the prompt comes.
     */
    @Test
    void ctrlCStopsALineEndHandlerAndTheNextOneRuns() throws Exception {
        Path started = tmp.resolve("started");
        line("on-event line-end { \"next handler\" } --name h21");
        line("on-event line-end { var w = " + sleeper(started) + " } --name slow");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            ctrlCWhenStarted(screen.terminal(), started);

            assertThat(repl.run(BUILD)).isZero();

            String shown = screen.screen();
            assertThat(shown).contains("on-event line-end slow (prompt): interrupted");
            assertThat(shown.lastIndexOf("next handler")).isGreaterThan(shown.indexOf("on-event line-end slow"));
            assertThat(prompts).hasSize(3);
        }
    }

    /** FR-82: the lines of the profile run no line handler (decision 5); its cd runs the cd handlers. */
    @Test
    void theProfileRunsNoLineHandlerButItsCdRunsTheCdHandlers() throws Exception {
        java.nio.file.Files.createDirectories(tmp.resolve("sub"));
        Path profile = tmp.resolve("profile.pj");
        java.nio.file.Files.writeString(profile, "on-event line-start { e -> \"start: \" + e.line } --name h22\n"
                + "on-event line-end { e -> \"end: \" + e.line } --name h23\non-event cd { e -> \"in \" + e.directory.fileName } --name h24\n"
                + "cd sub\n\"profile line\"\n");
        line("\"typed\"");
        line("exit 0");

        try (var screen = new TestTerminal("")) {
            var repl = repl(screen);
            repl.useProfile(profile, true);

            repl.run(BUILD);

            String shown = screen.screen();
            assertThat(shown).contains("in sub", "profile line", "start: \"typed\"", "end: \"typed\"");
            assertThat(shown.split("start: ", -1)).hasSize(3); // "typed" and exit 0
            assertThat(shown.split("end: ", -1)).hasSize(2);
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
