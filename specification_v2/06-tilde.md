# 06 — Tilde `~`

| | |
|---|---|
| **Statut** | 🔄 Évolue |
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

Décisions prises les 2026-12-17 et 2026-12-18 :

| # | Décision | Justification |
|---|---|---|
| 06-D1 | **`~` est développé dans le nom d'une commande**, comme dans bash : `~/bin/outil.sh` lance `/home/yves/bin/outil.sh`. | Rien d'autre ne commence par `~/` à cet endroit ; c'est l'usage de bash. |
| 06-D2 | **`~nom` n'est jamais développé** : ni le dossier d'un autre compte (`~root` dans bash), ni un nom du dossier personnel ; `~Documents` reste `~Documents`. `~` n'est développé que **seul ou suivi d'un séparateur** (06-D7), **au début d'un mot** ou après le premier `=` (06-D4) : `aa~ee` reste tel quel. | Une seule forme, sans ambiguïté avec un fichier dont le nom commence par `~` (`~$rapport.docx` d'Office) ; Java n'a pas d'API pour le dossier d'un autre compte. |
| 06-D3 | **Pas de `~+` ni de `~-`**. | `$cwd` et `cd -` suffisent. |
| 06-D4 | **Après le premier `=` d'un mot sans guillemets**, `~` est développé comme au début d'un mot : `--prefix=~/nouveau` donne `--prefix=/home/yves/nouveau`, `--settings=~/.m2/settings.xml` donne `--settings=/home/yves/.m2/settings.xml`. | Les options `--opt=chemin` des programmes natifs. |
| 06-D5 | **Une seule définition du dossier personnel : la variable d'environnement `HOME` de la session**, relue à chaque usage, pour `~`, `$home`, le prompt (01-D9), la complétion et `protected-paths`. **Au démarrage, PowerJ remplace toujours `HOME` par la valeur de `user.home`**, même s'il en reçoit un : `HOME=/tmp/essai powerj` ou `sudo -E powerj` n'y changent rien (`~` est `/root` sous `sudo -E`) ; pour isoler la configuration, il reste `POWERJ_HOME`. Les commandes natives reçoivent ce `HOME`, sous Windows aussi. Le dossier de configuration `~/.powerj` est sous le dossier personnel du démarrage (sauf avec `POWERJ_HOME`). | Un seul « dossier personnel », celui du compte qui lance PowerJ, que bash et les autres outils (git…) trouvent ensuite dans `HOME`. |
| 06-D6 | **`$home` et `HOME` sont liés** : `$home` est un `Path` en lecture seule, comme `$cwd` (D-12), qui est toujours la valeur de `HOME`, absolue (06-D11). On change le dossier personnel par `env --set HOME …` et `$home` suit aussitôt ; `$home = …` est refusé. `~` est `$home` (si le dossier existe, 06-D10). `System.getenv("HOME")` donne l'environnement de départ du processus (une JVM ne peut pas changer le sien, feature 48), pas `$home` : la documentation conseille `$home`. | Une seule source, `HOME`, que les commandes natives voient aussi ; `$home` sert dans une expression Java, où `~` est l'opérateur de complément : `$home.resolve("notes.txt")`. |
| 06-D7 | **Les séparateurs sont ceux des chemins Java** : `~/` partout ; `~\` seulement sous Windows, où Java accepte `/` et `\`. Sous Linux et macOS, `\` est un caractère de nom de fichier : `~\x` y reste tel quel (06-D2). | Comme Java. |
| 06-D8 | **Une string que PowerJ convertit en `Path` n'est pas développée** : `Files.readString("~/notes.txt")` cherche `~/notes.txt` dans `$cwd`. La documentation le dit et donne `$home.resolve("notes.txt")`. | Une string est littérale. |
| 06-D9 | **La complétion suit l'expansion** : `~/Doc<Tab>` complète avec les noms du dossier personnel et garde la forme tapée, `~/Documents/` ; `~Doc<Tab>` ne complète pas dans le dossier personnel (pas de séparateur, 06-D2). | Ce que Tab propose doit être ce que la ligne fera. |
| 06-D10 | **`~` n'est développé que si le dossier personnel existe** (un dossier, pas un fichier) ; sinon le mot reste tel quel. Le reste du chemin n'a pas à exister : `touch ~/nouveau.txt`, `"x" > ~/out.txt` et `mkdir ~/projet` marchent. bash, lui, développe même quand le dossier n'existe pas. | Ne pas fabriquer un chemin vers un dossier personnel absent. |
| 06-D11 | **Un `HOME` relatif est accepté, comme dans bash** : `env --set HOME docs` est accepté ; `$home`, et donc `~`, est alors la valeur de `HOME` résolue par rapport à `$cwd`, à chaque usage : avec `HOME=docs`, `~/x` désigne `docs/x` du répertoire courant, et change de dossier avec `cd`. | Comme bash pour le fichier désigné ; bash laisse le texte relatif (`docs/x`), PowerJ écrit le chemin absolu (`/home/yves/projet/docs/x`), pour que `$home` soit toujours absolu, comme `$cwd`. |
| 06-D12 | **Après `env --unset HOME`**, `$home` et `~` sont `user.home`, comme bash, qui prend alors le dossier du compte. `USERPROFILE` ne sert plus : `HOME` existe dès le démarrage (06-D5). | Comme bash ; une étape de moins. |

## 3. Spécification v2

### 3.1 Le dossier personnel : `HOME` et `$home`

- **Au démarrage**, PowerJ met dans l'environnement de la session `HOME` égal à `user.home`, le dossier du compte qui
  lance PowerJ, en remplaçant le `HOME` qu'il a reçu. Sous Windows, `HOME` existe donc aussi
  (`C:\Users\yves`).
- **`$home`** est un `Path` en lecture seule : la valeur de `HOME`, rendue absolue et normalisée à chaque lecture. Un
  `HOME` relatif est résolu par rapport à `$cwd` (`HOME=docs` dans `/home/yves/projet` donne
  `/home/yves/projet/docs`). Sans `HOME` (`env --unset HOME`), ou avec une valeur vide ou qui n'est pas un chemin,
  `$home` est `user.home`.
- **Changer de dossier personnel** : `env --set HOME /opt/moi`. `$home`, `~`, le prompt (01-D9), la complétion et
  `protected-paths` suivent aussitôt, et les commandes natives lancées ensuite reçoivent ce `HOME`.
- `$home = …` est refusé : `$home is read-only: use env --set HOME <path> to change the home folder` ; la ligne
  échoue.
- `System.getenv("HOME")` donne le `HOME` que le processus a reçu au départ (une JVM ne peut pas changer son propre
  environnement, feature 48), ni celui de la session ni `$home`.
- Le dossier de configuration est `~/.powerj` au démarrage, donc sous `user.home`, sauf avec `POWERJ_HOME` (feature
  65) ; un `env --set HOME` ultérieur ne le déplace pas.

### 3.2 Où `~` est développé

- **Formes** : `~` seul, `~/…`, et sous Windows `~\…` (06-D7).
- **Places**, dans un mot sans guillemets :
  - au début du mot : nom d'une commande (`~/bin/outil.sh`), argument de toute commande (cmdlet, commande interne,
    programme natif), cible d'une redirection (`"x" > ~/out.txt`) ;
  - juste après le premier `=` du mot (`--prefix=~/nouveau`, `x=~/bin`, `--home=~`) ;
  - dans un mot composé (feature 26), au début de son premier morceau s'il est sans guillemets, ou après son premier
    `=` dans ce morceau : `~/"a b"`, `--prefix=~/"mon dossier"`.
- **Ailleurs que dans une ligne** : l'option `--cd` de `powerj` (feature 09) et les lignes de `protected-paths`
  (feature 55), avec les mêmes règles.
- **Condition** : le dossier personnel (`$home`) existe et est un dossier (06-D10). Le reste du chemin n'a pas à
  exister : `touch ~/nouveau.txt`, `mkdir ~/projet`.
- **Résultat** : le texte de `$home` suivi du reste du mot tel qu'il est écrit, séparateur compris : `~/x` donne
  `/home/yves/x`, `~` donne `/home/yves`. Les jokers s'appliquent ensuite (`ls ~/docs/*.txt`, feature 41).

### 3.3 Où `~` n'est pas développé

- Entre guillemets (`"~"`, `"~/x"`), au milieu d'un mot (`aa~ee`), après un autre `=` que le premier (`a=b=~/x`).
- `~nom` : ni `~root` ni `~Documents` (06-D2) ; ni `~+` ni `~-` (06-D3) ; sous Linux et macOS, `~\x`.
- Dans une expression Java, où `~` est l'opérateur de complément (`~5` vaut `-6`), et dans une string, même quand
  PowerJ la convertit en `Path` : `Files.readString("~/notes.txt")` cherche `~/notes.txt` dans `$cwd` (06-D8). On
  écrit `$home.resolve("notes.txt")`.
- Quand le dossier personnel n'existe pas : le mot reste tel quel (`~/x`).

### 3.4 Complétion

La complétion suit l'expansion (06-D9) : `ls ~/Doc<Tab>` complète en `ls ~/Documents/` (forme tapée gardée), aux mêmes
places que l'expansion, après le premier `=` compris (feature 15). `~Doc<Tab>` et `~root/<Tab>` ne proposent rien du
dossier personnel.

### 3.5 Ce que la documentation explique

La documentation de `~` (et celle des appels Java, feature 30) dit :

- les trois formes, les places où `~` est développé, et la condition (le dossier personnel existe) ;
- que `$home` est lié à `HOME`, qu'on change le dossier personnel par `env --set HOME`, et que PowerJ remplace `HOME`
  par `user.home` au démarrage : `HOME=/tmp/essai powerj` et `sudo -E powerj` n'y changent rien, `POWERJ_HOME`
  isole la configuration ;
- que, dans une expression Java ou une string, on écrit `$home` (`$home.resolve("notes.txt")`), et que
  `System.getenv("HOME")` ne suit pas la session ;
- les écarts avec bash : pas de `~nom`, `~+`, `~-` ; pas de développement si le dossier personnel n'existe pas ; un
  `HOME` relatif donne un chemin absolu ; `~` est développé après le premier `=` de tout mot, `--prefix=~/x` compris.

## 4. Critères d'acceptation

Sauf mention contraire, avec `user.home` égal à `/home/yves`, qui existe :

- `echo ~ ~/x "~" aa~ee ~root ~Documents ~+ ~-` affiche
  `/home/yves /home/yves/x ~ aa~ee ~root ~Documents ~+ ~-`.
- `echo --prefix=~/nouveau x=~/bin a=b=~/c ~/"a b"` affiche
  `--prefix=/home/yves/nouveau x=/home/yves/bin a=b=~/c /home/yves/a b`.
- `~/bin/outil.sh` lance `/home/yves/bin/outil.sh`.
- `touch ~/nouveau.txt`, `"x" > ~/out.txt` et `mkdir ~/projet` créent `nouveau.txt`, `out.txt` et `projet` dans
  `/home/yves`.
- Sous Linux, `echo ~\x` affiche `~\x` ; sous Windows, avec `user.home` égal à `C:\Users\yves`, `echo ~\x` affiche
  `C:\Users\yves\x`.
- `HOME=/tmp/essai powerj -c '$home'` affiche `/home/yves` ; `env` montre `HOME` égal à `/home/yves`, sous Windows
  aussi (`C:\Users\yves`).
- `$home` est le `Path` `/home/yves` ; `$home = Path.of("/tmp")` est refusé avec un message, et `$home` est inchangé.
- Après `env --set HOME /opt/moi` (qui existe) : `echo ~` affiche `/opt/moi`, `$home` est `/opt/moi`, le prompt dans
  `/opt/moi/x` est `[normal] ~/x> `, et `sh -c 'echo $HOME'` affiche `/opt/moi`.
- Après `env --set HOME /absent` : `echo ~/x` affiche `~/x`, et `$home` est `/absent`.
- Après `env --unset HOME` : `echo ~` affiche `/home/yves`.
- Dans `/home/yves/projet`, qui contient `docs` : après `env --set HOME docs`, `echo ~` affiche
  `/home/yves/projet/docs` ; après `cd /tmp` (sans `docs`), `echo ~` affiche `~`.
- `Path.of("~/x").toString()` donne `~/x` ; `Files.readString("~/notes.txt")` ne lit pas `/home/yves/notes.txt`.
- `ls ~/Doc<Tab>` complète en `ls ~/Documents/` ; `ls ~Doc<Tab>` ne propose aucun nom de `/home/yves`.
- `powerj --cd ~/docs -c pwd` affiche `/home/yves/docs` ; une ligne `~/secret` de `protected-paths` protège
  `/home/yves/secret`.
- La documentation explique les points de 3.5.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : l'abréviation `~` suit le même dossier personnel que l'expansion (01-D9).
- **Feature 05 (répertoire courant)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : `~` dans l'option `--cd`.
- **Feature 15 (complétion)** : les chemins en `~/` (et `~\` sous Windows), après le premier `=` compris (3.4).
- **Feature 18 (résolution des commandes)** : `~` dans le nom d'une commande (06-D1).
- **Feature 25 (variables)** : `$home` en lecture seule, lié à `HOME` (06-D6).
- **Feature 26 (littéraux, strings et mots)** : `~` dans le premier morceau d'un mot composé, au début ou après son
  premier `=` (3.2).
- **Feature 29 (redirections)** : `~` dans la cible.
- **Feature 41 (arguments et jokers)** : `~` puis les jokers.
- **Feature 55 (opérations sur les fichiers)** : `~` dans `protected-paths`.
- **Feature 48 (`env`)** : `HOME` remplacé par `user.home` au démarrage (06-D5) ; `env --set HOME` change `$home` (06-D6), même avec un chemin relatif (06-D11) ; `System.getenv("HOME")` garde l'environnement de départ.
- **Feature 36 (commandes natives)** : elles reçoivent le `HOME` de la session, sous Windows aussi (06-D5).
- **Feature 65 (configuration)** : `~/.powerj` sous le dossier personnel du démarrage, `HOME` d'abord (06-D5).

## 6. Questions ouvertes

Aucune.
