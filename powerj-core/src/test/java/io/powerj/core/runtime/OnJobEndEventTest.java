package io.powerj.core.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.nativeexec.BackgroundLauncher;
import io.powerj.core.support.Waits;
import io.powerj.fs.Host;

/**
 * The event {@code job-end} of {@code on-event} (specification FR-82, FR-75): the handlers run as soon as a background
 * job ends and no line runs, without a line being typed, and what they show goes in one text to the shell, which prints
 * it above the line being typed. Real programs ({@code sleep}, {@code sh}): Unix only. The tests wait for the handler, they
 * do not measure how long it takes.
 */
@Timeout(30)
class OnJobEndEventTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new CopyOnWriteArrayList<>();
    private final List<Object> seen = new CopyOnWriteArrayList<>();
    private final CountDownLatch done = new CountDownLatch(1);
    private Session session;
    private Interpreter interpreter;

    @BeforeEach
    void setUp() {
        assumeFalse(Host.windows(), "Unix commands");
        assumeTrue(BackgroundLauncher.available(), "a system with the functions of posix_spawn in its libc");
        session = new Session(tmp, tmp, System.getenv()); // the PATH, for sleep and sh
        interpreter = new Interpreter(session, new ShellIo(new PrintWriter(out, true), errors::add, false), Map.of(),
                CmdletRegistry.of(List.of()));
        session.setVariable("seen", seen);
        session.setVariable("done", done);
    }

    @AfterEach
    void stopTheSleepers() {
        ProcessHandle.current().children().filter(p -> p.info().command().orElse("").endsWith("sleep"))
                .forEach(ProcessHandle::destroyForcibly);
    }

    private void run(String line) throws Exception {
        interpreter.execute(line);
    }

    @Test
    void theHandlerRunsWhenTheJobEndsWithTheJobAsItEnded() throws Exception {
        run("on-event job-end { e -> var a = $seen.add(e); $done.countDown() } --name h1");

        run("sh -c \"sleep 0.2; exit 3\" &");

        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue(); // no line was typed meanwhile
        assertThat(seen).singleElement().isInstanceOfSatisfying(JobEvent.class, event -> {
            assertThat(event.name()).isEqualTo("job-end");
            assertThat(event.line()).isEqualTo("sh -c \"sleep 0.2; exit 3\"");
            assertThat(event.job().id()).isEqualTo(1);
            assertThat(event.job().running()).isFalse();
            assertThat(event.job().exitCode()).isEqualTo(3);
        });
        assertThat(session.jobs().drainFinished()).singleElement().asString()
                .startsWith("[1] done sh -c \"sleep 0.2; exit 3\""); // the notice before the prompt stays
    }

    @Test
    void whatTheHandlersShowGoesInOneTextToTheAsynchronousOutput() throws Exception {
        BlockingQueue<String> above = new LinkedBlockingQueue<>();
        interpreter.jobEnds(null, above::add);
        run("on-event job-end --name boom { e -> 1 / 0 }");
        run("on-event job-end { e -> \"job \" + e.job.id + \" ended, exit \" + e.job.exitCode } --name h2");

        run("sleep 0.1 &");

        String text = above.poll(20, TimeUnit.SECONDS);
        assertThat(text).isNotNull().startsWith("job 1 ended, exit 0\non-event job-end boom (prompt): ")
                .doesNotEndWith("\n");
        assertThat(errors).isEmpty();
        assertThat(out.toString()).doesNotContain("ended");
    }

    @Test
    void aHandlerThatShowsNothingSendsNothing() throws Exception {
        List<String> above = new ArrayList<>();
        interpreter.jobEnds(null, above::add);
        run("on-event job-end { e -> $done.countDown() } --name h3");
        run("on-event job-end { e -> $seen.add(e) ? null : null } --name h4"); // runs first: the last declared first

        run("sleep 0.1 &");

        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        // the text is sent once the handlers have run: the next job's would come after it, on the same thread
        var second = new CountDownLatch(1);
        session.setVariable("done", second);
        run("sleep 0.1 &");
        assertThat(second.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(above).isEmpty();
        assertThat(seen).hasSize(2);
    }

    /** Review of #268: a handler never runs while a line does, so it never changes the session under it. */
    @Test
    void theHandlersWaitForTheLineThatRunsToEnd() throws Exception {
        run("on-event job-end { e -> var a = $seen.add(e.job.id); $done.countDown() } --name seen");
        run("sleep 0.1 &");

        assertThat(interpreter.turnTaken()).isFalse();
        try (var _ = interpreter.turn()) { // as the shell holds it while a line runs
            assertThat(interpreter.turnTaken()).as("the thread that holds it does not wait for it").isFalse();
            Waits.until("the job has ended", () -> !session.jobs().anyRunning());
            assertThat(done.await(500, TimeUnit.MILLISECONDS)).as("the handler waits for the turn").isFalse();
            assertThat(seen).isEmpty();
        }

        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(seen).containsExactly(1);
    }

    /** Review of #268: Ctrl+C at the prompt stops a handler that never ends, and the next jobs are handled again. */
    @Test
    void ctrlCStopsAHandlerThatRunsAndTheTurnComesBack() throws Exception {
        var supervisor = new Supervisor();
        BlockingQueue<String> above = new LinkedBlockingQueue<>();
        interpreter.jobEnds(supervisor, above::add);
        var starts = new AtomicInteger();
        session.setVariable("starts", starts);
        run("on-event job-end { e -> var a = $starts.incrementAndGet(); Thread.sleep(60000) } --name slow");
        run("sleep 0.1 &");
        Waits.until("the handler of job 1 runs", () -> starts.get() == 1);
        assertThat(interpreter.turnTaken()).as("a line typed now would wait for it").isTrue();

        run("sleep 0.1 &"); // ends while the handler of job 1 still runs
        assertThat(above.poll(20, TimeUnit.SECONDS)).isEqualTo("on-event: job 2 has ended; its job-end handlers wait "
                + "for those that still run (Ctrl+C at the prompt stops the one that runs)");
        supervisor.cancel(); // Ctrl+C at the prompt
        assertThat(above.poll(20, TimeUnit.SECONDS)).isEqualTo("on-event job-end slow (prompt): interrupted");

        Waits.until("the handler of job 2 runs", () -> starts.get() == 2);
        supervisor.cancel();
        assertThat(above.poll(20, TimeUnit.SECONDS)).isEqualTo("on-event job-end slow (prompt): interrupted");
        assertThat(interpreter.turn(Duration.ofSeconds(20))).as("the turn is given back")
                .hasValueSatisfying(Interpreter.Turn::close);
        Waits.until("the handlers are over", () -> supervisor.abandonedRunning() == 0);
        assertThat(supervisor.interrupted()).as("the Ctrl+C that stopped them does not cancel the next line").isFalse();
    }

    /** Review of #268: once the shell ends, a job that ends runs no handler, and says nothing. */
    @Test
    void onceTheShellEndsAJobThatEndsRunsNoHandlerAndSaysNothing() throws Exception {
        var supervisor = new Supervisor();
        BlockingQueue<String> above = new LinkedBlockingQueue<>();
        interpreter.jobEnds(supervisor, above::add);
        var starts = new AtomicInteger();
        session.setVariable("starts", starts);
        run("on-event job-end { e -> var a = $starts.incrementAndGet(); Thread.sleep(60000) } --name slow");
        run("sleep 0.1 &");
        Waits.until("the handler of job 1 runs", () -> starts.get() == 1);

        interpreter.end(); // a signal ends the shell
        run("sleep 0.1 &");
        Waits.until("job 2 has ended", () -> !session.jobs().anyRunning());
        supervisor.cancel(); // the hook stops the handler that runs

        assertThat(above.poll(20, TimeUnit.SECONDS)).isEqualTo("on-event job-end slow (prompt): interrupted");
        assertThat(interpreter.turn(Duration.ofSeconds(20))).hasValueSatisfying(Interpreter.Turn::close);
        assertThat(above.poll(300, TimeUnit.MILLISECONDS)).isNull();
        assertThat(starts).hasValue(1);
    }

    /**
     * Second review of #268: once the shell ends by itself ({@code awaitJobEnds}, before the exit handlers), a job that ends
     * runs no handler, and says nothing.
     */
    @Test
    void afterAwaitJobEndsAJobThatEndsRunsNoHandler() throws Exception {
        BlockingQueue<String> above = new LinkedBlockingQueue<>();
        interpreter.jobEnds(new Supervisor(), above::add);
        run("on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name told");

        interpreter.awaitJobEnds(); // nothing queued: it returns at once
        run("sleep 0.1 &");
        Waits.until("job 1 has ended", () -> !session.jobs().anyRunning());

        assertThat(above.poll(500, TimeUnit.MILLISECONDS)).isNull();
        assertThat(out.toString()).doesNotContain("ended");
        assertThat(errors).isEmpty();
    }

    /** One listener per session: the last interpreter built runs the handlers, once (review of #268). */
    @Test
    void theLastInterpreterBuiltOnTheSessionRunsTheHandlersOnce() throws Exception {
        BlockingQueue<String> first = new LinkedBlockingQueue<>();
        interpreter.jobEnds(null, first::add);
        var last = new Interpreter(session, new ShellIo(new PrintWriter(new StringWriter(), true), errors::add, false),
                Map.of(), CmdletRegistry.of(List.of()));
        BlockingQueue<String> second = new LinkedBlockingQueue<>();
        last.jobEnds(null, second::add);
        run("on-event job-end { e -> \"job \" + e.job.id } --name told");

        run("sleep 0.1 &");
        assertThat(second.poll(20, TimeUnit.SECONDS)).isEqualTo("job 1");
        run("sleep 0.1 &");
        assertThat(second.poll(20, TimeUnit.SECONDS)).isEqualTo("job 2");

        assertThat(first).isEmpty();
        assertThat(second).isEmpty();
    }

    @Test
    void withoutAnAsynchronousOutputItGoesToTheOutputsOfTheShell() throws Exception {
        run("on-event job-end { e -> $done.countDown() } --name h5");
        run("on-event job-end { e -> \"job \" + e.job.id + \" ended\" } --name h6");

        run("sleep 0.1 &");

        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(out.toString()).contains("job 1 ended" + System.lineSeparator());
    }
}
