package io.powerj.core.runtime;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.BiConsumer;

import io.powerj.api.perf.PerfReport;
import io.powerj.core.java.JavaClasses;
import io.powerj.core.nativeexec.NativeRun;
import io.powerj.fs.Host;

/**
 * State of a shell session. It is what the interpreter, the cmdlets and the shell hold on to, and it is made of
 * {@link SessionState} (directories and environment), {@link Variables} (what the user defines),
 * {@link ShellStatistics} (what happened: last command, recent errors, measured lines), the Java classes, the jobs, the
 * handlers of {@code on-event} and the exit request.
 * The command thread changes it while the stages of a pipeline, a background job or the completion read it; each part
 * says how it is guarded (review C-13).
 */
public final class Session {

    private final SessionState state;
    private final Variables variables;
    private final ShellStatistics statistics;
    private final Lines lines;
    private final JavaClasses java;
    private final Jobs jobs;
    private final EventHandlers eventHandlers = new EventHandlers();
    private final boolean subshell;
    private volatile Integer exitRequest;
    private volatile BiConsumer<Path, Path> directoryChanged = (_, _) -> { };

    /**
     * @param home             user home directory, used for {@code ~} when the environment has neither
     *                         {@code HOME} nor {@code USERPROFILE}
     * @param currentDirectory initial current directory
     * @param environment      initial environment (copied)
     */
    public Session(Path home, Path currentDirectory, Map<String, String> environment) {
        this(new SessionState(home, currentDirectory, environment), new Variables(), new ShellStatistics(), new Lines(),
                new JavaClasses(), new Jobs(), false);
    }

    private Session(SessionState state, Variables variables, ShellStatistics statistics, Lines lines, JavaClasses java,
                    Jobs jobs, boolean subshell) {
        this.state = state;
        this.variables = variables;
        this.statistics = statistics;
        this.lines = lines;
        this.java = java;
        this.jobs = jobs;
        this.subshell = subshell;
    }

    /**
     * The session of a subshell {@code $( … )} (FR-83): a copy of this one, whose changes are not seen here. It copies the
     * directories, the environment, the variables (the map, not the objects they hold), the imports and the outcome of the
     * last command; it starts without {@code on-event} handlers and without an exit request. It shares the jobs, which
     * belong to the shell, and the {@link Lines}: a subshell runs inside a line of this session, and its writes are kept
     * or ignored as those of that line are.
     */
    Session child() {
        return new Session(state.copy(), variables.copy(), statistics.copy(), lines, java.copy(), jobs, true);
    }

    /** {@code true} for the session of a subshell ({@link #child()}). */
    public boolean subshell() {
        return subshell;
    }

    /**
     * Takes what a subshell made of this session's history: the last native command it ran ({@code $last},
     * {@code $exit}), if it ran one, and the errors it kept for {@code $errors}, in their order.
     */
    void takeHistory(Session child) {
        child.lastNative().filter(run -> lastNative().orElse(null) != run).ifPresent(this::recordNative);
        List<Throwable> known = recentErrors();
        List<Throwable> fresh = new ArrayList<>();
        for (Throwable error : child.recentErrors()) { // the most recent first
            if (known.stream().anyMatch(old -> old == error)) {
                break;
            }
            fresh.add(error);
        }
        fresh.reversed().forEach(this::recordError);
    }

    /** Home directory, designated by {@code ~} (FR-62): {@code HOME}, else {@code USERPROFILE}, else the startup one. */
    public Path home() {
        return state.home();
    }

    /** Tilde expansion of an unquoted word (FR-62): {@code ~} and {@code ~/x}; any other word is unchanged. */
    public String expandTilde(String word) {
        return state.expandTilde(word);
    }

    /**
     * Tilde expansion (FR-62) before a session exists, with the rules of {@link #expandTilde(String)}: the home is
     * {@code HOME}, else {@code USERPROFILE}, else {@code startupHome}. Used for the start-up directory ({@code --cd}).
     */
    public static String expandTilde(String word, Map<String, String> environment, Path startupHome) {
        return SessionState.expandTilde(word, Host.home(environment, startupHome.toAbsolutePath().normalize()));
    }

    public Path currentDirectory() {
        return state.currentDirectory();
    }

    public Optional<Path> previousDirectory() {
        return state.previousDirectory();
    }

