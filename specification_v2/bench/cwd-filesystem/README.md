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
  cache rend `ls -r` plus rapide qu'avec le provider de la plateforme. La fiche 05 donne aussi la mesure sans ce cache,
  la seule équitable : il suffit de remplacer le corps de `getFileName()` par `return wrap(platform().getFileName());`.
- Pas de lambda dans ce code : le provider par défaut est chargé pendant le démarrage de la JVM, avant que les lambdas
  soient utilisables.
- Non essayés : un zip ouvert comme `FileSystem`, le `WatchService`, et sous Windows le cache des attributes lus
  pendant le parcours d'un dossier (`BasicFileAttributesHolder`), que l'enveloppe perd sans doute.

## Lancer les mesures

Il faut un JDK 25 (dans `JAVA_HOME` ou le `PATH`) et environ 500 Mo libres pour l'arborescence (1 000 dossiers de
100 fichiers de 1 Ko). Le répertoire de travail est `$TMPDIR/powerj-cwdfs-bench` par défaut ; il doit être sur un
disque local.

Côté Java (Linux, macOS ; sous Windows, Git Bash, non essayé) :

```bash
bash specification_v2/bench/cwd-filesystem/bench.sh /chemin/du/travail 5
```

Le premier lancement crée l'arborescence et `cwdfs.jar`. Chaque tour lance la JVM sans, puis avec l'enveloppe (l'ordre
s'inverse d'un tour à l'autre), pour `arbre` (relatif) puis pour son chemin absolu ; chaque lancement fait 5
exécutions de chauffe et 30 mesurées, et affiche les médianes du temps écoulé, du temps CPU du thread et de la mémoire
allouée.

Dans PowerJ, après `bench.sh` : construire PowerJ, réunir ses modules et ceux de JLine dans un dossier, puis lancer
le script avec ce dossier.

```bash
./mvnw -q -DskipTests -DskipFx package
```

```bash
mkdir -p /chemin/du/travail/mods && cp powerj-{api,core,shell,cmdlets,fs,text}/target/*.jar ~/.m2/repository/org/jline/jline-{reader,terminal,terminal-ffm,native}/4.7.0/*-4.7.0.jar /chemin/du/travail/mods/
```

```bash
bash specification_v2/bench/cwd-filesystem/bench-powerj.sh /chemin/du/travail/mods /chemin/du/travail 15
```

Chaque tour lance PowerJ sans, puis avec l'enveloppe (ordre inversé d'un tour à l'autre) ; chaque lancement exécute
35 fois `$x = ls -r arbre` et garde les 30 dernières ; il affiche les médianes du temps écoulé et du temps CPU du
processus (tous ses threads, JIT et GC compris).

Une machine au repos et branchée sur secteur donne des écarts plus nets : sur une machine partagée, la variation d'un
lancement de la JVM à l'autre dépasse l'écart mesuré. Les résultats obtenus sont dans la fiche 05, section 3.6.
