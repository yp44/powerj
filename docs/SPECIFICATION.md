# PowerJ — Functional and Technical Specification

| | |
|---|---|
| **Document version** | 0.11 (reconciled with the code: Phase 5 of the [architecture review](REVUE-ARCHITECTURE.md)) |
| **Status** | Living document: it describes the product as built (`0.2.0-SNAPSHOT`). Every requirement `FR-nn` is traced to the code or the tests by `SpecificationTraceabilityTest`. |
| **Target platform** | Windows 10/11 x64 (`powerj.exe`) and Linux x64, both built and tested by the CI on every push; macOS on Apple silicon (`powerj.app`) is built, tested and smoke-tested by the CI too (not the window of `grid`, not the installer, not Intel Macs) |
| **Technical foundation** | Java 25, Maven 3.9, JLine 4 |

---

## Table of contents

1. [Vision and goals](#1-vision-and-goals)
2. [Glossary](#2-glossary)
3. [Functional requirements](#3-functional-requirements)
4. [Extension API (third-party cmdlets)](#4-extension-api-third-party-cmdlets)
5. [Technical architecture](#5-technical-architecture)
6. [Use of modern Java features](#6-use-of-modern-java-features)
7. [Build and distribution](#7-build-and-distribution)
8. [Configuration](#8-configuration)
9. [Non-functional requirements](#9-non-functional-requirements)
10. [Test strategy](#10-test-strategy)
11. [Iterative development plan](#11-iterative-development-plan)
12. [Appendices](#12-appendices)

---

## 1. Vision and goals

PowerJ is an **interactive object-oriented shell** written in Java. Like PowerShell, its built-in commands (*cmdlets*) do not produce text but **Java objects** — preferably `record`s — whose attributes can be extracted, filtered and combined in a pipeline. **The entire Java API of the JRE can be called directly** from the command line (`java.util.List.of("apple", "banana")`, `Math.max(3, 7)`). Unlike PowerShell:

- commands have **short names, familiar to Unix users** (`ls`, `where`…) rather than verbose Verb-Noun names (`Get-ChildItem`, `Where-Object`);
- options follow the **Unix convention** (`-r`, `--recurse`);
- **native commands** (`git`, `cat`, `notepad`…) can be used freely and behave as in a classic shell: their standard output and error output remain streams.

```text
PJ C:\dev\powerj> ls -r --filter *.java | where { $_.size > 10kb && $_.modified > now - 7d }

name               size      modified              dir
----               ----      --------              ---
Parser.java        14.2 KB   2026-10-05 18:12      false
Evaluator.java     11.8 KB   2026-10-06 09:40      false

PJ C:\dev\powerj> git status --porcelain | where { $_.startsWith(" M ") }
 M src/core/Parser.java
 M src/core/Evaluator.java

PJ C:\dev\powerj> java.util.List.of("apple", "banana", "orange") | where { $_.contains("b") }
banana

PJ C:\dev\powerj> LocalDate.now().plusDays(10).dayOfWeek
FRIDAY
```

### 1.1 Goals of v1

| ID | Goal |
|---|---|
| OBJ-1 | Interactive shell delivered as an installable `powerj.exe` on Windows. |
| OBJ-2 | Comfortable line editing: persistent history, ↑/↓, **Ctrl+R**, **Tab** completion. |
| OBJ-3 | Pipeline of typed Java objects (preferably records, but any object) with attribute access (`$_.size`). |
| OBJ-4 | Seamless mixing of cmdlets ↔ native commands. |
| OBJ-5 | Extensibility: a third-party developer adds cmdlets by dropping in a `.jar`. |
| OBJ-6 | Exemplary codebase in modern Java (Java 25). |
| OBJ-7 | Direct access to the entire public Java API of the JRE (static methods, constructors, instance methods). |

### 1.2 Non-goals of v1

- No full scripting language (`if`, `foreach`, functions, script files) — planned for v2.
- No syntax compatibility with PowerShell or bash.
- No remote execution (*remoting*).
- No PowerShell-style *providers* (registry, certificates…).
- **The cmdlet catalog grows by mini-iterations** (29 cmdlets today, §3.9); what is not done is in the backlog (§12.3, and the [GitHub issues](https://github.com/yp44/powerj/issues)).

---

## 2. Glossary

| Term | Definition |
|---|---|
| **Cmdlet** | Command implemented in Java in PowerJ (or in a third-party module). It consumes and/or produces objects. |
| **Native command** | External program found in the `PATH` (`git.exe`, `notepad.exe`…). It produces text on stdout/stderr. |
| **`^` prefix** | Forces execution of the native command even if a cmdlet has the same name (`^ls`). |
| **Pipeline** | Chain of stages separated by `|`; each stage receives the output stream of the previous one. |
| **Output stream** | Sequence of Java objects produced by a stage (records, arbitrary objects, or `String` lines for a native command). |
| **Java expression** | Call to a Java method, constructor or field directly in the line (`Math.max(3, 7)`, `new java.io.File("x")`). |
| **Unrolling** | Emitting the elements of a collection one by one into a pipeline. |
| **Error stream** | Sequence of error messages, displayed separately (in red), never mixed with the output stream. |
| **Output record** | Java `record` type describing the objects produced by a cmdlet (e.g. `FileEntry`); recommended but not mandatory. |
| **Filter** | Cmdlet that transforms or selects the objects it receives (e.g. `where`). |
| **Expression block** | Expression between braces `{ … }` evaluated for each object, `$_` denoting the current object. |
| **Module** | `.jar` archive providing one or more third-party cmdlets. |
| **Acceptance test** | Manual test scenario run by the PM to validate a development step. |

---

## 3. Functional requirements

Each requirement has an identifier `FR-xx` and one or more verifiable **acceptance criteria** (CA).

### 3.1 REPL

**FR-01 — Prompt.** On startup, PowerJ displays a banner (`PowerJ 0.x — Java 25`) then the prompt `PJ <current directory>> `, unless the user has set `$prompt` (FR-79).
- CA: launching `powerj.exe` from `C:\Users\yves` displays `PJ C:\Users\yves> `.

**FR-79 — Configurable prompt.** When the variable **`$prompt`** holds a block (usually set in `profile.pj`, FR-63), the interactive shell evaluates it before each prompt, and after Alt+V and Alt+P (FR-66, FR-76), and shows what it returns (`String.valueOf`) instead of the prompt of FR-01. `$prompt = null`, or no `$prompt`, gives the default prompt. Non-interactive mode (FR-04d) has no prompt and never evaluates it.
- **PowerJ puts nothing in it.** No placeholder for Git or anything else: the block computes what it shows (JDK calls, a group `(git branch --show-current)`, a static method of a jar).
- **The state of the last line is left alone.** The block runs outside of any line: what it does is not recorded in `$?`, `$exit`, `$last` or `$errors`, so it can show the status of the line typed before it (`$? ? "" : "✗ "`). It does not wait for the `job-end` handlers of `on-event` either (FR-82): it may see a state that one of them is changing.
- **`$POWERJ_MODE_CURRENT`** holds the mode of the line editor when the block is evaluated: `normal`, `preview` or `perf`. It is a PowerJ variable, set by the interactive shell from its start and before each evaluation; native commands do not see it. The default prompt keeps its markers `PJ?` and `PJ%`.
- **Colors.** The text may hold ANSI escape sequences; the line editor shows them as colors and does not count them in the width of the prompt. **`$ansi`** gives the codes: `$ansi.green(x)`, `red`, `yellow`, `blue`, `magenta`, `cyan`, `white`, `black`, `gray`, `color(n, x)` (`n` from 0 to 255 of the palette), `bold`, `dim`, `italic`, `underline`; each takes any value (`$ansi.green($pwd)`), ends only its own color or style so that the calls nest, and gives the text back as it is when the terminal shows no colors (FR-64, `NO_COLOR`).
- **Shown as it is.** Every `%` of the result is doubled for the line editor, which would otherwise read `%N`, `%M`, `%P`, `%{…%}` as patterns: a block that returns `100%N> ` shows `100%N> `.
- **Never blocking.** If the block throws, returns `null`, is not a block, or runs longer than **`POWERJ_PROMPT_TIMEOUT_MS`** of the session environment (milliseconds, default `500`; not a positive integer → `500`; more than `10000` → `10000`), the default prompt is shown for that line and a message below the line being typed says why (`$prompt failed: …`, `$prompt returned null`, `$prompt must be a block such as …`, `$prompt took longer than 500 ms…`; with `$debug = true`, the Java stack trace). Ctrl+C during the evaluation gives the default prompt at once. A block still running since the previous line is not started again (`$prompt has not ended since the previous line`). The message comes back at each line until `$prompt` is fixed. Without a line editor (a "dumb" terminal), the message is printed before the prompt.
- CA: with `$prompt = { "λ " + $pwd.fileName + " $ " }` in `profile.pj`, the first prompt is `λ dev $ ` and it follows `cd`; `$prompt = { (git branch --show-current) + "> " }` in a repository shows the branch; after `sh -c "exit 3"`, `$prompt = { "[" + $exit + "] > " }` shows `[3] > ` and `$exit` is still `3`; `$prompt = { $POWERJ_MODE_CURRENT + "> " }` shows `normal> `, then `preview> ` after Alt+V, `perf> ` after Alt+P; `$prompt = { "100%N-%M> " }` shows `100%N-%M> `; `$prompt = { "abc".charAt(10) }` shows the default prompt and `$prompt failed: …` below the line, at each line; `$prompt = "PJ> "` shows the default prompt and how to write the block; `env --set POWERJ_PROMPT_TIMEOUT_MS 50` and `$prompt = { Thread.sleep(2000) }` show the default prompt and `$prompt took longer than 50 ms…`; with `POWERJ_PROMPT_TIMEOUT_MS` at `10000`, Ctrl+C during `Thread.sleep(20000)` gives the default prompt at once; `$prompt = null` gives `PJ <dir>> ` back.

**FR-02 — Multi-line input.** If a line ends with `|`, `&&` or `||`, or if a brace, parenthesis or quote is left open (no continuation with `\`, so that `cd C:\` remains valid), the shell displays a continuation prompt `>> ` and waits for the rest. Inside a subshell `$( … )`, a line break ends a statement, as a `;` does, unless the line ends with `|`, `&&` or `||` or a block, a group or a string is open (FR-83).
- CA: `ls |` + Enter displays `>> `; `where { $_.dir }` + Enter runs the complete pipeline.

**FR-03 — Interruption (Ctrl+C).** Ctrl+C **kills the running command** and returns control without ever exiting the shell:
- while typing: clears the current line;
- while running: cancels the whole pipeline — cmdlets, Java expressions and native processes (including their child processes) — using the mechanism described in §3.14;
- second Ctrl+C if the command has not stopped: forced abandonment (§3.14);
- then the `int` handlers of `on-event` run (FR-82). A script cancels its line the same way, then stops with 130 if it has no `int` handler (FR-04d).
- CA: `ls -r C:\` then Ctrl+C returns the prompt; `Stream.iterate(0, { $_ + 1 }).forEach({ $_ })` then Ctrl+C returns the prompt; `ping -t localhost` then Ctrl+C stops `ping`.

**FR-04 — Exit (Ctrl+D).** **Ctrl+D on an empty line** or `exit` exits the shell, saving the history; on a non-empty line, Ctrl+D deletes the character under the cursor. `exit <code>` exits with that return code. If abandoned commands are still running (§3.14), the shell terminates them before exiting. Before it exits, the `exit` handlers of `on-event` run (FR-82); one that calls `exit <code>` sets the return code.

**FR-04b — Directory navigation.** Commands built into the REPL (not cmdlets):

| Command | Effect |
|---|---|
| `cd <path>` | Changes the current directory (absolute path, relative path, `..`, `~` = home directory (FR-62), drive `D:`). |
| `cd` | Returns to the user home directory. |
| `cd -` | Returns to the previous directory. |
| `pwd` | Displays the current directory (`Path` object). |

The current directory belongs to the shell: it is the base for relative paths of cmdlets, of Java calls going through PowerJ, and of launched native commands (the process working directory). `$pwd` contains the current `Path`. A `cd` that changes it runs the `cd` handlers of `on-event` at once, before the next statement of the line (FR-82).
- CA: `cd ~`, `cd ..`, `cd -`, `cd D:`, `cd "C:\\Program Files"`; the prompt follows; `git status` runs in the right directory.

**FR-62 — Tilde `~`.** `~` designates the home directory given by the **`HOME`** variable of the session environment; if `HOME` is not set (usual on Windows), `USERPROFILE`, then the user directory of the JVM (`user.home`). `HOME` is read at each use: `env --set HOME D:\moi` applies at once.
- Expanded like in bash, in every **unquoted word** argument of any command (cmdlet, built-in command, native program) and in redirection targets: `~` alone, `~/…` and `~\…` (`ls ~/docs`, `notepad ~\notes.txt`, `"x" > ~/out.txt`, `mod-load ~/greet.jar`).
- Not expanded: inside quotes (`"~"`), in the middle of a word (`a~b`), `~user`, in Java expressions. In a compound word (FR-32c) it is expanded at the start of the first piece if that is unquoted and followed by a slash (`~/"x"`); `~"x"` stays as it is.
- Path completion (Tab) follows the same directory: `ls ~/Do<Tab>`.
- CA: with `HOME=/home/yves`, `echo ~/x "~"` prints `/home/yves/x ~`; after `env --set HOME /tmp`, `cd ~` goes to `/tmp`; on Windows without `HOME`, `cd ~` goes to `%USERPROFILE%`.

**FR-63 — Startup profile `profile.pj`.** When the **interactive** shell starts, PowerJ runs the file `profile.pj` of the configuration folder (`~/.powerj/profile.pj`, or `$POWERJ_HOME/profile.pj`; §8), after the banner and the module warnings, before the first prompt. Its commands run in the session of the prompt: variables, `import`, `env --set`, `cd` remain in effect.
- The file is read in UTF-8 (a leading BOM, written by Notepad, is ignored). Blank lines and `#` comments are ignored. A command spans several lines with the same rule as the interactive continuation (FR-02: open brace, parenthesis or quote, line ending with `|` or `&&`).
- Each command runs like a typed line (Supervisor, FR-56) but is not added to the history. An error is displayed prefixed with the file and the line of the command (`profile.pj:4: unknown command: bonjour`) and does not stop the following commands: a faulty profile never prevents the shell from starting. Ctrl+C cancels the current command and skips the rest of the profile. `exit` in the profile quits PowerJ.
- Missing file: nothing is displayed and no file is created. `powerj --no-profile` starts without running it. The non-interactive mode (`-c`, `.pj` file, FR-04d) never runs it.
- `$profile` contains the path of the file, even with `--no-profile` (`notepad $profile`, `vim $profile`).
- CA: with a profile containing `$x = 42`, `import java.time.*` and an unknown command on line 4, the shell displays `profile.pj:4: unknown command: …` then the prompt; `$x` gives `42` and `Year.of(2024).isLeap()` gives `true`; `powerj --no-profile` then `$x` gives `unknown variable: $x`; `powerj -c "$x"` too.

**FR-04c — Command chaining.** At the line level, several commands are chained like Java statements:

| Syntax | Effect |
|---|---|
| `a ; b` | Runs `a` then `b`, regardless of the result. |
| `a && b` | Runs `b` only if `a` **succeeded**. |
| `a \|\| b` | Runs `b` only if `a` **failed**. |
| `a & b` | Starts the native command `a` **in the background** and runs `b` at once (FR-75). |

"Succeeded" is defined as follows: native command → return code 0; cmdlet or Java expression → no terminating error; expression with a `Boolean` value → its value. This rule gives the same reading as in Java (`&&`/`||` short-circuit, a command "evaluates to" its success): `mvn package && java -jar target/app.jar`, `Files.exists(Path.of("build")) || mkdir build`. `$?` reflects the success of the last command executed. A group `( … )` holds one pipeline, so `(cd sub && $pwd)` is a syntax error; a subshell `$( … )` holds a list of statements chained the same way, on a copy of the shell's state (FR-83): `$(cd sub && $pwd)`.

**FR-04d — Non-interactive mode.**

| Invocation | Effect |
|---|---|
| `powerj -c "<line>"` | Runs the line then exits. |
| `powerj file.pj` | Runs the file line by line (in v1: a sequence of lines, without control structures) then exits. A file written by Notepad (UTF-8 with a BOM) is read like the profile. |
| `powerj -c "<line>" a b`, `powerj file.pj a b` | What follows the line or the file is the list **`$args`** of the script (`$args[0]` is `a`); without any, `$args` is empty. The options of the shell stop at the script word (or at the line after `-c`): `powerj deploy.pj --help` gives the script `$args` = `["--help"]` and prints no usage. |
| `… \| powerj -c "where { $_.contains(\"x\") }"` | If stdin is not a terminal, its lines feed the first stage (`String` lines). |
| `powerj --cd <dir> …` (or `--cd=<dir>`) | Sets the **initial current directory** (FR-04b) of the session, in the interactive shell as in non-interactive mode. |

In this mode: no prompt, no history, no colors if the output is not a terminal, and a terminating error stops execution, after the `err` handlers of `on-event` (FR-82). Ctrl+C cancels the running line, as in the interactive shell (FR-03): without an `int` handler the script stops; with one, the handlers run and the script goes on with the next line, unless one of them calls `exit` (FR-82). The `exit` handlers of `on-event` run when the script ends, whatever ends it (FR-82). Process **return code**: `exit <n>` if called, by the script or by one of its handlers; otherwise 0 if the last command succeeded, the code of the last native command if it failed, 1 for a PowerJ terminating error, 130 if Ctrl+C cancelled the last line or stopped the script, 128 + the number of the signal that ended it (`SIGTERM`: 143, `SIGHUP`: 129).

The options of the shell (`--cd`, `--debug`, `--no-profile`, `--version`, `--help`/`-h`) stand before the script word (`file.pj`, or the line that follows `-c`), in any order; `--` ends them too, for a script whose name starts with `-` (`powerj -- -odd.pj`). What follows the script word is for the script, whatever it looks like. A word that starts with `-` before the script and is none of the options is refused, before anything is created or read and before `--help` or `--version` is answered: `unknown option: --foo`, then the usage, return code 2.

`--cd` is an option of the shell, like `--debug` and `--no-profile`, not an argument of the script. Its value is an absolute path or a path relative to the directory `powerj` was started in, and a leading `~` is expanded (FR-62) because `cmd.exe` and quoted arguments do not do it. It sets what FR-04b calls the current directory: the base of relative paths for cmdlets, redirections and Java calls, the working directory of native commands, `$pwd` and the prompt; the JVM's own working directory is not touched, and the path of `powerj script.pj` is still looked up where `powerj` was started. It is applied **before** `profile.pj` (FR-63), so a `cd` in the profile wins, and it is independent of `--no-profile`. If the directory does not exist or is not a directory, PowerJ prints an error with the path and exits with code 1 without starting the shell (no fallback to the current directory); `--cd` may be given **once**: a second one, a missing or empty value, or a value that starts with `-` (an option, not a path; write `./-x` for a folder of that name) is a usage error (exit code 2, with the usage line). `--help` lists the option.
- CA: `powerj --cd C:\dev -c pwd` displays `C:\dev` whatever the directory of `cmd.exe`; `powerj --cd ~/docs` shows the prompt `PJ <home>/docs>`; `powerj --cd build script.pj` runs `script.pj` (found where it was typed) from `build`; `powerj --cd absent -c pwd` prints an error naming `absent` and `%ERRORLEVEL%` is 1; `powerj --cd` , `powerj --cd a --cd b` and `powerj --cd -c pwd` print the usage; a `cd` in `profile.pj` overrides `--cd`.
- CA: `powerj -c "ls | where { $_.size > 1mb }"` from `cmd.exe`; `powerj -c "^cmd /c exit 3"` then `echo %ERRORLEVEL%` displays 3; `dir /b | powerj -c "where { $_.endsWith(\".txt\") }"`.

**FR-82 — Handlers of the shell's events (`on-event`).** Status: the events `exit`, `int`, `err`, `cd`, `line-start`, `line-end` and `job-end` (#265, plan `docs/plans/on-event.md`); the signals `term`, `hup`, `usr1` come with #266. The built-in command **`on-event`** runs a block when something happens to the shell. In the manner of `env`, without arguments it lists the handlers, with arguments it changes them. In a subshell `$( … )` the handlers of the shell do not run, and the subshell may declare its own `exit`, `cd` and `err` handlers, local to it (FR-83):

| Command | Effect |
|---|---|
| `on-event exit { (rm -r $tmp) } --name tmp` | Declares the handler `tmp` of the event `exit`. Every handler has a name, unique in the session. Handlers of different names add up: one declared at the prompt does not replace the one of `profile.pj`. |
| `on-event exit { … } --name tmp`, a second time | Replaces the handler `tmp`, without an error: its action, its events, its `--type` and its origin are the new ones, its place in the order is the old one. Running `profile.pj` again, or a script twice, adds no duplicate. With `POWERJ_ON_EVENT_WARN_REPLACE` at `true`, a warning says so, and the line still succeeds: `on-event: the handler tmp (profile.pj:3) is replaced (prompt)`. |
| `on-event --event exit,int --action { … } --name bye` | Every argument named. One handler for several events: `bye` runs for `exit` and for `int`. |
| `on-event err --type IOException,TimeoutException { … } --name io` | A handler of `err` that runs only when the error of the line is an instance of one of these classes. |
| `on-event --remove <name>[,<name>…]` | Removes the handlers of these names. A name that no handler has is skipped, without an error: a script can always run `on-event --remove tmp`. |
| `on-event` | The handlers, in the order of their declaration, as records `EventHandler(name, events, type, action, origin)`: a table, which `where` filters. `events` shows as `exit, int`, and `on-event \| where { $_.events.contains("exit") }` keeps the handlers of `exit`. |

- **Arguments.** They are bound as those of a cmdlet (FR-18 to FR-20): `event` (position 0) and `action` (position 1) may also be given by their names, `--event` and `--action`. No option has a short form (FR-18b). The event is written exactly (ADR 0012). Refused with a message: an unknown event (the message lists the events), a missing event or action, a missing name (the message shows `--name`), an invalid name, an action that is not a block (the message shows how to write one; a method reference such as `System.out::println` is refused too: nothing would check that it can take the event), a lambda that declares two parameters or more, `--remove` with any other argument, an invalid name in `--remove`; for `--type`, a class that is not found, one that is not a `Throwable`, an event other than `err`.
- **`name` and `origin`.** A name is a letter, then letters, digits, `_` or `-` (`[A-Za-z][A-Za-z0-9_-]*`), case-sensitive (ADR 0012): `tmp`, `build-dir`. It may be the name of an event, since `--remove` reads names only: `--name exit` is a handler, and `--remove exit` removes that handler, not the handlers of `exit`; the events of #266 (`term`, `hup`, `usr1`) therefore change nothing in a profile that already uses these names. Handlers have no number: a number given back to a handler declared later could remove the wrong one. `origin` is where the handler was declared: `profile.pj:3`, `prompt`, `deploy.pj:12`, `-c`. `POWERJ_ON_EVENT_WARN_REPLACE` is read from the session environment at each declaration, as `POWERJ_GLOB_IGNORE_CASE` is (FR-40): `env --set POWERJ_ON_EVENT_WARN_REPLACE true` applies from the next one. The warning goes to the error stream, and is not an error.
- **The event.** The block receives an object that describes what happened: as its parameter (`{ e -> e.exitCode }`), or as `$_` in a block without a parameter (`{ "bye" }` may ignore it); a lambda `() -> …` receives nothing. Its type is the sealed interface `Event`, whose fields every event has (`name`, the name of the event; `line`, the line it is about, or `null`), with one record per event that adds the fields of that event only. Its values are those of the moment of the event: `$exit` or `$errors` may change by the time a handler reads them, `e.exitCode` and `e.error` cannot. `line` is the text of a line the user typed: it is given to the user's handler only, and never written to the log (FR-60). Completion knows the record from the event written in the command: `on-event exit { e -> e.` and `{ $_.` offer the fields of `ExitEvent`, `on-event int { e -> e.` those of `InterruptEvent`, `on-event err { e -> e.` those of `ErrorEvent`, and so on for `CdEvent`, `LineStartEvent`, `LineEndEvent` and `JobEvent`; a handler of several events gets the methods of `Event`, `name()` and `line()` (`e.line` reads the same value on the record it receives).
- **Running.** The handlers of an event run **from the last declared to the first**, as `atexit` in C or the resources of a `try`-with-resources: what was set up last is cleaned up first, and the profile comes last. Each runs under the supervisor (FR-56): Ctrl+C stops the one that runs, and the next ones run; the `cd` handlers run in the line of the `cd`, so Ctrl+C stops that line too, and the `job-end` handlers, which run while no line does, are stopped by Ctrl+C at the prompt. A handler has no time limit, except the `exit` handlers after a signal: a slow `line-end` handler delays the prompt, as a slow `$prompt` does, until it ends or Ctrl+C stops it. When the shell ends by itself, the `job-end` handlers that remain and the `exit` handlers have none either: one that never ends keeps the shell from ending until Ctrl+C stops it, and a script run without a terminal (CI, cron), where nobody can press Ctrl+C, waits for it; `POWERJ_EXIT_TIMEOUT_MS` counts only after a signal. Its value is displayed as the value of a line would be; `null` shows nothing. An error in a handler is printed with its event, its name and its origin (`on-event exit tmp (prompt): Index 10 out of bounds for length 3`), and the next handlers still run, as the errors of `profile.pj` do (FR-63). The handlers run outside of any line, as `$prompt` (FR-79): `$?`, `$exit`, `$last` and `$errors` stay those of the last line. Without a handler for an event, nothing is created when it happens. No handler triggers an event: a `cd` in a `cd` handler, or a handler that fails, runs no handler. For a line typed at the prompt, the order is: `line-start`; the line, with the `cd` handlers right after each `cd` that changes the directory; `int` or `err`; `line-end`; the prompt.
- **`exit`: the shell ends**, whatever the way:
  - the interactive shell: `exit [n]` (at the prompt or in the profile), Ctrl+D, the end of the input, the terminal gone (FR-04), `System.exit` and the like, which are `exit` (FR-58);
  - a script or `-c`: its last line, `exit [n]`, a terminating error that stops it, Ctrl+C without an `int` handler (FR-04d);
  - a signal that ends the process: `SIGTERM`, `SIGHUP` (the terminal closed), the console window closed on Windows.

  The handlers run **once**, even if two of these meet. They receive `ExitEvent(name, line, exitCode, error, signal)`: `line` is the last line run (`null` if none ran), `exitCode` the exit code of the shell, `error` the terminating error that stopped a script (the original Java exception, as `$errors` keeps it, FR-53; otherwise the PowerJ error of the message, as for a line that does not parse), `null` otherwise, and `signal` `"TERM"` or `"HUP"` when a signal ended the shell, `"INT"` when Ctrl+C stopped a script, `null` otherwise. The exit code of the shell does not change, unless a handler calls `exit n`, as in bash.

  After a signal, the line that runs stops first, as Ctrl+C would stop it (FR-03): it is cancelled, its native command killed (FR-57); if it has not given the hand back within a third of the time limit, it is abandoned, as with a second Ctrl+C, and the handlers wait another third for it, then run beside a line that still holds on. From the signal on, no other handler runs (neither those of `int`, `err` or `line-end` for the line stopped, nor a `job-end` handler) and no other line runs: a line typed, or that waited for a `job-end` handler, is dropped. Then the shutdown hook runs them (FR-59), within **`POWERJ_EXIT_TIMEOUT_MS`** of the session environment (milliseconds, default `3000`; not a positive integer → `3000`; more than `30000` → `30000`) counted from the signal: past it, `the exit handlers did not end within 3000 ms…` is printed and the process ends without waiting for them. The process ends with 128 + the number of the signal (143, 129) whatever they do: `exit n` cannot change it. `SIGHUP` closes the terminal, which ends the input of the shell as Ctrl+D would: once the signal is known, the shell waits for the hook, so that the handlers run once, with `signal` `"HUP"` and the code 129; only an end of input read before the signal came runs them as an end by itself. `help on-event` gives the time limit. Once the `exit` handlers start, however the shell ends, no handler of another event runs. A signal that the process ignores keeps being ignored (`SIGHUP` under `nohup`, `SIGINT` of a job started with `&` by a non-interactive shell). Nothing runs after `SIGKILL`, a crash of the JVM or a power cut, as in bash.
- **`int`: Ctrl+C cancels a line**: typed at the prompt, of `profile.pj` or of a script. The cancellation itself does not change (FR-03, §3.14), and a handler can neither prevent nor delay it: the handlers run after it, once per line, not again on the second Ctrl+C that abandons the line. A line counts as cancelled when Ctrl+C came while it ran, even if it then ended by itself: the `SIGINT` of the terminal reaches its native command too, which may end before the line sees the cancellation. Ctrl+C while a line is typed only clears it, and runs nothing; Ctrl+C during a handler stops that handler only. The handlers receive `InterruptEvent(name, line)`, `line` being the cancelled line.
  - Interactive shell: after `^C` (or the message of the abandoned command), the handlers run, then the prompt comes back. In `profile.pj`, Ctrl+C stops the profile (FR-63), then the `int` handlers it declared before the line run.
  - Script: Ctrl+C no longer ends the JVM: the script takes `SIGINT` and cancels its line. Without an `int` handler, the script stops with 130, after its `exit` handlers (`e.signal` is `"INT"`). With one, as bash after `trap … INT`, the handlers run and the script goes on with the next line, unless one of them calls `exit n`: `on-event int { (exit 130) } --name stop` stops it. A script whose last line was cancelled ends with 130. A Ctrl+C that comes between two lines, once the line before has been seen to the end (between it and the next, or during its `err` handlers too late to stop one), cancels the next line before it starts: that line does not run, and the script stops with 130, or the `int` handlers run with that line and the script goes on. A script started with `SIGINT` ignored (with `&` by a shell without job control) keeps ignoring it.
- **`err`: a line fails**: typed at the prompt, of `profile.pj` or of a script; never code that runs outside of a line (`$prompt`, the preview, the handlers themselves: a handler that fails runs no `err` handler). As bash's `ERR`, a line fails when **its last statement that ran failed, unless a `&&` or `||` after it tested it**: `sh -c "exit 3"` and `"a"; sh -c "exit 3"` fail, and so do `sh -c "exit 3" || sh -c "exit 4"` and `"a" && sh -c "exit 3"`; `sh -c "exit 3" || "fallback"`, `sh -c "exit 3" && "x"` and `sh -c "exit 3"; "ok"` do not. That statement failed with a terminating error, or a native command that returned a code other than 0; a line that does not parse fails too. A non-blocking error, such as an object that a stage skips (FR-41), is not a failure here: `err` runs at most once per line, never once per object. Cancelled by Ctrl+C, a line is `int`, not `err`. The handlers receive `ErrorEvent(name, line, exitCode, error)`: `exitCode` the code of the native command that failed, otherwise `null`; `error` the exception of the failed statement, the original Java exception as `$errors` keeps it (FR-53), the PowerJ error of the message for a line that does not parse, otherwise `null`. They run after the error message of the line, outside of the line: `$?`, `$exit`, `$last` and `$errors` stay those of the failed line, during the handler and after it.
  - **`--type <classes>`**, for `err` only: the handler runs only when `error` is an instance of one of the classes, subclasses included, as a Java multi-catch: `--type IOException` runs for a `NoSuchFileException`; a native command that returned a code has no exception and matches no `--type`. The classes are separated by commas, resolved once, when `on-event` runs, with the imports of the session (FR-47) or by their full name (`java.util.concurrent.TimeoutException`). It sees the error that made the line fail: an exception that Java code catches itself, or one thrown on another thread, is not seen.
  - Interactive shell: after the line and its error message, before the next prompt; in `profile.pj`, after each line that fails, the profile going on (FR-63). Script: a terminating error stops the script (FR-04d): the `err` handlers run first, then the `exit` handlers; a native command that failed does not stop it, and it goes on after them. A handler that calls `exit n` ends the shell or the script with `n`, as `trap 'exit n' ERR`.
- **`cd`: the current directory changes** (FR-04b): `cd <path>`, `cd -`, `cd` at the prompt, in `profile.pj` or in a script, or a command of a module that changes the directory of the session: the event belongs to the session, not to the command. The handlers run right after the change, in the line, before its next statement: `cd proj && mvn package` already sees what they set (`env --set JAVA_HOME …`). Nothing runs for a `cd` to the directory that is already current, a `cd` that fails, or a `cd` of code that runs outside of a line: `$prompt` (FR-79) or a handler. The handlers receive `CdEvent(name, line, directory, previous)`: `line` the line of the `cd`, `directory` the new current directory, `previous` the one before.
  - **When the interactive shell starts** (amendment 2 of #265), the directory where it starts (`--cd` included) is entered too, so that the direnv of a terminal opened in a project works at once. The rule: **on the first prompt, each `cd` handler has run exactly once for the current directory.** After `profile.pj` and the modules, before the first `$prompt` is computed, the shell runs the `cd` handlers that have not run during the profile, the last declared first, with `CdEvent(name, null, <current directory>, null)`: `previous` and `line` are `null`. A handler that ran during the profile (a `cd` of the profile), even if it failed or Ctrl+C stopped it, does not run again; one replaced by a declaration of the same name after that is a new handler, and runs. Errors and Ctrl+C behave as for the other handlers, and the shell starts all the same; the prompt sees what they set. Nothing runs in a script, with `-c`, or after an `exit` of the profile; with `--no-profile`, there is no handler. A handler declared later at the prompt waits for the next `cd`. A handler that uses `e.previous` tests it: `on-event cd { e -> e.previous == null ? null : "now in " + e.directory.fileName } --name where`; one that reads `e.previous.fileName` without the test fails each time the shell opens.
- **`line-start` and `line-end`: a line typed at the prompt** begins, or has ended, as zsh's `preexec` and `precmd`. Only the lines typed at the prompt that are not blank: not those of `profile.pj` or of a script, so that a script of ten thousand lines never runs a handler ten thousand times; not the preview (FR-66) nor `$prompt`. `line-start` runs after the history expansion (FR-11), before the line; a handler that fails does not prevent it, one that calls `exit n` ends the shell before it. Ctrl+C during the `line-start` handlers stops the one that runs, the next ones still run, then the line is cancelled before it starts: it does not run, `^C` is printed, the `int` handlers run with it, then the `line-end` handlers with `cancelled` `true`, `succeeded` `false` and a `duration` of zero; `$?` stays that of the line before. A Ctrl+C that came before, while the prompt was computed or a `job-end` handler ran, cancels nothing. `line-end` runs after the line whatever its outcome, after the `int` or `err` handlers of the line and before the next prompt is computed (FR-79); not after `exit`, when the `exit` handlers run. They receive `LineStartEvent(name, line)` and `LineEndEvent(name, line, duration, succeeded, cancelled)`: `duration` the time the line took, from its start to its end, `succeeded` its `$?` (`false` when Ctrl+C cancelled it), `cancelled` `true` when Ctrl+C cancelled it.
- **`job-end`: a background job has ended** (FR-75). The handlers run as soon as the process ends and no line runs, not at the next prompt, one job after the other, on a thread of their own: the shell may be waiting for a line. They never run while a line does, so that a `cd`, an `env --set` or an assignment of theirs never changes the session under it: a job that ends during a line is handled when the line has ended, with its handlers, and before the next line; in a script, between two lines. When the shell ends by itself (`exit`, Ctrl+D, the end of the input or of a script, the error or the Ctrl+C that stops a script), the handlers of the jobs that have already ended run first, then the `exit` handlers, even for a job that ended during the last line; a job that ends after that runs none. After a signal they do not run: the time limit belongs to the `exit` handlers. `$prompt` (FR-79) and the preview (FR-66) are evaluated outside of the turn, since they never wait while the user types: they may read a directory or a variable that a `job-end` handler is changing, and the next prompt sees the change whole. The prompt shows while they run, and a line typed meanwhile waits for them: `the line waits for the job-end handlers that run (Ctrl+C stops the one that runs)`. Ctrl+C at the prompt, or while a line waits, stops the handler that runs, under the supervisor (FR-56), and cancels no line; a job that ends while the handlers of a job before still run prints `on-event: job 2 has ended; its job-end handlers wait for those that still run (Ctrl+C at the prompt stops the one that runs)`, and its handlers run after them. A line that waits for a `job-end` handler (a latch that the handler counts down) therefore waits until Ctrl+C. In the interactive shell, what they show is printed above the line being typed, as JLine prints its own asynchronous messages; in a script, it goes to the outputs of the script, as long as the script has not ended. The notice `[1] done …` before the next prompt stays. The handlers receive `JobEvent(name, line, job)`: `line` the command of the job, `job` the `Job` record as `jobs` shows it (`id`, `pid`, `command`, `start`, `running` `false`, `exitCode`). What a native command run by a handler writes by itself, or a non-blocking error of a pipeline the handler runs, is not gathered: it goes straight to the terminal.
- CA: `on-event exit { "bye" } --name bye` then `exit` prints `bye`; `$tmp = Files.createTempDirectory("build"); on-event exit { (rm -r $tmp) } --name tmp` then Ctrl+D removes the folder; a handler of `profile.pj` and one of the prompt run in the order prompt, then profile, and `on-event` shows their origins `prompt` and `profile.pj:2`; `on-event exit { "v2" } --name tmp` replaces `tmp` at its place; `on-event --event exit,int --action { "bye" } --name bye` then `on-event --event exit --action { "bye" } --name bye` leaves `bye` a handler of `exit` only; `on-event --remove tmp,jobs` removes both, `on-event --remove absent` succeeds without removing anything, in a script too, which goes on; `on-event exit { 1 }` is refused with a message that shows `--name`; `--name 1x` and `--name "a b"` are refused; `--name exit` is accepted, and `--remove exit` then removes that handler only; with `POWERJ_ON_EVENT_WARN_REPLACE` at `true`, a replacement prints the warning and the line succeeds; at `false`, `1`, `yes` or without the variable, nothing is printed, and nothing fails; `on-event | where { $_.events.contains("exit") }` keeps the handlers of `exit`; Tab after `on-event --remove ` offers the names of the handlers only, after a comma those not written yet; `on-event Exit { 1 } --name a` gives `unknown event "Exit" (events: exit, int, err, cd, line-start, line-end, job-end)`; `on-event exit "bye" --name a` shows how to write a block; `on-event exit { (a, b) -> a } --name a` is refused; `on-event exit { "abc".charAt(10) } --name bad` then `exit` prints `on-event exit bad (prompt): …` and the shell ends; `powerj -c 'on-event exit { (exit 5) } --name five; "done"'` ends with 5; `powerj deploy.pj` whose line 3 is `Files.readString(Path.of("absent"))` runs `on-event exit { e -> e.error.getClass().simpleName } --name report` (`NoSuchFileException`) and ends with 1; `kill -TERM` to `powerj -c 'on-event exit { e -> "cleanup " + e.signal } --name cleanup; Thread.sleep(60000)'` prints `cleanup TERM` and the code is 143; with `sh -c "sleep 60"` instead of `Thread.sleep(60000)`, the `sleep` has ended when `cleanup TERM` is printed, and no line after it runs; with `POWERJ_EXIT_TIMEOUT_MS=500`, a handler `{ Thread.sleep(60000) }` delays the end after `SIGTERM` by about half a second.
- CA (`int`): `on-event int { e -> "cancelled: " + e.line } --name notice`, then `Thread.sleep(60000)` and Ctrl+C prints `^C`, then `cancelled: Thread.sleep(60000)`, then the prompt; Ctrl+C while a line is typed prints nothing more; a script `on-event int { "int" } --name notice`, `Thread.sleep(60000)`, `"next"`, with Ctrl+C during the second line, prints `int` then `next` and ends with 0; without the handler it ends with 130, and its `on-event exit { e -> e.signal } --name why` prints `INT`; with `on-event int { (exit 3) } --name stop` it ends with 3.
- CA (`err`): `on-event err { e -> "failed " + e.exitCode + ", exit " + $exit } --name report` then `sh -c "exit 3"` prints `failed 3, exit 3`, and `$exit` is still 3 after it; `sh -c "exit 3" || "fallback"` prints no `failed`; `on-event err --type IOException { e -> e.error.getClass().simpleName } --name io` then `Files.readString(Path.of("absent"))` prints the error, then `NoSuchFileException`; a handler with `--type IllegalStateException` does not run for it, nor one with `--type IOException` for `sh -c "exit 3"`; `--type IOException,IllegalStateException` runs for either; `on-event err --type Nope { 1 } --name a`, `--type String` and `on-event exit --type IOException { 1 } --name a` are refused; a script whose line 2 is `Files.readString(Path.of("absent"))` with `on-event err { "err" } --name e` and `on-event exit { "exit" } --name x` prints `err`, then `exit`, and ends with 1; with `on-event err { (exit 5) } --name stop` it ends with 5.
- CA (`cd`): `on-event cd { e -> "now in " + e.directory.fileName } --name where` then `cd src` prints `now in src`, and `cd -` prints the name of the directory before; `cd .` and `cd absent` print no `now in`; with `$seen = new java.util.ArrayList()` and `on-event cd { e -> $seen.add(e) ? null : null } --name seen`, `cd src && $seen.size()` prints `1`; a `cd ..` inside a `cd` handler runs no handler; a `cd` in `profile.pj` or in a script runs the handlers.
- CA (`cd` at startup): with `on-event cd { e -> "in " + e.directory.fileName + ", from " + e.previous } --name where` in `profile.pj`, `powerj` started in `demo` prints `in demo, from null` once, before the first prompt; with `cd demo` in the profile after the declaration, it prints `in demo, from …` once, for that `cd`, and nothing at startup; `powerj -c "1"` and `powerj --no-profile` print nothing; with `$state = new java.util.HashMap()`, `on-event cd { e -> $state.put("where", "" + e.directory.fileName) } --name where` and `$prompt = { $state.get("where") + "> " }` in the profile, the first prompt is `demo> `.
- CA (`line-start`, `line-end`): `on-event line-start { e -> "start: " + e.line } --name start` and `on-event line-end { e -> "end: " + e.succeeded + " " + e.duration.toMillis() + " ms" } --name end`, then `40 + 2` prints `start: 40 + 2`, `42`, then `end: true …`; an empty line prints neither; `Files.readString(Path.of("absent"))` with an `err` handler prints the error, the `err` handler, then `end: false …`; `Thread.sleep(60000)` and Ctrl+C prints `^C`, the `int` handlers, then a `line-end` handler that shows `e.cancelled` prints `true`; a `line-end` handler `{ Thread.sleep(60000) } --name slow` delays the prompt until Ctrl+C, which prints `on-event line-end slow (prompt): interrupted`, then the next handler runs and the prompt comes back; a profile or a script with these handlers runs none of them for its own lines.
- CA (`job-end`): `on-event job-end { e -> "job " + e.job.id + " ended, exit " + e.job.exitCode } --name jobs-done` then `sh -c "sleep 1; exit 3" &` prints `job 1 ended, exit 3` about one second later, above the line being typed, without Enter; `[1] done sh -c "sleep 1; exit 3" (exit 3)` is printed before the next prompt all the same; with `sh -c "sleep 1" &` then `Thread.sleep(3000)`, `job 1 ended, …` comes after the line has ended, and in a script whose last line is that `Thread.sleep(3000)`, it comes before the output of the `exit` handlers; a handler `{ Thread.sleep(60000) } --name slow` is stopped by Ctrl+C at the prompt (`on-event job-end slow (prompt): interrupted`), and the next line is not cancelled.

**FR-83 — Subshell `$( … )`.** Status: done (#269, plan `docs/plans/subshell.md`). `$( statements )` runs a list of statements on a **copy of the shell's state**, in the same process and on the same thread, and gives what they emit. What it changes in that copy (the current directory, the environment, the variables, the imports) is forgotten when it ends, as in bash's `( … )` and `$( … )`:

```
cd /home/peter
$a = "Hello.txt"
$b = $(cd /tmp; $c = $a; $a = "goodbye.txt"; $c; $a; $pwd)
$pwd           # /home/peter
$a             # Hello.txt
$b             # Hello.txt, goodbye.txt, /tmp
```

- **Where.** Wherever a value may stand: alone on a line, at the head of a pipeline, as an argument (`echo $(pwd)`) or a piece of one (`$(cd build; $pwd)/out` is one argument, FR-32c), in an expression (`$(cd sub; $pwd).fileName`), and in a string (`"in $(cd sub; $pwd.fileName)"`). A group `( … )` is unchanged: it holds one pipeline and isolates nothing.
- **Statements.** As on a line (FR-04c): `;`, `&&`, `||`; a line break is a `;`, except after `|`, `&&` or `||` (blank lines after them included) and inside a block, a group or a string (FR-02); an error there names it `line break`. A line whose first character that is not a blank is `#` is a comment, as in a script (FR-04d); its brackets and quotes must be balanced, since the `)` that ends the subshell is found first. An assignment and a redirection (`> file`) are statements of the subshell; a statement whose output is redirected adds nothing to the value.
- **One expression is read as in parentheses.** When the whole content is one expression, on one line, it is that expression: `"$($n > 1)"` compares, `$($a && $b)` is a logical and, `$(1 + 2)` gives 3, as before FR-83. Otherwise it is a list of statements: `$($ok && mvn package)` and `$($ok && pwd)` run the command when `$ok` is true (a bare name that a line reads as a command makes it statements, and so does a file name after `>`: `$("hello" > hello.txt)` writes the file), and `$(` line break `$x` line break `-1` line break `)` is two statements, as two lines would be.
- **Value.** All the values that its statements emit, in order: none gives `null`, one gives that object, several give a list, as a group does (FR-32). A list that a statement emits stays one object, as at the end of a line (FR-36d): `$(ls | map { $_.name })` gives the names, `$((ls)*.name; "x")` a list of two, the names and `x`. Nothing is displayed. `touch` and `mkdir` emit what they create (FR-72), so it is part of the value.
- **Success.** That of the last statement that ran (FR-04c): `$(sh -c "exit 3") || "failed"` prints `failed`; `$?` is then the success of the subshell. `exit n` ends the subshell only, with the success `n == 0`, and the shell goes on; `$exit` stays the exit code of the last native command (a native command run inside counts: `$last` and `$exit` are the subshell's last). The errors the subshell kept are added to `$errors`. A blocking error ends its statement, and the next one runs by its connector, as on a line. Ctrl+C cancels the subshell and the line that holds it.
- **What is copied, shared, refused.**

| State | In `$( )` |
|---|---|
| Current, previous and config directory; environment | copied |
| Variables | the map is copied; the objects are shared: `$l.add(x)` inside changes the list outside, as a file written inside stays written |
| Imports | copied: an `import` inside is forgotten at the end |
| `$?`, `$last`, `$exit`, `$errors` | copied at the start; at the end the shell takes the subshell's outcome |
| Background jobs | shared: `cmd &` inside is a job of the shell, started in the subshell's directory |
| Handlers of `on-event` | not copied: see below |
| `mod-load` | refused: modules belong to the JVM |

- **Blocks.** A block called in a subshell runs there, wherever it was made: `$f = { $pwd.fileName }; $(cd sub; $f())` gives `sub`. A block made in a subshell and called outside runs in the shell, in a line as in `$prompt` or a handler of `on-event`. A subshell in a block sees the block's locals and parameters (`{ d -> $(cd $d && $pwd) }`).
- **`on-event` in a subshell.** The handlers of the shell do not run in it: a `cd` inside runs no `cd` handler of the shell, a failure inside no `err` handler of the shell (the line that holds the `$( )` runs them by its own rule, FR-82), an `exit` inside no `exit` handler of the shell. A subshell may declare its own handlers of `exit`, `cd` and `err`; they run only for what happens in it, `on-event` there lists only them, and they are gone at its end. `line-start`, `line-end`, `job-end` and `int` never happen in a subshell and are refused there. What a handler of the subshell returns is displayed, not part of the value.
  - `exit` runs when the subshell ends, whatever the way: its last statement, `exit n`, a blocking error, Ctrl+C, the last declared first, like a `finally`. `ExitEvent.exitCode` is `n` after `exit n`, 130 after Ctrl+C (`signal` is then `"INT"`, also when the terminal's SIGINT ended its last native command first, with 130), the code of the last statement if it was a native command, otherwise 0 on success and 1 on failure; `error` is the blocking error of the last statement, if any.
  - `cd` runs for a `cd` of the subshell, at once, before its next statement.
  - `err` runs when the last statement that ran failed and no `&&` or `||` tested it (FR-82), before the `exit` handlers.
  ```
  $(
      $tmp = Files.createTempDirectory("build")
      on-event exit { Files.delete($tmp) } --name tmp
      cd $tmp && …
  )
  ```
- **Elsewhere.** A subshell that `$prompt` or a handler of the shell runs records its own `$?`, `$last` and errors while it runs, and runs its own handlers; the shell keeps nothing of it, as of anything they run (FR-79). In preview (FR-66), a redirection or a `&` of a statement inside stops the preview before it touches a file.
- **Not isolated** (ADR 0005, no sandbox): system properties, static fields, `Locale.setDefault`, files, processes. `Path.of("x")` in a Java call resolves against the JVM's directory, not `$pwd`, inside a subshell as outside. `$( … ) &` is refused: `&` applies to native commands only (FR-75).
- CA: `$(cd sub && $pwd)` gives `…/sub`, then `$pwd` is unchanged; after `$(env --set X 1)`, `X` is not in `env`; after `$(import java.util.zip.*)`, `CRC32` is unknown; `$(sh -c "exit 3") || "f"` prints `f`; `$(exit 4)` leaves the shell running and `$?` false; `$l = new java.util.ArrayList(); $($l.add(1); $l = null); $l.size()` gives `1`; `$(on-event exit { "bye" } --name b; "x")` prints `bye` and gives `x`; `$(on-event line-end { 1 } --name e)` is refused; Ctrl+C during `$(on-event exit { e -> e.signal } --name b; sleep 30)` prints `INT`.

### 3.2 Line editing

**FR-05 — Editing.** Emacs editing by default (←/→, Home/End, Ctrl+←/→ by word, Ctrl+W, Ctrl+K, Ctrl+U), based on JLine 3.

**FR-06 — History navigation.** ↑/↓ cycle through previous commands. If the beginning of a line has been typed, ↑/↓ only offer entries that start with that prefix.
- CA: after `ls -r` and `git status`, typing `gi` then ↑ displays `git status`.

**FR-07 — Reverse search (Ctrl+R).** Ctrl+R opens an incremental search `(reverse-i-search)'…':` in the history; repeated Ctrl+R goes back to the previous occurrence, Ctrl+S moves forward, Enter executes, Esc/→ retrieves the line for editing, Ctrl+G cancels.
- CA: after 3 commands including `ls --filter *.txt`, Ctrl+R then `txt` displays that command.

**FR-08 — Syntax highlighting.** While typing: cmdlet (green), native command (cyan), unknown command (red), options (gray), strings (yellow), variables (magenta).

**FR-66 — Preview mode.** Like the modes of vi, the line editor has two modes: **normal** (default) and **preview**. **Alt+V** ("View") switches from one to the other, keeping the line being typed; the mode stays from one command to the next until the next switch. In preview mode, the **prompt** shows it, `PJ? <directory>> ` instead of `PJ <directory>> ` (`PJ?` in cyan on a terminal with colors); the continuation prompt `>> ` does not change. Ctrl+Esc was ruled out: Windows keeps it for the Start menu and most terminals send it as a plain Esc. Under macOS, Alt+V needs the terminal's option "Use Option as Meta key".

In preview mode, **each change of the line evaluates it in the background**, and its first results are shown **below the line**, without pressing Enter:

```text
PJ? C:\dev> ls -r --filter *.java | where { f -> f.size > 10kb } | map { f -> f.na█
── String · 10+ ─────────────────────────────────────────────────────────────
Parser.java
Interpreter.java
…
```

- **Banner:** type of the values (simple name of their common class, otherwise `Object`) and their number, `10+` when there are more; `no result` (the line has no result); `partial · 50 objects max per stage` when a stage was cut (see *Limit per stage*); the number of non-blocking errors (objects skipped) when there are some; `⚠ reads files as you type` when the line read a file or listed a folder (see *Reading files*). Then at most 10 values in the usual display format (tables for records, FR-30), cut to the terminal width (12 lines at most).
- **Evaluation:** starts 60 ms after the last key (typing fast does not start one evaluation per key), stops at the 10th value (the next ones are not computed: `ls -r /` answers at once), and after the **deadline**, 400 ms by default (see *Settings*): the values already received are then shown, with `+`, or, if there are none, the *timeout* banner below. A new key cancels the running evaluation (cancellation mechanism of §3.14). The evaluation that does not react to the cancellation (Java loop without callback, e.g. `LongStream.range(0, Long.MAX_VALUE).sum()`) keeps its thread busy: the preview no longer refreshes until it ends; Alt+V, then normal input, remain available.
- **Limit per stage.** In a preview, each stage but the last sends at most **50 objects** to the next one (see *Settings*); the 51st stops the stage, which closes its output as one that has finished does. The next stage reads a normal end of its input, so a stage that emits only when its input has ended (`sort`, `group`) emits what it has: `ls -r | group ext` answers at once on a tree of any size. The values are the real ones of the first objects, not of all of them (a count or a sort made of 50 files is not the real one), so the banner says `partial · 50 objects max per stage` as soon as a stage was cut. The last stage is not limited: the preview already stops at the 10th value. The limit exists only in a preview: executing the line (Enter) is not limited.
- **Timeout.** If the deadline stops the evaluation **before any value** (a blocking stage whose input has not ended), the banner does not say `no result`, which is for a line that really has none: it says what happened and offers the two settings, with the keys that change them:

  ```text
  ── timed out after 400 ms · [duration 400 ms]  max/stage 50 · Alt+◄► choose, Alt+▲▼ change ───
  ```

  **Alt+◄** and **Alt+►** choose the setting (the chosen one is between brackets, in reverse video), **Alt+▲** and **Alt+▼** change it by one step (duration: 200, 400, 800, 1600, 3200, 5000 ms; objects per stage: 10, 20, 50, 100, 500, 1000, 5000). Each change is written to the session variables below and the line is previewed again, in the preview mode: nothing to open and nothing to leave. A setting at the end of its steps shows `(max)`. On a narrow terminal the brief form `── timed out · [400 ms]  50/stage · Alt+◄►▲▼` keeps the settings and cuts the help. The same menu is available **under the banner of values**, partial or not (and under `no result`): the first Alt+arrow shows `[duration 400 ms]  max/stage 50 · Alt+◄► choose, Alt+▲▼ change` and changes nothing; the next ones choose and change, and the values are shown again with the new settings. The menu stays while the line, and the stage under the cursor, do not change; typing, or moving to another stage, closes it. The keys act while values or a timeout are shown; with a `preview off`, an unfinished line, an error or an empty line each one does what it did before. ▲ and ▼ alone remain the history. Where a terminal keeps Alt+arrows for itself, the settings are changed with `env --set`.
- **Settings.** Two variables of the session environment (FR-36b), read at each evaluation, so `env --set` applies at the next key:

  | Variable | Meaning | Default | Values |
  |---|---|---|---|
  | `POWERJ_PREVIEW_DEADLINE_MS` | longest evaluation of a preview, in milliseconds | `400` | a positive integer, `5000` at most (a longer deadline freezes the typing: a larger value counts as `5000`) |
  | `POWERJ_PREVIEW_STAGE_LIMIT` | objects that each stage but the last sends to the next one | `50` | a positive integer, `100000` at most |

  A value that is missing, not a number or not positive is the default one. The keys of the *Timeout* paragraph change the session variables only; nothing is written to the configuration file.
- **Stage under the cursor:** the preview shows the output of the stage where the cursor is (the line is cut before the next top-level `|`): moving the cursor into the 2nd stage shows what the 2nd stage produces, without splitting the pipeline. Cursor at the end: the whole line.
- **What runs.** Only what changes nothing:
  - the **cmdlets declared `@CmdletInfo(preview = true)`** (§4.2; default `false`). Built-in cmdlets: `ls`, `where`, `map`, `collect`, `env`, `grep`, `cat`. A cmdlet whose options can change something refines the decision with `Cmdlet.previewable(params)`: `env` is previewed, `env --set` (`--unset`, `--append`, `--prepend`) is not;
  - **expressions**, and the **Java calls of the fixed preview set**, built into PowerJ and not configurable: methods of `Object` (`toString`, `equals`, `hashCode`, `getClass`, `compareTo`); all methods of `String`, `CharSequence`, wrappers (`Integer`, `Long`…), `Math`, `StrictMath`, `BigInteger`, `BigDecimal`, `Enum`, `Optional*`, `Comparator`, `Objects`, `Pattern`, `Matcher`, `Paths`, and of the packages `java.time.*`, `java.util.stream`, `java.util.function`; `Path` (except `register`); the **reading** methods of collections, maps and iterators (`size`, `get`, `contains`, `stream`, `forEach`, `keySet`, `List.of`…, not `add`, `put`, `sort`, `remove`…, nor `parallelStream`); `Arrays` and `Collections` except their mutators (`sort`, `fill`, `shuffle`…); `Files` in read-only mode (`exists`, `size`, `isDirectory`, `readString`, `readAllLines`, `lines`, `list`, `walk`…); `Class` for its names and type tests only (not reflection); the constructors of `String`, `BigInteger`, `BigDecimal` and of the empty collections (`new ArrayList(…)`, `new HashMap()`…). Only JDK classes are concerned: a method of a third-party module never runs in a preview; record accessors always do.
- **What stops the preview:** a native command, a built-in command (`cd`, `help`, `mod-load`…), a cmdlet not declared `preview = true` or whose options change something, a Java call outside the set (including reflection, `System.exit`, a constructor outside the set), an assignment `$x = …`, a redirection, several commands (`;`, `&&`, `||`), a variable holding a stream or an iterator (it could be read only once), a command launched in the background (`&`, FR-75). The preview then **stays on its last results**, under a gray banner that says why: `⏸ preview off: native command git`, `⏸ preview off: Java call outside the preview set: Files.delete`. Typing goes on normally.
- The check is made **when the call is about to happen**, not by reading the line: it also covers the calls made in a lambda (`stream().forEach(f -> Files.delete(f))`), in a `$( … )`, in a pipeline stage running in its own thread, in a block converted to a Java function before the preview, and while the values are formatted (a stream inside a list is read under the same checks). Parallel streams (`parallel`, `parallelStream`, `Arrays.parallelSort`…) are outside the set: they would call the lambdas in other threads. The forbidden call is never made.
- **Reading files.** The policy judges `Files.readString`, `readAllBytes`, `readAllLines`, `lines`, `list`, `walk` and `find` **by their name, not by their argument**, so what they read depends on what is typed, and the line runs while it is typed. `Files.readAllBytes(Path.of("/dev/zero"))` can exhaust the memory of the process (a device has no end), a FIFO can block until the deadline, `walk` and `find` have no bound, and the reading methods of collections and iterators are allowed on any `Iterator` or `Iterable` (`next`, `forEach`, `stream`). A rule on the argument (regular files only, below a size) is **not made**: it is a known limit. Instead the preview says it: as soon as the line has used one of the seven `Files` calls above, even from a lambda, a stage in another thread or a `$( … )`, the banner of values and the banner of the timeout add `⚠ reads files as you type`. A line that only looks at files (`exists`, `size`, `isDirectory`, attributes) does not. Alt+V leaves the mode for a line that must not be run while it is typed.
- **Nothing changes during a preview:** nothing is displayed outside the preview area, non-blocking errors are only counted, `$?`, `$errors`, `$exit` and the variables are left as they are.
- **Syntax error** while typing (`ls |`): the last results stay, under a gray banner `… <message>`. **Blocking error** (`"abc".nope()`, unknown command): the message in red replaces the results.
- **Completion (Tab) in preview mode** offers only the cmdlets declared `preview = true` and the Java methods of the preview set; built-in commands and native programs are not offered.
- **Enter** executes the line normally, whatever the state of the preview (a native command included); the preview is cleared before the output. Ctrl+C clears the line and the preview.
- CA:
  - Alt+V displays `PJ? C:\dev> `; Alt+V again displays `PJ C:\dev> `; the line typed is kept;
  - in preview mode, `"abc".toUpperCase()` shows `── String · 1` then `ABC` below the line before Enter;
  - `ls` shows the table of the files with `── FileEntry · n`; adding `| where { f -> f.size > 1kb }` reduces it while typing;
  - in `java.util.List.of("alpha1", "beta2") | where { s -> s.endsWith("2") }`, cursor at the end: `String · 1` (`beta2`); Home (cursor in the 1st stage): `String · 2`;
  - `ls | git status`, `cd ..`, `env --set X 1`, `$x = 1`, `"a" > out.txt`: banner `⏸ preview off: …`, and nothing happens (no file, no variable, same directory) until Enter;
  - `ls | where { f -> Files.deleteIfExists(f.path) }`: `⏸ preview off: Java call outside the preview set: Files.deleteIfExists`, no file deleted;
  - Tab after `c` in preview mode offers `cat` and `collect`, not `cd`; after `Files.` offers `exists(`, not `delete(`.

### 3.3 History

**FR-09 — Persistence.** The history is saved in `~/.powerj/history` (UTF-8) after each command and reloaded on startup.
- CA: type 3 commands, exit, relaunch: ↑ finds them in order.

**FR-10 — Rules.** Configurable maximum size (default 10,000 entries); consecutive duplicates ignored; a line starting with a space is not recorded (sensitive commands).

**FR-11 — History commands.** `history` lists the numbered entries; `history --clear` clears the history; `!!` re-runs the last command; `!n` re-runs entry *n*; `!texte` the last command starting with `texte`. The expanded command is displayed before execution.

### 3.4 Command naming and resolution

**FR-12 — Naming rule.** Each cmdlet has **a single name**, short, lowercase:
- taken from the equivalent Unix program when one exists (`ls`, `cat`, `ps`, `find`…);
- otherwise a short word (`where`, `select`, `sort`) or a hyphenated compound word (`to-json`).

**The case matters, as in Java.** PowerJ is a shell oriented to Java, and Java is case-sensitive: what a user writes is compared exactly. This holds for the name of a
cmdlet or of a built-in command (`jobs`, not `Jobs`; a word that is neither is looked up as a program, and where the file system ignores case, on Windows and macOS, it may find one), of a variable (`$name`, not `$Name`), of a class, a method and a constant (`Math.max`, `RoundingMode.HALF_UP`),
of a property (FR-28), of an option (FR-18) and of its value when it is an enum (FR-20), of a unit and of a literal (FR-19, `true`, `false`, `null`), and of the
value of a setting (`POWERJ_LANG=fr`, `POWERJ_GLOB_IGNORE_CASE=true`). A name written in the wrong case is not understood, and the error gives the name to use
when there is one (`did you mean 'size'?`). **Four things are not names, and keep their rule**: what the system decides (the names of files on Windows and macOS, of the variables of
the environment and of the processes on Windows: PowerJ goes with the system); what the user asks for (`sort -i`, `grep -i`, `range -i`,
`POWERJ_GLOB_IGNORE_CASE`, the search of the filter box and the order of the texts of the grid window); the digits of a hexadecimal fingerprint; the answer typed to a question
(`Y` is a yes). The list of the exceptions is in `CaseSensitivityTest` and in ADR 0012.

There is **no** long form (`pj-ls`, `Get-ChildItem`…).

**FR-13 — Resolution order.** For the first word of a stage:
1. REPL built-in keyword (`exit`, `history`, `help`, `which`, `cd`, `pwd`, `import`);
2. user-defined alias;
3. **cmdlet** (built-in or provided by a module);
4. **native command** found in the `PATH` (with `PATHEXT` on Windows);
5. otherwise: error `unknown command: xxx`, with `, did you mean yyy?` when one built-in command, cmdlet or program is the obvious name: the only name that begins with the word, or else the only name within a few edits (one per three letters of the word, at most two; an exchange of two letters is one edit, the case is ignored); never a choice between several. The programs offered are the names of the `PATH` that completion has already cached: the error never waits for a scan.
- CA: `grpe x` prints `unknown command: grpe, did you mean grep?`; `gr` (grep, grid, group…) and `xyzzy` print no hint.

**FR-14 — `^` prefix.** `^name` skips steps 1 to 3 and always launches the native command: `^ls`, `^find "foo" a.txt`, `^sort data.txt`.
- CA: on Windows, `^find "x" a.txt` runs `C:\Windows\System32\find.exe`.

**FR-15 — `which`.** `which name` indicates what will be executed: `ls → cmdlet (io.powerj.cmdlets)`, `git → native C:\Program Files\Git\cmd\git.exe`, `cd → built-in command`.

**FR-16 — Withdrawn.** A `native.prefer` setting in `config.properties` was specified to let a native command take precedence over a cmdlet of the same name. It was never built and was withdrawn: `^name` (FR-14) is the way to the native program.

**FR-17 — Collisions between modules.** If a module declares a cmdlet whose name already exists, a warning is displayed at load time; the first one loaded keeps the short name, the other remains accessible as `module:name` (e.g. `docker:ps`), where `module` is the last segment of the Java module name (`com.example.greet` → `greet:greet`); when another loaded module already has that last segment (`org.other.greet`), the whole module name is the prefix (`org.other.greet:greet`), and if that is taken too (a module named `greet`), the name followed by `-2`, `-3`… (`greet-2:greet`), so that two modules never share a qualified name; the warning and `mod-list` show the name that works. A cmdlet named after a built-in command (`cd`, `help`, `mod-load`…) is ignored with a warning: it could never be called.

### 3.5 Parameters

**FR-18 — Option syntax (Unix style).**

| Form | Example |
|---|---|
| Short option | `-r` |
| Grouped short options | `-ra` (= `-r -a`) |
| Long option | `--recurse` |
| Value separated or with `=` | `--filter *.java`, `--filter=*.java` |
| Positional | `ls C:\temp` |
| End of options | `ls -- -file-starting-with-a-dash` |

**A word that starts with `-` is an option**, except a negative number (`-5`, `-1.5`) and `-` alone, **even between double quotes**: the binder sees the text, not how it was written. A value that starts with `-` therefore comes after `--`, which ends the options of the command: `env --set MAVEN_OPTS -- -Xmx2g`, `grep -- -x notes.txt`. Without it, `env --set MAVEN_OPTS -Xmx2g` and `env --set MAVEN_OPTS "-Xmx2g"` are refused (`env: unknown option -X (short options: -s)`). Single quotes are no way out: they are not quotes in PowerJ and stay in the argument, so `env --set MAVEN_OPTS '-Xmx2g'` gives the value `'-Xmx2g'`, quotes included, without an error.

Option names are **case-sensitive** (`--recurse`; `--Recurse` is refused with `ls: unknown option --Recurse, did you mean --recurse?`); and the name is **exact**: the one the help shows. A long option is not abbreviated (`--rec` is refused with `ls: unknown option --rec, did you mean --recurse?`; Tab completes the beginning of a name, FR-23), and the hyphens are part of it (`--maxdepth` is not `--max-depth`).

**FR-19 — Unit literals.** Sizes `512b 2kb 500mb 1gb` (multiples of 1024) and durations `30s 5m 2h 7d` are language literals, usable both as options and in expressions. The units are written in lower case: `2MB` is no literal (`invalid number: 2MB (units: b kb mb gb tb, ms s m h d)`). A word that starts with a digit but has not the shape of a number or of a literal (`7z`, `7z.exe`, `2to3`) is not a literal: in command position it is the name of a program, looked up as any other (`7z archive.zip`). A program named like a literal (`7d`) is run by its path (`./7d`).

**FR-20 — Conversion and validation.** Values are converted to the declared type of the parameter (`Path`, `int`, `long`, `Duration`, `Instant`, enum, `boolean`…). Missing mandatory option, unconvertible value or unknown option → explicit error before execution, with a suggestion (`ls: unknown option --recurce, did you mean --recurse?`). The case matters: a `boolean` is `true` or `false` and nothing else (`--recurse=yes`, `=1`, `=TRUE` are refused: `ls: --recurse expects true or false, not 'yes'`), and an enum is its **lower-case name** (`perf --view stages`), as the help, the completion (FR-23) and the error message show it.

**FR-18b — One meaning per short option.** A letter that the user types in many commands means the same thing in all of them, so
that the habit of one command is right in the next. The letters below are reserved: a built-in cmdlet that has the option uses this letter for it,
and uses the letter for nothing else. `CmdletOptionLettersTest` holds the table and fails on a cmdlet that gives a reserved letter another meaning.

| Letter | Long form | Meaning |
|---|---|---|
| `-r` | `--recurse` | Walks the subfolders. |
| `-n` | `--dry-run` | Says what would be done, does nothing. |
| `-f` | `--force` | Goes past a refusal (an existing target, a protected path). |
| `-v` | `--verbose` | Reports each object acted on. |
| `-p` | `--parallel` | Reads `n` files or folders at the same time. |
| `-i` | `--ignore-case` | Compares ignoring case. |
| `-a` | `--all` | Shows what is hidden by default: hidden files, or the lines `perf` drops. |
| `-l` | `--lines` | One object per line. |

Four exceptions follow the GNU program of the same name, whose habit is older than PowerJ's: `grep -v` is `--invert` (`grep` has no verbose
mode), `cat -n` is `--numbered`, `mkdir -p` is `--parents` (neither has a dry run or a parallel walk), and `ls -f` is `--filter` (`ls` changes
nothing, so there is nothing to force). Other letters (`-d`, `-c`, `-s`, `-k`, `-o`…) are chosen by each cmdlet, within a family of cmdlets
(`-d` is `--delimiter` in `from-csv` and `to-csv`). An option that is rare or takes a block has no short form (`join --right`, `join --left`,
`group --no-items`). A module's cmdlets are not checked, but are asked to follow the table.
- CA: `help join` shows no `-r`; `join -r { … }` is refused with `unknown option -r`; `ls --max-depth 2` lists a folder and its subfolders, not deeper.

### 3.6 Completion (Tab)

**FR-21 — Command completion.** In command position, Tab offers: built-in keywords, aliases, cmdlets, then executables from the `PATH` (cache refreshed in the background). The menu indicates the kind: `ls [pj]`, `cd [internal]`, `less [native]` (in French: `[interne]`, `[natif]`). After `^`, only native executables are offered.
- CA: `l<Tab>` offers `ls [pj]` then the native commands starting with `l`.

**FR-22 — Option completion.** After `-` or `--`, Tab offers the options of the current command with their description, **excluding those already typed**. Options are read from the cmdlet metadata: a third-party cmdlet is therefore completed without any extra code.
- CA: `ls --<Tab>` offers `--all --filter --recurse`.

**FR-23 — Value completion.** Depending on the parameter type: enum → constants, in lower case; `Path` or positional text → file paths; `boolean` → nothing. A path containing a space is inserted between quotes with Java escapes. After `mod-load`, only folders and `.jar` files are offered. A cmdlet will be able to provide its own completion via `@Completion(MonCompleteur.class)` (after v1).

**FR-24 — Property and variable completion.** After `$` → defined variables. After `$_.` in a `{ }` block → components of the record produced by the previous stage (static output type of the upstream cmdlet). After `$var.` → components of the type of the value of `$var`.
- CA: `ls | where { $_.<Tab>` offers `name size modified path dir ext`.

**FR-24b — Java completion.** In a Java expression (§3.13):
- after `java.` / `javax.` / a package name → subpackages and public classes (index of the exported packages of the runtime and of loaded modules);
- after `Class.` → **static** methods and fields;
- after `$x.` or `expr().` → public methods and properties (getters, fields) of the actual type of the value, or of the known static return type;
- after `new ` → instantiable classes; after `import ` → packages and classes.

The menu displays the signature (`of(E...) : List<E>`). Imported classes (§FR-47) are offered by their simple name.
- CA: `java.util.Li<Tab>` offers `List LinkedList …`; `List.<Tab>` offers `of copyOf`; `$l = List.of(1); $l.<Tab>` offers `size() get(int) stream() …`.

**FR-25 — Native command arguments.** Tab completes file paths, for the native commands and for the cmdlets whose positional argument is a path: typed `Path` or `String`, a `List` of them, or marked `@Option(path = true)` when it is typed `Object` because it also takes a block (`rm`, `cp`, `mv`, `mkdir`, `touch`: `rm f` + Tab offers `files/` and `fichier.txt`). A cmdlet whose positional argument is a key, a column or a condition (`sort`, `select`, `where`) offers no file. The names are matched without regard to case on **Windows and macOS**, whose file systems do not tell `docs` from `Docs` (`doc` + Tab offers `Docs/`), and in the case they are written on Linux. It is the same rule as the one that compares the protected paths of `rm` and `mv` with the paths typed; the wildcards keep their own (FR-40).

**FR-26 — Ergonomics.** First Tab: completes the common prefix; next Tab: menu of candidates, Tab/Shift+Tab to move through it; each candidate displays a short description (cmdlet synopsis, option type). Response time < 50 ms.

### 3.7 Object model

**FR-27 — Any Java object.** Any Java object can flow through a pipeline or be stored in a variable: records, `String`, numbers, `List`, `Map`, `java.io.File`, `LocalDate`, objects from a third-party module…

**Records remain the recommended format** for cmdlet outputs (table display, attribute completion, automatic documentation), but they are not mandatory: a cmdlet can produce any type.

**FR-28 — Access to attributes and methods.**
- `$x.name` (without parentheses) is a **property**, resolved in this order; **the case of the name matters** (`size` is not `Size`, and a name that differs from a property only by its case is answered with that property: `FileEntry has no property 'Size' (did you mean 'size'?)`):
  1. record component `name()`;
  2. getter `getNom()` or `isNom()` (boolean): the name of the property is the one of the getter without its prefix, its first letter lower-case unless the second is a capital too, as for a JavaBean (`getName()` is `name`, `getURL()` is `URL`), and only that name finds it (`Name` and `url` do not);
  3. public field `name`;
  4. on a `Map`: value associated with the key `"name"`.
- The same rule holds for the name of a property that is an argument of a cmdlet (`sort size`, `--property path.fileName`, `select name`, `grid --columns name,size`): the case matters.
- `$x.name(args)` (with parentheses) is always a **method call** (§3.13).
- Access can be chained: `$x.path.parent`, `$f.toPath().fileName`.
- **`.` always applies to the object itself**, as in Java: on a list, `$f.size()` is the number of elements and `$f.empty` calls `isEmpty()`.
- **`*.` (the "spread" operator, as in Groovy) applies to each element** and returns the list of results: `$f*.name` (names of all files), `$f*.size`, `$f*.name*.toUpperCase()`, `$f*.name.size()` (number of names). A single value counts as one element, `null` as none: `(ls -r)*.name` always gives a list, even with a single file.
- `$f.name` on a list is an explicit error: `List has no property 'name' (for each element: *.name)`. In a pipeline, the equivalent of `*.` is `map`: `ls | map FileEntry::name`.
- Indexing: `$f[0]`, `$f[-1]` on `List`, array or `String`; `$m['key']` on `Map`.
- Nonexistent property → error `FileEntry has no property 'siz' (properties: name, size, …)`; if a method with that name exists, the message says so: `String has no property 'length' (method: length())`.

**FR-29 — Introspection.** `help members` on a value (`$f | help members` or `help members FileEntry`) lists the components: name, type, description (Javadoc / `@Doc` annotation).

**FR-30 — Default display.** At the end of a pipeline, each object is displayed according to its type:
- **record**: as a table if ≤ 5 displayable components (aligned columns, width adapted to the terminal), otherwise as a `name : value` list; a record can declare its columns via `@Display(columns = {"name", "size", "modified"})`;
- **`Row`** (output of `select`, FR-69): successive rows with the same columns form one table, whatever the number of columns;
- **`Map`**: `key / value` table;
- **scalars** (`String`, numbers, booleans, dates, `Path`, enums): readable form; the line breaks of a text are kept, also in a table cell or a redirected file (`cat a.txt -t`, `cat a.txt -c | map { $_.content } > copie.txt`), and a text that already ends with a line break gets no other one (the copy is identical to the file);
- **other objects**: `toString()`; `help members` lets you explore their properties.

**The text of a size, a date and a duration** is the same in the terminal, in the grid (FR-77) and in the exports; it is written by one class, `io.powerj.text.Formats`. A **size** (`@Bytes`) is in multiples of 1024 with one decimal and the decimal separator of the language (`14.2 KB`, `14,2 KB`). A **date** is `yyyy-MM-dd HH:mm`, local time. A **duration** is `1 min 30 s` from a minute on, `1.500 s` to the millisecond, `2.0 µs` under a millisecond and `150 ns` under a microsecond: the words follow the language, the **decimal point never does**, because the same text is what `"$d"` interpolates and what an argument receives.

Successive objects of the same record type are grouped in the same table.

**FR-30b — Unrolling collections.** When a pipeline stage produces an `Iterable` (`List`, `Set`…), an array, a stream (`Stream`, `IntStream`, `LongStream`, `DoubleStream`: boxed elements), an `Iterator` or an `Optional` (and `OptionalInt`, `OptionalLong`, `OptionalDouble`), its elements are **emitted one by one** into the stream (empty `Optional` → nothing). A stream displayed directly (`IntStream.range(0, 3)`) likewise shows its elements. `String` and `Map` are **never** unrolled, nor is the list produced by `collect` (FR-36d).
In an **assignment**, the object is kept as is:

```text
PJ> java.util.List.of("apple", "banana", "orange") | where { $_.contains("b") }
banana
PJ> $l = java.util.List.of("apple", "banana")
PJ> $l.size()
2
PJ> $l | where { $_.length() > 5 }
banana
```

Unrolling is lazy for `Stream` and `Iterator` (no materialization in memory).

Sizes and durations in readable format (`14.2 KB`, `2 h 05 min`; the decimal separator follows the language, `14,2 KB` in French, FR-61), dates in local time.

### 3.8 Expression language

**FR-31 — Variables.** `$name = <pipeline>` assigns the result (one object → the object; several → list; none → `null`). Automatic variables: `$_` (current object), `$last` (metadata of the last native command), `$exit` (its return code), `$?` (success of the last command), `$errors` (recent errors), `$home`, `$pwd`. The interactive shell also sets `$POWERJ_MODE_CURRENT` (mode of the line editor) and `$ansi` (colors), and reads `$prompt` (FR-79).

**FR-32 — Literals.** As in Java, with a few shell additions:
- **strings** between double quotes, with **Java escapes**: `\\` for a backslash, `\"`, `\n`, `\t`, `\uXXXX` → `"C:\\Users\\yves"`; interpolation `$var` and `$( … )`, an expression or a subshell (FR-83) (`\$` for a literal `$`); text blocks `"""…"""`;
- **characters** between single quotes: `'a'`, `'\n'` (type `char`, as in Java);
- integers, decimals, `true`/`false`/`null`, sizes and durations (FR-19), `now`, lists `[1, 2, 3]`.

**FR-32b — Unquoted command arguments.** A command argument written **without quotes** (`cd C:\Users`, `ls D:\photos`, `git log -n 5`) is taken **as is**: the backslash is not an escape character there, which makes it possible to type Windows paths naturally. Java escapes only apply **inside quotes**. An argument containing spaces is put between quotes, doubling the backslashes: `cd "C:\\Program Files"`.

**FR-32c — Compound words.** Pieces written **without a blank between them** form **one** argument, as in a Unix shell. A piece is plain text, a text in double quotes (with its escapes and interpolations), a variable or a subshell `$( … )` (FR-83): `"my docs"/*`, `$dir/*.txt`, `--message="a b"`, `x"y"z`, `"a""b"`, `"$home"/docs`, `$(cd build; $pwd)/out`.
- The argument is the **text** of its pieces one after the other. A word of **one** piece is as before: a lone variable keeps its value and its type (a cmdlet can receive a `FileEntry`), a lone text stays a `String`.
- A variable is a piece at the start of the word, or right after a quoted text or another variable (`$a$b`, `"a"$b`). In the middle of plain text `$` is a plain character, as before (`grep foo$`, `echo a$b`). A subshell `$( … )` is a piece **wherever it is**, in the middle of plain text too: `x$(pwd)/y` and `log-$(1 + 1)-x` are one argument each. `$d.txt`, `"x".txt` and `$( … ).txt` are still the property `txt` of the value (FR-28): write `"$d.txt"`.
- A blank, `;`, `|`, `>`, `&&`, `&` (background, FR-75), a group `( )` and a block `{ }` end the word, as before. A Java call and the call of a block `$f(…)` (FR-80) end the word when they start it (`$f(1)/y` is two arguments); after a quoted text or a variable, the word goes on (`"a"$f(1)/y` and `$a$o.m()/y` are one argument). The name of a command is never glued, and a line that **starts** with a text is still an expression (`"hello" > file.txt`, `"a" + "b"`).
- Only the characters of the **plain-text** pieces are wildcards (FR-40): what a quoted text or a variable holds is literal. This holds for the file cmdlets as for the native programs: `rm "a?.txt"` removes the file of that name only (the shell hands a path option typed `Object` the word with its quoted wildcards marked, `GlobArgument`). `~` is the home folder (FR-62) at the start of the first piece if it is unquoted and followed by a slash (`~/"x"`).
- The target of a redirection is such a word too: `"x" > "my docs"/out.txt`.
- CA: in a folder `my docs` holding `a.txt` and `b.txt`: `^printf "[%s]" "my docs"/*` prints `[my docs/a.txt][my docs/b.txt]`; `^printf "[%s]" --message="a b"` prints `[--message=a b]`; `^echo x"y"z` prints `xyz`; `^echo "nowhere"/*` prints `nowhere/*` and never lists `/`.

**FR-33 — Operators in `{ }`: Java syntax.** Blocks use Java operators; for everything else (patterns, regular expressions, membership…), you call **the Java methods** of the objects (§3.13). There is no shell-specific operator such as `like` or `-match`.

| Category | Operators | Semantics |
|---|---|---|
| Equality | `==  !=` | **Value** equality (`Objects.equals`), not reference; numbers compared by value (`1 == 1L`). |
| Ordering | `<  <=  >  >=` | Numbers by value; other types via `Comparable.compareTo` (dates, `Duration`, strings…). |
| Logical | `&&  \|\|  !` | Short-circuit, as in Java. |
| Arithmetic | `+  -  *  /  %` | Java rules, with one difference: a result that does not fit in an `int` or a `long` is an **error**, not the wrong number Java gives (`100000 * 100000` is `calculation failed: 100000 * 100000 does not fit in an int`, not `1410065408`; `100000L * 100000` is `10000000000`; unit literals such as `1gb` are `long`). `BigInteger` and `BigDecimal` do not overflow. `+` concatenates if either operand is a `String`; `Instant - Duration`, `Instant + Duration` supported. |
| Ternary | `cond ? a : b` | As in Java. |

String comparisons are **case-sensitive**, as in Java (`equalsIgnoreCase`, `toLowerCase()` for the opposite).

Equivalents for common needs:

| Need | PowerJ syntax |
|---|---|
| Contains | `$_.contains("b")` |
| Starts / ends with | `$_.name.startsWith("Pa")`, `$_.name.endsWith(".java")` |
| Regular expression | `$_.matches("^[a-m].*")` (whole line) or `Pattern.compile("IPv4").matcher($_).find()` |
| Case-insensitive | `$_.toLowerCase().contains("readme")`, `$_.equalsIgnoreCase("ok")` |
| Membership | `List.of("png", "jpg").contains($_.ext)` |
| File wildcard | `FileSystems.getDefault().getPathMatcher("glob:*.java").matches($_.path.fileName)` (or the `--filter` option of `ls`) |

Note: `!` at the beginning of a line remains history expansion (FR-11); inside an expression, it is negation. In a `{ }` block, `&&` and `||` are the logical operators; outside a block, they chain commands (FR-04c).

**FR-33b — Blocks and lambdas: Java syntax first.** PowerJ favors Java syntax whenever it exists; borrowings from shells are reserved for what Java cannot express (variables `$x`, interpolation `"$x"`, `$?`, redirections, literals `10kb` / `7d`). One borrowing comes from Groovy and Kotlin rather than from shells: calling a block held by a variable as a function, `$f(a, b)` (FR-80). Java has no function type, so `$f.invoke(a, b)` would be its only form.

| Form | Example | Meaning |
|---|---|---|
| Single-parameter lambda | `{ f -> f.size > 1mb }` | `f` is the received object. Parameters without `$`, as in Java; shell variables keep their `$`: `{ f -> f.size > $min }`. |
| Multi-parameter lambda | `{ (a, b) -> a.length() - b.length() }` | For `Comparator`, `BiFunction`, `reduce`… No parameters: `{ () -> "x" }`. |
| `$_` shorthand | `{ $_.dir }` | Block with no declared parameter: `$_` is the received object (single parameter). Handy for short filters. |
| Lambda without braces | `$l.stream().map(s -> s.length())` | Only **between the parentheses of a Java call**; as a cmdlet argument, braces remain mandatory (the `>` of `->` would otherwise be a redirection). With a body in braces, `s -> { var t = s.strip(); return t.length(); }`, it is a statement lambda (FR-81). |
| Local variables | `{ p -> var s = "Hello " + p; s.toUpperCase() }` | `var name = …;`, `name = …;` and expressions run for their effect before the value of the block (FR-81). |
| Method reference | `String::length`, `Path::of`, `ArrayList::new`, `$x::equals` | As in Java: static, unbound instance, bound to an object, constructor. |

**When to use `$_`, a lambda or a method reference.** All three forms do the same thing; choose the most readable:

| Situation | Recommended form | Example |
|---|---|---|
| **Short** condition or transformation that mentions the object only once or twice | `$_` | `ls \| where { $_.dir }`, `ipconfig \| where { $_.contains("IPv4") }`, `ls \| map { $_.name }` |
| **Long** expression, or one that mentions the object several times: a meaningful name helps rereading | named lambda | `ls -r \| where { f -> f.size > 1mb && f.modified > now - 7d && !f.name.startsWith(".") }` |
| Block **nested** in another block: `$_` would denote the inner block's object, not the outer one's | named lambda (mandatory for the outer one) | `ls -r \| where { f -> List.of("md", "txt").stream().anyMatch(e -> f.name.endsWith("." + e)) }` |
| **Two or more parameters** (`Comparator`, `reduce`, `BiFunction`) | lambda | `$m.sort((a, b) -> a.length() - b.length())` |
| No parameters (`Supplier`, `Runnable`) | lambda `() ->` | `Optional.empty().orElseGet(() -> "vide")` |
| The block merely **calls a method** on the object, or passes it to a method | method reference | `ls \| map FileEntry::name`, `$l.stream().map(String::toUpperCase)`, `$noms.stream().map(Path::of)` |
| Argument of a **Java method** (`stream().filter(…)`, `sort(…)`) | lambda without braces | `$l.stream().filter(s -> s.length() > 4)` |
| Argument of a **cmdlet** (`where`, `map`) | braces mandatory | `where { f -> f.size > 1mb }` (never `where f -> …`) |
| `.pj` script meant to be reread and maintained | named lambda | `where { file -> file.ext == "log" }` |

Short rule: **`$_` for one-line filters typed at the keyboard, a named lambda as soon as the expression grows, nests or takes two parameters, a method reference when it is enough.**

- A lambda parameter shadows, in the body of the block, a class with the same name (rare case: name parameters in lowercase).
- `$a`, `$b` and `$args` (step 5) are **removed**: write a two-parameter lambda instead.
- **Strict booleans**: wherever a condition is expected (`where`, `filter`, `&&`, `||`, `!`, ternary), the value must be a `boolean`, like a Java `Predicate`. `where { f -> f.name }` is a non-terminating error (`the block must return a boolean, got String …`); write `where { f -> !f.name.isEmpty() }`. `null` is not a boolean.
- Conversions keep the `[type] value` notation: the Java form `(type) value` would be ambiguous with `(command)`.
- **Text blocks**: `"""…"""` as in Java (common indentation removed), with interpolation `$x` and `$( … )`.

**FR-80 — Calling a block held by a variable.** `$name(arguments)` calls the block held by `$name`: it is `$name.invoke(arguments)` (FR-49), written as a function call.

| Line | Result |
|---|---|
| `$hello = { p -> "Hello " + p }; $hello("Peter")` | `Hello Peter` |
| `$add = { (a, b) -> a + b }; $add(1, 2)` | `3` |
| `$now = { () -> "x" }; $now()` | `x` |
| `$c = String::concat; $c("a", "b")` | `ab` |
| `$apply = { (f, x) -> f.invoke(x) }; $apply(s -> s.toUpperCase(), "abc")` | `ABC` |
| `$hello("Peter").length()` | `11` |
| `ls \| map { f -> $hello(f.name) }` | `Hello <name>` for each file |

- **Syntax.** The `(` is written **right after** the name of the variable, without a blank, as the `(` of a method (`$l.size()`). Its arguments are those of a Java call: expressions, blocks, lambdas without braces, method references; no comma after the last one.
- **Everywhere an expression is read**: at the start of a line, in a block `{ }`, in parentheses, in the arguments of a Java call, and **as the argument of a command**: `cmd /c echo $hello("Peter")` passes **one** argument, the value of the call, as `$x.m(1)` or `Path.of("x")` do. The call ends the word when it starts it (FR-32c). With a blank, `cmd /c echo $hello ("Peter")`, there are still two arguments: the block, then the value of the group.
- **Only a block can be called so**: a lambda, a `$_` block or a method reference, i.e. a `ScriptBlock`. What the variable holds is known when the line runs, not when it is read, so the check is made then: `$x = "abc"; $x(1)` is the error `$x does not hold a block (String "abc"): it cannot be called with (…); call a method of a Java object by its name, e.g. $x.apply(…)`. An object that implements a functional interface (`Function`, `Supplier`) or has a method named `invoke` (`java.lang.reflect.Method`) is not called this way: its methods are called by their name. The variable is checked before the arguments are evaluated.
- **`$f(…)`, `$f.invoke(…)`, `$list*.invoke(…)` and `$f::invoke` are the same call**: in the shell, all give the block **each argument as written**, without choosing among the `invoke` methods of the API; so a list, an array or `null` written as an argument is that argument (`$t = { (a, b, c) -> c }; $t.invoke(1, 2, [3, 4])` gives `[3, 4]`). Java code (cmdlets, modules) keeps the three `invoke` of `ScriptBlock`, chosen by the compiler. The number of arguments is checked against the parameters of the lambda (`the lambda { (a, b) -> a + b } declares 2 parameters, 1 received`), `$f()` gives no argument (`$f = { p -> … }; $f()` is the error `declares 1 parameter, 0 received`: write `$f(null)`), a `$_` block takes no more than one argument (none: `$_` is `null`), a lambda `() -> …` takes none (`$f(null)` is one argument: `declares no parameters, 1 received`); Java code, a cmdlet, calls a block **without an object** with `invoke()` or `tryInvoke()` (a side of `join`): a lambda `() -> …` and a method reference without parameters receive no argument, a block that takes one receives `null`; and the Java calls made by the block go through the same checks (FR-57, FR-58). A recursion too deep (`$fact = { n -> n <= 1 ? 1L : n * $fact(n - 1) }; $fact(100000)`) is the short error `recursion too deep` of FR-56, in every stage: `ls | map { f -> $fact(100000) }` reports it for each object and goes on (FR-36).
- **Only a variable is called.** `$f(1)(2)` is a syntax error (`only a variable can be called with (…)`: write `$f(1).invoke(2)`); `$m["k"](1)`, `(expression)(1)` (even `($f)(1)`) and a block `{ … }(1)` are not calls either (write `.invoke(…)`). `$o.name(1)` is still the Java method `name` of `$o`, even if a property of `$o` holds a block. A lambda parameter is called with its `$`, as a variable: `{ (g, x) -> $g(x) }`; without it, `g(x)` is a syntax error (write `g.invoke(x)`).
- **In a string, nothing changes**: `"$f(1)"` is the text of `$f` followed by `(1)`; write `"$($f(1))"`.

**FR-81 — Local variables in a block.** The body of a block or a lambda may hold, before its value, **local variables** `var name = expression;`, their **reassignments** `name = expression;` and **expressions run for their effect** `expression;`. The value of the block is that of its **last expression**, which `return` may precede.

| Line | Result |
|---|---|
| `$aa = { p -> var s = "Hello " + p + "!"; s.toUpperCase() }; $aa("bob")` | `HELLO BOB!` |
| `ls \| map { f -> var n = f.name.toLowerCase(); n.length() > 10 ? n.substring(0, 10) + "…" : n }` | the name of each file, cut to 10 characters |
| `ls \| map { var n = $_.name; n.substring(n.lastIndexOf(".") + 1) }` | the extension of each file |
| `$l.stream().map(s -> { var t = s.strip(); return t.length(); }).toList()` | the length of each stripped text |
| `$l.forEach(s -> { System.out.println(s); })` | each element printed |
| `$fact = { n -> var m = n - 1; n <= 1 ? 1L : n * $fact(m) }; $fact(20)` | `2432902008176640000` |
| `$zz = { p -> var s = "Hello"; s = s + " " + p; return s.toUpperCase(); }; $zz("bob")` | `HELLO BOB` |

- **Syntax.** `body = { item ";" } [ "return" ] expression [ ";" ]`, where an item is `var name = expression`, `name = expression` or an expression. A newline is a blank, as everywhere in a block: only `;` ends an item, the block may be written on several lines (the prompt waits for its `}`). A `;` after the last expression is allowed. `var` and `return` are keywords at the start of an item only; elsewhere they are names.
- **The value** of the block is that of its last expression, with or without `return`. A body that ends with a declaration or a reassignment is an error (`{ p -> var s = p; }`: *a block ends with an expression, its value*), as is anything after `return` (*return gives the value of the block: nothing may follow it*).
- **Scope.** A local is known from the item after its declaration to the end of the body, **in the blocks and lambdas nested in it too**, which capture it as they capture a parameter (`{ p -> var suffix = "!"; $l.stream().map(x -> x + suffix).toList() }`); a block made in the body keeps it after the call has ended, as a Java lambda does. It is not known in its own value: `var s = $s + "!"` reads the shell variable `$s`.
- **Read as a parameter is**: as `s` and as `$s` — in an interpolation `"<$s>"`, a call of the block it holds `$g(x)` (FR-80; `g(x)` is a syntax error, as for a parameter). In the body it hides a shell variable of the same name, which does not change, and a Java class of the same name.
- **Reassignment, as in Java.** `name = expression;` gives a new value to a local of the body or to a parameter of its lambda (`{ p -> p = p.strip(); … }`), as often as needed; the items after it read the new value, of any type (completion keeps the type of the declaration). Java's rule for lambdas applies: **a variable that is reassigned is used by no block or lambda written in the body**, whether before or after the reassignment, however deep, and however it is read (`s`, `$s`, `"$s"`, `(s.x)`); a lambda whose parameter has the same name does not use it. `var s = 0; s = 1; { x -> x + s }` is the error *s is reassigned in this block: as in Java, a block or a lambda inside it cannot use it; copy it into a local variable that is not reassigned, var t = s, and use t*, at the reassignment if the block comes first, at the item that holds the block otherwise. Hence a block made in the body never sees a value change, and a variable that no block uses changes only in the call that reassigns it. A block reads the variables of an enclosing block, it does not reassign them: `{ p -> var f = { x -> p = x; x }; … }` is the error *p belongs to an enclosing block: as in Java, a block or a lambda inside it can read it, not reassign it*. A variable is reassigned without `$`: `$s = 1` in the body is the error *a variable is reassigned without $: s = …* (`$x = …` on a shell variable stays the error of `=` in an expression, FR-31). A reassignment is an item, not an expression: `a = b = 1`, `f(s = 1)`, `s += 1` and `s++` are not supported.
- **Names.** A local is a Java identifier written without `$` (`var $x = 1` is an error: a shell variable is set at the start of a line, FR-31). `var`, `return`, `true`, `false`, `null`, `now`, `new`, `_`, `if`, `else`, `for`, `while` and `do` cannot name one. A name already declared in the body, or a parameter of the lambda or of an enclosing lambda, cannot be declared again (*variable s is already defined*), as in Java.
- **Not supported**, with a message that says what to write: an explicit type (`String s = …` gives *a local variable is declared with var, without a type: var s = …*), `if`, `for`, `while` and `do` at the start of an item (*… is not supported in a block: write a condition as cond ? a : b, a loop with a stream*). Neither `if`/`else` nor loops are part of a block.
- **Evaluation.** The items run in order, once per call of the block; each call has its own locals, so that recursive calls (`$fact(m)`) and the objects of a pipeline share none. An error in an item ends the block with that error, as an error of its value would (a non-blocking error, the object skipped by `where`, `map`… — FR-36). A block that a cmdlet compiles from a text (`CmdletContext.compile`) has the same body.
- **A lambda with braces in a Java call or in `$f(…)`** (`s -> { … }`) is a statement lambda, as in Java: its body is that of a block and its value is that of the body. A lambda that has to return a block writes it between parentheses: `s -> ({ … })`.
- **Completion** (FR-24) proposes the locals declared before the cursor, with the keywords `var` and `return` in a block; after `s.` or `$s.`, the members of the type of the value of `s`.

**FR-34 — Redirections (outside blocks).** `> file` (overwrites), `>> file` (appends) for the output stream; `2> file`, `2>&1` for the error stream. Objects redirected to a file are written in their displayed form.

### 3.9 Cmdlets in the current scope

The first steps delivered **four cmdlets**: `ls`, `where`, `map` and `env`; the mini-iterations added `collect` (FR-36d), `grep` (FR-64), `cat` (FR-65), `sort` (FR-67), `first`, `last` and `range` (FR-68), `select` (FR-69), `count` and `measure` (FR-70), `group` (FR-71), `join` (FR-78), and the file operations `mkdir`, `touch`, `cp`, `mv`, `rm` (FR-72), the conversions `to-json`, `from-json`, `to-csv`, `from-csv` (FR-73), and the processes `ps`, `kill` (FR-74), `perf` (FR-76), `sink` (FR-84), and `grid` (FR-77) in the optional module `powerj-fx`. The first two alone cover the core mechanisms: producing record objects, attribute access, the pipeline, expressions, and mixing with native commands.

**A `String` received from the pipeline** is read by what the cmdlet works on (audit v2, U-10). A cmdlet that works on files (`cat`, FR-65;
`cp`, `mv`, `rm`, `mkdir`, `touch`, FR-72) takes it as a **file name**: `"a.txt" | cat` reads `a.txt`. A cmdlet that works on text (`grep`,
FR-64; `from-json`, `from-csv`, FR-73) takes it as the **text itself**, never as a file name: `"a.txt" | grep txt` emits `a.txt`, and
`cat a.json -t | from-json` is how a file is converted. A `Path`, a `File` or a `FileEntry` is a file for both. `--property` names the property
that gives the file or the text; the help of `--property` of each of these cmdlets says which of the two rules it follows.

#### FR-35 — `ls`: list files

```text
ls [path...] [-a|--all] [-r|--recurse] [--max-depth <n>] [-f|--filter <pattern>] [-d|--dirs] [--files] [-p|--parallel <n>]
```

| Option | Type | Description |
|---|---|---|
| `path` (positional, multiple) | `Path` | Folder(s) or file(s) to list; default: current directory. Wildcards accepted (`*.txt`). |
| `-a`, `--all` | boolean | Includes hidden/system files. |
| `-r`, `--recurse` | boolean | Walks subfolders. |
| `--max-depth` | `int` ≥ 1 | Maximum depth of the walk (`1`: only the entries of the folder, `2`: those of its subfolders too); implies `--recurse`, as in `grep`. |
| `-f`, `--filter` | pattern | Keeps only the names matching the pattern (`*.java`). |
| `-d`, `--dirs` | boolean | Folders only. |
| `--files` | boolean | Files only. |
| `-p`, `--parallel` | `int` ≥ 1 | Walks the tree with up to `n` directories and entries read at the same time, in **virtual threads** (`powerj-fs`, FR-64). The order of the entries is then free; `1` (default): sequential, folders first in alphabetical order. |

Output: stream of

```java
public record FileEntry(
        String name,       // name with extension
        long size,         // size in bytes (0 for a folder)
        Instant modified,  // last modification
        Path path,         // absolute path
        boolean dir,       // true if folder
        String ext,        // extension without the dot, "" if none
        boolean link,      // true for a symbolic link (not displayed)
        boolean hidden) { } // true for a hidden entry (not displayed)
```

Columns displayed by default: `name size modified dir`; `link` and `hidden` are properties like `path`: `(ls)*.link`, `ls | where { $_.link }`. A **symbolic link** is listed with the attributes of its target (a link to a folder has `dir` true, as before) and `link` true, so a link can be told from the folder before `rm -r`; a link that is **broken** is listed with its own attributes (and named by itself, `ls broken` lists it instead of saying nothing). A link is not followed by `-r`. The absolute path is the `path` property, not displayed but usable: `(ls)*.path`, `ls | map { f -> f.path }`. Folders are listed before files, in alphabetical order (except with `--parallel`). The walk is **lazy** (streaming): `ls -r C:\ | where …` displays the first results immediately and Ctrl+C interrupts it. An inaccessible folder produces a non-blocking error and the walk continues.

CA:
- `ls` displays the contents of the current directory as a table;
- `ls -r --filter *.txt` recursively lists the `.txt` files;
- `ls -r -p 16` lists the same entries as `ls -r`, in any order;
- `(ls)*.name` displays only the names;
- `$f = ls; $f[0].size` displays the size of the first element;
- `^ls` runs the native `ls` if it exists (Git Bash, WSL…), otherwise error `native command not found: ls`.

#### FR-64 — `grep`: search a regular expression

```text
grep <pattern> [path...] [-r|--recurse] [-p|--parallel <n>] [--max-depth <n>] [-i|--ignore-case]
     [-v|--invert] [-a|--all] [--encoding <charset>] [--property <name>] [--binary] [-s|--single-match]
```

| Option | Type | Description |
|---|---|---|
| `pattern` (positional, mandatory) | `String` | Regular expression, **`java.util.regex.Pattern`** syntax (`\w`, `(?<name>…)`, `(?i)`…). Unquoted, the argument is taken as is (`grep class\s+\w+`, FR-32b); in quotes, backslashes are doubled as in Java source (`grep "class (\\w+)"`). |
| `path` (positional, multiple) | `String` | File(s) or folder(s) to search; wildcards on the last element (`*.log`, `src/*.java`). Default: the current directory, unless `grep` receives objects from the pipeline. A folder without `-r` is searched one level deep (its files). |
| `-r`, `--recurse` | boolean | Walks subfolders. Symbolic links to folders are not followed. |
| `-p`, `--parallel` | `int` ≥ 1 | Walks the tree and reads up to `n` files at the same time, in **virtual threads**. The order of the files is then free; the lines of a file stay in order, and stay grouped up to 1 000 matches (a file with more is handed over in chunks of 1 000). `1` (default): sequential, files in alphabetical order. Files received from the pipeline are searched together, by batches of `4n` (and the last one when the input ends): the first matches come while the previous stage still runs, and memory does not grow with the input; without `-p` each one is searched when it arrives. Text received from the pipeline is filtered when it arrives, so with `-p` it can come out before the matches of files received earlier. |
| `--max-depth` | `int` ≥ 1 | Maximum depth (`1`: only the files of the folder); implies `-r`. |
| `-i`, `--ignore-case` | boolean | Ignores case (Unicode). |
| `-v`, `--invert` | boolean | Keeps the lines (or the objects) that do **not** match. |
| `-a`, `--all` | boolean | Includes hidden files and folders. |
| `--encoding` | charset | Charset of the files; default **UTF-8**, without fallback: a file that is not valid in this charset produces the non-blocking error `cannot read <file>: not readable as UTF-8 text from line <n> (choose the charset with --encoding)`, after the matches of the lines before the bad bytes, which are kept. |
| `--property` | name | Searches this property of the pipeline objects (`ls \| grep --property name ^a`). |
| `--binary` | boolean | Also searches binary files: disables the NUL-byte check below. Combine with `--encoding ISO-8859-1` to read any bytes without a decoding error. |
| `-s`, `--single-match` | boolean | Only the **first** matching line of each file searched (`GrepMatch`), and the file is not read further: finds quickly the files that match at least once (`grep TODO -r -s \| map { m -> m.path }`). With `-v`: the files that **never** match, one `GrepMatch` each with `line` 0, empty `text` and empty `matches` (reading stops at the first match, which excludes the file). No effect on the pipeline objects filtered like `where`. |

Output for files: stream of

```java
@Display(columns = {"path", "line", "text"})
public record GrepMatch(
        Path path,                  // absolute path of the file
        int line,                   // line number, from 1
        @Highlight("matches") String text,   // line without its end-of-line characters
        List<Span> matches,         // position of each match in text (empty with -v)
        List<String> groups,        // groups of the first match: groups[0] = whole match, groups[1]…
        Map<String, String> named)  // named groups (?<name>…) of the first match: m.named.name
{ }
```

The table displays `path line text`; on a terminal that accepts colors, the matches are shown in **bold red** in `text` (`@Highlight`, §4.2; no color in a redirected file, in non-interactive mode or with the `NO_COLOR` variable). Binary files (a NUL byte in their first 8 KB, except with a UTF-16/UTF-32 `--encoding` or with `--binary`) are skipped silently. An unreadable file or folder, or a missing path, produces a non-blocking error and the search goes on; an invalid regular expression is a blocking error with its position.

**Pipeline input.** After a `|`, `grep` processes each object received:
- a file (`FileEntry`, `Path`, `java.io.File`) without `--property`: its **content** is searched, output `GrepMatch` (`ls -r --filter *.java | grep TODO`); a folder is walked only with `-r` (otherwise skipped: `ls -r` already emits its files);
- any other object is **filtered** like `where`: it is emitted unchanged if its text (`toString`, or the value of `--property`) matches (`git log --oneline | grep -i fix`).

With objects in input and no `path`, the current directory is not searched. The `path` given are searched in any case. In non-interactive mode, a redirected standard input is such an input (FR-04d): `powerj -c "grep TODO . -r"` names the folder explicitly.

**Emission.** A match is emitted **as the line is read** when the walk is sequential: nothing is kept, so `grep -v DEBUG app.log` on a multi-gigabyte log runs in constant memory, the first line appears at once, and `grep x big.log | first 1` stops reading the file at the first match (the consumer that has had enough stops the reading). A parallel walk (`-p`) hands over the matches of a file in chunks of 1 000. A line is read up to 64 Mi characters (`BoundedLines.MAX_LINE`); a longer one is skipped, as `cat` does (the lines after it are searched, its number is counted), and reported after the matches of the file: `cannot read <file>: 1 line(s) longer than … characters were not searched, the first is line <n>`.

**Walk library.** The walk lives in the module **`powerj-fs`** (`io.powerj.fs.FileWalker`), reusable by any cmdlet (`ls -r` uses it; a third-party module can `requires io.powerj.fs`): depth, hidden files, order, parallelism in virtual threads with a bounded number of files open at once, cancellation by Ctrl+C, non-blocking errors. The visitor runs in the worker threads; results and errors are handed over to the cmdlet's thread, which alone calls `emit` / `error`.

CA:
- `grep TODO src -r` displays `path line text` with absolute paths, TODO in red;
- `grep TODO src -r -p 16` gives the same lines (in any file order);
- `grep "<version>(?<v>[^<]+)" pom.xml | map { m -> m.named.v }` displays the version;
- `grep -i fixme --max-depth 2`, `grep -v "^#" config.txt`;
- `grep TODO -r -s` gives one line per file containing `TODO`; `grep TODO -r -s -v` the files without `TODO` (line 0);
- `ls -r --filter *.java | grep TODO` and `git log --oneline | grep -i fix`;
- `ls | grep --property name "^a"` keeps the `FileEntry` whose name starts with `a`;
- `grep "(" x.txt`: `grep: invalid regular expression (: Unclosed group (position 1)`;
- a Latin-1 file: non-blocking error suggesting `--encoding`, then `grep café latin.txt --encoding ISO-8859-1` finds the line.

#### FR-65 — `cat`: read files

```text
cat [path...] [-l|--lines | -t|--text | -n|--numbered | -c|--content] [--encoding <charset>] [--property <name>]
```

| Option | Type | Description |
|---|---|---|
| `path` (positional, multiple) | `String` | File(s) to read, in the order given; wildcards on the last element (`*.log`, `src/*.java`), matches in alphabetical order. Default: the pipeline objects. |
| `-l`, `-t`, `-n`, `-c` | boolean | Shape of the output, see below. **Exclusive**: two of them give the blocking error `only one output at a time among --lines, --text, --numbered, --content`. None: `--lines`. |
| `--encoding` | charset | Charset of the files; default **UTF-8**, without fallback: a file that is not valid in this charset produces the non-blocking error `cannot read <file>: not readable as UTF-8 text (choose the charset with --encoding)`. |
| `--property` | name | Property of the pipeline objects that gives the file to read (`String`, `Path` or `File`): `grep TODO -r -s \| cat --property path`. |

Output, according to the option:

| Option | Output |
|---|---|
| `-l`, `--lines` (default) | One `String` per line, without its end-of-line characters (`\n`, `\r\n`). |
| `-t`, `--text` | **One** `String`: the content of all the files, one after the other, end-of-line characters included (like Unix `cat`). |
| `-n`, `--numbered` | One `CatLine` per line. |
| `-c`, `--content` | **One** `CatContent`: the content of all the files, one after the other. |

```java
@Display(columns = {"line", "length", "text"})
public record CatLine(
        Path path,      // absolute path of the file (not displayed by default)
        int line,       // line number, from 1; it goes on from one file to the next
        int length,     // number of characters of text
        String text)    // line without its end-of-line characters
{ }

@Display(columns = {"length", "content"})
public record CatContent(
        int length,     // number of characters of content
        String content) // content of the files, end-of-line characters included
{ }
```

**What is read.** Only regular files (a link to one is followed): a device (`/dev/zero`), a FIFO or a socket gives the non-blocking error `not a regular file: <path> (a device, a pipe or a socket is not read)` without being opened (`/dev/zero` has no end, and a FIFO blocks at open); `grep` gives the same answer for a file it is given by name. A **line** is read as a `String` up to 64 Mi characters (`BoundedLines.MAX_LINE`, as for a JSON value): a longer line is reported (`line <n> of <file> is longer than <max> characters: skipped`), dropped without being kept, and the reading goes on with the next one (its number counts the skipped line), so a file with no line break (minified JSON) cannot fill the memory. The interrupt flag is read at every refill of the read buffer, so Ctrl+C is seen inside a long line.

**Several files.** They are read one after the other. The line numbers go on: if the first file has 3 lines, the first line of the second file is line 4. With `--text` and `--content`, a single object holds the content of all the files (`CatContent` has no `path`: it can mix several files).

**Pipeline input.** After a `|`, each object received is read **as if it had been given as a `path`**, after the `path` arguments (numbering and content go on):
- a `String` is a path, relative to the current directory (no wildcards): `"a.txt" | cat`, `git ls-files | cat -n`;
- a `Path`, a `java.io.File`, or a `FileEntry` (`ls --filter *.txt | cat`) is read; a folder listed by `ls` is skipped;
- any other object: `--property <name>` names its property that gives the file (`String`, `Path` or `File`); without `--property`, or if the property is not a file, non-blocking error `not a file: …` and the object is skipped. With `--property`, the property is read on every object.

With `--text` and `--content`, the single object is emitted at the end of the pipeline, if at least one file was read. A missing file, a folder given as `path`, an unreadable or undecodable file produce a non-blocking error and the reading goes on with the next file. `cat` without `path` and without pipeline input is a blocking error `file expected: cat <file>... or ... | cat`.

CA:
- `cat a.txt` displays the lines of `a.txt`;
- `cat a.txt b.txt -n` displays `line length text`; the first line of `b.txt` has the number following the last line of `a.txt`;
- `cat a.txt b.txt -t` gives one string; `(cat a.txt -c).length` the number of characters of the file;
- `ls --filter *.txt | cat -n` and `"a.txt" | cat`;
- `grep TODO -r -s | cat --property path -n`;
- `cat latin.txt`: non-blocking error suggesting `--encoding`, then `cat latin.txt --encoding ISO-8859-1` reads it;
- `cat absent.txt a.txt`: error `cat: not found: …\absent.txt`, then the lines of `a.txt`.

#### FR-36 — `where`: filter objects

```text
where { <expression> }
where <attribute> <operator> <value>        # short form
```

Evaluates the condition for each received object (lambda parameter, or `$_`) and lets through only those for which it is `true`. Works on records, scalars and therefore on **`String` lines produced by a native command**. The short form `where size > 1mb` is equivalent to `where { $_.size > 1mb }`; the attribute, the literals (`true`, `false`, `null`) and the units are written as in the language, in the case that matters. The `>` after the first word is a comparison, not a redirection, because `where` declares `@CmdletInfo(comparison = true)` (§4.1); the parser knows no command by name.

The condition must return a `boolean` (FR-33b); any other value, or an evaluation error, produces a non-blocking error and the object is skipped.

CA:
- `ls -r | where { $_.size > 1mb }`;
- `ls -r | where { f -> f.size > 1mb && !f.dir }`;
- `ls | where { $_.name.endsWith(".java") && !$_.dir }`;
- `ls | where { List.of("png", "jpg").contains($_.ext) }`;
- `git status --porcelain | where { $_.startsWith(" M ") }`;
- `ipconfig | where { $_.contains("IPv4") }`.

#### FR-36c — `map`: transform objects

```text
map { <lambda ou expression> }
map <method reference>
```

Applies the block to each received object and emits the result, like `Stream.map`: `ls -r | map { f -> f.name + " : " + f.name.length() }`, `ls | map FileEntry::name`. A `null` result emits nothing; a collection result is unrolled (FR-30b), like a `flatMap`. An evaluation error is non-blocking (object skipped).

CA:
- `ls -r | map { f -> f.name.length() }`;
- `ls | map { $_.name.toUpperCase() } | where { s -> s.startsWith("P") }`;
- `env | map EnvVar::name`.

#### FR-36d — `collect`: gather objects into a list

```text
collect
```

Gathers all received objects into **a single** unmodifiable **list** (type `io.powerj.api.Collected`, a `List`), like `Stream.toList()`. This is the way to process the whole list after a `|`:

- the result is **always a list**, even when empty or with a single element (a subexpression or an assignment without `collect` yields the object alone when there is only one): `(ls -r | where { f -> !f.dir } | collect).size()`;
- this list is **not unrolled** between two stages (FR-30b): the next stage receives it as a single object, `ls -r | collect | map { l -> l.stream().sorted((a, b) -> Long.compare(b.size, a.size)).limit(5).toList() }` (the result of `map`, an ordinary list, is unrolled again);
- on the other hand, when placed **at the head** of a pipeline (`$l = ls | collect` then `$l | map { f -> f.name }`), it is unrolled like any list: only a list passed from one command to the next stays whole;
- at the end of a pipeline, it is displayed like its elements.

CA:
- `(ls / | where { f -> f.name == "usr" } | collect).size()` is `1`; with no result, `0`;
- `$l = ls | collect` then `$l.size()`, `$l.stream()…`;
- `ls | collect | map { l -> l.size() }` displays a single number;
- Tab after `ls | collect | map { l -> l.` suggests the methods of `List`.

#### FR-36b — `env`: environment variables

```text
env                               # list all variables
env <NAME>...                     # the variables named, in this order
env --set <NAME> <value>...       # create or modify (also: env -s NAME value)
env --unset <NAME>                # remove
env --append <NAME> <value>       # append to a list (separator ; on Windows, : elsewhere)
env --prepend <NAME> <value>      # same, at the head of the list
```

Output: stream of `record EnvVar(String name, String value)`, sorted by name (names case-insensitive on Windows).

`env <NAME>...` emits one `EnvVar` per name, in the order given; a name that is not set is a non-blocking error (`no such variable: X`) and the other names are still shown.

`--set` takes the name of the variable as its argument; the words that follow are the value, joined by one blank (`env --set GREETING hello world` gives `hello world`; quote the value to keep its blanks as written). The value may hold a `=` (`env --set OPTS -- -Dfoo=bar`). A value that starts with `-` comes after `--`, else it is read as an option, quoted or not: `env --set MAVEN_OPTS -- -Xmx2g`. `--set NAME` without a value, and an argument of `--set` that cannot be a name (`env --set A=b`: there is no `NAME=value` form), are usage errors; `env --set NAME ""` sets an empty value.

`--append` and `--prepend` take the name of the variable as their argument, then one value (`env --append PATH /tools`). An argument that cannot be a name (it holds `/`, `\`, `=`, as in `env PATH --append /x`, where `/x` would otherwise become a variable) or two values is a usage error; an entry that is **already in the list** is not added again by `--append`, and `--prepend` moves it to the head (it is how a folder is given priority). Entries are compared as written.

Changes apply to **the PowerJ session environment**: they apply to all native commands launched afterwards, to the lookup of executables in the `PATH` (FR-13) and to the settings read by PowerJ (`POWERJ_NATIVE_ENCODING`…). They are not persisted: to make them permanent, put them in `profile.pj` (§8). Note: `System.getenv()` in a Java expression returns the **initial** environment of the process (a JVM cannot modify its own environment); use `env` for the session environment.

CA:
- `env | where { $_.name.startsWith("JAVA") }`;
- `env PATH NOPE JAVA_HOME` shows `PATH` and `JAVA_HOME`, and the error `no such variable: NOPE`;
- `env --set GREETING hello world` then `(env GREETING).value` is `hello world`;
- `(env PATH).value.split(";")` lists the folders of the `PATH`;
- `env --append PATH C:\tools` then a tool from `C:\tools` is found and `which` reports it;
- `env --set MAVEN_OPTS -- -Xmx2g` then `mvn` receives the variable;
- `env --unset MAVEN_OPTS`.

#### FR-67 — `sort`: sort objects

```text
sort [<key>...] [-d|--desc] [-i|--ignore-case]
```

| Option | Short | Type | Description |
|---|---|---|---|
| `key` (position 0, multiple) | — | property, property path or block | Sort keys by priority: ties on a key are broken by the next one. None: the objects themselves. |
| `--desc` | `-d` | boolean | Descending order, for all keys. |
| `--ignore-case` | `-i` | boolean | Compares `String` keys ignoring case. |

A key is a property name (`sort size`, same as `sort { $_.size }`), a property path (`sort path.fileName`), a block (`sort { $_.name.length() }`, `sort { f -> f.modified }`) or a method reference (`sort FileEntry::size`). An invalid property name or a key of another kind is a blocking error.

Output: the received objects, unchanged, in the new order. `sort` emits once its input has ended (it keeps all objects in memory). The sort is **stable**: objects with equal keys keep their order, also with `--desc`.

Comparison of two key values: `null` is smaller than any value (first in ascending order, last with `--desc`, as in PowerShell's `Sort-Object`); numbers by value whatever their class (`3` < `10L` < `10.5`); strings with `compareTo` (or ignoring case with `-i`); other `Comparable`s (dates, `Path`, enums, booleans) with `compareTo`, grouped by class. The order is **total**: values of different kinds are ordered by kind, `null` < numbers (`NaN` last) < strings < other comparables (one group per class, in the order of the class names) < anything else, with a single non-blocking error `cannot compare <type> with <type>: values of different types are sorted by type …`. Objects that are not comparable at all are ordered by their text, with a single error `… these values are sorted by their text`. An error while evaluating a key is non-blocking: the object is left out.

`sort` is a filter without side effect (allowed in preview mode, FR-66). The native `sort` remains available with `^sort` (FR-14).

CA:
- `ls | sort size --desc` lists the largest files first;
- `ls | sort dir name` lists files then folders, each in alphabetical order;
- `ls -r | sort { $_.name.length() } -d`;
- `(ls)*.name | sort -i` ignores case;
- `git branch | sort` sorts the lines of a native command;
- `ls | sort invalid-name!` is a blocking error; `sort` on mixed strings and numbers reports one error and sorts them by text.

#### FR-68 — `first`, `last`, `range`: slices of the pipeline

```text
first [<n>]                      # the first n objects (default 1)
last [<n>]                       # the last n objects (default 1)
range [--from <bound>] [--to <bound>] [--property <name>] [-i|--ignore-case] [--include|--exclude] [--repeat]
```

`first n` emits the first `n` objects as they arrive, then **stops the previous stage** (FR-68b): `ls -r C:\ | first 3` answers at once. `last n` emits the last `n` objects, in their order, when the input ends. `n` must be ≥ 0.

`range` emits the objects between two bounds, both included by default. Each bound is read as follows:

| Bound | Without `--property` | With `--property <name>` |
|---|---|---|
| Integer `5` | Position, from 1: `--from 5` starts at the 5th object, `--to 10` ends at the 10th. | Regular expression searched in the property's text. |
| Text `Paul` | Blocking error: add `--property` or use a block. | Regular expression searched in the property's text, as with `grep`: `Paul` (contains), `^Peter$` (equals); `-i` ignores case. |
| Block `{ … }` | Condition on the object (boolean, as with `where`). | Same (the block ignores `--property`). |

| Option | Short | Description |
|---|---|---|
| `--from` | — | Opening bound. Absent: from the first object. |
| `--to` | — | Closing bound, tested from the object **after** the opening one (as in `sed`). Absent: until the end. |
| `--property` | — | Property (or path, `path.fileName`) on which the text bounds are searched. |
| `--ignore-case` | `-i` | The text bounds ignore case. |
| `--include` | — | Default: the opening and closing objects are emitted. |
| `--exclude` | — | The opening and closing objects are not emitted. Not allowed with `--include`. |
| `--repeat` | — | After each closing, waits for the next opening (several ranges). Not allowed with a position `--from`. |

A position `--to` already reached when the range opens (`--from { … } --to 3` opening on the 5th object) closes it at once: only the opening object is emitted, as in `sed`. Without `--repeat`, `range` stops the previous stage as soon as its range is closed. A `null` property never matches. An evaluation error (missing property, block that throws or does not return a boolean) is non-blocking: the object is skipped. The three cmdlets have no side effect (allowed in preview mode, FR-66).

**FR-68b — Stopping the previous stage.** A cmdlet that needs no more objects calls `CmdletContext.stopInput()` (§4.2). The shell then stops calling `process`, calls `end`, and stops the previous stage: a cmdlet is interrupted, and a native command is terminated. Being stopped this way is not an error: no message, `$?` does not change (`git log | first 1` succeeds), and the exit code of a native command stopped this way is not recorded in `$exit`.

CA:
- `ls -r C:\ | first 3` displays 3 entries at once; `ls | first` displays the first entry;
- `ls | sort size | last 2` displays the two largest files;
- `cat a.log | range --from 3 --to 5` displays lines 3 to 5; `cat a.log | range --from 5` skips the first 4;
- `List.of("a", "Paul", "b", "Peter", "c") | range --from { $_ == "Paul" } --to { $_ == "Peter" }` displays `Paul b Peter`; with `--exclude`, `b`;
- `ls | range --from ^a --to ^d --property name` displays the entries from the first name starting with `a` to the next one starting with `d`;
- `env | range --from JAVA --to PATH --property name -i`;
- `cat app.log | range --from { $_.contains("BEGIN") } --to { $_.contains("END") } --repeat` displays every BEGIN…END block;
- `ls | range --from Paul` is a blocking error that suggests `--property`;
- `git log --oneline | first 5` then `$?` displays `true`.

#### FR-69 — `select`: choose and compute columns

```text
select <colonne>...
```

Each received object gives a **`Row`** (`io.powerj.api.Row`): an immutable, ordered `Map` of column name → value. Downstream, a column is read like any property (`$_.kb`, `sort kb`, `where { $_.kb > 10 }`), and a `Row` is never unrolled (FR-30b).

| Column | Example | Name | Value |
|---|---|---|---|
| Property | `name` | `name` | `$_.name` |
| Property path | `path.fileName` | `fileName` (last segment) | `$_.path.fileName` |
| Renamed property | `file=name` | `file` | `$_.name` |
| Computed column | `kb={ $_.size / 1kb }` | `kb` | result of the block |
| Unnamed block | `{ $_.name.length() }` | `column1`, `column2`… | result of the block |

Column names are identifiers. No column, an invalid name or a duplicate name is a blocking error.

**At the head of a pipeline** (`select content={(cat file.txt)} another={(cat another.txt)}`), `select` receives nothing: it emits **one** `Row`, and each block is evaluated once with no current object (`$_` is `null`). Only the computed and named-block columns make sense there; a property column (`select name`) gives an empty cell and the usual single error.

A property missing on an object, or a block that fails, gives an empty cell (`null`). The `Row` is still emitted, and **one** non-blocking error is reported per column (`select: column nmae: …`), not one per object.

Display: consecutive `Row`s with the same columns form one table, whatever the number of columns. Numbers are right-aligned. A column taken directly from a `@Bytes` component (`select name size` after `ls`) is still shown as a size (`14.2 KB`).

Tab after `ls | select name size | where { $_.` proposes the selected columns. `select` is allowed in preview mode (FR-66). The `--expand` option of the backlog is not part of v1.

CA:
- `ls | select name size` displays a two-column table, sizes in readable form;
- `ls | select file=name kb={ $_.size / 1kb }` displays the columns `file` and `kb`;
- `ls | select name kb={ $_.size / 1kb } | sort kb -d | first 3`;
- `ls -r | select path.fileName size` displays a column `fileName`;
- `ls | select nmae` displays an empty column and a single error;
- `ls | select` and `ls | select a name a=size` are blocking errors;
- `select content={(cat file.txt)} another={(cat another.txt)}` displays one row with the columns `content` and `another`, and `… | map { $_.content }` gives the text of `file.txt`.

#### FR-70 — `count`, `measure`: count and aggregate

```text
count
measure [<key>]
```

`count` emits one number: the objects received (`ls -r | count`). With no input it emits `0`.

`measure` emits one `Row` (FR-69) with the columns `count sum average min max`, computed as the objects arrive (constant memory) and emitted when the input ends. Without a key it measures the objects themselves; a key is a property, a property path or a block, as for `sort` (`ls -r | measure size`, `env | measure { $_.value.length() }`). The values are read like any `Row`: `(ls -r | measure size).sum`.

- `count`: the values measured; a `null` value is left out.
- `sum`, `average`: when all values are numbers. The integral sum is exact (`Long`, `BigInteger` beyond); a decimal value gives a `Double` sum. Otherwise (strings, dates…) both are empty, without error.
- `min`, `max`: compared with the rules of `sort` (FR-67), so dates and strings have a minimum and a maximum (`ls | measure modified`).
- When the key is a size property (`@Bytes`, `measure size` after `ls`), `sum`, `average`, `min` and `max` are shown as sizes.
- An error while evaluating the key is non-blocking: the object is not measured.

Both cmdlets have no side effect (allowed in preview mode, FR-66).

CA:
- `ls -r | count`;
- `ls -r | measure size` displays the count and the total, average, smallest and largest sizes in readable form;
- `(ls -r | measure size).sum` gives the total in bytes;
- `ls | measure modified` gives the oldest and newest dates;
- `List.of(1, 2, 3) | measure` gives `count 3`, `sum 6`, `average 2.0`.

#### FR-71 — `group`: group objects by key

```text
group [<key>...] [--no-items]
```

Emits one **`Group`** record per distinct key, when the input ends, in the order the keys first appear:

```java
@Display(columns = {"key", "count"})
record Group(Object key, long count, List<Object> items)
```

- A key is a property, a property path or a block, as for `sort` (FR-67): `group ext`, `group path.parent`, `group { $_.size > 1mb }`. With no key, the objects themselves are grouped (`cat a.log | group`). With several keys (`group ext dir`), the key of a group is the list of the values (`[java, false]`).
- Keys are compared with `equals`; integral numbers are compared by value (`1` and `1L` fall in the same group). A `null` key forms its own group.
- `items` holds the objects of the group, in their input order. `--no-items` keeps only the count (`items` is empty), so that very large inputs do not fill memory.
- An error while evaluating a key is non-blocking: the object is in no group.

The groups are displayed as a table `key count`. Their properties are completed by Tab and usable downstream: `ls -r | group ext | sort count -d | first 5`, `(ls -r | group ext)[0].items`. `group` is allowed in preview mode (FR-66).

CA:
- `ls -r | group ext | sort count -d | first 5` displays the five most frequent extensions;
- `ls -r | group ext dir` groups by extension and kind;
- `ls -r | group ext --no-items` displays the same counts, with empty `items`;
- `(ls | group dir)[0].items` gives the objects of the first group;
- `cat app.log | group | where { $_.count > 1 }` displays the repeated lines;
- `ls | group bad!` is a blocking error.

#### FR-72 — `mkdir`, `touch`, `cp`, `mv`, `rm`: file operations

```text
mkdir <path>... [-p|--parents] [-n|--dry-run]
touch <path>... [-n|--dry-run]
cp <source>... <destination> [-r|--recurse] [-f|--force] [-v|--verbose] [-n|--dry-run] [--allow-protected]
mv <source>... <destination> [-f|--force] [-v|--verbose] [-n|--dry-run] [--allow-protected]
rm <path>... [-r|--recurse] [-f|--force] [-v|--verbose] [-n|--dry-run] [--allow-protected]
```

The paths are arguments (wildcards on the last element: `rm *.tmp`; names are matched **in the case they are written**, like every wildcard (FR-40), except on Windows, where file names ignore case: `rm README*` does not remove `readme.md` on Linux or macOS; `POWERJ_GLOB_IGNORE_CASE=true` gives the other rule, and `rm -n` shows the list first) or the objects received from the pipeline, read as by `cat` (`String`, `Path`, `File`, `FileEntry`, or `--property <name>`): `ls --filter *.tmp | rm`. For `cp` and `mv`, the last argument is the destination; with several sources, or an existing folder as destination, each source goes into it under its own name (`ls *.txt | cp backup/`).

A **block** `{ … }` instead of a path is evaluated for each object: for `mkdir`, `touch` and `rm`, its result (`String`, `Path`, `File`, `FileEntry`) is the path to create or remove, instead of the object itself (`ls ../src --files | touch { $_.name }` creates the same names in the current folder, without touching the files of `../src`); for `cp` and `mv`, a block as destination gives the destination of each source, its `$_` being the object received or the `FileEntry` of a source argument (`cp *.txt { $_.name + ".bak" }`; a folder result receives the source under its name). A `null` result skips the object without error (`ls | rm { $_.ext == "tmp" ? $_.name : null }`). One block at most, never with `--property`; for `mkdir`, `touch` and `rm` it needs a pipeline input.

- `mkdir` creates folders (`-p`: with their missing parents, and an existing folder is not an error); `touch` creates an empty file or sets the modification time of an existing one. Both emit the `FileEntry` created or updated.
- `cp` copies (`-r` for folders), `mv` moves or renames (atomically when possible; across file systems, a copy then a removal, the source being removed only once the copy has succeeded), `rm` removes (`-r` for a non-empty folder; `-f`: a missing path is not an error). They emit nothing, except with `-v`: the `FileEntry` of each destination, or of each removed entry.
- `cp -r` copies a read-only folder (a module cache, an archive after `chmod -R a-w`): a folder is created writable, and gets the owner, permissions and dates of its source once its content is in, so a read-only tree is copied read-only and every folder keeps the date of its source. A move across file systems that fails half way keeps the source and says where the incomplete copy is (`the move is incomplete: …`); it does not remove what it copied, which may be a folder that was there before (`-f` merges).
- `cp` and `mv` never overwrite an existing target without `-f` (not even one that appears between the check and the move: without `-f` `mv` uses no atomic move, which replaces on Unix); copying a folder into itself is refused, also through a link or an alias.
- Symbolic links are never followed: `rm` removes the link, `cp` copies the link. The one exception is the **destination** of `cp` and `mv`: a link to a folder is a folder (`cp a.txt alias/` copies into the target of `alias`, `mv -f a.txt alias` never replaces the link; on macOS `/tmp` is a link).
- `-n`/`--dry-run` changes nothing and emits one `FileOperation(action, path, target)` per action that would be done, **after the checks of the real run**: `mkdir -n existing` gives the error `already exists` (and `parent folder missing` without `-p`) instead of listing what would fail, and `touch -n` says `create` or `update` for each file. The granularity is that of the command: `rm -r -n` lists **every entry** it would remove (content first), `cp -r -n` and `mv -n` list each **source once** (a folder is one operation).
- `rm -f` is quiet about a **wildcard that matches nothing** (`rm -f *.tmp` in a folder without a `.tmp`), as POSIX `rm -f` is about a missing path.
- `touch` follows a symbolic link, as POSIX `touch` does: its target is updated and the link stays; a **broken** link is `broken link: <path> (it points to nothing: …)`, not `parent folder missing`.
- **Replacing a protected path.** `cp -f` and `mv -f` also check the path they would **replace** against the protected paths (replacing `~/.ssh/id_ed25519` is removing it): `protected path: … (remove it anyway with --allow-protected)`; `cp` has `--allow-protected` for it, and its source is never checked (it is not removed).
- Each error (not found, exists, is a folder, parent missing, access denied, protected path) is non-blocking: the other paths are processed.
- None of these cmdlets runs in preview mode (FR-66).

**Protected paths.** `rm`, and `mv` for its sources, refuse a path that is protected or contains a protected path (removing `C:\Users` would remove the home folder), as well as the current folder and its parents: `rm: protected path: C:\Windows (remove it anyway with --allow-protected)`. The list is the file `protected-paths` of the configuration folder (§8): one path per line, `~` for the home folder, `#` for comments; it is read at each execution. The shell creates it at first launch with the defaults of the platform (file-system roots, `~`, the configuration folder, and the system folders: `C:\Windows`, `C:\Program Files`…, or `/etc`, `/usr`…); if it is missing, the same defaults apply. `--allow-protected` lifts the protection for one command. Paths are compared as the file system sees them: the links of the folders above a target are resolved (an alias of `C:\Users` or `/home` is refused as they are, and `alias/..` is the parent of what `alias` points to), a protected entry that is itself a link protects what it points to, and being in a link to a folder is being in it; the link itself may be removed, since removing it removes only the link. This guards against a mistake: the *content* of a protected folder is not protected (`rm /etc/hosts` is allowed), and a path can change between the check and the removal. A **relative line** of the file protects nothing: it would be resolved against the folder PowerJ was started in, a different folder in each session. It is ignored and logged once per session at `WARNING` (`protected-paths: ignored the relative line <line> (write an absolute path, or ~/…)`), not reported as an error of the command, so that the `rm` that follows still succeeds.

The native programs of the same name remain available with `^` (FR-14).

CA:
- `mkdir -p a/b/c` then `touch a/x.txt` display the created entries;
- `cp a/x.txt a/y.txt`, then again: error `exists` without `-f`;
- `cp -r a b`, `mv b c`, `rm -r c`;
- `ls --filter *.txt | rm -v` displays the removed files;
- `rm -r -n a` lists what would be removed and removes nothing;
- `rm ~` and `rm -r ..` are refused; `rm --allow-protected` lifts the protection;
- `rm docs` on a non-empty folder is refused without `-r`;
- `ls ../src --files | touch { $_.name }` creates `a.txt`… in the current folder and leaves `../src` unchanged; `cp *.txt { $_.name + ".bak" }` makes a `.bak` copy of each file.

**FR-72b — Parallel `cp -r` and `rm -r`.** `cp` and `rm` accept `-p`/`--parallel <n>` (`int` ≥ 1, default `1`: sequential). Inside a tree given with `-r`, up to `n` entries are copied or removed at the same time, in **virtual threads**:

```text
cp <source>... <destination> [-r|--recurse] [-p|--parallel <n>] [-f|--force] [-v|--verbose] [-n|--dry-run]
rm <path>... [-r|--recurse] [-p|--parallel <n>] [-f|--force] [-v|--verbose] [-n|--dry-run] [--allow-protected]
```

- **Result**: the same as in sequential mode, with the same checks (protected paths, existing targets…) and the same errors.
- **Order**:
  - `rm` removes a folder only once its content is removed, and `cp` creates a folder before copying its content;
  - apart from that, the order of the `-v` output and of the errors is free, as for `grep -p`.
- **Links** are never followed, and hidden files are included.
- **Resources**: at most `n` operations run at once, `emit` and `error` happen only in the cmdlet's thread, and Ctrl+C stops every thread.
- **Scope**:
  - `-p` has no effect on a single file;
  - the paths received from the pipeline are still processed one after the other;
  - `mv` stays sequential;
  - `rm -r -n -p <n>` runs the same parallel walk without removing anything: its listing reflects the parallelism (free order, a folder after its content).
- **When it helps**: on SSDs and network drives with many files. On a spinning disk it can be slower, which is why it is off by default.
- The walk lives in `powerj-fs` (`io.powerj.fs.FileTrees`), next to `FileWalker`.

CA:
- `rm t -r -p 16` and `cp t t2 -r -p 16` give the same result as without `-p`;
- `rm t -r -p 4 -v` lists every removed entry, each folder after its content;
- `rm t -r -p 0` is refused: `--parallel expects a number of threads of at least 1, got 0`;
- Ctrl+C during `rm big -r -p 8` returns the prompt.

#### FR-73 — `to-json`, `from-json`, `to-csv`, `from-csv`: JSON and CSV

```text
to-json [-c|--compact] [-l|--lines] [--depth <n>]
from-json [--property <name>]
to-csv [-d|--delimiter <char>] [--no-header]
from-csv [-d|--delimiter <char>] [--no-header] [--property <name>]
```

No external library: the writers and parsers are part of PowerJ, and tested against the JSONTestSuite and RFC 4180 ([ADR 0009](adr/0009-json-and-csv-are-written-in-house.md)). The four cmdlets change nothing on disk and run in preview (FR-66).
- **No file name.** To write a file, redirect their text: `ls | select name size | to-json > files.json`.
- **Pipeline only.** To read one, pipe it: `cat files.json | from-json`. A `String` received is always text, never a file name. With `--property <name>`, that property of each object received holds the text: `cat files.json -c | from-json --property content`.

**`to-json`** turns the objects received into JSON text.
- **Output**: by default, one `String` emitted at the end, holding an indented array of all the objects, **always an array**, even for a single object. `--compact` writes it on one line, and `-l`/`--lines` emits one compact `String` per object as they arrive (JSON Lines).
- **Mapping**:
  - a record becomes an object of all its components (a `@Bytes` size stays a number of bytes);
  - a `Row` or a `Map` becomes an object;
  - collections, arrays and streams become arrays;
  - numbers and booleans stay as they are; `NaN` and infinities become `null`; a `float` keeps the digits it was written with (`0.1f` is `0.1`);
  - a surrogate that is not part of a pair, which would not survive the encoding to UTF-8, is written as a `\uXXXX` escape;
  - dates are written as ISO-8601 strings, and enums, paths and other objects as their text.
- `--depth` (default 10) limits the nesting: deeper values are written as their text, with one non-blocking error.

**`from-json`** reads JSON text: the `String` objects received, joined with line breaks (`cat data.json | from-json`), or their `--property`.
- The text may hold several values one after the other (JSON Lines); each one is emitted as soon as it is complete.
- A top-level array is unrolled.
- An object gives a `Row` (FR-69), keys in order; an inner array gives a `List`.
- Integers give `Long` (`BigInteger` beyond), other numbers `Double`; a number that does not fit a double (`1e999`) is an error, not `Infinity`, and one that is too small is `0.0`.
- Where RFC 8259 leaves the choice: a key that is repeated keeps its **last** value; an escaped lone surrogate (`"\ud800"`) is read as that character; a UTF-8 byte order mark at the start of the input is skipped; nesting beyond 1000 levels is an error.
- A single value of more than 64 Mi characters (for example an object that is never closed) is reported once and **stops the reading**, instead of absorbing the rest of the input; very large inputs are JSON Lines.
- Invalid JSON gives a non-blocking error with its position (`invalid JSON at line 3, column 7: expected ':' after a key`), and reading resumes at the next value.

**`to-csv`** emits CSV (RFC 4180), one `String` per line, as the objects arrive: the header, then one line per object.
- **Columns**: those of the first object (record components, `Row` or `Map` keys, or `value` for a scalar). A missing column gives an empty field. A later object that has a column the header does not have loses it: each such column is named once, when it first appears, by a non-blocking error (`not in the header, so not written: other (the columns are those of the first object)`), as `from-csv` warns of the symmetric case.
- **Fields**:
  - they are quoted when they contain the delimiter, a quote or a line break;
  - numbers use `.` and no exponent;
  - nested values are written as compact JSON;
  - a record of one empty field is written `""`, because an empty line is not a record for `from-csv`.
- `--delimiter` takes one character or `tab` (`;` for Excel in French). `--no-header` omits the header.

**`from-csv`** reads CSV, either the `String` lines received or their `--property`, and emits one `Row` per record as soon as it is complete.
- **Header**: the first record gives the column names. With `--no-header`, the columns are `c1`, `c2`…
- **Lines**:
  - a quoted field may span several lines;
  - empty lines and a UTF-8 byte order mark are skipped (a line holding only `""` is a record with one empty field);
  - a record with too many fields gives a non-blocking error, and a record with too few fields gets `null` values.
- **Values**: always `String`, as in PowerShell's `Import-Csv` (`007` stays `007`). An empty field is `""`, and a missing column is `null`.

CA:
- `ls | select name size | to-json` displays an indented array; `ls | to-json -l` one line per file;
- `ls a.txt | select name size | to-json` gives `[ { … } ]`;
- `ls | select name size | to-json > f.json`, then `cat f.json | from-json | where { $_.size > 1kb }`;
- `cat f.json | from-json` gives the same rows; `"[1, 2]" | from-json` gives `1` and `2`;
- `"{\"a\": 1,}" | from-json`: error `invalid JSON at line 1, column 9: …`; `"1e999" | from-json`: error `… number out of range for a double: 1e999`;
- `ls | select name size | to-csv -d ";" > f.csv`, then `cat f.csv | from-csv -d ";"` gives the same names, with the sizes as strings;
- `cat f.json -c | from-json --property content` reads the content of a `CatContent`; `"data.json" | from-json` is invalid JSON;
- a CSV field with a `,`, a `"` and a line break survives `to-csv | from-csv`.

#### FR-74 — `ps`, `kill`: processes

```text
ps [name...] [-u|--user <user>]
kill [pid...] [-f|--force] [-w|--wait [--timeout <duration>]] [-v|--verbose] [-n|--dry-run] [--allow-protected]
```

Both cmdlets use the JDK (`ProcessHandle`), without native calls, and behave the same on every platform. The native programs remain available with `^ps` and `^kill` (FR-14).

**`ps`** lists the processes, sorted by pid, as `ProcessEntry` objects:

```java
@Display(columns = {"pid", "name", "user", "cpu", "start"})
public record ProcessEntry(long pid, Long parent, String name, String command, String commandLine,
                           String user, Instant start, Duration cpu) { }
```

- **Filters**:
  - `name` keeps the processes whose name matches one of the patterns: wildcards, in the case written on Linux and macOS and without regard to case on Windows, where the system ignores it, `.exe` optional on Windows (`ps notepad`);
  - `-u` keeps those of a user.
- **Unknown values**: information the system does not give is `null`. On Windows without administrator rights, this is the case for the command and the user of other users' processes.
- **Limitations**: the memory and the state of a process are not available from the JDK.
- `ps` runs in preview (FR-66).

**`kill`** stops the processes given by pid, or received from the pipeline: `ProcessEntry`, `ProcessHandle`, `Process`, or an integer (`ps notepad | kill`).
- **Stop mode**: without `-f`, a normal stop (`SIGTERM` on Unix); with `-f`, a forcible one (`SIGKILL`). On Windows, every stop is forcible. Other signals (`HUP`, `STOP`…) are not available: use the native program (`^kill -HUP 1234`).
- **Output**:
  - `kill` returns without waiting, and `-w` waits for each end, for `--timeout` at most (default 10 s, a duration above zero): a process still running then is reported (`process 1234 (java) is still running after 10s: use -f to force it`, or `… even after a forcible stop` with `-f`; a timeout beyond a year is a year), is not emitted with `-v`, and the other targets go on;
  - it emits nothing, except with `-v` (the processes stopped) or `-n` (the processes that would be stopped, without stopping them).
- **Errors** (non-blocking, the other targets are processed):
  - a pid that does not exist;
  - a process that cannot be stopped;
  - a process that is **protected**, like `rm` has its protected paths: a parent of PowerJ (the terminal, the IDE, the shell it was started from) or the init process (pid 1 on Unix, the System and Idle processes on Windows): `refusing to stop 4242 (terminal): PowerJ runs inside it (stop it anyway with --allow-protected)`. The check comes before `-n`, so a dry run does not list what the real run would refuse. A `where` that is too wide in `ps | where … | kill` no longer ends the session that typed it;
  - a `ProcessEntry` whose process is not the one it described: when the entry carries a start time and the process now at that pid started at another time, the pid was reused and the error is `no process <pid>`;
  - PowerJ itself: the JDK forbids it, `cannot stop PowerJ itself (use exit)`.
- `--allow-protected` lifts the refusal of the parents and of init (never the one of PowerJ itself).
- `kill` never runs in preview.

CA:
- `ps | first 5` displays `pid name user cpu start`; `ps java` lists the Java processes, PowerJ included;
- `ps java | sort cpu --desc | first 3`;
- a process started for the test: `ps <name> | kill -n` lists it and leaves it alive; `ps <name> | kill -w -v` stops it and displays it;
- `kill 999999`: `kill: no process 999999`; `kill (ProcessHandle.current().pid())`: `kill: cannot stop PowerJ itself (use exit)`.

#### FR-76 — Perf mode and `perf`: where a pipeline spends its time

**Perf mode.** **Alt+P** switches the line editor between normal and perf mode, keeping the line being typed, as Alt+V does for the preview (FR-66); the two modes are exclusive. The prompt shows it: `PJ% <directory>> `. In perf mode, each executed line is measured, and a gray footer is printed on the console after its output (never captured by a redirection or an assignment): total time, then one row per stage with `in`, `out`, `active`, `starved` and `blocked`, a `display` row (the headers are in the language of the session, FR-61: `entrée`, `sortie`, `actif`, `à vide`, `bloqué`, `affichage` in French), and one JVM line (garbage collections, heap peak, classes loaded, JIT time). Nothing is measured, and nothing costs anything, when the mode is off. When the variable **`POWERJ_PERF_AUTOEXIT`** of the session environment is `1` (spaces ignored; any other value, or none, leaves the mode as it is), the mode ends by itself after the next measured line, once its summary is printed: the prompt goes back to `PJ <directory>> `, and Alt+P switches the mode on again for one more line. `env --set POWERJ_PERF_AUTOEXIT 1` in `profile.pj` (FR-63) makes every Alt+P a single measure. A cancelled line counts as measured; the lines that are not measured (empty, `perf`, background) do not end the mode.

For each stage (the stages run in parallel, so their wall times overlap):
- `starved`: time waiting for input; `blocked`: time waiting for the next stage (backpressure); `active`: the rest of its wall time (its own work, `{ }` blocks, its own I/O);
- the **bottleneck** is the stage with the largest `active`, marked in the footer;
- `in` and `out`: objects received and emitted; a native stage has a wall time only.

A cancelled line (Ctrl+C) prints the report of what ran, marked `cancelled`. Not measured: the preview, background commands (`&`), lines starting with `perf`, and the non-interactive modes.

**`perf [<n>] [--view stages|blocks|natives|phases|jvm|lines] [-a|--all]`** emits the reports kept by the session (the last 50 measured lines) as records, to be processed in a pipeline: `perf | sort active -d | first 1`. `<n>` is the number of a measured line, the one of the `line` column, so `perf 1` shows the first line of the session, as long as it is kept (default: the last measured line; a line that is not kept gives a message with the numbers that are); `--all` takes every kept line, oldest first, each row carrying its `line` number; the `lines` view lists every kept line unless `<n>` is given. The views are `StageStat`, `BlockStat` (calls, total, average, maximum and first call of each `{ }` block), `NativeStat`, `PhaseStat` (`parse`, `resolve`, `execute`, `display`), `JvmStat` and `LineStat`. Durations are `Duration`s (`perf | where { $_.active > 500ms }`). `$perf` holds the last report. With no measured line, a message says to press Alt+P and run a line. `perf` has no side effect (allowed in preview mode, FR-66).

**JFR (perf, part B).** While perf mode is on, each measured line is recorded by Java Flight Recorder (about 1–2% overhead, always on in the mode; the time to start it and to read the recording is not counted in the line). The stage threads are named after their position (`powerj-stage-N`), and the last stage of a pipeline runs in the calling thread, so the samples are attributed to the stages. `perf` gains three views, built from the events of the line: `hot` (`HotMethod`: the methods found running, on top of the stack, per stage, with their share of the stage's samples; stage 0 is what ran outside the stages), `gc` (`GcStat`: collections, longest pause first) and `alloc` (`AllocStat`: bytes allocated per stage and type, estimated from sampled allocations). `perf [<n>] --save <path>` copies the Flight Recorder file of the line to `<path>`, or to `perf-<line>.jfr` if `<path>` is a folder (it never replaces a file that exists: remove it first), to open in JDK Mission Control or with `jfr print`; it cannot be combined with `--view` or `--all`, and it is not allowed in preview mode (it writes a file). The profiler samples the execution every **10 ms** by default; the variable **`POWERJ_PERF_JFR_SAMPLEPERIOD`** of the session environment changes it from the next measured line, so `env --set POWERJ_PERF_JFR_SAMPLEPERIOD 2ms` in `profile.pj` (FR-63) sets it for every session. The value is a number with an optional unit `us`, `ms` or `s` (`2ms`, `500us`, `0.5s`; without a unit, milliseconds). The profiler cannot sample more often than every 1 ms: a shorter period becomes 1 ms, with a message. A value that is not a duration is reported, once per value, and the default is used. A finer period gives more samples to short lines, for more overhead and a longer reading of the recording. The allocations are not sampled by a period but limited to a rate: the variable **`POWERJ_PERF_JFR_ALLOCTHROTTLE`** of the session environment sets it from the next measured line (`env --set POWERJ_PERF_JFR_ALLOCTHROTTLE 100/s`). The value is a count per unit of time, with the unit `ns`, `us`, `ms`, `s`, `m`, `h` or `d` (`100/s`, `5/ms`, `600/m`), or `off` for no limit; without the variable, the profiler's own default applies, which samples a lot (thousands of events for a line that allocates for a second), so a rate such as `100/s` lowers the overhead and the size of the recording. The profiler does not check this value (a wrong one silently removes the limit and prints a warning on the console), so PowerJ does: a value that is not a rate is reported, once per value, and the default is used. The recordings are temporary files kept with the reports (the last 50 lines) and removed with them and at exit. The footer then adds the three hottest methods of the bottleneck stage (`hot (where {…}): ArrayList.add 31% · …`). The application image embeds the modules `jdk.jfr` and `jdk.management`, and its launcher starts with `--add-modules=jdk.jfr,jdk.management`, because the profiler is an optional dependency of the core (`requires static`), which the runtime resolves only when asked. Where the profiler is absent or cannot start, the mode and the other views work, and the three views and `--save` give a non-blocking message.

Acceptance criteria (CA):
- Alt+P changes the prompt to `PJ%` and back; Alt+V then Alt+P leaves only perf mode on.
- After `ls -r | where { $_.size > 1mb } | first 5` the footer lists three stages; `where` has `in` greater than `out`; `first` has `out` 5.
- With a slow consumer, the stage before it shows a large `blocked`; with a slow producer, the stage after it shows a large `starved`.
- `ls > files.txt` in perf mode leaves `files.txt` free of the footer.
- `perf` right after a line does not replace that line's report; `perf --view blocks` lists the block of `where` with its call count.
- Ctrl+C on a long line prints a footer marked `cancelled`.
- `perf --view hot` after a CPU-bound line lists methods with their share, grouped by stage, and the footer names the hottest ones; `perf --save f.jfr` produces a file that `jfr summary` (or JDK Mission Control) opens.
- After three measured lines, `perf 1` shows the stages of the first one (`perf --view lines` lists the numbers), `perf 3` the last, `perf` the last, and `perf 9` says which lines are kept.
- With `env --set POWERJ_PERF_AUTOEXIT 1`, Alt+P then a line prints the summary and the prompt is `PJ <dir>> ` again; the next line is not measured; `perf` then shows the line that was; Alt+P measures one more line.
- With `env --set POWERJ_PERF_JFR_SAMPLEPERIOD 1ms`, the next measured CPU-bound line has several times more samples in `perf --view hot`; `env --set POWERJ_PERF_JFR_SAMPLEPERIOD often` gives a message once and keeps the default.
- With `env --set POWERJ_PERF_JFR_ALLOCTHROTTLE 1/s`, the file saved by `perf --save` after an allocating line holds a handful of `jdk.ObjectAllocationSample` events (`jfr summary`), and thousands with `off`; `lots` gives a message once and keeps the default.
- `bin/java --list-modules` of the application image lists `jdk.jfr` and `jdk.management`, and the launcher configuration holds `--add-modules=jdk.jfr,jdk.management` (followed by `,jdk.unsupported`, which `powerj-fx` needs, FR-77).

#### FR-77 — Graphical cmdlets: the optional `powerj-fx` module, and `grid`

**The module.** `powerj-fx` is a third-party module (§4.4) written with JavaFX 25; the first graphical cmdlet it provides is `grid`. It is **not part of the distribution**: JavaFX adds about 8 MB to an archive and 32 MB to the installed folder, and it needs a graphical session (GTK 3 on Linux). It is built with `./mvnw -pl powerj-fx -am package` (the JavaFX jars of the platform are chosen by the build; `-Djavafx.platform=win` builds for another one) into `powerj-fx/target/powerj-fx-<version>-<platform>.zip`, which holds the folder `fx/` (`powerj-fx.jar` and the JavaFX jars; `powerj-api` is not in it, the shell provides it). It is installed by unpacking the zip into `~/.powerj/modules/`, or by `mod-load ~/.powerj/modules/fx`. Its manifest has `Enable-Native-Access: true`, so the user is asked once before it is loaded (§4.4: `modules.nativeAccess.io.powerj.fx`). JavaFX is started at the first window, once for the JVM, and kept: closing the last window does not stop it. Without a display `grid` says `the JavaFX toolkit cannot start (no graphical display?)` and the shell goes on; a start that failed is not tried again in that session. The launcher of the distribution lists `jdk.unsupported` among its root modules, which `javafx.graphics` requires.

**`grid [--max-rows <n>] [--title <text>] [--columns <a,b,…>] [--wait] [--raw] [--pass-thru [--single]]`** shows the objects it receives from the pipeline in a window, as a table. It must receive objects (`ls | grid`), is never run by the preview (FR-66), and emits nothing, except with `--pass-thru`.

| Option | Effect |
|---|---|
| `--max-rows <n>` | Most rows read, 100 000 by default, at least 1. One more object than the limit stops the reading (`stopInput`, FR-68b) and the status bar says `truncated at n rows`. |
| `--title <text>` | Title of the window (`PowerJ grid`). |
| `--columns a,b,c` | Columns shown first, in this order; the others are hidden and are in the `Columns` menu. Names are matched as they are written, the case matters; a name that never arrives is reported once at the end (`no such column: x`, non-blocking); a list without a name is an error. |
| `--wait` | Does not give the prompt back until the window is closed; Ctrl+C closes the window and ends the command. |
| `--raw` | The real values, without units: a size (`@Bytes`, `Row` size column) is shown as its number of bytes (`14520` instead of `14.2 KB`), a `Duration` as a number of seconds (`1.31` instead of `1.310 s`, `90` instead of `1:30`). These columns become plain numbers: sorted and filtered as such (a filter is `>1000` or `1000..2000`, with no unit), copied and exported with the same values. Without `--raw`, units are shown. |
| `--pass-thru` | The user ticks rows; OK gives them back (below). It waits for the window as `--wait`. |
| `--single` | With `--pass-thru`: one row at a time. Without it, an error. |

**Columns and cells.** The columns are those of the terminal table (FR-30): every component of a record (those of `@Display` first, in its order, if there is one: the terminal only shows those, the window has all the properties, so `ls | grid` has `path` and `ext` too), the keys of a `Row` or a `Map`, one column `value` for a scalar (text, number, date, path…), the getters (`getX`, `isX`) of any other object. Objects of several kinds share the table: the columns are the union, in order of first appearance, and a row lacks the cells of the columns of the other kinds. A column has a kind: text, number, size (`@Bytes`), date. The values are read with the same property access as `$_.name`, so the records of any third-party module can be shown. A cell shows what the terminal shows (`14.2 KB`, local dates, one line, a text longer than 300 characters cut with `…`; the whole text is in a tooltip). Numbers and sizes are aligned to the right.

**Sort.** A click on a header sorts ascending, a second click descending, a third removes the sort; Shift+click adds a column to the sort. The values are compared, not their texts: numbers by value (a size by its bytes), dates by time, texts without regard to case, `false` before `true`, empty cells always last; a column with several kinds shows numbers, dates, booleans, then texts. Rows that are equal for the sort keep the order they arrived in, whatever the sorts made before.

**Filter.** Under each header there is a field; above the table, a search box (Ctrl+F) and `Clear filters`; the status bar says `shown / total rows`. The filter is applied 200 ms after the last key; the filters of the columns and the search are combined (AND); an invalid expression turns its field pink, says why in a tooltip, in the help text of the field for assistive technology and **in words in the status bar** (`filter of size: not a size …`: the colour is never the only sign), and keeps the last good filter; an operator alone filters nothing. Every field of the window has an accessible name (`Filter of the column size`, `Search in all columns`, `Comparison for the column size`, the table, the details).
- **Text column:** `abc` (contains, without regard to case), `=abc` (equals), `!abc` (does not contain), `/regex/` (regular expression, without regard to case), `=` (empty cell). They look at the text **as shown**. A regular expression has a budget per cell (500 000 characters read plus ten per character of the cell): a cell that exhausts it does not match, after ten such cells the others are not tried, and the status bar says how many cells were not examined, so that a pattern that takes minutes cannot freeze the window.
- **Number, size and date columns are typed:** what is typed is a number or a date, compared with the value of the cell, never with its text. `228` or `=228` is *equal to* 228 (it does not find 2280), `!228` *not equal*, `>`, `>=`, `<`, `<=`, and ranges `a..b`, `a..`, `..b` (ends included). Sizes take `b kb mb gb tb` (multiples of 1024); a size typed in a unit above the byte with at most one decimal (`2.2kb`) finds the sizes shown like that (2.15 to 2.25 KB). A date stands for the whole period it names (`2026`, `2026-10`, `2026-10-05`, `2026-10-05 18:12`, `…:30`), so `>2026-10` means after October and `2026-10-01..2026-10-05` includes October 5; dates are read in the zone of the machine. Anything else is an error.
- Before the field of a number or size column, a list `==`, `<`, `>`, `<=`, `>=` gives the comparison of a plain value (`>=` and `2kb` is `>=2kb`); a text that has its own operator, a range or a regular expression is read as typed.
- The search box reads every column as text (as shown), with the text rules above; `!x` there means that no column has `x`.

**Progressive loading.** The window opens at the first object (at the end, if there is none) and fills while the pipeline goes on. The pipeline and the window are linked by a **bounded queue** (20 000 rows): the window takes what has arrived every 100 ms, in batches, and a pipeline faster than the window waits. New columns appear when a new kind of object arrives. The status bar says `loading…`, `truncated at n rows`, or `input interrupted` when the pipeline ended without finishing (Ctrl+C, an error: `end` is not called then). The `Pause` button before the row count stops the table from taking rows; the queue fills up and the pipeline waits in its turn (`Resume` goes on; the button is disabled once everything has arrived). Closing the window stops the pipeline.

**Use of the table.** The selected rows are copied by Ctrl+C as tab-separated text (header and rows as shown, whole) and by Ctrl+Shift+C as JSON (the values: numbers stay numbers, a size is its bytes, a date is ISO 8601), only the visible columns, in the order of the table. A right click on a cell gives `Copy cell` and the two copies; a right click on a header gives `Fit to content` and `Hide column`; `Columns ▾` shows and hides each column; F3 (or `Details`) shows every property of the selected row, hidden columns included. Esc empties the text field that has the focus, otherwise closes the window. The position and size of the window are kept in `fx-grid.properties` of the configuration folder (§8), and brought back on the screen if it has changed.

**`--pass-thru`.** A column of check boxes comes first (it is not a column of the data). `Select all` ticks the rows **found by the filter**, `Unselect all` unticks them; the other rows are not touched. The tick belongs to the row: a filter or a sort does not change it. `OK` gives back to the pipeline **the objects received** that are ticked, **the ones a filter hides included**, in the order of the table (the sort, otherwise the order of arrival); `Cancel`, the cross, Esc, Ctrl+C or OK with nothing ticked give nothing. With `--single` ticking a row unticks the other and `Select all` is not shown. The cmdlet is `passThrough` (completion knows the type of the objects after it).

Acceptance criteria (CA), checked by `docs/acceptance/fx-grid.md`:
- Unpacking the zip into `~/.powerj/modules/` then `mod-list` lists `io.powerj.fx` with `[grid]`, after the question of §4.4; `ls | grid` opens a window at once and gives the prompt back.
- Without a display, `ls | grid` fails with the message above, a second try says it failed earlier, and the shell keeps working. `grid` alone is an error.
- `ls | grid` shows `name`, `size`, `modified`, `dir`; sizes readable and right-aligned; `greet --name Ada | grid` (a record of another module) shows its columns; `1 row`, `No result` and `0 rows` are handled.
- Clicking `size` three times gives ascending (9 KB before 10 KB), descending, then the order of arrival; two keys with Shift; empty cells last in both directions.
- In `size`, `228` keeps only the file of 228 bytes (not 2280, 12288, 3280), `2.2kb` keeps the files shown 2.2 KB, `>=2kb` with the list `>=` and `2kb` keeps the same files as `>=2kb`; `KB` turns the field pink and the table keeps its last filter; `/(/` in a text column too.
- `sh slow.sh | grid` (30 lines, one every 0.3 s) opens at the first line, shows `loading…`, then `30 rows`; Ctrl+C leaves the window with `input interrupted`; closing it gives the prompt back at once; `Pause` freezes the count and `Resume` brings the waiting rows.
- `grid --max-rows 5000` on 400 000 objects stops at 5000 and says `truncated`; `--max-rows 0` is an error.
- Ctrl+C on selected rows and Ctrl+Shift+C give the texts of the visible columns; `--columns size,name` shows these two columns in this order; `--wait` keeps the prompt until the window is closed, and Ctrl+C closes the window.
- With `--pass-thru`: ticking two rows and `OK` gives these two objects to the next stage; after a filter, `Select all` and `Unselect all` only touch the rows shown, and `OK` gives back a ticked row that the filter hides; `Cancel` gives nothing; `--single` allows one row; `--single` alone is an error.
- A window closed at some place opens there next time; the report of coverage lists `io.powerj.fx.model`, `grid` and `runtime` above 90 %.

#### FR-78 — `join`: join objects by key

```text
join --right <block> [--left <block>] (--key <key> | --left-key <key> [--right-key <key>]) [-o|--outer]
```

Emits one **`Row`** per pair made of a left object and a right object with the same key: a left object that matches three right objects gives three rows.

| Option | Short | Description |
|---|---|---|
| `--right` (required) | — | Right side: a block evaluated **once**, with no current object; its result is unrolled like a pipeline value (collection, array, stream). |
| `--left` | — | Left side when `join` starts a pipeline (block evaluated once). Otherwise the left side is the pipeline objects. |
| `--key` | `-k` | Key of both sides: property, property path or block, as for `sort` (FR-67). |
| `--left-key`, `--right-key` | — | Key of each side, when they differ (`--right-key { $_.zipcode.toUpperCase() }`). Without `--right-key`, the right key is the left one. |
| `--outer` | `-o` | Left outer join: a left object without a match gives one row whose right columns are empty. |

- **Algorithm:** hash join. The right side is read in `begin` and indexed by key; the left side is streamed, so `join` emits as soon as a left object arrives. Memory holds the right side only: put the smaller source on the right.
- **Keys** are compared with `equals`; integral numbers are compared by value (`1` and `1L` match), as for `group` (FR-71). A `null` key matches nothing; with `-o` the left object is still emitted.
- **Columns:** those of the left object, then those of the right object, as for `to-csv` (FR-73): the components of a record, the entries of a map or a `Row`, otherwise one column `value`. A right column whose name is already taken is renamed `right_<name>`. With `--key <property>`, the key column of the right side is left out (one column `code`). Size columns (a `@Bytes` component, a size column of a `Row`) stay displayed as sizes. An object with a property that cannot be read (an accessor that throws) is skipped with a non-blocking error, as `to-json` and `to-csv` do, and the join goes on.
- **Order:** the left objects in their order; for each one, its matches in the order of the right side.
- **Errors:** blocking without `--right`, without a key, with `--key` and `--left-key`/`--right-key` together, with `--left` after a `|`, without `--left` at the head of a pipeline, for an invalid property name, or if the block of a side fails. An error while evaluating a key is non-blocking: the object is skipped.

`join` is allowed in preview mode (FR-66).

CA:
- `cat countries.csv | from-csv | join --right { (cat zip.csv | from-csv) } --left-key statezip --right-key { $_.zipcode.toUpperCase() }` gives one row per zip code, with the columns of its country;
- `join --left { (cat a.csv | from-csv) } --right { (cat b.csv | from-csv) } -k code` starts a pipeline, with a single column `code`;
- `… | join --right { … } -k id -o` also keeps the left objects without a match, with empty right columns;
- a right column with the name of a left column is called `right_<name>`;
- `ls | join -k name` is a blocking error (`right side expected`).

#### FR-84 — `sink`: swallow the pipeline objects

```text
sink
```

Status: done (#273). `sink` **reads every object it receives and emits nothing**, as `> /dev/null` does for the text of
a native command. It is the way to throw away what a stage emits when only its side effect is wanted:

```text
$files = $(touch notes.txt | sink; ls)    # the entries of ls only, not the FileEntry of touch
mkdir -p build/out | sink
```

- It reads its input **to the end** and never stops it (it does not call `stopInput`, FR-68b): the stages before it run
  to the end and all their side effects happen. `first 0` is not the same: it may stop them early.
- It emits nothing, in `process` or in `end`, and keeps nothing: memory stays constant. Any object is accepted,
  `null` included.
- It hides only the objects. The **errors** of the stages before it, blocking or not, are reported as usual, as
  `> /dev/null` does not hide the error output.
- `sink` itself never fails, so a line succeeds or fails as it would without it (FR-04c): `touch a.txt | sink && "ok"`
  prints `ok`; a blocking error of an earlier stage still makes the line fail (`ls --nope | sink || "failed"` prints
  `failed`), a non-blocking one is reported and the line succeeds (`ls missing | sink`).
- Alone (`sink`), it ends at once and emits nothing.
- No options. The names `null` and `void` were left aside: they are Java keywords, and would read as Java in an
  expression.

`sink` has no side effect of its own (allowed in preview mode, FR-66): the preview of a line that ends with it shows
nothing.

CA:
- `touch a.txt b.txt | sink` displays nothing and creates both files;
- `$(touch c.txt | sink; ls --filter c.txt | map { $_.name })` gives `c.txt` alone;
- `ls missing | sink` still reports the error of `ls`, and `ls --nope | sink || "failed"` prints `failed`;
- `touch d.txt | sink && "ok"` prints `ok`;
- `List.of(1, 2, 3) | sink` and `sink` alone display nothing.

### 3.10 Native commands

**FR-37 — Principle: streams stay streams.** A native command is **not** wrapped in an object: its standard output and its error output are handled as streams, the way a classic shell does.

| Situation | stdout | stderr |
|---|---|---|
| **Last stage** at the REPL (`git log`) | Inherited directly from the terminal: colors, paging, interactive programs (`vim`, `ssh`, `python`) work. | Inherited from the terminal. |
| **Stage followed by a cmdlet** (`git status \| where …`) | Converted into a **stream of `String` lines** (decoding per FR-40b), streamed. | **PowerJ error stream** (displayed in red), never mixed with the objects. |
| **Assignment** (`$l = ipconfig`) | Captured as a list of `String` lines. | PowerJ error stream. |
| **Native → native** (`^cat a.txt \| ^sort`) | Bytes passed **directly** from one process to the other, without decoding (preserves encoding and binary data). | PowerJ error stream. |
| **Cmdlet → native** (`ls \| ^more`) | Objects are converted to text (displayed form) and written to the process's stdin. | — |

Applicable redirections (FR-34): `git log > log.txt`, `git badcmd 2> err.txt`, `cmd 2>&1 | where …`.

**FR-38 — Execution metadata.** After each native command, PowerJ records (without injecting them into the stream):

```java
public record NativeRun(
        String command,     // absolute path of the executable
        List<String> args,
        long pid,
        int exitCode,
        Duration duration) { }
```

accessible via `$last`; `$exit` is `$last.exitCode`; `$?` is `true` if the code is 0. A non-zero code is **not** a blocking error.
- CA: `^cmd /c "exit 3"` then `$exit` displays `3`; `$last.duration` displays the duration.

**FR-39b — Interactive console programs.** A native command whose standard input is the console (vim, nano, ssh, python, `git commit` opening an editor…) reads the keyboard **alone**: while it runs, the line editor stops reading the console (JLine `Terminal.pause`/`resume`), then reads it again at the next prompt. The line editor's reading thread is asked to stop at its next poll (at most 100 ms, during the program's start-up), never interrupted: an interrupt could make JLine close the terminal. Without this, under Windows the line editor's reading thread would take some of the keys typed for the program and turn Ctrl+C into a cancellation of the program.
- CA (Windows): in `vim notes.txt`, every key typed once is received; Ctrl+C inside vim does not quit vim; `ping -t localhost` then Ctrl+C stops ping and returns to the prompt without quitting PowerJ; the prompt accepts input normally afterwards.

**FR-39 — Graphical applications.** A Windows executable of the GUI subsystem (detected by reading the PE header) is launched **detached**: the shell returns control immediately, `$last.pid` is set, `$exit` is `null`.
- CA: `notepad` opens Notepad and the prompt comes back right away.

**FR-75 — Background execution.** A statement ended by `&` starts its native command, or its pipeline of native commands, **in the background**, as on Unix: the shell gives control back at once (`xeyes &`, `make > build.log 2>&1 &`). `&` also separates statements, like `;`: `xclock & xeyes &`, `make & echo started`.
- **Native commands only**: a cmdlet, a built-in command or an expression followed by `&` is a blocking error: `& only applies to native commands (programs), not to cmdlets, built-in commands or expressions`. An assignment cannot be put in the background (`$x = cmd &`: syntax error).
- **Lexing**: a lone `&` is the operator; attached to a word, it ends the word only if a blank, `;` or the end of the line follows (`xeyes&` runs `xeyes` in the background, `curl http://x?a=1&b=2` passes the URL whole). `&&` and `2>&1` are unchanged.
- **Input and output**: the background command never reads the console (its standard input is the null device). Its output and errors go to the terminal, as on Unix, and may mix with the prompt; `>`, `>>`, `2>`, `2>&1` apply as usual. Without a terminal (script, `-c`), they are discarded unless redirected.
- **Launch**: interactive mode displays `[1] 12345` (job number, pid of the last process). `$last` describes that process, with `$exit` = `null` (as for FR-39); `$?` is `true` if the launch succeeded.
- **Ctrl+C**: it stops the command in the foreground only. A background command is started **in a process group of its own**, which the terminal's Ctrl+C does not reach, through the FFM API: `posix_spawn` with `POSIX_SPAWN_SETPGROUP` on Linux and macOS (a pipeline is one group, led by its first command), `CreateProcessW` with `CREATE_NEW_PROCESS_GROUP` on Windows, where Ctrl+C is disabled for the processes of the group (Ctrl+Break is not). There is no `sh` in between and the pid is the program's. The group is a different group from the foreground one, so a background command that reads the terminal or, after `stty tostop`, writes to it, is stopped by the terminal, as in a shell with job control. Exceptions: a Windows batch file (`.bat`, `.cmd`) is started by `ProcessBuilder` and has no protection; the systems supported are Windows 10 and later, Linux (glibc 2.34 or later) and macOS (10.15 or later); on any other system, or on one of these whose libc lacks a function (glibc older than 2.34, musl), the command is refused with a message, unless the session variable `POWERJ_BACKGROUND_SH_FALLBACK` is `true`, in which case it is started by `sh`, which ignores `SIGINT` and `SIGQUIT` then `exec`s the program (and stays in the group of the shell). How to check a system and add it: `docs/ARCHITECTURE.md`, section 11.
- **Signals sent to the group of the shell**: a background command is not in the process group of the shell, so a signal sent to that group does not reach it: neither the `SIGHUP` that a closed terminal sends to its foreground group, nor the signal by which a harness (a CI job, `timeout`) aborts a script by signalling its process group. The job keeps running after the terminal is closed or the script is aborted, as with `nohup`; stop it with `kill` (`jobs | kill`) before leaving. Under the former `sh` wrapper, which stayed in the group, such signals other than `SIGINT` and `SIGQUIT` reached it. (Unix; on Windows a console closed ends its processes whatever their group.)
- **End**: before the next prompt, the shell reports each background job that has ended: `[1] done xeyes (exit 0)`, then forgets it. The `job-end` handlers of `on-event` do not wait for it: they run as soon as the job ends and no line runs (FR-82).
- **`jobs`** (built-in command) lists the jobs still tracked as `Job` objects (`id`, `pid`, `running`, `exitCode`, `command`, `start`); the ended jobs are then forgotten, as they have been reported. Numbering: the smallest free number from 1. A job is stopped with `kill`, which accepts any record with a `pid` component: `jobs | kill`, `jobs | where { $_.command.startsWith("xclock") } | kill`. No `fg`/`bg`/`wait` in v1.
- **Launchers**: a program that starts another one and ends at once (on Windows 11, `notepad`, `calc`, `mspaint`, which start the Store application) gives a job that is `done` at once: the window is another process, not tracked by `jobs`; `ps notepad | kill` stops it.
- **Exit of the shell**: the background jobs keep running. To stop them when the shell ends: `on-event exit { (jobs | kill) } --name jobs` (FR-82).
- CA: on Linux with X, `xeyes &` displays `[1] <pid>` and the prompt comes back at once; `sleep 60 &` then `sleep 100` and Ctrl+C stops only `sleep 100`, and `jobs` still shows `sleep 60` running; `jobs | kill` then Enter displays `[2] done sleep 60 (exit 143)`; `ls &` gives the error above.

**FR-40b — Native command encoding.** Text exchanged with native commands (stdout/stderr decoded into `String`, objects written to stdin) uses the encoding defined by the **`POWERJ_NATIVE_ENCODING` environment variable**:

| Value | Effect |
|---|---|
| *(not set)* or `auto` (lower case) | Default: output code page of the Windows console (e.g. `cp850` on a French Windows); UTF-8 on Linux/macOS. |
| a Java charset name (`UTF-8`, `cp850`, `windows-1252`…) | Used for all native commands. |

A program-specific value can be given by **`POWERJ_NATIVE_ENCODING_<NAME>`**, where `<NAME>` is the executable name in uppercase, without extension: `POWERJ_NATIVE_ENCODING_GIT=UTF-8` (git produces UTF-8 whereas `ipconfig` uses the console code page). The variable is set in the Windows environment or in the session with `env --set` (FR-36b), and applies from the next command onward. An invalid charset name produces an explicit error when the command is launched. The native → native stream is never decoded (FR-37).
- CA: on a French Windows, `ipconfig | where { $_.contains("Adresse") }` displays accented characters correctly without any configuration; `env --set POWERJ_NATIVE_ENCODING_GIT UTF-8` then `git log --oneline | where { $_.contains("é") }`.

**FR-40 — Arguments.** Arguments are passed as is after variable, `~` (FR-62) and wildcard expansion. On Windows, the command line is built according to the quoting rules of `CommandLineToArgvW` (the quoting of the command line is `ProcessBuilder`'s).
- **Wildcards of a native program (Linux and macOS).** An argument written **without quotes** that contains `*`, `?` or a bracket expression `[a-c]` is replaced by the names of the files it matches, before the program starts, as a Unix shell does: `^echo *.txt` passes `a.txt b.txt`.
  - Every element of the path may hold a wildcard (`src/*/pom.xml`); the names are written with the prefix of the word (`./`, `../`, an absolute path) and sorted by name, case ignored then as written. A trailing `/` keeps the folders only.
  - A word that matches nothing, or is not a valid pattern, is passed as written (no `nullglob`): `^echo *.zip` prints `*.zip`.
  - A name that starts with a dot is only matched by a pattern that starts with a dot. A name that starts with `-` is passed as `./-name`, so that the program does not take it for an option.
  - A text in double quotes, the value of a variable, a group or a block is never expanded: `^echo "*.txt"` prints `*.txt`. Single quotes are not quotes in PowerJ (`'*.txt'` is a Java character): they stay in the argument.
  - In a **compound word** (FR-32c) only the unquoted pieces are wildcards: `^echo "my docs"/*` expands inside `my docs`, `"a*b"*` matches the names that start with the text `a*b`, `$d/*.txt` expands inside the folder that `$d` names, and a quoted dot counts as the dot of a hidden file (`".h"*`).
  - The expansion is not contextual: the shell cannot know what a program does with an argument, as in every Unix shell (`^find . -name *.txt` needs the quotes). A word that starts with `-` is expanded like the others, and `--include=*.c` stays as it is because it matches no file.
  - **On Windows the program expands its own wildcards** (`cmd /c dir *.txt`, `findstr`): the words go through unchanged.
- **Wildcards of the cmdlets.** A cmdlet expands the wildcards of its own path arguments (`ls *.txt`, `cat *.txt`, `grep x *.md`, `rm *.tmp`), **whatever the quoting**: `cat "*.txt"` expands too, because the cmdlet receives the text and not how it was written. For the same reason a `*` in the quoted piece of a compound word (`ls "a*b"/x`) is still a wildcard for the cmdlet; `ls "my docs"/*.txt` works, since the cmdlet receives the one argument `my docs/*.txt`. A wildcard that is not a path stays the cmdlet's own (`ps java*` matches process names, `ls --filter *.java` is a filter, `import java.util.*` a package).
- **Case.** Wildcards are **case-sensitive**, for the cmdlets and for the native programs: `*.txt` does not match `NOTES.TXT`. The environment variable `POWERJ_GLOB_IGNORE_CASE` set to `true` or `1` makes them case-insensitive (`false` or `0`, or nothing, keeps the case); another value is an error, reported where a wildcard is expanded. It is read from the session environment at each use: `env --set POWERJ_GLOB_IGNORE_CASE true` applies from the next command. `ps` follows the system for the names of the processes (FR-74). On Windows the matcher of the platform ignores case and the variable has no effect.
- CA: in a folder with `a.txt`, `b.txt`, `c.log` and `Notes.TXT`: `^echo *.txt` prints `a.txt b.txt`; `^echo "*.txt"` prints `*.txt`; `^echo *.zip` prints `*.zip`; `^echo *.TXT` prints `Notes.TXT`; `env --set POWERJ_GLOB_IGNORE_CASE true` then `^echo *.txt` prints `a.txt b.txt Notes.TXT`. See `docs/acceptance/wildcards.md`.

### 3.11 Errors

**FR-41 — Two categories.**
- **Non-blocking**: reported on the error stream, the pipeline continues (inaccessible file during `ls -r`).
- **Blocking**: stops the whole pipeline (syntax error, unknown command, invalid option, unexpected exception).

Errors are kept in `$errors` (last 50). Format: `ls: access denied: C:\System Volume Information` (in French `ls : accès refusé : …`, FR-61).

**FR-42 — Common `--on-error` option.** Every cmdlet accepts `--on-error stop|continue|silent` (default `continue`) to change how non-blocking errors are handled.

**FR-43 — Debug mode.** `powerj.exe --debug` (or `$debug = true`) displays the full Java stack trace of unexpected errors; otherwise a short message is displayed.

**FR-44 — Language.** Messages in English or French: see FR-61 (§3.15).

### 3.12 Help

**FR-45 — `help`.** `help` lists cmdlets by category with their summary; `help ls` displays the synopsis, the options, the output record and examples; `ls --help` is equivalent. This information is generated from the cmdlet's metadata (annotations), and is therefore available for third-party cmdlets.

### 3.13 Java interoperability

PowerJ gives direct access to **the entire public Java API** available in the runtime: static methods, constructors, fields and instance methods. The result is an ordinary Java object that fits into the pipeline (FR-27, FR-30b).

**FR-46 — Static calls.** A qualified name followed by parentheses calls a static method; without parentheses, it reads a static field or denotes the class:

```text
PJ> java.util.List.of("apple", "banana", "orange")
apple
banana
orange
PJ> java.lang.Math.max(3, 7)
7
PJ> java.lang.Math.PI
3.141592653589793
PJ> java.time.DayOfWeek.MONDAY
MONDAY
```

**Lexical rule (disambiguation from commands).** In command position, a word of the form `ident(.ident)+` is a **Java expression** if it is **immediately** followed by `(` (no space), or if it denotes a class or a static field of a known class. Otherwise, command resolution (FR-13) applies. Thus `java -version` and `notepad.exe file.txt` remain native commands, while `java.lang.Math.max(1, 2)` is a Java call. When in doubt, an expression can always be put in parentheses: `(Math.max(1, 2))`.

**FR-47 — Default imports.** The most useful JDK packages are **imported automatically**: their classes can be used directly by their simple name, without `import`.

| Area | Packages imported by default |
|---|---|
| Core | `java.lang`, `java.math`, `java.text` |
| Collections and streams | `java.util`, `java.util.function`, `java.util.stream`, `java.util.regex`, `java.util.concurrent` |
| Files and I/O | `java.io`, `java.nio.file`, `java.nio.charset` |
| Networking | `java.net`, `java.net.http` |
| Dates | `java.time`, `java.time.format` |

These packages contain no duplicate class names (verified against the JDK), so there is no conflict. Packages likely to create conflicts (`java.awt` with `List`, `java.sql` with `Date`…) are not imported by default, but remain usable by their fully qualified name (`java.sql.Date`) or through an explicit `import`.

**Explicit imports.** `import java.security.*` or `import javax.crypto.Cipher` adds imports for the rest of the session (or from `profile.pj`). `import` without an argument lists the active imports. A simple name that has become ambiguous (two imports) produces an error listing the candidates.

```text
PJ> LocalDate.now().plusDays(10).dayOfWeek
FRIDAY
PJ> Files.readString(Path.of("notes.txt")).lines().count()
42
PJ> HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("https://example.com")).build(), HttpResponse.BodyHandlers.ofString()).statusCode()
200
PJ> new BigDecimal("0.1").add(new BigDecimal("0.2"))
0.3
```

**FR-48 — Instantiation.** `new Class(args)` calls a public constructor: `new java.io.File("C:\\temp")`, `new StringBuilder("ab").reverse()`.

**FR-49 — Instance calls.** Every value exposes its public methods: `$l.size()`, `"abc".toUpperCase().length()`, `$f[0].path.toFile().length()`, `(ls)[0].modified.atZone(ZoneId.systemDefault()).year`. Properties (FR-28) and calls can be combined freely. A method call can appear anywhere an expression is expected, including inside the `{ }` blocks of `where`.

**FR-50 — Overload resolution and conversions.**
- PowerJ values are converted to the parameter types: integer → `int`/`long`/`short`/`byte`/`Integer`/`Long`/`BigInteger` (if lossless); decimal → `double`/`float`/`BigDecimal`; string → `String`, `CharSequence`, `char` (if 1 character), `Path`, `File`, enum (by name); PowerJ list → `List`, `Collection`, array; size (FR-19) → `long`; duration → `Duration`.
- **varargs** supported (`List.of("a", "b", "c")`, `String.format("%s-%s", 1, 2)`).
- Among the applicable overloads, the most specific one is chosen (rules close to JLS §15.12); in case of ambiguity, an error lists the candidate signatures; no candidate → an error lists the existing overloads.
- An explicit conversion is possible with a cast: `[long] 5`, `[java.util.ArrayList] $l` (checked at run time).

**FR-51 — Lambdas and method references to functional interfaces.** A lambda (FR-33b), a block or a method reference passed to a parameter whose type is a functional interface (`Predicate`, `Function`, `Comparator`, `Runnable`, `Supplier`…) is converted automatically:
- the number of lambda parameters must match that of the abstract method; a block with no declared parameter receives its single argument in `$_`;
- the value is converted to the return type of the abstract method (FR-50); `boolean` requires a boolean;
- a method reference is resolved at call time, based on the number of arguments received.

```text
PJ> $l = List.of("apple", "banana", "kiwi")
PJ> $l.stream().filter(s -> s.length() > 4).map(String::toUpperCase).toList()
APPLE
BANANA
PJ> $m = new ArrayList($l); $m.sort((a, b) -> a.length() - b.length()); $m
kiwi
apple
banana
```

**FR-52 — Scope and security.**
- Accessible by default: **`public`** classes and members of **the whole Java SE standard library**, i.e. all packages exported by the runtime's `java.*` modules (the `java.se` aggregate, see §7): `java.base` (lang, util, io, nio, net, math, time, text, security…), `java.net.http`, `java.sql`, `java.xml`, `java.desktop`, `java.logging`, `java.management`, `java.prefs`, `javax.crypto`, `javax.net.ssl`, etc.
- **No external library** in interop: direct calls are limited to the JDK. A need that requires a third-party library (Apache Commons, database client…) is handled by **writing a cmdlet** (§4) that bundles that library. Classes from third-party modules are not exposed in Java expressions.
- No forced reflective access (`setAccessible`), and no access to internal packages (`jdk.internal.*`, `sun.*`).
- `default` interface methods and inherited methods are accessible normally; the call goes through the public interface when the implementation class is not exported (e.g. `List.of(...)` returns an internal class, its methods are called via `java.util.List`).

**FR-53 — Exceptions.** An exception thrown by a Java call is a **blocking error** displayed in short form: `java.lang.NumberFormatException : For input string: "x"` (full stack trace in `--debug` mode). The exception object is kept in `$errors` (`$errors[0].cause`, `$errors[0].stackTrace`).

**FR-54 — Introspection.**
- `help members $x`: public methods (with signatures), derived properties (record components, getters, fields) of the actual type of `$x`.
- `help java.util.List` (or `help List` after import): constructors, static and instance methods, fields.
- `$x.getClass()` remains available.

**FR-55 — Session examples.**

```text
PJ> Files.readAllLines(Path.of("notes.txt")) | where { $_.contains("TODO") }
PJ> Files.size(Path.of("gros.iso")) / 1mb
PJ> new java.io.File("C:\\Windows").listFiles() | where { $_.directory && $_.name.startsWith("S") }
PJ> java.util.UUID.randomUUID()
PJ> java.net.InetAddress.getLocalHost().hostAddress
PJ> String.join(", ", (ls)*.name)
PJ> (ls -r | where size > 1mb).size()
```

### 3.14 Robustness

Principle: **nothing that a line executes can bring the shell down.** A command always ends with one of four outcomes, and the REPL loop never sees an exception.

**FR-56 — Execution outcome.** Each line is executed by a **supervisor** that returns a result of a sealed type:

```java
sealed interface Outcome {
    record Success(List<Object> values)        implements Outcome { }
    record Failure(PjError error)              implements Outcome { }
    record Cancelled()                         implements Outcome { }   // Ctrl+C
    record Abandoned(String commandLine)       implements Outcome { }   // was no longer responding
}
```

The REPL loop boils down to `switch (supervisor.run(line))` over these four cases (display, error message, `^C`, warning). The supervisor catches **any `Throwable`**, including:

| Problem | Handling |
|---|---|
| Java exception (cmdlet, Java call) | Short blocking error (FR-53), object in `$errors`. |
| `StackOverflowError` (infinite recursion) | Error `recursion too deep`; the interpreter also limits its own evaluation depth. |
| `OutOfMemoryError` | A **memory reserve** allocated at startup is released so the shell can continue; the command's objects are released; a message advises filtering earlier in the pipeline. The reserve is reallocated afterwards. |
| `LinkageError`, `ExceptionInInitializerError` | Blocking error with the name of the offending class. |
| PowerJ internal error (bug) | Short message + full stack trace written to `~/.powerj/logs/powerj.log`. |

**FR-57 — Cancellation with Ctrl+C, in three levels.** All stages of a line run in the same structured concurrency scope (§5.3), which makes it possible to cancel everything at once.
1. **Cooperative (immediate)**: a cancellation token (passed via `ScopedValue`) is checked by the interpreter at each evaluated node and at each `{ }` block call, by the pipeline between two objects, and by cmdlets (`ctx.cancelled()`). This covers shell loops and Java calls that call back into a block (`Stream.iterate(0, { $_ + 1 }).forEach(...)`).
2. **Interruption**: the command's threads are interrupted (`Thread.interrupt`), which unblocks I/O, `sleep`, `HttpClient`, and queues. **Native processes** and all their descendants (`ProcessHandle.descendants()`) are stopped, then forcibly killed if they do not stop.
3. **Abandonment**: if the command still has not stopped — typically JDK code that does not check for interruption, such as a catastrophic regular expression or a giant sort — a **second Ctrl+C** abandons it: the shell returns control with the warning `command abandoned, it keeps running in the background: <line>`, its output is ignored, and it is stopped when the shell closes. (Java does not allow forcibly killing a thread; abandonment is the only safe way out.)

**FR-58 — Java calls that are dangerous for the shell.** Some JDK methods would act on the shell itself rather than on the command. They are **intercepted during call resolution** (§5.4), without any additional security mechanism:

| Call | Handling |
|---|---|
| `System.exit(n)`, `Runtime.getRuntime().exit(n)`, `Runtime.getRuntime().halt(n)` | Equivalent to the `exit n` command (clean shutdown, history saved). |
| `System.setOut(…)`, `System.setErr(…)`, `System.setIn(…)` | Refused, with an explanatory message (would break the terminal display). |

The interception sits at the one place every Java call goes through, so it applies whichever way the call is written: a direct call, a method reference (`System::exit`, also when a stream calls it), a lambda, or `Method.invoke` on the method. It guards against accidents, not against hostile code: a `MethodHandle`, native code or a third-party module is not seen.

Java code that writes to `System.out` / `System.err` (`System.out.println("x")`) is displayed normally, without corrupting the line being typed: at startup, these streams are connected to the JLine terminal.

**FR-59 — Terminal and history always restored.** History is written after each command (FR-09), so an abrupt stop loses nothing. On exit, including on a fatal JVM error or when the window is closed, a shutdown hook restores the terminal to its initial state (raw mode disabled, colors reset). The JVM starts its shutdown hooks together and in no order, so PowerJ has **one**: it runs the `exit` handlers of `on-event` that a signal leaves to it (FR-82), then restores the terminal, which they may still write to. JLine's own hook, which would close the terminal at the same time, is turned off, for the whole process; ours runs JLine's tasks once it has closed the terminal, so that a terminal that a module built is restored too.

**FR-60 — Diagnostic log.** Internal errors and warnings are logged to `~/.powerj/logs/powerj.<n>.log` (rotation, 5 files maximum), in English whatever the language of the messages (FR-61). `--debug` also displays these details on screen. The log is made to be shared in a bug report, so it **never holds a line the user typed**: where a record concerns a line (a command abandoned, an internal error while running it, a completion that failed), it names the command and nothing else, followed by `[truncated...]` when something came after it (`curl -u user:password https://example.org` is logged `curl [truncated...]`); a line that does not start with a command name (an assignment, a string, a Java expression) is logged `[truncated...]`. This is so at every level, `--debug` included. The history (FR-09, FR-10) keeps the lines, except those that start with a space, which the user types to keep a line out of it: the log must not keep what the history does not.

### 3.15 Language (internationalization)

**FR-61 — Language.** PowerJ displays its messages (errors, warnings, help, completion descriptions, `which`, `mod-list`, number formatting) in **English** or **French**. Supported languages: `en` and `fr` (in lower case); any other value, or any other system language, gives English.

The language is resolved once at startup, in this order (the first non-blank value wins):

| Priority | Source | Example |
|---|---|---|
| 1 | System property `powerj.language` | `-Dpowerj.language=fr` (tests, embedding; the Maven tests force `en`) |
| 2 | Environment variable `POWERJ_LANG` | `set POWERJ_LANG=en` (Windows), `POWERJ_LANG=fr powerj` (Linux/macOS) |
| 3 | Key `language` of `config.properties` (§8) | `language=en` in `~/.powerj/config.properties` (or `$POWERJ_HOME/config.properties`) |
| 4 | Display language of the system (`Locale.Category.DISPLAY`) | French system → `fr`; anything else → `en` |

A value is matched on its prefix: `fr`, `fr_FR`, `FR` give French; `en`, `de`… give English. The shell performs this resolution once, at startup. A cmdlet reads the result with `Language.current()` (or translates with `Language.text(...)`) and cannot change it: the setter is not part of the API (`io.powerj.api.internal` is exported to the built-in modules only).

**Message files.** Texts are not in the code but in `ResourceBundle` files, one pair per package, in UTF-8, with positional placeholders `{0}`, `{1}`… (no `MessageFormat` escaping: apostrophes are written as is):

| Package | Files | Contents |
|---|---|---|
| `io/powerj/api` | `messages_en.properties`, `messages_fr.properties` | Messages of the public API (non-boolean block) |
| `io/powerj/core/lang` | idem | Syntax errors (`syntax: …`) |
| `io/powerj/core/i18n` | idem | Execution errors, built-in commands, options, help, completion, Java interop |
| `io/powerj/cmdlets` | idem | Built-in cmdlets (summaries, options, categories, errors) |
| `io/powerj/shell` | idem | REPL, history, startup, configuration |
| `com/example/greet` | idem | Example module (§4.3) |
| `com/example/samples` | idem | Example module of sample cmdlets (`passthrough`, `echo-options`) |

Third-party modules translate their cmdlets with `CmdletProvider.messages(Locale)` (§4.2).

Language-dependent formatting: the error prefix (`ls: not found: x` / `ls : introuvable : x`, French typography puts a space before `:`), the decimal separator of sizes (`14.2 KB` / `14,2 KB`), built-in categories in `help` (`Files`, `System`, `Filters` / `Fichiers`, `Système`, `Filtres`).

**What is not translated:**
- the **input syntax**: keywords and built-in command names (`where`, `exit`, `true`, `null`, `now`, `new`, `import`, `help members`…), cmdlet and option names (`--recurse`), units (`10kb`, `7d`);
- **option values** (`--on-error stop|continue|silent`, enum constants, `true`/`false`);
- Java names (classes, methods, properties such as `name`, `size`), the messages of Java exceptions (produced by the JDK in its own language) and the outputs of native programs;
- the **diagnostic log** `~/.powerj/logs/powerj.log` (FR-60), always in English so that it can be shared in a bug report.

CA:
- with `POWERJ_LANG=en`, `foo` displays `unknown command: foo`; with `POWERJ_LANG=fr`, `commande inconnue : foo`;
- `language=fr` in `config.properties` without `POWERJ_LANG`: French; `POWERJ_LANG=en` set as well: English (the variable takes precedence);
- without any setting, a French Windows displays French, an English one English;
- `help ls` shows `Options:` and `(required)` in English, `Options :` and `(obligatoire)` in French;
- `greet -n Yves` (example module) displays `Hello Yves!` in English, `Bonjour Yves !` in French.

---

## 4. Extension API (third-party cmdlets)

### 4.1 Principles

- The Maven module **`powerj-api`** is the **only dependency** needed to write a cmdlet. It is published separately and semantically versioned.
- A cmdlet is a class that implements `Cmdlet<P, I, O>`; the output type `O` is free (**a record is recommended** to benefit from table display and attribute completion).
- A cmdlet that changes nothing (no file written, no environment changed, no network side effect) declares `@CmdletInfo(preview = true)`, so that it runs in preview mode (FR-66); if some options change something, it also implements `Previewable` and its `canPreview(params)` excludes them.
- A cmdlet that takes the short form `property operator value` declares `@CmdletInfo(comparison = true)`: the `>` that follows its first word is then a comparison, not a redirection (`where size > 1mb`, FR-36). Without it, `>` redirects the output, as after any command.
- A cmdlet that emits the objects it receives, unchanged (filter, sort, choice of positions), declares `@CmdletInfo(passThrough = true)`: Tab completion looks through it to find the type of `$_` in the next stage (`ls | sort name | map { $_.`). Built-in: `where`, `sort`, `first`, `last`, `range`.
- A cmdlet that emits `Row`s implements `ColumnProvider` and gives their column names, from the text of its arguments, in `columnsOf(arguments)`, for Tab completion in the next stage (`select`, `measure`).
- The shell reads these declarations from the registry, for built-in and third-party cmdlets alike: its core names no cmdlet.
- Options are declared by a **parameter record** whose components are annotated with `@Option`.
- Modules are discovered by `ServiceLoader` and loaded into an **isolated `ModuleLayer`** per jar.

### 4.2 Contract

```java
package io.powerj.api;

/** P: parameter record. I: type of the received objects (Void if the cmdlet does not read the pipeline).
 *  O: type of the produced objects (record recommended, any type accepted). */
public interface Cmdlet<P extends Record, I, O> {
    default void begin(P params, CmdletContext<O> ctx) throws Exception { }
    default void process(P params, I input, CmdletContext<O> ctx) throws Exception { }
    default void end(P params, CmdletContext<O> ctx) throws Exception { }
}

/** Optional capabilities: a cmdlet implements these interfaces next to Cmdlet. */
public interface Previewable<P extends Record> {
    boolean canPreview(P params);              // preview = true, but not with these options (FR-66)
}
public interface ColumnProvider {
    List<String> columnsOf(String arguments);  // columns of the emitted Rows (completion)
}

public interface CmdletContext<O> {
    void emit(O value);                 // writes to the output stream
    void error(String message);         // non-blocking error
    Path currentDirectory();
    Map<String, String> environment();  // session environment (FR-36b)
    Optional<Object> variable(String name);
    default boolean hasInput() { return false; }  // after a |, even if no object arrives (FR-64)
    boolean cancelled();                // Ctrl+C requested
    ScriptBlock compile(String expression);
    // Value of a property of an object, by ONE literal name (a key "first name" is read as it is), case-sensitive: record component,
    // getter, public field, key of a Map or Row. The way every command, built-in or third-party, reads the objects that come from
    // another module: the engine reads for it (a module cannot read the records of the others). Throws if the object has none.
    // A path typed by a user (owner.name) is read one name after the other.
    Object readProperty(Object target, String name);
    default Attempt<Object> tryReadProperty(Object target, String name) { /* the failure as a value; Ctrl+C is still thrown */ }
    default void stopInput() { }        // reads no more objects: the previous stage is stopped (FR-68b)
    default Optional<Path> configDirectory() { return Optional.empty(); }  // configuration folder (§8)
    // State of this execution: same object from begin, process and end, a new one for the next run; closed by the
    // shell when the run is over, however it ends, if it is AutoCloseable. `end` is not called after an error.
    default <S> S state(Class<S> type, Supplier<? extends S> initial) { throw new UnsupportedOperationException(); }
}

// Immutable ordered Map of named columns, output of select (FR-69); sizeColumns(): columns shown as sizes
public final class Row extends AbstractMap<String, Object> {
    static Row of(Map<String, ?> values);
    static Row of(Map<String, ?> values, Set<String> sizeColumns);
}

@Retention(RUNTIME) @Target(TYPE)
public @interface CmdletInfo {
    String name();
    String category() default "Misc";
    String summary();
    String[] examples() default {};
    boolean preview() default false;   // may run in preview mode: changes nothing (FR-66)
}

@Retention(RUNTIME) @Target(RECORD_COMPONENT)
public @interface Option {
    char shortName() default '\0';
    String longName() default "";      // default: component name
    boolean mandatory() default false;
    int position() default -1;          // >= 0: positional parameter
    boolean path() default false;       // Tab completes file paths here, for an Object that also takes a block (FR-25)
    String description() default "";
}

@Retention(RUNTIME) @Target(RECORD_COMPONENT)
public @interface Highlight { String value(); }  // parts of a text component shown in color: name of a
                                                 // List<Span> component of the same record (FR-64)
public record Span(int start, int end) { }       // [start, end) range of a text

@Retention(RUNTIME) @Target(RECORD_COMPONENT)
public @interface Completion { Class<? extends Completer> value(); }

public interface CmdletProvider {
    List<Cmdlet<?, ?, ?>> cmdlets();
    default ResourceBundle messages(Locale locale) { return null; }   // translations (FR-61)
}
```

> The reference is the code of the `powerj-api` module (Javadoc); the `@Completion` annotation is not available yet.

**Translation of the cmdlet texts (FR-61).** The texts of `@CmdletInfo` (`summary`, `category`) and `@Option` (`description`) are written **in English**: they are the fallback. A module translates them by overriding `CmdletProvider.messages(Locale)`, which returns its own `ResourceBundle` for the requested language (`Language.current()`, i.e. `Locale.ENGLISH` or `Locale.FRENCH`), loaded from the module itself (`ResourceBundle.getBundle("my.pkg.messages", locale)`):

| Key | Replaces | Example |
|---|---|---|
| `<cmdlet>.summary` | `@CmdletInfo.summary` | `greet.summary=Salue quelqu'un` |
| `<cmdlet>.option.<longName>` | `@Option.description` | `greet.option.name=Nom à saluer` |
| `category.<Category>` | display of `@CmdletInfo.category` in `help` | `category.Examples=Exemples` |

A missing key, or a `null` bundle (default implementation: module not translated), falls back to the annotation text. The `examples` are never translated (they are input syntax). For its own messages (output, errors), a module uses its bundle with `Language.text(bundle, key, args…)`, which replaces `{0}`, `{1}`…; a missing key gives the key itself.

### 4.3 Complete example: `greet` module

```java
// module-info.java
module com.example.greet {
    requires io.powerj.api;
    provides io.powerj.api.CmdletProvider with com.example.greet.GreetProvider;
}

// Greeting.java — output record
public record Greeting(String name, String message, Instant at) { }

// GreetParams.java — parameter record (English texts: fallback of the translations)
public record GreetParams(
        @Option(shortName = 'n', mandatory = true, description = "Name to greet") String name,
        @Option(shortName = 'c', description = "Number of repetitions") int count) {
    public GreetParams {
        if (count <= 0) count = 1;
    }
}

// Greet.java
@CmdletInfo(name = "greet", category = "Examples", summary = "Greets someone",
            examples = "greet --name Yves -c 3")
public final class Greet implements Cmdlet<GreetParams, Void, Greeting> {
    @Override
    public void begin(GreetParams p, CmdletContext<Greeting> ctx) {
        for (int i = 0; i < p.count(); i++) {
            ctx.emit(new Greeting(p.name(), Messages.get("greet.message", p.name()), Instant.now()));
        }
    }
}

// Messages.java — texts of the module in the current language
final class Messages {
    static String get(String key, Object... args) {
        return Language.text(ResourceBundle.getBundle("com.example.greet.messages", Language.current()), key, args);
    }
}

// GreetProvider.java
public final class GreetProvider implements CmdletProvider {
    public List<Cmdlet<?, ?, ?>> cmdlets() { return List.of(new Greet()); }

    @Override
    public ResourceBundle messages(Locale locale) {
        return ResourceBundle.getBundle("com.example.greet.messages", locale);
    }
}
```

```properties
# com/example/greet/messages_en.properties
category.Examples=Examples
greet.summary=Greets someone
greet.option.name=Name to greet
greet.option.count=Number of repetitions
greet.message=Hello {0}!

# com/example/greet/messages_fr.properties
category.Examples=Exemples
greet.summary=Salue quelqu'un
greet.option.name=Nom à saluer
greet.option.count=Nombre de répétitions
greet.message=Bonjour {0} !
```

Usage (in English; in French the message is `Bonjour Yves !`):

```text
PJ C:\> greet --name Yves -c 2 | where { $_.message.contains("Yves") }
name   message       at
----   -------       --
Yves   Hello Yves!   2026-10-07 10:12:03
Yves   Hello Yves!   2026-10-07 10:12:03
```

### 4.4 Installation and loading

- At startup, each `~/.powerj/modules/*.jar` is loaded into its own `ModuleLayer` (dependency isolation between modules). A module that has dependencies goes in a **subfolder** (`~/.powerj/modules/docker/` containing the module's jar and those of its dependencies): the subfolder forms a single layer. The folder follows `POWERJ_HOME` (§8).
- The jar can be an explicit module (`module-info.java` with `provides io.powerj.api.CmdletProvider with …`) or a classic jar declaring the service in `META-INF/services/io.powerj.api.CmdletProvider` (automatic module). It does not need to export its packages: PowerJ has them opened at load time to read the records and options.
- The runtime and PowerJ modules take precedence: a jar that bundles its own copy of `powerj-api` uses the shell's copy.
- `mod-load <path>` hot-loads a module (jar or folder) and displays the added cmdlets; `mod-list` lists the loaded modules (name, version, cmdlets, source), including the built-in cmdlets.
- A module's classes are **not** usable in Java expressions (§3.13): `new com.example.greet.Greeting(…)` answers `class not found: com.example.greet.Greeting`. Only its cmdlets are exposed; the objects they produce are used normally (`$g.message`, `where`, `map`). This is the intended way to use an external library from PowerJ.
- **Modules that use native code.** A module whose jar manifest has `Enable-Native-Access: true` (case-insensitive value) needs the user's consent before it is loaded: without it the JDK would warn, and in a future release block, the loading of native libraries by a module of a layer defined at run time (`--enable-native-access` only reaches the boot layer). **The consent is a gate** (ADR 0006, amendment): the packaged launcher passes `--illegal-native-access=deny`, so a module that did not declare the attribute, or that the user did not allow, gets an `IllegalCallerException` when it loads a library or calls the FFM API (a JVM started by hand is in the default `warn` mode). The answers are the settings `modules.nativeAccess.<module>` of `config.properties` (§8), one per module name. A yes is `sha256:<fingerprint>` (`modules.nativeAccess.io.powerj.fx=sha256:9f2c…`): the fingerprint is the SHA-256 of the content of every module that would be loaded together (the jar or folder of each, by module name), so the answer holds for what was shown to the user and not for a name: a jar that is replaced asks again, and the message that says why the module was not loaded gives the exact line to record. A no is `false` and holds whatever the content. A `true` written by hand, or recorded by a version that did not tie the answer to the content, is not an answer and the user is asked again.
  - **Recorded answer:** `true` loads the module and enables native access for **every module of its layer** (the code that loads the libraries is often a dependency, e.g. `javafx.graphics`); `false` does not load it (`not loaded, native access refused for module …`).
  - **No answer yet, interactive terminal** (startup or `mod-load`): PowerJ asks `The module "io.powerj.fx" uses native code (modules: …). Load it? [y/N]` (`y`, `yes`, `o`, `oui` accept, anything else refuses), records the answer in `config.properties` (comments and other settings are kept) and goes on. Ctrl+C or the end of the input records nothing and does not load the module.
  - **No answer yet, nobody to ask** (`powerj -c`, a `.pj` file, standard input that is not a terminal): the module is **not loaded** and the message names the setting to add. Nothing is ever asked or recorded there.
  - This is informed consent, not a sandbox: anyone who can write in `~/.powerj/` can already install code that runs with the rights of the user.
- A module with dependencies and resources is `powerj-fx` (FR-77): a folder `fx/` with its jar and the JavaFX jars, built into a zip, with its own messages in `en` and `fr`, a settings file in the configuration folder, and the consent above for its native libraries. It is a better template than `greet` for a real module.
- An invalid module (unreadable jar, missing dependency, no cmdlet, module already loaded, conflicting name, exception during loading) is reported with a warning; the other modules are loaded normally.

---

## 5. Technical architecture

### 5.1 Maven modules

```text
powerj/                         (parent POM, packaging pom)
├── powerj-api/                 Public API for cmdlets (no dependencies)
├── powerj-fs/                  File tree walk, sequential or parallel in virtual threads (FR-64); the host (OS rules)
├── powerj-text/                What core, cmdlets and fx share about the output contract (ADR 0010); not API
├── powerj-core/                Lexer, parser, AST, resolution, evaluator, pipeline, Java interop,
│                               completion, formatting, native execution, perf mode (by layers, §5.6)
├── powerj-cmdlets/             The 28 built-in cmdlets (§3.9)
├── powerj-shell/               Entry point and composition root, JLine REPL, scripts, profile,
│                               adapters of completion and highlighting
├── powerj-fx/                  Optional module, not in the distribution: JavaFX cmdlets (`grid`, FR-77)
├── powerj-testing/             Test code shared by the modules (in-memory CmdletContext, driver); never shipped
├── powerj-architecture/        Architecture rules (ArchUnit): tests only
├── powerj-coverage/            Test coverage of all the modules (JaCoCo report and threshold, NFR-05)
├── powerj-dist/                jlink + jpackage → powerj.exe
└── examples/greet/             Example third-party module (greet), not shipped
```

All modules are **JPMS modules** (`module-info.java`).

### 5.2 Processing chain for a line

```text
input line
  → Lexer         (sealed interface Token, records)
  → Parser        (AST: sealed hierarchy `Ast`, records)
  → Resolution    (cmdlet / native / built-in, option binding)
  → Pipeline      (one stage = one virtual thread, bounded queues between stages)
  → Formatting    (table / list) → terminal
```

### 5.3 Pipeline execution

- Each stage runs in a **virtual thread**; stages are connected by **bounded queues** (backpressure: an `ls -r C:\` does not fill memory if the downstream is slow).
- The last stage runs in the thread that receives Ctrl+C; when it stops (end, blocking error, Ctrl+C), it closes its input queue, which stops the upstream stages in cascade (thread interrupted, native processes killed). A stage that stops reading (`ls | ^more` then `q`) likewise stops the upstream. This lifecycle will be handed over to **Structured Concurrency** (`StructuredTaskScope`) once the API is final (it is in preview, not used without the PM's approval).
- The current object `$_` of a block is bound by a **Scoped Value** during evaluation.
- Native commands are launched via `ProcessBuilder` (`INHERIT`, `PIPE` redirections); consecutive native commands form a group launched by `ProcessBuilder.startPipeline` (bytes passed directly); objects sent to a native command are written to its stdin in their displayed form.

### 5.4 Java interoperability (`powerj-core`, `JavaClasses`, `JavaInvoker`, `FunctionalAdapter`)

- **Class resolution**: lookup through the platform class loader (which does not see third-party modules), keeping only the public classes of the packages exported by the `java.*` modules; default imports (FR-47) and session imports; results cached.
- **Member resolution**: public methods by type and by name cached via `ClassValue`, seen through the exported public interface or superclass when the concrete class is not exported (`List.of(…)`); invocation by reflection (`Method.invoke`), sufficient in v1 — `MethodHandle`s remain a possible optimization if Java calls become a bottleneck.
- **Argument conversion**: conversion table (FR-50) expressed as a `switch` on types; overload selection by specificity score.
- **Lambdas and method references → functional interfaces**: implementation via `java.lang.reflect.Proxy` of the single abstract method (`default` methods delegated through `InvocationHandler.invokeDefault`); lambda parameters (or `$_`) bound by `ScopedValue` on each call.
- **Unrolling** (FR-30b): applied to the output of each stage by the pipeline executor.
- **Interceptions** (FR-58): `CallPolicy` decides what happens to `System.exit`, `Runtime.exit`/`halt` (an exit request of the session) and `System.setOut`/`setErr`/`setIn` (refused); `JavaInvoker` asks it for every Java call, however it was written (direct call, method reference, lambda, `Method.invoke`). A guard against accidents, not a sandbox. Cancellation check (FR-57) on each block invocation.

### 5.5 Dependencies

| Library | Usage |
|---|---|
| JLine 4 | Terminal, line editing, history, completion, highlighting (native Windows terminal via FFM): the only runtime dependency |
| JUnit 5, AssertJ, ArchUnit | Tests |

Any new dependency must be justified and approved.

---

## 6. Use of modern Java features

Java's new features are used **where they bring a concrete benefit**:

| Feature | Usage in PowerJ |
|---|---|
| **Records** | Output objects (`FileEntry`, `NativeRun`), cmdlet parameters, tokens, AST nodes, history entries. Validation in compact constructors. |
| **Sealed interfaces** | Closed hierarchies: `Token`, `Ast`, `Resolved` (`BuiltinCall` / `CmdletCall` / `NativeCall` / `Unknown`), `Outcome`, `TypeInfo`. The compiler guarantees exhaustive handling. |
| **Pattern matching `switch` + record patterns + `_`** | Expression evaluator, formatter, completion engine: `case BinaryOp(var l, Op.GT, var r) -> …`, `case FileEntry(var name, _, _, _, true, _) -> …`. |
| **Virtual threads** | One pipeline stage = one virtual thread; reading the stdout/stderr streams of native processes. |
| **Scoped Values** | Immutable session context per execution, instead of `ThreadLocal`. |
| **FFM API** | Windows console access (via JLine); reading the PE header to detect GUI applications, without JNI. |
| **Sequenced Collections** | History (`getFirst`/`getLast`/`reversed`), ordered columns. |
| **Reflection, `Proxy`, `ClassValue`** | Java interoperability: method/constructor calls with per-type cache, conversion of `{ }` blocks into functional interfaces (`MethodHandles`: possible optimization later). |
| **`ClassValue`** | Cache of member metadata per type, without classloader leaks (third-party modules). |

**Considered and not used:** Structured Concurrency (preview in JDK 25; the cascading cancellation through the queues, §5.3, does the job), Stream Gatherers, module import declarations, flexible constructors, primitive patterns.

**Rule:** a feature still in *preview* in JDK 25 is enabled (`--enable-preview`) only after PM approval; none is.

---

## 7. Build and distribution

- **Maven 3.9**; `maven-enforcer-plugin` enforces Java 25 and Maven ≥ 3.9; `maven.compiler.release=25`.
- `mvn verify`: compilation, tests, coverage (JaCoCo): each module records its tests, and `powerj-coverage` merges them, writes the report (`powerj-coverage/target/site/jacoco-aggregate/`) and fails the build below the NFR-05 threshold; `-Djacoco.skip=true` turns it off.
- `powerj-dist` module:
  1. **jlink**: Java runtime containing **all the `java.se` modules** (required so that the whole standard API can be called, §3.13), without the development tools (`--strip-debug --no-header-files --no-man-pages`);
  2. **jpackage `--type app-image`** then **`--type exe`** (WiX Toolset): `powerj.exe` + installer (per user, with a folder chooser), Start menu entry and desktop shortcut, console mode (`--win-console`). The installer does not add PowerJ to the `PATH`.
- **GitHub Actions CI**:
  - `Build and tests (Linux)`: `mvn -Pdist verify`, then the smoke tests of the packaged launcher (`ci/smoke/*.sh`, the graphical one under Xvfb), on every push to `main` and every pull request;
  - `Exe and installer (Windows)` (`windows-latest`): the same build, the smoke tests of `powerj.exe`, and the installer and the portable `powerj/` folder as **downloadable artifacts**.
- `powerj-fx` is built with the others (`mvn verify`) and produces `powerj-fx/target/powerj-fx-<version>-<platform>.zip`, kept as an artifact of the CI on Linux and on Windows; it is not part of the application image, which stays free of JavaFX (FR-77).
- Linux/macOS launchers (`jpackage --type app-image`) as a bonus, non-blocking.

---

## 8. Configuration

User folder `~/.powerj/` (created on first launch):

| File / folder | Role |
|---|---|
| `history` | Command history (FR-09). |
| `modules/` | Third-party module jars (§4.4). |
| `config.properties` | `history.size=10000`, `language=en` (or `fr`, FR-61), `modules.nativeAccess.<module>=sha256:<fingerprint>` or `=false` (consent to load a module that uses native code, tied to its content, §4.4; `true` and `false` are lower case, the digits of the fingerprint ignore case)… Java properties syntax (a backslash in a value is written twice); a file that cannot be read is reported on the standard error at startup and the default settings apply. |
| `logs/` | Diagnostic log, in English (FR-60). |
| `protected-paths` | Paths that `rm` and `mv` refuse to remove (FR-72): one per line, `~` for the home folder, `#` for comments; created at first launch with the defaults of the platform. |
| `fx-grid.properties` | Position and size of the window of `grid` (`x`, `y`, `width`, `height`), written when the window is closed (FR-77). |
| `profile.pj` | Commands run when the interactive shell starts (FR-63): variable assignments (`$proj = Path.of("D:/dev")`), `import java.time.*`, `env --set MAVEN_OPTS -- -Xmx2g`, the prompt (`$prompt = { … }`, FR-79). `$profile` contains its path. |

Environment variables read by PowerJ:

| Variable | Role |
|---|---|
| `POWERJ_HOME` | Location of the configuration folder (default `~/.powerj`). |
| `POWERJ_NATIVE_ENCODING` | Encoding of native commands (FR-40b). |
| `POWERJ_NATIVE_ENCODING_<NAME>` | Encoding for a specific executable (FR-40b). |
| `POWERJ_GLOB_IGNORE_CASE` | `true` or `1`: wildcards ignore case, in the cmdlets and in the arguments of native programs; case counts by default (FR-40). |
| `POWERJ_PROMPT_TIMEOUT_MS` | Longest evaluation of `$prompt`, in milliseconds (FR-79): `500` by default, `10000` at most; read at each prompt, so `env --set` applies at once. |
| `POWERJ_EXIT_TIMEOUT_MS` | Longest run of the `exit` handlers of `on-event` when a signal ends the shell, in milliseconds (FR-82): `3000` by default, `30000` at most; read when the signal comes. |
| `POWERJ_ON_EVENT_WARN_REPLACE` | `true`: `on-event` warns when a declaration replaces a handler of the same name; any other value, or none (default), is `false`: it replaces it silently, and is never an error (FR-82). Read at each declaration. |
| `POWERJ_LANG` | Language of the messages, `en` or `fr` (FR-61); takes precedence over the `language` key of `config.properties`, and is overridden by the system property `-Dpowerj.language`. |

---

## 9. Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-01 | Startup time: no requirement in v1 (a few seconds is acceptable). Optimization (JDK AOT cache, background class indexing) is planned for a later phase. |
| NFR-02 | Imperceptible typing latency; completion < 50 ms. Measured: 20 to 350 µs warm (`docs/quality/performance.md`). |
| NFR-03 | Windows 10/11 x64 and Linux x64 are the tested platforms (the CI builds and runs both on every push), and macOS on Apple silicon runs the tests and five smoke tests; UTF-8 end to end (console in code page 65001). |
| NFR-04 | `ls -r` on 100,000 files without running out of memory (streaming). |
| NFR-05 | Test coverage ≥ 80% of the lines and of the branches, for PowerJ as a whole and for the built-in cmdlets (`io.powerj.cmdlets`), on Linux and on Windows; checked by `mvn verify` (JaCoCo, `powerj-coverage` module). |
| NFR-06 | No raw Java exception displayed to the user outside debug mode. |
| NFR-07 | First call of a Java method < 50 ms; subsequent calls (cached) < 1 ms. Measured: 28 ms on average in a fresh JVM, then under 1 µs (`docs/quality/performance.md`). |

---

## 10. Test strategy

- **Unit**: lexer, parser, resolution, option binding, expression evaluator, property access (records, getters, fields, `Map`), formatting, unrolling.
- **Java interop**: static/instance/constructor calls, overloads and varargs, conversions, blocks → functional interfaces, non-exported classes called through a public interface, exceptions, lexical rule (`java -version` vs `java.lang.Math.max(1,2)`).
- **Cmdlets**: `ls` and `grep` on a temporary directory tree (`@TempDir`), `where` on constructed streams; `FileWalker` sequential and parallel (same results, consumers in the calling thread, cancellation).
- **Native commands**: cross-platform tests with `cmd /c echo` (Windows) / `echo` (Linux), exit code, stderr, native → native.
- **Completion**: expected candidates for partial lines.
- **REPL integration**: "dumb" JLine terminal driven by script (simulated input, verified output), including history and Ctrl+R.
- **Modules**: loading of `powerj-sample-module`, handling of name collisions, module classes not accessible in Java expressions.
- **Default imports**: automated test verifying that no simple name is duplicated across the default-imported packages (protects against classes being added in a future JDK version).
- **Languages**: the Maven tests force English (`-Dpowerj.language=en` in the Surefire configuration) so that they do not depend on the machine or on `POWERJ_LANG`; resolution of the language and French texts are tested explicitly (FR-61).
- **Coverage**: the tests of every module count for every module (a test of `powerj-shell` that runs `ls` covers `Ls`); the build fails below 80% of the lines or of the branches (NFR-05). The tests pass on Linux and on Windows; a test that depends on the system (`sh`, permissions, symbolic links) is skipped where it cannot run, with a counterpart for the other system when the behaviour differs.
- **Manual acceptance test**: one checklist per step (§11), executed by the PM on the exe produced by the CI.

---

## 11. Iterative development plan

Each step:
- delivers an **installable, testable `powerj.exe`**, produced by the CI (GitHub Actions artifact);
- comes with an **acceptance checklist** (step-by-step scenario for the PM) and automated tests;
- starts only after the **acceptance test** of the previous step has been **validated**.

### Step 0 — Skeleton and exe

**Content:** Maven multi-module structure, JPMS, enforcer Java 25 / Maven 3.9, jlink + jpackage, CI on Linux + Windows. The REPL is minimal (simple reading, `exit`).

**Acceptance test:**
1. Download the CI artifact, install `powerj.exe`.
2. Launch `powerj` from the Start menu and from a terminal (`PATH`).
3. Check the version banner and the `PJ C:\…> ` prompt.
4. Type `exit`: the shell closes.

### Step 1 — Line editing and history

**Content:** JLine, FR-01 to FR-11 (prompt, multi-line, Ctrl+C, Ctrl+D, editing, ↑/↓, Ctrl+R, persistent history, `history`, `!!`, `!n`); supervisor and `Outcome` result (FR-56), terminal restoration (FR-59), log (FR-60).

**Acceptance test:**
1. Type `bonjour`, `test un`, `test deux` (an `unknown command: …` error is expected).
2. ↑ three times: the lines come back in reverse order.
3. Ctrl+R then `un`: `test un` is suggested.
4. Quit, relaunch: ↑ brings the lines back.
5. `history` lists the entries; `!!` re-runs the last one.
6. Ctrl+C on a line being typed clears it; Ctrl+D on an empty line quits the shell.

### Step 2 — Native commands

**Content:** minimal lexer/parser (commands, arguments, strings, variables), `PATH` resolution, execution with inherited stdout/stderr, error stream, `$last` (`NativeRun`), `$exit`, `$?`, assignment `$x = …` (line capture), detached GUI applications, `which`, redirections `>`, `2>`, native command encoding, `cd`/`pwd` navigation, chaining with `;` `&&` `||`, Ctrl+C on a native command. FR-03, FR-04b, FR-04c, FR-13 to FR-15, FR-31, FR-32b, FR-34, FR-37 to FR-40b, FR-57 (levels 1-2 for native commands).

**Acceptance test:**
1. `git --version` displays the version.
2. `git log`: colors and paging work.
3. `$l = ipconfig` then `$l[0]` displays the first line.
4. `^cmd /c "exit 3"` then `$exit` displays `3`.
5. `git commandeinconnue`: error message in red.
6. `git log > log.txt` creates the file.
7. `notepad`: Notepad opens and the prompt comes back immediately.
8. `which git` displays the path of the executable.
9. `cd C:\Windows`, `cd ..`, `cd -`, `cd ~`, `pwd`; `cd "C:\\Program Files"`.
10. `ipconfig` into a variable (`$l = ipconfig`) then `$l`: accented characters are correct on a French Windows.
11. `^cmd /c "exit 1" || "échec"` displays `échec`; `git --version && "ok"` displays the version then `ok`; `^cmd /c "exit 1" && "jamais"` displays nothing.
12. `ping -t localhost` then Ctrl+C: `ping` stops and the prompt comes back.

### Step 3 — Object model and `ls` cmdlet

**Content:** `powerj-api` (FR: §4.2), cmdlet registry, `env` cmdlet (FR-36b) and encoding setting via variable (FR-40b), cmdlet > native priority, `^`, Unix option binding (FR-18 to FR-20), access to object properties (FR-27 to FR-29: records, getters, fields), type-based display (FR-30), unrolling (FR-30b), `ls` cmdlet (FR-35), `help` (FR-45).

**Acceptance test:**
1. `ls` displays a `name size modified dir` table.
2. `ls -r --filter *.txt` recursively lists the `.txt` files.
3. `(ls)*.name` displays the names only.
4. `$f = ls` then `$f[0].size` and `$f[0].path.parent`.
5. `ls --recurce`: error with the suggestion `--recurse`.
6. `help ls` and `ls --help` display the help.
7. `^ls` runs the native `ls` (if Git Bash is installed); `which ls` reports `cmdlet`.
8. `env`, `env PATH`, `env --set MAVEN_OPTS -- -Xmx2g` then `env MAVEN_OPTS`, `env --unset MAVEN_OPTS`.
9. `env --append PATH C:\tools`: a tool in `C:\tools` becomes executable and `which` finds it.
10. `env --set POWERJ_NATIVE_ENCODING_GIT UTF-8` then `$l = git log --oneline`: accented characters are correct.

### Step 4 — Pipeline and `where` cmdlet

**Content:** streaming pipeline (virtual threads, bounded queues, cascading cancellation), expression language (FR-32, FR-33), unit literals (FR-19), `where` cmdlet (FR-36), native commands in the pipeline (`String` lines, cmdlet → native, native → native), `2>&1`, Ctrl+C on a pipeline, `--on-error`, non-interactive mode (FR-04d).

**Acceptance test:**
1. `ls -r | where { $_.size > 1mb }`.
2. `ls | where { $_.name.endsWith(".java") && !$_.dir }`.
3. `ls | where size > 10kb` (short form).
4. `git status --porcelain | where { $_.startsWith(" M ") }`.
5. `ipconfig | where { $_.contains("IPv4") }`.
6. `ls | ^more`: paged output.
7. `ls -r C:\ | where { $_.ext == "log" }` then Ctrl+C: immediate stop.
8. `git commandeinconnue 2> err.txt`: `err.txt` contains the message.
9. `env | where { $_.name.startsWith("JAVA") }`.
10. From `cmd.exe`: `powerj -c "ls | where { $_.size > 1mb }"`; `powerj -c "^cmd /c exit 3"` then `echo %ERRORLEVEL%` displays 3; `dir /b | powerj -c "where { $_.endsWith(\".txt\") }"`.

### Step 5 — Java interoperability

**Content:** §3.13 (FR-46 to FR-55): static calls, static fields, `import`, `new`, instance calls, overloads and conversions, varargs, casts, blocks → functional interfaces, exceptions, `help members` / `help <classe>`; full `java.se` jlink runtime; robustness of Java calls: cooperative cancellation and abandonment (FR-57), interceptions (FR-58), fatal errors (FR-56).

**Acceptance test:**
1. `java.util.List.of("apple", "banana", "orange") | where { $_.contains("b") }` displays `banana`.
2. `$l = java.util.List.of("apple", "banana")` then `$l.size()` displays `2`.
3. `Math.max(3, 7)` and `java.lang.Math.PI`.
4. `LocalDate.now().plusDays(10).dayOfWeek` (no import: `java.time` is imported by default); `import java.security.*` then `MessageDigest.getInstance("SHA-256")`.
5. `new java.io.File("C:\\Windows").listFiles() | where { $_.directory }`.
6. `$l.stream().map({ $_.toUpperCase() }).toList()`.
7. `String.format("%s-%05d", "id", 42)` (varargs + conversion).
8. `Integer.parseInt("x")`: readable `NumberFormatException` error, stack trace visible with `--debug`.
9. `java -version` still launches the native `java` (if it is installed).
10. `help members $l` and `help java.util.List`.
11. `Stream.iterate(0, { $_ + 1 }).forEach({ $_ })` then Ctrl+C: the prompt comes back.
12. `System.exit(0)`: the shell closes cleanly (history saved); `System.setOut(null)`: refused with a message.
13. `new ArrayList().addAll(Collections.nCopies(2000000000, "x"))`: out-of-memory error, the shell remains usable.

### Step 5b — Java alignment

Delivered with step 5 (same PR, same exe).

**Content:** FR-33b (lambdas `f ->` and `(a, b) ->`, lambdas without braces in Java calls, method references `Class::method`, `$x::method`, `Class::new`, text blocks `"""…"""`), strict booleans (`where`, `&&`, `||`, `!`, ternary), removal of `$a` / `$b` / `$args`, `map` cmdlet (FR-36c). Update of acceptance tests 4 and 5 and of the specification examples.

**Acceptance test:**
1. `ls -r | where { f -> f.size > 1mb && !f.dir }`.
2. `ls -r | map { f -> f.name + " : " + f.name.length() }`; also works when `ls` returns only one file.
3. `ls | map FileEntry::name` and `env | map EnvVar::name`.
4. `$l = List.of("apple", "banana", "kiwi")` then `$l.stream().filter(s -> s.length() > 4).map(String::toUpperCase).toList()`.
5. `$m = new ArrayList($l); $m.sort((a, b) -> a.length() - b.length()); $m`.
6. `$l.stream().map(Path::of).toList()` and `Stream.of("a", "b").map(StringBuilder::new).toList()`.
7. `ls | where { f -> f.name }`: non-blocking error `the block must return a boolean, got …` for each object.
8. `$m.sort({ $a.length() - $b.length() })`: clear error telling the user to write `(a, b) -> …`.
9. `$min = 1kb; ls | where { f -> f.size > $min }` (shell variables in a lambda).
10. Multi-line text block: `$t = """` … `"""` then `$t.lines().count()`.

### Step 6 — Tab completion and highlighting

**Content:** FR-08, FR-21 to FR-26, FR-24b (Java completion).

**Acceptance test:**
1. `l<Tab>` suggests `ls [pj]` and the native commands starting with `l`.
2. `ls --<Tab>` suggests the options; `ls -r --<Tab>` no longer suggests `--recurse`.
3. `ls C:\Pro<Tab>` completes to `"C:\\Program Files\\` (in quotes because of the space, FR-32b).
4. `ls | where { $_.<Tab>` suggests `name size modified path dir ext`.
5. `$f = ls` then `$f[0].<Tab>`.
6. `^no<Tab>` suggests `notepad`.
7. `java.util.Li<Tab>`, `List.<Tab>`, `$l.<Tab>`, `new java.io.F<Tab>` (Java completion with signatures).
8. Check the colors: cmdlet, native command, unknown command, string, variable.

### Step 7 — Third-party modules

**Content:** `powerj-api` publishable on its own, loading of `~/.powerj/modules/*.jar` into isolated `ModuleLayer`s, `mod-load`, `mod-list`, collision handling (FR-17), sample module `greet` (§4.3).

**Acceptance test:**
1. Copy `greet.jar` (CI artifact) into `~/.powerj/modules/`, relaunch.
2. `greet --name Yves -c 2` displays two objects.
3. `gr<Tab>` and `greet --<Tab>` complete.
4. `greet -n Yves | where { $_.message.contains("Yves") }`.
5. `help greet` displays the generated help.
6. `mod-list` lists the module.
7. `new com.example.greet.Greeting(...)`: `class not found: com.example.greet.Greeting` error (module classes are not exposed).

### After these steps

The backlog cmdlets (§12.3) are added **one per mini-iteration**, each with a short specification (options, output record, CA), an exe and an acceptance checklist.

| Mini-iteration | Cmdlet / feature | Specification | Acceptance test |
|---|---|---|---|
| 8 | `collect` | FR-36d | `docs/acceptance/step-8-collect.md` |
| 9 | i18n (en/fr) | FR-61 | `docs/acceptance/i18n.md` |
| 10 | `~` = `HOME` | FR-62 | `docs/acceptance/tilde.md` |
| 11 | `profile.pj` | FR-63 | `docs/acceptance/profile.md` |
| 12 | `grep` and `powerj-fs` | FR-64 | `docs/acceptance/grep.md` |
| 13 | `cat` | FR-65 | `docs/acceptance/cat.md` |
| 14 | Preview mode (Alt+V) | FR-66 | `docs/acceptance/preview.md` |
| 15 | `sort` | FR-67 | `docs/acceptance/sort.md` |
| 16 | `first`, `last`, `range`, `stopInput` | FR-68 | `docs/acceptance/first-last-range.md` |
| 17 | `select`, `Row` | FR-69 | `docs/acceptance/select.md` |
| 18 | `count`, `measure` | FR-70 | `docs/acceptance/count-measure.md` |
| 19 | `group` | FR-71 | `docs/acceptance/group.md` |
| 20 | `mkdir`, `touch`, `cp`, `mv`, `rm` | FR-72 | `docs/acceptance/fileops.md` |
| 21 | `cp -r -p`, `rm -r -p` (parallel) | FR-72b | `docs/acceptance/fileops.md` |
| 22 | `to-json`, `from-json`, `to-csv`, `from-csv` | FR-73 | `docs/acceptance/json-csv.md` |
| 23 | `ps`, `kill` | FR-74 | `docs/acceptance/ps-kill.md` |
| 24 | Background execution `&`, `jobs` | FR-75 | `docs/acceptance/background.md` |
| 25 | Perf mode (Alt+P), `perf` | FR-76 | `docs/acceptance/perf.md` |
| 26 | Optional JavaFX module `powerj-fx`, `grid` (table, sort, filter, progressive loading, `--pass-thru`) | FR-77 | `docs/acceptance/fx-grid.md` |
| 27 | `join` (inner and left outer join by key) | FR-78 | `docs/acceptance/join.md` |
| 28 | Wildcards in the arguments of a native program, case rule of wildcards | FR-40 | `docs/acceptance/wildcards.md` |
| 29 | The shell is case-sensitive: options, enum values, units, literals, settings, `ps`, `env` | FR-12, FR-18, FR-19, FR-20 | `docs/acceptance/case-sensitivity.md` |
| 30 | Configurable prompt: `$prompt`, `$POWERJ_MODE_CURRENT`, `$ansi`, `POWERJ_PROMPT_TIMEOUT_MS` | FR-79 | `docs/acceptance/prompt.md` |
| 31 | Calling a block held by a variable: `$f(a, b)` | FR-80 | `docs/acceptance/block-call.md` |
| 32 | Local variables in a block: `{ p -> var s = …; s.toUpperCase() }` | FR-81 | `docs/acceptance/local-variables.md` |
| 33 | Handlers of the shell's events: `on-event exit { … } --name …`, `--remove <names>`, `POWERJ_ON_EVENT_WARN_REPLACE`, `POWERJ_EXIT_TIMEOUT_MS`, `on-event int { … }`, `on-event err --type … { … }`, `on-event cd { … }`, `on-event line-start { … }`, `on-event line-end { … }`, `on-event job-end { … }` (#265) | FR-82 | `docs/acceptance/on-event.md` |
| 34 | Subshell: `$(cd sub && $pwd)`, statements on several lines, its value, `exit` inside, its own `on-event` handlers (#269) | FR-83 | `docs/acceptance/subshell.md` |
| 35 | `sink`: swallow the pipeline objects, keep the side effects and the errors (#273) | FR-84 | `docs/acceptance/sink.md` |

Version 2 will introduce scripting (`if`, `foreach`, functions, `.pj` files).

---

## 12. Appendices

### 12.1 Grammar (EBNF, v1)

```ebnf
script            = line { ( ";" | "&&" | "||" | "&" ) line } [ ";" | "&" ] ;   (* "&": background, FR-75 *)
line              = import | [ assignment | pipeline ] [ redirection* ] ;
import            = "import" qualified_name [ ".*" ] ;
assignment        = variable "=" pipeline ;
pipeline          = stage { "|" stage } ;
stage             = java_expression | command | "(" pipeline ")" | subshell ;
(* java_expression is tried first: qualified_name directly followed by "(", "new",
   cast, or a name designating a known class/static field (FR-46) *)
java_expression   = postfix ;
command           = [ "^" ] name { argument } ;
argument          = option | value | block ;
option            = "-" letter { letter } | "--" ident [ "=" value ] | "--" ;
value             = compound_word | string | number | unit | variable_access | list | word ;
compound_word     = piece piece { piece } ;   (* pieces without a blank: "my docs"/*, $dir/*.txt, --message="a b" (FR-32c) *)
piece             = string | variable_access | word ;   (* a variable only at the start of the word or after a string or a variable; a word ends at '"' *)
block             = "{" [ params "->" ] body "}" ;
body              = { body_item ";" } [ "return" ] expression [ ";" ] ;   (* FR-81 *)
body_item         = "var" ident "=" expression | ident "=" expression | expression ;
lambda            = params "->" ( expression | "{" body "}" ) ;   (* FR-33b; with braces: a statement lambda, FR-81 *)
params            = ident | "(" [ ident { "," ident } ] ")" ;
redirection       = ( ">" | ">>" | "2>" | "2>>" ) path | "2>&1" ;

expression        = or_expression [ "?" expression ":" expression ] ;
or_expression     = and_expression { "||" and_expression } ;
and_expression    = equality { "&&" equality } ;
equality          = comparison [ ( "==" | "!=" ) comparison ] ;
comparison        = sum [ ( "<" | "<=" | ">" | ">=" ) sum ] ;
sum               = product { ( "+" | "-" ) product } ;
product           = unary { ( "*" | "/" | "%" ) unary } ;
unary             = [ "-" | "!" ] [ cast ] postfix ;
cast              = "[" qualified_name "]" ;
postfix           = primary [ arguments ] { "." ident [ arguments ] | "*." ident [ arguments ] | "::" ident | "[" expression "]" } ;   (* "*.": each element; primary arguments: only after a variable, the call of its block (FR-80) *)
arguments         = "(" [ java_argument { "," java_argument } ] ")" ;   (* no space before "(" *)
java_argument     = lambda | expression | block ;              (* lambda, block, method_reference → functional interface *)
primary           = literal | variable | "(" pipeline ")" | subshell | list | method_reference
                    | "new" qualified_name arguments
                    | qualified_name [ arguments ] ;              (* class, static field or static method *)
qualified_name    = ident { "." ident } ;
method_reference  = ( qualified_name | variable ) "::" ( ident | "new" ) ;
variable_access   = postfix ;
variable          = "$" ( ident | "_" | "?" ) ;
list              = "[" [ expression { "," expression } ] "]" ;
literal           = string | character | number | unit | "true" | "false" | "null" | "now" ;
unit              = number ( "b" | "kb" | "mb" | "gb" | "tb" | "s" | "m" | "h" | "d" ) ;
subshell          = "$(" ( expression | script ) ")" ;   (* FR-83: one expression first; in script, a line break is ";" except after "|", "&&", "||" *)
string            = '"' { char | escape | "$" ident | subshell } '"' | text_block ;
escape            = "\\" ( "\\" | '"' | "n" | "t" | "r" | "$" | "u" hex hex hex hex ) ;
character         = "'" ( char | escape ) "'" ;
word              = { non_blank_char } ;   (* unquoted argument: taken as is, literal "\" *)
```

### 12.2 Sample sessions (scope: `ls` + `where` + native commands)

```text
PJ C:\dev> ls -r --filter *.java | where { $_.modified > now - 1d }
PJ C:\dev> $gros = ls -r | where size > 100mb
PJ C:\dev> $gros.path
PJ C:\dev> git branch --list | where { $_.contains("feature") }
PJ C:\dev> ls -d | where { $_.name.matches("^[a-m].*") } | ^more
PJ C:\dev> mvn -q verify; $exit
PJ C:\dev> code .                       # graphical application, returns control immediately
PJ C:\dev> java.util.List.of("apple", "banana", "orange") | where { $_.contains("b") }
PJ C:\dev> ls -r --filter *.log | where { Files.size($_.path) > 10mb }
PJ C:\dev> (ls)*.name.stream().map({ $_.toUpperCase() }).sorted().toList()
```

### 12.3 Cmdlet backlog (outside the current scope)

This table is the history of the cmdlet backlog. **Open work is tracked in [GitHub issues](https://github.com/yp44/powerj/issues)**
(see [CONTRIBUTING.md](../CONTRIBUTING.md#the-backlog)): a cmdlet that is wanted gets an issue, and a row here once it is
done or cancelled.

| Cmdlet | Description | Planned output record |
|---|---|---|
| ~~`cat`~~ | Read files — **done** (FR-65) | `String`, `CatLine`, `CatContent` |
| ~~`find`~~ | Advanced search — **cancelled** (`ls -r --filter`, `where` and `^find` cover it) | `FileEntry` |
| ~~`cp`, `mv`, `rm`, `mkdir`, `touch`~~ | File operations — **done** (FR-72) | `FileEntry`, `FileOperation` |
| ~~`ps`, `kill`~~ | Processes — **done** (FR-74) | `ProcessEntry` |
| ~~`select`~~ | Attribute projection — **done** (FR-69); `--expand` not done ([issue #53](https://github.com/yp44/powerj/issues/53)) | `Row` |
| ~~`sort`~~ | Sorting — **done** (FR-67) | unchanged |
| ~~`collect`~~ | Gather into a list — **done** (FR-36d) | `Collected` |
| ~~`first`, `last`~~ | First / last N — **done** (FR-68) | unchanged |
| ~~`range`~~ | Objects between two bounds — **done** (FR-68) | unchanged |
| ~~`group`~~ | Grouping — **done** (FR-71) | `Group` |
| ~~`join`~~ | Join of two sources by key — **done** (FR-78) | `Row` |
| ~~`count`, `measure`~~ | Aggregates (count, sum, average, min, max) — **done** (FR-70) | `Long`, `Row` |
| ~~`uniq`~~ | Deduplication — **cancelled** (`group` covers it) | unchanged |
| ~~`sink`~~ | Swallow the pipeline objects, as `/dev/null` — **done** (FR-84) | nothing |
| `tee` | Copy into a variable | unchanged |
| `table`, `tree` | Display formats | — |
| ~~`from-json`, `to-json`, `from-csv`, `to-csv`~~ | Conversions — **done** (FR-73) | `Row` / `String` |
| `http`, `ping` | Network | `HttpResponse`, `PingResult` |
| ~~`env`~~ | Environment variables — **done** (FR-36b) | `EnvVar` |
| `open` | Open with the associated application | — |
| ~~`grid`~~ | Table window with sort, filter and selection (`Out-GridView`) — **done**, optional module `powerj-fx` (FR-77) | unchanged with `--pass-thru` |

Target vision once the backlog is complete:

```text
find src --name *.java --since 7d | where { $_.size > 2kb } | group { $_.path.parent }
    | sort count --desc | first 5 | to-json > rapport.json
```

With the cmdlets of the roadmap (`find` was cancelled), the end-to-end check is `docs/acceptance/pipeline-v1.md`.

### 12.4 PowerShell → PowerJ mapping

| PowerShell | PowerJ |
|---|---|
| `Get-ChildItem -Recurse -Filter *.java` | `ls -r --filter *.java` |
| `Where-Object { $_.Length -gt 1MB }` | `where { $_.size > 1mb }` or `where { f -> f.size > 1mb }` |
| `ForEach-Object { $_.Name }` | `map { f -> f.name }` or `map FileEntry::name` |
| `$_.Name -like '*.txt'` | `$_.name.endsWith(".txt")` |
| `-and`, `-or`, `-not` | `&&`, `\|\|`, `!` |
| `$_ -match 'IPv4'` | `$_.contains("IPv4")` / `$_.matches(".*IPv4.*")` |
| `$LASTEXITCODE` | `$exit` |
| `& "C:\outil.exe"` | `^"C:\outil.exe"` |
| `Start-Process notepad`, `Start-Job` | `notepad &` (native commands only, FR-75); `jobs` |
| `Get-Member` | `help members` |
| `Out-GridView`, `Out-GridView -PassThru`, `-Wait` | `grid` (optional module `powerj-fx`), `grid --pass-thru`, `grid --wait` (FR-77) |
| `[System.Math]::Max(3, 7)` | `Math.max(3, 7)` |
| `[System.IO.File]::ReadAllLines("a.txt")` | `java.nio.file.Files.readAllLines(Path.of("a.txt"))` |
| `New-Object System.Text.StringBuilder` | `new StringBuilder()` |
| `using namespace System.Security` | `import java.security.*` (java.io, java.util, java.nio.file… are imported by default) |
| `[int] "42"` | `[int] "42"` |

### 12.5 Open questions for the PM

1. **Colors and theme**: should a configurable light / dark theme be available as early as v1?
2. **Code signing** of the exe and the installer (avoids the SmartScreen warning): is a certificate available?
3. **Installer name and publisher** displayed in "Programs and Features".
4. **Dictionary literals** (`{k: v}`): useful in v1 or postponed? (With interop, `java.util.Map.of("k", "v")` already covers the need.)
5. **License** of the `powerj-api` module for third-party module authors (same license as the project?).
6. **Interop and side effects**: should there be a configuration option to disable Java interop (`interop.enabled=false`) in restricted contexts?
