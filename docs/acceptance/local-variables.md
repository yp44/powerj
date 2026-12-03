# Acceptance test — Mini-iteration 32: local variables in a block

**Goal:** check that the body of a block or a lambda may hold local variables `var name = …;`, their reassignments
`name = …;` and expressions run for their effect before its value (FR-81): on one line or several, in a lambda, a `$_` block
and a lambda with braces in a Java call; that a local is captured by the blocks made after it and read as `s` or `$s`; that
each call has its own locals; that, as in Java, a variable that is reassigned is used by no block made in the body; and that
what a block does not support (`if`, loops, a typed local) is refused with a message that says what to write.

Messages are shown in the system language; set `language=en` in config.properties (or `POWERJ_LANG=en`) to get the English texts
quoted here.

## Getting the deliverables

As in the previous steps: **Actions** tab, latest run of the **CI** workflow, artifact of your platform (installer or portable).

## Scenario

| # | Action | Expected result |
|---|---|---|
| 1 | Type `$aa = { p -> var s = "Hello " + p + "!";` and Enter, then `s.toUpperCase()` and Enter, then `}` and Enter; then `$aa("bob")` | The prompt waits with `>> ` until the `}`; then `HELLO BOB!`. |
| 2 | `ls \| map { f -> var n = f.name; n.length() }` | The length of the name of each file. |
| 3 | `ls \| map { var n = $_.name; n.substring(n.lastIndexOf(".") + 1) }` | The extension of each file (the whole name when it has no dot): a `$_` block has locals too. |
| 4 | `$l = ["a", "bb"]; $l.stream().map(s -> { var t = s + "x"; return t.length(); }).toList()` | `2` and `3`: a lambda with braces in a Java call is a statement lambda, as in Java. |
| 5 | `$l.stream().map(s -> { s.length() }).toList()` | `1` and `2` (before FR-81: two blocks `{ s.length() }`). |
| 6 | `$seen = new java.util.ArrayList(); $l.forEach(s -> { $seen.add(s); }); $seen` | `a` and `bb` (before FR-81: nothing was added). |
| 7 | `$fact = { n -> var m = n - 1; n <= 1 ? 1L : n * $fact(m) }; $fact(20)` | `2432902008176640000`: each call has its own `m`. |
| 8 | `$suffixer = { s -> var suffix = s; { x -> x + suffix } }; $bang = $suffixer("!"); $ask = $suffixer("?"); $bang("a") + $ask("b")` | `a!b?`: a block made in the body keeps the local after the call. |
| 9 | `$s = "shell"; $b = { p -> var s = "local"; "<$s>" }; $b(1); $s` | `<local>`, then `shell`: `$s` reads the local in the block, and the shell variable does not change. |
| 10 | `$hello = { p -> "Hello " + p }; $c = { p -> var g = $hello; $g(p) }; $c("x")` | `Hello x`: a local that holds a block is called as `$g(…)` (FR-80). |
| 11 | `ls \| map { f -> var c = f.name.charAt(100); c }` | A non-blocking error for each file whose name is shorter than 101 characters, the object skipped (FR-36); the line goes on. |
| 12 | `$b = { p -> var s = p; }` | `syntax: a block ends with an expression, its value: after var s = …; write what the block gives, e.g. s`. |
| 13 | Type `$zz = { p -> var s = "Hello";` and Enter, `s = s + " " + p;` and Enter, `return s.toUpperCase();` and Enter, `}` and Enter; then `$zz("bob")` | `HELLO BOB`: a local is reassigned, as in Java. |
| 14 | `$b = { p -> var s = 0; s = 1; { x -> x + s } }` | `syntax: s is reassigned in this block: as in Java, a block or a lambda inside it cannot use it (position 20); copy it into a local variable that is not reassigned, var t = s, and use t`. |
| 15 | `$b = { p -> var f = { x -> p = x; x }; p }` | `syntax: p belongs to an enclosing block: as in Java, a block or a lambda inside it can read it, not reassign it (position 2); declare a local variable, var t = …` (the position is in the inner block). |
| 16 | `$b = { p -> String s = p; s }` | `syntax: a local variable is declared with var, without a type: var s = … (position 2)`. |
| 17 | `$b = { p -> if (p) 1 }`, then `$b = { p -> for (x : p) 1 }` | `syntax: if is not supported in a block (position 2): write a condition as cond ? a : b, a loop with a stream`, then the same for `for`. |
| 18 | `$b = { p -> var p = 1; p }` | `syntax: variable p is already defined (position 6)`. |
| 19 | `$b = { p -> return 1; 2 }` | `syntax: return gives the value of the block: nothing may follow it (position 12)`. |
| 20 | Type `ls \| map { f -> var label = f.name; label.toU` and Tab, then `ls \| map { f -> var label = f.name; la` and Tab | `toUpperCase()` is proposed, then `label` (described as a local variable). |
| 21 | Type `ls \| map { f -> var s = f.name; (s.length()) + (s) }` without pressing Enter | Nothing in red: `(s)` is an expression on the local, not a command. |
| 22 | With `language=fr`: `$b = { p -> var s = p; }`, then `$b = { p -> while (p) 1 }` | `syntaxe : un bloc se termine par une expression, sa valeur : après var s = …; écrire ce que donne le bloc, ex. s`, then `syntaxe : while n'est pas pris en charge dans un bloc (position 2) : écrire une condition cond ? a : b, une boucle avec un stream`. |

## Notes

- The positions of an error in a block are counted from the start of its body (after `->`), as for any error in a block.
- `if`, `else` and loops are not part of a block: write a condition with `cond ? a : b`, a loop with a stream
  (`$l.stream().filter(…).map(…)`) or a cmdlet (`where`, `map`).
- A lambda that has to return a block writes it between parentheses: `$l.stream().map(s -> ({ s.length() }))`.
