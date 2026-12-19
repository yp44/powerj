# 08 — Enchaînement de commandes

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-04c (et FR-75 pour `&`, FR-83 pour le sous-shell, FR-82 pour les handlers `err`) |
| **Document de travail** | [Ordonnancement : `;`, `&&`, `\|\|`, `\|`, `( )`, `&`](08-enchainement-de-commandes-discussion.md) — la discussion en cours, qui reprend les questions du §6 |
| **Code v1** | `powerj-core` : `Connector` (`ALWAYS`, `IF_SUCCESS`, `IF_FAILURE`), `Ast.Step`, `Parser.script` et `Parser.statement`, `Interpreter.runSteps` et `Interpreter.statement`, `PipelineExecutor` (succès d'un pipeline, d'une expression), `CmdletRunner` (`hadErrors`) |

## 1. Fonctionnement en v1

### 1.1 Syntaxe

| Syntaxe | Effet |
|---|---|
| `a ; b` | `a`, puis `b` quel que soit le résultat. Un saut de ligne vaut `;` (02-D5). |
| `a && b` | `b` seulement si `a` a réussi. |
| `a \|\| b` | `b` seulement si `a` a échoué. |
| `a & b` | `a` (une commande native) démarre en arrière-plan, puis `b` s'exécute aussitôt (feature 39). |

- Une instruction est un pipeline, avec une affectation facultative (`$x = …`).
- Les connecteurs ont la même priorité et se lisent de gauche à droite, comme en bash : `a || b && c` exécute `c` si
  `a || b` a réussi. `false || false && echo fin` n'affiche pas `fin`.
- Un `;` en trop est ignoré (`echo a;; echo b`). `&& echo a` donne `syntax: "&&" without a command before it`. Avec
  `-c`, `echo a &&` donne `syntax: command expected after "&&"` ; au prompt, la ligne continue (feature 02).
- Dans un bloc `{ }`, `&&` et `||` sont les opérateurs logiques de Java.
- Un groupe `( … )` contient un seul pipeline : `(cd sub && $cwd)` est une erreur de syntaxe. Le sous-shell `$( … )`
  contient une liste d'instructions enchaînées de la même façon (feature 11).

### 1.2 Succès d'une instruction

| Instruction | Elle réussit si |
|---|---|
| Commande native | son code de sortie est 0. |
| Cmdlet | elle ne signale aucune erreur, même non bloquante : `ls a.txt absent.txt` liste `a.txt`, affiche `ls: not found: absent.txt`, et échoue. |
| Commande interne | elle ne lève pas d'erreur : `cd absent` échoue. |
| Expression | sa valeur n'est pas le `Boolean` `false` : `null`, `"false"` et `List.of(false)` réussissent. |
| Pipeline | son dernier étage réussit et aucun autre étage n'a d'erreur bloquante : `sh -c "exit 1" \| cat` réussit (comme bash sans `pipefail`). |
| Affectation | sa valeur réussit : `$x = false` échoue. |
| `cmd &` | `cmd` a démarré. |

- Une ligne qui ne se lit pas (erreur de syntaxe) échoue, et rien ne s'exécute.
- `$?` est le succès de la dernière instruction exécutée, un `Boolean` ; `$exit` le code de la dernière commande native.
- Les handlers `err` (feature 10) tournent pour une erreur ou une commande native en échec, pas pour une valeur `false`.
  `powerj -c 'false'` rend pourtant le code 1.
- Ctrl+C annule les instructions qui restent, quel que soit leur connecteur (feature 03).

### 1.3 `&`

- `&` ne s'applique qu'aux commandes natives (feature 39), et seulement à l'instruction qui le précède :
  `sleep 1 && echo x &` exécute `sleep 1` au premier plan, puis `echo x` en arrière-plan. Bash, lui, met
  `sleep 1 && echo x` entier en arrière-plan.
- L'instruction suivante s'exécute comme après `;`.
- Sur une cmdlet, l'erreur n'arrive qu'à l'exécution, et la ligne continue : `ls & echo apres` affiche
  `& only applies to native commands (programs), not to cmdlets, built-in commands or expressions`, puis `apres`.
- `$j = sleep 1 &` est une erreur de syntaxe : la sortie d'une commande en arrière-plan ne peut pas être affectée.

### 1.4 Écarts et limites relevés pendant la revue

