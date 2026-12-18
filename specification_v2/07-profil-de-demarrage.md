# 07 — Profil de démarrage `profile.pj`

| | |
|---|---|
| **Statut** | 🔄 Évolue |
| **Référence v1** | FR-63 (et FR-04d pour le mode non interactif, FR-82 pour les handlers, §8 pour le dossier de configuration) |
| **Code v1** | `powerj-shell` : `Profile` (lecture du fichier, regroupement des lignes), `ProfileRunner` (exécution), `Repl` (`useProfile`, ordre de démarrage), `PowerJHome.profileFile`, `ShellBootstrap` (`--no-profile`), `ErrorPrinter` (préfixe `profile.pj:5:`) |

## 1. Fonctionnement en v1

Principe : au démarrage du shell interactif, PowerJ exécute les commandes du fichier `profile.pj` **dans la session du
prompt** : ce qu'elles définissent reste (variables, `import`, `env --set`, `cd`, handlers `on-event`, prompt). C'est
le `.bashrc` de PowerJ.

### 1.1 Le fichier

- `profile.pj` du dossier de configuration : `~/.powerj/profile.pj`, ou `$POWERJ_HOME/profile.pj` (feature 65).
- Il est lu en UTF-8 ; un BOM en tête (écrit par Notepad) est ignoré.
- Les lignes vides et les commentaires `#` sont ignorés ; une commande s'étend sur plusieurs lignes avec la règle de la
  saisie multi-ligne (feature 02).
- **Fichier absent** : rien n'est affiché, et aucun fichier n'est créé. **Fichier illisible** :
  `cannot read the profile <chemin> (<raison>)`, puis le shell démarre.
- **`$profile`** est le chemin du fichier, même avec `--no-profile` (`notepad $profile`, `vim $profile`). C'est une
  variable ordinaire : `$profile = "x"` est accepté. Elle n'existe pas en mode non interactif
  (`powerj -c '$profile'` donne `unknown variable: $profile`).

### 1.2 Quand il s'exécute

- Dans le **shell interactif** seulement, après les avertissements des modules, avant les handlers `cd` du répertoire
  de départ et le premier prompt.
- Après `--cd` : un `cd` du profil l'emporte.
- **Jamais** avec `--no-profile`, en mode non interactif (`powerj -c …`, `powerj script.pj`), ni dans un sous-shell
  `$( … )`.
- Quand l'entrée n'est pas un terminal (`commandes | powerj`, sans `-c`), PowerJ lance le shell interactif, et le
  profil s'exécute ; bash, lui, ne lit pas son `.bashrc` dans ce cas.

### 1.3 Comment il s'exécute

- Chaque commande s'exécute **comme une ligne tapée** (superviseur, feature 03) : ce qu'elle renvoie est affiché comme
  au prompt. Une ligne `"bonjour"` du profil affiche `bonjour` avant le premier prompt.
- Les commandes du profil ne vont pas dans l'historique.
- **Une erreur** est affichée avec le nom du fichier et le numéro de la ligne (`profile.pj:5: unknown command: bonjour`),
  et les commandes suivantes s'exécutent : un profil en erreur n'empêche jamais le shell de démarrer. Après une ligne
  qui échoue, les handlers `err` déjà déclarés s'exécutent ; les handlers `job-end` s'exécutent entre deux lignes.
- **Ctrl+C** annule la commande en cours et affiche
  `profile interrupted (Ctrl+C), the following lines are not run` ; les handlers `int` déjà déclarés s'exécutent,
  puis le prompt arrive.
- **`exit`** arrête le profil et termine le shell, sans afficher de prompt.
- Le premier prompt attend la fin du profil : une commande lente (réseau, `git fetch`) retarde d'autant le démarrage,
  sans que rien ne le dise.

Exemple, avec ce profil :

```
# mon profil
$x = 42
import java.time.*
"bonjour depuis le profil"
bonjour
cd /tmp
```

le démarrage affiche `bonjour depuis le profil`, puis `profile.pj:5: unknown command: bonjour`, puis le prompt dans
`/tmp` ; `$x` donne `42` et `Year.of(2024).isLeap()` donne `true`.

