package io.powerj.core.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;

/** Tab after {@code on-event} (FR-82): its options, the events, and the fields of the event in the block. */
class OnEventCompletionTest {

    @TempDir
    Path tmp;

    private Interpreter interpreter;
    private Completions completions;

    @BeforeEach
    void setUp() {
        var session = new Session(tmp, tmp, Map.of("PATH", ""));
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(new StringWriter()), _ -> { }, false),
                Map.of(), CmdletRegistry.of(List.of()));
        completions = new Completions(interpreter);
    }

    private List<String> after(String line) {
        return completions.complete(line, line.length()).candidates().stream()
                .map(Completions.Candidate::value).toList();
    }

    private static final String[] EVENTS = {"exit", "int", "err", "cd", "line-start", "line-end", "job-end"};

    @Test
    void theOptionsAreOfferedOnceEach() {
        assertThat(after("on-event --")).containsExactlyInAnyOrder("--event", "--action", "--name", "--remove", "--type");
        assertThat(after("on-event exit { 1 } --name tmp --")).doesNotContain("--name").contains("--remove");
    }

    @Test
    void theEventsAreOfferedAsTheFirstArgumentAndAfterEvent() {
        assertThat(after("on-event ")).containsExactly(EVENTS);
        assertThat(after("on-event --event ")).containsExactly(EVENTS);
        assertThat(after("on-event --name tmp ")).containsExactly(EVENTS);
        assertThat(after("on-event --type IOException ")).containsExactly(EVENTS);
        assertThat(after("on-event --event exit,")).containsExactly("exit,exit", "exit,int", "exit,err", "exit,cd",
                "exit,line-start", "exit,line-end", "exit,job-end");
        assertThat(after("on-event --name ")).isEmpty();
        assertThat(after("on-event exit ")).isEmpty();
    }

    @Test
    void removeOffersTheNamesOfTheHandlersOnlyAndAfterACommaThoseNotWrittenYet() throws Exception {
        assertThat(after("on-event --remove ")).isEmpty(); // no event: --remove takes names only
        interpreter.execute("on-event exit { 1 } --name tmp");
        interpreter.execute("on-event --event exit,int --action { 2 } --name exit");

        assertThat(after("on-event --remove ")).containsExactly("tmp", "exit");
        assertThat(after("on-event --remove tmp,")).containsExactly("tmp,exit");
        assertThat(after("on-event --remove tmp,exit,")).isEmpty();
    }

    @Test
    void theParameterOfTheBlockIsTheEventOfTheCommand() {
        assertThat(after("on-event exit { e -> e.")).contains("exitCode", "error", "signal", "line", "name");
        assertThat(after("on-event --event exit --action { e -> e.")).contains("exitCode");
        assertThat(after("on-event exit { $_.")).contains("exitCode", "signal");
        assertThat(after("on-event int { e -> e.")).contains("line", "name").doesNotContain("exitCode");
        assertThat(after("on-event err { e -> e.")).contains("error", "exitCode", "line", "name");
        assertThat(after("on-event err --type IOException { e -> e.")).contains("error", "exitCode");
        assertThat(after("on-event cd { e -> e.")).contains("directory", "line", "name", "previous")
                .doesNotContain("error");
        assertThat(after("on-event line-start { e -> e.")).contains("line", "name").doesNotContain("duration");
        assertThat(after("on-event line-end { e -> e.")).contains("cancelled", "duration", "line", "name", "succeeded");
        assertThat(after("on-event job-end { e -> e.")).contains("job", "line", "name");
        assertThat(after("on-event job-end { e -> e.job.")).contains("exitCode", "id", "pid", "command", "start");
    }

    @Test
    void severalEventsGiveTheFieldsThatAllHave() {
        assertThat(after("on-event --event exit,exit --action { e -> e.")).contains("exitCode");
        // the interface that both records implement: its methods, which e.line and e.name read on the record received
        assertThat(after("on-event --event exit,int --action { e -> e.")).contains("line()", "name()")
                .doesNotContain("exitCode");
        assertThat(io.powerj.core.runtime.OnEvent.eventType(List.of("--event", "exit,nothing"))).isNull();
        assertThat(io.powerj.core.runtime.OnEvent.eventType(List.of("--name", "exit"))).isNull();
    }
}