- **Un `Boolean` testé est affiché** : `Files.exists(Path.of("build")) || mkdir build` affiche `false` avant de créer
  le dossier ; `true && false || echo rattrape` affiche `true`, `false`, puis `rattrape`. En bash,
  `[ -d build ] || mkdir build` n'affiche rien.
- **Affecter `false` est un échec** : après `$found = Files.exists($p)`, `$?` est faux ; `$found = false && echo x`
  n'affiche rien ; `powerj -c '$found = Files.exists($p)'` rend 1 quand le fichier n'existe pas.
- **Pas de négation en début de ligne** : `!Files.exists(Path.of("x")) && …` est une expansion d'historique au prompt
  (feature 13) et donne `unknown command: !Files.exists` avec `-c`. Il faut écrire `(!Files.exists(…))` ou
  `Files.notExists(…)`.
- **`>` hors d'un bloc est une redirection** (feature 29) : `$n > 1 && echo grand` écrit `$n` dans un fichier nommé `1`,
  puis affiche `grand`. `($n > 1) && echo grand` compare.
- **`&` ne porte que sur la dernière instruction**, contrairement à bash, et son refus sur une cmdlet n'arrête pas la
  ligne.
- **La spécification v1 et le code divergent** : FR-04c dit qu'une cmdlet réussit « sans erreur bloquante », le code la
  fait échouer dès qu'elle signale une erreur.

## 2. Décision et justification

*À compléter après la discussion.*

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 02 (saisie multi-ligne)** : le saut de ligne vaut `;` (02-D5) ; continuation après `&&` et `||`.
- **Feature 03 (Ctrl+C)** : les instructions qui restent ne s'exécutent pas.
- **Feature 10 (handlers)** : quand un échec fait tourner les handlers `err`.
- **Feature 11 (sous-shell)** : son succès est celui de sa dernière instruction.
- **Feature 25 (variables)** et **feature 37 (métadonnées d'exécution)** : `$?`, `$exit`.
- **Feature 39 (arrière-plan)** : `&`.

## 6. Questions ouvertes

1. **Syntaxe** : on garde `;`, `&&`, `||` comme en v1 (même priorité, de gauche à droite, mêmes erreurs de syntaxe) ?
   Je le recommande.
2. **Définition du succès** : on garde le tableau 1.2 ? En particulier :
   - une cmdlet qui signale une erreur non bloquante échoue (`ls a.txt absent.txt`) ;
   - seule la valeur `false` fait échouer une expression (`null` et `"false"` réussissent) ;
   - un pipeline réussit comme son dernier étage, sans `pipefail` ;
   - une valeur `false` ne fait pas tourner les handlers `err`.

   Je recommande de tout garder : `pipefail` ferait échouer `yes | head`.
3. **`Boolean` testé non affiché** : une valeur `Boolean` suivie de `&&` ou `||` sert de condition et n'est pas
   affichée. `Files.exists(Path.of("build")) || mkdir build` n'affiche que ce que renvoie `mkdir`. En fin de ligne ou
   avant `;`, elle reste affichée. Je le recommande.
4. **Succès d'une affectation** :
   - a) comme en v1, celui de la valeur : `$found = Files.exists($p)` échoue si le fichier n'existe pas ;
   - b) une affectation réussit sauf erreur ou commande native en échec, quelle que soit la valeur :
     `$found = Files.exists($p)` réussit, `$out = git status` échoue hors d'un dépôt (comme `x=$(false)` en bash).

   Je recommande b).
5. **Négation** : on n'ajoute rien (`Files.notExists(…)`, `(!…)` ou `||` suffisent), ou on veut une négation d'une
   commande comme `! cmd` en bash ? `!` en début de ligne est aujourd'hui l'expansion d'historique (feature 13). Je
   recommande de ne rien ajouter.
6. **`&`** :
   - on garde `&` sur la seule instruction qui le précède (`sleep 1 && echo x &` : seul `echo x` part en arrière-plan),
     au lieu de toute la chaîne comme en bash ?
   - `&` après une cmdlet, une commande interne ou une expression : la ligne est refusée avant que rien ne s'exécute,
     au lieu d'une erreur qui laisse la suite s'exécuter ?

   Je recommande oui aux deux ; les autres détails de `&` vont à la feature 39.
