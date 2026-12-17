# 05 — Répertoire courant : `cd`, `pwd`, `$cwd`

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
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

## 3. Spécification v2

*Projet : la question 1 (section 6) reste à trancher.*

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

## 4. Critères d'acceptation

*À compléter une fois la question 1 tranchée.*

- `cd -` n'affiche rien ; le prompt montre le répertoire précédent.
- Sous Windows, `cd c:\users` puis `$cwd` donne `C:\Users`, et le prompt montre `C:\Users` ; sous macOS,
  `cd ~/documents` puis `pwd` donne `/Users/<nom>/Documents`.
- Sous macOS, après `ln -s Documents docs`, `cd ~/DOCS` donne `~/docs`, pas `~/Documents`.
- `pushd` est une commande inconnue.
- Sous Linux, `cd /tmp` puis `sh -c 'echo $PWD $OLDPWD'` affiche `/tmp` et le répertoire d'avant ; avec un `Makefile`
  qui contient `all: ; @echo $(PWD)`, `cd projet` puis `make` affiche le chemin de `projet`.
- `env` montre `PWD` égal à `$cwd` ; `env --set PWD /x`, `env --set OLDPWD /x` et `env --unset PWD` sont refusés.
- `$cwd = "hello"` est refusé avec un message, et `$cwd` est inchangé ; `$pwd` donne `unknown variable: $pwd`.
- `$(cd sub && sh -c 'echo $PWD')` affiche le chemin de `sub`.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : le chemin du prompt est celui de `$cwd`.
- **Feature 25 (variables)** : `$pwd` devient `$cwd`, en lecture seule ; faut-il étendre la lecture seule à toutes les
  variables automatiques ?
- **Feature 06 (tilde)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : l'option `--cd` fixe le répertoire courant de départ.
- **Feature 10 (handlers)** : les handlers `cd`.
- **Feature 36 et suivantes (commandes natives)** : `PWD` et `OLDPWD` dans l'environnement de chaque commande lancée.
- **Feature 48 (`env`)** : `PWD` et `OLDPWD` gérés par PowerJ, refusés par `env --set` et `env --unset`.
- **Feature 11 (sous-shell)** : un `cd` dans `$( … )` ne change pas le répertoire du shell.
- **Feature 30 et suivantes (interop Java)** : chemins relatifs des appels Java (question 1).
- **Feature 67 (architecture)** : la solution technique de la question 1.

## 6. Questions ouvertes

1. **Les appels Java doivent-ils suivre `cd` ?**
   - (a) Non, comme en v1 : on documente le piège et `$cwd.resolve("x")`.
   - (b) Oui : dans une ligne, un chemin Java relatif part de `$cwd` pour toutes les opérations de `java.nio.file`
     (`Files.*`, `toAbsolutePath()`…), sans que `Path.of("x")` change (il s'affiche toujours `x`, et
     `$dir.resolve(Path.of("x"))` reste sous `$dir`). Piste technique, à valider par un prototype : un
     `FileSystemProvider` par défaut qui enveloppe celui de la plateforme (propriété
     `java.nio.file.spi.DefaultFileSystemProvider`, documentée par le JDK, que le lanceur de PowerJ fixe). Limites :
     l'ancienne API `java.io` (`new File("x").exists()`, `new FileInputStream("x")`) et
     `System.getProperty("user.dir")` restent sur le répertoire de démarrage.
   - **Performances de (b)** : chaque opération sur un fichier passe par une indirection de plus (un appel de méthode,
     parfois un petit objet), à côté d'un appel système bien plus coûteux. Le risque est dans les parcours de
     grandes arborescences : sous Windows, le JDK garde en cache les attributs lus pendant le parcours d'un dossier, et
     une enveloppe mal faite perdrait ce cache (un `stat` de plus par fichier). À mesurer par le prototype sur
     `ls -r` de 100 000 fichiers (NFR-04), avec un seuil d'acceptation.