### 1.4 Ce que d'autres fiches ont déjà décidé

- **01-D7** : la séquence de démarrage reste, sans bannière : avertissements des modules, `profile.pj`, handlers `cd`,
  premier prompt.
- **01-D13** : `$profile` devient `$powerj.profile`, une information en lecture seule.
- **01-D14** : un profil qui affecte `$prompt` crée une variable ordinaire ; le prompt se règle par `$powerj.prompt`.
- **02** : les lignes du profil se regroupent avec les règles de la saisie multi-ligne de la v2 (un saut de ligne
  termine une instruction, commentaires `#`).
- **03** : Ctrl+C pendant le profil annule la commande en cours, et le reste du profil n'est pas exécuté.
- **04** : `exit` dans le profil termine le shell sans avertissement.
- **06-D5** : `~/.powerj` est sous `user.home`.

### 1.5 Écarts et limites relevés pendant la revue

- **Pas de moyen de relancer le profil** après l'avoir modifié (bash : `source ~/.bashrc`) : il faut redémarrer
  PowerJ ; `powerj profile.pj` l'exécuterait dans un autre processus, sans effet sur la session.
- **Un profil lent** bloque le premier prompt sans rien dire.
- **Profil exécuté quand l'entrée n'est pas un terminal** (1.2).
- **Bruit au démarrage** : une méthode Java qui renvoie une valeur affiche cette valeur à chaque démarrage
  (`Files.createDirectories($cache)` affiche le chemin).
- **`$profile`** est réaffectable et absent en mode non interactif (01-D13 le remplace).

## 2. Décision et justification

Décisions prises le 2026-12-18 :

| # | Décision | Justification |
|---|---|---|
| 07-D1 | **Ce qui reste comme en v1** : le nom et l'emplacement (`~/.powerj/profile.pj`, ou `POWERJ_HOME`), la lecture en UTF-8 avec le BOM ignoré, le fichier absent sans message, les lignes du profil hors de l'historique, les erreurs préfixées par `profile.pj:<ligne>:` sans arrêter le profil, `--no-profile`. | Le fonctionnement de la v1 convient. |
| 07-D2 | **Nouvelle commande interne `source <fichier>`** : elle exécute les commandes d'un fichier `.pj` dans la session courante ; ce qu'il définit reste (variables, `import`, `env --set`, `cd`, handlers), comme `source` de bash. `source $powerj.profile` relance le profil après une modification. Ses détails se décident avec la feature 09. | Relancer le profil sans redémarrer PowerJ ; partager des réglages entre scripts. |
| 07-D3 | **Un profil lent bloque le premier prompt**, comme le `.bashrc` de bash ; c'est accepté. Au-delà d'une durée réglée dans le fichier de configuration de PowerJ (feature 65), une indication s'affiche une seule fois : `profile.pj is still running: press Ctrl+C to skip the rest`. | L'utilisateur sait pourquoi le prompt n'arrive pas et comment passer. La durée est dans le fichier de configuration, pas dans `$powerj`, puisque `$powerj` se règle justement dans le profil. |
| 07-D4 | **Le mode non interactif n'exécute jamais le profil**, comme en v1 : ni `powerj -c "<ligne>"`, ni `powerj script.pj`, ni `commandes \| powerj -c`, qui lit ses commandes sur stdin (07-D8). Un script ou des commandes qui en ont besoin commencent par `source $powerj.profile` (07-D2) : `echo 'source $powerj.profile; ls' \| powerj -c`. | Un script donne le même résultat quel que soit le profil de celui qui le lance. |
| 07-D5 | **Ce que renvoient les commandes du profil s'affiche comme au prompt**, comme les sorties des commandes d'un `.bashrc`. Pour taire une valeur : l'affecter à une variable (`$d = Files.createDirectories($cache)`) ou la rediriger (feature 29). | Le profil se comporte comme des lignes tapées. |
| 07-D6 | **Le fichier n'est jamais créé automatiquement**. La documentation donne un exemple, et `$powerj.profile` le chemin où l'écrire. | Un modèle copié une fois ne suivrait pas les versions suivantes. |
| 07-D7 | **Pas de profil commun à tous les comptes**. | Pas de besoin en v2. |
| 07-D8 | **Entrée qui n'est pas un terminal** : `commandes \| powerj` (ou `powerj < commandes.txt`), sans `-c`, fonctionne comme en v1 : le shell est interactif, il affiche le prompt et exécute le profil. Pour exécuter des commandes reçues sur stdin sans prompt ni profil : `commandes \| powerj -c`, `-c` sans ligne (feature 09). | Deux usages distincts, choisis par l'option `-c`. |
| 07-D9 | **La durée avant l'indication d'un profil lent** (07-D3) est la clé `profile.hintDelay` de `config.properties`, un nombre entier de secondes : `profile.hintDelay=2`. 2 par défaut, de 0 à 60 ; 0 n'affiche jamais l'indication. | Simple à écrire dans un fichier de configuration. |

