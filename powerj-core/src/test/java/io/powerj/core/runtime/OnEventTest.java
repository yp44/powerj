package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.fs.Host;

/**
 * {@code on-event} and its events {@code exit} and {@code int} (specification FR-82): declaring, listing, replacing,
 * removing, running.
 */
class OnEventTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private Session session;
    private Interpreter interpreter;

    @BeforeEach
    void setUp() {
        session = new Session(tmp, tmp, System.getenv()); // the PATH, for sh
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.of(List.of()));
    }

    private String run(String line) throws Exception {
        return run(line, Interpreter.PROMPT);
    }

    private String run(String line, String origin) throws Exception {
        out.getBuffer().setLength(0);
        errors.clear();
        interpreter.execute(line, origin);
        return out.toString();
    }

    private List<EventHandler> handlers() {
        return session.eventHandlers().list();
    }

    /** Runs the exit handlers of a shell that ends with {@code code}, and returns what they displayed. */
    private String exit(int code) {
        out.getBuffer().setLength(0);
        errors.clear();
        interpreter.fire(ExitEvent.of(interpreter.lastLine(), code, null, null), new Supervisor());
        return out.toString();
    }

    private static String lines(String... lines) {
        return String.join(System.lineSeparator(), lines) + System.lineSeparator();
    }

    @Test
    void aHandlerIsDeclaredWithItsEventItsBlockAndWhereItWasDeclared() throws Exception {
        run("on-event exit { \"bye\" }", "profile.pj:3");

        assertThat(errors).isEmpty();
        assertThat(handlers()).singleElement().satisfies(handler -> {
            assertThat(handler.id()).isEqualTo(1);
            assertThat(handler.event()).isEqualTo("exit");
            assertThat(handler.name()).isNull();
            assertThat(handler.action()).hasToString("{ \"bye\" }");
            assertThat(handler.origin()).isEqualTo("profile.pj:3");
        });
    }

    @Test
    void everyArgumentCanBeNamed() throws Exception {
        run("on-event --event exit --action { \"bye\" } --name tmp");

        assertThat(errors).isEmpty();
        assertThat(handlers()).singleElement().satisfies(handler -> {
            assertThat(handler.event()).isEqualTo("exit");
            assertThat(handler.name()).isEqualTo("tmp");
            assertThat(handler.origin()).isEqualTo("prompt");
        });
    }

    @Test
    void withoutArgumentsTheHandlersAreListedAsRecords() throws Exception {
        run("on-event exit { \"one\" }");
        run("on-event exit { \"two\" } --name second");

        String table = run("on-event");

        assertThat(table).contains("id", "event", "name", "action", "origin")
                .contains("{ \"one\" }", "{ \"two\" }", "second", "prompt");
        assertThat(run("(on-event)[1].id")).isEqualTo(lines("2"));
    }

    @Test
    void handlersAddUpAndRunTheLastDeclaredFirst() throws Exception {
        run("on-event exit { \"profile\" }");
        run("on-event exit { \"prompt\" }");

        assertThat(exit(0)).isEqualTo(lines("prompt", "profile"));
    }

    @Test
    void aNameReplacesTheHandlerOfThatNameKeepingItsIdAndItsPlace() throws Exception {
        run("on-event exit { \"tmp v1\" } --name tmp");
        run("on-event exit { \"other\" }");
        run("on-event exit { \"tmp v2\" } --name tmp");

        assertThat(handlers()).extracting(EventHandler::id).containsExactly(1, 2);
        assertThat(exit(0)).isEqualTo(lines("other", "tmp v2"));
    }

    @Test
    void theIdIsTheSmallestFreeNumberAsForTheJobs() throws Exception {
        run("on-event exit { 1 }");
        run("on-event exit { 2 }");
        run("on-event exit { 3 }");
        run("on-event --remove 2");
        run("on-event exit { 4 }");

        assertThat(handlers()).extracting(EventHandler::id).containsExactly(1, 3, 2);
    }

    @Test
    void removeTakesAnIdANameOrAnEvent() throws Exception {
        run("on-event exit { 1 } --name a");
        run("on-event exit { 2 } --name b");
        run("on-event exit { 3 }");

        run("on-event --remove 3");
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("a", "b");
        run("on-event --remove a");
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("b");
        run("on-event --remove exit");
        assertThat(handlers()).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    void aRemoveThatMatchesNothingIsAnError() throws Exception {
        run("on-event --remove 7");

        assertThat(errors).containsExactly("on-event: no handler matches \"7\" (an id, a name or an event)");
    }

    @Test
    void severalEventsAreSeparatedByCommas() throws Exception {
        run("on-event --event exit,exit --action { \"bye\" }");

        assertThat(handlers()).hasSize(1); // the same event twice is one handler
    }

    /** One handler per event, sharing the name; each runs for its own event only. */
    @Test
    void aHandlerOfSeveralEventsIsOneHandlerPerEvent() throws Exception {
        run("on-event --event exit,int --action { e -> e.name + \" \" + e.line } --name both");
        run("on-event int { \"int only\" }");
        run("$x = 1");
        out.getBuffer().setLength(0);

        interpreter.fire(InterruptEvent.of("Thread.sleep(60000)"), new Supervisor());

        assertThat(handlers()).extracting(EventHandler::event).containsExactly("exit", "int", "int");
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("both", "both", null);
        assertThat(out.toString()).isEqualTo(lines("int only", "int Thread.sleep(60000)"));
        assertThat(exit(0)).isEqualTo(lines("exit $x = 1"));
    }

    @Test
    void theRefusalsSayWhatIsExpected() throws Exception {
        run("on-event Exit { \"bye\" }");
        assertThat(errors).containsExactly("on-event: unknown event \"Exit\" (events: exit, int, err, cd, line-start, line-end, job-end)"); // case-sensitive, ADR 0012
        run("on-event exit \"bye\"");
        assertThat(errors).singleElement().asString().contains("must be a block", "on-event exit { \"bye\" }");
        run("on-event exit");
        assertThat(errors).singleElement().asString().contains("block to run is missing");
        run("on-event --name tmp");
        assertThat(errors).singleElement().asString().contains("an event is expected (exit, int, err, cd, line-start, line-end, job-end)");
        run("on-event exit { (a, b) -> a } ");
        assertThat(errors).singleElement().asString().contains("declares 2 parameters", "on-event exit { e -> … }");
        run("on-event exit { 1 } --name exit");
        assertThat(errors).containsExactly("on-event: \"exit\" is an event, it cannot name a handler");
        run("on-event exit { 1 } --name 12");
        assertThat(errors).singleElement().asString().contains("cannot be a number");
        run("on-event --remove 1 --name tmp");
        assertThat(errors).containsExactly("on-event: --remove takes no other argument");
        assertThat(handlers()).isEmpty();
    }

    @Test
    void theHandlerReceivesTheEventAsItsParameterOrAsDollarUnderscore() throws Exception {
        run("on-event exit { e -> e.name + \" \" + e.exitCode }");
        run("on-event exit { $_.name }");
        run("on-event exit { () -> \"nothing\" }");

        assertThat(exit(3)).isEqualTo(lines("nothing", "exit", "exit 3"));
    }

    @Test
    void theEventKeepsTheLastLineAndTheErrorThatStoppedAScript() throws Exception {
        run("on-event exit { e -> e.line }");
        run("$x = 1");
        out.getBuffer().setLength(0);
        var error = new IllegalStateException("stopped");

        interpreter.fire(ExitEvent.of(interpreter.lastLine(), 1, error, null), new Supervisor());

        assertThat(out.toString()).isEqualTo(lines("$x = 1"));
        assertThat(ExitEvent.of("l", 1, error, "TERM")).satisfies(event -> {
            assertThat(event.error()).isSameAs(error);
            assertThat(event.signal()).isEqualTo("TERM");
            assertThat(event.name()).isEqualTo("exit");
        });
    }

    @Test
    void anErrorInAHandlerIsPrintedWithItsLabelAndTheOthersStillRun() throws Exception {
        run("on-event exit { \"after\" }");
        run("on-event exit { \"abc\".charAt(10) } --name bad", "profile.pj:4");

        assertThat(exit(0)).isEqualTo(lines("after"));
        assertThat(errors).singleElement().asString().startsWith("on-event exit #2 (bad, profile.pj:4): ")
                .contains("out of bounds");
    }

    @Test
    void theHandlersRunOutsideOfAnyLineSoTheLastLineKeepsItsState() throws Exception {
        assumeFalse(Host.windows(), "sh");
        run("on-event exit { e -> \"abc\".charAt(10) }");
        run("on-event exit { (sh -c \"exit 5\") }");
        run("sh -c \"exit 3\"");
        List<Throwable> errorsBefore = session.recentErrors();

        exit(3);

        assertThat(session.variable("exit")).isEqualTo(3);
        assertThat(session.lastSucceeded()).isFalse();
        assertThat(session.recentErrors()).isEqualTo(errorsBefore);
    }

    @Test
    void exitInAHandlerRequestsTheExitCode() throws Exception {
        run("on-event exit { (exit 5) }");

        exit(0);

        assertThat(session.exitRequest()).hasValue(5);
    }

    @Test
    void withoutAHandlerNothingRunsAndNothingIsPrinted() {
        assertThat(session.eventHandlers().has(ShellEvent.EXIT)).isFalse();
        assertThat(exit(0)).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    void aBlockingErrorOfTheLastLineIsKeptForTheExitEvent() throws Exception {
        run("Files.readString(Path.of(\"absent\"))");

        assertThat(interpreter.hadBlockingError()).isTrue();
        assertThat(interpreter.blockingError()).get().isInstanceOf(java.nio.file.NoSuchFileException.class);
        run("1 + 1");
        assertThat(interpreter.blockingError()).isEmpty();
    }

    @Test
    void theBlockingErrorOfAnIntermediateStageIsKeptToo() throws Exception {
        run("[1, 2] | map { n -> n / 0 } | map { n -> n }");

        assertThat(interpreter.blockingError()).isPresent();
    }

    @Test
    void helpDescribesTheCommand() throws Exception {
        assertThat(run("help on-event")).contains("on-event — ", "--remove");
        assertThat(run("help")).contains("on-event");
    }
}
