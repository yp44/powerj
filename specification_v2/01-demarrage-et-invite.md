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

Décisions prises le 2026-12-15 :

| # | Décision | Justification |
|---|---|---|
| 01-D1 | **Plus de bannière au démarrage.** `powerj --version` est conservé. | Comme bash : un shell qui démarre affiche son invite, rien d'autre. |
| 01-D2 | La commande interne **`help`** (sans argument) dit qu'il s'agit de PowerJ, donne sa version, les commandes internes et un résumé des cmdlets intégrées. | Ce que disait la bannière se trouve là où on le cherche. |
| 01-D3 | **Invite par défaut : `<chemin absolu complet>> `**, sans préfixe `PJ` ; le dossier personnel est abrégé en `~` quand le répertoire courant s'y trouve. | Invite sobre, à la manière de bash ; l'abréviation raccourcit les chemins les plus fréquents. |
| 01-D4 | **`$prompt` devient `$powerj.prompt`.** `$powerj` est un objet qui regroupe les variables de configuration du shell (décision transverse D-06). | PowerJ est un shell objet : sa configuration est un objet, pas une collection de variables éparses. |
| 01-D5 | **Le mode courant de l'éditeur de ligne passe dans `$powerj`** (nom à confirmer, question 2). | Même raison que 01-D4. |
| 01-D6 | **`$ansi` est remplacé** par un mécanisme moins « perdu » dans le shell, **disponible aussi dans les scripts et avec `-c`** (forme à choisir, question 5). | Les couleurs servent aussi aux sorties des scripts. |
| 01-D7 | La séquence de démarrage est conservée, sans la bannière : avertissements des modules, `profile.pj`, gestionnaires `cd`, première invite. | Chacune de ces étapes n'affiche rien quand tout va bien. |

## 3. Spécification v2

*Projet : les points marqués « question n » attendent une réponse (section 6).*

### 3.1 Démarrage

- Le shell interactif n'affiche **pas de bannière**. Avant la première invite, dans l'ordre :
  1. les avertissements des modules tiers, s'il y en a (feature 64) ;
  2. ce qu'affichent les commandes de `profile.pj` et ses erreurs, s'il y en a (feature 07) ;
  3. ce qu'affichent les gestionnaires `cd` de `on-event` lancés pour le répertoire de départ, s'il y en a (feature 10).

  Sans module en erreur, avec un profil qui n'affiche rien, un démarrage n'affiche que l'invite.
- `powerj --version` affiche `PowerJ <version> (Java <version majeure>)` et sort, comme en v1.
- `help` sans argument commence par `PowerJ <version> (Java <version majeure>)`, puis liste les commandes internes et
  résume les cmdlets intégrées (feature 60, question 9).

### 3.2 Invite par défaut

- `<répertoire courant>> ` : `/opt/data> `, `C:\dev> `.
- Quand le répertoire courant est le dossier personnel ou se trouve dessous, ce dossier est écrit `~` : `~> `,
  `~/dev/powerj> ` (`~\dev\powerj> ` sous Windows). Un dossier dont le nom ne fait que commencer comme le dossier
  personnel (`/home/yves2`) n'est pas abrégé. Le dossier personnel est celui de l'expansion de `~` (question 3).
- Le mode de l'éditeur de ligne (aperçu, perf) est signalé dans l'invite (forme à choisir, question 1).

### 3.3 Invite configurable : `$powerj.prompt`

- `$powerj.prompt` remplace `$prompt` (forme de l'affectation, question 4 ; valeurs acceptées, question 6). Le reste
  du fonctionnement v1 est conservé : évaluation avant chaque invite et à chaque changement de mode, hors de toute
  ligne (`$?`, `$exit`, `$last`, `$errors` intacts), `%` affichés tels quels, invite qui ne bloque jamais (délai,
  messages sous la ligne, Ctrl+C).
- Le mode courant est une propriété de `$powerj` (nom, question 2), qui remplace `$POWERJ_MODE_CURRENT`.
- Le délai d'évaluation (`POWERJ_PROMPT_TIMEOUT_MS` en v1) : question 7.
- Les couleurs : question 5.

## 4. Critères d'acceptation

*À écrire une fois les questions tranchées.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 60 (aide)** : nouvel en-tête de `help` (01-D2).
- **Features 22 et 25 (modèle objet, variables)** : la variable `$powerj` et, selon la question 4, une syntaxe
  d'affectation de propriété qui n'existe pas en v1 (seul `$nom = …` existe).
- **Feature 11 (sous-shell)** : `$powerj` est-il copié dans un `$( … )` (une modification y serait oubliée à la fin),
  ou partagé comme les autres objets ? À trancher avec la feature 11.
- **Features 16 et 17 (aperçu, perf)** : le marqueur de mode de l'invite change (question 1).
- **Feature 06 (tilde)** : même dossier personnel pour l'abréviation de l'invite et pour l'expansion de `~`.
- **Feature 07 (profil)** : un profil v1 qui définit `$prompt` ne change plus l'invite (question 10).
- **Feature 65 (configuration)** : place des réglages `POWERJ_*` par rapport à `$powerj` (question 8).

## 6. Questions ouvertes

1. **Marqueur de mode** dans l'invite par défaut, puisque `PJ?` et `PJ%` disparaissent avec `PJ`.
2. **Nom du mode courant** : `$powerj.currentMode`, `$powerj.mode`, `$powerj.editorMode` ? Valeur textuelle
   (`normal`, `preview`, `perf`) ou enum ?
3. **Dossier personnel de l'abréviation `~`** : le même que l'expansion de `~` (`HOME`, puis `USERPROFILE`, puis
   `user.home`), relu à chaque invite ?
4. **Affectation d'une propriété** : `$powerj.prompt = { … }` pour tout objet (setter ou champ public), pour `$powerj`
   seulement, ou pas de syntaxe (`$powerj.setPrompt({ … })`) ?
5. **Remplaçant de `$ansi`** : classe `Ansi` importée par défaut (`Ansi.green($pwd)`), propriété `$powerj.ansi`, autre ?
   Et l'activation des couleurs : propriété `$powerj.colors` détectée au démarrage, modifiable ?
6. **Valeurs de `$powerj.prompt`** : un bloc seulement (comme en v1), ou aussi un texte fixe ?
7. **Délai de l'invite** : propriété typée `$powerj.promptTimeout = 2s` à la place de `POWERJ_PROMPT_TIMEOUT_MS` ?
8. **Contenu de `$powerj`** : y ranger aussi `$debug`, `$profile`, les réglages `POWERJ_*`, des informations en
   lecture seule (version…) ; laisser hors de `$powerj` l'état d'exécution (`$_`, `$?`, `$last`, `$exit`, `$errors`,
   `$pwd`, `$args`) ?
9. **`help`** : les cmdlets des modules tiers apparaissent-elles dans le résumé, dans une section à part ?
10. **Migration** : prévenir quand on affecte `$prompt` (« `$prompt` est devenu `$powerj.prompt` ») ?
11. **Briques prêtes à l'emploi** dans l'invite (branche Git, durée de la dernière ligne…) : on garde « PowerJ n'y met
    rien » ?
12. **Nouveautés** : invite à droite, invite transitoire, titre de la fenêtre du terminal ?