## 3. Spécification v2

### 3.1 Le fichier

- `profile.pj` du dossier de configuration : `~/.powerj/profile.pj` (`~/.powerj` est sous `user.home`, 06-D5), ou
  `$POWERJ_HOME/profile.pj` (feature 65).
- **`$powerj.profile`** est son chemin, un `Path` en lecture seule (01-D13), défini dans tous les modes, avec
  `--no-profile` comme avec `-c` : `notepad $powerj.profile`, `source $powerj.profile`.
- Il est lu en UTF-8 ; un BOM en tête est ignoré. Les lignes se regroupent avec les règles de la saisie multi-ligne
  (feature 02) ; les lignes vides et les commentaires sont ignorés.
- **Absent** : rien n'est affiché ; PowerJ ne le crée jamais (07-D6). **Illisible** :
  `cannot read the profile <chemin> (<raison>)`, puis le shell démarre.

### 3.2 Quand il s'exécute

- Dans le **shell interactif** seulement, y compris quand l'entrée n'est pas un terminal et qu'il n'y a pas de `-c`
  (`commandes | powerj`, 07-D8).
- Après `--cd` et les avertissements des modules, avant les handlers `cd` du répertoire de départ et le premier prompt
  (01-D7).
- **Jamais** : avec `--no-profile`, avec `-c` (sa ligne ou ses commandes lues sur stdin), pour un fichier
  (`powerj script.pj`), dans un sous-shell (07-D4). On le lance soi-même par `source $powerj.profile`.

### 3.3 Comment il s'exécute

- Chaque commande comme une ligne tapée : ce qu'elle renvoie est affiché comme au prompt (07-D5). Pour taire une
  valeur : l'affecter à une variable ou la rediriger.
- Les lignes du profil ne vont pas dans l'historique.
- **Erreur** : `profile.pj:<ligne>: <message>`, et les commandes suivantes s'exécutent ; les handlers `err` déjà
  déclarés s'exécutent après la ligne, les handlers `job-end` entre deux lignes.
- **Ctrl+C** (feature 03) : la commande en cours est annulée, `profile interrupted (Ctrl+C), the following lines are
  not run` s'affiche, les handlers `int` déjà déclarés s'exécutent, puis le prompt arrive.
- **`exit`** termine le shell, sans prompt ni avertissement (feature 04).
- **Profil lent** : le premier prompt attend la fin du profil. Au bout de `profile.hintDelay` secondes (07-D9),
  `profile.pj is still running: press Ctrl+C to skip the rest` s'affiche, une seule fois. Une valeur de
  `profile.hintDelay` qui n'est pas un entier de 0 à 60 est signalée au démarrage
  (`config.properties: profile.hintDelay must be an integer between 0 and 60, not "abc"; 2 is used`), et 2
  s'applique.

### 3.4 `source`

La commande interne `source <fichier>` exécute les commandes d'un fichier `.pj` dans la session courante (07-D2) ;
`source $powerj.profile` relance le profil après une modification, avec le même comportement qu'au démarrage (une
erreur n'arrête pas les lignes suivantes). Le reste (`$args`, `exit`, chemin du fichier, erreurs dans un autre
fichier) se décide avec la feature 09.

### 3.5 Ce que la documentation explique

