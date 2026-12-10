package io.powerj.core.runtime;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import io.powerj.core.command.Help;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.command.ModuleLoader;
import io.powerj.core.command.NativeAccessPolicy;
import io.powerj.core.error.PjError;
import io.powerj.core.error.PjException;
import io.powerj.core.i18n.Messages;
import io.powerj.core.java.Applicable;
import io.powerj.core.java.PreviewGuard;
import io.powerj.core.lang.Ast.Statement;
import io.powerj.core.lang.Ast;
import io.powerj.core.lang.Connector;
import io.powerj.core.lang.Parser;
import io.powerj.core.lang.ParseContext;
import io.powerj.core.lang.SyntaxException;
import io.powerj.core.lang.RedirectedStream;
import io.powerj.core.nativeexec.CommandResolver;
import io.powerj.core.nativeexec.NativeCommands;
import io.powerj.core.nativeexec.NativeRun;

/**
 * Executes a line: statements chained by {@code ;}, {@code &&}, {@code ||} (FR-04c) or launched in the background
 * by {@code &} (FR-75), pipelines
 * {@code |}, built-in commands, cmdlets, native commands, expressions, assignments and redirections. Resolution order
 * of a command (FR-13): built-in command, cmdlet, program on the {@code PATH}; {@code ^name} forces the
 * program.
 */
public final class Interpreter implements CommandCatalog {

    /** The origin of a line typed at the prompt (FR-82: the {@code origin} of a handler). */
    public static final String PROMPT = "prompt";

    private final Session session;
    private final ShellIo io;
    private final Map<String, Builtin> builtins = new LinkedHashMap<>();
    private final CmdletRegistry registry;
    private final ModuleLoader modules;
    private final CommandResolution resolution;
    private final Evaluator evaluator;
    private final ErrorReporter reporter;
    private final PipelineExecutor executor;
    private final NativeRunner nativeRunner;
    private final PreviewMode preview;
    private final LineMeasuring perf;
    /** Who measures the line being executed. */
    private volatile ExecutionObserver observer = ExecutionObserver.NONE;
    /** Where the running line comes from, for the handlers that {@code on-event} declares (FR-82). */
    private volatile String origin = PROMPT;
    /** The text of the last line executed, given to the {@code exit} handlers; {@code null} before the first one. */
    private volatile String lastLine;
    /**
     * How a line failed, for the {@code err} handlers, with the number of that line: it is the last line's only if that
     * number is still the latest; {@code null} if no line failed while an {@code err} handler waited.
     */
    private final AtomicReference<LineFailure> failure = new AtomicReference<>();
    /**
     * The turn of the session (FR-82): a line with its handlers, or the {@code job-end} handlers, never both at once.
     * Fair: the handlers of a job that ends while a line runs come right after it, before the next line.
     */
    private final ReentrantLock turn = new ReentrantLock(true);
    /** Under whom the {@code job-end} handlers run: the shell's supervisor; {@code null}: in their thread, inline. */
    private volatile Supervisor jobEndSupervisor;
    /** Where the output of the {@code job-end} handlers goes, in one text; {@code null}: straight to {@link #io}. */
    private volatile Consumer<String> jobEndOutput;
    /** {@code true} while {@code job-end} handlers run. */
    private final AtomicBoolean jobEndRunning = new AtomicBoolean();
    private volatile boolean ending;
    /** The {@code cd} handlers that ran since {@link #startup()}, until {@link #started}; {@code null} otherwise. */
    private volatile Set<EventHandler> ranAtStartup;
    /** The thread of the {@code job-end} handlers, created when the first one is needed (FR-82). */
    private ExecutorService jobEnds;
    /** {@code true} once {@link #awaitJobEnds()} was called: a job that ends runs no handler. Guarded by {@code this}. */
    private boolean jobEndsClosed;

    /**
     * @param extraBuiltins built-in commands provided by the shell (e.g. {@code history})
     */
    public Interpreter(Session session, ShellIo io, Map<String, Builtin> extraBuiltins, CmdletRegistry registry) {
        this(session, io, extraBuiltins, registry, LineMeasuring.OFF);
    }

    /**
     * @param measuring the perf mode (FR-76), plugged in from outside; {@link LineMeasuring#OFF} for none
     */
    public Interpreter(Session session, ShellIo io, Map<String, Builtin> extraBuiltins, CmdletRegistry registry,
                       LineMeasuring measuring) {
        this(session, io, extraBuiltins, registry, new CommandResolver(), new NativeRunner(), measuring);
    }

    Interpreter(Session session, ShellIo io, Map<String, Builtin> extraBuiltins, CmdletRegistry registry,
                CommandResolver resolver, NativeRunner nativeRunner) {
        this(session, io, extraBuiltins, registry, resolver, nativeRunner, LineMeasuring.OFF);
    }

