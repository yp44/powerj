# Plan — the subshell `$( … )` (#269, FR-83)

## Context
`(cd \YIE\tmp\ && $pwd)` is a syntax error: a group `( … )` holds one pipeline, and it isolates nothing (`(cd sub)`
changes the directory of the session, and handlers written `{ (cd ..) }` rely on it). Bash's `( … )` and `$( … )` run a
list of commands in a subshell whose changes are lost at its end. PowerJ gets the same with `$( … )`; `( … )` is
unchanged. The decisions, the use cases and the reasons for not using a process are in the issue (#269).

## Why in the same process
`fork()` cannot copy a JVM (it copies the calling thread only), and a child `powerj` would start blank and return only
text. The current directory of PowerJ is virtual: the JVM never `chdir`s, and the native commands, the cmdlets and the
built-ins all ask the `Session`. A subshell is therefore a **second `Session`, copied from the first, with an
`Interpreter` of its own**, run on the calling thread.

## Decisions
1. **Syntax.** `$( statements )` wherever a value may stand, strings included: `"$( … )"` of a string is the same
   construct (the strings had a non-isolated `$( pipeline )`). A line break is a `;`, except after `|`, `&&` or `||`
   and inside a block, a group or a string.
2. **One expression first** (a deviation from the text of the issue, which said that `&&` and `||` always chain inside
   `$( )`). The strings already had `"$($n > 1)"` and `"$($a && $b)"`, where `>` compares and `&&` is a logical and;
   read as statements, `>` would redirect to a file named `1`. So when the whole content is one expression, it is that
   expression, as before; otherwise it is a list of statements. `$($ok && mvn package)` is not one expression (`mvn
   package` is not), so it chains. The review of #270 added two limits: a bare name that a line would read as a command
   (`$($ok && pwd)`) makes it statements, and so does a content of several lines that a line would split
   (`$(` line break `$x` line break `-1` line break `)` is `$x`, then `-1`, not `$x - 1`).
3. **Value**: every value emitted by its statements, in order (`Evaluator.single`): none is `null`, one is the object,
   several a list. A statement whose output is redirected adds nothing.
4. **Success**: that of the last statement that ran; `exit n` ends the subshell only, with the success `n == 0`.
   `$exit` stays the exit code of the last native command (a deviation from the issue, which said `$exit` is `n`):
   `$exit` is read from `$last`, a `NativeRun`, and a subshell that ran no native command has none to give. The shell
   takes the subshell's last `NativeRun` and the errors it kept (`Session.takeHistory`).
5. **Copied**: directories, environment, variables (the map; the objects are shared), imports, `$?`, `$last`,
   `$errors`. **Shared**: the background jobs, and `Lines`, the guard of stale lines: `Lines.RUNNING` is a static
   `ScopedValue` that holds the number of the shell's line, and a fresh `Lines` would find every write of the subshell
   stale. **Refused**: `mod-load`, since modules belong to the JVM.
6. **`on-event`**: the handlers of the shell do not run in a subshell. A subshell may declare its own `exit`, `cd` and
   `err` handlers, local to it. `line-start`, `line-end`, `job-end` and `int` never happen in a subshell, so `on-event`
   refuses them there (`int` was not named by the user: a Ctrl+C there runs the `exit` handlers with `signal` `"INT"`).
   The `exit` handlers run at its end whatever the way, like a `finally`; after Ctrl+C, `exitCode` is 130, as for a
   script (FR-04d). What a handler returns is displayed, not part of the value.
7. **Not part of it**: background jobs of anything (`$( … ) &` stays refused, FR-75); a sandbox (ADR 0005);
   `Path.of("x")` in a Java call, which resolves against the JVM's directory inside a subshell as outside.

## How it works
- **Parsing** (`powerj-core/.../lang`). `ExpressionParser.scanToken` makes `$(` a symbol, and `primary()` calls
  `subshell()`: it finds the closing `)` (`Scanning.matching`), tries the content as one expression
  (`wholeExpression`, extracted from the former `group`), and otherwise parses it with `Parser.script(text, context)`,
  which first turns the line breaks that end a statement into `;` (`Scanning.statementBreaks`, which keeps the length,
  so the positions of the errors stay right, moved into the line with `SyntaxException.within`). The `Lexer` sends `$(`
  to the same `ExpressionParser.subshell` at the head of a line, in an argument and in a string. `Ast.Subshell(Script)`.
- **Child session.** `Session.child()` copies `SessionState`, `Variables`, `ShellStatistics` and `JavaClasses`, shares
  `Lines` and `Jobs`, and starts with no handler and no exit request; `Session.subshell()` says it is one.
- **Child interpreter.** A private constructor `Interpreter(parent, child)` reuses the registry, the native runner, the
  modules, the I/O and the built-ins of the parent, `mod-load` replaced by a refusal; it builds its own `Evaluator`,
  error reporter and executor on the child session. It registers the `cd` handlers of the child session, and does not
  call `jobs().onEnd`: `Jobs` keeps one listener, and a child would take the shell's `job-end` handlers.
  `Interpreter.run` now runs the steps through `runSteps(steps, collect)`, shared with the subshell: with `collect`, a
  statement's output is collected instead of displayed. `runSubshell` runs the subshell's own `err` handlers by the
  rule of FR-82, then, in a `finally`, its `exit` handlers inline, the interrupt of a Ctrl+C cleared while they run and
  set again after.
- **The active evaluator.** A `CompiledBlock` keeps the `Evaluator` it was made with, so a block of the shell called in a
  subshell would run on the shell. `Evaluator.ACTIVE`, a `ScopedValue` bound by `Interpreter.run` and by the subshell
  (and carried to the threads of the stages by `Lines.propagate`), says which evaluator runs the block.
- **Outside of a line.** `$prompt` and the handlers of the shell run outside of any line, where the session keeps no
  write (`Lines.detached`). The session of a subshell is not concerned (`Session.stale()` is false for it): it is a
  copy that its own statements write; what the shell takes back at its end goes through the shell's check. They bind
  the shell's evaluator as the active one, as a line does, so a block made in a subshell runs in the shell there too.
- **Preview** (FR-66). `PreviewMode` refuses a redirection or a `&` of the line; those of a statement inside a
  subshell are refused by `Interpreter.statement` (`PreviewGuard.deny`) before a file is opened or a job started.
- **Success of an expression statement.** `PipelineExecutor.expressionStep` takes the success of a subshell from its
  result, not from "the value is not `false`".
- **Elsewhere.** `Captures` walks the statements of the subshell; `TypeInference` gives the type of its only
  expression or of its last statement; `Highlights` colors its statements as commands. Continuation (FR-02) already
  waits for the `)`.

## Cost
A subshell copies the map of the variables, the environment and the imports, and builds an interpreter. An
interpolation `"$(1 + 2)"` pays it too, since it is now a subshell, in `$prompt` and in a `select` over a folder as
anywhere. It has not been measured: the JMH benchmark of phase 0 of #269 is still to do.

## Tests
`SubshellParserTest` (parsing, line breaks, expression first, strings, positions of the errors), `SubshellTest`
(isolation, value, success, `exit`, blocks, locals, handlers of the shell and of the subshell, Ctrl+C, jobs),
`SessionTest` (`child`, `takeHistory`), `HighlightsTest`, `LexerTest`; acceptance sheet
[subshell.md](../acceptance/subshell.md).
