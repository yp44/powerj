#!/usr/bin/env bash
# Banc d'essai de la feature 05 (décision 05-D6), côté Java : Files.walk et un parcours qui lit les attributes, avec et
# sans le FileSystemProvider qui suit le répertoire courant. Linux et macOS ; JDK 25 dans JAVA_HOME ou le PATH.
#
#   bash bench.sh [répertoire de travail] [tours]
#
# Crée l'arborescence de 100 000 fichiers au premier lancement, puis alterne les lancements sans et avec l'enveloppe,
# pour un chemin relatif et un chemin absolu (l'ordre sans/avec s'inverse d'un tour à l'autre). Chaque lancement :
# 5 exécutions de chauffe, 30 mesurées, dont il affiche les médianes ; à la fin, le résumé de tous les tours.
set -euo pipefail
rounds="${2:-5}"
source "$(dirname "$0")/common.sh" "${1:-}"
results="$work/bench-$(date +%Y%m%d-%H%M%S).tsv"

for round in $(seq 1 "$rounds"); do
  for kind in relatif absolu; do
    target=arbre; [ "$kind" = absolu ] && target="$work/arbre"
    order="sans avec"; [ $((round % 2)) -eq 0 ] && order="avec sans"
    for mode in $order; do
      options=(-cp cwdfs.jar); [ "$mode" = avec ] && options=("${provider[@]}")
      line=$("$java" "${options[@]}" io.powerj.bench.cwdfs.WalkBench run "$target" 5 30 | grep median)
      echo "tour $round, $kind, $mode : ${line#median: }"
      # « median: 328.1 ms, CPU 317.6 ms, 58.9 MB allocated (…) »
      echo "$line" | awk -v k="$kind" -v m="$mode" -v r="$round" '{
        gsub(",", "")
        printf "%s, temps écoulé (ms)\t%s\t%s\t%s\n", k, m, r, $2
        printf "%s, CPU du thread (ms)\t%s\t%s\t%s\n", k, m, r, $5
        printf "%s, mémoire allouée (Mo)\t%s\t%s\t%s\n", k, m, r, $7 }' >> "$results"
    done
  done
done

echo
echo "Résumé ($results) :"
summarize "$results"
