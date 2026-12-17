# 05 — Répertoire courant : `cd`, `pwd`, `$cwd`

| | |
|---|---|
| **Statut** | 🔄 Évolue |
| **Référence v1** | FR-04b (et FR-62 pour `~`, FR-82 pour les handlers `cd`, FR-83 pour le sous-shell) |
| **Code v1** | `powerj-core` : `Builtins.cd`, `Builtins.pwd`, `Session.changeDirectory` (handlers `cd`), `SessionState.changeDirectory` (résolution, vérifications), `AutomaticVariable.PWD`, `java.JavaInvoker` (conversion d'une string en `Path` ou `File`) |

## 1. Fonctionnement en v1

Principe : **le répertoire courant appartient au shell**, pas à la JVM. Java ne sait pas changer le répertoire de
travail de son processus : PowerJ garde le sien dans la session et le donne à ce qui sait l'utiliser.

### 1.1 Les commandes

| Commande | Effet |
|---|---|
| `cd <chemin>` | Change de répertoire : chemin absolu, relatif, `..`, `~` (feature 06), lecteur `D:` sous Windows. |
| `cd` | Va dans le dossier personnel, comme `cd ~`. |
| `cd -` | Revient au répertoire précédent ; n'affiche rien. |
| `pwd` | Renvoie le répertoire courant, un objet `Path`. |
| `$pwd` | Variable automatique : le même `Path`. |

- `cd` et `pwd` sont des commandes internes, pas des cmdlets. Le chemin de `cd` peut être une string ou un objet
  (`cd $proj`, où `$proj` est un `Path`).
- Le chemin est résolu par rapport au répertoire courant, rendu absolu et normalisé (`..` et `.` retirés), **sans
  résoudre les liens symboliques** : après `cd lien`, `$pwd` montre `…/lien`, et `cd ..` revient au parent du lien,
  comme `cd` (logique) de bash.
- `cd D:` va à la racine `D:\` (cmd.exe, lui, se souvient d'un répertoire courant par lecteur).
- La casse tapée est gardée : sous Windows, `cd c:\users` donne `c:\users` dans le prompt, pas `C:\Users`.
- Erreurs, le répertoire ne changeant pas : `cd: directory not found: x`, `cd: not a directory: x`,
  `cd: no previous directory` (pour `cd -` au démarrage), `cd: invalid path: x`, `cd: only one argument expected` ;
  `pwd: no arguments expected`.
- `cd` vers le répertoire courant ne déclenche pas les handlers `cd`, mais le répertoire précédent devient le courant.
- `$pwd = "hello"` ne donne pas d'erreur : l'affectation crée une variable de l'utilisateur, que la variable automatique
  cache ; `$pwd` vaut toujours le répertoire courant. L'affectation est ignorée sans le dire.

### 1.2 Qui suit le répertoire courant

| Utilisateur | Suit `cd` ? |
|---|---|
| Les cmdlets (`ls x`, `cat notes.txt`, `rm build`) | Oui : leurs chemins relatifs partent du répertoire courant. |
| Les commandes natives (`git status`, `mvn package`) | Oui : elles démarrent dans le répertoire courant (`ProcessBuilder.directory`). |
| Les redirections (`> out.txt`) | Oui. |
| Les handlers `cd` (feature 10) | Ils tournent juste après le changement, avant l'instruction suivante de la ligne. |
| Le prompt (feature 01) | Oui. |
| **Les appels Java** (`Path.of("x")`, `Files.readString(…)`, `new File("x")`, une string convertie en `Path`) | **Non** : un chemin relatif part du répertoire où `powerj` a démarré (le répertoire de la JVM). |

Le dernier point est un piège. Si `powerj` a démarré dans `~` :

```text
[normal] ~> cd dev/projet
[normal] ~/dev/projet> Files.readString(Path.of("notes.txt"))
```

lit `~/notes.txt`, pas `~/dev/projet/notes.txt`. Il faut écrire `Files.readString($pwd.resolve("notes.txt"))`. La
spécification v1 le dit pour le sous-shell (FR-83) ; FR-04b laisse croire le contraire (« base for relative paths of
… Java calls going through PowerJ ») : seule la conversion d'une string en `Path` passe par PowerJ, et elle produit un
chemin relatif, résolu ensuite par la JVM.

### 1.3 Ce que les commandes natives voient

Le répertoire de travail du processus lancé est le bon. Mais PowerJ ne met pas à jour les variables d'environnement
`PWD` et `OLDPWD`. Sous Linux et macOS, le shell qui a lancé `powerj` (bash, zsh) lui a transmis `PWD`, le répertoire
où il se trouvait à ce moment ; PowerJ transmet cette valeur, figée, à tous les programmes qu'il lance. Après
`cd dev/projet`, `make` démarre bien dans `~/dev/projet`, mais avec `PWD=/home/yves`. Les shells (`sh`, `bash`)
corrigent `PWD` d'eux-mêmes en démarrant ; un programme qui lit la variable sans vérifier voit l'ancien répertoire. Le
cas le plus courant : `make` reçoit les variables d'environnement comme variables, et un `Makefile` qui écrit
`$(PWD)` (idiome fréquent, par exemple `make -C /lib/modules/… M=$(PWD) modules`) travaille dans le mauvais
répertoire.

### 1.4 Écarts et limites relevés pendant la revue

- **Les appels Java ne suivent pas `cd`** (1.2) : le piège le plus probable pour un shell Java.
- `PWD` et `OLDPWD` ne sont pas mis à jour pour les commandes natives (1.3).
- La casse tapée est gardée sur les systèmes de fichiers insensibles à la casse (Windows, macOS) : le prompt peut
  montrer `~/documents` pour `~/Documents`.
- Pas de pile de répertoires (`pushd`, `popd`, `dirs`), pas de `CDPATH`, pas d'« auto-cd » (taper un nom de dossier
  pour y aller).
- `$pwd = "hello"` est ignoré sans message (1.1).
- `$pwd`, objet `Path` de PowerJ, et `PWD`, variable d'environnement des programmes, ont presque le même nom.

## 2. Décision et justification

Décisions prises le 2026-12-17 :

| # | Décision | Justification |
|---|---|---|
| 05-D1 | **`cd -` n'affiche rien**, comme en v1. | Le prompt montre déjà le répertoire complet (feature 01). |
| 05-D2 | **Les noms de dossiers prennent leur casse réelle** sur les systèmes de fichiers insensibles à la casse (Windows, macOS) : `cd c:\users` donne `C:\Users` dans `$cwd`, `pwd` et le prompt. | PowerJ est sensible à la casse : `$cwd` doit être le vrai chemin, pour l'affichage comme pour les comparaisons (`$cwd == Path.of("C:\\Users")`, `startsWith`). |
| 05-D3 | **Pas de pile de répertoires** (`pushd`, `popd`, `dirs`) en v2. | `cd -` couvre l'aller-retour ; une variable suffit pour le reste (`$retour = $cwd`, puis `cd $retour`). |
| 05-D4 | **Les variables d'environnement `PWD` et `OLDPWD` coïncident toujours avec le répertoire courant** (Linux, macOS) : une commande native reçoit `PWD` égal au répertoire où PowerJ la démarre, et `OLDPWD` égal au répertoire précédent ; `env` les montre à jour. Ni l'un ni l'autre ne peut être modifié : `env --set` et `env --unset` les refusent. | Le répertoire de travail donné au processus et `PWD` doivent dire la même chose ; un programme qui lit `PWD` (un `Makefile` qui écrit `$(PWD)`) ne doit pas travailler ailleurs. |
| 05-D5 | **`$pwd` est renommé `$cwd`** (*current working directory*) et il est **en lecture seule** : `$cwd = "hello"` est refusé avec un message ; seul `cd` change le répertoire courant. | Le nom de `getcwd` (POSIX), `os.getcwd()` (Python), `process.cwd()` (Node) ; il ne se confond plus avec `PWD`, la variable d'environnement. En v1, l'affectation était ignorée sans le dire. |
| 05-D6 | **Les appels Java suivent `cd`** : dans PowerJ, un chemin relatif de `java.nio.file` part de `$cwd` pour toutes les opérations sur les fichiers, sans que `Path.of("x")` change. **Ce choix a un coût, accepté** : le banc d'essai (3.6) mesure sous Linux 9 % de plus sur `ls -r`, environ **20 ms pour 100 000 fichiers** ; c'est au-dessus du seuil de 5 % fixé d'abord, et l'enveloppe est adoptée quand même. La documentation de la v2 explique ce choix et son coût (3.7). | Le piège de la v1 (1.2) toucherait tout utilisateur d'un shell Java ; 20 ms pour 100 000 fichiers est un prix acceptable pour l'éviter. |
| 05-D7 | **La commande `pwd` garde son nom**, seule la variable devient `$cwd`. | L'habitude de bash. |
| 05-D8 | **L'ancienne API `java.io` n'est pas traitée** : `new File("x").exists()`, `new FileInputStream("x")` restent sur le répertoire de démarrage ; la documentation le dit et conseille `Path` et `Files`. | Simplicité ; `java.nio.file` est l'API moderne. |
| 05-D9 | **`cd` vers un dossier où l'on ne peut pas entrer est refusé, comme bash** : `cd: permission denied: x`. | Sinon les commandes natives ne peuvent pas démarrer dans le nouveau répertoire. |
| 05-D10 | **Répertoire courant supprimé : comme bash**, sans avertissement ; `cd ..` marche si le parent existe encore. | Le comportement attendu par un habitué de bash. |
| 05-D11 | **`cd D:` va à la racine du lecteur**, comme en v1. | Simple et prévisible ; pas de répertoire courant par lecteur. |

## 3. Spécification v2

### 3.1 Les commandes

Comme en v1 (1.1) : `cd <chemin>`, `cd` (dossier personnel), `cd -` (répertoire précédent, sans rien afficher) et
`pwd` (le répertoire courant, un `Path` absolu). Les liens symboliques ne sont pas résolus (chemin logique, comme
bash).

**`$cwd`** remplace `$pwd` : c'est le même `Path` que `pwd`. Il est **en lecture seule** : `$cwd = "hello"`,
`$cwd = Path.of("/tmp")` sont refusés avec `$cwd is read-only: use cd to change the current directory` ; la ligne
échoue et le répertoire ne change pas. `$pwd` n'a plus de sens particulier (pas de compatibilité, D-07) : c'est une
variable ordinaire, inconnue tant qu'on ne l'a pas affectée.

### 3.2 Casse réelle

Sur un système de fichiers insensible à la casse, `cd` garde le **nom réel de chaque dossier** du chemin, pas celui qui
a été tapé : `cd c:\users\yves` donne `C:\Users\yves` (si le dossier s'appelle ainsi), sous macOS `cd ~/documents`
donne `~/Documents`. Les liens symboliques ne sont pas résolus pour autant : seule la casse de leur nom est corrigée.
Sur un système sensible à la casse (Linux), `cd documents` échoue s'il n'existe que `Documents`, comme en v1.

### 3.3 `PWD` et `OLDPWD` pour les commandes natives

- Sous Linux et macOS, quand PowerJ démarre une commande native, il met dans son environnement **`PWD`**, le répertoire
  où il la démarre, écrit comme `$cwd` (chemin logique, casse réelle), et **`OLDPWD`**, le répertoire précédent
  (absent tant qu'il n'y en a pas, comme pour `cd -`). C'est vrai partout où une commande native démarre : au prompt,
  dans un script, un handler, un sous-shell (avec le répertoire du sous-shell, feature 11), un job lancé avec `&`.
- `env` montre `PWD` et `OLDPWD` à jour après chaque `cd`.
- PowerJ les gère seul : `env --set PWD …` et `env --set OLDPWD …` sont refusés avec un message
  (`env: PWD is managed by PowerJ, use cd`) ; `env --unset` aussi.
- Sous Windows, aucun programme ne s'en sert : PowerJ ne les ajoute pas, et ne touche pas à celles qu'il a héritées.

`PWD` est la variable d'environnement que voient les programmes ; `$cwd`, en minuscules, est la variable de PowerJ, un
objet `Path`. Les deux disent le même répertoire.

### 3.4 Appels Java et répertoire courant

- Dans PowerJ (prompt, scripts, handlers, blocs), **un chemin relatif de `java.nio.file` part de `$cwd`** pour toute
  opération sur les fichiers : après `cd ~/dev/projet`, `Files.readString(Path.of("notes.txt"))` lit
  `~/dev/projet/notes.txt`, et `Path.of("notes.txt").toAbsolutePath()` donne `~/dev/projet/notes.txt`.
- **`Path.of("x")` ne change pas** : il s'affiche `x`, `isAbsolute()` est faux, `$dir.resolve(Path.of("x"))` reste
  sous `$dir`, `relativize` donne les mêmes résultats qu'en Java. Une string que PowerJ convertit en `Path` (passée à
  une méthode qui attend un `Path`) donne aussi un `Path` relatif, qui suit `$cwd`.
- Cela vaut pour tout le code qui tourne dans le shell, y compris celui des modules et des jars appelés : une
  bibliothèque qui lit `Path.of("config.yml")` le lit dans `$cwd`.
- Restent sur le répertoire où `powerj` a démarré : `System.getProperty("user.dir")` et l'ancienne API `java.io`
  (`new File("x").exists()`, `new FileInputStream("x")`, une string que PowerJ convertit en `File`). La documentation le
  dit et conseille `Path` et `Files` (05-D8).
- **Réalisation** : un `FileSystemProvider` par défaut qui enveloppe celui de la plateforme (propriété
  `java.nio.file.spi.DefaultFileSystemProvider`, documentée par le JDK, fixée par le lanceur de PowerJ ; feature 67).
  Le prototype du banc d'essai (3.6) montre ce qu'il faut pour qu'il coûte peu :
  - chaque `Path` garde le chemin absolu qu'il désigne tant que le répertoire courant ne change pas (un numéro de
    version change à chaque `cd`) : le recalculer à chaque opération coûtait 15 à 35 % de plus ;
  - les entrées d'un dossier parcouru par un chemin relatif ne calculent leur forme relative que si on la demande ;
  - les optimisations du JDK restent, en particulier, sous Windows, le cache des attributes lus pendant le parcours
    d'un dossier ;
  - pas de lambda dans ce code : la JVM le charge pendant son démarrage, avant que les lambdas soient utilisables.
- **Coût** : la JVM ne peut pas changer le répertoire courant du processus ; l'enveloppe donne donc toujours au
  système un chemin absolu, que le système résout moins vite qu'un chemin relatif, d'autant moins vite que `$cwd` est
  profond. Une opération sur un fichier par un chemin relatif coûte ainsi un peu plus que dans un programme Java
  ordinaire : sous Linux, +9 % sur `ls -r`, 20 ms pour 100 000 fichiers (3.6). Un chemin absolu coûte comme en v1, à
  2 % près.

### 3.5 Cas particuliers de `cd`, comme bash

- **Permission** : `cd` refuse un dossier où le système ne permet pas d'entrer (sous Linux et macOS, sans droit
  d'exécution), avec `cd: permission denied: x`, et le répertoire ne change pas. Un dossier qu'on peut traverser sans
  pouvoir le lire est accepté : on y entre, mais `ls` y échoue.
- **Répertoire courant supprimé** (par un autre programme) : rien n'est affiché ; le prompt, `pwd` et `$cwd` gardent
  le chemin. Ce qui s'y fait échoue avec sa propre erreur : une cmdlet ne trouve pas le fichier, une commande native ne
  peut pas démarrer (`cannot start make: the current directory no longer exists: /home/yves/tmp/x`). `cd ..` marche
  si le parent existe encore, car il se calcule sur le chemin, comme un chemin absolu.
- **`cd D:`** (Windows) va à la racine `D:\`.

### 3.6 Banc d'essai du coût de 05-D6

Avant l'implémentation, un prototype a mesuré le coût de 3.4 :

- **Données** : une arborescence de 100 000 fichiers (1 000 dossiers de 100 fichiers de 1 Ko), sur un disque local.
- **Mesures** : `ls -r` sur cette arborescence, sortie non affichée (`$x = ls -r arbre`), et
  `Files.walk(Path.of("arbre")).count()` ; avec et sans l'enveloppe, sur la même version de PowerJ.
- **Méthode** : dans chaque lancement de la JVM, 5 exécutions de chauffe puis 30 mesurées, dont on garde la médiane ;
  des dizaines de lancements, sans et avec l'enveloppe en alternance ; on compare les moyennes, avec leur intervalle de
  confiance à 95 %. (Prévu au départ : 2 exécutions de chauffe et 10 mesurées ; d'un lancement de la JVM à l'autre,
  l'écart dépasse le seuil, d'où les lancements répétés.)
- **Systèmes** : Linux, Windows (NTFS) et macOS.
- **Seuil prévu** : l'enveloppe devait être adoptée si l'écart était d'au plus 5 % sur chaque système. Il est
  dépassé sous Linux ; l'enveloppe est adoptée quand même (05-D6).

Le prototype et les scripts ne sont pas dans cette branche : ils sont dans la branche `bench_filesystem`, dossier
[`specification_v2/bench/cwd-filesystem`](https://github.com/yp44/powerj/tree/bench_filesystem/specification_v2/bench/cwd-filesystem),
avec la façon de les lancer.

**Résultats sous Linux** (2026-12-17 ; VM partagée à 4 vCPU, Linux 6.18, OpenJDK 25.0.5, PowerJ v1 en 92b04f6,
répertoire de travail à 6 niveaux sous la racine) :

| Mesure | Sans | Avec | Écart (intervalle à 95 %) |
| --- | --- | --- | --- |
| `$x = ls -r arbre` (101 000 entrées), temps écoulé, 30 lancements | 226 ms | 246 ms | **+9 %** (+5 à +13 %) |
| idem, CPU du processus | 251 ms | 269 ms | +7 % (+3 à +12 %) |
| `Files.walk`, puis parcours qui lit les attributes, `arbre` relatif, temps écoulé, 10 lancements | 275 ms | 315 ms | +15 % (+11 à +18 %) |
| idem, chemin absolu | 304 ms | 311 ms | +2 % (0 à +5 %) |
| mémoire allouée par ce parcours, relatif / absolu | 59 / 69 Mo | 77 / 77 Mo | +31 % / +12 % |

- Sans l'enveloppe, le système résout un chemin relatif à partir du répertoire courant du processus : le parcours de
  `arbre` prend 10 % de moins que celui de son chemin absolu, sans doute parce que le noyau a moins de dossiers à
  traverser pour chaque fichier. La JVM ne peut pas changer le répertoire courant du processus : l'enveloppe donne
  toujours au système un chemin absolu, et perd cet avantage. C'est l'essentiel de l'écart ; le coût propre de
  l'enveloppe, visible sur le chemin absolu, est de 2 %. L'écart dépend donc de la profondeur du répertoire courant.
- Une première version, qui résolvait le chemin relatif à chaque opération, coûtait 15 à 35 % de plus ; garder le
  chemin résolu dans le `Path` a donné les chiffres ci-dessus.
- `ls` trie les entrées par nom et demande `getFileName()` à chaque comparaison. Si l'enveloppe garde ce nom dans le
  `Path`, `ls -r` devient plus rapide avec elle (−3 %, de −6 à −1 %, 40 lancements) et alloue moitié moins (77 Mo au
  lieu de 144), mais le CPU du processus augmente de 13 % (+8 à +18 %) : les 101 000 `Path` gardés dans `$x` sont plus
  lourds, et le GC travaille plus (pauses de 14 à 20 ms par `ls -r`). Ce gain du tri ne compte pas : PowerJ peut
  l'obtenir sans enveloppe, en calculant une seule fois la clé de tri de chaque entrée.
- **Bilan sous Linux** : à comparaison équitable, l'enveloppe coûte environ 9 % du temps de `ls -r`, 20 ms pour
  100 000 fichiers, au-dessus du seuil de 5 %. Ce coût est accepté (05-D6).
- Non mesurés : Windows, où l'enveloppe perd sans doute le cache des attributes lus pendant le parcours d'un dossier,
  ce qui ne peut qu'augmenter l'écart, et macOS. Avec la réalisation de la v2, le banc d'essai est refait sur les trois
  systèmes, et la documentation donne leurs chiffres (3.7).

### 3.7 Ce que la documentation de la v2 explique

05-D6 change le sens d'un chemin relatif par rapport à un programme Java ordinaire, et il a un coût : la documentation
utilisateur de la v2 l'explique clairement, dans l'aide de `cd` et dans la documentation des appels Java (feature 30),
avec des exemples :

- **Ce qui suit `cd`** : dans PowerJ, un chemin relatif de `java.nio.file` part de `$cwd`, contrairement à un
  programme Java ordinaire, où il part du répertoire de démarrage. Exemple : `cd ~/dev/projet`, puis
  `Files.readString(Path.of("notes.txt"))` lit `~/dev/projet/notes.txt`.
- **Ce qui ne change pas** : `Path.of("x")` reste relatif (`toString()` donne `x`, `isAbsolute()` est faux, `resolve` et
  `relativize` gardent leur sens) ; seuls les accès aux fichiers et `toAbsolutePath()` partent de `$cwd`.
- **Ce qui ne suit pas `cd`** : `System.getProperty("user.dir")` et l'ancienne API `java.io` (`new File("x")`,
  `new FileInputStream("x")`, une string convertie en `File`), qui restent sur le répertoire de démarrage ; le conseil
  d'utiliser `Path` et `Files` (05-D8).
- **Le code appelé depuis le shell** : une bibliothèque ou un module qui ouvre un chemin relatif l'ouvre dans `$cwd`.
- **Comment c'est fait** : un `FileSystemProvider` par défaut, installé par le lanceur de PowerJ, enveloppe celui de la
  plateforme.
- **Le coût** : chaque opération sur un fichier par un chemin relatif coûte un peu plus, parce que le système reçoit un
  chemin absolu ; environ 9 % sur un parcours complet, 20 ms pour 100 000 fichiers sous Linux, avec les chiffres
  mesurés sur chaque système. Un chemin absolu coûte comme sans l'enveloppe.

## 4. Critères d'acceptation

- `cd -` n'affiche rien ; le prompt montre le répertoire précédent.
- Sous Windows, `cd c:\users` puis `$cwd` donne `C:\Users`, et le prompt montre `C:\Users` ; sous macOS,
  `cd ~/documents` puis `pwd` donne `/Users/<nom>/Documents`.
- Sous macOS, après `ln -s Documents docs`, `cd ~/DOCS` donne `~/docs`, pas `~/Documents`.
- `pushd` est une commande inconnue.
- Sous Linux, `cd /tmp` puis `sh -c 'echo $PWD $OLDPWD'` affiche `/tmp` et le répertoire d'avant ; avec un `Makefile`
  qui contient `all: ; @echo $(PWD)`, `cd projet` puis `make` affiche le chemin de `projet`.
- `env` montre `PWD` égal à `$cwd` ; `env --set PWD /x`, `env --set OLDPWD /x` et `env --unset PWD` sont refusés.
- `$cwd = "hello"` est refusé avec un message, et `$cwd` est inchangé ; `$pwd` donne `unknown variable: $pwd`.
- `$? = true` et `$exit = 0` sont refusés (D-12).
- `pwd` renvoie le même `Path` que `$cwd`.
- Sous Linux, `mkdir x; chmod 000 x; cd x` affiche `cd: permission denied: x` et le répertoire ne change pas ;
  `chmod 100 x; cd x` est accepté.
- Dans `/tmp/a/b`, après `rm -r /tmp/a/b` lancé par un autre terminal, rien n'est affiché au prompt suivant ; `ls`
  échoue, `make` affiche `cannot start make: the current directory no longer exists: /tmp/a/b` ; `cd ..` va dans
  `/tmp/a`.
- Sous Windows, `cd D:` donne `D:\`.
- `powerj` démarré dans `~`, `cd dev/projet`, puis `Files.readString(Path.of("notes.txt"))` lit
  `~/dev/projet/notes.txt` ; `Path.of("notes.txt").toString()` donne `notes.txt` ;
  `Path.of("notes.txt").toAbsolutePath()` donne `~/dev/projet/notes.txt` ; `Path.of("/opt").resolve(Path.of("x"))`
  donne `/opt/x` ; `new File("notes.txt").exists()` est faux s'il n'y a pas de `notes.txt` dans `~`.
- Le banc d'essai de 3.6, refait avec la réalisation, ne coûte pas plus que le prototype sous Linux (environ +9 % sur
  `ls -r`) ; il est refait aussi sous Windows et macOS.
- La documentation explique les points de 3.7, avec les chiffres mesurés sur les trois systèmes.
- `$(cd sub && sh -c 'echo $PWD')` affiche le chemin de `sub`.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : le chemin du prompt est celui de `$cwd`.
- **Feature 25 (variables)** : `$pwd` devient `$cwd` ; toutes les variables automatiques sont en lecture seule (D-12).
- **Feature 06 (tilde)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : l'option `--cd` fixe le répertoire courant de départ.
- **Feature 10 (handlers)** : les handlers `cd`.
- **Feature 36 et suivantes (commandes natives)** : `PWD` et `OLDPWD` dans l'environnement de chaque commande lancée.
- **Feature 48 (`env`)** : `PWD` et `OLDPWD` gérés par PowerJ, refusés par `env --set` et `env --unset`.
- **Feature 11 (sous-shell)** : un `cd` dans `$( … )` ne change pas le répertoire du shell.
- **Feature 30 et suivantes (interop Java)** : les chemins relatifs des appels Java suivent `$cwd` (3.4) ; leur
  documentation reprend 3.7.
- **Feature 42 (`ls`)** : à voir, calculer une seule fois la clé de tri de chaque entrée ; demander
  `getFileName().toString().toLowerCase()` à chaque comparaison coûte cher, avec ou sans l'enveloppe (3.6).
- **Feature 67 (architecture)** : le `FileSystemProvider` par défaut (3.4) ; son prototype et son banc d'essai sont
  dans la branche `bench_filesystem` (3.6).
- **Feature 68 (exigences non fonctionnelles)** : le coût accepté de l'enveloppe, et son banc d'essai à refaire sur
  les trois systèmes (3.6).

## 6. Questions ouvertes

Aucune.
