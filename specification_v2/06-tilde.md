# 06 — Tilde `~`

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-62 (et FR-04b pour `cd`, FR-32c pour les mots composés, FR-40 pour les arguments des commandes natives, FR-72 pour `protected-paths`, option `--cd`) |
| **Code v1** | `powerj-core` : `SessionState.home` et `expandTilde`, `Evaluator.word` et `compound`, `assist.PathCompleter`, `AutomaticVariable.HOME` ; `powerj-fs` : `Host.home` ; `powerj-shell` : `ShellBootstrap` (`--cd`), `PowerJHome` ; `powerj-cmdlets` : `ProtectedPaths` |

## 1. Fonctionnement en v1

Principe : comme dans bash, `~` au début d'un mot sans guillemets désigne le **dossier personnel**. PowerJ le
développe lui-même, avant de passer le mot à la commande : un programme natif reçoit `/home/yves/x`, jamais `~/x`.

### 1.1 Le dossier personnel

- C'est la variable **`HOME`** de l'environnement de la session ; si elle n'existe pas (le cas habituel sous Windows),
  **`USERPROFILE`** ; sinon **`user.home`**, le dossier personnel que la JVM lit dans le compte du système.
- Il est **relu à chaque usage** : `env --set HOME /tmp` puis `cd ~` va dans `/tmp`.
- Une valeur vide, ou qui n'est pas un chemin, passe à la suivante : après `env --set HOME ""` ou
  `env --unset HOME`, `~` est `user.home`.
- Une valeur relative est rendue absolue par rapport au répertoire où la JVM a démarré, pas à `$cwd` :
  `env --set HOME rel/dir` fait de `~` le chemin `<répertoire de démarrage>/rel/dir`.

### 1.2 Où `~` est développé

Dans tout **argument** sans guillemets d'une commande (cmdlet, commande interne, programme natif) et dans la **cible
d'une redirection**, sous trois formes : `~` seul, `~/…` et `~\…`. Avec `HOME=/home/yves` :

| Écrit | Résultat |
|---|---|
| `echo ~` | `/home/yves` |
| `echo ~/x`, `ls ~/docs` | `/home/yves/x`, le contenu de `/home/yves/docs` |
| `ls ~/docs/*.txt` | les jokers s'appliquent après : les `.txt` de `/home/yves/docs` |
| `notepad ~\notes.txt` (Windows) | `C:\Users\yves\notes.txt` |
| `"x" > ~/out.txt` | écrit dans `/home/yves/out.txt` |
| `echo ~/"a b"` | `/home/yves/a b` : mot composé (FR-32c), `~/` au début de son premier morceau, sans guillemets |
| `cd ~`, `cd` sans argument | va dans `/home/yves` (feature 05) |

Et ailleurs que dans une ligne :

- **`powerj --cd ~/docs`** : PowerJ développe le `~` de l'option lui-même, parce que `cmd.exe` et un argument entre
  guillemets ne le font pas (feature 09).
- **Complétion** : `ls ~/Do<Tab>` complète dans le dossier personnel (feature 15).
- **Fichier `protected-paths`** : une ligne `~` ou `~/…` désigne le dossier personnel (feature 55).
- **Prompt** : la v2 abrège le dossier personnel en `~`, avec la même définition que l'expansion (01-D9).

### 1.3 Où `~` n'est pas développé

| Écrit | Résultat en v1 | bash |
|---|---|---|
| `echo "~"` | `~` | `~` |
| `echo a~b` | `a~b` | `a~b` |
| `echo ~root` | `~root` | `/root`, le dossier personnel du compte `root` |
| `echo ~+ ~-` | `~+ ~-` | `$PWD` et `$OLDPWD` |
| `echo ~"x"`, `echo ~$HOME` | `~x`, `~$HOME` | `~x`, `~/home/yves` |
| `echo x=~/bin --prefix=~/y` | `x=~/bin --prefix=~/y` | `x=/home/yves/bin --prefix=~/y` |
| `~/bin/outil.sh` (nom de la commande) | `unknown command: ~/bin/outil.sh` | lance `/home/yves/bin/outil.sh` |
| `$x = ~/x` | `unknown command: ~/x` : à droite de `=`, `~/x` est lu comme une commande | — |
| `Path.of("~/x")` | `~/x` : une string Java est littérale | — |

