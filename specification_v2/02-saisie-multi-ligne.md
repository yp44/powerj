# 02 — Saisie multi-ligne

| | |
|---|---|
| **Statut** | 🔄 Évolue |
| **Référence v1** | FR-02 (et FR-83 pour les sauts de ligne dans un sous-shell) ; recette [`step-1.md`](../docs/acceptance/step-1.md), scénarios 10 et 11 |
| **Code v1** | `powerj-shell` : `InputCompleteness` (la règle), `ShellParser` (la signale à JLine), `ShellReader` (invite `>> `), `Profile` (même règle pour `profile.pj` et les scripts) ; `powerj-core` : `Scanning.quotedEnd` (fin d'une chaîne), `Scanning.statementBreaks` (sous-shell) |

## 1. Fonctionnement en v1

### 1.1 Quand la saisie continue

À l'Entrée, la saisie est **incomplète**, et le shell affiche l'invite de continuation **`>> `** en attendant la suite,
quand :

- la ligne se termine par **`|`**, **`&&`** ou **`||`** (après suppression des blancs de fin) ;
- une **accolade** `{`, une **parenthèse** `(` ou un **crochet** `[` reste ouvert ;
- une **chaîne** `"…"` ou un **bloc de texte** `"""…"""` n'est pas refermé.

Ne déclenchent **pas** de continuation :

- une **barre oblique inverse** en fin de ligne : `cd C:\` reste une commande complète (pas de `\` de continuation à
  la bash) ;
- une **apostrophe** seule : `echo it's` est complet, `'` n'ouvre un caractère Java que s'il est refermé ;
- `&` en fin de ligne : c'est le lancement en arrière-plan (feature 39).

Un fermant sans ouvrant correspondant est ignoré par cette règle (l'erreur vient ensuite de l'analyse de la ligne).

### 1.2 Ce que devient le texte saisi

- Les lignes forment **une seule entrée** : le texte complet, sauts de ligne compris, est analysé et exécuté d'un bloc.
- À l'intérieur d'un bloc `{ … }`, d'un groupe `( … )` ou d'une liste `[ … ]`, un saut de ligne vaut un **blanc**.
  Après `|`, `&&` ou `||`, il relie la suite à ce qui précède.
- Une saisie ne contient donc jamais deux instructions séparées par un saut de ligne au niveau du shell : dès qu'une
  ligne est complète, elle s'exécute. Seul le sous-shell `$( … )` lit un saut de ligne comme un `;` (feature 11).
- La saisie va dans l'historique comme **une seule entrée** sur plusieurs lignes. Dans une saisie sur plusieurs lignes,
  ↑ et ↓ se déplacent d'abord d'une ligne à l'autre, puis parcourent l'historique.
- Ctrl+C pendant la continuation abandonne toute la saisie.

### 1.3 Même règle dans les fichiers

`profile.pj` et les scripts `.pj` (et `-c`) regroupent leurs lignes avec la même règle (`Profile.commands`) :

- une ligne vide, ou dont le premier caractère non blanc est `#`, est ignorée **entre deux commandes** ;
- une commande commencée continue sur les lignes suivantes tant qu'elle est incomplète ;
- une commande encore incomplète à la fin du fichier est exécutée telle quelle, et son erreur est signalée.

### 1.4 Écarts et limites relevés pendant la revue

- **Commentaires** : `#` n'est un commentaire qu'en début de ligne, dans un fichier (profil, script) et dans un
  sous-shell. Au prompt, `# texte` n'est pas un commentaire. Dans un fichier, une ligne `#` **au milieu** d'une commande
  sur plusieurs lignes (après `ls |`) n'est pas ignorée : elle est ajoutée à la commande. Il n'y a pas de commentaire en
  fin de ligne (`ls # liste`).
- **Invite de continuation** fixe (`>> `), non configurable ; elle ne dit pas ce qui manque (`}`, `"`, une commande).
- **Pas de saut de ligne volontaire** : on ne peut passer à la ligne que si la saisie est incomplète ; une longue
  commande complète ne peut pas être écrite sur plusieurs lignes à la main (sauf en terminant chaque ligne par `|`).
- **Interpolation** : la recherche de la fin d'une chaîne tient compte des `$( … )` qu'elle contient. Avec D-10 (pas
  d'interpolation en v2), un `"` dans `"…$(…)…"` termine la chaîne, et cette règle se simplifie.

## 2. Décision et justification

Décisions prises le 2026-12-16 :

| # | Décision | Justification |
|---|---|---|
| 02-D1 | **Règles de continuation conservées** : `\|`, `&&`, `\|\|` en fin de ligne ; `{`, `(`, `[`, `"`, `"""` ouverts ; pas de `\` de continuation, apostrophe seule et `&` final sans effet. | Simples ; l'absence de `\` de continuation garde les chemins Windows (`cd C:\`). |
| 02-D2 | **Invite de continuation fixe : `>> `**, non configurable. | Simplicité. |
| 02-D3 | **Saut de ligne volontaire** par la séquence **Échap puis Entrée**, que produit aussi Alt+Entrée dans les terminaux qui la laissent passer. | Écrire une longue commande ou un gros bloc sur plusieurs lignes ; Windows Terminal garde Alt+Entrée pour le plein écran, Échap puis Entrée marche partout. |
| 02-D4 | **Commentaires `#` à la manière de bash** : `#` commence un commentaire quand il commence un mot (en début de ligne ou après un blanc), hors des chaînes, jusqu'à la fin de la ligne ; partout : prompt, `profile.pj`, scripts, `-c`, sous-shell, au milieu d'une commande sur plusieurs lignes, et dans les blocs. | Une seule règle ; permet `ls -r   # tous les fichiers` et la première ligne `#!/usr/bin/env powerj` d'un script. |
| 02-D5 | **Un saut de ligne termine l'instruction**, comme `;`, hors d'un bloc, d'un groupe, d'une liste ou d'une chaîne, sauf après `\|`, `&&` ou `\|\|` : la même règle au prompt, dans les fichiers et dans le sous-shell. | En v1, un saut de ligne vaut un blanc au niveau du shell : plusieurs lignes collées, ou écrites avec le saut de ligne volontaire, formeraient une seule commande (`cd build mvn package`). |
| 02-D6 | **Pas de commentaires Java** (`//`, `/* */`), même dans un bloc : `#` est la seule forme. | Une seule syntaxe, moins d'exceptions. |
| 02-D7 | **Une ligne faite seulement d'un commentaire ne fait rien et ne va pas dans l'historique** : comme une ligne vide (pas d'exécution, pas de gestionnaire `line-start` ni `line-end`, `$?` inchangé). | Un commentaire ne fait rien. |
| 02-D8 | **Pas d'indentation automatique** des lignes de continuation. | Un confort qui gênerait le collage. |

## 3. Spécification v2

### 3.1 Quand la saisie continue

À l'Entrée, la saisie est incomplète, et le shell affiche l'invite de continuation **`>> `** (fixe) en attendant la
suite, quand :

- la ligne se termine par `|`, `&&` ou `||` (blancs et commentaire de fin de ligne ignorés : `ls |   # puis` continue) ;
- une accolade `{`, une parenthèse `(` ou un crochet `[` reste ouvert ;
- une chaîne `"…"` ou un bloc de texte `"""…"""` n'est pas refermé.

Ne déclenchent pas de continuation : `\` en fin de ligne (`cd C:\` est complet), une apostrophe seule (`echo it's`),
`&` en fin de ligne (arrière-plan, feature 39). Ctrl+C pendant la continuation abandonne toute la saisie.

### 3.2 Saut de ligne volontaire

- La séquence **Échap puis Entrée** insère un saut de ligne à la place du curseur, sans exécuter, même si la saisie est
  complète ; la nouvelle ligne commence par `>> `. L'Entrée exécute ensuite toute la saisie, si elle est complète.
- Les deux touches se tapent **l'une après l'autre** (Échap, on relâche, puis Entrée). C'est aussi ce qu'envoie
  **Alt+Entrée** à la plupart des terminaux : Alt+Entrée fonctionne donc là où le terminal la laisse passer (terminaux
  Linux ; Terminal et iTerm2 sur macOS quand Option sert de Méta). **Windows Terminal** garde Alt+Entrée pour le plein
  écran : on y tape Échap puis Entrée, ou l'on retire ce raccourci dans ses paramètres pour retrouver Alt+Entrée.

### 3.3 Ce que vaut un saut de ligne

- Hors d'un bloc `{ … }`, d'un groupe `( … )`, d'une liste `[ … ]`, d'une chaîne ou d'un bloc de texte, un saut de
  ligne **termine l'instruction**, comme `;` (feature 08) : une saisie de plusieurs lignes s'exécute comme
  `a ; b ; c`, chaque instruction même si la précédente a échoué.
- Après `|`, `&&` ou `||` (blancs, lignes vides et commentaires ignorés), le saut de ligne relie la ligne suivante à
  ce qui précède.
- Dans un bloc, un groupe ou une liste, un saut de ligne vaut un blanc (dans un bloc, les éléments restent séparés par
  `;`, feature 28).
- La règle est la même au prompt (lignes tapées avec le saut de ligne volontaire, ou collées), dans `profile.pj`, les
  scripts et `-c`, et dans un sous-shell `$( … )` (feature 11).
- Une saisie de plusieurs lignes reste **une** entrée : une seule entrée d'historique, un seul passage des
  gestionnaires `line-start` et `line-end`, une seule invite transitoire (sur sa première ligne).

### 3.4 Commentaires

- `#` commence un **commentaire** quand il commence un mot : en début de ligne (après d'éventuels blancs) ou juste après
  un blanc. Le commentaire va jusqu'à la fin de la ligne et compte comme un blanc.
- Ne sont pas des commentaires : un `#` au milieu d'un mot (`a#b`, `http://exemple.org/#ancre`, `--format=%h#%s`), et
  un `#` dans une chaîne, un bloc de texte ou un caractère (`"#"`, `'#'`).
- La règle vaut partout : au prompt, dans `profile.pj`, les scripts `.pj` et `-c`, dans un sous-shell, au milieu d'une
  commande sur plusieurs lignes (une ligne de commentaire après `ls |` est ignorée, et la commande continue), et dans
  un bloc `{ … }`.
- `//` et `/* */` ne sont pas des commentaires, même dans un bloc.
- La première ligne d'un script peut donc être `#!/usr/bin/env powerj`.
- Au prompt, une saisie faite seulement de commentaires et de blancs ne fait rien, comme une ligne vide : rien ne
  s'exécute, aucun gestionnaire `line-start` ni `line-end` ne tourne, `$?` ne change pas, et elle **ne va pas dans
  l'historique** (feature 13). Une commande suivie d'un commentaire (`ls   # liste`) y va en entier, commentaire
  compris.

### 3.5 Dans les fichiers

`profile.pj`, les scripts `.pj` et `-c` regroupent leurs lignes avec les mêmes règles (3.1, 3.3) ; les lignes vides et
les commentaires sont ignorés, entre deux commandes comme à l'intérieur d'une commande. Une commande encore incomplète
à la fin du fichier est une erreur, signalée avec sa ligne.

### 3.6 Indentation

Pas d'indentation automatique : une ligne de continuation commence là où l'utilisateur la commence.

## 4. Critères d'acceptation

- `ls |` puis Entrée affiche `>> ` ; `where { f -> f.dir` puis Entrée affiche `>> ` ; `}` puis Entrée exécute toute la
  commande.
- `cd C:\` puis Entrée exécute la commande, sans `>> ` ; `echo it's` aussi.
- `"abc` puis Entrée affiche `>> ` ; `def"` puis Entrée affiche `abc`, un saut de ligne, `def`.
- Ctrl+C à l'invite `>> ` abandonne toute la saisie et revient à l'invite principale.
- `cd build`, Échap, Entrée : une nouvelle ligne `>> ` ; `pwd` puis Entrée : la sortie est `…/build`, et l'historique
  contient une seule entrée, sur deux lignes. Alt+Entrée fait de même dans un terminal Linux.
- Coller les deux lignes `cd build` et `pwd`, puis Entrée : même résultat (pas de `cd build pwd`).
- Coller `sh -c "exit 3"` et `"suite"`, puis Entrée : `suite` est affiché (comme avec `;`).
- `ls |`, Entrée, une ligne vide, Entrée, `where { f -> f.dir }`, Entrée : la commande s'exécute.
- `ls -r   # tous les fichiers` liste les fichiers ; `echo a#b` affiche `a#b` ; `echo "x # y"` affiche `x # y`.
- `ls |   # puis le filtre` puis Entrée affiche `>> `.
- Au prompt, `# note` ne fait rien : `$?` ne change pas, aucun gestionnaire `line-start` ne tourne, et ↑ ne rappelle
  pas `# note` mais la commande d'avant. `ls   # liste`, lui, est rappelé en entier par ↑.
- Dans un bloc :

  ```text
  ls | where { f ->
      # seulement les gros fichiers
      f.size > 1024 * 1024 }
  ```

  ne garde que les fichiers de plus de 1 Mo ; `ls | where { f -> f.dir // dossiers }` est une erreur de syntaxe.
- Un script :

  ```text
  #!/usr/bin/env powerj
  # liste les gros fichiers
  ls -r |
      # plus de 1 Mo
      where { f -> f.size > 1024 * 1024 }
  ```

  s'exécute sans erreur et affiche les fichiers de plus de 1 Mo.
- Une ligne de continuation n'est pas indentée automatiquement.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01** : l'invite transitoire ne remplace que l'invite de la première ligne ; les lignes de continuation
  gardent `>> ` (01-D18).
- **Feature 08 (enchaînement)** : le saut de ligne devient un séparateur d'instructions, comme `;` (02-D5).
- **Feature 09 (mode non interactif)** : commentaires et première ligne `#!` dans les scripts.
- **Feature 10 (`on-event`)** : pas de `line-start` ni de `line-end` pour une ligne de commentaire ; un seul passage
  pour une saisie de plusieurs lignes.
- **Feature 11 (sous-shell)** : même règle de saut de ligne et de commentaires ; le cas particulier du sous-shell
  disparaît.
- **Feature 12 (édition de ligne)** : la séquence Échap puis Entrée.
- **Feature 13 (historique)** : une saisie sur plusieurs lignes reste une seule entrée ; une saisie faite seulement de
  commentaires n'y va pas.
- **Feature 16 (aperçu)** : avec plusieurs instructions dans une saisie, l'aperçu doit dire laquelle il montre
  (celle du curseur).
- **Feature 26 (chaînes, mots)** : D-10 simplifie la fin d'une chaîne ; `#` en début de mot n'est plus un caractère
  ordinaire.
- **Feature 28 (blocs)** : commentaires `#` dans un bloc, pas de `//` ni `/* */`.

## 6. Questions ouvertes

Aucune.
