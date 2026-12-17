# Banc d'essai de 05-D6 : les chemins relatifs de Java suivent `cd`

La décision 05-D6 ([fiche 05](../../05-repertoire-courant.md), 3.4 et 3.6) n'est prise que si un `FileSystemProvider`
par défaut qui fait partir les chemins relatifs de `$cwd` coûte au plus 5 % sur `ls -r` (100 000 fichiers). Ce dossier
contient le prototype de cette enveloppe et les scripts qui la mesurent.

Ce n'est pas du code de PowerJ : rien ici n'est construit par Maven.

## Contenu

| Fichier | Rôle |
| --- | --- |
| `src/io/powerj/bench/cwdfs/CwdFileSystemProvider.java` | Le prototype : enveloppe le provider de la plateforme ; `CwdFileSystemProvider.changeDirectory(…)` joue le rôle de `cd`. |
| `src/io/powerj/bench/cwdfs/WalkBench.java` | `create <dir>` crée l'arborescence ; `run <dir> [chauffe] [mesures]` mesure un parcours en Java ; `check` montre le comportement. |
| `bench.sh` | Banc côté Java : `Files.walk(…).count()` puis un `walkFileTree` qui lit les attributes. |
| `bench-powerj.sh` | Banc dans PowerJ : `$x = ls -r arbre`. |
| `common.sh` | Commun aux deux scripts : compile `cwdfs.jar`, crée l'arborescence, calcule le résumé. |

## Le prototype

- Lancé avec `-Djava.nio.file.spi.DefaultFileSystemProvider=io.powerj.bench.cwdfs.CwdFileSystemProvider`, le JDK le
  charge avec le class loader système et lui passe le provider de la plateforme, qu'il enveloppe.
