package io.powerj.shell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jline.terminal.Terminal;

import io.powerj.api.Language;
import io.powerj.api.internal.LanguageSetting;
import io.powerj.core.BuildInfo;
import io.powerj.core.runtime.Session;

/**
 * Starts the shell: reads the command line, finds the home folder once, installs the log, reads the settings, sets the
 * language and builds the one {@link Session}, then runs the interactive shell or a script. It is the composition root
 * of the shell: {@link Main} only hands it the real process, and a test hands it a folder and a few streams.
 * <p>
 * The pieces that touch the machine are parameters: the {@link Environment} (variables, folders, streams), the way to
 * open a {@link Terminal}, the way to install the log, and the {@link ProcessEnd} (shutdown hook and signals).
 */
final class ShellBootstrap {

    /** Opens the terminal of the interactive shell. */
    @FunctionalInterface
    interface Terminals {
        Terminal open(Environment environment) throws IOException;
    }

    /** Installs the diagnostic log (FR-60); {@code warn} receives what the user should know about it. */
    @FunctionalInterface
    interface Logs {
        void install(Path logsDir, boolean debug, Consumer<String> warn);
    }

    /**
     * The command line.
     *
     * @param debug          {@code --debug}: details of the errors, and the log on the console
     * @param noProfile      {@code --no-profile}: start without {@code profile.pj}
     * @param version        {@code --version}: print the version and stop
     * @param help           {@code --help}: print the usage and stop
     * @param startDirectory {@code --cd <dir>} or {@code --cd=<dir>}: initial current directory, as typed; {@code null}
     *                       when absent (FR-04d)
     * @param usageError     the command line is wrong: {@code --cd} given twice, without a value, or with a value that
     *                       starts with {@code -} (an option, not a path; write {@code ./-x} for such a folder)
     * @param unknownOption  the first word that starts with {@code -} and is no option of the shell (and comes before
     *                       {@code --}); {@code null} when there is none (U-08)
     * @param script         what remains: {@code -c "line"} or a {@code .pj} file, then the arguments of the script
     *                       (the options of the shell stop at the script word, or at {@code --}: {@code script.pj --help}
     *                       gives the script {@code --help}); nothing for the interactive shell
     */
    record Options(boolean debug, boolean noProfile, boolean version, boolean help, String startDirectory,
                   boolean usageError, String unknownOption, List<String> script) {

        private static final String CD = "--cd";

        static Options parse(String... args) {
            boolean debug = false;
            boolean noProfile = false;
            boolean version = false;
            boolean help = false;
            String startDirectory = null;
            boolean usageError = false;
            String unknownOption = null;
            boolean optionsEnded = false;
            List<String> script = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (optionsEnded) {
                    script.add(arg);
                    continue;
                }
                if (arg.equals("--")) {
                    optionsEnded = true; // what follows belongs to the script, even if it looks like an option
                    continue;
                }
                boolean cd = arg.equals(CD);
                if (cd || arg.startsWith(CD + "=")) {
                    // One --cd only, and a value that is a path: nothing, empty or an option (-…) is a usage error.
                    String value = cd ? (i + 1 < args.length ? args[++i] : null) : arg.substring(CD.length() + 1);
                    usageError |= startDirectory != null || value == null || value.isEmpty() || value.startsWith("-");
                    if (startDirectory == null) {
                        startDirectory = value;
                    }
                    continue;
                }
                switch (arg) {
                    case "--debug" -> debug = true;
                    case "--no-profile" -> noProfile = true;
                    case "--version" -> version = true;
                    case "--help", "-h" -> help = true;
                    default -> {
                        if (arg.equals("-c")) {
                            script.add(arg);
                            if (i + 1 < args.length) {
                                script.add(args[++i]); // the line, whatever it starts with
                            }
                            optionsEnded = true; // the rest is for the script, as for `python script.py --help`
                        } else if (arg.length() > 1 && arg.startsWith("-")) {
                            if (unknownOption == null) {
                                unknownOption = arg;
                            }
                        } else {
                            script.add(arg);
                            optionsEnded = true; // the script word: its arguments may look like options of the shell
                        }
                    }
                }
            }
            return new Options(debug, noProfile, version, help, startDirectory, usageError, unknownOption,
                    List.copyOf(script));
        }
    }

    private final Environment environment;
    private final Terminals terminals;
    private final Logs logs;
    private final ProcessEnd process;

    /** A shell that is not the process: no shutdown hook, no signal (the tests). */
    ShellBootstrap(Environment environment, Terminals terminals, Logs logs) {
        this(environment, terminals, logs, ProcessEnd.NONE);
    }

    /** @param process what runs when the process ends, and the signals that end it (FR-59, FR-82) */
    ShellBootstrap(Environment environment, Terminals terminals, Logs logs, ProcessEnd process) {
        this.environment = environment;
        this.terminals = terminals;
        this.logs = logs;
        this.process = process;
    }

    /** The shell of this process. */
    static ShellBootstrap system() {
        var process = new SystemProcessEnd();
        return new ShellBootstrap(Environment.system(), environment -> SystemTerminals.open(environment, process),
                DiagnosticLog::install, process);
    }

    /** @return the exit code of the process */
    int execute(String... args) {
        Options options = Options.parse(args);
        if (options.unknownOption() != null) {
            // Before anything is created or read: a wrong command line has no side effect, and it is refused before
            // --help or --version are answered. The language is not resolved yet: the system's (as home.createFailed).
            environment.messages().println(Messages.get("usage.unknownOption", options.unknownOption()));
            environment.messages().println(Messages.get("usage"));
            return 2;
        }
        if (options.help()) {
            return print(Messages.get("usage"));
        }
        if (options.version()) {
            return print(BuildInfo.current().banner());
        }
        PowerJHome home = PowerJHome.resolve(environment.variables(), environment.userHome());
        try {
            home.createDirectories();
        } catch (IOException e) {
            // Language not resolved yet: system locale (or -Dpowerj.language).
            environment.messages().println(Messages.get("home.createFailed", home.dir(), e.getMessage()));
        }
        logs.install(home.logsDir(), options.debug(), environment.messages()::println);
        // The warnings about the settings are worded once the language is known: it comes from the same file.
        List<Supplier<String>> configWarnings = new ArrayList<>();
        ShellConfig config = ShellConfig.loadWarning(home.configFile(), configWarnings::add);
        // Language of the messages (FR-61): -Dpowerj.language, POWERJ_LANG, config.properties, then the system.
        LanguageSetting.set(LanguageSetting.resolve(environment.properties().get(Language.PROPERTY),
                environment.variables().get(Language.ENVIRONMENT_VARIABLE), config.language(),
                environment.systemLocale()));
        configWarnings.forEach(warning -> environment.messages().println(warning.get()));
        if (options.usageError()) {
            environment.messages().println(Messages.get("usage"));
            return 2;
        }
        Path startDirectory = environment.workingDirectory();
        if (options.startDirectory() != null) {
            // Relative to where powerj was started; `~` is expanded here because cmd.exe and quotes do not (FR-62).
            String typed = options.startDirectory();
            startDirectory = environment.workingDirectory().resolve(
                    Session.expandTilde(typed, environment.variables(), environment.userHome())).normalize();
            if (!Files.isDirectory(startDirectory)) {
                environment.messages().println(Messages.get(
                        Files.exists(startDirectory) ? "startDirectory.notDirectory" : "startDirectory.notFound",
                        startDirectory));
                return 1;
            }
        }
        var session = new Session(environment.userHome(), startDirectory, environment.variables());
        session.configDirectory(home.dir());
        if (options.script().isEmpty()) {
            return new InteractiveRun(environment, terminals, home, config, session, process).run(!options.noProfile());
        }
        return new ScriptRun(environment, home, session, process).run(options.script());
    }

    private int print(String text) {
        var out = environment.stdoutWriter();
        out.println(text);
        out.flush();
        return 0;
    }
}
