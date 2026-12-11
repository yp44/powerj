# Acceptance test — Mini-iteration 35: `sink`

**Goal:** check that `sink` reads every object it receives and emits nothing (FR-84): the stages before it run to the
end and their side effects happen, their errors are still reported, a line succeeds or fails as it would without it, and
in a subshell `$( … )` the objects it swallows are not part of the value.

Messages are shown in the system language; set `language=en` in config.properties (or `POWERJ_LANG=en`) to get the English texts
quoted here.

## Getting the deliverables

As in the previous steps: **Actions** tab, latest run of the **CI** workflow, artifact of your platform (installer or portable).

## Preparation

An empty folder. On Windows, `sh -c "echo out"` is written `cmd /c echo out`.

## Scenario

| # | Action | Expected result |
|---|---|---|
| 1 | `touch a.txt b.txt` | The `FileEntry` of `a.txt` and of `b.txt`: what `sink` is meant to hide. |
| 2 | `touch c.txt d.txt \| sink`, then `ls` | Nothing, then a listing that holds `c.txt` and `d.txt`: the files were created. |
| 3 | `$v = $(touch e.txt; ls --filter e.txt \| map { $_.name }); $v.size()` | `2`: without `sink`, the value holds the `FileEntry` that `touch` emitted, then `e.txt`. |
| 4 | `$v = $(touch f.txt \| sink; ls --filter f.txt \| map { $_.name }); $v` | `f.txt` alone (one value, not a list). |
| 5 | `List.of(1, 2, 3) \| sink` | Nothing. |
| 6 | `sink` (alone) | Nothing; the prompt comes back at once. |
| 7 | `ls -r \| sink` in a large tree, then `ls -r \| first 0` | Nothing for both; the first takes as long as `ls -r \| count` (the walk goes to its end), the second answers at once (`first 0` stops it). |
| 8 | `touch g.txt \| sink && "ok"` | `ok`. |
| 9 | `ls missing \| sink` | `ls: not found: missing`: the error is not swallowed. |
| 10 | `ls missing \| sink && "ok"` | The error, then `ok`: a non-blocking error does not make the line fail. |
| 11 | `ls --nope \| sink \|\| "failed"` | `ls: unknown option --nope`, then `failed`. |
| 12 | `sh -c "echo out" \| sink` | Nothing: the lines of a native command are swallowed too. |
| 13 | `sh -c "echo out >&2" \| sink` | `out`: the error output of a native command is not swallowed. |
| 14 | Type `List.of(1, 2) \| sink` without Enter, in preview mode (Alt+V) | The preview runs and shows nothing. |
| 15 | `help sink` | Its help, category `Filters`, with the examples. |
| 16 | `POWERJ_LANG=fr`, then `help sink` | `Lit tous les objets du pipeline et n'émet rien`. |

## Known limitations

- A native command that fails before `sink` does not make the line fail (`sh -c "exit 3" | sink || "failed"` prints
  nothing), as with any cmdlet at the end of the line (`sh -c "exit 3" | count`).
- `sink` swallows the objects of the pipeline: a native command that is the last stage of a line writes to the
  terminal, and a redirection (`> /dev/null`) is still the way to throw that text away.
