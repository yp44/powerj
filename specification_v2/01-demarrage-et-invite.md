# 01 — Démarrage, bannière et invite

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-01, FR-79 ; recette [`prompt.md`](../docs/acceptance/prompt.md) ; README, section *Configuration*, **Prompt** |
| **Code v1** | `powerj-shell` : `Repl` (séquence de démarrage), `PromptRenderer` (invite), `InteractiveShell` (câblage, `$ansi`, couleurs) ; `powerj-core` : `BuildInfo` (bannière), `format.Ansi` ; tests `PromptRendererTest` (24 tests) |

## 1. Fonctionnement en v1

### 1.1 Séquence de démarrage du shell interactif

1. La **bannière** : `PowerJ <version> (Java <version majeure>)`, par exemple `PowerJ 0.2.0-SNAPSHOT (Java 25)`. La version
   vient d'une ressource écrite au build (`dev` si elle manque). `powerj --version` affiche la même ligne et sort.
2. Les **avertissements des modules** tiers (module invalide, collision de noms, accès natif refusé…).
3. Le **profil** `profile.pj` (feature 07), sauf avec `--no-profile`.
4. Les gestionnaires `cd` de `on-event` pour le répertoire de départ (feature 10).
5. La **première invite**.

La bannière ne peut pas être masquée (pas d'option `--quiet` ou `--no-banner`). Le mode non interactif (`-c`, script
`.pj`) n'affiche ni bannière ni invite.

### 1.2 Invite par défaut

`PJ <répertoire courant>> `, avec le chemin absolu complet (`PJ /home/yves/dev/powerj> `, `PJ C:\dev> `) ; le dossier
personnel n'est pas abrégé en `~`. Le marqueur dit le mode de l'éditeur de ligne :

| Mode | Invite | Couleur du marqueur |
|---|---|---|
| normal | `PJ <dir>> ` | aucune |
| aperçu (Alt+V, feature 16) | `PJ? <dir>> ` | cyan |
| perf (Alt+P, feature 17) | `PJ% <dir>> ` | jaune |

L'invite de continuation `>> ` relève de la feature 02.

### 1.3 Invite configurable : `$prompt`

- Quand la variable `$prompt` contient un **bloc** (le plus souvent dans `profile.pj`), le shell l'évalue avant chaque
  invite, et quand le mode change (Alt+V, Alt+P) ; l'invite est `String.valueOf` de ce qu'il renvoie. `$prompt = null`,
  ou pas de `$prompt`, redonne l'invite par défaut.