- `Path.of("x")` reste relatif : il s'affiche `x`, `resolve` et `relativize` ne changent pas.
- Chaque opération sur un fichier (lecture, attributes, parcours d'un dossier…) passe au provider de la plateforme le
  chemin résolu contre le répertoire courant, `currentDirectory.resolve(x)`. Ce chemin résolu est gardé dans le `Path`
  tant que le répertoire ne change pas (un numéro de version change à chaque `changeDirectory`).
- Les entrées d'un dossier parcouru par un chemin relatif sont relatives elles aussi (`arbre/d1/f1`), mais elles ne
  calculent leur forme relative que si on la demande : le parcours utilise directement le chemin absolu.
- Il garde aussi le nom (`getFileName()`) de chaque `Path`, que `ls` demande à chaque comparaison quand il trie ; ce
  cache rend `ls -r` plus rapide qu'avec le provider de la plateforme, qui n'en a pas. La comparaison équitable se
  fait sans lui : `-Dio.powerj.bench.cwdfs.nameCache=false`, ou `NAME_CACHE=false` devant les scripts.
- Pas de lambda dans ce code : le provider par défaut est chargé pendant le démarrage de la JVM, avant que les lambdas
  soient utilisables.
- Non essayés : un zip ouvert comme `FileSystem`, le `WatchService`, et sous Windows le cache des attributes lus
  pendant le parcours d'un dossier (`BasicFileAttributesHolder`), que l'enveloppe perd sans doute.

## Lancer les mesures

Il faut un JDK 25 (dans `JAVA_HOME` ou le `PATH`), Linux ou macOS (sous Windows, Git Bash n'a pas été essayé), et
environ 500 Mo libres pour l'arborescence : 1 000 dossiers de 100 fichiers de 1 Ko, créés au premier lancement. Le
répertoire de travail est `$TMPDIR/powerj-cwdfs-bench` par défaut ; il doit être sur un disque local. Les commandes se
lancent depuis la racine du dépôt.

Dans PowerJ, la mesure qui décide (15 tours par défaut ; ici, 30 tours prennent une dizaine de minutes) ; le script
construit PowerJ s'il ne l'est pas, et réunit ses modules et ceux de JLine dans `<travail>/mods` :

```bash
NAME_CACHE=false bash specification_v2/bench/cwd-filesystem/bench-powerj.sh /chemin/du/travail 30
```

Côté Java seul :

```bash
NAME_CACHE=false bash specification_v2/bench/cwd-filesystem/bench.sh /chemin/du/travail 10
```

- Chaque tour lance la JVM sans, puis avec l'enveloppe ; l'ordre s'inverse d'un tour à l'autre.
- Chaque lancement fait 5 exécutions de chauffe et 30 mesurées, et en affiche les médianes : pour `bench-powerj.sh`,
  le temps écoulé de `$x = ls -r arbre` et le temps CPU du processus (tous ses threads, JIT et GC compris) ; pour
  `bench.sh`, le temps écoulé, le temps CPU du thread et la mémoire allouée, pour `arbre` (relatif) et pour son chemin
  absolu.
- À la fin, le résumé donne pour chaque mesure les moyennes sans et avec, l'écart, et son intervalle de confiance à
  95 % (calculé sur l'écart de chaque tour). Les valeurs de chaque tour restent dans `<travail>/bench-….tsv`.
- Sans `NAME_CACHE=false`, l'enveloppe garde le nom de chaque `Path` (voir plus haut).

Le temps varie d'un lancement de la JVM à l'autre, souvent plus que l'écart cherché : une machine au repos et branchée
sur secteur donne un intervalle plus étroit, et il faut assez de tours pour que l'intervalle dise de quel côté de 5 %
on est.

## Résultats sous Linux

Le 2026-12-17, sur une VM partagée à 4 vCPU (Linux 6.18, OpenJDK 25.0.5), PowerJ v1 (92b04f6), répertoire de
travail à 6 niveaux sous la racine :

| Mesure | Sans | Avec | Écart (intervalle à 95 %) |
| --- | --- | --- | --- |
| `ls -r`, temps écoulé, `NAME_CACHE=false`, 30 tours | 226 ms | 246 ms | **+9 %** (+5 à +13 %) |
| idem, CPU du processus | 251 ms | 269 ms | +7 % (+3 à +12 %) |
| `ls -r`, temps écoulé, avec le cache du nom, 40 tours | 233 ms | 225 ms | −3 % (−6 à −1 %) |
| idem, CPU du processus | 263 ms | 297 ms | +13 % (+8 à +18 %) |
| Parcours Java, `arbre` relatif, temps écoulé, 10 tours | 275 ms | 315 ms | +15 % (+11 à +18 %) |
| idem, chemin absolu | 304 ms | 311 ms | +2 % (0 à +5 %) |
| Mémoire allouée par le parcours Java, relatif / absolu | 59 / 69 Mo | 77 / 77 Mo | +31 % / +12 % |

- Sans l'enveloppe, le système résout un chemin relatif à partir du répertoire courant du processus : le parcours de
  `arbre` prend 10 % de moins que celui de son chemin absolu (275 ms contre 304), sans doute parce que le noyau a
  moins de dossiers à traverser pour chaque fichier. La JVM ne peut pas changer le répertoire courant du processus :
  l'enveloppe donne donc toujours au système un chemin absolu, et perd cet avantage. C'est l'essentiel de l'écart ; le
  coût propre de l'enveloppe se voit sur le chemin absolu : +2 %. L'écart dépend donc de la profondeur du répertoire
  courant : il devrait être plus petit dans un répertoire proche de la racine.
- Avec le cache du nom, `ls -r` va plus vite (son tri demande le nom à chaque comparaison) et alloue moitié moins
  (77 Mo au lieu de 144), mais le CPU augmente : les 101 000 `Path` gardés dans `$x` sont plus lourds, et le GC
  travaille plus (pauses de 14 à 20 ms par `ls -r`). PowerJ peut obtenir ce gain sans enveloppe, en calculant une
  seule fois la clé de tri de chaque entrée : la comparaison équitable est celle sans le cache.
- Non mesurés : Windows, où l'enveloppe perd sans doute aussi le cache des attributes lus pendant le parcours d'un
  dossier, et macOS.
