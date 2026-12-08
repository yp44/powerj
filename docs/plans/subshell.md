# Plan — subshells: run code in an isolated copy of the session (proposed FR-83)

Status: **analysis and proposal**, no code yet. The decisions marked *open* are for the PM; the rest is the recommended
design, with the facts it rests on.

## Context

In bash, `( cd build && make )` runs in a **subshell**: a `fork()` of the shell. The child has a copy of everything
(directory, variables, traps) and what it changes is lost when it ends. `$( … )` and `cmd &` on a list of commands work the
same way. PowerJ has no subshell, and cannot get one this way.

### Why not `fork()`

The FFM API can call `fork()`, but the child is not a working JVM:

- `fork()` copies the calling thread only. A JVM always has dozens (GC, JIT compilers, VM thread, signal dispatcher…): the
  child has the whole heap and one thread.
- Locks held by the other threads at the time of the fork (malloc, heap, code cache, symbol table…) are never released in
  the child; the first thread that needs one waits forever. A GC or a safepoint waits for threads that no longer exist.
- POSIX allows only async-signal-safe functions in the child of a multithreaded process until `exec`. After the downcall
  returns, the child already runs Java (thread-state transition, safepoint poll, JIT code): even `fork` + `exec` is unsafe
  from Java.

This is why the JDK starts processes with `posix_spawn` (`jspawnhelper`) and why PowerJ does too (`PosixSpawn`,
`BackgroundLauncher`, #128). Android forks a VM (Zygote) only because ART stops its daemon threads first; HotSpot has no
such mode. CRaC (checkpoint/restore through CRIU) copies a JVM, but it is not in mainline OpenJDK and it restores a process,
it does not fork a session.

### What PowerJ does today

| Construct | What it does | Isolation |
|---|---|---|
| `( pipeline )` | `Ast.SubExpression` (`Ast.java:117`): `Interpreter.capture` runs the pipeline in **the session** and takes its values (`Interpreter.java:714`). A pipeline only: no `;` inside. | **None.** `(cd sub)` changes the directory of the session; `OnCdEventTest.java:165` asserts it, and `on-event … { (cd ..) }` relies on it. |
| Block `{ … }` | Parameters and `var` locals live in `Evaluator.LOCALS`, an immutable map bound by a `ScopedValue`, captured as in a Java lambda (`Evaluator.java:256-286`, FR-81). `$x = …` is refused inside. | **Locals only.** `(cd …)` and `env --set` in a block change the session. |
| `cmd &` | Native commands only; a cmdlet, built-in or expression is refused (`PipelineExecutor.java:133-136`, FR-75). Started through FFM in a process group of its own, with `session.currentDirectory()` and `session.environmentSnapshot()` (`NativeRunner.java:425`). | **Full, by the OS**: a separate process with a copy of the directory and environment. No `fg`/`bg`/`wait`. |
| Stages of a pipeline | Threads that read the shared session; hence its `volatile` fields and synchronized environment (review C-13). | None needed: they only read. |
| `job-end` handlers | Wait for the **turn** of the session (`Interpreter.turn`, a fair `ReentrantLock`): a line with its handlers, or the handlers, never both (FR-82). | **Taken in turns, not isolated**: their `cd` or assignment does change the session, but only between two lines. |

The state of a session (`Session.java`):

| Part | Class | Guarded by |
|---|---|---|
| Current, previous, config directory; home | `SessionState` | `volatile` fields |
| Environment | `SessionState` | synchronized map; `environmentSnapshot()` for a consistent copy |
| User variables `$x` | `Variables`: one flat `ConcurrentHashMap` ("for now") | the map |
| `$?`, `$last`, `$exit`, `$errors`, perf reports | `ShellStatistics`, with `Lines` (stale-line filter) | internal |
| Imports | `JavaClasses`: copy-on-write `Imports` record, `addImport` synchronized | internal |
| Jobs | `Jobs`, with **one** `onEnd` listener | internal |
| `on-event` handlers | `EventHandlers` | internal |
| Exit request | `Session.exitRequest` | `volatile` |

### Why a subshell is feasible without a process

The current directory is **virtual**: the JVM never `chdir`s (it cannot), and everything that needs the directory or the
environment asks the session:

- native commands: `ProcessBuilder.directory(session.currentDirectory())` and `environmentSnapshot()`
  (`NativeRunner.java:425,441-443`);
- cmdlets: `CmdletContext.currentDirectory()`, `environment()`, `variable()`, implemented by `CmdletRunner.Context` on the
  session it was given (`CmdletRunner.java:175-196`);
- built-ins: `Builtin` receives the session as an argument (`Builtins.cd(List<Object>, Session)`).

So the whole state of "a shell" is a `Session` object. A subshell is **a second `Session`, copied from the first, with an
interpreter of its own**, run on a thread. That is isolation instead of taking turns: the child changes its own copy, so it
needs no turn.

## Goals

1. **Synchronous subshell**: run a piece of code whose `cd`, `env --set` and `$x = …` do not leak into the session.
2. **Background jobs of anything** (`&` on a cmdlet, an expression or a mixed pipeline), run on a thread in a child session,
   since running them on the shared session under a running line is what the turn exists to prevent.

## Non-goals

- A sandbox or process isolation (ADR 0005): a subshell can still call `System.setProperty`, write a static field or delete
  files.
- A deep copy of the objects held by variables (impossible in general).
- `fg`, `bg`, `wait` (separate issue if wanted).
- Isolating JVM-global state (system properties, default locale, static fields, loaded modules).

## User-visible behavior (proposal)

### Syntax — *open (Q1)*

`( … )` keeps its meaning: changing it would break `(cd ..)` in handlers and blocks, and the tests that assert it. Bash's
`( a; b )` is therefore not available. Options:

| Option | Example | For | Against |
|---|---|---|---|
| **A. Built-in `sub` taking a block** (recommended) | `sub { (cd build); (mvn package) }` | Same shape as `on-event` and `$prompt` (code kept for later is a block); no grammar change. | A block body is the expression language: commands go in `( … )`. |
| B. New syntax for a script block | `sub { cd build; mvn package }` | Reads like bash. | A second kind of block in the grammar; a large change to the parser, completion and highlighting. |
| C. Prefix operator | `@( cd build; mvn package )` | Short. | A new operator to learn; collides with nothing today but uses up a symbol. |

The name `sub` is itself open: `sub`, `isolated`, `subshell` (ADR 0012: exact, case-sensitive).

### Semantics of `sub { … }`

- The block runs in a **child session** copied at the start (table below), on the calling thread, under the caller's turn
  and supervisor: Ctrl+C cancels it as any line.
- Its value is the value of the block, given to the pipeline as any built-in's result: `sub { (cd src); (ls -r) } | where
  { $_.size > 10kb }`.
- `$?` after it: `true` if the block ended without a blocking error and its last native command, if any, succeeded.
- `exit n` inside ends the subshell only, as in bash: `$exit` is `n` and `$?` is `n == 0`. The shell goes on.
- Errors inside are reported as usual; the first blocking error ends the block.

### What the child copies, shares or refuses

| State | Child | Why |
|---|---|---|
| Current and previous directory, config directory | **copy** | the point of a subshell |
| Environment | **copy** (`environmentSnapshot()`) | idem |
| User variables | **copy of the map**; the objects are shared by reference | `$list.add(1)` in the child is seen by the parent, `$list = …` is not (as `$using:` in PowerShell) |
| `$?`, `$last`, `$exit`, `$errors` | **fresh** `ShellStatistics` and `Lines` | the child's history is its own; the parent sees the outcome through `$?` |
| Imports | **copy** (`JavaClasses` from the parent's import list) | an `import` in the child does not leak; cheap thanks to the copy-on-write `Imports` |
| Jobs | **shared** (a native `&` in the child is a job of the shell) | jobs belong to the terminal, not to a scope — *open (Q4)* |
| `on-event` handlers | **none run** in the child; `on-event` is refused there | bash resets traps in a subshell; declaring one would change the parent |
| `mod-load` | **refused** in the child | modules are JVM-global |
| Preview (FR-66) | `sub` stops the preview | it runs commands |

## Implementation design

### 1. `Session.child()`

`Session` builds every part with `new` today. Add a private constructor that takes the parts, and a package-private
`child()`:

- `SessionState.copy()`: same home, current, previous and config directory, `environmentSnapshot()` as the environment.
- `Variables.copy()`: `new ConcurrentHashMap<>(values)`.
- `JavaClasses.copyOf(parent)`: replay `imports()` into a new instance (or copy the `Imports` record).
- New `ShellStatistics`, `Lines`, `EventHandlers` (empty), exit request `null`.
- `Jobs`: the parent's instance (Q4).

### 2. A child interpreter that steals no listener

The `Interpreter` constructor registers `session.jobs().onEnd(this::jobEnded)` and `session.onDirectoryChange(…)`, and
`Jobs` keeps **one** listener ("the last interpreter built on it runs them"). A child interpreter built on a session that
shares `Jobs` would take the `job-end` handlers away from the shell. Hence:

- a private factory `Interpreter.child(Session child)` that reuses the registry, the resolver, the `NativeRunner` and the
  `ShellIo` (or a buffered one, §4), registers **no** `onEnd` listener, and replaces `on-event` and `mod-load` with
  built-ins that refuse;
- perf measuring `OFF` in the child (the parent's measure covers the whole `sub`).

### 3. Evaluating the block in the child

A `CompiledBlock` keeps the `Evaluator` it was made with, which is bound to the parent's session and interpreter
(`CompiledBlock.java:21`): calling `block.invoke()` would run in the parent. `sub` must evaluate `block.body()` with the
**child's** evaluator, binding `block.captured()` in `LOCALS`. A `( … )` inside then goes through the child's
`Interpreter.capture`, so its commands see the child session. Same rule for any later feature that moves a block to another
session.

### 4. Background jobs of anything (`&`)

`PipelineExecutor.background` keeps the native path unchanged. For anything else:

- a **thread job**: a child session and interpreter as above, run on a thread of its own under a `Supervisor`, without the
  turn (it changes only its copy);
- its standard input is the null device, as for a native job;
- **native commands inside a thread job must be started through `BackgroundLauncher`** (process group of their own).
  Started by `ProcessBuilder`, they would stay in the shell's foreground group and the terminal's Ctrl+C would kill them,
  which FR-75 promises not to do;
- its values and errors: *open (Q3)* — printed above the prompt as the `job-end` handlers' output is (`jobEndOutput`), or
  kept in the job and read later (`jobs` shows them, as `Receive-Job`);
- `Job` has a `long pid`: a thread job has none. `Job` gets a kind, or `pid` becomes nullable, and `kill` of a thread job
  interrupts its thread (`kill` accepts any record with a `pid` today) — *open (Q5)*;
- `[1] done …` and the `job-end` handlers as for a native job.

### 5. Concurrency

- The parent and a thread job share the objects held by variables, the registry, `JavaClasses` of the parent (the child
  has a copy) and `Jobs`. `Jobs`, the registry and `JavaClasses` are already read from several threads (stages,
  completion); to check in Phase 0 that `Jobs.add` from a thread job is safe.
- Mutable objects shared through variables (`$list`) are the user's business; the documentation says so, with an example.
- JVM-global state is not isolated: `System.setProperty`, `Locale.setDefault`, static fields, `mod-load`.

## Phases

| Phase | Content | Checks |
|---|---|---|
| 0. Verify | Thread safety of `Jobs.add`; every built-in uses its `session` argument, never a captured one; how relative paths of Java calls (`Path.of("x")`) are resolved: against the session directory or the JVM's `user.dir` (the spec says "Java calls going through PowerJ" follow the session, no code was found that rewrites them) | short report in this plan |
| 1. Child session | `SessionState.copy`, `Variables.copy`, `JavaClasses.copyOf`, `Session.child` | unit tests: a change in the child is not seen by the parent, and the reverse; objects shared by reference |
| 2. `sub` | `Interpreter.child`, the built-in, evaluation in the child (§3), `exit` and `$?`, refusals | `InterpreterTest`: `sub { (cd sub) }` then `$pwd` unchanged; `sub { (env --set X 1) }`; `sub { (exit 3) }` then `$exit` is 3 and the shell runs; `on-event` and `mod-load` refused; no `job-end` handler lost (a job ended after a `sub` runs its handlers) |
| 3. Thread jobs | `&` on non-native statements, `BackgroundLauncher` for their natives, `Job` and `kill` | `ls -r &` gives `[1]`, then `[1] done`; Ctrl+C at the prompt does not stop `sub { (sleep 60) } &`; `jobs \| kill` ends a thread job |
| 4. Docs | FR-83 in the specification, FR-75 amended, README, `help sub` in both bundles, acceptance sheet `docs/acceptance/subshell.md`, CHANGELOG | `MessageBundlesTest`, `HelpTextsTest` |

## Open questions

1. **Syntax and name**: built-in `sub { … }` (recommended), a script block, or an operator; name `sub`, `isolated` or
   `subshell`.
2. **`( … )`**: confirm that it stays as it is (not isolated), for compatibility.
3. **Output of a thread job**: printed above the prompt, or kept in the job.
4. **Jobs started in a `sub`**: jobs of the shell (recommended), or of the subshell.
5. **`kill` of a thread job**: interrupt its thread; and what `jobs` shows as its `pid`.
6. **`cd` handlers**: none in the child (recommended, as bash traps), or the parent's handlers run for the child's `cd`.
