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

    private static List<String> events(EventHandler handler) {
        return handler.events().names();
    }

    @Test
    void aHandlerIsDeclaredWithItsEventItsBlockItsNameAndWhereItWasDeclared() throws Exception {
        run("on-event exit { \"bye\" } --name bye", "profile.pj:3");

        assertThat(errors).isEmpty();
        assertThat(handlers()).singleElement().satisfies(handler -> {
            assertThat(handler.name()).isEqualTo("bye");
            assertThat(events(handler)).containsExactly("exit");
            assertThat(handler.type()).isNull();
            assertThat(handler.action()).hasToString("{ \"bye\" }");
            assertThat(handler.origin()).isEqualTo("profile.pj:3");
        });
    }

    @Test
    void everyArgumentCanBeNamed() throws Exception {
        run("on-event --event exit --action { \"bye\" } --name tmp");

        assertThat(errors).isEmpty();
        assertThat(handlers()).singleElement().satisfies(handler -> {
            assertThat(events(handler)).containsExactly("exit");
            assertThat(handler.name()).isEqualTo("tmp");
            assertThat(handler.origin()).isEqualTo("prompt");
        });
    }

    @Test
    void withoutArgumentsTheHandlersAreListedAsRecords() throws Exception {
        run("on-event exit { \"one\" } --name first");
        run("on-event --event exit,int --action { \"two\" } --name second");
        run("on-event int { \"three\" } --name third");

        String table = run("on-event");

        assertThat(table).contains("name", "events", "type", "action", "origin").doesNotContain("id")
                .contains("{ \"one\" }", "{ \"two\" }", "second", "exit, int", "prompt");
        assertThat(run("(on-event)[1].name")).isEqualTo(lines("second"));
        assertThat(run("(on-event)[1].events")).isEqualTo(lines("exit, int"));
        // what `on-event | where { $_.events.contains("exit") }` tests for each handler
        assertThat(run("(on-event)[1].events.contains(\"exit\")")).isEqualTo(lines("true"));
        assertThat(run("(on-event)[2].events.contains(\"exit\")")).isEqualTo(lines("false"));
        assertThat(run("(on-event)[2].events.contains(\"nothing\")")).isEqualTo(lines("false"));
    }

    @Test
    void handlersAddUpAndRunTheLastDeclaredFirst() throws Exception {
        run("on-event exit { \"profile\" } --name profile");
        run("on-event exit { \"prompt\" } --name prompt");

        assertThat(exit(0)).isEqualTo(lines("prompt", "profile"));
    }

    @Test
    void aNameIsUniqueTheSameNameReplacesTheHandlerKeepingItsPlace() throws Exception {
        run("on-event exit { \"tmp v1\" } --name tmp", "profile.pj:3");
        run("on-event exit { \"other\" } --name other");
        run("on-event --event exit,int --action { \"tmp v2\" } --name tmp");

        assertThat(errors).isEmpty();
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("tmp", "other");
        assertThat(handlers().getFirst()).satisfies(handler -> {
            assertThat(events(handler)).containsExactly("exit", "int");
            assertThat(handler.action()).hasToString("{ \"tmp v2\" }");
            assertThat(handler.origin()).isEqualTo("prompt");
        });
        assertThat(exit(0)).isEqualTo(lines("other", "tmp v2"));
    }

    /** Amendment 1 of #265: the new declaration replaces the events too, and {@code --type}. */
    @Test
    void aReplacementTakesTheNewEventsAndType() throws Exception {
        run("on-event --event exit,int --action { \"bye\" } --name bye");
        run("on-event --event exit --action { \"bye\" } --name bye");
        run("on-event err --type IOException { e -> 1 } --name io");
        run("on-event err { e -> 2 } --name io");

        assertThat(handlers()).extracting(OnEventTest::events)
                .containsExactly(List.of("exit"), List.of("err"));
        assertThat(handlers().get(1).type()).isNull();
        assertThat(session.eventHandlers().has(ShellEvent.INT)).isFalse();
    }

    @Test
    void aReplacementIsSilentUnlessTheVariableAsksForAWarning() throws Exception {
        run("on-event exit { 1 } --name cleanup", "profile.pj:3");
        for (String silent : new String[] {"false", "0", " ", null}) {
            if (silent == null) {
                session.environment().remove(OnEvent.WARN_REPLACE_VARIABLE);
            } else {
                session.environment().put(OnEvent.WARN_REPLACE_VARIABLE, silent);
            }
            run("on-event exit { 2 } --name cleanup", "profile.pj:3");
            assertThat(errors).as(String.valueOf(silent)).isEmpty();
        }

        for (String loud : new String[] {"true", "1"}) {
            session.environment().put(OnEvent.WARN_REPLACE_VARIABLE, loud); // read at each declaration
            run("on-event exit { 3 } --name cleanup");
            assertThat(errors).containsExactly(
                    "on-event: the handler cleanup (" + (loud.equals("true") ? "profile.pj:3" : "prompt")
                            + ") is replaced (prompt)");
            assertThat(session.lastSucceeded()).isTrue(); // a warning, not an error
            assertThat(handlers()).singleElement().extracting(EventHandler::action).hasToString("{ 3 }");
        }
        run("on-event exit { 4 } --name new"); // a new name replaces nothing
        assertThat(errors).isEmpty();
    }

    @Test
    void anotherValueOfTheVariableIsAnErrorAndDeclaresNothing() throws Exception {
        session.environment().put(OnEvent.WARN_REPLACE_VARIABLE, "yes");

        run("on-event exit { 1 } --name cleanup");

        assertThat(errors).containsExactly(
                "on-event: the variable POWERJ_ON_EVENT_WARN_REPLACE must be true, false, 1 or 0, not \"yes\"");
        assertThat(handlers()).isEmpty();
    }

    @Test
    void removeTakesNamesSeparatedByCommas() throws Exception {
        run("on-event exit { 1 } --name a");
        run("on-event exit { 2 } --name b");
        run("on-event int { 3 } --name c");

        run("on-event --remove a,c");

        assertThat(errors).isEmpty();
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("b");
    }

    /** A name may be an event's: {@code --remove} reads names only, so {@code exit} is that handler, not the event. */
    @Test
    void aNameMayBeAnEventsAndRemoveThenRemovesThatHandlerOnly() throws Exception {
        run("on-event exit { 1 } --name exit");
        run("on-event exit { 2 } --name other");

        run("on-event --remove exit");

        assertThat(errors).isEmpty();
        assertThat(handlers()).extracting(EventHandler::name).containsExactly("other");
    }

    @Test
    void removingANameThatNoHandlerHasIsNotAnError() throws Exception {
        run("on-event exit { 1 } --name tmp");

        run("on-event --remove absent,tmp");

        assertThat(errors).isEmpty();
        assertThat(session.lastSucceeded()).isTrue();
        assertThat(handlers()).isEmpty();
    }

    @Test
    void severalEventsAreSeparatedByCommas() throws Exception {
        run("on-event --event exit,exit --action { \"bye\" } --name bye");

        assertThat(handlers()).singleElement().extracting(OnEventTest::events).isEqualTo(List.of("exit"));
    }

    /** One handler for several events: it runs for each of them, and for no other. */
    @Test
    void aHandlerOfSeveralEventsIsOneHandler() throws Exception {
        run("on-event --event exit,int --action { e -> e.name + \" \" + e.line } --name both");
        run("on-event int { \"int only\" } --name int-only");
        run("$x = 1");
        out.getBuffer().setLength(0);

        interpreter.fire(InterruptEvent.of("Thread.sleep(60000)"), new Supervisor());

        assertThat(handlers()).extracting(OnEventTest::events)
                .containsExactly(List.of("exit", "int"), List.of("int"));
        assertThat(out.toString()).isEqualTo(lines("int only", "int Thread.sleep(60000)"));
        assertThat(exit(0)).isEqualTo(lines("exit $x = 1"));
    }

    @Test
    void theRefusalsSayWhatIsExpected() throws Exception {
        run("on-event Exit { \"bye\" } --name bye");
        assertThat(errors).containsExactly("on-event: unknown event \"Exit\" (events: exit, int, err, cd, line-start, line-end, job-end)"); // case-sensitive, ADR 0012
        run("on-event exit \"bye\" --name bye");
        assertThat(errors).singleElement().asString().contains("must be a block", "on-event exit { \"bye\" }");
        run("on-event exit System.out::println --name bye"); // a method reference: nothing checks what it receives
        assertThat(errors).singleElement().asString().contains("must be a block");
        run("on-event exit --name bye");
        assertThat(errors).singleElement().asString().contains("block to run is missing");
        run("on-event --name tmp");
        assertThat(errors).singleElement().asString().contains("an event is expected (exit, int, err, cd, line-start, line-end, job-end)");
        run("on-event exit { (a, b) -> a } --name bye");
        assertThat(errors).singleElement().asString().contains("declares 2 parameters", "on-event exit { e -> … }");
        run("on-event --remove 1 --name tmp");
        assertThat(errors).containsExactly("on-event: --remove takes no other argument");
        assertThat(handlers()).isEmpty();
    }

    @Test
    void everyHandlerHasAName() throws Exception {
        run("on-event exit { \"bye\" }");

        assertThat(errors).containsExactly(
                "on-event: a handler needs a name, to replace or remove it later, e.g. on-event exit { … } --name cleanup");
        assertThat(handlers()).isEmpty();
    }

    @Test
    void aNameIsALetterThenLettersDigitsUnderscoresOrDashes() throws Exception {
        for (String valid : new String[] {"a", "tmp", "build-dir", "Build_2", "exit", "line-end"}) {
            run("on-event exit { 1 } --name " + valid);
            assertThat(errors).as(valid).isEmpty();
        }
        assertThat(handlers()).extracting(EventHandler::name)
                .containsExactly("a", "tmp", "build-dir", "Build_2", "exit", "line-end");
        run("on-event --remove Tmp");
        assertThat(handlers()).as("case-sensitive, ADR 0012").extracting(EventHandler::name).contains("tmp");

        for (String invalid : new String[] {"1x", "\"a b\"", "_x", "\"é\"", "a.b", "12"}) {
            run("on-event exit { 1 } --name " + invalid);
            assertThat(errors).as(invalid).singleElement().asString().startsWith("on-event: invalid handler name");
            run("on-event --remove tmp," + invalid);
            assertThat(errors).as(invalid).singleElement().asString().startsWith("on-event: invalid handler name");
        }
        run("on-event exit { 1 } --name \"\"");
        assertThat(errors).containsExactly("on-event: --name needs a name");
        assertThat(handlers()).hasSize(6);
    }

    @Test
    void theHandlerReceivesTheEventAsItsParameterOrAsDollarUnderscore() throws Exception {
        run("on-event exit { e -> e.name + \" \" + e.exitCode } --name a");
        run("on-event exit { $_.name } --name b");
        run("on-event exit { () -> \"nothing\" } --name c");

        assertThat(exit(3)).isEqualTo(lines("nothing", "exit", "exit 3"));
    }

    @Test
    void theEventKeepsTheLastLineAndTheErrorThatStoppedAScript() throws Exception {
        run("on-event exit { e -> e.line } --name line");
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
        run("on-event exit { \"after\" } --name after");
        run("on-event exit { \"abc\".charAt(10) } --name bad", "profile.pj:4");

        assertThat(exit(0)).isEqualTo(lines("after"));
        assertThat(errors).singleElement().asString().startsWith("on-event exit bad (profile.pj:4): ")
                .contains("out of bounds");
    }

    @Test
    void theHandlersRunOutsideOfAnyLineSoTheLastLineKeepsItsState() throws Exception {
        assumeFalse(Host.windows(), "sh");
        run("on-event exit { e -> \"abc\".charAt(10) } --name fails");
        run("on-event exit { (sh -c \"exit 5\") } --name native");
        run("sh -c \"exit 3\"");
        List<Throwable> errorsBefore = session.recentErrors();

        exit(3);

        assertThat(session.variable("exit")).isEqualTo(3);
        assertThat(session.lastSucceeded()).isFalse();
        assertThat(session.recentErrors()).isEqualTo(errorsBefore);
    }

    @Test
    void exitInAHandlerRequestsTheExitCode() throws Exception {
        run("on-event exit { (exit 5) } --name five");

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
        assertThat(run("help on-event")).contains("on-event — ", "--name <name>", "--remove <name>[,<name>…]",
                "the exit handlers have POWERJ_EXIT_TIMEOUT_MS milliseconds to finish: 3000 by default, 30000 at most",
                "on-event cd { e -> e.previous == null ? null : \"now in \" + e.directory.fileName } --name where");
        assertThat(run("help")).contains("on-event");
    }
}