- **PowerJ n'y met rien** : pas de segment Git, d'heure ou d'utilisateur prêts à l'emploi. Le bloc calcule tout (appels
  du JDK, groupe `(git branch --show-current)`, méthode statique d'un jar). Le README donne un exemple Git complet
  (branche, avance/retard) qui passe par `ProcessBuilder`, car un bloc ne peut pas rediriger les erreurs d'une commande
  native.
- **L'état de la dernière ligne n'est pas touché** : le bloc s'exécute hors de toute ligne, `$?`, `$exit`, `$last` et
  `$errors` ne changent pas, si bien qu'il peut afficher le statut de la ligne précédente (`$? ? "" : "✗ "`). Il
  n'attend pas les gestionnaires `job-end` et peut lire un état qu'ils sont en train de modifier.
- **`$POWERJ_MODE_CURRENT`** vaut `normal`, `preview` ou `perf` pendant l'évaluation. C'est une variable PowerJ, pas
  une variable d'environnement : les programmes natifs ne la voient pas.
- **Couleurs** : le texte peut contenir des séquences ANSI, que l'éditeur de ligne ne compte pas dans la largeur de
  l'invite. **`$ansi`** les fournit : `green`, `red`, `yellow`, `blue`, `magenta`, `cyan`, `white`, `black`, `gray`,
  `color(n, x)` (palette 256 couleurs), `bold`, `dim`, `italic`, `underline`. Chaque méthode accepte n'importe quelle
  valeur, ne referme que sa propre couleur ou son propre style (les appels s'imbriquent), et rend le texte tel quel
  quand le terminal n'affiche pas de couleurs (terminal « dumb », moins de 8 couleurs, `NO_COLOR`). `$ansi` n'existe
  que dans le shell interactif.
- **Affichée telle quelle** : chaque `%` est doublé pour JLine, qui lirait sinon `%N`, `%M`, `%P`, `%{…%}` comme des
  motifs.

### 1.4 Une invite qui ne bloque jamais

- Le bloc s'exécute sur un fil dédié (fil plateforme, pile de 16 Mo), avec un délai maximal :
  **`POWERJ_PROMPT_TIMEOUT_MS`**, variable de l'environnement de session, relue à chaque invite (défaut `500` ms,
  plafonné à `10000` ; une valeur invalide vaut `500`).
- Si le bloc lève une exception, renvoie `null`, n'est pas un bloc, dépasse le délai ou est interrompu par Ctrl+C,
  l'invite par défaut est affichée pour cette ligne et un message, en rouge **sous la ligne en cours de saisie**, dit
  pourquoi (`$prompt failed: …`, `$prompt returned null`, `$prompt must be a block such as …`,
  `$prompt took longer than 500 ms…`, `$prompt interrupted (Ctrl+C)`), avec la pile Java si `$debug = true`. Le message
  revient à chaque ligne tant que `$prompt` n'est pas corrigé. Sans éditeur de ligne (terminal « dumb »), le message
  est imprimé avant l'invite.
- Une évaluation encore en cours depuis la ligne précédente n'est pas relancée (`$prompt has not ended since the
  previous line`) : un bloc qui ne finit jamais ne crée pas un fil de plus à chaque ligne.

### 1.5 Écarts et limites relevés pendant la revue

- La spécification v1 annonce la bannière `PowerJ 0.x — Java 25` ; le code affiche `PowerJ 0.2.0-SNAPSHOT (Java 25)`.
- Le nom `$POWERJ_MODE_CURRENT`, en majuscules comme une variable d'environnement, désigne une variable PowerJ, alors
  que les autres variables de l'invite sont en minuscules (`$prompt`, `$ansi`).
- `$ansi` n'est pas disponible dans un script ou avec `-c`, où il servirait pourtant à colorer une sortie.
- Le réglage du délai passe par l'environnement de session (`env --set`), pas par `config.properties`.
- Pas d'invite à droite, pas d'invite « transitoire » (l'invite d'une ligne déjà exécutée réduite à un marqueur), pas
  de titre de la fenêtre du terminal.

## 2. Décision et justification

*À décider.*

## 3. Spécification v2

*À écrire une fois la décision prise.*

## 4. Critères d'acceptation

*À écrire.*

## 5. Impacts (autres features, compatibilité, migration)

*À écrire.*

## 6. Questions ouvertes

1. **Bannière** : la garder telle quelle ? La rendre masquable (`--quiet`, réglage) ? Y ajouter une indication
   (`help` pour commencer, langue, modules chargés) ?
2. **Invite par défaut** : garder le chemin absolu complet, ou abréger le dossier personnel en `~` (`PJ ~/dev> `) ?
   Garder les marqueurs `PJ`, `PJ?`, `PJ%` ?
3. **`$prompt`** : garder le principe « PowerJ n'y met rien », ou fournir des briques prêtes à l'emploi (branche Git,
   durée et statut de la dernière ligne, heure) ?
4. **Nommage** : renommer `$POWERJ_MODE_CURRENT` (par exemple `$mode`) ?
5. **`$ansi`** : le rendre disponible aussi dans les scripts et avec `-c` ?
6. **Délai** : garder `POWERJ_PROMPT_TIMEOUT_MS` dans l'environnement de session, ou le passer dans `config.properties` ?
7. **Nouveautés possibles** : invite à droite, invite transitoire, titre de la fenêtre du terminal ?
