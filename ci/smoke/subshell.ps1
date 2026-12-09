# The subshell $( … ) (FR-83), as subshell.sh: its cd, env --set and variables stay inside, its value is what its
# statements emit, exit ends it and not the shell, and its own exit handler runs at its end.
. "$PSScriptRoot/common.ps1"

smoke subshell {
    New-Item -ItemType Directory -Path "$WORK\sub" | Out-Null
    Push-Location $WORK
    try {
        $out = & $PJ -c '$a = "a.txt"; $b = $(cd sub; touch $a; $a = "b.txt"; touch $a; env --set PJ_SUB 1; ls --filter "*.txt" | map { $_.name }); "b=" + $b.size() + " " + $b[2] + " " + $b[3]; "a=" + $a; "pwd=" + $pwd.fileName; "env=" + (env | where { $_.name == "PJ_SUB" } | count)' 2>&1
        $out += & $PJ -c '$(^cmd /c exit 3) || "failed " + $exit; $(exit 4); "still here " + $?; $(on-event exit { e -> "bye " + e.exitCode } --name b; "x")' 2>&1
    } finally {
        Pop-Location
    }
    $out
    foreach ($line in 'b=4 a.txt b.txt', 'a=a.txt', "pwd=$(Split-Path -Leaf $WORK)", 'env=0', 'failed 3', 'still here false', 'bye 0', 'x') {
        if ($out -notcontains $line) { throw "missing in the output: $line" }
    }
    if (Test-Path -LiteralPath "$WORK\a.txt") { throw 'touch ran in the directory of the shell' }
}