    private Interpreter(Session session, ShellIo io, Map<String, Builtin> extraBuiltins, CmdletRegistry registry,
                        CommandResolver resolver, NativeRunner nativeRunner, LineMeasuring measuring) {
        this.session = session;
        this.io = io;
        this.registry = registry;
        this.nativeRunner = nativeRunner;
        this.evaluator = new Evaluator(session, this::capture, this::subshell, this::parseContext);
        this.reporter = new ErrorReporter(session, io);
        this.perf = measuring;
        this.modules = new ModuleLoader(registry, Collections.unmodifiableSet(builtins.keySet()));
        // The order is the one of the overview printed by `help`; the shell's own commands come before `exit`.
        builtins.put("cd", Builtins::cd);
        builtins.put("pwd", Builtins::pwd);
        builtins.put("which", Builtins.which(this::resolution));
        // the session given, not this one: in a subshell, its imports (FR-83)
        builtins.put("help", (args, current) -> Help.run(args, registry, List.copyOf(builtins.keySet()), current.java()));
        builtins.put("import", Builtins::importClasses);
        builtins.put("mod-load", Builtins.modLoad(modules, io));
        builtins.put("mod-list", Builtins.modList(registry));
        builtins.put("jobs", (_, s) -> new ArrayList<>(s.jobs().list()));
        builtins.put(OnEvent.NAME, OnEvent.builtin(() -> origin, io.errors()));
        builtins.putAll(extraBuiltins);
        builtins.putIfAbsent("exit", Builtins::exit);
        this.resolution = new CommandResolution(builtins, registry, resolver);
        this.executor = new PipelineExecutor(session, io, resolution, nativeRunner, evaluator, reporter,
                () -> observer);
        this.preview = new PreviewMode(this::parseContext, executor, this::previewSettings);
        session.jobs().onEnd(this::jobEnded);
        session.onDirectoryChange(this::directoryChanged);
    }

    /**
     * The interpreter of a subshell {@code $( … )} (FR-83), on {@code child}, a copy of the session of {@code parent}. It
     * shares what does not change, the commands, the cmdlets and the output, and refuses {@code mod-load}: modules belong
     * to the whole shell. It does not register with the jobs, which keep one listener: the {@code job-end} handlers stay
     * those of the shell. The {@code cd} of the subshell runs the {@code cd} handlers that the subshell declared.
     */
    private Interpreter(Interpreter parent, Session child) {
        this.session = child;
        this.io = parent.io;
        this.registry = parent.registry;
        this.nativeRunner = parent.nativeRunner;
        this.evaluator = new Evaluator(child, this::capture, this::subshell, this::parseContext);
        this.reporter = new ErrorReporter(child, io);
        this.perf = LineMeasuring.OFF; // the line that holds the subshell is measured as a whole
        this.modules = parent.modules;
        this.origin = parent.origin;
        this.lastLine = parent.lastLine;
        builtins.putAll(parent.builtins);
        builtins.put("mod-load", (_, _) -> {
            throw new PjException(Messages.get("subshell.refused", "mod-load", Messages.get("subshell.modules")));
        });
        this.resolution = parent.resolution.withBuiltins(builtins);
        this.executor = new PipelineExecutor(child, io, resolution, nativeRunner, evaluator, reporter,
                () -> parent.observer);
        this.preview = parent.preview;
        child.onDirectoryChange(this::directoryChanged);
    }

    /**
     * How the {@code job-end} handlers run (FR-82). They wait for the {@linkplain #turn() turn}: they run when no line
     * does, at the prompt or between two lines of a script. Each runs under {@code supervisor}, the shell's, which Ctrl+C
     * reaches at the prompt; a Ctrl+C that stops one of them is then forgotten, so that it does not cancel the next line.
     * What they show goes to {@code output} in one text, since the user may be typing (the interactive shell prints it
     * above the line being typed), or to the outputs of the shell if {@code output} is {@code null}. Without this call
     * they run in their own thread ({@link Supervisor#inline}), and show on the outputs.
     */
    public void jobEnds(Supervisor supervisor, Consumer<String> output) {
        this.jobEndSupervisor = supervisor;
        this.jobEndOutput = output;
    }

    /** The turn of the session, held until {@link #close()}: given back once. */
    @FunctionalInterface
    public interface Turn extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Takes the turn of the session, waiting for it if need be, until {@link Turn#close()}. The shell holds it for each
     * line with its handlers, and the {@code job-end} handlers wait for it (FR-82): they never run while a line does, so
     * a {@code cd}, an {@code env --set} or an assignment of theirs never changes the session under a running line.
     * Reentrant: the thread that holds it may take it again.
     * <p>
     * {@code $prompt} (FR-79) and the preview (FR-66) do not take it: they are evaluated while the user types, and must
     * never wait for a handler. They may therefore read a directory or a variable that a {@code job-end} handler is
     * changing; they only read, and the next prompt sees the change whole.
     */
    public Turn turn() {
        turn.lock();
        return turn::unlock;
    }

