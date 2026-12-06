package io.powerj.shell;

import static io.powerj.shell.TestTerminal.CTRL_C;
import static io.powerj.shell.TestTerminal.CTRL_D;
import static io.powerj.shell.TestTerminal.CTRL_R;
import static io.powerj.shell.TestTerminal.ENTER;
import static io.powerj.shell.TestTerminal.UP;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.jline.reader.History;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.api.internal.LanguageSetting;
import io.powerj.core.BuildInfo;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.Supervisor;

@Timeout(30)
class ReplTest {

    private static final BuildInfo BUILD = new BuildInfo("0.1.0", Runtime.Version.parse("25"));

    @TempDir
    Path tmp;

    private PowerJHome home;
    private boolean runProfile = true;
    private String screen;
    private List<String> history;

    private String directoryName = "dev";

    private Session session() throws Exception {
        var cwd = java.nio.file.Files.createDirectories(tmp.resolve(directoryName));
        return new Session(tmp, cwd, System.getenv());
    }

    /** Runs a full session by typing {@code keys}; returns the shell's exit code. */
    private int session(String keys) throws Exception {
        if (home == null) {
            home = new PowerJHome(tmp.resolve("home")).createDirectories();
        }
        try (var terminal = new TestTerminal(keys)) {
            var reader = ShellReader.create(terminal.terminal(), home, ShellConfig.defaults());
            var repl = InteractiveShell.create(reader, new Supervisor(), session(), CmdletRegistry.discover());
            repl.useProfile(home.profileFile(), runProfile);
            terminal.startTyping();
            int code = repl.run(BUILD);
            reader.getHistory().save();
            screen = terminal.screen();
            history = new ArrayList<>();
            for (History.Entry e : reader.getHistory()) {
                history.add(e.line());
            }
            return code;
        }
    }

    @Test
    void bannerPromptAndExitCode() throws Exception {
        assertThat(session("exit 3" + ENTER)).isEqualTo(3);
        assertThat(screen).contains("PowerJ 0.1.0 (Java 25)", "PJ " + tmp.resolve("dev") + "> ");
    }

    /** A name that JLine would read as prompt patterns ({@code %N}, {@code %M}) if the prompt were not escaped (U-13). */
    private static final String PERCENT_NAME = "100%N-%M-%%x";

    private String promptOf(String marker) {
        return marker + tmp.resolve(PERCENT_NAME).toAbsolutePath().normalize() + "> ";
    }

    @Test
    void aCurrentDirectoryWithPercentSignsIsShownAsTypedInTheNormalPrompt() throws Exception {
        directoryName = PERCENT_NAME;

        session("exit" + ENTER);

        assertThat(screen).contains(promptOf("PJ "));
    }

    @Test
    void aCurrentDirectoryWithPercentSignsIsShownAsTypedInThePreviewAndPerfPrompts() throws Exception {
        directoryName = PERCENT_NAME;

        session(Previewer.TOGGLE_KEY + "\u0004");
        assertThat(screen).contains(promptOf("PJ? "));

        session(Perfer.TOGGLE_KEY + "\u0004");
        assertThat(screen).contains(promptOf("PJ% "));
    }

    @Test
    void unknownCommandIsReportedAndTheShellContinues() throws Exception {
        assertThat(session("bonjour" + ENTER + "exit 2" + ENTER)).isEqualTo(2);
        assertThat(screen).contains("unknown command: bonjour");
    }

    @Test
    void ctrlDOnEmptyLineQuits() throws Exception {
        assertThat(session("bonjour" + ENTER + CTRL_D)).isZero();
        assertThat(history).containsExactly("bonjour");
    }

    @Test
    void endOfInputQuits() throws Exception {
        assertThat(session("bonjour" + ENTER)).isZero();
    }

