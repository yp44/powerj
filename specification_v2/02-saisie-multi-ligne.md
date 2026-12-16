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

*À décider.*

## 3. Spécification v2

*À écrire une fois la décision prise.*

## 4. Critères d'acceptation

*À écrire.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01** : l'invite transitoire ne remplace que l'invite de la première ligne ; les lignes de continuation
  gardent la leur (01-D18).
- **Feature 11 (sous-shell)** : ses sauts de ligne sont des `;`, avec la même exception pour `|`, `&&`, `||`.
- **Feature 26 (chaînes)** : D-10 simplifie la fin d'une chaîne.

## 6. Questions ouvertes

1. **Règles de continuation** : conserver `|`, `&&`, `||` en fin de ligne, `{`, `(`, `[`, `"`, `"""` ouverts, et pas
   de `\` de continuation ?
2. **Invite de continuation** : garder `>> ` fixe, ou une propriété `$powerj.continuationPrompt` (un bloc à un
   paramètre, comme les autres invites) ?
3. **Saut de ligne volontaire** : une touche (Alt+Entrée) qui insère un saut de ligne sans exécuter, pour écrire une
   longue commande sur plusieurs lignes ?
4. **Commentaires** : où `#` commence-t-il un commentaire ? Partout en début de ligne (prompt, fichiers, y compris au
   milieu d'une commande sur plusieurs lignes) ? En fin de ligne, au début d'un mot (`ls # liste`, comme bash) ?
