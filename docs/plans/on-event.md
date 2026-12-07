# Plan — built-in command `on-event` (#265, FR-82)

## Context
PowerJ could not run code when something happens to the shell itself: clean up a temporary folder when a script ends
(normally, after an error, after Ctrl+C or `SIGTERM`), stop the background jobs on exit, report a failed line, adapt the
session on entering a project folder, be told when a long command or a background job ends. Bash does part of it with
`trap 'cmd' EXIT INT ERR`, zsh with `add-zsh-hook`, fish with `--on-event`.

`trap` is not copied as it is: one action per signal (a second `trap … EXIT` silently replaces the profile's), an action
that is a string evaluated later (in PowerJ, code kept for later is a block `{ … }`, as `$prompt`, FR-79), and a name
that means something else in PowerShell. `catch` was considered and dropped: in Java it belongs to a `try` and recovers,
which a global handler cannot do; it stays free for #52.

## Syntax
```text
on-event <event> <block> --name <name> [--type <classes>]
on-event --event <event>[,<event>…] --action <block> --name <name>
on-event --remove <name>[,<name>…]
on-event
```

| Argument | Description |
|---|---|
| `event` (position 0, `--event`) | The event; several are separated by commas: one handler for all of them. Exact, case-sensitive (ADR 0012). |
| `action` (position 1, `--action`) | The block, and nothing else (a method reference is refused). It receives the event as its parameter (`{ e -> e.exitCode }`) or as `$_`; `() -> …` receives nothing; two parameters or more are refused when it is declared. |
| `--name` | Required, unique in the session: `[A-Za-z][A-Za-z0-9_-]*`, case-sensitive; it may be an event's. Declaring a name that exists replaces its handler (events, `--type`, action, origin) where it stands; `POWERJ_ON_EVENT_WARN_REPLACE` at `true` warns of it; any other value is `false`, never an error. |
| `--remove` | Names, separated by commas. A name that no handler has is skipped. Alone. |
| (nothing) | The handlers, as records `EventHandler(name, events, type, action, origin)`; `events` shows as `exit, int` and answers `contains("exit")`. |

No short form (FR-18b). The arguments are bound by `OptionBinder` from a record, as a cmdlet's: the help, the binding and
the completion share one description.

## Decisions
1. **Proposition 1**: `on-event` with positional or named arguments, in the manner of `env`.
2. **Handlers add up; a name replaces.** A handler of the profile is not lost when another one is typed. Since the
   amendment 1 of #265 (review of #268), every handler has a name, unique in the session, and there are no ids: a
   declaration that runs again replaces its handler instead of adding one, `--remove` takes names only and skips an absent
   one, and the names no longer have to avoid the events, which keeps #266 from breaking a profile.
3. **The event is an object**: a sealed interface `Event` (`name`, `line`) with one record per event, with the fields of
   that event only; completion knows the record from the event written in the command. The values are frozen at the
   moment of the event. `line` is never logged (FR-60).
4. **The signals `term`, `hup`, `usr1` are #266.** Here they end the shell and run the `exit` handlers.
5. **`line-start` and `line-end` run only for the lines typed at the prompt** (as zsh), never for the profile or a script.
6. **`job-end` runs as soon as the job ends and no line runs**, printed above the line being typed. The review of #268
   found that running it during a line let a `cd` of the handler change the directory under a `rm -r *`: the handlers
   wait for the turn of the session, which a line holds with its handlers, and Ctrl+C at the prompt stops them. The
   second review found a job that ended during the last line of a script lost: its handler waited for the turn, and the
   end of the script skipped it. When the shell ends by itself, `ExitHandlers.run` now calls
   `Interpreter.awaitJobEnds()` before the `exit` handlers: no other job is queued, and those queued run first.
   `$prompt` and the preview stay outside of the turn: they must never wait while the user types (FR-79), so they may
   read a state that a `job-end` handler is changing; they only read, and the next prompt sees it whole.
7. **The handlers that delay the prompt have no time limit**; Ctrl+C stops the one that runs. Nor do the `job-end` and
   `exit` handlers when the shell ends by itself: a script without a terminal waits for one that never ends (FR-82,
   `help on-event`); `POWERJ_EXIT_TIMEOUT_MS` counts only after a signal.
8. **`cd` at startup** (amendment 2 of #265, after the review of #268): on the first prompt, each `cd` handler has run
   exactly once for the current directory. `Repl.loop` calls `Interpreter.startup()` before the profile, from which the
   `cd` handlers that run are remembered by identity (a handler replaced is a new `EventHandler`, so it runs again; one
   that failed or that Ctrl+C stopped has run); after the profile and under the turn, `Interpreter.started(supervisor)`
   runs the others with `CdEvent(name, null, <current directory>, null)`, the last declared first, then forgets the set.
   Nothing in a script or with `-c` (no `startup()`), nor after an `exit` of the profile.

The open questions of #265 were first answered by the recommendations of the issue; the review of #268 asked that the
pull request not decide them alone, and they were then approved as below (recorded on #265, with amendment 2):

- **Q1, Ctrl+C in a script that has an `int` handler** (approved): as bash, the script goes on after the handlers unless
  one calls `exit` (step 2). A Ctrl+C that comes between two lines cancels the next one, which does not run.
- **Q2, order** (approved): the last declared runs first, as `atexit`, `defer`, `try`-with-resources: what was set up last is cleaned
  up first, and the profile comes last.
- **Q3, steps**: four, below, one commit each, in one pull request (#268) with the commits of its review; it is merged
  commit by commit (rebase), not squashed, so that each step stays bisectable.
- **Q4, time limit of the `exit` handlers run from a signal** (approved): the variable `POWERJ_EXIT_TIMEOUT_MS` of the session
  environment, in milliseconds, `3000` by default, `30000` at most (systemd and Docker send `SIGKILL` after 10 s by
  default; Windows gives about 5 s after the console window is closed). Read when the signal comes, so `env --set` applies.

## Steps
1. **`on-event`, the `exit` event, the shutdown hook, the sealed `Event`** — done.
2. **`int` (`InterruptEvent`)**: interactive handlers after the cancellation; script mode, bash's semantics (Q1) — done.
3. **`err` (`ErrorEvent`) and `--type`** — done.
4. **`cd` (`CdEvent`), `line-start` (`LineStartEvent`), `line-end` (`LineEndEvent`), `job-end` (`JobEvent`)** — done.

FR-82 is complete; the signals `term`, `hup`, `usr1` are #266.

## Step 1 — how it works
- **State**: `EventHandlers` in `Session` (thread-safe: the command thread declares, the shutdown hook reads). Each handler
  has a name, unique in the session; a name declared again replaces its handler where it stands (amendment 1 of #265).
- **Origin**: `Interpreter.execute(line, origin)`; `prompt` for a typed line, `profile.pj:3` for the profile, `deploy.pj:12`
  or `-c` for a script.
- **Running**: `Interpreter.fire(event, supervisor)`: the handlers of the event, last declared first, each under the
  supervisor (Ctrl+C stops the one that runs, the next ones run), outside of any line (`Lines.detached`, as `$prompt`), the
  value displayed as a line's; an error is printed as `on-event exit tmp (prompt): …` and the next ones still run.
- **`exit`**, in the shell, `ExitHandlers`, which runs them **once** whichever way comes first:
  - the shell ends by itself: at the end of `Repl.run` (`exit`, Ctrl+D, the terminal gone) while the handler of Ctrl+C is
    still there, and at the end of `ScriptMode.run` (the last line, `exit`, the blocking error that stopped it, given as
    `e.error`). The code of the shell is then `exit n` if a handler called it;
  - a signal ends the process: the shutdown hook (added by `ExitHandlers.endWith(process)`) first stops the line that
    runs. It marks the end (`Interpreter.end()`: from then on, `fire` runs only the `exit` handlers, and `Repl`,
    `ProfileRunner` and `ScriptMode` run no other line), cancels the shell's supervisor (FR-57 kills the native command),
    and waits for the turn a third of the time limit; then cancels again, which abandons the line, and waits another
    third. The handlers then run on a thread of their own, with a supervisor of their own, while the hook holds the turn,
    and it waits for them until `POWERJ_EXIT_TIMEOUT_MS` from the signal. The process ends with 128 + the number of the
    signal, whatever they do. The review of #268 found that they used to run beside the line, and its native command
    outlived the shell;
  - both at once: `ExitHandlers.run` looks at `ProcessEnd.signal()` before it takes the turn. Once a signal is recorded,
    it waits for the hook, so `SIGHUP`, which also ends the input of the shell, runs them once with its code; only an end
    of input read before the signal came still runs them as an end by itself.
- **One shutdown hook** (`ProcessEnd`, `SystemProcessEnd`): the JVM starts its hooks together and in no order, so the
  exit handlers and the restoration of the terminal (FR-59) are tasks of one hook, the last added first: the terminal,
  opened before the shell, is restored after the handlers have written to it. JLine's own hook, which closed the terminal
  at the same time, is turned off (`org.jline.shutdownhook.disable`): ours closes it, then runs JLine's tasks
  (`ShutdownHooks.runTasks()`, `SystemTerminals.restore`). JLine reads the property each time it is given a task, until
  its hook is added, so it stays set for the life of the process: a terminal that a module builds later adds no hook that
  would close ours beside the handlers, and is still restored. The tests use `ProcessEnd.NONE`.
- **Which signal**: `JvmSignals` (shell) records `TERM` and `HUP` (`INT` in a script until step 2, which handles it),
  then calls the JVM's own handler, which ends the process with 143 or 129 and runs the hooks.
  Through `sun.misc.Signal` by reflection, as JLine does: compiling against it is a warning that `-Werror` refuses.
  ArchUnit allows reflection in the engine only (#130, about reading objects): `JvmSignals` is exempt by name. It was
  `io.powerj.core.runtime.ProcessSignals` until the review of #268, which found that the signals of the process are a
  concern of the shell, not of the engine; the new name tells it from `io.powerj.fs.ProcessSignals`, which signals other
  processes. A signal that the process ignores (`nohup`, `SIGINT` of a background job
  of a non-interactive shell) keeps being ignored; a platform without the signal (`HUP` on Windows) skips it.
- **Completion**: the options, the events after `--event` or as the first argument (`exit,` too), the events and the
  names after `--remove`; `on-event exit { e -> e.` and `$_.` offer the fields of `ExitEvent`, `Event`'s for several events.

## Step 2 — how it works
- **Which line was cancelled**: Ctrl+C reaches `Supervisor.cancel()`, in the interactive shell (the handler of `Repl.run`)
  as in a script; it now also records that it came, even when no command runs, and `Supervisor.interrupted()` tells it
  once. A line is cancelled if `interrupted()` is true after it, or if it ended `Cancelled`. The outcome alone is not
  enough: the terminal sends `SIGINT` to the native command too, which may end (code 130) before the thread of the line
  is interrupted, and the line then ends as `Success`. Before a typed line, `interrupted()` forgets a Ctrl+C that came
  while `$prompt` was computed or while the handlers of the previous line ran.
- **Interactive**: `Repl.loop` runs the handlers after `^C` or the message of the abandoned command, then gives the prompt;
  once per line, so the second Ctrl+C that abandons it runs them no more. `ProfileRunner` stops the profile, then calls the
  same method outside of the prefix `profile.pj:3: ` of its errors.
- **Script**: Ctrl+C used to reach the JVM's own handler, which ended the process (130) and ran the `exit` handlers from the
  shutdown hook, while the line still ran. The script now takes `SIGINT` (`ProcessEnd.handle`, `JvmSignals.handle`:
  the handler that was there does not run) and calls `ScriptMode.interrupt()`, which cancels the line as the interactive
  shell does. After a cancelled line: without an `int` handler, the end `End(130, null, "INT")`, so the `exit` handlers
  run in the thread of the script, without a time limit, after the line has stopped; with one, the handlers, then the
  next line (Q1), unless one called `exit`. A Ctrl+C during the handlers stops one of them: `interrupted()` is forgotten
  after them. A process that ignores `SIGINT` keeps ignoring it.

## Step 3 — how it works
- **Which line failed**: `Interpreter.run` knows the steps and their connectors. After the loop, the line failed if the
  last step that ran failed and the next step, if any, is joined by `;` (an `&&` or `||` after it tested it), as bash's
  `ERR`. Only then, and only if an `err` handler waits, `failureOf` builds the `ErrorEvent`: the error of that statement
  (`ErrorReporter` now keeps the first blocking error of each statement, beside the first of the line), and the code of the
  native command if the statement ran one that returned a code other than 0. Neither: it failed through non-blocking
  errors only, and there is no event.
- **`Interpreter.failure(line, outcome)`**: that event after `Success`; after `Failure` (a line that does not parse, the
  history reference not found, an internal error), an event whose error is the original exception or the PjException of
  the message; nothing after `Cancelled` or `Abandoned`, which are `int`. The callers fire it: `Repl` after the line and
  its message, `ProfileRunner` after each line without the prefix of the line, `ScriptMode` before it returns the end
  that the failure gives, so `err` comes before `exit`.
- **`--type`**: `OnEvent` resolves the names with `JavaClasses` (the imports, or a full name; an ambiguous one is refused
  as elsewhere) into an `ErrorTypes` record; `EventHandler.accepts` filters the handlers when they are about to run.
- Handlers run through `Applicable`, never through `Interpreter.execute`: a handler that fails cannot make `err` happen
  again.

## Step 4 — how it works
- **`cd`**: `Session.changeDirectory` tells its listener (`Session.onDirectoryChange`, one, the last interpreter built,
  as `Jobs.onEnd`) when the directory changed, whoever changed it: the built-in `cd`, or a command of a module (the
  review of #268 found that wrapping the built-in left those out). If a `cd` handler waits and the code runs in a line (`Lines.stale()` is false: not `$prompt`, not a handler), the handlers run at once. They run in
  the thread of the line, through `Supervisor.inline`: a second `supervisor.run` inside the line would take the place of
  the line that Ctrl+C reaches. `inline` gives the outcomes of `run`; Ctrl+C interrupts the thread of the line, the
  handler ends `Cancelled`, the thread stays interrupted, so the next handlers do not run and the line stops.
- **`line-start`, `line-end`**: `Repl.loop`, around the `supervisor.run` of a line that is not blank. A Ctrl+C that came
  before the line (`$prompt`, a `job-end` handler) is forgotten, then `line-start` runs; the shell ends if one called
  `exit`. A Ctrl+C during the handlers cancels the line before it starts (review of #268, which found that it was
  forgotten and the line ran): the outcome is `Cancelled` without `supervisor.run`, so `^C`, the `int` handlers and
  `line-end` (`cancelled`, a duration of zero) follow as for a line cancelled while it ran. `ScriptMode` does the same
  with a Ctrl+C that came between two lines: the next line is cancelled before it starts. The duration is measured
  around `supervisor.run`. `line-end` after the `int` or `err` handlers,
  unless an `exit` was asked. `ProfileRunner` and `ScriptMode` fire neither.
- **`job-end`**: `Jobs` tells a listener (`Jobs.onEnd`) of the end of each job, on the JDK thread that sees its process
  end, with the `Job` as it ended. The `Interpreter` listens; if a `job-end` handler waits, it hands the event to a thread
  of its own, `powerj-job-end`, created when first needed, which runs the handlers one job after the other. It first
  takes the turn of the session (`Interpreter.turn()`, a fair `ReentrantLock`), which `Repl` holds from the end of the
  input of a line to its last handler (the prompt shows while the handlers run, and a line typed meanwhile waits for
  them, `line.waitsForJobEnd`), and `ProfileRunner`, `ScriptMode` and `ExitHandlers.run` for each line with its
  handlers: the handlers never run while a line does. They run under the shell's supervisor, given by
  `Interpreter.jobEnds(supervisor, output)`, so Ctrl+C at the prompt (`UserInterruptException`, which now cancels too)
  stops the one that runs; the Ctrl+C is then forgotten. A job that ends while they run prints `onEvent.jobEndWaits`.
  Their output goes in one text to `output`, `LineReader.printAbove` in the interactive shell; without one (scripts, a
  dumb terminal), straight to the outputs of the shell. `Jobs.onEnd` keeps one listener, the last interpreter built: the
  handlers belong to the session, so a second listener would run them twice. A block cannot start a job (`&` ends a statement), so no handler starts
  a job whose end would run the handlers again.

## Tests
`OnEventTest` (core: declaring, listing, names and their replacement, `POWERJ_ON_EVENT_WARN_REPLACE`, `--remove`, the refusals, the parameter and `$_`, order, errors,
detached, `exit n`), `ErrorReporterTest` (the first blocking error, original exception), `OnEventCompletionTest`,
`ExitHandlersTest` (codes of the signals, once, time limit), `ReplLoopTest`, `ReplTest` (profile origin and order),
`ScriptModeTest` (end of script, blocking error, syntax error, `exit n`, origin, the hook after a normal end),
`ExitSignalTest` (architecture module: a real `SIGTERM` to a child JVM, Linux and macOS), smoke test `ci/smoke/on-event.sh`.
Step 2: `SupervisorTest` (a Ctrl+C is told once), `OnEventTest` (several events), `OnEventCompletionTest` (`InterruptEvent`,
`Event`), `ReplLoopTest` (after the cancellation, not while typing, not before the line, the profile, `exit` in a handler),
`ScriptModeTest` (with and without a handler, the last line, `exit`, Ctrl+C during a handler), `ExitSignalTest` (a real
`SIGINT`, with and without a handler; skipped where the test process ignores `SIGINT`), the smoke test (`SIGINT` to the
packaged launcher, under job control).
Step 3: `OnErrorEventTest` (which failure counts, the event, a syntax error, Ctrl+C, no handler, a handler that fails,
`--type` and its refusals), `ReplLoopTest` (after the error, in the profile), `ScriptModeTest` (`err` then `exit`, `exit` in
a handler, a native command, a non-blocking error).
Step 4: `OnCdEventTest` (the event, `cd -` and `cd`, the same directory, a failed `cd`, the next statement, the `cd` of a
handler or of detached code, a handler that fails, Ctrl+C), `OnJobEndEventTest` (Linux and macOS: the event, one text to
the asynchronous output, nothing when nothing is shown, the outputs without one), `JobsTest` (`onEnd`), `SupervisorTest`
(`inline`), `OnEventCompletionTest` (the fields of each record), `ReplLoopTest` (the order around a line, after `err` and
`int`, a failing `line-start`, `exit` in `line-start`, Ctrl+C in a slow `line-end`, the profile), `ScriptModeTest` (a
script runs `cd`, not the line handlers).