    @Test
    void ctrlCClearsTheLineBeingTyped() throws Exception {
        home = new PowerJHome(tmp.resolve("home")).createDirectories();
        try (var terminal = TestTerminal.interactive()) {
            var reader = ShellReader.create(terminal.terminal(), home, ShellConfig.defaults());
            var repl = InteractiveShell.create(reader, new Supervisor(), session(), CmdletRegistry.discover());
            terminal.startTyping();
            var code = new CompletableFuture<Integer>();
            Thread.ofVirtual().start(() -> code.complete(repl.run(BUILD)));

            // Ctrl+C is sent only once the line is actually being typed.
            terminal.type("abandonnée");
            awaitUntil(() -> reader.isReading() && reader.getBuffer().toString().equals("abandonnée"));
            terminal.type(CTRL_C);
            awaitUntil(() -> reader.isReading() && reader.getBuffer().length() == 0);
            terminal.type("exit 4" + ENTER);

            assertThat(code.get(20, TimeUnit.SECONDS)).isEqualTo(4);
            assertThat(reader.getHistory()).extracting(History.Entry::line).containsExactly("exit 4");
        }
    }

    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition never reached");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void upArrowRecallsPreviousCommands() throws Exception {
        session("essai un" + ENTER + "essai deux" + ENTER + UP + UP + ENTER);

