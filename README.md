# PowerJ

[![CI](https://github.com/yp44/powerj/actions/workflows/ci.yml/badge.svg)](https://github.com/yp44/powerj/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Java 25](https://img.shields.io/badge/Java-25-orange.svg)

**An interactive, object-oriented shell written in Java 25.** Commands return **Java objects** instead of text, you filter them on their properties in a pipeline, native programs work as in any shell, and **the whole Java API of the JRE** is available right at the prompt.

```text
PJ ~/dev/powerj> ls -r --filter *.java | where { $_.size > 10kb }

name               size      modified              dir
----               ----      --------              ---
Parser.java        14.2 KB   2026-10-05 18:12      false
Evaluator.java     11.8 KB   2026-10-06 09:40      false

PJ ~/dev/powerj> grep "TODO|FIXME" src -r -p 16 | map { m -> m.path.fileName + ":" + m.line }
Parser.java:118
Evaluator.java:57
Evaluator.java:203
PJ ~/dev/powerj> git status --porcelain | where { $_.startsWith(" M ") }
 M src/core/Parser.java
PJ ~/dev/powerj> java.util.List.of("apple", "banana", "orange") | where { $_.contains("b") }
banana
PJ ~/dev/powerj> LocalDate.now().plusDays(10).dayOfWeek
FRIDAY
PJ ~/dev/powerj> help members (cat -n pom.xml).get(0)

name        kind      type
----        ----      ----
path        property  Path
line        property  int
length      property  int
text        property  String
length()    method    int
line()      method    int
path()      method    Path
text()      method    String
toString()  method    String
```

## Contents

- [What is PowerJ?](#what-is-powerj)
- [Philosophy](#philosophy)
- [Features at a glance](#features-at-a-glance)
- [Getting started](#getting-started)
- [Configuration](#configuration)
- [How it works](#how-it-works)
- [Writing your own cmdlet](#writing-your-own-cmdlet)
- [Tests](#tests)
- [Status and roadmap](#status-and-roadmap)
- [Documentation](#documentation)
- [License](#license)

## What is PowerJ?

PowerJ is a command shell in the spirit of PowerShell, built for people who live in a Unix-style terminal and know Java:

- its built-in commands, the **cmdlets** (`ls`, `grep`, `cat`, `where`, `map`…), produce typed Java objects — usually `record`s such as `FileEntry(name, size, modified, path, dir, ext)` — that flow through the pipeline;
- the expressions you write in `{ … }` blocks, in arguments or at the start of a line **are Java**: `$_.size > 10kb`, `f -> f.name.endsWith(".md")`, `String::toUpperCase`, `Math.max(3, 7)`, `new StringBuilder()`;
- any other word is looked up on the `PATH` and run as a **native command** (`git`, `mvn`, `docker`…), whose output becomes a stream of `String` lines that cmdlets can filter.

It runs on **Linux, macOS and Windows**: the build produces a self-contained launcher with its own Java runtime for each platform.

## Philosophy

- **Objects, not text.** A cmdlet emits records; you select on properties (`where { $_.size > 1mb }`) instead of cutting columns with `awk`. Displaying is the last step: tables are formatted only when the objects reach the terminal.
- **Short names, Unix options.** PowerShell's ideas without `Get-ChildItem -Recurse`: each cmdlet has one short lowercase name, and options follow the Unix convention (`-r`, `-ra`, `--recurse`, `--filter=*.java`, `--`; a long option is written whole, as the help shows it).
- **Native commands are first-class.** `git`, `mvn` or `notepad` run exactly as in a classic shell; their stdout/stderr stay streams; cmdlets and native commands mix freely in a pipeline. `^ls` always runs the native program when a cmdlet has the same name.
- **Java is the expression language.** No new DSL to learn: Java syntax, operators, lambdas and method references, plus direct access to every public class of the `java.*` modules.
- **The shell never crashes.** Every line runs under a supervisor; Ctrl+C cancels the running command (a second Ctrl+C abandons a stuck computation) without leaving the shell; errors are short readable messages (`$debug = true` shows the Java stack trace).
- **Streaming with backpressure.** Pipeline stages are connected by bounded queues: `ls -r /` piped into a slow consumer does not fill memory.
- **Extensible by dropping a jar.** A third-party module is a plain jar implementing a small API; it gets option parsing, completion, help and table display for free.
- **An exemplary modern Java codebase.** Records, sealed interfaces, pattern matching, virtual threads, scoped values, the FFM API — used where they bring a concrete benefit ([§6 of the specification](docs/SPECIFICATION.md#6-use-of-modern-java-features)).

Out of scope for v1: control structures (`if`, `foreach`, functions — planned for v2), syntax compatibility with bash or PowerShell, remoting.

## Features at a glance

### Cmdlets

| Cmdlet | What it does | Acceptance checklist |
|---|---|---|
| `ls` | Lists files as `FileEntry` records (`-r` recursive, `--max-depth 2`, `-a` hidden, `--filter *.java`, `-d` dirs, `-p 16` parallel walk; `link` and `hidden` are properties) | [step-3](docs/acceptance/step-3.md) |
| `grep` | Java regex search in files and folders, or in the pipeline objects; `GrepMatch` records with highlighted matches and capture groups | [grep](docs/acceptance/grep.md) |
| `cat` | Reads files as lines (`-l`), one text (`-t`), numbered `CatLine` records (`-n`) or a `CatContent` (`-c`) | [cat](docs/acceptance/cat.md) |
| `where` | Filters objects: `where { $_.size > 1mb }`, `where { f -> f.dir }`, short form `where name == usr` | [step-4](docs/acceptance/step-4.md) |
| `map` | Transforms objects: `map { f -> f.name }`, `map FileEntry::name` | [step-5b](docs/acceptance/step-5b.md) |
| `sort` | Sorts objects by keys: `sort size --desc`, `sort dir name`, `sort { $_.name.length() }`, `-i` ignores case | [sort](docs/acceptance/sort.md) |
| `first`, `last` | The first / last objects: `ls -r \| first 5` stops the walk as soon as it has them | [first-last-range](docs/acceptance/first-last-range.md) |
| `range` | Objects between two bounds: positions (`range --from 5 --to 10`), regular expressions on a property (`range --from Paul --to Peter --property name`) or blocks, `--exclude`, `--repeat` | [first-last-range](docs/acceptance/first-last-range.md) |
| `select` | Chooses and computes columns: `select name size`, `select file=name kb={ $_.size / 1kb }`; first in a pipeline it gives one row: `select content={(cat a.txt)}`; the `Row`s are tables and their columns stay properties (`\| sort kb -d`) | [select](docs/acceptance/select.md) |
| `count`, `measure` | Count the objects (`ls -r \| count`); count, sum, average, min and max of a property (`ls -r \| measure size`, sizes in readable form) | [count-measure](docs/acceptance/count-measure.md) |
| `sink` | Reads every object and emits nothing, as `/dev/null`: `$files = $(touch notes.txt \| sink; ls)`; the stages before it run to the end and their errors are still reported | [sink](docs/acceptance/sink.md) |
| `group` | Groups by key: `ls -r \| group ext \| sort count -d \| first 5`; one `Group(key, count, items)` per key, several keys allowed, `--no-items` keeps only the counts | [group](docs/acceptance/group.md) |
| `join` | Joins the pipeline objects with those of another source by key: `cat a.csv \| from-csv \| join --right { (cat b.csv \| from-csv) } -k id`; one `Row` per matching pair, `--left-key`/`--right-key` when the keys differ, `-o` keeps the objects without a match | [join](docs/acceptance/join.md) |
| `mkdir`, `touch`, `cp`, `mv`, `rm` | File operations, also from the pipeline (`ls --filter *.tmp \| rm -v`); `-n` dry run, `-f` to overwrite, `-r` for folders, `-p <n>` to copy or remove a tree in virtual threads (`cp`, `rm`); `rm` and `mv` refuse the protected paths listed in `~/.powerj/protected-paths` | [fileops](docs/acceptance/fileops.md) |
| `to-json`, `from-json`, `to-csv`, `from-csv` | JSON and CSV: `ls \| select name size \| to-json > files.json`, `cat files.json \| from-json \| where { $_.size > 1kb }`, `cat data.csv \| from-csv -d ";"`; always an array, JSON Lines with `-l`, CSV values as strings, objects as `Row`s | [json-csv](docs/acceptance/json-csv.md) |
| `ps`, `kill` | Processes as objects: `ps java \| sort cpu --desc \| first 3`, `ps notepad \| kill -n`, then `ps notepad \| kill -w`; `-f` forcible stop, `-v` shows what was stopped | [ps-kill](docs/acceptance/ps-kill.md) |
| `perf` | What perf mode (Alt+P) measured, as records: `perf \| sort active -d \| first 1`, `perf --view blocks`, `perf --view hot`, `perf --save f.jfr`; views `stages`, `blocks`, `natives`, `phases`, `jvm`, `lines`, `hot`, `gc`, `alloc` | [perf](docs/acceptance/perf.md) |
| `grid` | **Optional module** `powerj-fx`: shows the objects in a JavaFX window, with sorting and filtering by column, loading while the pipeline runs, copy, and `--pass-thru` to send the ticked rows on: `ls -r \| grid`, `ps \| grid --columns pid,name`, `ls -r \| grid --pass-thru \| rm` | [fx-grid](docs/acceptance/fx-grid.md) |
| `collect` | Gathers a pipeline into one list: `(ls -r \| collect).size()` | [step-8](docs/acceptance/step-8-collect.md) |
| `env` | Reads and sets environment variables (`env PATH JAVA_HOME`, `env --set GREETING hello world`, `env --set MAVEN_OPTS -- -Xmx2g`) | [step-3](docs/acceptance/step-3.md) |

Built-in commands: `cd` (`cd -`, `cd ~`, `cd D:`), `pwd`, `which`, `help` (`help ls`, `help java.util.List`, `help members $x`), `history` (plus `!!`, `!n`, `!text`), `import`, `mod-load`, `mod-list`, `jobs`, `on-event` (`on-event exit { (rm -r $tmp) } --name tmp`), `exit [code]`.

### Java at the prompt

```text
PJ> Math.max(3, 7)                                   # static methods and fields (Math.PI)
PJ> $sb = new StringBuilder("ab"); $sb.reverse()     # constructors, instance methods
PJ> $l = List.of("b", "a", "ccc")
PJ> $l.stream().filter(s -> s.length() > 1).toList()  # lambdas → functional interfaces
PJ> $l | map String::toUpperCase                     # method references
PJ> $add = { (a, b) -> a + b }; $add(1, 2)           # a block in a variable is called as a function
PJ> $hi = { p -> var s = "Hi " + p; s.toUpperCase() }  # local variables, then the value of the block
PJ> (ls)*.name                                       # *. applies .name to each element
PJ> [long] 5 ; import java.security.*                # casts, imports (java.util, java.io, java.nio.file, java.time… by default)
PJ> "today is $(LocalDate.now().dayOfWeek)"         # $( … ) inside strings, """ text blocks
```

Overloads, varargs and argument conversions follow Java rules; `System.exit` and the like are turned into the `exit` command, however they are written (direct call, `System::exit`, reflection), so that a mistyped line cannot kill the shell. This guards against accidents; it is not a sandbox.

### Shell language

- **Pipelines** `|` of cmdlets, native commands and expressions; collections are unrolled element by element.
- **Chaining** like Java statements: `a ; b`, `a && b`, `a || b` (`mvn package && java -jar target/app.jar`); `$?` and `$exit` give the last result.
- **Subshell** `$( … )`: statements chained as on a line, run on a copy of the shell's state, so a `cd`, an `env --set`, an `import` or a variable inside is forgotten at its end: `$(cd build && mvn -q package) && java -jar build/target/app.jar`; its value is what its statements emit (`$b = $(cd /tmp; $pwd)`), its own `on-event exit` handlers clean up when it ends.
- **Background** native commands with `&`, as on Unix: `xeyes &` gives the prompt back at once; `jobs` lists them, `jobs | kill` stops them, and the end of each one is reported before the prompt.
- **Event handlers** with `on-event`: a block that runs when the shell ends, whatever ends it (`exit`, Ctrl+D, the end of a script, an error, `SIGTERM`), when Ctrl+C cancels a line, when a line fails, when `cd` changes the directory, around each line typed, or when a background job ends; see *Configuration*.
- **Variables** `$x = …`, `$_` in blocks, `$errors`, `$profile`.
- **Unit literals** `512b 10kb 1gb`, `30s 5m 7d`, usable in options and expressions.
- **Redirections** `>`, `>>`, `2>`, `2>>`, `2>&1`; `~` is the home directory in any unquoted argument.

### Line editing

Persistent history with prefix search on ↑/↓, **Ctrl+R** reverse search, **Tab completion** (commands tagged `[pj]` / `[internal]` / `[native]`, options with descriptions, paths, variables, properties of `$_` and of lambda parameters, Java classes and methods with their signatures), **syntax highlighting** as you type, and a `>>` continuation prompt when a brace, parenthesis or quote is left open or a line ends with `|`, `&&` or `||`.

**Alt+key shortcuts** (Alt+V, Alt+P) are the same as **Escape, then the letter**, which every terminal can send: if Alt does nothing, press Esc, release it, then `v` or `p`. On macOS, Terminal sends `√` and `π` for Option+V and Option+P unless you turn on *Use Option as Meta key* (Terminal: Settings → Profiles → Keyboard; iTerm2: Settings → Profiles → Keys → *Left Option key: Esc+*). Alt+arrows of the preview's banner are understood in the three forms terminals send them (`ESC [ 1 ; 3 X`, `ESC ESC [ X`, `ESC [ 1 ; 9 X`); a terminal or multiplexer that keeps them for itself can still change the settings with `env`.

### Preview mode

Press **Alt+V**: the prompt becomes `PJ?` and the first results of the line appear **below it while you type**, before Enter, for the pipeline stage under the cursor. Only what changes nothing runs: cmdlets declared `preview = true` and a fixed set of JDK methods; a native command, a built-in command, a Java call that could change something, an assignment or a redirection pauses the preview with the reason. Enter executes the line as usual. Details: FR-66 in the specification, checklist [preview](docs/acceptance/preview.md).

```text
PJ? C:\dev> ls -r --filter *.java | where { f -> f.size > 10kb }█
── FileEntry · 10+ ──────────────────────────────────
name              size      modified          dir
Parser.java       12.4 KB   2026-10-12 09:41  false
…
```

### Perf mode

Press **Alt+P**: the prompt becomes `PJ%` and each line you run is measured. A gray summary follows the output: the time of every stage of the pipeline split into **active** (its own work), **starved** (waiting for the previous stage) and **blocked** (waiting for the next one), the objects in and out, the time spent displaying, and what the JVM did. The **bottleneck** is the stage with the most active time. Alt+P again leaves the mode; perf and preview modes exclude each other. The Java Flight Recorder profiles each measured line, so the summary also names the hottest methods of the bottleneck. Afterwards, the `perf` cmdlet gives the details as records that a pipeline can process, and `perf --save f.jfr` keeps the recording of a line for JDK Mission Control. Details: FR-76 in the specification, checklist [perf](docs/acceptance/perf.md).

```text
PJ% ~/dev> ls -r / | where { $_.size > 1mb } | sort size -d | first 5
…the five files…
── perf · 2.841 s ───────────────────────────────────────────
stage         in     out    active   starved  blocked
ls -r /       -      412k   1.912 s  -        0.801 s  ← bottleneck
where {…}     412k   1.2k   0.601 s  1.900 s  -
sort size -d  1.2k   1.2k   0.010 s  2.800 s  -
first 5       1.2k   5      0.001 s  2.800 s  -
display                     0.020 s
JVM: GC 3 (0.041 s) · heap peak 210.0 MB · classes +112 · JIT 0.310 s
hot (ls -r /): Files.walkFileTree 38% · UnixFileAttributes.get 17% · String.hashCode 6%
PJ% ~/dev> perf --view blocks | sort total -d
```

### Graphical table (optional module)

`grid` opens the objects of a pipeline in a window, like PowerShell's `Out-GridView`. It lives in the separate module **`powerj-fx`** (JavaFX 25), which is **not in the distribution**: it adds about 8 MB to a download and 32 MB once installed, and needs a graphical session (GTK 3 on Linux).

```bash
./mvnw -pl powerj-fx -am package                      # → powerj-fx/target/powerj-fx-<version>-<platform>.zip
unzip powerj-fx/target/powerj-fx-*-linux.zip -d ~/.powerj/modules/     # creates ~/.powerj/modules/fx/ (Windows: Expand-Archive)
```

At the first load PowerJ asks once whether the module may use native code (JavaFX does) and records the answer in `config.properties` (`modules.nativeAccess.io.powerj.fx=sha256:…`: the answer is tied to the content of the module, so a replaced jar asks again); without a terminal (`powerj -c`, a script) the module is not loaded until the answer is there, and the message gives the line to put in the file. `mod-load ~/.powerj/modules/fx` loads it without a restart.

```text
PJ ~/dev> ls -r --filter *.java | grid                 # the window opens at once; the prompt comes back
PJ ~/dev> ps | grid --title Processes --columns pid,name,cpu --wait
PJ ~/dev> ls -r | grid --pass-thru | where { $_.size > 1mb } | rm -n     # tick files, OK: they go on in the pipeline
```

- **Sort** by clicking a header (ascending, descending, none; Shift adds a column); the values are compared, not their texts (9 KB before 10 KB).
- **Filter** in the field under each header and in the search box (Ctrl+F). Text columns: `abc`, `=abc`, `!abc`, `/regex/`. Numbers, sizes and dates are typed: `228` means *equal to 228*, `>=2kb`, `1kb..1mb`, `>2026-10`; a drop-down `== < > <= >=` goes before the field of numeric columns.
- **Loading** while the pipeline runs (`loading…`), at most `--max-rows` (100 000) rows, a **Pause** button, Ctrl+C or closing the window stops the pipeline.
- **Copy** selected rows with Ctrl+C (tab-separated) or Ctrl+Shift+C (JSON); right click for the cell, the rows, `Fit to content`, `Hide column`; F3 shows every property of a row; the position and size of the window are remembered.
- **`--raw`**: the real values, without units: sizes in bytes (`14520` rather than `14.2 KB`), durations in seconds (`1.31` rather than `1.310 s`); these columns are then plain numbers to sort and filter.
- **`--pass-thru`**: a check box column, `Select all` / `Unselect all` on the rows the filter shows, `OK` sends every ticked row on (the filtered-out ones too), `Cancel` sends nothing; `--single` allows one row.

Details: [FR-77](docs/SPECIFICATION.md), plan [fx-grid](docs/plans/fx-grid.md).

### Languages

Messages, help, completion and errors in **English or French**; commands and options are the same in both. See [Configuration](#configuration).

## Getting started

### Prerequisites

- **JDK 25** or newer. Maven is not needed: the `mvnw` wrapper downloads Maven 3.10.1.

### Build

```bash
./mvnw verify                 # compile + tests + coverage (80% of lines and branches)
./mvnw -Pdist verify          # + standalone application image (jlink runtime + jpackage launcher)
```

`powerj-fx` is built too (its zip is in `powerj-fx/target/`), but it is not part of the application image.

The image is produced in `powerj-dist/target/jpackage/powerj/` (launcher `bin/powerj` on Linux, `powerj.exe` on Windows; on macOS the bundle `powerj.app`, launcher `Contents/MacOS/powerj`), with a zip archive and its `.sha256` in `powerj-dist/target/`. It embeds its own Java runtime containing all the `java.se` modules: nothing else needs to be installed on the target machine.

Optionally, on Windows, an `.exe` installer (per user, with a Start menu entry and a desktop shortcut; it does not add PowerJ to the `PATH`) is built with `mvnw.cmd -Pdist,installer verify` and requires [WiX](https://wixtoolset.org/) (`dotnet tool install --global wix --version 5.0.2`). The GitHub Actions CI builds and smoke-tests the launcher on every push, and produces the Windows installer as a downloadable artifact.

### Run

| Invocation | Effect |
|---|---|
| `powerj` | Interactive shell (runs `~/.powerj/profile.pj` first) |
| `powerj --no-profile` | Interactive shell without the startup profile |
| `powerj --version` | Prints the version and exits |
| `powerj --help` (or `-h`) | Prints the usage and exits |
| `powerj -c "ls -r \| where size > 1mb"` | Runs one line, then exits |
| `powerj script.pj a b` | Runs a file, then exits (a command may span several lines, as in the profile); `a b` are the list `$args` of the script, also with `-c "line" a b`; the options of PowerJ go before the script, so `script.pj --help` gives the script `--help` |
| `ls /etc \| powerj -c 'where { $_.endsWith(".conf") }'` | Standard input feeds the first stage as `String` lines |
| `powerj --debug …` | Also prints the detailed diagnostic log to the console |
| `powerj --cd ~/dev/myproject` | Starts the session in that directory (`--cd=<dir>` works too; absolute or relative to where `powerj` was started, `~` expanded). With `-c`, a `.pj` file or standard input as well; applied before the profile, so a `cd` in `profile.pj` still wins. Given once, with a path as value (not starting with `-`). A directory that does not exist is an error, exit code 1 |

In non-interactive mode the exit code is the argument of `exit` if called, otherwise 0 on success, the code of the last native command if it failed, or 1 for a PowerJ error.

### A first session

```text
PJ ~> help                                        # overview of commands and syntax
PJ ~> which ls ; which git                        # cmdlet, built-in or native?
PJ ~> ls ~/projects | where { $_.dir }            # objects filtered on a property
PJ ~> ls -r --filter *.java | map { f -> f.size } | collect
PJ ~> grep -ri "todo" src | where { m -> m.path.toString().contains("core") }
PJ ~> git log --oneline | grep -i fix             # native output filtered by a cmdlet
PJ ~> $f = (ls).getFirst() ; help members $f      # what can I do with this object?
PJ ~> Files.readString(Path.of("README.md")).lines().count()
```

## Configuration

PowerJ keeps its files in `~/.powerj/` (`%USERPROFILE%\.powerj\` on Windows, or `$POWERJ_HOME`), created on first launch:

| File / folder | Role |
|---|---|
| `history` | Command history (UTF-8), reloaded at startup. A line that starts with a space is not kept: type ` curl -u me:secret …` to keep a line with a secret out of it |
| `config.properties` | `history.size=10000`, `language=en` (or `fr`), `modules.nativeAccess.<module>=sha256:<fingerprint>` or `=false` (consent to load a module that uses native code, asked once per version of the module). Java properties syntax: a backslash in a value is written twice. A file that cannot be read is reported at startup and the defaults apply |
| `profile.pj` | Commands run when the interactive shell starts: `$proj = Path.of("/home/me/dev")`, `import java.time.*`, `env --set MAVEN_OPTS -- -Xmx2g`, the prompt (`$prompt = { … }`, see below) — errors show their line and never prevent startup ([profile](docs/acceptance/profile.md)) |
| `protected-paths` | Paths that `rm` and `mv` refuse to remove (one per line, `~` for the home folder); written with the defaults of the platform on first launch, then yours to edit ([fileops](docs/acceptance/fileops.md)) |
| `modules/` | Third-party module jars, or folders (a module and its dependencies), loaded at startup |
| `fx-grid.properties` | Position and size of the window of `grid`, written when it is closed |
| `logs/` | Diagnostic log, always in English, made to be shared in a bug report: it never holds the lines you type, only the name of a command (`curl [truncated...]`) |

| Environment variable | Role |
|---|---|
| `POWERJ_HOME` | Location of the configuration folder |
| `POWERJ_LANG` | `en` or `fr` |
| `POWERJ_PERF_AUTOEXIT` | `1`: perf mode ends by itself after the next measured line, so each Alt+P measures one line; set it in `profile.pj` with `env --set` |
| `POWERJ_PERF_JFR_SAMPLEPERIOD` | Sampling period of the profiler in perf mode (default `10ms`; `2ms`, `500us`; minimum `1ms`); set it in `profile.pj` with `env --set` |
| `POWERJ_PERF_JFR_ALLOCTHROTTLE` | Limit of the allocations the profiler samples in perf mode: `100/s`, `5/ms`, `600/m`, or `off`; set it in `profile.pj` with `env --set` |
| `POWERJ_PROMPT_TIMEOUT_MS` | Longest evaluation of `$prompt` (default `500`, at most `10000`); past it, the default prompt is shown for that line |
| `POWERJ_ON_EVENT_WARN_REPLACE` | `true`: `on-event` warns on the error stream when a declaration replaces a handler of the same name (`on-event: the handler tmp (profile.pj:3) is replaced (prompt)`); any other value, or unset (default): silent, never an error; set it with `env --set` |
| `POWERJ_EXIT_TIMEOUT_MS` | Longest run of the `on-event exit` handlers when a signal (`SIGTERM`, `SIGHUP`, the window closed) ends the shell (default `3000`, at most `30000`); past it, the shell ends without waiting for them |
| `POWERJ_NATIVE_ENCODING`, `POWERJ_NATIVE_ENCODING_<NAME>` | Encoding of the output of native commands, globally or for one program |
| `NO_COLOR` | Disables colors |

**Prompt.** `$prompt` set to a block replaces `PJ <dir>> `: the block is evaluated before each line, and what it returns is the prompt. PowerJ puts nothing of its own in it, so a Git branch is the block's business, for example in `profile.pj`:

```text
# runs a program in the current directory and gives its output, without its errors (outside a repository: "")
$git = { args -> new String(new ProcessBuilder(args).directory($pwd.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
                 .start().getInputStream().readAllBytes()).strip() }
# "1\t2" from git rev-list → " ↑2 ↓1": commits ahead of and behind the upstream
$aheadBehind = { counts -> var c = counts.split("\t"); counts.isEmpty() ? "" : " ↑" + c[1] + " ↓" + c[0] }
$prompt = { ($? ? "" : $ansi.red("✗ ")) + "PJ " + $pwd + " " + $ansi.green($git(["git", "branch", "--show-current"]))
            + $aheadBehind($git(["git", "rev-list", "--left-right", "--count", "@{u}...HEAD"])) + "> " }
```

```text
PJ /home/me/dev/powerj main ↑2 ↓1>
```

- The block does not change `$?`, `$exit`, `$last` or `$errors`: it can show the status of the line typed before it.
- `$POWERJ_MODE_CURRENT` is `normal`, `preview` (Alt+V) or `perf` (Alt+P) when the block runs; the prompt is computed again when the mode changes.
- `$ansi` colors a text: `green`, `red`, `yellow`, `blue`, `magenta`, `cyan`, `white`, `black`, `gray`, `color(0..255, x)`, `bold`, `dim`, `italic`, `underline`; without colors (`NO_COLOR`, no terminal) the text is left alone. The text is shown as it is: a `%` is never read as a JLine pattern.
- A block that fails, returns `null`, or is slower than `POWERJ_PROMPT_TIMEOUT_MS` gives the default prompt, and a message below the line says why (with the Java stack trace if `$debug = true`); Ctrl+C during the evaluation gives it at once. `$prompt = null` brings the default prompt back ([prompt](docs/acceptance/prompt.md)).

**Event handlers.** `on-event` runs a block when something happens to the shell. `exit`: the shell ends, whatever ends it: `exit`, Ctrl+D, the end of a script, the error or the Ctrl+C that stops one, a signal (`SIGTERM`, `SIGHUP`, the console window closed). `int`: Ctrl+C cancels a line, at the prompt, in the profile or in a script. `err`: a line fails, as bash's `ERR`: its last statement failed (an error, a native command that returned a code other than 0) and no `&&` or `||` tested it. Every handler has a name, unique in the session: `--name` is required, and declaring a name again replaces that handler where it stands, so running the profile again adds no duplicate. Handlers of different names add up, and run from the last declared to the first; one handler may cover several events (`--event exit,int`). `on-event` lists them (`on-event | where { $_.events.contains("exit") }`), and `on-event --remove tmp,jobs` removes them by name; a name that no handler has is skipped. The block receives the event: `e.exitCode`, `e.error` (what stopped a script), `e.signal`, `e.line` for `exit`; `e.line`, the cancelled line, for `int`; `e.line`, `e.exitCode` (of the native command) and `e.error` (the exception) for `err`, which `--type` filters as a `catch` would. `cd`: `cd` changes the directory (`e.directory`, `e.previous`), at the prompt, in the profile or in a script. `line-start` and `line-end`: a line typed at the prompt begins or has ended (`e.duration`, `e.succeeded`, `e.cancelled`), never the lines of the profile or of a script. `job-end`: a background job has ended (`e.job.exitCode`), at once, not at the next prompt.

```text
# profile.pj: stop the background jobs when the shell ends (they keep running otherwise)
on-event exit { (jobs | kill) } --name jobs

# a script that cleans up after itself, even after an error or Ctrl+C
$tmp = Files.createTempDirectory("build")
on-event exit { e -> (rm -r $tmp); e.exitCode == 0 ? null : "failed: " + e.error } --name tmp

# a script that Ctrl+C does not stop: the step is skipped, and the next ones run
on-event int { e -> "skipped: " + e.line } --name skip

# be told of a failure, or of some failures only
on-event err { e -> "failed (" + e.exitCode + "): " + e.line } --name report
on-event err --type IOException { e -> "I/O problem: " + e.error.message } --name io

# profile.pj: the JDK of each project, read from its .java-version when cd enters it, and when a terminal opens in it
on-event cd { e -> var v = e.directory.resolve(".java-version"); Files.exists(v) ? (env --set PROJECT_JDK (Files.readString(v).strip())) : null } --name jdk
# at startup e.previous is null: test it before you use it
on-event cd { e -> e.previous == null ? null : "now in " + e.directory.fileName } --name where

# profile.pj: say how long the long commands took, and when a background job is done
on-event line-end { e -> e.duration.toSeconds() >= 30 ? "took " + e.duration.toSeconds() + " s: " + e.line : null } --name slow
on-event job-end { e -> "job " + e.job.id + " ended, exit " + e.job.exitCode } --name jobs-done

# a script that removes what it declared, whether it declared it or not
on-event --remove tmp,skip
```

- A handler that fails is reported with its event, name and origin (`on-event exit tmp (prompt): …`), and the others still run; `exit n` in a handler sets the exit code, as in bash.
- Ctrl+C in a script cancels its line: without an `int` handler the script stops with 130; with one, it goes on with the next line, as bash after `trap … INT`, unless the handler calls `exit` (`on-event int { (exit 130) } --name stop`).
- After a signal (`SIGTERM`, `SIGHUP`, the window closed), the line that runs stops first, as Ctrl+C would stop it, its native command killed; no other handler runs then, nor another line. The `exit` handlers then have `POWERJ_EXIT_TIMEOUT_MS` to finish (3000 ms by default, at most 30000; `help on-event` says so too), and the shell ends with the code of the signal (143 for `SIGTERM`). Nothing runs after `kill -9`.
- An `err` handler runs after the error message of the line, with `$?`, `$exit` and `$errors` still those of the line; in a script, the error that stops it runs the `err` handlers, then the `exit` handlers. An object that a stage skips is not a failure of the line.
- A `cd` handler runs right after the `cd`, before the rest of the line: `cd proj && mvn package` already sees what it set. A `cd` to the current directory, or made by `$prompt` or a handler, runs none; a command of a module that changes the directory runs them too. When the interactive shell starts, after the profile and before the first prompt, the `cd` handlers that the profile did not run run once for the directory where it starts, with `e.previous` and `e.line` `null`: the `jdk` example works in a terminal opened in a project, and a handler that reads `e.previous.fileName` without testing it fails at each opening.
- A `line-end` handler runs after the `err` or `int` handlers of the line, and before the prompt: a slow one delays the prompt until it ends or Ctrl+C stops it. Ctrl+C during a `line-start` handler cancels the line before it starts; in a script, a Ctrl+C that comes between two lines cancels the next one.
- A `job-end` handler runs when no line runs: a job that ends during a line is handled once the line has ended, so a `cd` or an `env --set` of the handler never changes the session under it. What it shows is printed above the line being typed, and a line typed while it runs waits for it; Ctrl+C at the prompt stops it; the `[1] done …` notice still comes before the next prompt ([on-event](docs/acceptance/on-event.md)).

**Language.** By default PowerJ follows the display language of the system (French → French, anything else → English). Precedence: system property `-Dpowerj.language`, then `POWERJ_LANG`, then the `language` key of `config.properties`, then the system ([i18n](docs/acceptance/i18n.md)).

```text
POWERJ_LANG=fr powerj                   # Linux / macOS
set POWERJ_LANG=en                      # Windows (cmd.exe), before launching powerj
```

## How it works

### Modules

All modules are JPMS modules (`module-info.java`); the only runtime dependency is [JLine 4](https://github.com/jline/jline3) (the optional `powerj-fx` module also needs JavaFX).

| Module | Role |
|---|---|
| `powerj-api` | Public API for writing cmdlets (`Cmdlet`, `@CmdletInfo`, `@Option`, `CmdletProvider`); no dependencies |
| `powerj-fs` | File tree walk, sequential or parallel in virtual threads (`FileWalker`), reusable by any cmdlet; the operating system and its rules about file names (`Host`) |
| `powerj-text` | What `core`, `cmdlets` and `fx` share about the output contract: how a value is read, shown and parsed ([ADR 0010](docs/adr/0010-shared-output-helpers-live-in-powerj-text.md)). Not API |
| `powerj-core` | Lexer, parser, interpreter, pipeline, option binding, Java interoperability, completion engine, output formatting, native execution |
| `powerj-cmdlets` | Built-in cmdlets (`ls`, `grep`, `cat`, `where`, `map`, `sort`, `first`, `last`, `range`, `select`, `count`, `measure`, `sink`, `group`, `join`, `mkdir`, `touch`, `cp`, `mv`, `rm`, `collect`, `env`) |
| `powerj-shell` | Entry point (`Main`), JLine REPL, profile, script mode, history expansion |
| `powerj-fx` | Optional module, not in the distribution: the JavaFX cmdlets (`grid`); a template for a real third-party module (dependencies, messages, settings) |
| `powerj-testing` | Test code that the modules share: the in-memory `CmdletContext` (`TestContext`) and the driver that runs a cmdlet as the shell does (`CmdletDriver`). Test scope only, never shipped |
| `powerj-coverage` | Test coverage of all the modules: JaCoCo report and 80% threshold |
| `powerj-bench` | JMH benchmarks, outside the default build (`-Pbench`, [numbers](docs/quality/performance.md)) |
| `powerj-dist` | Distribution: jlink runtime + jpackage launcher / installer |
| `examples/greet` | Example third-party module, not shipped: a template for your own cmdlets |
| `examples/samples` | Example third-party module, not shipped: small sample cmdlets loaded with `mod-load` (`passthrough`, `echo-options`) |

### Life of a line

```text
 keyboard
    │   JLine LineReader ── ShellParser / InputCompleteness: open brace or trailing | → ">>" prompt
    ▼                      ShellCompletion (Tab) and highlighter, backed by core Completions
 Lexer ──────────► Token stream          (sealed interface, records)
    ▼
 Parser ─────────► Ast                    (statements ; && ||, pipelines, commands, redirections)
    │  └ ExpressionParser                 (Java-syntax expressions, blocks { … }, lambdas)
    ▼
 Interpreter ────► per command: built-in → cmdlet → executable on the PATH  (^name = native)
    │  ├ OptionBinder                     (Unix options → the cmdlet's parameter record)
    │  └ Evaluator / JavaInvoker          (expressions and Java calls)
    ▼
 Pipeline ───────► one virtual thread per stage, bounded queues (Pipe) between stages
    ▼
 OutputFormatter ► table / list / text on the terminal
```

The whole line runs under the `Supervisor`, which catches any `Throwable` and handles cancellation (Ctrl+C).

### The shell

`Main` is one call to `ShellBootstrap`, the composition root: it reads the arguments, resolves the configuration folder and the language, builds the `Session`, and starts an interactive run (no argument) or a script run (`-c`, a file, or standard input). The `Repl` is the read loop: it reads lines with JLine (history, Ctrl+R, editing), expands `!!`/`!n` (`HistoryExpander`), runs the profile on startup, and routes Ctrl+C to `Supervisor.cancel()` so that a command is interrupted without leaving the shell. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) has the whole picture.

### Parsing

- The **`Lexer`** splits a line into tokens. Unquoted words are kept as is, backslashes included, so that `cd C:\Users` works; `;`, `&&`, `||`, `|`, `>`, `>>`, `2>`, `2>&1` are operators even when attached to a word; `$x =` at the start of a statement marks an assignment; unit literals (`10kb`, `7d`) are recognized by `Units`.
- Command syntax and Java syntax live side by side: strings, variables, `{ … }` blocks, `( … )` groups and — at the start of a statement — literals, `new`, `[type]` casts and dotted Java names are handed to the **`ExpressionParser`**, a precedence-climbing parser for Java expressions (ternary, `||`, `&&`, comparisons, arithmetic, casts, member access, lambdas, method references). In a command line an expression stops where the command syntax resumes, so `java -version` stays a native command while `java.lang.Math.max(1, 2)` is a Java call.
- The **`Parser`** assembles everything into an `Ast` of records (sealed hierarchy), which the interpreter walks with pattern-matching `switch`es.

### Command resolution and options

For the first word of a stage, the `Interpreter` looks for a built-in command, then a cmdlet in the `CmdletRegistry` (built-in cmdlets and third-party modules), then an executable via `CommandResolver` (`PATH`, `PATHEXT` on Windows, explicit paths). For a cmdlet, the `OptionBinder` builds its **parameter record** from the arguments: short and long options (written whole, in the case of the help), grouped flags, `--opt=value`, positionals, typed conversion (`Path`, `int`, `Duration`, enums, sizes…), and errors with suggestions (`unknown option --recurce, did you mean --recurse?`), and booleans that are `true` or `false`.

### Pipeline

Each stage runs in a **virtual thread**; stages are connected by bounded queues (`Pipe`), so a fast producer waits for a slow consumer. When the last stage stops (end, error, Ctrl+C, or `ls | ^more` then `q`), it closes its input and the upstream stages stop in cascade, killing native processes. A cmdlet receives `begin` / `process(input)` / `end` calls; collections returned by expressions are unrolled. Consecutive native commands are started together with `ProcessBuilder.startPipeline`, so bytes flow directly between them; objects sent to a native command are written to its stdin as displayed text. The current object `$_` and lambda parameters are bound with **scoped values**.

### Java interoperability

`JavaClasses` resolves class names among the public classes of the packages exported by the `java.*` modules (default imports plus session `import`s); classes of third-party modules stay invisible. `JavaInvoker` calls methods, fields and constructors by reflection, choosing among overloads (varargs included) the one with the cheapest conversions, then the most specific. Member metadata is cached per type with `ClassValue` (`Members`). Lambdas and method references are turned into functional interfaces by `FunctionalAdapter` with a `java.lang.reflect.Proxy`. Calls such as `System.exit` or `System.setOut` are intercepted.

### Completion and highlighting

`Completions` (in `powerj-core`) computes Tab candidates **without running anything**: it infers types statically from variable values, the declared output type of the upstream cmdlet (so `ls | where { $_.` offers `name`, `size`, `modified`…), lambda parameters and Java signatures; a Java class index (`JavaIndex`) is warmed up at startup. Options come from the cmdlet's annotations, so a third-party cmdlet is completed with no extra code. `ShellParser` tells JLine which word is being completed, `ShellCompletion` adapts the candidates and the highlighter, and `Highlights` colors the input (cmdlet green, native cyan, unknown red, options, strings, variables).

### Output

`OutputFormatter` displays successive records of the same type as a **table streamed as it arrives** (columns from the record components or from `@Display`; widths computed on the first lines), other objects as `name : value` lists, maps as key/value tables, collections one element per line, and sizes, dates and durations in a readable form. `grep` matches are shown in color through the `Highlight` type.

## Writing your own cmdlet

A cmdlet is a Java class implementing `Cmdlet<P extends Record, I, O>`: `P` is a record of options annotated with `@Option`, `I` the type received from the pipeline (`Void` if none), `O` the type produced (a record is recommended). The shell calls `begin`, then `process` for each input object, then `end`. An option is converted from text when it is a `String`, any primitive or its box (`boolean`, `int`, `long`, `double`, `float`, `short`, `byte`, `char`), a `Path`, a `Duration`, an enum or a `List` of these; an option of another type (an `Object`, a `ScriptBlock`, a `Pattern`…) receives a value that already is of that type. A record that declares a short or long name or a position twice, or a positional `List` that is not the last positional, is refused when the module is loaded, with one warning that names the component.

```java
public record GreetParams(
        @Option(shortName = 'n', mandatory = true, description = "Name to greet") String name,
        @Option(shortName = 'c', description = "Number of repetitions") int count) {}

public record Greeting(String name, String message, Instant at) {}

@CmdletInfo(name = "greet", category = "Examples", summary = "Greets someone",
        examples = "greet --name Yves -c 3")
public final class Greet implements Cmdlet<GreetParams, Void, Greeting> {
    @Override
    public void begin(GreetParams p, CmdletContext<Greeting> ctx) {
        for (int i = 0; i < p.count(); i++) {
            ctx.emit(new Greeting(p.name(), "Hello " + p.name(), Instant.now()));
        }
    }
}
```

A cmdlet is **one object shared by every command that uses it**, even by two stages of the same pipeline: what belongs to one run (a counter, a list to sort, an open file) is kept with `ctx.state(State.class, State::new)`, which returns the same state from `begin`, `process` and `end` of that run and a new one for the next. If the state is `AutoCloseable`, the shell closes it when the run is over, whether it ended normally, with an error or with Ctrl+C; `end` itself is only called after the last object, and is where results are emitted.

`@CmdletInfo` also carries what the shell needs to know about the cmdlet, exactly as for the built-in ones: `preview = true` (it changes nothing, so it runs in preview mode), `comparison = true` (it takes the short form `property operator value`, like `where size > 1mb`) and `passThrough = true` (it emits its input unchanged, so completion looks through it); a cmdlet that emits `Row`s overrides `columns(arguments)` to have its columns completed downstream.

A `CmdletProvider` lists the module's cmdlets (and may provide translations through `messages(Locale)`), declared in `module-info.java` with `provides io.powerj.api.CmdletProvider with …`. Build the jar and drop it into `~/.powerj/modules/`, or load it without restarting with `mod-load path/to/greet.jar`; `mod-list` shows what is loaded. Each module gets its own `ModuleLayer`, so dependencies of different modules do not clash; if two modules declare the same name, the second one is reachable as `module:name`.

The complete example lives in [`examples/greet`](examples/greet) (also built by the CI as the `greet-module` artifact). [`examples/samples`](examples/samples) gathers smaller sample cmdlets that you load with `mod-load`; the first one, `passthrough`, is the simplest cmdlet that reads the pipeline (`process` only), with two switches (`--skip-null`, `--optional`); `echo-options` declares one option of each kind, shows the value it received for each, and evaluates a block itself, as every cmdlet does. The contract is detailed in [§4 of the specification](docs/SPECIFICATION.md#4-extension-api-third-party-cmdlets).

## Tests

```bash
./mvnw verify
```

Unit and integration tests use JUnit 5 and AssertJ: lexer, parser, option binding, Java interop, pipeline, completion, native commands, module loading, the built-in cmdlets, and the REPL driven through a scripted terminal. Tests force English messages so that they do not depend on the machine, and pass on Linux and on Windows. The CI additionally runs a smoke test against the packaged launcher. Each development step has a manual acceptance checklist in [`docs/acceptance/`](docs/acceptance/).

**Coverage.** `./mvnw verify` measures the coverage with JaCoCo and fails below **80% of the lines and of the branches**, for PowerJ as a whole and for the built-in cmdlets (`io.powerj.cmdlets`). The tests of every module count for every module. The report is in `powerj-coverage/target/site/jacoco-aggregate/index.html` (the CI publishes it as the `coverage-report` artifact); `-Djacoco.skip=true` skips the measure. Each module also keeps a floor for the coverage of its own tests (a ratchet: it goes up, never down).

**Other gates** (`./mvnw verify` runs them): Spotless (formatting), Maven Enforcer (dependency convergence, pinned plugins), the architecture rules of `powerj-architecture` (ArchUnit; existing violations are frozen, new ones fail), and a snapshot of the public API of `powerj-api` that fails when the extension API changes. `./mvnw -Pquality verify` adds Error Prone (warnings only for now); the baselines are in [`docs/quality/`](docs/quality/). The smoke tests of the packaged launcher are scripts: after `./mvnw -Pdist verify`, run `ci/smoke/launcher.sh` (or any other script of [`ci/smoke/`](ci/smoke/)).

## Status and roadmap

PowerJ is in active development (version `0.2.0-SNAPSHOT`). Implemented so far:

- REPL with line editing, persistent history and Ctrl+R; native commands, `cd`, chaining, background commands (`&`, `jobs`), variables, redirections; non-interactive mode;
- object pipeline with the `ls`, `where`, `map`, `sort`, `first`, `last`, `range`, `select`, `count`, `measure`, `sink`, `group`, `join`, `mkdir`, `touch`, `cp`, `mv`, `rm`, `to-json`, `from-json`, `to-csv`, `from-csv`, `ps`, `kill`, `collect`, `env`, `grep`, `cat` and `perf` cmdlets, and a parallel file walker;
- direct access to the JRE's Java API, Java-style lambdas and method references;
- Tab completion and syntax highlighting;
- third-party modules loaded from jars;
- English / French interface, `~` expansion, startup profile;
- preview mode (Alt+V): results shown while typing;
- perf mode (Alt+P) and the `perf` cmdlet: where a pipeline spends its time;
- the optional JavaFX module `powerj-fx` and its `grid` cmdlet: a window with a sortable, filterable table, progressive loading, copy and `--pass-thru`.

The v1 cmdlet roadmap is done ([roadmap](docs/plans/cmdlet-roadmap.md), end-to-end check in [pipeline-v1](docs/acceptance/pipeline-v1.md)). Still in the backlog ([§12.3](docs/SPECIFICATION.md#123-cmdlet-backlog-outside-the-current-scope)): `uniq`, `find`, `tee`, `table`/`tree`, `http`/`ping`, `open`. Next: a scripting language with control structures in v2. The step-by-step plan is in [§11 of the specification](docs/SPECIFICATION.md#11-iterative-development-plan).

**The backlog is kept in [GitHub issues](https://github.com/yp44/powerj/issues)**: what is not done yet, and the decisions that wait for the maintainer (first release, signing, wildcards for native programs...). See [Contributing](CONTRIBUTING.md#the-backlog).

## Documentation

- [Specification](docs/SPECIFICATION.md): functional requirements, grammar, extension API, architecture.
- [Architecture](docs/ARCHITECTURE.md): modules, layers, how a line runs, the rules and the tests that keep them; [decision records](docs/adr/).
- [Contributing](CONTRIBUTING.md): building, the gates of `verify`, the backlog (GitHub issues), how we work, the language policy, adding a cmdlet. [Security policy](SECURITY.md).
- [Acceptance checklists](docs/acceptance/) for each development step, and [plans](docs/plans/) of the latest iterations.
- [Example module `greet`](examples/greet/README.md) and [example module `samples`](examples/samples/README.md).
- [Architecture review](docs/REVUE-ARCHITECTURE.md) (in French): strengths, findings, target organization, design patterns and a phased refactoring plan; Phases 0 to 5 are done, see its §11 to §16. [Audit v2 of 2026-11-14](docs/AUDIT-v2-2026-11-14.md) (in French): robustness, clarity, best practices, stability and the user experience of the shell; its plan is the epic [#141](https://github.com/yp44/powerj/issues/141). [Changelog](CHANGELOG.md).
- [Module `powerj-fx` and `grid`](docs/plans/fx-grid.md): plan, decisions and [acceptance checklist](docs/acceptance/fx-grid.md).

Coming from PowerShell? A few equivalences (full table in [§12.4](docs/SPECIFICATION.md#124-powershell--powerj-mapping)):

| PowerShell | PowerJ |
|---|---|
| `Get-ChildItem -Recurse -Filter *.java` | `ls -r --filter *.java` |
| `Where-Object { $_.Length -gt 1MB }` | `where { $_.size > 1mb }` |
| `ForEach-Object { $_.Name }` | `map { f -> f.name }` or `map FileEntry::name` |
| `-and`, `-or`, `-not` | `&&`, `\|\|`, `!` |
| `$LASTEXITCODE` | `$exit` |
| `[System.Math]::Max(3, 7)` | `Math.max(3, 7)` |
| `Get-Member` | `help members` |

## License

PowerJ is released under the [Apache License 2.0](LICENSE).