Dans une expression Java, `~` est l'opérateur de complément bit à bit de Java (`~5` vaut `-6`) : il ne peut pas
désigner le dossier personnel.

### 1.4 `$home`

La variable automatique `$home` est le dossier personnel **au démarrage**, `user.home`, et non `HOME` :

- lancé avec `HOME=/home/yves` sous un compte dont le dossier est `/root`, PowerJ donne `/home/yves` pour `echo ~` et
  `/root` pour `$home` ;
- après `env --set HOME /tmp`, `~` vaut `/tmp`, `$home` ne change pas.

### 1.5 Le dossier de configuration

`~/.powerj` (configuration, historique, logs, modules ; feature 65) est sous **`user.home`**, ou dans `POWERJ_HOME`,
mais jamais sous `HOME`. Quand les deux diffèrent, `ls ~/.powerj` tapé dans le shell ne regarde pas le dossier de
configuration de PowerJ.

### 1.6 Écarts et limites relevés pendant la revue

- **`~` en position de commande** n'est pas développé (1.3) : un script de `~/bin` ne se lance qu'avec son chemin
  complet ou par `sh ~/bin/outil.sh`.
- **Trois définitions du dossier personnel** : `HOME` relu à chaque usage pour `~`, la complétion et
  `protected-paths` ; `user.home` au démarrage pour `$home` ; `user.home` pour `~/.powerj`.