    /**
     * The shell ends (FR-82): from now on, only the {@code exit} handlers run. The others are skipped, from the next one on,
     * those that wait for the turn ({@code job-end}) included; the loops of the shell stop after the line that runs, and
     * run no other line.
     */
    public void end() {
        ending = true;
    }

    /** {@code true} once {@link #end()} was called: the shell ends. */
    public boolean ending() {
        return ending;
    }

    /** {@code true} if another thread holds the turn: {@link #turn()} would wait for it. */
    public boolean turnTaken() {
        return turn.isLocked() && !turn.isHeldByCurrentThread();
    }

    /** As {@link #turn()}, waiting {@code timeout} at most: empty if the turn did not come by then. */
    public Optional<Turn> turn(Duration timeout) throws InterruptedException {
        return turn.tryLock(timeout.toNanos(), TimeUnit.NANOSECONDS) ? Optional.of(turn::unlock) : Optional.empty();
    }

    /** Consent asked before loading a module that uses native code (FR-77); none by default: it is not loaded. */
    public void nativeAccess(NativeAccessPolicy policy) {
        modules.nativeAccess(policy);
    }

    /**
     * Loads the third-party modules from the directory (at startup, §4.4), then prepares the configuration folder for the
     * cmdlets, the built-in ones and those of the modules, that have default files to put in it.
     *
     * @return warnings to display (invalid module, conflicting name)
     */
    public List<String> loadModules(Path dir) {
        List<String> warnings = new ArrayList<>();
        modules.loadAll(dir).forEach(result -> warnings.addAll(result.warnings()));
        // The built-in cmdlets and those of the modules just loaded, in the order they were registered.
        warnings.addAll(registry.initialize(session.configDirectory()));
        return warnings;
    }

    @Override
    public Session session() {
        return session;
    }

    public CmdletRegistry registry() {
        return registry;
    }

    /** Names of the built-in commands. */
    @Override
    public Set<String> builtinNames() {
        return resolution.builtinNames();
    }

    @Override
    public Collection<CmdletRegistry.Registered> cmdlets() {
        return registry.all();
    }

    @Override
    public Collection<CmdletRegistry.Registered> qualifiedCmdlets() {
        List<CmdletRegistry.Registered> all = new ArrayList<>(registry.all());
        all.addAll(registry.shadowed());
        return all;
    }

    @Override
    public Optional<CmdletRegistry.Registered> cmdlet(String name) {
        return resolution.cmdlet(name);
    }

    @Override
    public Resolved resolve(String name) {
        return resolution.resolve(name, session);
    }

    @Override
    public NativeCommands nativeCommands() {
        return resolution.nativeNames();
    }

    /** What a command name stands for (FR-13): the rule that execution, {@code which}, highlighting and completion share. */
    public CommandResolution resolution() {
        return resolution;
    }

    /** Java static names, and the commands whose cmdlet declares the short form {@code where size > 1mb}. */
    private ParseContext parseContext() {
        return new ParseContext(session.java()::isStaticReference, this::acceptsComparison);
    }

    /** {@code @CmdletInfo(comparison = true)} on the cmdlet the name runs (FR-13: a built-in command comes first). */
    private boolean acceptsComparison(String name) {
        return resolution.cmdlet(name).map(CmdletRegistry.Registered::comparison).orElse(false);
    }

    /** Resolves a command name as execution would (FR-13), without launching anything. */
    @Override
    public CommandKind commandKind(String name) {
        return resolution.kind(name, session);
    }

    /**
     * Non-interactive mode (FR-04d): the standard input lines feed the first stage that reads
     * objects, and native commands at the head of the pipeline read standard input directly.
     */
    public void useStandardInput(Iterator<String> lines) {
        executor.useStandardInput(lines);
    }

    /**
     * Executes the line. An error in a statement is displayed and counts as a failure (for
     * {@code &&} / {@code ||}); a syntax error prevents any execution.
     *
     * @throws InterruptedException if the line was cancelled by Ctrl+C
     */
    public void execute(String line) throws InterruptedException {
        execute(line, PROMPT);
    }

    /**
     * Executes the line as {@link #execute(String)} does.
     *
     * @param origin where the line comes from: {@link #PROMPT}, {@code profile.pj:3}, {@code deploy.pj:12}, {@code -c};
     *               a handler that it declares with {@code on-event} records it (FR-82)
     */
    public void execute(String line, String origin) throws InterruptedException {
        this.origin = origin;
        this.lastLine = line;
        long number = session.lines().begin(); // the line that Ctrl+C abandoned before this one is stale from now on
        session.lines().run(number, () -> {
            run(line, number);
            return null;
        });
    }

