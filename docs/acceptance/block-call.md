# Acceptance test — Mini-iteration 31: calling a block held by a variable

**Goal:** check that `$f(a, b)` calls the block held by `$f`, as `$f.invoke(a, b)` does (FR-80): at the start of a line, in a
block, in the arguments of a Java call and as the argument of a command; that only a block can be called so; and that a string
and a call written with a blank are unchanged.

Messages are shown in the system language; set `language=en` in config.properties (or `POWERJ_LANG=en`) to get the English texts
quoted here.

## Getting the deliverables

As in the previous steps: **Actions** tab, latest run of the **CI** workflow, artifact of your platform (installer or portable).

## Scenario

| # | Action | Expected result |
|---|---|---|
| 1 | `$hello = { p -> "Hello " + p }`, then `$hello("Peter")` | `Hello Peter`. |
| 2 | `$add = { (a, b) -> a + b }`, then `$add(1, 2)`, then `$add($add(1, 2), 3)` | `3`, then `6`. |
| 3 | `$now = { () -> "x" }; $now()` | `x`. |
| 4 | `$c = String::concat; $c("a", "b")` | `ab`. |
| 5 | `$apply = { (f, x) -> f.invoke(x) }; $apply(s -> s.toUpperCase(), "abc")` | `ABC`: a lambda without braces is an argument, as in a Java call. |
| 6 | `$hello("Peter").length()`, then `$r = $hello("Peter"); $r` | `11`, then `Hello Peter`. |
| 7 | `ls \| map { f -> $hello(f.name) }` | `Hello <name>` for each file of the folder. |
| 8 | Linux and macOS: `^printf "[%s]" $hello("Peter")`; Windows: `cmd /c echo $hi("Peter")` after `$hi = { p -> "Hi" + p }` | `[Hello Peter]`: **one** argument, the value of the call. On Windows: `HiPeter` (with `$hello`, `cmd` shows the quotes that Java puts around an argument holding a blank: `"Hello Peter"`). |
| 9 | Linux and macOS: `^printf "[%s]" $hello ("Peter")`; Windows: `cmd /c echo $hi ("Peter")` | With a blank, two arguments, as before: `[<the block>][Peter]` (Windows: the text of the block, then `Peter`). |
| 10 | `"$hello(1)"` | The text of the block followed by `(1)`: nothing changes in a string. `"$($hello(1))"` gives `Hello 1`. |
| 11 | `$add(1)` | `the lambda { (a, b) -> a + b } declares 2 parameters, 1 received`. |
| 12 | `$x = "abc"; $x(1)` | `$x does not hold a block (String "abc"): it cannot be called with (…); call a method of a Java object by its name, e.g. $x.apply(…)`. |
| 13 | `$f = java.util.function.Function.identity(); $f(1)`, then `$f.apply(1)` | The same error for `$f`, then `1`. |
| 14 | `$hello(1)(2)` | `only a variable can be called with (…) (position 10): write $f(…).invoke(…)`. |
| 15 | Type `$apply(s -> s.length(), "abc")` without pressing Enter | The line is colored as a Java call: `$apply` as a variable, the string in yellow; nothing in red. |
| 16 | `$t = { (a, b, c) -> c }; $t(1, 2, [3, 4])`, then `$t(1, 2, null)`, then `$t.invoke(1, 2, [3, 4])` | `3` and `4` (the list is the third argument, as given), then nothing (`null`), then `3` and `4` again: `.invoke(…)` gives the same. |
| 17 | `$u = UUID::randomUUID; $u()`, then `$l = List.of(1, 2); $s = $l::size; $s()` | A new UUID, then `2`: a method reference without arguments receives none. |
| 18 | `$fact = { n -> n <= 1 ? 1L : n * $fact(n - 1) }; $fact(20)`, then `$fact(100000)` | `2432902008176640000`, then `recursion too deep`. |
| 19 | `$var = { p -> "Hello " + p }; $var()`, then `$var(null)` | `the lambda { p -> "Hello " + p } declares 1 parameter, 0 received`: no argument written, none given. Then `Hello null`. |
| 20 | `$fact = { n -> n <= 1 ? 1L : n * $fact(n - 1) }`, then `ls \| map { f -> $fact(100000) } \| count` | `map: recursion too deep (object skipped: …)` for each file, then `0`; nothing in the log (`~/.powerj/logs`). |
| 21 | `$t = { (a, b, c) -> c }; [$t]*.invoke(1, 2, [3, 4])`, then `$r = $t::invoke; $r(1, 2, [3, 4])` | `3` and `4` both times: the same call as `$t(…)`. |
| 22 | `$l = List.of("a"); List.of("a", "b") \| join --right $l::stream -k { $_ } \| count`, then the same with `--right { () -> List.of("b") }` | `1` both times: a side without parameters is called without an object. |
| 23 | With `language=fr`: `$f = { p -> p }; $f()`, then `$n = { () -> 1 }; $n(1, 2)` | `la lambda { p -> p } déclare 1 paramètre, 0 reçu`, then `la lambda { () -> 1 } ne déclare aucun paramètre, 2 reçus`. |

## Notes

- The `(` is written right after the name: `$f (1)` is not a call.
- A lambda parameter is called with its `$`: `$apply = { (g, x) -> $g(x) }; $apply({ $_ * 2 }, 3)` gives `6`. Without the `$`, `g(x)` is a syntax error: write `g.invoke(x)`.
- `($f)(1)` is not a call: in a block it is a syntax error; as the argument of a command, it is two arguments, as before.
