# 01 — Démarrage, bannière et invite

| | |
|---|---|
| **Statut** | 🔄 Évolue |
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

- Le bloc s'exécute sur un thread dédié (platform thread, stack de 16 Mo), avec un délai maximal :
  **`POWERJ_PROMPT_TIMEOUT_MS`**, variable de l'environnement de session, relue à chaque invite (défaut `500` ms,
  plafonné à `10000` ; une valeur invalide vaut `500`).
- Si le bloc lève une exception, renvoie `null`, n'est pas un bloc, dépasse le délai ou est interrompu par Ctrl+C,
  l'invite par défaut est affichée pour cette ligne et un message, en rouge **sous la ligne en cours de saisie**, dit
  pourquoi (`$prompt failed: …`, `$prompt returned null`, `$prompt must be a block such as …`,
  `$prompt took longer than 500 ms…`, `$prompt interrupted (Ctrl+C)`), avec la stack trace Java si `$debug = true`. Le message
  revient à chaque ligne tant que `$prompt` n'est pas corrigé. Sans éditeur de ligne (terminal « dumb »), le message
  est imprimé avant l'invite.
- Une évaluation encore en cours depuis la ligne précédente n'est pas relancée (`$prompt has not ended since the
  previous line`) : un bloc qui ne finit jamais ne crée pas un thread de plus à chaque ligne.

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
| 01-D2 | La commande interne **`help`** (sans argument) dit qu'il s'agit de PowerJ, donne sa version, les commandes internes et un résumé des cmdlets intégrées, puis les cmdlets des modules tiers, module par module. | Ce que disait la bannière se trouve là où on le cherche. |
| 01-D3 | **Invite par défaut : `[<mode>] <chemin absolu complet>> `**, sans préfixe `PJ` ; le dossier personnel est abrégé en `~` quand le répertoire courant s'y trouve. | Invite sobre ; l'abréviation raccourcit les chemins les plus fréquents. |
| 01-D4 | **`$prompt` devient `$powerj.prompt`.** `$powerj` est un objet qui regroupe la configuration du shell (décision transverse D-06). | PowerJ est un shell objet : sa configuration est un objet, pas une collection de variables éparses. |
| 01-D5 | **Le mode courant de l'éditeur de ligne est `$powerj.mode`** (`normal`, `preview`, `perf`), à la place de `$POWERJ_MODE_CURRENT`. | « Courant » est implicite : une propriété donne toujours la valeur actuelle. |
| 01-D6 | **`$ansi` est remplacé par une classe `Ansi` importée par défaut** (`Ansi.green($pwd)`), disponible partout, scripts et `-c` compris ; l'activation des couleurs est la propriété `$powerj.colors`. | Les couleurs servent aussi aux sorties des scripts ; une classe se découvre par la complétion (`Ansi.`), comme les classes du JDK. |
| 01-D7 | La séquence de démarrage est conservée, sans la bannière : avertissements des modules, `profile.pj`, gestionnaires `cd`, première invite. | Chacune de ces étapes n'affiche rien quand tout va bien. |
| 01-D8 | L'invite par défaut commence toujours par le mode entre crochets, mode normal compris : `[normal] ~/dev> `, `[preview] ~/dev> `, `[perf] ~/dev> `. | Le mode est toujours visible, et toujours au même endroit. |
| 01-D9 | L'abréviation `~` suit le même dossier personnel que l'expansion de `~` (feature 06), relu à chaque invite. | Une seule définition du dossier personnel. |
| 01-D10 | **Affectation d'une propriété** : `$x.a` équivaut à `$x.getA()` ; `$x.a = v` équivaut à `$x.setA(v)` ; `$x.a.b = v` équivaut à `$x.getA().setB(v)`. `$powerj.prompt = { … }` est donc un sucre syntaxique pour `$powerj.setPrompt({ … })`. Les détails (champs publics, `Map`, records, affectation dans un bloc) sont arrêtés avec la feature 22. | La lecture et l'écriture d'une propriété suivent la convention JavaBean. |
| 01-D11 | `$powerj.prompt`, `$powerj.title` et `$powerj.transientPrompt` n'acceptent qu'un **bloc à un paramètre** (ou `null`) : `{ p -> … }`. Une invite fixe s'écrit `{ p -> "λ " }`. Un bloc sans paramètre déclaré est refusé. | Une seule forme ; réduire les cas d'exception. |
| 01-D12 | Les délais sont des propriétés de type `java.time.Duration` : **`promptTimeout`** (500 ms), **`titleTimeout`** (2 s) et **`transientPromptTimeout`** (100 ms), chacune entre 1 ms et 10 s. `$powerj.promptTimeout = Duration.ofSeconds(2)` remplace `POWERJ_PROMPT_TIMEOUT_MS` ; il n'y a pas de littéral `2s` (D-08). | Des réglages typés, dans l'objet de configuration ; le titre ne bloque rien et peut attendre plus, l'invite transitoire retarde la commande et doit être brève. |
| 01-D13 | **Contenu de `$powerj`** : la configuration (`$debug` devient `$powerj.debug`, les réglages `POWERJ_*` de session y entrent) et des informations en lecture seule (`$powerj.version`, `$powerj.profile` à la place de `$profile`). L'état d'exécution reste en variables automatiques (`$_`, `$?`, `$last`, `$exit`, `$errors`, `$pwd`, `$args`). `POWERJ_HOME`, `POWERJ_LANG` et `NO_COLOR` restent des variables d'environnement. | Configuration et état d'exécution sont deux choses différentes ; les trois variables d'environnement sont lues avant que le shell n'existe, ou sont une convention commune à tous les programmes. |
| 01-D14 | **Pas de compatibilité avec la v1** (décision transverse D-07) : un profil qui affecte `$prompt` crée une variable ordinaire, sans avertissement. | La v2 repart proprement. |
| 01-D15 | **PowerJ ne met rien d'autre dans l'invite** : par défaut, c'est l'invite définie ci-dessus ; tout le reste (branche Git, heure…) est l'affaire du bloc de l'utilisateur. | Le principe v1 est conservé. |
| 01-D16 | **Une seule invite, à gauche** : pas d'invite à droite pour le moment. | Simplicité. |
| 01-D17 | **Titre de la fenêtre du terminal** : propriété `$powerj.title`, calculé **en arrière-plan** (virtual thread) après l'affichage de chaque invite, sans retarder ni l'invite ni la saisie. Caractères de contrôle et sauts de ligne retirés ; titre d'origine rétabli quand `$powerj.title` repasse à `null` et à la sortie ; rien en mode non interactif ni sans éditeur de ligne. | Le titre de l'onglet dit où l'on est ; la réactivité du shell passe avant lui. |
| 01-D18 | **Invite transitoire** : propriété `$powerj.transientPrompt`, qui remplace l'invite d'une ligne une fois validée. Évaluée à l'Entrée, avec un délai court que la commande attend au plus ; si elle vaut `null`, échoue ou dépasse son délai, la ligne garde son invite d'origine. Le nom reprend le terme établi (zsh, Starship, oh-my-posh). | Un écran compact ; elle ne peut pas être calculée pendant la commande, car un programme natif écrit directement dans le terminal et la ligne ne peut plus être réécrite au-dessus de sa sortie. |
| 01-D19 | Les trois blocs reçoivent **un objet `PromptContext`** : le répertoire courant (`directory`) et l'instant de l'évaluation (`time`) — pour l'invite transitoire, celui de la validation de la ligne. | Un objet plutôt que des paramètres positionnels : on pourra lui ajouter des champs sans casser les blocs existants, comme les événements de `on-event`. |

## 3. Spécification v2

### 3.1 Démarrage

- Le shell interactif n'affiche **pas de bannière**. Avant la première invite, dans l'ordre :
  1. les avertissements des modules tiers, s'il y en a (feature 64) ;
  2. ce qu'affichent les commandes de `profile.pj` et ses erreurs, s'il y en a (feature 07) ;
  3. ce qu'affichent les gestionnaires `cd` de `on-event` lancés pour le répertoire de départ, s'il y en a (feature 10).

  Sans module en erreur, avec un profil qui n'affiche rien, un démarrage n'affiche que l'invite.
- `powerj --version` affiche `PowerJ <version> (Java <version majeure>)` et sort avec le code 0.
- `help` sans argument affiche, dans l'ordre : `PowerJ <version> (Java <version majeure>)`, les commandes internes, les
  cmdlets intégrées par catégorie avec leur résumé, puis les cmdlets de chaque module tiers chargé, dans une section par
  module (feature 60).

### 3.2 Invite par défaut

- `[<mode>] <répertoire courant>> ` : `[normal] /opt/data> `, `[normal] C:\dev> `.
- Le mode est la valeur de `$powerj.mode`, entre crochets, suivi d'une espace : `[normal] ~/dev> `,
  `[preview] ~/dev> ` (Alt+V), `[perf] ~/dev> ` (Alt+P). Quand `$powerj.colors` est vrai, `[preview]` est en cyan,
  `[perf]` en jaune ; `[normal]` n'a pas de couleur.
- Quand le répertoire courant est le dossier personnel ou se trouve dessous, ce dossier est écrit `~` : `[normal] ~> `,
  `[normal] ~/dev/powerj> ` (`~\dev\powerj` sous Windows). Un dossier dont le nom ne fait que commencer comme le
  dossier personnel (`/home/yves2`) n'est pas abrégé. Le dossier personnel est celui de l'expansion de `~` (feature 06 :
  `HOME`, puis `USERPROFILE`, puis `user.home`), relu à chaque invite : après `env --set HOME /opt`, `/opt/x` s'écrit
  `~/x`.

### 3.3 L'objet `$powerj` (propriétés liées à l'invite)

`$powerj` est une variable du shell qui ne peut pas être réaffectée (`$powerj = …` est une erreur) ; ses propriétés se
lisent et s'écrivent selon 01-D10. Une affectation refusée par un setter est une erreur bloquante de la ligne, et la
propriété garde sa valeur.

| Propriété | Type | Accès | Défaut | Rôle |
|---|---|---|---|---|
| `prompt` | bloc à un paramètre | lecture, écriture | `null` | Invite configurable (3.5). `null` : invite par défaut. |
| `promptTimeout` | `Duration` | lecture, écriture | 500 ms | Durée maximale d'une évaluation de `prompt`. |
| `title` | bloc à un paramètre | lecture, écriture | `null` | Titre de la fenêtre du terminal (3.7). `null` : PowerJ ne touche pas au titre. |
| `titleTimeout` | `Duration` | lecture, écriture | 2 s | Durée maximale d'une évaluation de `title`. |
| `transientPrompt` | bloc à un paramètre | lecture, écriture | `null` | Invite transitoire (3.8). `null` : désactivée. |
| `transientPromptTimeout` | `Duration` | lecture, écriture | 100 ms | Durée maximale d'une évaluation de `transientPrompt`. |
| `mode` | texte | lecture seule | `normal` | Mode de l'éditeur de ligne : `normal`, `preview` (Alt+V) ou `perf` (Alt+P). Toujours `normal` en mode non interactif. |
| `colors` | `boolean` | lecture, écriture | détecté | Le shell écrit-il des couleurs ? Détecté au démarrage : vrai si la sortie est un terminal qui affiche au moins 8 couleurs et si `NO_COLOR` est absente ou vide. Modifiable : `$powerj.colors = false`. |

- **Blocs** : `prompt`, `title` et `transientPrompt` n'acceptent qu'un bloc qui déclare exactement un paramètre, ou
  `null`. Tout le reste est refusé à l'affectation, avec un message qui montre la forme attendue :
  `$powerj.prompt takes a block with one parameter, such as { p -> "PJ> " }` (de même pour `title` et
  `transientPrompt`) : un texte, un bloc sans paramètre déclaré (`{ "PJ> " }`), un bloc à deux paramètres.
- **Délais** : une durée inférieure à 1 ms ou supérieure à 10 s est refusée à l'affectation, avec un message qui donne
  les bornes.

Les autres propriétés de `$powerj` (`debug`, `version`, `profile`, réglages des autres features) sont décrites dans les
fiches des features concernées.

### 3.4 Le paramètre des blocs : `PromptContext`

Les blocs de `prompt`, `title` et `transientPrompt` reçoivent un objet `PromptContext` :

| Composant | Type | Valeur |
|---|---|---|
| `directory` | `Path` | Le répertoire courant au moment de l'évaluation. |
| `time` | `Instant` | L'instant de l'évaluation : l'affichage de l'invite pour `prompt` et `title`, la validation de la ligne pour `transientPrompt`. |

D'autres composants pourront lui être ajoutés sans casser les blocs existants.

### 3.5 Invite configurable : `$powerj.prompt`

- Quand `$powerj.prompt` contient un bloc, le shell l'évalue avant chaque invite et à chaque changement de mode
  (Alt+V, Alt+P) ; l'invite est `String.valueOf` de ce qu'il renvoie. Exemple :
  `$powerj.prompt = { p -> "λ " + p.directory.fileName + " $ " }` ; une invite fixe : `{ p -> "λ " }`.
- Fonctionnement repris de la v1 :
  - évaluation **hors de toute ligne** : `$?`, `$exit`, `$last` et `$errors` ne changent pas, et le bloc peut afficher
    le statut de la ligne précédente ;
  - les `%` sont affichés tels quels ;
  - **invite qui ne bloque jamais** : si le bloc lève une exception, renvoie `null`, dépasse `$powerj.promptTimeout`
    ou est interrompu par Ctrl+C, l'invite par défaut est affichée pour cette ligne et un message, sous la ligne en
    cours de saisie, dit pourquoi (stack trace Java si `$powerj.debug`) ; il revient à chaque ligne tant que le bloc échoue.
    Une évaluation encore en cours depuis la ligne précédente n'est pas relancée.
- Le cas « `$prompt` n'est pas un bloc » de la v1 disparaît : le setter le refuse à l'affectation (3.3).

### 3.6 Couleurs : la classe `Ansi`

- Une classe de PowerJ, **`Ansi`, importée par défaut** comme les paquets du JDK (feature 31), disponible dans le shell
  interactif, dans les scripts et avec `-c`, et pour les cmdlets des modules (elle appartient à `powerj-api`).
- Méthodes statiques, qui acceptent n'importe quelle valeur (`String.valueOf`) : `green`, `red`, `yellow`, `blue`,
  `magenta`, `cyan`, `white`, `black`, `gray`, `color(n, x)` (`n` de 0 à 255), `bold`, `dim`, `italic`, `underline`.
  Chacune ne referme que sa propre couleur ou son propre style : les appels s'imbriquent
  (`Ansi.bold(Ansi.red("✗"))`).
- Quand `$powerj.colors` est faux, elles rendent le texte tel quel.
- Dans l'invite, l'éditeur de ligne ne compte pas les séquences ANSI dans la largeur de l'invite.

### 3.7 Titre de la fenêtre : `$powerj.title`

- Quand `$powerj.title` contient un bloc, le shell interactif l'évalue **en arrière-plan**, dans un virtual thread, une
  fois l'invite affichée : l'invite apparaît et la saisie est possible sans attendre le bloc. Quand le bloc a fini, le
  shell écrit `String.valueOf` du résultat comme titre de la fenêtre du terminal (séquence OSC 0 ; titre de la console
  sous Windows). Exemple : `$powerj.title = { p -> "PowerJ — " + p.directory.fileName }`.
- L'écriture du titre ne déplace pas le curseur et ne se voit pas dans la ligne en cours de saisie ; elle est
  synchronisée avec l'éditeur de ligne, pour que ses octets ne se mêlent pas à un réaffichage de la ligne.
- Le bloc s'exécute hors de toute ligne, comme celui de `$powerj.prompt` : il ne change ni `$?`, ni `$exit`, ni
  `$last`, ni `$errors`. Il peut encore tourner quand une ligne commence : il continue, jusqu'à son délai.
- Délai : `$powerj.titleTimeout`. Une évaluation encore en cours n'est pas relancée à l'invite suivante. Si le bloc
  échoue, renvoie `null` ou dépasse son délai, le titre ne change pas et un message sous la ligne en cours de saisie dit
  pourquoi (`$powerj.title failed: …`).
- Les caractères de contrôle du texte (saut de ligne, échappement) sont retirés : ils casseraient la séquence.
- Le titre que le terminal avait avant que PowerJ ne le change est rétabli quand `$powerj.title` repasse à `null` et
  quand le shell se termine, si le terminal le permet (stack de titres de xterm, titre de la console sous Windows) ;
  sinon, le dernier titre écrit reste.
- Rien n'est écrit en mode non interactif ni sur un terminal « dumb ».

### 3.8 Invite transitoire : `$powerj.transientPrompt`

- Quand `$powerj.transientPrompt` contient un bloc, une ligne validée est réaffichée, avant de s'exécuter, avec le
  texte du bloc à la place de son invite. L'écran garde ainsi les lignes passées sous une forme courte, l'invite
  complète ne figurant que sur la ligne en cours de saisie. Avec
  `$powerj.transientPrompt = { p -> LocalTime.ofInstant(p.time, ZoneId.systemDefault()).withNano(0) + " > " }` :

  ```text
  14:02:11 > cd dev
  14:02:15 > ls -r --filter *.java
  …
  [normal] ~/dev> █
  ```

- Le bloc est évalué quand la ligne est validée (Entrée), hors de toute ligne (il voit encore le `$?` de la ligne
  précédente), et Ctrl+C l'interrompt. La commande démarre quand il a fini, au plus `$powerj.transientPromptTimeout`
  après l'Entrée : un programme natif écrit directement dans le terminal, et une ligne ne peut plus être réécrite
  au-dessus de sa sortie.
- Si `$powerj.transientPrompt` est `null`, ou si le bloc échoue, renvoie `null` ou dépasse son délai, la ligne garde
  son invite d'origine ; en cas d'échec, un message sous la ligne suivante dit pourquoi.
- Il s'applique aussi à une ligne vide et à une saisie abandonnée par Ctrl+C. Dans une saisie sur plusieurs lignes,
  seule la première ligne change d'invite ; les lignes de continuation gardent `>> ` (feature 02).
- Uniquement dans le shell interactif, avec un éditeur de ligne (pas sur un terminal « dumb »).

## 4. Critères d'acceptation

- Démarrage : `powerj` sans module en erreur et sans profil qui affiche quelque chose n'affiche que l'invite, par
  exemple `[normal] ~/dev> `.
- `powerj --version` affiche `PowerJ <version> (Java 25)` et sort avec le code 0.
- `help` affiche en première ligne `PowerJ <version> (Java 25)`, puis les commandes internes, puis les cmdlets
  intégrées par catégorie ; avec le module `greet` chargé, une section `greet` le liste après elles.
- Avec `HOME=/home/yves` : dans `/home/yves/dev`, l'invite est `[normal] ~/dev> ` ; dans `/home/yves`,
  `[normal] ~> ` ; dans `/home/yves2`, `[normal] /home/yves2> ` ; dans `/opt`, `[normal] /opt> `. Après
  `env --set HOME /opt` puis `cd /opt/x` : `[normal] ~/x> `.
- Alt+V affiche `[preview] ~/dev> ` ; Alt+V puis Alt+P affiche `[perf] ~/dev> ` ; Alt+P revient à
  `[normal] ~/dev> ` ; la ligne en cours de saisie est conservée.
- `$powerj.prompt = { p -> "λ " + p.directory.fileName + " $ " }` donne `λ dev $ ` et suit `cd`, comme
  `$powerj.setPrompt({ p -> "λ " + p.directory.fileName + " $ " })`.
- `$powerj.prompt = { p -> "fix> " }` donne `fix> ` ; `$powerj.prompt = null` redonne l'invite par défaut.
- `$powerj.prompt = "PJ> "`, `$powerj.prompt = { "PJ> " }` et `$powerj.prompt = { (a, b) -> "PJ> " }` sont refusés
  immédiatement, avec un message qui montre la forme `{ p -> … }` ; l'invite ne change pas.
- `$powerj.prompt = { p -> $powerj.mode + "> " }` donne `normal> `, puis `preview> ` après Alt+V, `perf> ` après
  Alt+P.
- `$powerj.prompt = { p -> p.time.getClass().simpleName + "> " }` donne `Instant> `.
- `$powerj.mode = "perf"` est refusé (propriété en lecture seule) ; `$powerj = 1` est refusé.
- `$powerj.promptTimeout = Duration.ofMillis(50)` puis `$powerj.prompt = { p -> Thread.sleep(2000) }` : l'invite par
  défaut, et sous la ligne `$powerj.prompt took longer than 50 ms…`. `$powerj.promptTimeout = Duration.ofSeconds(20)`
  et `$powerj.promptTimeout = Duration.ZERO` sont refusés, avec les bornes.
- Après `sh -c "exit 3"`, `$powerj.prompt = { p -> "[" + $exit + "] > " }` donne `[3] > ` et `$exit` vaut toujours 3.
- `$powerj.promptTimeout = 2s` est refusé : `2s` n'est pas un littéral (D-08).
- `powerj -c 'Ansi.green("ok")'` affiche `ok` en vert dans un terminal, et `ok` sans séquence ANSI quand la sortie est
  redirigée (`powerj -c 'Ansi.green("ok")' > f.txt`).
- `NO_COLOR=1 powerj` : `$powerj.colors` vaut `false` et `Ansi.red("x")` donne `x` ; après `$powerj.colors = true`,
  `Ansi.red("x")` est rouge.
- Un profil v1 qui contient `$prompt = { "x> " }` ne change pas l'invite (pas de compatibilité).
- `$powerj.title = { p -> "PowerJ — " + p.directory.fileName }` : le titre de l'onglet devient `PowerJ — dev` et suit
  `cd` ; `$powerj.title = null`, puis `exit`, rendent au terminal son titre d'origine (xterm, Windows Terminal).
- `$powerj.title = { p -> Thread.sleep(1500); "lent" }` : l'invite apparaît aussitôt et l'on peut taper ; le titre
  devient `lent` environ 1,5 s plus tard. Avec `$powerj.titleTimeout = Duration.ofMillis(200)`, le titre ne change pas
  et un message sous la ligne dit que le délai est dépassé.
- `$powerj.transientPrompt = { p -> "> " }`, puis `cd dev` et `pwd` : l'écran montre `> cd dev`, `> pwd` et sa sortie,
  puis `[normal] ~/dev> ` ; `$powerj.transientPrompt = null` remet l'invite complète sur les lignes suivantes.
- `$powerj.transientPrompt = { p -> Thread.sleep(5000); "> " }` : à l'Entrée, la commande démarre environ 100 ms plus
  tard (`transientPromptTimeout`), et la ligne garde son invite d'origine.
- `powerj -c '$powerj.title = { p -> "x" }; 1'` affiche `1` et n'écrit aucune séquence de titre.

## 5. Impacts (autres features, compatibilité, migration)

- **Compatibilité** : aucune avec la v1 (D-07). `$prompt`, `$POWERJ_MODE_CURRENT`, `$ansi`, `$debug`, `$profile` et
  `POWERJ_PROMPT_TIMEOUT_MS` n'ont plus de sens particulier en v2.
- **Feature 22 (modèle objet)** : affectation d'une propriété (01-D10), à détailler : champs publics, `Map`, records,
  affectation dans un bloc.
- **Feature 25 (variables)** : la variable `$powerj`, qui ne peut pas être réaffectée ; `$debug` et `$profile`
  disparaissent au profit de `$powerj.debug` et `$powerj.profile`.
- **Feature 28 (blocs)** : les blocs de l'invite doivent déclarer leur paramètre, sans `$_` implicite (01-D11). La
  feature 28 dira si cette règle devient générale, pour réduire les cas d'exception.
- **Feature 10 (`on-event`)** : ses gestionnaires reçoivent aussi un objet ; même question sur le paramètre obligatoire.
- **Features 31 et 34 (imports, portée de l'interop)** : `Ansi`, une classe de PowerJ importée par défaut et appelable
  depuis une expression, alors que l'interop v1 est limitée au JDK ; `PromptContext`, un type de PowerJ que les blocs
  reçoivent.
- **Feature 11 (sous-shell)** : `$powerj` est-il copié dans un `$( … )` (une modification y serait oubliée à la fin),
  ou partagé comme les autres objets ? À trancher avec la feature 11.
- **Features 16 et 17 (aperçu, perf)** : marqueur `[preview]`, `[perf]` ; leurs réglages `POWERJ_PREVIEW_*` deviennent
  des propriétés de `$powerj`.
- **Feature 16 (aperçu)** : en v1, une commande interne arrête l'aperçu ; `now` (D-09) ne change rien et doit pouvoir
  s'exécuter en aperçu, sinon un filtre `where { $_.modified > (now).minus(…) }` ne se prévisualise plus.
- **Feature 02 (saisie multi-ligne)** : l'invite transitoire ne remplace que l'invite de la première ligne.
- **Feature 06 (tilde)** : même dossier personnel pour l'abréviation de l'invite et pour l'expansion de `~`.
- **Feature 07 (profil)** : `$profile` devient `$powerj.profile`.
- **Features 10 (`on-event`), 40 (encodage), 41 (jokers)** : leurs réglages `POWERJ_*` de session deviennent des
  propriétés de `$powerj`.
- **Feature 59 (erreurs)** : `$debug` devient `$powerj.debug`.
- **Feature 60 (aide)** : nouvel en-tête et section des modules de `help` (01-D2) ; `now` y figure parmi les commandes
  internes (D-09).
- **Features 20, 26 et 27 (paramètres, littéraux, opérateurs)** : plus de littéraux de durée ni de taille (D-08) ;
  une option de type `Duration` reçoit un appel Java (`kill --timeout Duration.ofSeconds(10)`), et `now` devient une
  commande interne (D-09) : `(now).minus(Duration.ofDays(7))`.
- **Feature 65 (configuration)** : `POWERJ_HOME`, `POWERJ_LANG` et `NO_COLOR` restent des variables d'environnement.

## 6. Questions ouvertes

Aucune. Les points qui restent dépendent d'autres features (section 5).