    private void run(String line, long number) throws InterruptedException {
        reporter.reset();
        long begin = System.nanoTime();
        Ast.Script script;
        try {
            script = Parser.parse(line, parseContext());
        } catch (SyntaxException e) {
            session.recordSuccess(false); // as in bash and PowerShell: a line that cannot be run has failed
            // a line that does not parse is an error to show, like any other; the shell shows where
            throw new PjException(PjError.of(e.getMessage()).at(e.offset()));
        }
        long parsed = System.nanoTime() - begin;
        LineMeasuring.Measurement measurement = perf.start(line, script, begin, parsed);
        observer = measurement.observer();
        boolean cancelled = false;
        try {
            // A block called in this line runs in this shell, even one that a subshell made and gave back (FR-83).
            Ran ran = ScopedValue.where(Evaluator.ACTIVE, evaluator).call(() -> runSteps(script.steps(), null));
            if (ran.failedUntested() && session.eventHandlers().has(ShellEvent.ERR)) {
                // A line that a second Ctrl+C abandoned, and that ends while a later one runs, does not overwrite what
                // the later one wrote: the failure of a line is replaced by a later line's only.
                var mine = new LineFailure(number, failureOf(line, ran.nativeBefore()));
                failure.accumulateAndGet(mine, (kept, written) -> kept == null || kept.line() < written.line() ? written : kept);
            }
        } catch (InterruptedException | CancellationException e) {
            cancelled = true;
            throw e;
        } finally {
            if (session.lines().isLatest(number)) {
                observer = ExecutionObserver.NONE; // not the one of the line that runs now, if this line was abandoned
            }
            measurement.finish(cancelled);
        }
    }

    /**
     * How the statements of a line or of a subshell ran.
     *
     * @param succeeded      the last statement that ran succeeded (or none ran)
     * @param failedUntested as bash's {@code ERR}: the last statement that ran failed, and no {@code &&} or {@code ||}
     *                       after it tested it; never after {@code exit}
     * @param nativeBefore   the native command run before that statement, to tell whether it ran one
     */
    private record Ran(boolean succeeded, boolean failedUntested, NativeRun nativeBefore) { }

    /**
     * Runs the statements chained by {@code ;}, {@code &&}, {@code ||} and {@code &} (FR-04c), until the end or an
     * {@code exit}. What they emit is displayed, or given to {@code collect} for a subshell (FR-83).
     *
     * @throws CancellationException on Ctrl+C, or for a line abandoned by a second Ctrl+C (#165)
     */
    private Ran runSteps(List<Ast.Step> steps, Consumer<Object> collect) throws InterruptedException {
        boolean succeeded = true;
        int last = -1; // the last step that ran
        NativeRun nativeBefore = null;
        for (int i = 0; i < steps.size(); i++) {
            Ast.Step step = steps.get(i);
            if (session.exitRequest().isPresent()) {
                return new Ran(succeeded, false, nativeBefore);
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException(); // Ctrl+C, or a line abandoned by a second Ctrl+C (#165)
            }
            boolean run = switch (step.connector()) {
                case ALWAYS -> true;
                case IF_SUCCESS -> succeeded;
                case IF_FAILURE -> !succeeded;
            };
            if (run) {
                nativeBefore = session.lastNative().orElse(null);
                reporter.statementStarts();
                succeeded = statement(step.statement(), collect);
                session.recordSuccess(succeeded);
                last = i;
            }
        }
        boolean untested = !succeeded && last >= 0
                && (last == steps.size() - 1 || steps.get(last + 1).connector() == Connector.ALWAYS);
        return new Ran(succeeded, untested && session.exitRequest().isEmpty(), nativeBefore);
    }

    /** The exit code of a command that SIGINT ended, 128 + 2, and that of a script that Ctrl+C stopped (FR-04d). */
    private static final int SIGINT_EXIT_CODE = 130;

    /**
     * A subshell {@code $( … )} (FR-83): runs its statements on a copy of this session, with an interpreter of its own,
     * and gives back what they emitted. What the copy changes is forgotten, except the history that {@code $last},
     * {@code $exit} and {@code $errors} read ({@link Session#takeHistory}).
     */
    private Evaluator.SubshellResult subshell(Ast.Script script) throws InterruptedException {
        Session child = session.child();
        try {
            return new Interpreter(this, child).runSubshell(script);
        } finally {
            session.takeHistory(child);
        }
    }

