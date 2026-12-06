package io.powerj.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-82: a script that receives {@code SIGTERM} runs its {@code exit} handlers before it ends, and still ends with the code
 * of the signal (143). The shell runs in a child JVM (this module sees every other module on the class path), started as
 * the launcher starts it ({@code io.powerj.shell.Main}); {@link Process#destroy()} sends it {@code SIGTERM}.
 */
@DisabledOnOs(value = OS.WINDOWS, disabledReason = "SIGTERM is a Unix signal")
@Timeout(120)
class ExitSignalTest {

    @TempDir
    Path tmp;

    private record Ended(int exitCode, String output) { }

    /** Starts the script, waits until it says it is ready, sends it {@code SIGTERM} and waits for its end. */
    private Ended terminate(String script) throws IOException, InterruptedException {
        String javaBin = ProcessHandle.current().info().command().orElse("java");
        Path ready = tmp.resolve("ready");
        var builder = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"), "-Dpowerj.language=en",
                "--enable-native-access=ALL-UNNAMED", "io.powerj.shell.Main", "-c",
                script + "; Files.writeString(Path.of(\"ready\"), \"\"); Thread.sleep(60000)")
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
        process.destroy(); // SIGTERM
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("the shell did not end: " + output());
        }
        return new Ended(process.exitValue(), output());
    }

    private String output() throws IOException {
        return Files.readString(tmp.resolve("output"), StandardCharsets.UTF_8).lines()
                .filter(text -> !text.startsWith("Picked up ")) // JAVA_TOOL_OPTIONS of the machine, not ours
                .collect(Collectors.joining("\n"));
    }

    @Test
    void theExitHandlersRunBeforeTheShellEndsWithTheCodeOfTheSignal() throws Exception {
        Ended ended = terminate("on-event exit { e -> \"cleanup \" + e.signal + \" \" + e.exitCode }");

        assertThat(ended.output()).contains("cleanup TERM 143");
        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(143);
    }

    @Test
    void withoutAHandlerTheShellStillEndsWith143() throws Exception {
        Ended ended = terminate("$x = 1");

        assertThat(ended.exitCode()).as(ended.output()).isEqualTo(143);
    }
}
