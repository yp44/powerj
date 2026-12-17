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

*À rédiger après la discussion.*

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : l'abréviation `~` suit le même dossier personnel que l'expansion (01-D9).
- **Feature 05 (répertoire courant)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : `~` dans l'option `--cd`.
- **Feature 15 (complétion)** : les chemins qui commencent par `~`.
- **Feature 18 (résolution des commandes)** : `~` dans le nom d'une commande (question 1).
- **Feature 25 (variables)** : `$home` (question 5).
- **Feature 26 (littéraux, strings et mots)** : `~` dans les mots composés.
- **Feature 29 (redirections)** : `~` dans la cible.
- **Feature 41 (arguments et jokers)** : `~` puis les jokers.
- **Feature 55 (opérations sur les fichiers)** : `~` dans `protected-paths`.
- **Feature 65 (configuration)** : le dossier `~/.powerj` (question 5).

## 6. Questions ouvertes

1. **`~` dans le nom d'une commande** : le développer, comme bash (`~/bin/outil.sh`, `~/.local/bin/x`) ?
   Je propose oui : rien d'autre ne peut commencer par `~/` à cet endroit.
2. **`~user`** (`~root`, le dossier d'un autre compte) : le garder tel quel comme en v1, ou le développer comme bash ?
   Java n'a pas d'API pour le dossier d'un autre compte ; sous Linux et macOS, il faudrait lire la base des comptes du
   système, et sous Windows il n'y a pas d'équivalent simple. Je propose de le garder tel quel.
3. **`~+` et `~-`** (le répertoire courant et le précédent, dans bash) : les ajouter ? `~+` double `$cwd` ; `~-`
   servirait à `cp ~-/x .` après un `cd`. Je propose non, `cd -` suffit.
4. **Après `=`** : développer `~` dans `x=~/bin` et `--prefix=~/x` ?
   - (a) Non, comme en v1.
   - (b) Comme bash : seulement dans un mot de la forme `nom=~…` (`x=~/bin`), pas dans `--prefix=~/x`.
   - (c) Après le premier `=` de tout mot sans guillemets, si `~` est suivi de `/` ou termine le mot :
     `--prefix=~/x` donne `--prefix=/home/yves/x` (c'est l'option `MAGIC_EQUAL_SUBST` de zsh).

   Je propose (c), utile pour les options `--opt=chemin` des programmes natifs.
5. **Une seule définition du dossier personnel** : `HOME`, puis `USERPROFILE`, puis `user.home`, relue à chaque usage,
   pour `~`, le prompt, la complétion, `protected-paths` et `$home`, qui vaudrait toujours la même chose que `~` ?
   Faut-il garder `$home`, ou le mettre dans `$powerj` (D-06) ? Et `~/.powerj` : sous ce dossier personnel tel qu'il est
   au démarrage, ou toujours sous `user.home` comme en v1 ?
6. **`HOME` relatif** : l'ignorer (passer à `USERPROFILE`, puis `user.home`), le résoudre par rapport à `$cwd` au
   moment de l'usage, ou faire comme la v1 (par rapport au répertoire de démarrage) ? Je propose de l'ignorer : un
   dossier personnel qui change avec `cd` n'a pas de sens.
7. **`~\`** : le garder seulement sous Windows, et ne développer que `~/` sous Linux et macOS ? Je propose oui.
8. **Une string que PowerJ convertit en `Path`** (`Files.readString("~/notes.txt")`) : pas de développement, comme en
   v1, puisqu'une string est littérale ? Je propose de le confirmer et de le documenter, avec la bonne écriture :
   `$home.resolve("notes.txt")` (si `$home` suit `~`, question 5).
9. **Complétion** : ne compléter sous le dossier personnel que ce que l'expansion développe (`~/`, et `~\` sous
   Windows) ? Je propose oui.