    /**
     * The statements of the subshell this interpreter is, in it: a block called there runs there
     * ({@link Evaluator#ACTIVE}). Its own {@code err} handlers run if its last statement failed untested; its own
     * {@code exit} handlers run when it ends, whatever the way, Ctrl+C included, as a {@code finally}.
     */
    private Evaluator.SubshellResult runSubshell(Ast.Script script) throws InterruptedException {
        return ScopedValue.where(Evaluator.ACTIVE, evaluator).call(() -> {
            List<Object> values = new ArrayList<>();
            Ran ran = null;
            boolean cancelled = false;
            try {
                ran = runSteps(script.steps(), values::add);
                if (ran.failedUntested() && session.eventHandlers().has(ShellEvent.ERR)) {
                    ErrorEvent event = failureOf(lastLine, ran.nativeBefore());
                    if (event != null) {
                        fire(event, io, Supervisor::inline);
                    }
                }
            } catch (InterruptedException | CancellationException e) {
                cancelled = true;
                throw e;
            } finally {
                if (session.eventHandlers().has(ShellEvent.EXIT)) {
                    subshellEnds(ran, cancelled);
                }
            }
            OptionalInt exit = session.exitRequest();
            return new Evaluator.SubshellResult(values, exit.isPresent() ? exit.getAsInt() == 0 : ran.succeeded());
        });
    }