- **`~\` sous Linux et macOS** : `~\x` donne `/home/yves/x`, alors que `\` est un caractère permis dans un nom de
  fichier sur ces systèmes.
- **Complétion et expansion ne disent pas la même chose** : la complétion prend pour le dossier personnel tout ce qui
  commence par `~`. `ls ~root/<Tab>` propose le contenu de `/home/yves/root/`, alors que `~root/x` n'est pas développé.
- **`HOME` relatif** : il part du répertoire de démarrage de la JVM (1.1), qui n'est ni `$cwd` ni ce que ferait bash
  (bash garde la valeur telle quelle).
- **Après `=`** : `x=~/bin` et `--prefix=~/y` ne sont pas développés (1.3).

## 2. Décision et justification

Décisions prises le 2026-12-17 :

| # | Décision | Justification |
|---|---|---|
| 06-D1 | **`~` est développé dans le nom d'une commande**, comme dans bash : `~/bin/outil.sh` lance `/home/yves/bin/outil.sh`. | Rien d'autre ne commence par `~/` à cet endroit ; c'est l'usage de bash. |
| 06-D2 | **`~nom` ne désigne pas le dossier d'un autre compte** (pas de `~root` comme dans bash) : `~nom` devient `<dossier personnel>/nom` si ce fichier ou ce dossier existe (`~Documents` donne `/home/yves/Documents`), sinon il reste tel quel. | Un raccourci utile ; Java n'a pas d'API pour le dossier d'un autre compte. |
| 06-D3 | **Pas de `~+` ni de `~-`**. | `$cwd` et `cd -` suffisent. |
| 06-D4 | **Après le premier `=` d'un mot sans guillemets**, `~` est développé si le résultat est un fichier ou un dossier qui existe : `--settings=~/.m2/settings.xml` donne `--settings=/home/yves/.m2/settings.xml`. | Les options `--opt=chemin` des programmes natifs ; la condition d'existence laisse en paix un `~` qui n'est pas un chemin. |
| 06-D5 | **Une seule définition du dossier personnel** : `HOME`, sinon `USERPROFILE`, sinon `user.home`, relue à chaque usage, pour `~`, le prompt (01-D9), la complétion, `protected-paths` et `$home`. Le dossier de configuration `~/.powerj` est sous ce dossier personnel tel qu'il est au démarrage (sauf avec `POWERJ_HOME`). | Un seul « dossier personnel » ; `HOME` est celui que l'utilisateur et les autres outils (bash, git) connaissent. |
| 06-D6 | **`$home` reste**, variable automatique en lecture seule comme `$cwd` (D-12) : toujours le même `Path` que `~`. | Pour écrire le dossier personnel dans une expression Java, où `~` est l'opérateur de complément : `$home.resolve("notes.txt")`. |
| 06-D7 | **Les séparateurs sont ceux des chemins Java** : `~/` partout ; `~\` seulement sous Windows, où Java accepte `/` et `\`. Sous Linux et macOS, `\` est un caractère de nom de fichier : `~\x` y est un `~nom` (06-D2). | Comme Java. |
| 06-D8 | **Une string que PowerJ convertit en `Path` n'est pas développée** : `Files.readString("~/notes.txt")` cherche `~/notes.txt` dans `$cwd`. La documentation le dit et donne `$home.resolve("notes.txt")`. | Une string est littérale. |
| 06-D9 | **La complétion suit l'expansion** : elle ne complète dans le dossier personnel que ce que l'expansion y développe. | Ce que Tab propose doit être ce que la ligne fera. |

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : l'abréviation `~` suit le même dossier personnel que l'expansion (01-D9).
- **Feature 05 (répertoire courant)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : `~` dans l'option `--cd`.
- **Feature 15 (complétion)** : les chemins qui commencent par `~`.
- **Feature 18 (résolution des commandes)** : `~` dans le nom d'une commande (06-D1).
- **Feature 25 (variables)** : `$home` en lecture seule, égal à `~` (06-D6).
- **Feature 26 (littéraux, strings et mots)** : `~` dans les mots composés.
- **Feature 29 (redirections)** : `~` dans la cible.
- **Feature 41 (arguments et jokers)** : `~` puis les jokers.
- **Feature 55 (opérations sur les fichiers)** : `~` dans `protected-paths`.
- **Feature 48 (`env`)** : `HOME` relatif (question 5).
- **Feature 65 (configuration)** : `~/.powerj` sous le dossier personnel du démarrage, `HOME` d'abord (06-D5).

## 6. Questions ouvertes

1. **`~nom/…`** (06-D2) : vérifier l'existence du seul premier nom (`<dossier personnel>/nom`), pour que
   `~docs/nouveau.txt` marche quand `docs` existe, ou celle du chemin entier ? Je propose le premier nom.
2. **Un fichier `~nom` dans le répertoire courant** (fichiers temporaires d'Office `~$rapport.docx`,
   `~WRL0001.tmp`…) : si `./~nom` existe et que `<dossier personnel>/nom` existe aussi, lequel ? Je propose le fichier
   du répertoire courant (pas de développement) ; entre guillemets, `"~nom"` reste de toute façon littéral.
3. **Portée de la condition d'existence** :
   - (a) Seulement pour `~nom` (06-D2) et après `=` (06-D4) ; `~` et `~/…` au début d'un mot sont toujours
     développés, sans condition.
   - (b) Partout, `~/…` au début d'un mot compris.

   Je propose (a) : avec (b), `touch ~/nouveau.txt`, `"x" > ~/out.txt` et `mkdir ~/projet` ne verraient pas le
   dossier personnel, puisque le fichier n'existe pas encore.
4. **Après `=`, l'existence de quoi** : du chemin entier, ou du chemin ou de son dossier parent ? Avec le chemin entier,
   `--prefix=~/nouveau` (un dossier que le programme va créer) n'est pas développé : le programme reçoit `~/nouveau` et
   crée `./~/nouveau`. Je propose « le chemin ou son dossier parent existe ».
5. **`HOME` relatif** : l'ignorer à l'usage (passer à `USERPROFILE`, puis `user.home`) et refuser
   `env --set HOME docs` avec `env: HOME must be an absolute path` ? Je propose oui.
6. **Complétion de `~nom`** (06-D2, 06-D9) : `ls ~Do<Tab>` complète avec les noms du dossier personnel, en gardant la
   forme tapée (`~Documents/`) ? Je propose oui.
