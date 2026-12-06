package io.powerj.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-82: a script that receives {@code SIGTERM} runs its {@code exit} handlers before it ends, and still ends with the code
 * of the signal (143); {@code SIGINT}, Ctrl+C, cancels its line, then runs its {@code int} handlers and goes on, or stops it
 * with 130 if it has none. The shell runs in a child JVM (this module sees every other module on the class path), started
 * as the launcher starts it ({@code io.powerj.shell.Main}); {@link Process#destroy()} sends it {@code SIGTERM}, {@code kill}
 * the other signals.
 */
@DisabledOnOs(value = OS.WINDOWS, disabledReason = "SIGTERM is a Unix signal, and kill a Unix program")
@Timeout(120)
class ExitSignalTest {

    @TempDir
    Path tmp;

    /** @param children the processes that the shell had started when the signal came */
    private record Ended(int exitCode, String output, List<ProcessHandle> children) { }

    /** Starts the script, waits until it says it is ready, sends it {@code SIGTERM} and waits for its end. */
    private Ended terminate(String script) throws IOException, InterruptedException {
        return signal("TERM", "-c", script + "; Files.writeString(Path.of(\"ready\"), \"\"); Thread.sleep(60000)");
    }

    /** Runs the lines as the file {@code script.pj}, sends it the signal once it is ready, and waits for its end. */
    private Ended signalFile(String signal, String... lines) throws IOException, InterruptedException {
        Files.write(tmp.resolve("script.pj"), List.of(lines));
        return signal(signal, "script.pj");
    }

    /** Starts the shell, waits until it writes the file {@code ready}, sends it the signal and waits for its end. */
    private Ended signal(String signal, String... arguments) throws IOException, InterruptedException {
        String javaBin = ProcessHandle.current().info().command().orElse("java");
        Path ready = tmp.resolve("ready");
        var command = new ArrayList<>(List.of(javaBin, "-cp", System.getProperty("java.class.path"),
                "-Dpowerj.language=en", "--enable-native-access=ALL-UNNAMED", "io.powerj.shell.Main"));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command)
                .directory(tmp.toFile()).redirectErrorStream(true)
                .redirectInput(Files.createFile(tmp.resolve("empty")).toFile())
                .redirectOutput(tmp.resolve("output").toFile()); // destroy() closes the streams of the process
        builder.environment().put("POWERJ_HOME", tmp.resolve("home").toString()); // not the user's
        Process process = builder.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!Files.exists(ready) && process.isAlive() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(process.isAlive()).as("the shell ended before the signal: %s", output()).isTrue();
        List<ProcessHandle> children = process.descendants().toList();
        if (signal.equals("TERM")) {
            process.destroy();
        } else {
            assertThat(new ProcessBuilder("kill", "-" + signal, Long.toString(process.pid())).start().waitFor()).isZero();
        }
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("the shell did not end: " + output());
        }
        return new Ended(process.exitValue(), output(), children);
    }

    private String output() throws IOException {
        return Files.readString(tmp.resolve("output"), StandardCharsets.UTF_8).lines()
                .filter(text -> !text.startsWith("Picked up ")) // JAVA_TOOL_OPTIONS of the machine, not ours
                .collect(Collectors.joining("\n"));
    }

    @Test
    void theExitHandlersRunBeforeTheShellEndsWithTheCodeOfTheSignal() throws Exception {
        Ended ended = terminate("on-event exit { e -> \"cleanup \" + e.signal + \" \" + e.exitCode } --name h1");

        assertThat(ended.output()).contains("cleanup TERM 143");
        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(143);
    }

    @Test
    void withoutAHandlerTheShellStillEndsWith143() throws Exception {
        Ended ended = terminate("$x = 1");

        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(143);
    }

    /**
     * Review of #268: SIGTERM stops the line that runs before the exit handlers, as Ctrl+C would: its native command is
     * killed (FR-57), not left behind when the JVM ends, and the next line does not run.
     */
    @Test
    void sigTermKillsTheNativeCommandOfTheLineBeforeTheHandlers() throws Exception {
        Ended ended = signalFile("TERM", "on-event exit { e -> \"cleanup \" + e.exitCode } --name h4",
                "sh -c \"touch ready; exec sleep 60\"", "\"never\"");

        assertThat(ended.output()).contains("cleanup 143").doesNotContain("never");
        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(143);
        assertThat(ended.children()).as("the sleep that the line started").isNotEmpty();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (ended.children().stream().anyMatch(ProcessHandle::isAlive) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(ended.children()).as("no command of the line is left behind").noneMatch(ProcessHandle::isAlive);
    }

    private static final String SLEEPER = "Files.writeString(Path.of(\"ready\"), \"\"); Thread.sleep(60000)";

    /**
     * A process that ignores {@code SIGINT} gives it to its children ignored, and the shell keeps ignoring it: a command
     * started in the background by a shell without job control. Linux tells it in {@code /proc}; elsewhere it is not.
     */
    private static boolean sigIntIgnored() throws IOException {
        Path status = Path.of("/proc/self/status");
        if (!Files.exists(status)) {
            return false;
        }
        return Files.readAllLines(status).stream().filter(line -> line.startsWith("SigIgn:"))
                .anyMatch(line -> (Long.parseLong(line.substring("SigIgn:".length()).strip(), 16) & 2) != 0);
    }

    /** FR-82, open question 1: as bash, the int handlers run, then the script goes on with its next line. */
    @Test
    void sigIntCancelsTheLineThenTheIntHandlersRunAndTheScriptGoesOn() throws Exception {
        assumeFalse(sigIntIgnored(), "SIGINT is ignored by this process, and so by the shell it starts");

        Ended ended = signalFile("INT", "on-event int { e -> \"int \" + e.line.endsWith(\"sleep(60000)\") } --name h2", SLEEPER,
                "\"next\"");

        assertThat(ended.output()).contains("int true", "next");
        assertThat(ended.exitCode()).as(ended.output()).isZero();
    }

    /** FR-82: without an int handler, Ctrl+C stops the script with 130 after its exit handlers. */
    @Test
    void sigIntWithoutAnIntHandlerStopsTheScriptWith130() throws Exception {
        assumeFalse(sigIntIgnored(), "SIGINT is ignored by this process, and so by the shell it starts");

        Ended ended = signalFile("INT", "on-event exit { e -> \"cleanup \" + e.signal + \" \" + e.exitCode } --name h3", SLEEPER,
                "\"never\"");

        assertThat(ended.output()).contains("cleanup INT 130").doesNotContain("never");
        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(130);
    }
}