    /**
     * Changes the current directory; the directory must exist. If it changed, the listener is told
     * ({@link #onDirectoryChange}), whoever changed it: {@code cd}, or a command of a module.
     */
    public void changeDirectory(Path target) {
        Path before = state.currentDirectory();
        state.changeDirectory(target);
        Path after = state.currentDirectory();
        if (!after.equals(before)) {
            directoryChanged.accept(after, before);
        }
    }

    /**
     * Who is told that the current directory changed, with the new one and the one before: the interpreter, which runs
     * the {@code cd} handlers of {@code on-event} (FR-82). One listener, as {@code Jobs.onEnd}: the handlers belong to the
     * session, so the last interpreter built on it runs them, once.
     */
    void onDirectoryChange(BiConsumer<Path, Path> listener) {
        this.directoryChanged = listener;
    }

    /** PowerJ configuration folder (§8), given to the cmdlets ({@code CmdletContext.configDirectory()}). */
    public Optional<Path> configDirectory() {
        return state.configDirectory();
    }

    public void configDirectory(Path directory) {
        state.configDirectory(directory);
    }

    /**
     * Environment of the session (modifiable). Each operation on the map is atomic; iterating over it, or copying it,
     * must be done while holding its lock ({@code synchronized (map)}), or on {@link #environmentSnapshot()}.
     */
    public Map<String, String> environment() {
        return state.environment();
    }

    /** A consistent copy of the environment that nobody changes: what a native command starts with. */
    public Map<String, String> environmentSnapshot() {
        return state.environmentSnapshot();
    }

    public void setVariable(String name, Object value) {
        variables.set(name, value);
    }

    /** Names of the defined and automatic variables, sorted (completion). */
    public SortedSet<String> variableNames() {
        var names = new TreeSet<>(variables.names());
        names.addAll(AutomaticVariable.names());
        return names;
    }

    /** Value of a variable, automatic ({@code $exit}, {@code $last}, {@code $?}…) or defined. */
    public Object variable(String name) {
        Optional<AutomaticVariable> automatic = AutomaticVariable.named(name);
        return automatic.isPresent() ? automatic.get().valueIn(state, statistics) : variables.get(name);
    }

    /** {@code $debug}: show the Java stack trace of errors (FR-43). */
    public boolean debug() {
        return variables.debug();
    }

    public Optional<NativeRun> lastNative() {
        return statistics.lastNative();
    }

    void recordNative(NativeRun run) {
        if (!stale()) {
            statistics.recordNative(run);
        }
    }

    public boolean lastSucceeded() {
        return statistics.lastSucceeded();
    }

    void recordSuccess(boolean succeeded) {
        if (!stale()) {
            statistics.recordSuccess(succeeded);
        }
    }

    /** Keeps the original exception of an error for {@code $errors} (FR-53). */
    public void recordError(Throwable error) {
        if (!stale()) {
            statistics.recordError(error);
        }
    }

    /**
     * {@code true} if what the current thread writes here belongs to nothing: it runs a line that Ctrl+C abandoned, or
     * outside of any line ({@code $prompt}, a handler of {@code on-event}). Never for the session of a subshell: it is a
     * copy that its own statements write, wherever the subshell runs; what the shell takes from it at its end goes through
     * the shell's own check ({@link #takeHistory}).
     */
    boolean stale() {
        return !subshell && lines.stale();
    }

    /** Which line is the interpreter's: what a line abandoned by Ctrl+C writes when it ends is ignored. */
    Lines lines() {
        return lines;
    }

    public List<Throwable> recentErrors() {
        return statistics.recentErrors();
    }

    /** Number of the next line measured in perf mode. */
    public int nextPerfLine() {
        return statistics.nextPerfLine();
    }

    /** Keeps the report of a measured line, for {@code perf} and {@code $perf} (FR-76). */
    public void addPerfReport(PerfReport report) {
        statistics.addPerfReport(report);
    }

    /** The lines measured in perf mode, most recent first. */
    public List<PerfReport> perfReports() {
        return statistics.perfReports();
    }

    /** Accessible Java classes and imports (FR-47). */
    public JavaClasses java() {
        return java;
    }

    /** Commands launched in the background with {@code &} (FR-75). */
    public Jobs jobs() {
        return jobs;
    }

    /** The handlers declared with {@code on-event} (FR-82). */
    public EventHandlers eventHandlers() {
        return eventHandlers;
    }

    /** Requests that the shell close with this code ({@code exit}). */
    public void requestExit(int code) {
        exitRequest = code;
    }

    public OptionalInt exitRequest() {
        Integer code = exitRequest;
        return code == null ? OptionalInt.empty() : OptionalInt.of(code);
    }
}
