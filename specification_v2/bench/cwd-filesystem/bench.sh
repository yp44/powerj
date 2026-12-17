#!/usr/bin/env bash
# Banc d'essai de la feature 05 (décision 05-D6), côté Java : Files.walk et un parcours qui lit les attributes, avec et
# sans le FileSystemProvider qui suit le répertoire courant. Linux et macOS ; JDK 25 dans JAVA_HOME ou le PATH.
#
#   bash bench.sh [répertoire de travail] [tours]
#
# Crée l'arborescence de 100 000 fichiers au premier lancement, puis alterne les lancements sans et avec l'enveloppe,
# pour un chemin relatif et un chemin absolu (l'ordre sans/avec s'inverse d'un tour à l'autre). Chaque lancement :
# 5 exécutions de chauffe, 30 mesurées ; il affiche les médianes.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
work="${1:-${TMPDIR:-/tmp}/powerj-cwdfs-bench}"
rounds="${2:-5}"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
jar="${JAVA_HOME:+$JAVA_HOME/bin/}jar"
provider="-Djava.nio.file.spi.DefaultFileSystemProvider=io.powerj.bench.cwdfs.CwdFileSystemProvider"

mkdir -p "$work/classes"
"$javac" -d "$work/classes" $(find "$here/src" -name '*.java')
"$jar" --create --file "$work/cwdfs.jar" -C "$work/classes" .
cd "$work"
[ -d arbre ] || "$java" -cp cwdfs.jar io.powerj.bench.cwdfs.WalkBench create arbre

"$java" -version 2>&1 | head -1
uname -sm
for round in $(seq 1 "$rounds"); do
  for kind in relatif absolu; do
    target=arbre; [ "$kind" = absolu ] && target="$work/arbre"
    order="sans avec"; [ $((round % 2)) -eq 0 ] && order="avec sans"
    for mode in $order; do
      options=(); [ "$mode" = avec ] && options=("$provider")
      line=$("$java" -cp cwdfs.jar "${options[@]}" io.powerj.bench.cwdfs.WalkBench run "$target" 5 30 | grep median)
      echo "tour $round, $kind, $mode : ${line#median: }"
    done
  done
done
