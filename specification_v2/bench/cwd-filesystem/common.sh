# Préparation commune à bench.sh et bench-powerj.sh (lu avec `source`) : outils du JDK, répertoire de travail,
# cwdfs.jar compilé depuis src, l'arborescence de 100 000 fichiers au premier lancement, et summarize.
#
# Entrée : $1, le répertoire de travail (par défaut $TMPDIR/powerj-cwdfs-bench, sur un disque local).
# Sortie : here, work, java, provider (les options qui installent l'enveloppe) ; le répertoire courant est $work.
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="${1:-${TMPDIR:-/tmp}/powerj-cwdfs-bench}"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
jar="${JAVA_HOME:+$JAVA_HOME/bin/}jar"

mkdir -p "$work"
work="$(cd "$work" && pwd)"
rm -rf "$work/classes"
"$javac" -d "$work/classes" $(find "$here/src" -name '*.java')
"$jar" --create --file "$work/cwdfs.jar" -C "$work/classes" .
cd "$work"
[ -d arbre ] || "$java" -cp cwdfs.jar io.powerj.bench.cwdfs.WalkBench create arbre

# NAME_CACHE=false : l'enveloppe ne garde pas le nom de chaque Path (la comparaison équitable, voir README.md).
provider=(-cp "$work/cwdfs.jar"
  -Djava.nio.file.spi.DefaultFileSystemProvider=io.powerj.bench.cwdfs.CwdFileSystemProvider
  "-Dio.powerj.bench.cwdfs.nameCache=${NAME_CACHE:-true}")

"$java" -version 2>&1 | head -1
uname -srm
echo "cache du nom dans l'enveloppe : ${NAME_CACHE:-true}"

# Lit des lignes « mesure<TAB>sans|avec<TAB>tour<TAB>valeur » et affiche, pour chaque mesure, les moyennes sans et
# avec l'enveloppe sur les tours, l'écart, et son intervalle de confiance à 95 % (écart tour par tour, loi de Student).
summarize() {
  awk -F '\t' '
    BEGIN { split("12.71 4.30 3.18 2.78 2.57 2.45 2.36 2.31 2.26 2.23 2.20 2.18 2.16 2.14 2.13 2.12 2.11 2.10 2.09 2.09 2.08 2.07 2.07 2.06 2.06 2.06 2.05 2.05 2.05 2.04", t, " ") }
    {
      if (!($1 in known)) { known[$1] = 1; keys[++nk] = $1 }
      value[$1, $2, $3] = $4
      if (!(($1, $3) in seen)) { seen[$1, $3] = 1; round[$1, ++nr[$1]] = $3 }
    }
    END {
      for (k = 1; k <= nk; k++) {
        key = keys[k]; n = 0; ss = 0; sa = 0; sd = 0; sd2 = 0
        for (i = 1; i <= nr[key]; i++) {
          r = round[key, i]
          if (!((key, "sans", r) in value) || !((key, "avec", r) in value)) continue
          s = value[key, "sans", r]; a = value[key, "avec", r]; d = a - s
          n++; ss += s; sa += a; sd += d; sd2 += d * d
        }
        if (n == 0) continue
        ms = ss / n; ma = sa / n; md = sd / n
        printf "%s : sans %.1f, avec %.1f, écart %+.1f %%", key, ms, ma, 100 * md / ms
        if (n > 1) {
          var = (sd2 - n * md * md) / (n - 1); if (var < 0) var = 0
          q = n - 1 <= 30 ? t[n - 1] : (n - 1 <= 40 ? 2.02 : 2.00)
          h = q * sqrt(var / n)
          printf " (intervalle à 95 %% : %+.1f à %+.1f %%)", 100 * (md - h) / ms, 100 * (md + h) / ms
        }
        printf ", %d tour%s\n", n, (n > 1 ? "s" : "")
      }
    }' "$@"
}
