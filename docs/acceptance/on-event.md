# Acceptance test — Mini-iteration 33: handlers of the shell's events, `on-event` (`exit`, `int`, `err`, `cd`, `line-start`, `line-end`, `job-end`)

**Goal:** check that `on-event` declares, lists, replaces and removes handlers, each by its name, unique in the session
(FR-82, amendment 1 of #265); that the `exit` handlers run once
when the shell ends, whatever ends it — `exit`, Ctrl+D, the end of a script, a terminating error, a signal — from the last
declared to the first, with the event as their parameter; that an error in one does not stop the others; that `exit n` in
a handler sets the code; and that after a signal they run within `POWERJ_EXIT_TIMEOUT_MS`, before the terminal is restored.
Then that the `int` handlers run after Ctrl+C cancels a line, at the prompt, in the profile and in a script, and that a script
goes on after them, as bash does after `trap … INT`. Then that the `err` handlers run after a line that fails, as bash's
`ERR` decides it, and that `--type` keeps the errors of some classes only. Last, that the `cd` handlers run when `cd`
changes the directory, before the rest of the line; that `line-start` and `line-end` run around each line typed at the
prompt, and never for the profile or a script; and that `job-end` runs as soon as a background job ends, above the line
being typed. The signals `term`, `hup`, `usr1` are #266.

Messages are shown in the system language; set `language=en` in config.properties (or `POWERJ_LANG=en`) to get the English texts
quoted here.

## Getting the deliverables

As in the previous steps: **Actions** tab, latest run of the **CI** workflow, artifact of your platform (installer or portable).

## Scenario

| # | Action | Expected result |
|---|---|---|
| 1 | `on-event exit { "bye" } --name bye`, then `exit` | `bye`, then the shell ends. |
| 2 | Restart. `on-event exit { e -> "exit code " + e.exitCode } --name code`, then `exit 3`; then `echo $?` (bash) or `echo %ERRORLEVEL%` (cmd) | `exit code 3`, and the code of PowerJ is `3`. |
| 3 | Restart. `on-event exit { "first declared" } --name first`, `on-event exit { "second declared" } --name second`, then Ctrl+D | `second declared`, then `first declared`: the last declared runs first. |
| 4 | Put `on-event exit { "from the profile" } --name profile` on line 2 of `profile.pj` (`notepad $profile`), restart, type `on-event exit { "from the prompt" } --name prompt`, then `on-event` | A table with the columns `name`, `events`, `type`, `action`, `origin`, and no id; the origins are `profile.pj:2` and `prompt`. |
| 5 | `exit` | `from the prompt`, then `from the profile`. Remove the line from `profile.pj`. |
| 6 | Restart. `on-event exit { "v1" } --name tmp`, `on-event exit { "other" } --name other`, `on-event exit { "v2" } --name tmp`, then `on-event` | Two handlers, no error: `tmp` is still first, and its action is `{ "v2" }`. |
| 7 | `on-event exit { "bye" }` | `a handler needs a name, to replace or remove it later, e.g. on-event exit { … } --name cleanup`. |
| 8 | `on-event --event exit,int --action { "bye" } --name bye`, `on-event`; then `on-event --event exit --action { "bye" } --name bye`, `on-event` | One row `bye` with the events `exit, int`; then the same row with `exit` only. |
| 9 | `on-event \| where { $_.events.contains("exit") }` | The handlers `tmp`, `other` and `bye`. |
| 10 | `on-event --remove tmp,other`, `on-event`; then `on-event --remove tmp` again | `tmp` and `other` are gone, `bye` stays; then nothing, and no error: an absent name is skipped. |
| 11 | `on-event exit { 1 } --name exit`, then `on-event --remove exit`, then `on-event` | Accepted: a name may be an event's. `--remove exit` removed that handler only: `bye` is still listed. |
| 12 | `on-event exit { 1 } --name 1x`; `on-event exit { 1 } --name "a b"`; `on-event Exit { 1 } --name a`; `on-event exit "bye" --name a`; `on-event exit System.out::println --name a`; `on-event exit { (a, b) -> a } --name a`; `on-event --remove bye --name x` | `invalid handler name "1x": a letter, then letters, digits, _ or -, e.g. build-dir`, twice; `unknown event "Exit" (events: exit, int, err, cd, line-start, line-end, job-end)`; `the action must be a block, e.g. on-event exit { "bye" } …`, twice; `the lambda { (a, b) -> a } declares 2 parameters; a handler receives one, the event …`; `--remove takes no other argument`. |
| 13 | `env --set POWERJ_ON_EVENT_WARN_REPLACE true`, then `on-event exit { "v3" } --name bye`; then `env --set POWERJ_ON_EVENT_WARN_REPLACE 0` and the same line; then `env --set POWERJ_ON_EVENT_WARN_REPLACE yes` and the same line; then `env --unset POWERJ_ON_EVENT_WARN_REPLACE` | `on-event: the handler bye (prompt) is replaced (prompt)`, and `$?` is `true`; then nothing; then `the variable POWERJ_ON_EVENT_WARN_REPLACE must be true, false, 1 or 0, not "yes"`. |
| 14 | `on-event exit { "after" } --name after`, `on-event exit { "abc".charAt(10) } --name bad`, `on-event --remove bye`, then `exit` | `on-event exit bad (prompt): …out of bounds…`, then `after`: the error does not stop the other handlers. |
| 15 | Restart. `on-event exit { (exit 7) } --name seven`, then `exit 2`, then `echo $?` | `7`: a handler that calls `exit n` sets the code, as in bash. |
| 16 | Restart. Type `on-event ` and Tab; `on-event exit { e -> e.` and Tab; `on-event exit { $_.` and Tab; `on-event --` and Tab | `exit`, `int`, `err`, `cd`, `line-start`, `line-end`, `job-end`; then `error`, `exitCode`, `line`, `name`, `signal`; the same for `$_.`; then `--action`, `--event`, `--name`, `--remove`, `--type`. |
| 17 | `on-event exit { 1 } --name tmp`, `on-event int { 1 } --name io`; type `on-event --remove ` and Tab; then `on-event --remove tmp,` and Tab | `tmp`, `io`, and no event; then `io` only. `on-event --remove tmp,io`. |
| 18 | `help on-event`, then `help` | The usage of `on-event`, with `--name <name>` and `--remove <name>[,<name>…]`; `on-event` is listed with the built-in commands. |
| 19 | In bash: `powerj -c 'on-event exit { e -> "bye " + e.exitCode + " " + e.line } --name bye; "done"'` | `done`, then `bye 0 on-event exit { … } --name bye; "done"` (the line of `-c`). |
| 20 | A file `deploy.pj` with `on-event exit { e -> "stopped by " + e.error.getClass().simpleName } --name report`, `Files.readString(Path.of("absent"))`, `"never"`; `powerj deploy.pj; echo $?` | The error of `Files.readString`, then `stopped by NoSuchFileException`, then `1`. |
| 21 | A file `clean.pj` with `on-event --remove tmp` (nothing to remove yet), `$tmp = Files.createTempDirectory("build"); on-event exit { e -> (rm -r $tmp); "stopped by " + e.signal } --name tmp`, `Thread.sleep(60000)` and `"never"`; run `powerj clean.pj`, press Ctrl+C, then `echo $?` | `stopped by INT`, no `never`, then `130`; the temporary folder is gone. |
| 22 | (Linux, macOS) `powerj -c 'on-event exit { e -> "cleanup " + e.signal + " " + e.exitCode } --name cleanup; Thread.sleep(60000)' &`, then `kill -TERM %1`; `wait %1; echo $?` | `cleanup TERM 143`, then `143`. |
| 23 | (Linux, macOS) In a terminal, `powerj`, then `on-event exit { e -> "bye " + e.signal } --name bye`; from another terminal, `kill -TERM <pid of the java process>` | `bye TERM` is printed, then the shell ends and the terminal is usable (echo, line editing): it was restored after the handler. |
| 24 | (Linux, macOS) `POWERJ_EXIT_TIMEOUT_MS=500 powerj -c 'on-event exit { Thread.sleep(60000) } --name slow; Thread.sleep(60000)' &`, then `kill -TERM %1` | About half a second later: `the exit handlers did not end within 500 ms, the limit set by POWERJ_EXIT_TIMEOUT_MS: the shell ends without waiting for them`; the code is `143`. |
| 25 | (Linux, macOS) `nohup powerj -c 'on-event exit { e -> "ended " + e.signal } --name ended; Thread.sleep(5000)' &`, then `kill -HUP %1`, then look at `nohup.out` after 5 s | `ended null`: under `nohup` the shell ignores `SIGHUP` and the script ran to its end. |
| 26 | (Windows) `powerj`, `on-event exit { e -> Files.writeString(Path.of(System.getenv("TEMP"), "pj-closed.txt"), "" + e.signal) } --name closed`, then close the console window | `%TEMP%\pj-closed.txt` exists and holds `TERM`: the handler ran when the window was closed. |
| 27 | With `language=fr`: `on-event Exit { 1 } --name a`, `on-event exit { 1 }`, then `help on-event` | `on-event : événement inconnu "Exit" (événements : exit, int, err, cd, line-start, line-end, job-end)`; `on-event : un gestionnaire a besoin d'un nom, …`; then the usage in French. |
| 28 | `on-event int { e -> "cancelled: " + e.line } --name notice`, then `Thread.sleep(60000)` and Ctrl+C | `^C`, then `cancelled: Thread.sleep(60000)`, then the prompt. |
| 29 | Type `abc`, press Ctrl+C | The line is cleared; nothing else is printed. |
| 30 | `on-event int { e -> "native: " + e.line } --name native`, then `ping localhost` (Windows: `ping -t localhost`) and Ctrl+C | `ping` stops, then `native: ping …`: the line counts as cancelled even though `ping` ended by itself on the signal. |
| 31 | `on-event int { Thread.sleep(60000) } --name slow`, then `Thread.sleep(60000)` and Ctrl+C, then Ctrl+C again | The second Ctrl+C stops the handler: `on-event int slow (prompt): interrupted`, and the prompt comes back. `on-event --remove slow,native,notice`. |
| 32 | `on-event int { e -> e.` and Tab; `on-event --event exit,int --action { e -> e.` and Tab | `line`, `name`; then `line()`, `name()`, the methods of `Event` that both events have. |
| 33 | A script `steps.pj`: `on-event int { e -> "skipped: " + e.line } --name skip`, `Thread.sleep(60000)`, `"next"`; `powerj steps.pj`, press Ctrl+C, then `echo $?` | `skipped: Thread.sleep(60000)`, `next`, then `0`: as bash after `trap … INT`, the script goes on. |
| 34 | The same script with `on-event int { (exit 130) } --name stop` as its first line | Ctrl+C: the script stops, no `next`, the code is `130`. |
| 35 | Put `on-event int { "profile stopped" } --name stopped` then `Thread.sleep(60000)` and `$x = 1` in `profile.pj`; restart and press Ctrl+C during the sleep; then `$x` | `profile.pj:2: profile interrupted (Ctrl+C), the following lines are not run`, then `profile stopped`; `$x` is unknown. Remove the lines from `profile.pj`. |
| 36 | (Linux, macOS) `set -m; powerj steps.pj &`, then `kill -INT %1` | `skipped: …`, then `next`: `SIGINT` sent by another program is Ctrl+C. Without `set -m`, bash starts the job with `SIGINT` ignored and the script runs to its end. |
| 37 | `on-event err { e -> "failed " + e.exitCode + ", exit " + $exit } --name report`, then `cmd /c exit 3` (Windows) or `sh -c "exit 3"`, then `$exit` | `failed 3, exit 3`, then `3`: the handler did not change it. |
| 38 | `cmd /c exit 3 \|\| "fallback"`; `cmd /c exit 3; "ok"`; `"a"; cmd /c exit 3` (or `sh -c "exit 3"`) | `fallback`, no `failed`; `ok`, no `failed`; `a`, then `failed 3, …`: as bash's `ERR`. |
| 39 | `on-event --remove report`; `on-event err --type IOException { e -> "I/O: " + e.error.getClass().simpleName } --name io`, then `Files.readString(Path.of("absent"))`; then `"abc".charAt(10)`; then `cmd /c exit 3` | The error of the line, then `I/O: NoSuchFileException`; the error of `charAt`, no `I/O`; nothing: a code is not an exception. |
| 40 | `on-event err --type Nope { 1 } --name a`; `on-event err --type String { 1 } --name a`; `on-event exit --type IOException { 1 } --name a`; then `on-event` | `--type: unknown class "Nope"; import it, or write its full name …`; `--type: java.lang.String is not an exception (a Throwable)`; `--type is for the event err only …`; the table shows `IOException` in the `type` column of `io`. |
| 41 | `ls nope` | The error of `ls`, and no `I/O` nor any `err` handler: a path that a cmdlet skips is not a failure of the line. |
| 42 | A script `fail.pj`: `on-event err { e -> "err " + e.error.getClass().simpleName } --name err`, `on-event exit { e -> "exit " + e.exitCode } --name exit`, `Files.readString(Path.of("absent"))`, `"never"`; `powerj fail.pj`, then `echo $?` | The error, `err NoSuchFileException`, `exit 1`, then `1`: `err` comes before `exit`. |
| 43 | The same script with `on-event err { (exit 5) } --name stop` as its first line | The code is `5`, as `trap 'exit 5' ERR` in bash. |
| 44 | Restart. `mkdir demo`, then `on-event cd { e -> "now in " + e.directory.fileName + ", from " + e.previous.fileName } --name where`, then `cd demo` | `now in demo, from …` with the name of the folder before. |
| 45 | `cd .`; `cd absent`; `cd ..` | Nothing for `cd .`; the error of `cd`, nothing more; `now in <the folder of row 44>, from demo`. |
| 46 | `Files.writeString(Path.of("demo/.java-version"), "21")`, then `on-event cd { e -> var v = e.directory.resolve(".java-version"); Files.exists(v) ? (env --set PROJECT_JDK (Files.readString(v).strip())) : null } --name jdk`, then `cd demo && env PROJECT_JDK` | `now in demo, …`, then `PROJECT_JDK` with `21`: the handler ran before the rest of the line. |
| 47 | `on-event --remove where,jdk`; `on-event line-start { e -> "start: " + e.line } --name start`; `on-event line-end { e -> "end: " + e.succeeded + ", " + e.cancelled + ", " + e.duration.toMillis() + " ms" } --name end`; then `40 + 2` | `start: 40 + 2`, `42`, then `end: true, false, … ms`. |
| 48 | An empty line (Enter); then `Files.readString(Path.of("absent"))` | Nothing for the empty line; then `start: …`, the error, then `end: false, false, … ms`. |
| 49 | `Thread.sleep(60000)`, then Ctrl+C | `start: …`, `^C`, then `end: false, true, … ms`. |
| 50 | `on-event line-end { Thread.sleep(60000) } --name slow`, then `"x"` | `x`, then the prompt does not come back. Press Ctrl+C: `on-event line-end slow (prompt): interrupted`, then `end: true, …`, then the prompt. `on-event --remove slow`. |
| 51 | Put `on-event line-start { "profile start" } --name start` and `"profile line"` in `profile.pj`; restart | `profile line`, with no `profile start` before it; `profile start` comes before the first line typed. Remove the lines from `profile.pj`. |
| 52 | `on-event --remove start,end`; `on-event job-end { e -> "job " + e.job.id + " ended, exit " + e.job.exitCode } --name jobs-done`; then `cmd /c "timeout /t 2 >nul & exit 3" &` (Windows) or `sh -c "sleep 2; exit 3" &`, and start typing `"abc` without pressing Enter | `[1] <pid>`; about two seconds later `job 1 ended, exit 3` is printed above the line, which keeps `"abc`. |
| 53 | Finish the line, `"abc"`, then Enter | `abc`, then `[1] done … (exit 3)` before the prompt: the notice stays. |
| 54 | `cmd /c "timeout /t 1 >nul" &` (Windows) or `sh -c "sleep 1" &`, then at once `"start"; Thread.sleep(3000); "end"` | `start`, `end`, then `job 1 ended, exit 0`: the handler waited for the line. |
| 55 | `on-event job-end { Thread.sleep(60000) } --name slow`; `sh -c "sleep 1" &` (or `cmd /c "timeout /t 1 >nul" &`) twice; wait 2 s | `on-event: job … has ended; its job-end handlers wait for those that still run (Ctrl+C at the prompt stops the one that runs)`. |
| 56 | Press Ctrl+C at the prompt, twice, with a second between; then `"next"` | `on-event job-end slow (prompt): interrupted`, twice (one per job); then `next`, without `^C`: the next line is not cancelled. |
| 57 | `sh -c "sleep 1" &` (or `cmd /c "timeout /t 1 >nul" &`); wait 2 s; `"next"`; then Ctrl+C | `the line waits for the job-end handlers that run (Ctrl+C stops the one that runs)`; after Ctrl+C, `on-event job-end slow (prompt): interrupted`, then `next`. `on-event --remove slow,jobs-done`. |
| 58 | (Linux, macOS) `powerj -c 'on-event exit { e -> "cleanup " + e.exitCode } --name c; sh -c "sleep 60"; "never"' &`, then `kill -TERM %1`; `wait %1; echo $?`; `pgrep -f "sleep 60"` | `cleanup 143`, no `never`, then `143`; `pgrep` finds nothing: the line was stopped, its `sleep` killed, before the handler ran. |
| 59 | (Linux, macOS) In a terminal, `powerj`, then `on-event int { "int" } --name i`, `on-event exit { "bye" } --name bye` and `Thread.sleep(60000)`; from another terminal, `kill -TERM <pid of the java process>` | `bye`, without `^C` nor `int`; the terminal is usable. `on-event --remove i,bye` is not needed: the shell has ended. |
| 60 | `on-event line-start { Thread.sleep(3000) } --name slow-start`, `on-event int { e -> "int: " + e.line } --name i`, `on-event line-end { e -> "end " + e.cancelled + " " + e.succeeded + " " + e.duration } --name e`; type `"ran"` and press Ctrl+C within 3 s | `on-event line-start slow-start (prompt): interrupted`, `^C`, `int: "ran"`, `end true false PT0S`; no `ran`: the line did not run. `on-event --remove slow-start,i,e`. |
| 61 | `mkdir demo`; `Files.writeString(Path.of("demo/.java-version"), "21")`; add to `profile.pj` the `jdk` handler of row 46 and `on-event cd { e -> "in " + e.directory.fileName + ", from " + e.previous } --name where`; open a new terminal in `demo` and start `powerj` there; then `env PROJECT_JDK` | Before the first prompt, `in demo, from null`, once; `PROJECT_JDK` is `21`: the direnv of the project works at opening. |
| 62 | Add `cd ..` at the end of `profile.pj`; start `powerj` in `demo` again | `in <the parent of demo>, from …demo`, once, for the `cd` of the profile; nothing more at startup. Remove the lines added to `profile.pj`. |
| 63 | `powerj -c "1"` in `demo`, with the same profile | `1` only: a script runs no `cd` handler at startup (nor reads the profile). |
| 64 | (Windows) In `cmd`, `powerj` then `on-event exit { e -> Files.writeString(Path.of(System.getenv("TEMP"), "pj-ping.txt"), "" + e.signal) } --name ping`, then `ping -t localhost`, and close the console window while it pings | `%TEMP%\pj-ping.txt` holds `TERM`; in a new console, `tasklist /fi "imagename eq ping.exe"` finds no `ping`: the line was stopped, its `ping` killed, before the handler ran. |
| 65 | (Windows) A file `stop.pj` with `on-event int { e -> "int: " + e.line } --name i`, `Thread.sleep(60000)`, `"next"`; in `cmd`, `powerj stop.pj`, then Ctrl+C after a second; `echo %ERRORLEVEL%` | `int: Thread.sleep(60000)`, then `next`, then `0`: the script took Ctrl+C (`JvmSignals.handle("INT")`), cancelled its line and went on. Without the `int` line, `130`. |
| 66 | (Windows) `powerj --no-profile`, then `on-event exit { e -> "bye " + e.signal } --name bye`, then `exit` | No message about `HUP` at startup (Windows has no such signal: it is skipped); `bye null`. |
| 67 | A file `last.pj` with `on-event job-end { e -> "job-end " + e.job.exitCode } --name jobs`, `on-event exit { "bye" } --name bye`, `sh -c "sleep 1; exit 3" &` (or `cmd /c "timeout /t 1 >nul & exit 3" &`), `Thread.sleep(3000)`; then `powerj last.pj` | `[1] <pid>`, then `job-end 3`, then `bye`: the job ended during the last line, and its handler still runs, before the `exit` handlers. |

## Notes

- Every handler has a name: declaring it again replaces it where it stands, so the profile can run again without
  duplicates, and `--remove` takes names only.
- The handlers run outside of any line, as `$prompt`: `$?`, `$exit`, `$last` and `$errors` stay those of the last line.
- No handler triggers an event: a `cd` in a `cd` handler, or a handler that fails, runs no handler.
- Ctrl+C in a `cd` handler stops the line of the `cd` too; Ctrl+C at the prompt stops a `job-end` handler.
- A `job-end` handler never runs while a line does: it waits for the line and its handlers to end. When the shell ends
  by itself, the handlers of the jobs that have ended run before the `exit` handlers (row 67), without a time limit.
- After a signal, the line that runs stops before the `exit` handlers, and no other handler or line runs (rows 58, 59).
- The `line` of the event is the text the user typed: it is never written to the log.
- Nothing runs after `SIGKILL` (`kill -9`), a crash of the JVM or a power cut.
- Ctrl+C reaches the native command and the shell together: a native command that ends on the signal before the shell
  sees it (row 30) still runs the `int` handlers.
