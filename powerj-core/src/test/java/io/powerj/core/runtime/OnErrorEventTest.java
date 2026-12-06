package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.error.PjException;
import io.powerj.fs.Host;

/**
 * The event {@code err} of {@code on-event} (specification FR-82): which failure of a line counts, as bash's {@code ERR},
 * what the event holds, and {@code --type}.
 */
class OnErrorEventTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private final Supervisor supervisor = new Supervisor();
    private Session session;
    private Interpreter interpreter;

    @BeforeEach
    void setUp() {
        session = new Session(tmp, tmp, System.getenv()); // the PATH, for sh
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.of(List.of()));
    }

    private void declare(String line) throws Exception {
        interpreter.execute(line);
        assertThat(errors).as(line).isEmpty();
    }

    /** Runs {@code line} as the shell does, then its err handlers if it failed; returns the event, if there was one. */
    private Optional<ErrorEvent> line(String line) {
        out.getBuffer().setLength(0);
        errors.clear();
        Outcome outcome = supervisor.run(line, () -> {
            interpreter.execute(line);
            return List.of();
        });
        Optional<ErrorEvent> failed = interpreter.failure(line, outcome);
        failed.ifPresent(event -> interpreter.fire(event, supervisor));
        return failed;
    }

    private String output() {
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    private static void needsSh() {
        assumeFalse(Host.windows(), "sh");
    }

    @Test
    void aNativeCommandThatFailsGivesItsCodeAndTheHandlerSeesTheStateOfTheLine() throws Exception {
        needsSh();
        declare("on-event err { e -> \"failed \" + e.exitCode + \" \" + $exit + \" \" + $? } --name h1");

        var failed = line("sh -c \"exit 3\"");

        assertThat(failed).get().satisfies(event -> {
            assertThat(event.name()).isEqualTo("err");
            assertThat(event.line()).isEqualTo("sh -c \"exit 3\"");
            assertThat(event.exitCode()).isEqualTo(3);
            assertThat(event.error()).isNull();
        });
        assertThat(output()).isEqualTo("failed 3 3 false\n");
        assertThat(session.variable("exit")).isEqualTo(3); // detached: the line's, after the handler too
        assertThat(session.lastSucceeded()).isFalse();
    }

    /** As bash's ERR: the last statement that ran failed, and no {@code &&} or {@code ||} after it tested it. */
    @Test
    void onlyTheLastStatementCountsUnlessAConnectorTestedIt() throws Exception {
        needsSh();
        declare("on-event err { e -> e.exitCode } --name h2");

        assertThat(line("\"a\"; sh -c \"exit 2\"")).get().extracting(ErrorEvent::exitCode).isEqualTo(2);
        assertThat(line("sh -c \"exit 3\" || sh -c \"exit 4\"")).get().extracting(ErrorEvent::exitCode).isEqualTo(4);
        assertThat(line("\"a\" && sh -c \"exit 5\"")).get().extracting(ErrorEvent::exitCode).isEqualTo(5);
        assertThat(line("sh -c \"exit 3\" || \"fallback\"")).isEmpty();
        assertThat(line("sh -c \"exit 3\" && \"never\"")).isEmpty();
        assertThat(line("sh -c \"exit 3\"; \"ok\"")).isEmpty();
        assertThat(line("sh -c \"exit 3\" && \"never\"; sh -c \"exit 0\"")).isEmpty();
        assertThat(line("\"ok\"")).isEmpty();
    }

    @Test
    void aBlockingErrorGivesTheOriginalException() throws Exception {
        declare("on-event err { e -> e.error.getClass().simpleName + \" \" + e.exitCode } --name h3");

        var failed = line("Files.readString(Path.of(\"absent\"))");

        assertThat(failed).get().extracting(ErrorEvent::error).isInstanceOf(NoSuchFileException.class);
        assertThat(output()).isEqualTo("NoSuchFileException null\n");
    }

    /** The error of the statement that failed, not the first of the line. */
    @Test
    void theErrorIsThatOfTheLastStatement() throws Exception {
        declare("on-event err { e -> e.error.getClass().simpleName } --name h4");

        line("Files.readString(Path.of(\"absent\")); \"abc\".charAt(10)");

        assertThat(output()).isEqualTo("StringIndexOutOfBoundsException\n");
    }

    @Test
    void aLineThatDoesNotParseFails() throws Exception {
        declare("on-event err { e -> \"syntax: \" + e.error.getClass().simpleName } --name h5");

        var failed = line("1 +");

        assertThat(failed).get().extracting(ErrorEvent::error).isInstanceOf(PjException.class);
        assertThat(output()).isEqualTo("syntax: PjException\n");
    }

    @Test
    void aCancelledLineIsNotAFailure() throws Exception {
        declare("on-event err { \"err\" } --name h6");

        assertThat(interpreter.failure("x", new Outcome.Cancelled())).isEmpty();
        assertThat(interpreter.failure("x", new Outcome.Abandoned("x"))).isEmpty();
    }

    /** Without a handler, nothing is created: the line is not even examined. */
    @Test
    void withoutAHandlerThereIsNoEvent() throws Exception {
        declare("on-event exit { \"bye\" } --name h7");

        assertThat(line("Files.readString(Path.of(\"absent\"))")).isEmpty();
    }

    /** A handler that fails does not make the event happen again: handlers run outside of any line. */
    @Test
    void aHandlerThatFailsDoesNotRunTheHandlersAgain() throws Exception {
        declare("on-event err { \"ran\" } --name h8");
        declare("on-event err { \"abc\".charAt(10) } --name bad");

        line("Files.readString(Path.of(\"absent\"))");

        assertThat(output()).isEqualTo("ran\n");
        assertThat(errors).hasSize(2) // the error of the line, then that of the handler
                .last().asString().startsWith("on-event err bad (prompt): ");
    }

    @Test
    void typeKeepsTheErrorsOfItsClassesAndTheirSubclasses() throws Exception {
        needsSh();
        declare("on-event err --type IOException { \"io\" } --name h10");
        declare("on-event err --type IllegalStateException { \"state\" } --name h11");
        declare("on-event err --type java.util.concurrent.TimeoutException,StringIndexOutOfBoundsException { \"either\" } --name h12");

        line("Files.readString(Path.of(\"absent\"))"); // NoSuchFileException, an IOException
        assertThat(output()).isEqualTo("io\n");
        line("\"abc\".charAt(10)");
        assertThat(output()).isEqualTo("either\n");
        line("sh -c \"exit 3\""); // a code, no exception: no --type matches
        assertThat(output()).isEmpty();
        assertThat(session.eventHandlers().list()).extracting(handler -> String.valueOf(handler.type()))
                .containsExactly("IOException", "IllegalStateException", "TimeoutException, StringIndexOutOfBoundsException");
    }

    @Test
    void typeIsRefusedWithAMessage() throws Exception {
        interpreter.execute("on-event err --type Nope { 1 } --name h13");
        assertThat(errors).singleElement().asString().contains("--type: unknown class \"Nope\"");
        errors.clear();
        interpreter.execute("on-event err --type String { 1 } --name h14");
        assertThat(errors).containsExactly("on-event: --type: java.lang.String is not an exception (a Throwable)");
        errors.clear();
        interpreter.execute("on-event --event err,exit --type IOException --action { 1 } --name both");
        assertThat(errors).singleElement().asString().contains("--type is for the event err only");
        errors.clear();
        interpreter.execute("on-event --remove 1 --type IOException");
        assertThat(errors).containsExactly("on-event: --remove takes no other argument");
        assertThat(session.eventHandlers().list()).isEmpty();
    }
}