    /**
     * Runs the {@code exit} handlers of the subshell that ends (FR-83), with its code: that of {@code exit n}; after
     * Ctrl+C, 130 with the signal {@code INT}, also when the terminal's SIGINT ended its native command first; otherwise the code of its last statement if it ran a native command, or
     * {@code 0} or {@code 1}. After Ctrl+C they run all the same: the interruption waits for them, as a {@code finally}.
     */
    private void subshellEnds(Ran ran, boolean cancelled) {
        boolean interrupted = Thread.interrupted(); // the handlers run before the cancellation goes on
        NativeRun after = session.lastNative().orElse(null);
        boolean ranNative = ran != null && after != null && after != ran.nativeBefore() && after.exitCode() != null;
        // Ctrl+C: the interruption came, or the terminal's SIGINT ended the native command first (128 + 2), as a line
        // counts it cancelled (Supervisor.interrupted)
        boolean signalled = cancelled || interrupted
                || ranNative && !ran.succeeded() && after.exitCode() == SIGINT_EXIT_CODE;
        int code;
        OptionalInt exit = session.exitRequest();
        if (exit.isPresent()) {
            code = exit.getAsInt();
        } else if (signalled || ran == null) {
            code = SIGINT_EXIT_CODE;
        } else {
            code = ranNative ? after.exitCode() : ran.succeeded() ? 0 : 1;
        }
        Throwable error = reporter.statementError().orElse(null);
        try {
            fire(ExitEvent.of(lastLine, code, error, signalled ? "INT" : null), io, Supervisor::inline);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }


    /**
     * Calls {@code block} without arguments, outside of any line typed (FR-79, the prompt {@code $prompt}): what it runs
     * is not recorded, so {@code $?}, {@code $exit}, {@code $last} and {@code $errors} stay those of the last line.
     *
     * @throws PjException           if the evaluation fails
     * @throws CancellationException if the calling thread is interrupted
     */
    public Object callDetached(Applicable block) {
        return detached(() -> block.apply(new Object[0]));
    }

    /**
     * Runs {@code body} outside of any line ({@link Lines#detached}), with the evaluator of this interpreter as the one
     * that runs blocks: a block made in a subshell and called by {@code $prompt} or by a handler of the shell runs in the
     * shell, as it does in a line (FR-83); a handler of a subshell runs in it.
     */
    private <T, X extends Throwable> T detached(ScopedValue.CallableOp<T, X> body) throws X {
        return session.lines().detached(() -> ScopedValue.where(Evaluator.ACTIVE, evaluator).call(body));
    }

    /** The text of the last line executed, or {@code null} if none was: the {@code line} of an {@link ExitEvent}. */
    public String lastLine() {
        return lastLine;
    }

    /**
     * The failure of the last statement of {@code line}: its blocking error, or the code of the native command it ran;
     * {@code null} if it failed with neither, through non-blocking errors only (an object that {@code where} skipped).
     */
    private ErrorEvent failureOf(String line, NativeRun nativeBefore) {
        Throwable error = reporter.statementError().orElse(null);
        NativeRun nativeAfter = session.lastNative().orElse(null);
        Integer code = nativeAfter != null && nativeAfter != nativeBefore && nativeAfter.exitCode() != null
                && nativeAfter.exitCode() != 0 ? nativeAfter.exitCode() : null;
        return error == null && code == null ? null : ErrorEvent.of(line, code, error);
    }

    /**
     * The {@code err} event of {@code line}, which has just run under the supervisor with {@code outcome} (FR-82), if it
     * failed: it did not parse, or {@code execute} failed before running it, or its last statement failed as bash's
     * {@code ERR} says. Empty if it succeeded, if Ctrl+C cancelled it (the {@code int} event), or if no {@code err} handler
     * waits.
     */
    public Optional<ErrorEvent> failure(String line, Outcome outcome) {
        if (!session.eventHandlers().has(ShellEvent.ERR)) {
            return Optional.empty();
        }
        return switch (outcome) {
            case Outcome.Success _ -> {
                LineFailure last = failure.get();
                yield last != null && session.lines().isLatest(last.line()) ? Optional.ofNullable(last.event())
                        : Optional.empty();
            }
            case Outcome.Failure(var error) ->
                    Optional.of(ErrorEvent.of(line, null, error.cause().orElseGet(() -> new PjException(error))));
            case Outcome.Cancelled _, Outcome.Abandoned _ -> Optional.empty();
        };
    }

    /**
     * Runs the handlers of the event (FR-82), the last declared first. Each runs under {@code supervisor}: Ctrl+C stops the
     * one that runs, and the next ones still run. They run outside of any line, as {@link #callDetached} does, so that
     * {@code $?}, {@code $exit}, {@code $last} and {@code $errors} stay those of the last line. The value of a handler is
     * displayed as the value of a line would be, and {@code null} shows nothing; an error is printed with the event, the
     * handler's name and its origin ({@code on-event exit tmp (prompt): …}), and does not stop the next handlers.
     * <p>
     * Without a handler for the event, nothing is created.
     */
    public void fire(Event event, Supervisor supervisor) {
        fire(event, io, supervisor::run);
    }

    /**
     * Runs the handlers of the event as {@link #fire(Event, Supervisor)} does, each with {@code runner}, and shows what
     * they give on {@code shown}. With {@link Supervisor#inline}, a Ctrl+C that stops a handler stops the line that runs
     * it too: the next handlers do not run.
     */
    private void fire(Event event, ShellIo shown, BiFunction<String, Supervisor.Task, Outcome> runner) {
        fire(event, shown, runner, session.eventHandlers().toRun(event));
    }

    /** As {@link #fire(Event, ShellIo, BiFunction)}, for these handlers of the event. */
    private void fire(Event event, ShellIo shown, BiFunction<String, Supervisor.Task, Outcome> runner,
                      List<EventHandler> handlers) {
        Set<EventHandler> ran = event instanceof CdEvent ? ranAtStartup : null;
        for (EventHandler handler : handlers) {
            if (ending && !(event instanceof ExitEvent)) {
                break; // the shell ends: only the exit handlers run now
            }
            if (ran != null) {
                ran.add(handler); // in the profile: it will not run again when the shell has started, even if it fails
            }
            String label = OnEvent.NAME + " " + handler.label(event);
            Outcome outcome = runner.apply(label, () -> {
                detached(() -> {
                    Object value = OnEvent.call(handler.action(), event);
                    if (value != null) {
                        try (var output = new StatementOutput(shown, Optional.empty(), ExecutionObserver.NONE)) {
                            output.accept(value);
                        }
                    }
                    return null;
                });
                return List.of();
            });
            String problem = switch (outcome) {
                case Outcome.Success _ -> null;
                // described outside of any line too: the original exception does not go to $errors
                case Outcome.Failure(var error) -> session.lines().detached(() -> reporter.describe(error));
                case Outcome.Cancelled() -> Messages.get("onEvent.cancelled");
                case Outcome.Abandoned _ -> Messages.get("onEvent.abandoned");
            };
            if (problem != null) {
                shown.errors().accept(Messages.get("onEvent.handlerFailed", label, problem));
            }
            if (Thread.currentThread().isInterrupted()) {
                break; // Ctrl+C stopped a handler that runs in the line (Supervisor.inline): the line stops
            }
        }
        shown.out().flush();
    }

    /**
     * The current directory changed (FR-04b): the {@code cd} handlers run at once, in the line, whoever changed it
     * ({@link Session#changeDirectory}): the next statement sees what they set ({@code cd proj && mvn package}). A change
     * made by a handler or by {@code $prompt}, which run outside of any line, runs none, nor one of a line abandoned.
     */
    private void directoryChanged(Path after, Path before) {
        if (session.eventHandlers().has(ShellEvent.CD) && !session.stale()) {
            fire(CdEvent.of(lastLine, after, before), io, Supervisor::inline);
        }
    }

    /**
     * The interactive shell starts (FR-82): until {@link #started}, the {@code cd} handlers that run, in the profile,
     * are remembered. A handler that failed or that Ctrl+C stopped has run; one replaced by a declaration of the same
     * name is a new handler, which has not.
     */
    public void startup() {
        ranAtStartup = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /**
     * The profile and the modules are loaded, the first prompt comes next: the {@code cd} handlers that have not run since
     * {@link #startup()} run now, for the directory where the shell starts, with {@code previous} and {@code line}
     * {@code null}, the last declared first, each under {@code supervisor}. On the first prompt, every {@code cd} handler
     * has run once for the current directory: the direnv of a terminal opened in a project. Then the shell forgets which
     * ran. Nothing runs if the profile called {@code exit}, or if {@link #startup()} was not called (a script, {@code -c}).
     */
    public void started(Supervisor supervisor) {
        Set<EventHandler> ran = ranAtStartup;
        ranAtStartup = null;
        if (ran == null || ending || session.exitRequest().isPresent() || !session.eventHandlers().has(ShellEvent.CD)) {
            return;
        }
        var event = CdEvent.of(null, session.currentDirectory(), null);
        List<EventHandler> waiting = session.eventHandlers().toRun(event).stream()
                .filter(handler -> !ran.contains(handler)).toList();
        fire(event, io, supervisor::run, waiting);
    }

    /**
     * A background job has ended (FR-75): the {@code job-end} handlers run as soon as no line runs (FR-82), one job after
     * the other, on a thread of their own, since the shell may be waiting for a line; see {@link #jobEnds}. If the
     * handlers of a job before still run, a message says that this job's wait for them. Once the shell ends by itself
     * ({@link #awaitJobEnds()}), or by a signal ({@link #end()}), a job that ends runs none.
     */
    private void jobEnded(Job job) {
        if (ending || !session.eventHandlers().has(ShellEvent.JOB_END)) {
            return;
        }
        if (jobEndRunning.get()) {
            show(Messages.get("onEvent.jobEndWaits", job.id()));
        }
        synchronized (this) { // with awaitJobEnds: a job is queued before it closes, or not at all
            if (jobEndsClosed) {
                return;
            }
            jobEnds().execute(() -> {
                if (ending) {
                    return; // a signal ends the shell: no need to wait for the turn, the handlers would be skipped
                }
                try (var _ = turn()) {
                    jobEndRunning.set(true);
                    runJobEnd(job);
                } finally {
                    jobEndRunning.set(false);
                    Thread.interrupted(); // a Ctrl+C that stopped an inline handler stops nothing else of this thread
                }
            });
        }
    }

    /**
     * The shell ends by itself (FR-82): the {@code job-end} handlers of the jobs that have already ended run now, before
     * the {@code exit} handlers; this returns once they have run. A job that ends from now on runs none. Called without
     * the {@linkplain #turn() turn}, which they wait for: each runs under the supervisor of {@link #jobEnds}, which Ctrl+C
     * reaches, and none has a time limit.
     */
    public void awaitJobEnds() {
        ExecutorService queue;
        synchronized (this) {
            jobEndsClosed = true;
            queue = jobEnds;
        }
        if (queue == null) {
            return; // no job-end handler ever ran
        }
        try {
            queue.submit(() -> { }).get(); // one thread, in order: the handlers queued before have run
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e); // an empty task does not fail
        }
    }

    private void runJobEnd(Job job) {
        Supervisor supervisor = jobEndSupervisor;
        BiFunction<String, Supervisor.Task, Outcome> runner = supervisor == null ? Supervisor::inline : supervisor::run;
        Consumer<String> output = jobEndOutput;
        if (output == null) {
            fire(JobEvent.of(job), io, runner);
        } else {
            var text = new StringWriter();
            var buffer = new PrintWriter(text);
            fire(JobEvent.of(job), new ShellIo(buffer, buffer::println, false, io.width(), ConsoleInput.NONE,
                    io.colors()), runner);
            String shown = text.toString().stripTrailing();
            if (!shown.isEmpty()) {
                output.accept(shown);
            }
        }
        if (supervisor != null) {
            supervisor.interrupted(); // a Ctrl+C at the prompt that stopped one of them does not cancel the next line
        }
    }

    /** A message of the {@code job-end} handlers, which comes while the user may type. */
    private void show(String message) {
        Consumer<String> output = jobEndOutput;
        if (output == null) {
            io.errors().accept(message);
        } else {
            output.accept(message);
        }
    }

    private synchronized ExecutorService jobEnds() {
        if (jobEnds == null) {
            jobEnds = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("powerj-job-end").daemon()
                    .stackSize(Supervisor.STACK_SIZE).factory());
        }
        return jobEnds;
    }

