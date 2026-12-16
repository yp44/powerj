# 02 — Saisie multi-ligne

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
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
| 02-D3 | **Saut de ligne volontaire** : une touche insère un saut de ligne sans exécuter (touche exacte : question 2). | Écrire une longue commande ou un gros bloc sur plusieurs lignes. |
| 02-D4 | **Commentaires `#` à la manière de bash** : `#` commence un commentaire quand il commence un mot (en début de ligne ou après un blanc), hors des chaînes, jusqu'à la fin de la ligne ; partout : prompt, `profile.pj`, scripts, `-c`, sous-shell, et au milieu d'une commande sur plusieurs lignes. | Une seule règle ; permet `ls -r   # tous les fichiers` et la première ligne `#!/usr/bin/env powerj` d'un script. |

## 3. Spécification v2

*Projet : les points marqués « question n » attendent une réponse (section 6).*

### 3.1 Quand la saisie continue

À l'Entrée, la saisie est incomplète, et le shell affiche l'invite de continuation **`>> `** (fixe) en attendant la
suite, quand :

- la ligne se termine par `|`, `&&` ou `||` (blancs et commentaire de fin de ligne ignorés : `ls |   # puis` continue) ;
- une accolade `{`, une parenthèse `(` ou un crochet `[` reste ouvert ;
- une chaîne `"…"` ou un bloc de texte `"""…"""` n'est pas refermé.

Ne déclenchent pas de continuation : `\` en fin de ligne (`cd C:\` est complet), une apostrophe seule (`echo it's`),
`&` en fin de ligne (arrière-plan, feature 39). Ctrl+C pendant la continuation abandonne toute la saisie.

### 3.2 Saut de ligne volontaire

Une touche (question 2) insère un saut de ligne à la place du curseur, sans exécuter, même si la saisie est complète.
L'Entrée exécute ensuite toute la saisie, si elle est complète. Ce que vaut ce saut de ligne : question 1.

### 3.3 Commentaires

- `#` commence un **commentaire** quand il commence un mot : en début de ligne (après d'éventuels blancs) ou juste après
  un blanc. Le commentaire va jusqu'à la fin de la ligne et compte comme un blanc.
- Ne sont pas des commentaires : un `#` au milieu d'un mot (`a#b`, `http://exemple.org/#ancre`,
  `--format=%h#%s`), et un `#` dans une chaîne, un bloc de texte ou un caractère (`"#"`, `'#'`).
- La règle vaut partout : au prompt, dans `profile.pj`, les scripts `.pj` et `-c`, dans un sous-shell, et au milieu
  d'une commande sur plusieurs lignes (une ligne de commentaire après `ls |` est ignorée, et la commande continue).
- La première ligne d'un script peut donc être `#!/usr/bin/env powerj`.
- Dans un bloc `{ … }` : question 3. Ligne faite seulement d'un commentaire, au prompt : question 4.

### 3.4 Dans les fichiers

`profile.pj`, les scripts `.pj` et `-c` regroupent leurs lignes avec la même règle (3.1) ; les lignes vides et les
commentaires sont ignorés, entre deux commandes comme à l'intérieur d'une commande. Une commande encore incomplète à la
fin du fichier est une erreur, signalée avec sa ligne.

## 4. Critères d'acceptation

- `ls |` puis Entrée affiche `>> ` ; `where { f -> f.dir` puis Entrée affiche `>> ` ; `}` puis Entrée exécute toute la
  commande.
- `cd C:\` puis Entrée exécute la commande, sans `>> ` ; `echo it's` aussi.
- `"abc` puis Entrée affiche `>> ` ; `def"` puis Entrée affiche `abc`, un saut de ligne, `def`.
- Ctrl+C à l'invite `>> ` abandonne toute la saisie et revient à l'invite principale.
- `ls -r   # tous les fichiers` liste les fichiers ; `echo a#b` affiche `a#b` ; `echo "x # y"` affiche `x # y`.
- `ls |   # puis le filtre` puis Entrée affiche `>> `.
- Un script :

  ```text
  #!/usr/bin/env powerj
  # liste les gros fichiers
  ls -r |
      # plus de 1 Mo
      where { f -> f.size > 1024 * 1024 }
  ```

  s'exécute sans erreur et affiche les fichiers de plus de 1 Mo.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01** : l'invite transitoire ne remplace que l'invite de la première ligne ; les lignes de continuation
  gardent `>> ` (01-D18).
- **Feature 09 (mode non interactif)** : commentaires et première ligne `#!` dans les scripts.
- **Feature 11 (sous-shell)** : ses sauts de ligne sont des `;`, avec la même exception pour `|`, `&&`, `||` ; ses
  commentaires suivent 02-D4.
- **Feature 13 (historique)** : une saisie sur plusieurs lignes reste une seule entrée.
- **Feature 26 (chaînes, mots)** : D-10 simplifie la fin d'une chaîne ; `#` en début de mot n'est plus un caractère
  ordinaire.

## 6. Questions ouvertes

1. **Saut de ligne au niveau du shell** : en v1, il vaut un blanc. Avec le saut de ligne volontaire, et quand on colle
   plusieurs lignes (le texte collé arrive d'un bloc, puis l'Entrée l'exécute), `cd build` + saut de ligne +
   `mvn package` deviendrait `cd build mvn package`. Proposition : un saut de ligne hors d'un bloc, d'un groupe, d'une
   liste ou d'une chaîne **termine l'instruction**, comme `;`, sauf après `|`, `&&` ou `||` : la règle du sous-shell et
   des scripts, partout.
2. **Touche du saut de ligne volontaire** : Alt+Entrée est pris par Windows Terminal (plein écran). Proposition : lier
   la séquence Échap puis Entrée, que produit Alt+Entrée là où le terminal la laisse passer, et que l'on peut taper
   partout.
3. **Commentaires dans un bloc** : `#` vaut-il aussi dans un bloc écrit sur plusieurs lignes ? Et les commentaires
   Java (`//`, `/* */`) dans un bloc ?
4. **Ligne qui n'est qu'un commentaire, au prompt** : traitée comme une ligne vide (rien ne s'exécute, pas de
   gestionnaire `line-start`/`line-end`, `$?` inchangé), mais gardée dans l'historique (pour y noter quelque chose) ?
5. **Indentation automatique** des lignes de continuation dans un bloc ouvert ?
