# Acceptance test — Mini-iteration 34: the subshell `$( … )`

**Goal:** check that `$( … )` runs a list of statements on a copy of the shell's state (FR-83): what it changes there
(directory, environment, variables, imports) is forgotten at its end, its value is what its statements emit, its success
is that of its last statement, `exit` ends it and not the shell; that a block of the shell called inside runs inside;
that the handlers of the shell do not run in it, and that its own `exit`, `cd` and `err` handlers run there and are gone
at its end.

Messages are shown in the system language; set `language=en` in config.properties (or `POWERJ_LANG=en`) to get the English texts
quoted here.

## Getting the deliverables

As in the previous steps: **Actions** tab, latest run of the **CI** workflow, artifact of your platform (installer or portable).

## Preparation

In an empty folder: `mkdir sub`. On Windows, `sh -c "exit 3"` is written `cmd /c exit 3` and `sleep 30` is
`ping -n 30 127.0.0.1`.

## Scenario

| # | Action | Expected result |
|---|---|---|
| 1 | `(cd sub && $pwd)` | `syntax: unexpected "&&"`: a group still holds one pipeline. |
| 2 | `$(cd sub && $pwd)`, then `$pwd` | The path of `sub`, then the folder of the test: the `cd` stayed inside. |
| 3 | `$a = "Hello.txt"; $b = $(cd sub; touch $a; $a = "goodbye.txt"; touch $a; (ls --filter "*.txt")*.path)`, then `$a`, then `$b` | `Hello.txt`; `$b` holds the two `FileEntry` that `touch` emitted, then the list of the paths of `sub/Hello.txt` and `sub/goodbye.txt` (a list that a statement emits stays one object); no `.txt` file in the folder of the test. |
| 4 | `$(env --set PJ_TEST 1; env PJ_TEST)`, then `env PJ_TEST` | A table with the line `PJ_TEST  1`, then `env: no such variable: PJ_TEST`: the environment of the shell did not change. |
| 5 | `$(import java.util.zip.*; new CRC32().getValue())`, then `new CRC32()` | `0`, then `class not found: CRC32`: the import stayed inside. |
| 6 | `$l = new java.util.ArrayList(); $($l.add(1); $l = null); $l` | `true` (the value of `add`), then `1` (the list, one element per line): the variable is copied, the list it holds is shared. |
| 7 | `$x = $(1; 2; 3); $x.size()`, then `$y = $(cd sub); $y == null` | `3`, then `true`. |
| 8 | Type `$v = $(` and Enter, `cd sub` and Enter, `"in " + $pwd.fileName` and Enter, `)` and Enter; then `$v` | The prompt waits with `>> ` until the `)`; then `in sub`: a line break separates two statements. |
| 9 | `"$(1 + 2) and $($pwd.fileName.toString().length() > 0)"` | `3 and true`: one expression is read as in parentheses, `>` compares. |
| 10 | `sh -c "exit 0"; $(sh -c "exit 3") \|\| "failed"`, then `$exit` | `failed`, then `3`: the success is that of the last statement, and `$exit` is that of the last native command. |
| 11 | `$(exit 4) \|\| "ended"`, then `$(exit 4)`, then `$?` | `ended`, then nothing, then `false`; the shell is still running. |
| 12 | `$f = { $pwd.fileName }; $(cd sub; $f())`, then `$f()` | `sub`, then the name of the folder of the test. |
| 13 | `ls -d \| select name here={ $(cd $_.path && $pwd.fileName) }` (in a folder with several folders) | Each folder with its own name in `here`; `$pwd` is unchanged afterwards. |
| 14 | `on-event cd { e -> "shell cd" } --name c`, then `$(cd sub)`, then `on-event --remove c` | Nothing printed: a handler of the shell does not run in a subshell. |
| 15 | `$(on-event exit { e -> "bye " + e.exitCode } --name b; "x")` | `bye 0`, then `x`. |
| 16 | `$(on-event exit { e -> "bye " + e.exitCode } --name b; exit 3)`, then `on-event` | `bye 3`; `on-event` does not list `b`. |
| 17 | `$t = $($d = Files.createTempDirectory("pj"); on-event exit { Files.delete($d) } --name tmp; $d); Files.exists($t)` | `false`: the folder was removed when the subshell ended. |
| 18 | `$(on-event err { e -> "oops " + e.exitCode } --name e; sh -c "exit 2")`, then `$(on-event err { "oops" } --name e; sh -c "exit 2" \|\| "ok")` | `oops 2`, then `ok` without `oops`. |
| 19 | `$(on-event cd { e -> "in " + e.directory.fileName } --name c; cd sub; "done")` | `in sub`, then `done`. |
| 20 | `$(on-event line-end { 1 } --name l)`, then the same with `line-start`, `job-end` and `int` | `on-event: a subshell $( … ) has no line-end event; its own handlers are of exit (its end), cd and err` (and the same for the others). |
| 21 | `$(mod-load x.jar)` | `mod-load cannot run in a subshell $( … ): modules belong to the whole shell; load it outside of $( … )`. |
| 22 | In a real terminal: `$(on-event exit { e -> "end " + e.signal + " " + e.exitCode } --name b; sleep 30)`, then Ctrl+C | `end INT 130`, then the prompt, every time (whether the terminal's SIGINT ends `sleep` before PowerJ's interruption or after). |
| 23 | `$(cd sub; sh -c "sleep 1" &)`, then `jobs`, then `$(cd sub) &` | The job is listed: it is a job of the shell; about one second later, `[1] done …`; then `& only applies to native commands (programs), not to cmdlets, built-in commands or expressions`. |
| 24 | Type `$(cd sub && git log; nope)` without pressing Enter | `cd` and `git` are colored as commands, `nope` as unknown, as on a line. |
| 25 | Type `$(cd su` and Tab, then `$(cd sub; ls --fi` and Tab | `sub/` is proposed, then `--filter`: inside `$(`, completion is that of a command. |
| 26 | `mkdir sub/out sub/keep; rm -r $(cd sub; $pwd)/out; ls sub` | Only `keep` is left: `$(…)/out` is one argument, as `$dir/out` is. |
| 27 | `$(import java.util.zip.*; help CRC32)` | The help of `java.util.zip.CRC32`. |
| 28 | `$x = "hi"; $($x > out.txt); $("hello" > hello.txt); ls *.txt` | `hello.txt` and `out.txt`: a `>` before a file name redirects, as on a line. |
| 29 | In a script file: `$(`, `  # go to sub`, `  cd sub`, `  $pwd`, `)` on five lines | The path of `sub`: a line that starts with `#` is a comment. |
| 30 | Type `$(` and Enter, `$x = 3 +` and Enter, `4` and Enter, `)` and Enter | `syntax: unexpected "line break" (position …)`: a line break ends a statement, and the message says so. |