    /** Perf mode (FR-76): {@code true} while the lines executed are measured. */
    public boolean perfMode() {
        return perf.on();
    }

    public void perfMode(boolean on) {
        perf.on(on);
    }

    /** Told when the perf mode ends by itself after a line (FR-76, {@code POWERJ_PERF_AUTOEXIT}). */
    public void onPerfAutoExit(Runnable action) {
        perf.onAutoExit(action);
    }

    /** @param collect what a statement of a subshell emits goes there (FR-83); {@code null}: displayed */
    private boolean statement(Statement statement, Consumer<Object> collect) throws InterruptedException {
        Optional<NativeRunner.FileTarget> errTarget = Optional.empty();
        // The preview refuses these at the level of the line (PreviewMode.check); a subshell holds statements of its own,
        // which must be refused before a file is truncated or a job started (FR-66, FR-83).
        if (!statement.pipeline().redirects().isEmpty()) {
            PreviewGuard.deny(Messages.get("preview.off.redirection"));
        }
        if (statement.background()) {
            PreviewGuard.deny(Messages.get("preview.off.background"));
        }
        try {
            // `2>` is truncated here, once for the whole statement: a blocking error reported at the end appends to the file
            // instead of erasing the errors of the stages before it (R-05).
            errTarget = Redirections.truncatedOnce(
                    Redirections.target(statement.pipeline(), RedirectedStream.ERR, evaluator, session));
            Optional<NativeRunner.FileTarget> outTarget =
                    Redirections.target(statement.pipeline(), RedirectedStream.OUT, evaluator, session);
            var redirections = new Redirections(outTarget, errTarget);
            if (statement.background()) {
                return executor.background(statement.pipeline(), redirections);
            }
            if (statement.assignTo().isPresent()) {
                if (outTarget.isPresent()) {
                    throw new PjException(Messages.get("redirect.assignment"));
                }
                List<Object> values = new ArrayList<>();
                boolean succeeded = executor.execute(statement.pipeline(), values::add, true,
                        Redirections.errors(errTarget));
                session.setVariable(statement.assignTo().get(), Evaluator.single(values));
                return succeeded;
            }
            if (collect != null && outTarget.isEmpty()) {
                return executor.execute(statement.pipeline(), collect, true, redirections);
            }
            try (var output = new StatementOutput(io, outTarget, observer)) {
                return executor.execute(statement.pipeline(), output::accept, false, redirections);
            }
        } catch (PjException e) {
            reporter.blocking(e);
            reporter.report(reporter.describe(e.error()), errTarget);
            return false;
        }
    }