        assertThat(history).containsExactly("essai un", "essai deux", "essai un");
    }

    @Test
    void upArrowOnlyProposesEntriesStartingWithTheTypedPrefix() throws Exception {
        session("liste -r" + ENTER + "statut git" + ENTER + "pwd" + ENTER + "st" + UP + ENTER);

        assertThat(history).containsExactly("liste -r", "statut git", "pwd", "statut git");
    }

    @Test
    void ctrlRSearchesBackwardsInHistory() throws Exception {
        session("bonjour" + ENTER + "liste --filter *.txt" + ENTER + "pwd" + ENTER + CTRL_R + "txt" + ENTER);

        assertThat(history).last().isEqualTo("liste --filter *.txt");
    }

    @Test
    void historyIsPersistedBetweenSessions() throws Exception {
        session("essai un" + ENTER + "essai deux" + ENTER);
        assertThat(Files.readString(home.historyFile())).contains("essai un", "essai deux");

        session(UP + UP + ENTER);

        assertThat(history).containsExactly("essai un", "essai deux", "essai un");
        assertThat(screen).contains("unknown command: essai");
    }

    @Test
    void consecutiveDuplicatesAndLinesStartingWithASpaceAreNotRecorded() throws Exception {
        session("a" + ENTER + "a" + ENTER + " secret" + ENTER + "b" + ENTER);

        assertThat(history).containsExactly("a", "b");
    }

    @Test
    void historyCommandListsNumberedEntries() throws Exception {
        session("alpha" + ENTER + "beta" + ENTER + "history" + ENTER);

        assertThat(screen).contains("    1  alpha", "    2  beta", "    3  history");
    }

    @Test
    void historyClearEmptiesTheHistory() throws Exception {
        session("alpha" + ENTER + "history --clear" + ENTER);

        assertThat(history).isEmpty();
    }

    @Test
    void bangBangRunsThePreviousCommandAgain() throws Exception {
        session("alpha" + ENTER + "beta" + ENTER + "!!" + ENTER);

        assertThat(history).containsExactly("alpha", "beta");  // consecutive duplicate ignored
        assertThat(screen.split("unknown command: beta", -1)).hasSize(3);
    }

    @Test
    void bangNumberAndBangPrefixExpandFromHistory() throws Exception {
        session("alpha" + ENTER + "beta" + ENTER + "!1" + ENTER + "!be" + ENTER);

        assertThat(history).containsExactly("alpha", "beta", "alpha", "beta");
    }

    @Test
    void unknownHistoryEventIsReported() throws Exception {
        session("alpha" + ENTER + "!zzz" + ENTER);

        assertThat(screen).contains("history: no command matches !zzz");
    }

    @Test
    void historyMessagesInFrench() throws Exception {
        LanguageSetting.set(Locale.FRENCH);
        try {
            session("alpha" + ENTER + "!zzz" + ENTER + "history -x" + ENTER);
        } finally {
            LanguageSetting.set(Locale.ENGLISH);
        }

        assertThat(screen).contains("history : aucune commande ne correspond à !zzz",
                "history : option inconnue '-x' (option disponible : --clear)");
    }

    @Test
    void historyUnknownOptionIsReported() throws Exception {
        session("history -x" + ENTER);

        assertThat(screen).contains("history: unknown option '-x' (available option: --clear)");
    }

    @Test
    void incompleteLineContinuesOnTheNextOne() throws Exception {
        session("liste |" + ENTER + "where { $_.dir" + ENTER + "}" + ENTER);

        assertThat(screen).contains(">> ", "unknown command: liste");
        assertThat(history).containsExactly("liste |\nwhere { $_.dir\n}");
    }

    @Test
    void aBraceInACharacterLiteralDoesNotKeepTheContinuationPrompt() throws Exception {
        session("'{'.length()" + ENTER);

        assertThat(screen).doesNotContain(">> ");
        assertThat(history).containsExactly("'{'.length()");
    }

    @Test
    void tabCompletesCommandsOptionsAndProperties() throws Exception {
        java.nio.file.Files.createDirectories(tmp.resolve("dev"));
        java.nio.file.Files.writeString(tmp.resolve("dev").resolve("rapport.txt"), "x");
        session("ls --recu\t" + ENTER + "ls | where { $_.na\t.startsWith(\"r\") }" + ENTER
                + "ls rap\t" + ENTER);
        // The executed line is the completed line.
        assertThat(history).contains("ls --recurse", "ls | where { $_.name.startsWith(\"r\") }", "ls rapport.txt");
        assertThat(screen).contains("rapport.txt");
    }

    private void profile(String content) throws Exception {
        home = new PowerJHome(tmp.resolve("home")).createDirectories();
        Files.writeString(home.profileFile(), content);
    }

    @Test
    void profileDefinitionsAreAvailableAtThePrompt() throws Exception {
        profile("\uFEFF# my profile\n\n$x = 40 + 2\nimport java.time.*\n$list = List.of(\n    \"alpha\",\n    \"omega\")\n");
        session("$x" + ENTER + "$list.get(1)" + ENTER + "Year.of(2024).isLeap()" + ENTER);

        assertThat(screen).contains("42", "omega", "true");
        assertThat(history).containsExactly("$x", "$list.get(1)", "Year.of(2024).isLeap()");
    }

    @Test
    void profileErrorsShowTheLineAndTheFollowingLinesRun() throws Exception {
        profile("$a = 1\nbonjour\n$b = 2\n");
        session("$a + $b" + ENTER);

        assertThat(screen).contains("profile.pj:2: unknown command: bonjour", "3");
        assertThat(screen.indexOf("profile.pj:2:")).isLessThan(screen.indexOf("PJ "));
    }

    /** FR-82: a handler declared in the profile says where, and runs after those typed at the prompt. */
    @Test
    void aHandlerOfTheProfileKnowsWhereItWasDeclared() throws Exception {
        profile("$x = 1\non-event exit { \"from the profile\" } --name h1\n");
        session("on-event exit { \"from the prompt\" } --name h2" + ENTER + "(on-event)[0].origin + \" then \" + (on-event)[1].origin" + ENTER
                + "exit" + ENTER);

        assertThat(screen).contains("profile.pj:2 then prompt");
        assertThat(screen.indexOf("from the prompt")).isLessThan(screen.indexOf("from the profile"));
    }

    /** FR-79: {@code $prompt} set in the profile is the prompt from the first line on. */
    @Test
    void aPromptSetInTheProfileIsUsedFromTheFirstLine() throws Exception {
        profile("$prompt = { \"λ \" + $pwd.fileName + \" $ \" }\n");
        session("exit" + ENTER);

        assertThat(screen).contains("λ dev $ ").doesNotContain("PJ " + tmp.resolve("dev") + "> ");
    }

    /** Amendment 2 of #265: the cd handlers run at startup before the first prompt is computed, which sees what they set. */
    @Test
    void theFirstPromptSeesWhatACdHandlerSetAtStartup() throws Exception {
        profile("$state = new java.util.HashMap()\n"
                + "on-event cd { e -> $state.put(\"where\", \"in \" + e.directory.fileName) } --name where\n"
                + "$prompt = { $state.get(\"where\") + \" $ \" }\n");
        session("exit" + ENTER);

        assertThat(screen).contains("in dev $ ");
    }

    /** FR-79: Alt+V computes the prompt again, with {@code $POWERJ_MODE_CURRENT} set to the new mode. */
    @Test
    void thePromptIsComputedAgainWhenTheModeChanges() throws Exception {
        profile("$prompt = { $POWERJ_MODE_CURRENT == \"preview\" ? \"VIEW> \" : \"NORM> \" }\n");
        session(Previewer.TOGGLE_KEY + CTRL_D);

        // JLine redraws only what changed: "NORM> " then "VIEW" over its beginning.
        assertThat(screen).contains("NORM> ", "VIEW");
    }

    /** FR-79: a block that fails gives the default prompt, and the reason is shown below the line being typed. */
    @Test
    void aPromptThatFailsShowsTheDefaultPromptAndTheReasonBelowTheLine() throws Exception {
        profile("$prompt = { null }\n");
        session("exit" + ENTER);

        assertThat(screen).contains("PJ " + tmp.resolve("dev") + "> ", "$prompt returned null (the default prompt is shown)");
        assertThat(screen.indexOf("$prompt returned null")).isGreaterThan(screen.indexOf("PJ " + tmp.resolve("dev")));
    }

    /**
     * FR-79: {@code $ansi} is there from the start, and the codes it puts in the prompt are read by the line editor as
     * colors, not shown as text (the test terminal draws no colors; {@code PromptRendererTest} checks the codes).
     */
    @Test
    void theColorsOfAnsiAreReadByTheLineEditorAndNotShownAsText() throws Exception {
        profile("$prompt = { $ansi.green(\"git:main\") + \"> \" }\n");
        session("exit" + ENTER);

        assertThat(screen).contains("git:main> ").doesNotContain("[32m");
    }

    @Test
    void profileVariableDesignatesTheFile() throws Exception {
        session("$profile" + ENTER);

        assertThat(screen).contains(home.profileFile().toString());
    }

    @Test
    void noProfileSkipsTheFile() throws Exception {
        // a value that cannot appear in the random name of the temporary directory
        profile("$x = \"profile-ran\"\n");
        runProfile = false;
        session("$x" + ENTER + "$profile" + ENTER);

        assertThat(screen).doesNotContain("profile-ran").contains(home.profileFile().toString());
    }

    @Test
    void exitInTheProfileQuits() throws Exception {
        profile("exit 3\n$never = 1\n");

        assertThat(session("")).isEqualTo(3);
        assertThat(screen).doesNotContain("PJ ");
    }

    @Test
    void anUnreadableProfileIsReported() throws Exception {
        home = new PowerJHome(tmp.resolve("home")).createDirectories();
        java.nio.file.Files.createDirectories(home.profileFile());
        assertThat(session("exit 1" + ENTER)).isEqualTo(1);
        assertThat(screen).contains("profile.pj");
    }

    @Test
    void profileErrorsNameTheirLineAndTheProfileGoesOn() throws Exception {
        home = new PowerJHome(tmp.resolve("home")).createDirectories();
        java.nio.file.Files.writeString(home.profileFile(), "bonjour\n$x = 5\n");
        assertThat(session("\"x=$x\"" + ENTER + "exit 0" + ENTER)).isZero();
        assertThat(screen).contains("profile.pj:1: unknown command: bonjour", "x=5");
    }

    @Test
    void moduleWarningsAreShownBelowTheBanner() throws Exception {
        home = new PowerJHome(tmp.resolve("home")).createDirectories();
        java.nio.file.Files.createDirectories(home.modulesDir());
        java.nio.file.Files.writeString(home.modulesDir().resolve("broken.jar"), "not a jar");
        try (var terminal = new TestTerminal("exit 5" + ENTER)) {
            var reader = ShellReader.create(terminal.terminal(), home, ShellConfig.defaults());
            var repl = InteractiveShell.create(reader, new Supervisor(), session(), CmdletRegistry.discover());
            repl.loadModules(home.modulesDir());
            terminal.startTyping();
            assertThat(repl.run(BUILD)).isEqualTo(5);
            assertThat(terminal.screen()).contains("broken.jar");
        }
    }
}
