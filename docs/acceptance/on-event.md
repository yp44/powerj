# Acceptance test — Mini-iteration 33: handlers of the shell's events, `on-event` (first step: `exit`)

**Goal:** check that `on-event` declares, lists, replaces and removes handlers (FR-82); that the `exit` handlers run once
when the shell ends, whatever ends it — `exit`, Ctrl+D, the end of a script, a terminating error, a signal — from the last
declared to the first, with the event as their parameter; that an error in one does not stop the others; that `exit n` in
a handler sets the code; and that after a signal they run within `POWERJ_EXIT_TIMEOUT_MS`, before the terminal is restored.
The events `int`, `err`, `cd`, `line-start`, `line-end` and `job-end` come in the next steps of #265.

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
| 9 | `on-event Exit { 1 }`; `on-event exit "bye"`; `on-event exit { (a, b) -> a }`; `on-event exit { 1 } --name exit`; `on-event exit { 1 } --name 12`; `on-event --remove 1 --name x` | `unknown event "Exit" (events: exit)`; `the action must be a block, e.g. on-event exit { "bye" } …`; `the lambda { (a, b) -> a } declares 2 parameters; a handler receives one, the event …`; `"exit" is an event, it cannot name a handler`; `a handler name cannot be a number …`; `--remove takes no other argument`. |
| 10 | `on-event exit { "after" }`, `on-event exit { "abc".charAt(10) } --name bad`, then `exit` | `on-event exit #2 (bad, prompt): …out of bounds…`, then `after`: the error does not stop the other handlers. |
| 11 | `on-event exit { (exit 7) }`, then `exit 2`, then `echo $?` | `7`: a handler that calls `exit n` sets the code, as in bash. |
| 12 | Type `on-event ` and Tab; `on-event exit { e -> e.` and Tab; `on-event exit { $_.` and Tab; `on-event --` and Tab | `exit`; then `error`, `exitCode`, `line`, `name`, `signal`; the same for `$_.`; then `--action`, `--event`, `--name`, `--remove`. |
| 13 | `help on-event`, then `help` | The usage of `on-event`; `on-event` is listed with the built-in commands. |
| 14 | In bash: `powerj -c 'on-event exit { e -> "bye " + e.exitCode + " " + e.line }; "done"'` | `done`, then `bye 0 on-event exit { … }; "done"` (the line of `-c`). |
| 15 | A file `deploy.pj` with `on-event exit { e -> "stopped by " + e.error.getClass().simpleName }`, `Files.readString(Path.of("absent"))`, `"never"`; `powerj deploy.pj; echo $?` | The error of `Files.readString`, then `stopped by NoSuchFileException`, then `1`. |
| 16 | `$tmp = Files.createTempDirectory("build"); on-event exit { (rm -r $tmp) } --name tmp` in a script `clean.pj` with `Thread.sleep(60000)` after it; run `powerj clean.pj` and press Ctrl+C | The script ends at once (code 130) and the temporary folder is gone. |
| 17 | (Linux, macOS) `powerj -c 'on-event exit { e -> "cleanup " + e.signal + " " + e.exitCode }; Thread.sleep(60000)' &`, then `kill -TERM %1`; `wait %1; echo $?` | `cleanup TERM 143`, then `143`. |
| 18 | (Linux, macOS) In a terminal, `powerj`, then `on-event exit { e -> "bye " + e.signal }`; from another terminal, `kill -TERM <pid of the java process>` | `bye TERM` is printed, then the shell ends and the terminal is usable (echo, line editing): it was restored after the handler. |
| 19 | (Linux, macOS) `POWERJ_EXIT_TIMEOUT_MS=500 powerj -c 'on-event exit { Thread.sleep(60000) }; Thread.sleep(60000)' &`, then `kill -TERM %1` | About half a second later: `the exit handlers did not end within 500 ms, the limit set by POWERJ_EXIT_TIMEOUT_MS: the shell ends without waiting for them`; the code is `143`. |
| 20 | (Linux, macOS) `nohup powerj -c 'on-event exit { e -> "ended " + e.signal }; Thread.sleep(5000)' &`, then `kill -HUP %1`, then look at `nohup.out` after 5 s | `ended null`: under `nohup` the shell ignores `SIGHUP` and the script ran to its end. |
| 21 | (Windows) `powerj`, `on-event exit { e -> Files.writeString(Path.of(System.getenv("TEMP"), "pj-closed.txt"), "" + e.signal) }`, then close the console window | `%TEMP%\pj-closed.txt` exists and holds `TERM`: the handler ran when the window was closed. |
| 22 | With `language=fr`: `on-event Exit { 1 }`, then `help on-event` | `on-event : événement inconnu "Exit" (événements : exit)`, then the usage in French. |

## Notes

- The handlers run outside of any line, as `$prompt`: `$?`, `$exit`, `$last` and `$errors` stay those of the last line.
- The `line` of the event is the text the user typed: it is never written to the log.
- Nothing runs after `SIGKILL` (`kill -9`), a crash of the JVM or a power cut.
