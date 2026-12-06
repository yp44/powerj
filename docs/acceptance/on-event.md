# Acceptance test — Mini-iteration 33: handlers of the shell's events, `on-event` (`exit`, `int`, `err`, `cd`, `line-start`, `line-end`, `job-end`)

**Goal:** check that `on-event` declares, lists, replaces and removes handlers (FR-82); that the `exit` handlers run once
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
| 1 | `on-event exit { "bye" }`, then `exit` | `bye`, then the shell ends. |
| 2 | Restart. `on-event exit { e -> "exit code " + e.exitCode }`, then `exit 3`; then `echo $?` (bash) or `echo %ERRORLEVEL%` (cmd) | `exit code 3`, and the code of PowerJ is `3`. |
| 3 | Restart. `on-event exit { "first declared" }`, `on-event exit { "second declared" }`, then Ctrl+D | `second declared`, then `first declared`: the last declared runs first. |
| 4 | Put `on-event exit { "from the profile" }` on line 2 of `profile.pj` (`notepad $profile`), restart, type `on-event exit { "from the prompt" }`, then `on-event` | A table with the columns `id`, `event`, `name`, `action`, `origin`; the origins are `profile.pj:2` and `prompt`. |
| 5 | `exit` | `from the prompt`, then `from the profile`. Remove the line from `profile.pj`. |
| 6 | Restart. `on-event exit { "v1" } --name tmp`, `on-event exit { "other" }`, `on-event exit { "v2" } --name tmp`, then `on-event` | Two handlers: `tmp` keeps id `1` and its action is `{ "v2" }`. |
| 7 | `on-event --remove tmp`, `on-event`; then `on-event --remove 2`; then `on-event --remove 2` again | `tmp` is gone; then the list is empty; then `on-event: no handler matches "2" (an id, a name or an event)`. |
| 8 | `on-event --event exit --action { "named" } --name n`, then `on-event --remove exit`, then `on-event` | Nothing is listed: `--remove exit` removed every handler of `exit`. |
| 9 | `on-event Exit { 1 }`; `on-event exit "bye"`; `on-event exit { (a, b) -> a }`; `on-event exit { 1 } --name exit`; `on-event exit { 1 } --name 12`; `on-event --remove 1 --name x` | `unknown event "Exit" (events: exit, int, err)`; `the action must be a block, e.g. on-event exit { "bye" } …`; `the lambda { (a, b) -> a } declares 2 parameters; a handler receives one, the event …`; `"exit" is an event, it cannot name a handler`; `a handler name cannot be a number …`; `--remove takes no other argument`. |
| 10 | `on-event exit { "after" }`, `on-event exit { "abc".charAt(10) } --name bad`, then `exit` | `on-event exit #2 (bad, prompt): …out of bounds…`, then `after`: the error does not stop the other handlers. |
| 11 | `on-event exit { (exit 7) }`, then `exit 2`, then `echo $?` | `7`: a handler that calls `exit n` sets the code, as in bash. |
| 12 | Type `on-event ` and Tab; `on-event exit { e -> e.` and Tab; `on-event exit { $_.` and Tab; `on-event --` and Tab | `exit`, `int`, `err`; then `error`, `exitCode`, `line`, `name`, `signal`; the same for `$_.`; then `--action`, `--event`, `--name`, `--remove`, `--type`. |
| 13 | `help on-event`, then `help` | The usage of `on-event`; `on-event` is listed with the built-in commands. |
| 14 | In bash: `powerj -c 'on-event exit { e -> "bye " + e.exitCode + " " + e.line }; "done"'` | `done`, then `bye 0 on-event exit { … }; "done"` (the line of `-c`). |
| 15 | A file `deploy.pj` with `on-event exit { e -> "stopped by " + e.error.getClass().simpleName }`, `Files.readString(Path.of("absent"))`, `"never"`; `powerj deploy.pj; echo $?` | The error of `Files.readString`, then `stopped by NoSuchFileException`, then `1`. |
| 16 | `$tmp = Files.createTempDirectory("build"); on-event exit { e -> (rm -r $tmp); "stopped by " + e.signal } --name tmp` in a script `clean.pj` with `Thread.sleep(60000)` and `"never"` after it; run `powerj clean.pj`, press Ctrl+C, then `echo $?` | `stopped by INT`, no `never`, then `130`; the temporary folder is gone. |
| 17 | (Linux, macOS) `powerj -c 'on-event exit { e -> "cleanup " + e.signal + " " + e.exitCode }; Thread.sleep(60000)' &`, then `kill -TERM %1`; `wait %1; echo $?` | `cleanup TERM 143`, then `143`. |
| 18 | (Linux, macOS) In a terminal, `powerj`, then `on-event exit { e -> "bye " + e.signal }`; from another terminal, `kill -TERM <pid of the java process>` | `bye TERM` is printed, then the shell ends and the terminal is usable (echo, line editing): it was restored after the handler. |
| 19 | (Linux, macOS) `POWERJ_EXIT_TIMEOUT_MS=500 powerj -c 'on-event exit { Thread.sleep(60000) }; Thread.sleep(60000)' &`, then `kill -TERM %1` | About half a second later: `the exit handlers did not end within 500 ms, the limit set by POWERJ_EXIT_TIMEOUT_MS: the shell ends without waiting for them`; the code is `143`. |
| 20 | (Linux, macOS) `nohup powerj -c 'on-event exit { e -> "ended " + e.signal }; Thread.sleep(5000)' &`, then `kill -HUP %1`, then look at `nohup.out` after 5 s | `ended null`: under `nohup` the shell ignores `SIGHUP` and the script ran to its end. |
| 21 | (Windows) `powerj`, `on-event exit { e -> Files.writeString(Path.of(System.getenv("TEMP"), "pj-closed.txt"), "" + e.signal) }`, then close the console window | `%TEMP%\pj-closed.txt` exists and holds `TERM`: the handler ran when the window was closed. |
| 22 | With `language=fr`: `on-event Exit { 1 }`, then `help on-event` | `on-event : événement inconnu "Exit" (événements : exit, int, err)`, then the usage in French. |
| 23 | `on-event int { e -> "cancelled: " + e.line }`, then `Thread.sleep(60000)` and Ctrl+C | `^C`, then `cancelled: Thread.sleep(60000)`, then the prompt. |
| 24 | Type `abc`, press Ctrl+C | The line is cleared; nothing else is printed. |
| 25 | `on-event int { e -> "native: " + e.line }`, then `ping localhost` (Windows: `ping -t localhost`) and Ctrl+C | `ping` stops, then `native: ping …`: the line counts as cancelled even though `ping` ended by itself on the signal. |
| 26 | `on-event int { Thread.sleep(60000) } --name slow`, then `Thread.sleep(60000)` and Ctrl+C, then Ctrl+C again | The second Ctrl+C stops the handler: `on-event int #… (slow, prompt): interrupted`, and the prompt comes back. `on-event --remove int`. |
| 27 | `on-event int { e -> e.` and Tab; `on-event --event exit,int --action { e -> e.` and Tab | `line`, `name`; then `line()`, `name()`, the methods of `Event` that both events have. |
| 28 | A script `steps.pj`: `on-event int { e -> "skipped: " + e.line }`, `Thread.sleep(60000)`, `"next"`; `powerj steps.pj`, press Ctrl+C, then `echo $?` | `skipped: Thread.sleep(60000)`, `next`, then `0`: as bash after `trap … INT`, the script goes on. |
| 29 | The same script with `on-event int { (exit 130) }` as its first line | Ctrl+C: the script stops, no `next`, the code is `130`. |
| 30 | Put `on-event int { "profile stopped" }` then `Thread.sleep(60000)` and `$x = 1` in `profile.pj`; restart and press Ctrl+C during the sleep; then `$x` | `profile.pj:2: profile interrupted (Ctrl+C), the following lines are not run`, then `profile stopped`; `$x` is unknown. Remove the lines from `profile.pj`. |
| 31 | (Linux, macOS) `set -m; powerj steps.pj &`, then `kill -INT %1` | `skipped: …`, then `next`: `SIGINT` sent by another program is Ctrl+C. Without `set -m`, bash starts the job with `SIGINT` ignored and the script runs to its end. |
| 32 | `on-event err { e -> "failed " + e.exitCode + ", exit " + $exit }`, then `cmd /c exit 3` (Windows) or `sh -c "exit 3"`, then `$exit` | `failed 3, exit 3`, then `3`: the handler did not change it. |
| 33 | `cmd /c exit 3 \|\| "fallback"`; `cmd /c exit 3; "ok"`; `"a"; cmd /c exit 3` (or `sh -c "exit 3"`) | `fallback`, no `failed`; `ok`, no `failed`; `a`, then `failed 3, …`: as bash's `ERR`. |
| 34 | `on-event --remove err`; `on-event err --type IOException { e -> "I/O: " + e.error.getClass().simpleName }`, then `Files.readString(Path.of("absent"))`; then `"abc".charAt(10)`; then `cmd /c exit 3` | The error of the line, then `I/O: NoSuchFileException`; the error of `charAt`, no `I/O`; nothing: a code is not an exception. |
| 35 | `on-event err --type Nope { 1 }`; `on-event err --type String { 1 }`; `on-event exit --type IOException { 1 }`; then `on-event` | `--type: unknown class "Nope"; import it, or write its full name …`; `--type: java.lang.String is not an exception (a Throwable)`; `--type is for the event err only …`; the table has a `type` column, `IOException` for the handler of row 34. |
| 36 | `ls nope` | The error of `ls`, and no `I/O` nor any `err` handler: a path that a cmdlet skips is not a failure of the line. |
| 37 | A script `fail.pj`: `on-event err { e -> "err " + e.error.getClass().simpleName }`, `on-event exit { e -> "exit " + e.exitCode }`, `Files.readString(Path.of("absent"))`, `"never"`; `powerj fail.pj`, then `echo $?` | The error, `err NoSuchFileException`, `exit 1`, then `1`: `err` comes before `exit`. |
| 38 | The same script with `on-event err { (exit 5) }` as its first line | The code is `5`, as `trap 'exit 5' ERR` in bash. |
| 39 | Restart. `mkdir demo`, then `on-event cd { e -> "now in " + e.directory.fileName + ", from " + e.previous.fileName }`, then `cd demo` | `now in demo, from …` with the name of the folder before. |
| 40 | `cd .`; `cd absent`; `cd ..` | Nothing for `cd .`; the error of `cd`, nothing more; `now in <the folder of row 39>, from demo`. |
| 41 | `Files.writeString(Path.of("demo/.java-version"), "21")`, then `on-event cd { e -> var v = e.directory.resolve(".java-version"); Files.exists(v) ? (env --set PROJECT_JDK (Files.readString(v).strip())) : null } --name jdk`, then `cd demo && env PROJECT_JDK` | `now in demo, …`, then `PROJECT_JDK` with `21`: the handler ran before the rest of the line. |
| 42 | `on-event --remove cd`; `on-event line-start { e -> "start: " + e.line }`; `on-event line-end { e -> "end: " + e.succeeded + ", " + e.cancelled + ", " + e.duration.toMillis() + " ms" }`; then `40 + 2` | `start: 40 + 2`, `42`, then `end: true, false, … ms`. |
| 43 | An empty line (Enter); then `Files.readString(Path.of("absent"))` | Nothing for the empty line; then `start: …`, the error, then `end: false, false, … ms`. |
| 44 | `Thread.sleep(60000)`, then Ctrl+C | `start: …`, `^C`, then `end: false, true, … ms`. |
| 45 | `on-event line-end { Thread.sleep(60000) } --name slow`, then `"x"` | `x`, then the prompt does not come back. Press Ctrl+C: `on-event line-end #… (slow, prompt): interrupted`, then `end: true, …`, then the prompt. `on-event --remove slow`. |
| 46 | Put `on-event line-start { "profile start" }` and `"profile line"` in `profile.pj`; restart | `profile line`, with no `profile start` before it; `profile start` comes before the first line typed. Remove the lines from `profile.pj`. |
| 47 | `on-event --remove line-start`; `on-event --remove line-end`; `on-event job-end { e -> "job " + e.job.id + " ended, exit " + e.job.exitCode }`; then `cmd /c "timeout /t 2 >nul & exit 3" &` (Windows) or `sh -c "sleep 2; exit 3" &`, and start typing `"abc` without pressing Enter | `[1] <pid>`; about two seconds later `job 1 ended, exit 3` is printed above the line, which keeps `"abc`. |
| 48 | Finish the line, `"abc"`, then Enter | `abc`, then `[1] done … (exit 3)` before the prompt: the notice stays. |

## Notes

- The handlers run outside of any line, as `$prompt`: `$?`, `$exit`, `$last` and `$errors` stay those of the last line.
- No handler triggers an event: a `cd` in a `cd` handler, or a handler that fails, runs no handler.
- Ctrl+C in a `cd` handler stops the line of the `cd` too; Ctrl+C does not reach a `job-end` handler.
- The `line` of the event is the text the user typed: it is never written to the log.
- Nothing runs after `SIGKILL` (`kill -9`), a crash of the JVM or a power cut.
- Ctrl+C reaches the native command and the shell together: a native command that ends on the signal before the shell
  sees it (row 25) still runs the `int` handlers.
