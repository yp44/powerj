# 07 — Profil de démarrage `profile.pj`

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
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

*À rédiger après la discussion.*

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (démarrage et prompt)** : la place du profil dans la séquence de démarrage (01-D7), `$powerj.profile`
  (01-D13).
- **Feature 02 (saisie multi-ligne)** : le regroupement des lignes du profil.
- **Feature 03 (Ctrl+C)** et **feature 04 (sortie)** : Ctrl+C et `exit` dans le profil.
- **Feature 09 (mode non interactif)** : pas de profil, `--no-profile` ; un éventuel `source` (question 3).
- **Feature 10 (handlers)** : les handlers déclarés dans le profil, `err` et `int` pendant le profil.
- **Feature 13 (historique)** : les lignes du profil n'y vont pas.
- **Feature 65 (configuration)** : l'emplacement du fichier.

## 6. Questions ouvertes

1. **Ce qui reste comme en v1** : le nom et l'emplacement (`~/.powerj/profile.pj`, `POWERJ_HOME`), UTF-8 avec BOM
   ignoré, fichier absent sans message, lignes hors de l'historique, erreurs préfixées par `profile.pj:<ligne>:` sans
   arrêter le profil, `--no-profile`. D'accord pour tout garder ?
2. **Entrée qui n'est pas un terminal** (`commandes | powerj`, sans `-c`) : exécuter le profil quand même, comme en
   v1, ou seulement quand l'entrée est un terminal, comme bash pour `.bashrc` ? Je propose seulement avec un terminal ;
   ce que fait `commandes | powerj` pour le reste (prompt, etc.) se décidera avec la feature 09.
3. **Relancer le profil** : ajouter une commande interne `source <fichier>`, qui exécute les commandes d'un fichier
   `.pj` dans la session courante, comme `source` de bash ? `source $powerj.profile` relancerait le profil après une
   modification, et un script pourrait partager des réglages. Je propose oui, les détails avec la feature 09.
4. **Mode non interactif** : le profil ne s'y exécute jamais, comme en v1 ? Je propose oui ; avec la question 3, un
   script qui en a besoin écrit `source $powerj.profile`.
5. **Profil lent** : afficher une indication s'il dure, comme 03-D6 pour Ctrl+C, par exemple après 2 s :
   `profile.pj is still running: press Ctrl+C to skip the rest` ? Je propose oui, une seule fois.
6. **Valeurs affichées** : afficher ce que renvoient les commandes du profil, comme au prompt (v1), ou ne rien afficher
   sauf les erreurs et ce que les commandes natives écrivent elles-mêmes ? Je propose de garder la v1 : le profil se
   comporte comme des lignes tapées ; la documentation montre comment taire une valeur (l'affecter à une variable,
   `$d = Files.createDirectories($cache)`).
7. **Fichier absent** : le créer au premier lancement avec des exemples en commentaires (prompt, `import`,
   `env --set`, `on-event`), comme `protected-paths`, ou ne rien créer, comme en v1 ? Je propose de ne rien créer : un
   modèle copié une fois ne suivrait pas les versions suivantes ; la documentation donne l'exemple, et
   `$powerj.profile` le chemin où l'écrire.
8. **Profil commun à tous les comptes** (par exemple `/etc/powerj/profile.pj`, ou un fichier du dossier
   d'installation) : en v2 ou pas ? Je propose non.
