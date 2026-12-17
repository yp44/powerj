#!/usr/bin/env bash
# Banc d'essai de la feature 05 (décision 05-D6), dans PowerJ : `$x = ls -r arbre`, avec et sans le FileSystemProvider
# qui suit le répertoire courant. Linux et macOS ; JDK 25 dans JAVA_HOME ou le PATH.
#
#   bash bench-powerj.sh [répertoire de travail] [tours]
#
# Construit PowerJ (le dépôt qui contient ce script) s'il ne l'est pas, réunit ses modules et ceux de JLine dans
# $work/mods. Chaque tour lance PowerJ une fois sans, une fois avec l'enveloppe (l'ordre s'inverse d'un tour à
# l'autre) ; dans chaque lancement, 5 exécutions de chauffe puis 30 mesurées, dont il affiche les médianes du temps
# écoulé et du temps CPU du processus (tous ses threads, JIT et GC compris) ; à la fin, le résumé de tous les tours.
set -euo pipefail
rounds="${2:-15}"
source "$(dirname "$0")/common.sh" "${1:-}"
root="$(cd "$here/../../.." && pwd)"
results="$work/bench-powerj-$(date +%Y%m%d-%H%M%S).tsv"

modules=(powerj-api powerj-core powerj-shell powerj-cmdlets powerj-fs powerj-text)
built() { ls "$root/$1/target/$1-"*.jar 2>/dev/null | grep -v -e sources -e javadoc -e tests | head -1; }
for m in "${modules[@]}"; do
  if [ -z "$(built "$m")" ]; then
    echo "construction de PowerJ…"
    (cd "$root" && ./mvnw -q -DskipTests -DskipFx -Dspotless.check.skip=true package)
    break
  fi
done
jline="$(sed -n 's:.*<jline.version>\(.*\)</jline.version>.*:\1:p' "$root/pom.xml")"
repository="${MAVEN_REPO:-$HOME/.m2/repository}"
rm -rf mods && mkdir mods
for m in "${modules[@]}"; do cp "$(built "$m")" mods/; done
for j in jline-reader jline-terminal jline-terminal-ffm jline-native; do
  cp "$repository/org/jline/$j/$jline/$j-$jline.jar" mods/
done

launch=(--module-path mods --add-modules java.se,jdk.unsupported,jdk.management,io.powerj.cmdlets,io.powerj.text
  --enable-native-access=org.jline.terminal.ffm,org.jline.nativ,io.powerj.core,io.powerj.fs -m io.powerj.shell/io.powerj.shell.Main)
one='$c0 = ManagementFactory.getOperatingSystemMXBean().getProcessCpuTime(); $t0 = System.nanoTime(); $x = ls -r arbre; "%d %d %d".formatted(((System.nanoTime() - $t0) / 1000000), ((ManagementFactory.getOperatingSystemMXBean().getProcessCpuTime() - $c0) / 1000000), $x.size())'
line='import java.lang.management.*'
for _ in $(seq 1 35); do line="$line; $one"; done

for round in $(seq 1 "$rounds"); do
  order="sans avec"; [ $((round % 2)) -eq 0 ] && order="avec sans"
  for mode in $order; do
    options=(); [ "$mode" = avec ] && options=("${provider[@]}")
    "$java" "${options[@]}" "${launch[@]}" -c "$line" | tail -n 30 | awk -v r="$round" -v m="$mode" -v out="$results" '
      { wall[NR] = $1; cpu[NR] = $2; n = NR; count = $3 }
      function median(a, n,   i, j, t) {
        for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) if (a[j] < a[i]) { t = a[i]; a[i] = a[j]; a[j] = t }
        return n % 2 ? a[(n + 1) / 2] : (a[n / 2] + a[n / 2 + 1]) / 2
      }
      END {
        w = median(wall, n); c = median(cpu, n)
        printf "tour %d, %s : ls -r %d ms, CPU du processus %d ms (%d entrées)\n", r, m, w, c, count
        printf "ls -r, temps écoulé (ms)\t%s\t%d\t%s\n", m, r, w >> out
        printf "ls -r, CPU du processus (ms)\t%s\t%d\t%s\n", m, r, c >> out
      }'
  done
done

echo
echo "Résumé ($results) :"
summarize "$results"