Un exemple de profil (prompt par `$powerj.prompt`, `import java.time.*`, `env --set EDITOR vim`, une variable,
un handler `on-event`) ; où écrire le fichier (`$powerj.profile`) ; comment taire une valeur ; `source $powerj.profile`
après une modification ; `powerj --no-profile` pour démarrer malgré un profil qui gêne ; que `-c` et les scripts ne
l'exécutent jamais, et comment le charger (`source $powerj.profile`) ; `profile.hintDelay`.

## 4. Critères d'acceptation

Avec ce profil :

```
$x = 42
import java.time.*
"bonjour"
bonjour
cd /tmp
```

- `powerj` affiche `bonjour`, puis `profile.pj:4: unknown command: bonjour`, puis le prompt dans `/tmp` ; `$x` donne
  `42`, `Year.of(2024).isLeap()` donne `true`, et `history` ne contient aucune ligne du profil.
- `powerj --no-profile` : `$x` donne `unknown variable: $x`, et `$powerj.profile` donne le chemin du profil.
- `powerj -c '$x'` donne `unknown variable: $x` ; `powerj -c '$powerj.profile'` donne le chemin du profil ;
  `echo 'source $powerj.profile; $x' | powerj -c` affiche `42`.
- `printf '$x\n' | powerj` exécute le profil, affiche le prompt et `42`.
- Sans profil, le démarrage n'affiche que le prompt, et aucun `profile.pj` n'est créé.
- Avec un profil illisible, `cannot read the profile …` s'affiche, puis le prompt.
- Après l'ajout de `$y = 1` au profil, `source $powerj.profile` puis `$y` donne `1`.
- Avec `Thread.sleep(5000)` dans le profil : au bout de 2 s, l'indication s'affiche une fois ; Ctrl+C affiche
  `profile interrupted (Ctrl+C), …` et le prompt arrive sans attendre la suite. Avec `profile.hintDelay=0`, aucune
  indication ; avec `profile.hintDelay=abc`, un message au démarrage, puis l'indication au bout de 2 s.
- `exit 3` dans le profil termine PowerJ avec le code 3, sans prompt.
- `Files.createDirectories($cache)` dans le profil affiche le chemin au démarrage ;
  `$d = Files.createDirectories($cache)` n'affiche rien.
- `$powerj.profile = Path.of("/tmp/p.pj")` est refusé avec un message.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (démarrage et prompt)** : la place du profil dans la séquence de démarrage (01-D7), `$powerj.profile`
  (01-D13).
- **Feature 02 (saisie multi-ligne)** : le regroupement des lignes du profil.
- **Feature 03 (Ctrl+C)** et **feature 04 (sortie)** : Ctrl+C et `exit` dans le profil.
- **Feature 09 (mode non interactif)** : pas de profil (07-D4), `--no-profile` ; la commande `source` (07-D2), qui doit
  pouvoir relancer le profil comme au démarrage (une erreur n'arrête pas les lignes suivantes) ; `-c` sans ligne, qui
  lit ses commandes sur stdin (07-D8). Décidé le 2026-12-18 pour la feature 09 : les options de `powerj` peuvent suivre
  `-c` et sa ligne (`powerj -c ls --no-profile`), et les arguments de `$args` viennent après `--` :
  `powerj -c "ls $args[0]" --no-profile -- /tmp` exécute `ls /tmp`. Même règle pour un fichier
  (`powerj deploy.pj -- prod`) ; un mot qui n'est ni une option ni après `--` est refusé
  (`powerj -c ls /tmp` : `unexpected argument: /tmp (the arguments of the line go after --)`) ; un script dont le nom
  commence par `-` se lance par `powerj ./-bizarre.pj`.
- **Feature 10 (handlers)** : les handlers déclarés dans le profil, `err` et `int` pendant le profil.
- **Feature 13 (historique)** : les lignes du profil n'y vont pas.
- **Feature 29 (redirections)** : taire une valeur du profil par une redirection (07-D5).
- **Feature 65 (configuration)** : l'emplacement du fichier ; la clé de `config.properties` qui règle la durée avant
  l'indication d'un profil lent, `profile.hintDelay` (07-D9).

## 6. Questions ouvertes

Aucune.
