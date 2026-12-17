#!/usr/bin/env bash
# Banc d'essai de la feature 05 (décision 05-D6), dans PowerJ : `$x = ls -r arbre`, avec et sans le FileSystemProvider
# qui suit le répertoire courant. À lancer après bench.sh (qui crée l'arborescence et cwdfs.jar), avec un PowerJ construit :
#
#   bash bench-powerj.sh <dossier des modules de PowerJ et de JLine> [répertoire de travail] [tours]
#
# Chaque tour lance PowerJ une fois sans, une fois avec l'enveloppe (l'ordre s'inverse d'un tour à l'autre) ; dans
# chaque lancement, 5 exécutions de chauffe puis 30 mesurées ; il affiche les médianes du temps écoulé et du temps CPU
# du processus.
set -euo pipefail
modules="$(cd "$1" && pwd)"
work="${2:-${TMPDIR:-/tmp}/powerj-cwdfs-bench}"
rounds="${3:-5}"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
provider=(-cp "$work/cwdfs.jar" -Djava.nio.file.spi.DefaultFileSystemProvider=io.powerj.bench.cwdfs.CwdFileSystemProvider)
launch=(--module-path "$modules" --add-modules java.se,jdk.unsupported,jdk.management,io.powerj.cmdlets,io.powerj.text
  --enable-native-access=org.jline.terminal.ffm,org.jline.nativ,io.powerj.core,io.powerj.fs -m io.powerj.shell/io.powerj.shell.Main)
one='$c0 = ManagementFactory.getOperatingSystemMXBean().getProcessCpuTime(); $t0 = System.nanoTime(); $x = ls -r arbre; "%d %d %d".formatted(((System.nanoTime() - $t0) / 1000000), ((ManagementFactory.getOperatingSystemMXBean().getProcessCpuTime() - $c0) / 1000000), $x.size())'
line='import java.lang.management.*'
for _ in $(seq 1 35); do line="$line; $one"; done

cd "$work"
for round in $(seq 1 "$rounds"); do
  order="sans avec"; [ $((round % 2)) -eq 0 ] && order="avec sans"
  for mode in $order; do
    options=(); [ "$mode" = avec ] && options=("${provider[@]}")
    "$java" "${options[@]}" "${launch[@]}" -c "$line" | tail -n 30 | awk -v r="$round" -v m="$mode" '
      { wall[NR] = $1; cpu[NR] = $2; n = NR; count = $3 }
      function median(a, n,   i, j, t) {
        for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) if (a[j] < a[i]) { t = a[i]; a[i] = a[j]; a[j] = t }
        return n % 2 ? a[(n + 1) / 2] : (a[n / 2] + a[n / 2 + 1]) / 2
      }
      END { printf "tour %d, %s : ls -r %d ms, CPU du processus %d ms (%d entrées)\n", r, m, median(wall, n), median(cpu, n), count }'
  done
done