    /**
     * Preview mode (FR-66): evaluates the line as {@link #execute} would, but only with what changes nothing, and stops
     * after {@code limit} values. Nothing is displayed, no variable is set. Cancelled by interrupting the calling thread:
     * the values received so far are then returned, or {@link PreviewResult.TimedOut} if there are none. Each stage but
     * the last sends at most {@link PreviewSettings#stageLimit()} objects to the next one.
     *
     * @param width  width of the formatted lines ({@link PreviewResult.Values#lines()})
     * @param colors {@code true} if the lines may contain ANSI colors
     */
    public PreviewResult preview(String line, int limit, int width, boolean colors) {
        // a block made in a subshell runs in the shell here too, as in a line (FR-83)
        return ScopedValue.where(Evaluator.ACTIVE, evaluator).call(() -> preview.preview(line, limit, width, colors));
    }

    /** The settings of the preview mode (FR-66) as the environment of the session holds them now. */
    public PreviewSettings previewSettings() {
        return PreviewSettings.from(session.environment());
    }

    /** Sets the preview mode's settings in the environment of the session; the next preview uses them. */
    public void previewSettings(PreviewSettings settings) {
        settings.writeTo(session.environment());
    }

    /** {@code true} if the last executed line hit a blocking error (not just a failure). */
    public boolean hadBlockingError() {
        return reporter.hadBlocking();
    }

    /**
     * The first blocking error of the last line executed, as {@code $errors} keeps it (FR-53): the original Java exception,
     * otherwise the {@link PjException} of the message. Empty if the line hit none.
     */
    public Optional<Throwable> blockingError() {
        return reporter.blockingError();
    }

    /** Values of a parenthesized pipeline: {@code (ls).name}. */
    private List<Object> capture(Ast.Pipeline pipeline) throws InterruptedException {
        if (Redirections.target(pipeline, RedirectedStream.OUT, evaluator, session).isPresent()) {
            throw new PjException(Messages.get("redirect.subexpression"));
        }
        List<Object> values = new ArrayList<>();
        Optional<NativeRunner.FileTarget> errTarget =
                Redirections.target(pipeline, RedirectedStream.ERR, evaluator, session);
        executor.execute(pipeline, values::add, true, Redirections.errors(errTarget));
        return values;
    }

    /** How the line numbered {@code line} failed ({@code event}), or {@code null} if neither an error nor a code says how. */
    private record LineFailure(long line, ErrorEvent event) { }
}
