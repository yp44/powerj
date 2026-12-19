# 08 (document de travail) — Ordonnancement : `;`, `&&`, `||`, `|`, `( )`, `&`

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Fiche liée** | [08 — Enchaînement de commandes](08-enchainement-de-commandes.md) |
| **Objet** | Arriver à une spécification complète et cohérente de l'ordonnancement d'une ligne : connecteurs `;`, `&&`, `\|\|`, `&`, pipeline `\|`, groupe `( … )`, statut d'exécution (`$?`) et circulation des objets. |

## 0. Mode d'emploi

- Ce document part de la **pseudo-spécification du commanditaire** (§1), recopiée sans changement de fond. Suivent un
  rappel de la v1 (§2), l'analyse (§3), des propositions de rédaction (§4), les **questions numérotées** (§5) et le
  journal des décisions (§6).
- Les réponses se donnent **dans la pull request**, en citant le numéro : `Q4 : b`, `Q9 : oui, mais…`. Chaque
  réponse est reportée ici : la question passe au journal (§6), et les propositions du §4 sont corrigées en
  conséquence.
- Un numéro de question ne change jamais. Une question nouvelle, née d'une réponse, prend le numéro suivant.
- Quand il n'y a plus de question ouverte, le résultat est reporté dans la fiche 08 (sections 2 à 4), et ce document
  est supprimé (voir Q0).

## 1. Pseudo-spécification du commanditaire

> Texte d'origine. Seule la mise en forme Markdown est corrigée : listes imbriquées, et `|` échappés dans les tableaux
> pour qu'ils s'affichent.

### Spécification — Enchaînement de commandes par `|`, `&&` et `||`

Cette spécification définit la grammaire, la précédence, l'associativité, la sémantique d'exécution et le comportement
du flux d'objets lors de la combinaison des opérateurs de pipeline (**`|`**) et de chaîne conditionnelle (**`&&`**,
**`||`**), en référence à **PowerShell 7+** (et parallèles POSIX), dont powerj s'inspire.

#### 1. Règles fondamentales

- **`|` (Pipeline / flux de données)**
  - **Priorité :** haute (supérieure à `&&` et `||`), associativité gauche à droite.
  - **Flux :** connecte la sortie de gauche à l'entrée de la **première commande** de la branche droite (objets .NET en
    PowerShell et powerj, flux octets en POSIX).
  - **État :** reflète le succès ou l'échec de la chaîne selon les règles d'erreurs/terminaison du shell.
- **`&&` (ET conditionnel)**
  - **Priorité :** moyenne (égale à `||`, inférieure à `|`), associativité gauche à droite.
  - **Activation :** exécute la droite uniquement si l'unité gauche a réussi.
  - **Flux :** ne réinjecte pas les objets du flux d'origine dans la commande de droite et ne coupe pas ce qui a déjà
    été émis en aval.
- **`||` (OU conditionnel / repli)**
  - **Priorité :** moyenne (égale à `&&`, inférieure à `|`), associativité gauche à droite.
  - **Activation :** exécute la droite uniquement si l'unité gauche a échoué.
  - **Flux :** la commande de repli ne reçoit aucun objet du pipeline précédent (sauf si parenthésée à l'intérieur d'un
    `|`).
- **`( ... )` (Groupement)**
  - **Priorité :** maximale ; redéfinit le périmètre du pipe et l'ordre d'évaluation.

> **Règle d'or PowerShell 7+ :** `&&` et `||` évaluent l'**état d'exécution**, pas un booléen retourné
> (`$true`/`$false`). Un appel qui renvoie `$false` sans erreur ne déclenche pas `||`. Powerj uniformise la valeur de
> retour dans une `$?` qui contient un record de type ExcutionStatus. Cet objet contient plusieurs attributs :
>
> - **success** : boolean, true si la dernière command est en succès, peu importe si c'était une commande native, une
>   cmdlet ou une instruction java
> - **instructionType** : enum(NATIVE, CMDLET, JAVA)
> - **nativeStatus** : code de retour d'une commande native
> - **cmdletStatus** : code de retour d'une cmdlet
> - **Exception** : Exception lancée par une cmdlet ou une instruction java
>
> Ainsi les `&&` et `||` vérifie just `$?.success`

#### 2. Hiérarchie grammaticale

1. Groupements `( ... )`
2. Pipelines `|`
3. Chaînes conditionnelles `&&` et `||` (gauche à droite)

Équivalences directes :

- `A | B && C` = `(A | B) && C`
- `A | B || C` = `(A | B) || C`
- `A && B || C` = `(A && B) || C`

#### 3. Matrice exhaustive des cas génériques (`A`, `B`, `C`, `D`)

| Expression | Lecture / Ordre | Qui reçoit le pipe | Erreur en cours de route |
| --- | --- | --- | --- |
| `A \| B` | `A` produit, `B` consomme en streaming | `B` (flux de `A`) | Objets déjà émis possibles ; suite coupée |
| `A && B` | `A`, puis `B` si OK | Aucun | `B` ignoré si `A` échoue |
| `A \|\| B` | `A`, puis `B` si KO | Aucun | `B` ignoré si `A` réussit ; échec si `B` échoue |
| `A \| B \| C` | `(A \| B) \| C` : `A` -> `B` -> `C` | `B` reçoit `A` ; `C` reçoit `B` | Propagation coupée ; objets déjà passés non annulés |
| `A && B && C` | `(A && B) && C` | Aucun | Court-circuit au premier échec |
| `A \|\| B \|\| C` | `(A \|\| B) \|\| C` | Aucun | Arrêt au premier succès ; échec si `C` échoue |
| `A && B \|\| C` | `(A && B) \|\| C` | Aucun | `C` si `A` ou `B` échoue ; sauté si les deux réussissent |
| `A \|\| B && C` | `(A \|\| B) && C` | Aucun | `C` si `A` réussit ou si `B` sauve `A` |
| `A \| B && C` | `(A \| B) && C` | `B` (`C` : rien) | Si `A` ou `B` échoue, `C` sauté ; pas de rejeu |
| `A \| B \|\| C` | `(A \| B) \|\| C` | `B` (`C` : rien) | Si `A` ou `B` échoue, `C` démarre sans flux |
| `A \| (B && C)` | `A` alimente `B` ; si `B` OK, `C` | Seul `B` (`C` : rien) | Si `B` échoue, `C` sauté et reste non transmis |
| `A \| (B \|\| C)` | `A` alimente `B` ; si `B` KO, `C` | Seul `B` (`C` : rien) | Objets lus non rejoués ; reste non transmis |
| `(A && B) \| C` | `A` -> `B` (si OK) -> pipe vers `C` | `C` (objets de `A` puis `B`) | Si `A` échoue avant émission, `C` ne reçoit rien |
| `(A \|\| B) \| C` | `A` (ou `B` si KO) -> pipe vers `C` | `C` (`A`, puis `B` si repli) | Interruption selon gravité ; reste perdu |
| `(A \|\| B) \| (C \|\| D)` | `(A/B)` alimente `C` ; si `C` KO, `D` | Seul `C` (`D` : rien) | Si `C` échoue à mi-parcours, reste non routé |
| `(A && B) \| (C && D)` | `(A/B)` alimente `C` ; si `C` OK, `D` | Seul `C` (`D` : rien) | Si `A` ou `C` échoue, `D` ne démarre pas |
| `(A \|\| B) \|\| (C && D)` | `A` -> `B` (si KO) -> `C` (si KO) -> `D` | Aucun | Bascule `A` -> `B` -> `C` ; échec de `D` coupe la fin |

#### 4. Invariants et bonnes pratiques

- **Pas de rejeu du flux :** un repli ne rejoue jamais les objets déjà consommés.
- **Repli isolé :** dans `X | Y || Z`, `Z` n'est pas un second consommateur du pipe de `X`.
- **Lisibilité en production :** parenthéser explicitement dès qu'il y a plus de deux opérateurs distincts, ou préférer
  `if` / `try-catch`.

## 2. Rappel : ce que fait la v1

Le détail est dans la [fiche 08](08-enchainement-de-commandes.md), §1. Les points qui comptent pour cette discussion :

- **Grammaire** (`docs/SPECIFICATION.md` §12.1) : `script = line { (";" | "&&" | "||" | "&") line }`, et
  `pipeline = stage { "|" stage }`. Un groupe `( … )` ne contient qu'**un seul pipeline** : `(cd sub && $cwd)` est une
  erreur de syntaxe. Une liste d'instructions entre parenthèses n'existe que dans le sous-shell `$( … )`, qui travaille
  sur une copie de l'état (feature 11).
- **Une cmdlet échoue dès qu'elle signale une erreur, même non bloquante, et même avec `--on-error silent`**
  (`CmdletRunner` : `hadErrors` passe à vrai avant le `switch` sur `onError`). La spécification v1 dit l'inverse
  (« sans erreur bloquante ») : c'est l'écart déjà relevé dans la fiche 08, §1.4.
- **Un pipeline réussit comme son dernier étage**, si aucun autre étage n'a eu d'erreur bloquante :
  `sh -c "exit 1" | cat` réussit (bash sans `pipefail`).
- **Une expression échoue si sa valeur est le `Boolean` `false`** : c'est ce qui permet aujourd'hui
  `Files.exists(Path.of("build")) || mkdir build`.
- **Un étage arrêté par l'étage suivant n'est pas en échec** (FR-68b) : `git log | first 5` réussit, et le code de
  sortie de `git` n'est pas noté dans `$exit`.
- **Entre deux commandes natives, les octets passent par des pipes du système** (`NativeRunner` :
  `ProcessBuilder.startPipeline`) : le shell ne voit pas passer les données.
- **`$?` est un `Boolean`.** Il est lu tel quel par `$powerj.prompt` (`$? ? "" : "✗ "`, feature 01).
- **Décisions transverses déjà prises** : pas de `if`, `foreach` ni de fonctions en v2 (**D-05**) ; variables
  automatiques en lecture seule (**D-12**) ; configuration dans `$powerj` (**D-06**) ; saut de ligne = `;` (**02-D5**) ;
  Ctrl+C annule les instructions qui restent (feature 03).

## 3. Analyse

### 3.1 Ce qui est bon

- **La précédence est la bonne** : `|` avant `&&`/`||`, et `&&`/`||` de même priorité, de gauche à droite. C'est le
  cas en bash comme en PowerShell 7 : aucune surprise pour l'utilisateur, et c'est déjà le comportement de la v1.
- **Séparer le statut de la valeur** (la règle d'or) est le bon principe pour un shell objet : une valeur qui passe dans
  le pipeline est une donnée, pas un code de retour. `$list | map { x -> x > 3 }` émet des booléens qui ne doivent rien
  décider.
- **Un statut commun** aux commandes natives, aux cmdlets et au Java : la v1 répartit cette information entre `$?`,
  `$exit`, `$last` et `$errors`, qui se recouvrent en partie.
- **L'invariant « pas de rejeu »** est clair, et c'est la seule sémantique réaliste en streaming.

### 3.2 Contradictions avec des décisions déjà prises

1. **« Préférer `if` / `try-catch` »** (§1, partie 4) : la décision **D-05** exclut `if` et `try` de la v2. Sans eux,
   `&&` et `||` sont la **seule** façon de brancher dans le shell : la règle d'or n'a plus de contrepoids.
2. **La règle d'or rend impossible l'idiome actuel** `Files.exists(Path.of("build")) || mkdir build` : `mkdir` ne
   s'exécute **jamais**, sans aucun message. Combiné à D-05, il ne reste **aucun moyen** de tester une condition Java au
   niveau du shell. La fiche 08 recommandait l'inverse (question 3 : un `Boolean` testé sert de condition). Il faut
   choisir, et prévoir un remplaçant si la règle d'or est retenue → **Q2**.
3. **`$?` devient un record** : `$? ? "" : "✗ "` dans `$powerj.prompt` (feature 01) et toute expression qui lit `$?`
   comme un booléen échouent, puisque les conditions exigent un `boolean` strict (FR-33). → **Q7**.
4. **La fiche 08 recommande de garder un pipeline sans `pipefail`** (question 2, à cause de `yes | head`). La matrice
   du §1 suppose au contraire `pipefail` (« si `A` ou `B` échoue, `C` sauté »). → **Q4**, **Q5**.

### 3.3 Contradictions internes au texte

1. **`||` et les parenthèses** : la règle de `||` dit que le repli ne reçoit rien « sauf si parenthésé à l'intérieur
   d'un `|` » ; la ligne `A | (B || C)` de la matrice dit « seul `B` (`C` : rien) ». → **Q12**.
2. **`&&` « ne coupe pas ce qui a déjà été émis en aval »** : dans `A && B`, il n'y a pas d'aval. Si l'idée est
   « `B` ne s'exécute pas, mais ce que `A` a déjà affiché reste affiché », c'est à dire ainsi.
3. **« Objets .NET en powerj »** : ce sont des objets Java.
4. **`(A || B) || (C && D)`** : la lecture `A -> B (si KO) -> C (si KO) -> D` est trompeuse, `D` ne s'exécute que si
   `C` **réussit**. « L'échec de `D` coupe la fin » : il n'y a rien après `D`.

### 3.4 Ce qui manque pour que la spécification soit complète

1. **Le succès d'un pipeline n'est pas défini.** « Reflète le succès ou l'échec selon les règles du shell » renvoie à
   une règle qui n'est écrite nulle part. Toute la matrice en dépend. → **Q4**.
2. **Les erreurs non bloquantes** : `ls -r` qui rencontre un dossier interdit affiche une erreur et continue. Est-ce
   que `ls -r && echo ok` affiche `ok` ? En PowerShell, non (`$?` passe à faux) ; en v1 non plus (code), mais oui selon
   la spécification v1. Et avec `--on-error silent` ? → **Q3**.
3. **Le statut des constructions composées** : quel `$?` après `A && B` quand `A` échoue, après `A || B` quand `A`
   réussit, après un groupe, une affectation, un `&`, un Ctrl+C, une erreur de syntaxe ? → **Q6**.
4. **Le record proposé** :
   - des champs qui valent `null` selon `instructionType` : la forme permet des états illégaux ;
   - `cmdletStatus` : une cmdlet n'a **pas** de code de retour dans le modèle, seulement des erreurs ;
   - l'enum oublie les commandes internes (`cd`), l'affectation, le sous-shell, l'appel de bloc `$f()`, `&`, Ctrl+C,
     l'erreur de syntaxe ;
   - « la dernière commande » d'un pipeline : laquelle ? Il faut un statut par étage (comme `PIPESTATUS` en bash) ;
   - `ExcutionStatus` est mal orthographié, et `Exception` devrait s'écrire `exception`. → **Q7**, **Q8**.
5. **La grammaire est incomplète** : la hiérarchie oublie `;`, `&`, le saut de ligne, l'affectation, les redirections
   et `!`. `$x = A && B` affecte-t-il `A` ou toute la chaîne ? `A && B &` met-il toute la chaîne en arrière-plan ?
   `A | B > f && C` redirige quoi ? → **Q1**, **Q15**, **Q16**, **Q17**, **Q18**.
6. **Le groupe `( … )` change de nature** :
   - en v1 il ne contient qu'un pipeline, et les parenthèses servent aussi aux expressions (`($n > 1)`). Si le groupe
     accepte `&&`, `($a && $b)` devient ambigu : et logique ou chaîne de commandes ? → **Q9** ;
   - un `cd` dans un groupe est-il visible après ? → **Q10** ;
   - le groupe diffuse-t-il ses objets au fil de l'eau ou les rassemble-t-il ? En PowerShell, `( … )` **collecte toute
     la sortie** avant de la passer : la matrice suppose du streaming, ce qui n'est donc pas « comme PowerShell ». →
     **Q11**.
7. **L'arrêt par l'aval** (FR-68b) n'est pas articulé avec les groupes : dans `(A && B) | first 1`, `A` est arrêté
   par `first`, ce qui n'est pas un échec… donc `B` s'exécute ? → **Q13**.
8. **Qui arrête qui** quand un étage a une erreur bloquante (« suite coupée », « interruption selon gravité ») :
   la gravité doit être définie par les deux catégories d'erreurs (bloquante, non bloquante, feature 59). → **Q14**.
9. **Ctrl+C**, **`$?` lu dans un bloc d'étage**, **handlers `err`** (feature 10) : rien n'est dit. → **Q19**, **Q20**,
   **Q21**.

### 3.5 Remarques sur la matrice

- **`(A || B) | C`** : `C` reçoit la sortie **partielle** de `A`, **puis** toute celle de `B`. Avec
  `(curl primaire || curl miroir) | from-json`, on obtient un mélange des deux réponses, donc des données corrompues.
  C'est la conséquence directe du streaming et du « pas de rejeu » : il faut l'écrire comme un piège connu, dans les
  invariants (→ **Q11**).
- **`A | (B && C)`** : « reste non transmis » ne suffit pas. Il faut dire que `A` est **arrêté** quand `B` se termine,
  sinon `A` reste bloqué sur un pipe plein. Et si `B` est une commande native qui ne lit jamais son entrée ? (→ **Q12**)
- **La matrice se déduit des règles** : c'est une liste de cas de test, pas une spécification. Je propose qu'elle
  devienne les critères d'acceptation, avec des commandes concrètes (`sh -c "exit 3"`, `"a"`, `count`), dans le style
  des autres fiches (→ **Q22**).

## 4. Propositions de rédaction

Ces propositions suivent mes recommandations du §5 ; elles seront corrigées au fil des réponses.

### 4.1 Grammaire (brouillon)

```ebnf
line        = statements ;
statements  = and_or { ( ";" | "&" | NL ) and_or } [ ";" | "&" ] ;  (* & : arrière-plan, feature 39 *)
and_or      = statement { ( "&&" | "||" ) { NL } statement } ;       (* même priorité, de gauche à droite *)
statement   = [ assignment ] pipeline { redirection } ;              (* $x = A && B  ==  ($x = A) && B  (Q16) *)
pipeline    = stage { "|" { NL } stage } ;
stage       = command | java_expression | group | subshell ;
group       = "(" statements ")" ;   (* Q9 : une seule expression → expression ; sinon instructions *)
```

Ordre de priorité, du plus fort au plus faible : `( … )`, `|`, redirection, affectation, `&&` / `||`, `;` / `&` /
saut de ligne.

### 4.2 Une règle unique pour le succès (brouillon)

> **Une instruction échoue si, et seulement si, elle a affiché une erreur, levé une erreur bloquante, ou si une
> commande native qu'elle exécute a rendu un code non nul** (hors étage arrêté par l'aval). Sa valeur ne compte jamais.

| Construction | Succès (`$?`) |
|---|---|
| Commande native | code de sortie 0 |
| Cmdlet, commande interne | aucune erreur affichée ni levée (`--on-error silent` : erreurs ignorées, donc succès) |
| Expression Java | aucune exception ; la valeur ne compte pas, `false` compris |
| Pipeline | tous les étages réussissent, sauf ceux arrêtés par l'aval (Q4, Q5) |
| Affectation `$x = P` | celui de `P` |
| `A && B` | celui de `A` si `A` échoue (`B` ne s'exécute pas), sinon celui de `B` |
| `A \|\| B` | celui de `A` si `A` réussit, sinon celui de `B` |
| `A ; B` | celui de `B` |
| Groupe `( … )` | celui de sa dernière instruction exécutée |
| `cmd &` | `cmd` a démarré |
| Ctrl+C | échec, marqué annulé |
| Erreur de syntaxe | échec ; rien ne s'exécute |

### 4.3 Statut d'exécution (brouillon)

`$?` reste un `boolean`. Le détail est dans **`$status`** (nom à décider) :

```java
sealed interface ExecutionStatus permits NativeStatus, CmdletStatus, JavaStatus, BuiltinStatus,
                                         PipelineStatus, Skipped, Cancelled, SyntaxError {
    boolean success();
}
record NativeStatus(String command, int exitCode, boolean stoppedByDownstream) implements ExecutionStatus { … }
record CmdletStatus(String command, List<PjError> errors, Throwable exception) implements ExecutionStatus { … }
record JavaStatus(Throwable exception) implements ExecutionStatus { … }      // exception null : succès
record PipelineStatus(List<ExecutionStatus> stages) implements ExecutionStatus { … }
```

Le pattern matching remplace l'enum `instructionType`, et aucun champ n'est vide « selon le type ».

### 4.4 Circulation des objets (brouillon)

- **Streaming** : un objet émis passe à l'étage suivant aussitôt ; un groupe ne rassemble pas sa sortie.
- **Pas de rejeu** : un objet consommé ne revient jamais.
- **Arrêt par l'aval** : quand un étage ne veut plus d'objets (`first`, fin d'un natif), tout ce qui est à sa gauche,
  groupe compris, est arrêté ; ce qui restait à exécuter dans le groupe ne s'exécute pas ; rien de cela n'est un échec.
- **Erreur bloquante** dans un étage : tous les étages du pipeline sont arrêtés ; le pipeline échoue avec le statut de
  cet étage.
- **Piège documenté** : dans `(A || B) | C`, `C` voit la sortie partielle de `A` puis celle de `B`.

## 5. Questions

Pour chaque question : les options, puis ma recommandation. Répondre dans la PR par `Qn : …`.

### Organisation

**Q0 — Devenir de ce document.** Ce document absorbe les questions de la fiche 08 (§6) : 08-Q1 → Q1, 08-Q2 → Q3/Q4,
08-Q3 → Q2, 08-Q4 → Q16 et §4.2, 08-Q5 → Q18, 08-Q6 → Q15. À la fin, le résultat est reporté dans la fiche 08, et ce
document est supprimé.
*Recommandation : oui.*

### Grammaire

**Q1 — Priorité et associativité.** Du plus fort au plus faible : `( … )`, `|`, `&&` = `||` (de gauche à droite),
puis `;` = `&` = saut de ligne. Mêmes erreurs de syntaxe qu'en v1 (`&& echo a` refusé, `;` en trop ignoré).
*Recommandation : oui (c'est la v1, bash et PowerShell 7).*

### Succès

**Q2 — Règle d'or : la valeur d'une expression compte-t-elle ?**
- a) **Jamais** (PowerShell 7, ton texte) : `Files.exists(p) || mkdir build` ne crée jamais le dossier. Pour tester
  une condition Java, on ajoute une **commande interne `test { … }`** qui réussit si le bloc rend `true`, échoue s'il
  rend `false`, et n'affiche rien : `test { Files.exists(Path.of("build")) } || mkdir build`. La négation va dans le
  bloc : `test { !Files.exists(p) }`.
- b) **Comme en v1** : un `Boolean` `false` fait échouer l'expression.
- c) **b), et un `Boolean` testé par `&&` ou `||` n'est pas affiché** (recommandation de la fiche 08, question 3).

*Recommandation : a) avec `test`.* Une seule règle (« le statut vient de l'exécution »), une conversion explicite et
lisible, et D-05 ne laisse pas d'autre outil de condition. `test` masque le `/usr/bin/test` natif, qui reste joignable
par `^test` (feature 18). Sous-question : le nom (`test`, `check`, `is`) ?

**Q3 — Erreurs non bloquantes.**
- a) **Comme le code v1** : toute erreur signalée fait échouer, même avec `--on-error silent`.
- b) **Une erreur affichée fait échouer** ; `--on-error silent` signifie « erreurs ignorées », donc succès ;
  `--on-error stop` en fait une erreur bloquante.
- c) **Seules les erreurs bloquantes font échouer** (texte de la spécification v1).

*Recommandation : b).* La règle se lit sur l'écran : « une erreur affichée, c'est un échec ». `ls a.txt absent.txt`
échoue, `ls -r --on-error silent && echo ok` affiche `ok`.

**Q4 — Succès d'un pipeline.**
- a) **Celui du dernier étage** (v1, POSIX par défaut).
- b) **Tous les étages doivent réussir** (`pipefail`), sauf un étage arrêté par l'aval (Q5).

*Recommandation : b).* C'est ce que suppose ta matrice, c'est la seule lecture où `A | B && C` protège vraiment `C`,
et l'exception de l'arrêt par l'aval règle `yes | head` et `git log | first 5`. Conséquence à documenter :
`grep motif f | count` échoue quand `grep` ne trouve rien (code 1).

**Q5 — Reconnaître un étage « arrêté par l'aval ».** Pour une cmdlet, c'est `stopInput()` (FR-68b). Entre deux natifs,
les octets passent par des pipes du système : sous Linux et macOS, le producteur meurt de SIGPIPE (code 141) ; sous
Windows, il n'y a pas de signal et son code est quelconque.
- a) **Règle générale** : un étage qui se termine **après** l'étage suivant n'est jamais en échec à cause de son code
  de sortie. Simple et identique sur toutes les plateformes ; seul défaut, `sh -c "sleep 1; exit 3" | true` réussit.
- b) **Seulement le code 141 sous Unix**, et rien sous Windows.
- c) Le shell fait lui-même passer les octets entre natifs pour savoir qui a fermé (coût en performance).

*Recommandation : a).*

**Q6 — Statut des constructions composées.** Le tableau du §4.2 (`&&`, `||`, `;`, groupe, affectation, `&`, Ctrl+C,
erreur de syntaxe) te convient-il ? Point notable : une affectation réussit comme sa valeur, mais la valeur `false` ne
fait plus échouer (conséquence de Q2 a), et c'est l'option b) de la question 4 de la fiche 08).
*Recommandation : oui.*

### Statut d'exécution

**Q7 — Type de `$?`.**
- a) **`$?` devient le record** (ton texte) : `$?.success` dans les conditions.
- b) **`$?` reste un `boolean`**, et le record est dans une autre variable automatique en lecture seule (D-12),
  par exemple **`$status`**.

*Recommandation : b).* `$?` est lu dans le prompt et dans des conditions strictes ; `$?` booléen est ce que tout le
monde attend. Sous-question **Q7b** : `$exit` et `$last` disparaissent-ils au profit de `$status` (une seule source,
moins de variables qui se recouvrent) ? Je recommande oui, à confirmer avec les features 25 et 37.

**Q8 — Forme du record.**
- a) Un record unique avec `instructionType` et des champs facultatifs (ton texte).
- b) **Une interface scellée** et un record par sorte d'instruction (§4.3), avec un statut par étage pour un pipeline.

*Recommandation : b)*, sans `cmdletStatus` (pas de code de retour pour une cmdlet) ; les erreurs non bloquantes
affichées sont gardées dans `CmdletStatus.errors`.

### Groupes

**Q9 — Contenu d'un groupe `( … )`.**
- a) **Un seul pipeline** (v1) : pour enchaîner, on écrit `$( … )`.
- b) **Une liste d'instructions** (`;`, `&&`, `||`), comme dans ta matrice. Pour lever l'ambiguïté avec les
  parenthèses d'expression, on reprend la règle du sous-shell (feature 11) : **si tout le contenu est une seule
  expression, c'est une expression** (`($a && $b)` est un et logique) ; sinon, une liste d'instructions
  (`($ok && mvn package)`, puisque `mvn` est une commande).

*Recommandation : b)*, sinon les lignes `(A && B) | C` de la matrice n'existent pas.

**Q10 — État d'un groupe.**
- a) **Le groupe partage l'état du shell** : `(cd sub && ls) ; pwd` affiche `sub`. La copie de l'état reste le rôle de
  `$( … )`.
- b) Le groupe travaille sur une copie, comme le `( )` de bash.

*Recommandation : a)*, pour ne pas avoir deux syntaxes qui font la même chose.

**Q11 — Sortie d'un groupe : streaming ou collecte ?**
- a) **Streaming** : `(A && B) | C` passe les objets de `A` à `C` au fil de l'eau, puis ceux de `B`. On documente le
  piège `(A || B) | C` (sortie partielle de `A`, puis celle de `B`).
- b) **Collecte** (comme PowerShell) : le groupe rassemble tout, puis le passe. Le mélange reste le même (ce que `A`
  a produit avant d'échouer est déjà rassemblé), et il faut plus de mémoire ; le premier objet attend la fin du groupe.

*Recommandation : a)*, cohérent avec le pipeline en virtual threads de la v1.

**Q12 — Groupe à droite d'un `|` (`A | (B && C)`, `A | (B || C)`).**
- a) La première instruction du groupe reçoit le flux ; quand elle se termine, `A` est arrêté (comme FR-68b) ; les
  instructions suivantes ne reçoivent rien.
- b) Les instructions suivantes reçoivent ce qui reste du flux (comme `cmd | { a; b; }` en bash).
- c) **Refusé en v2** : un groupe qui contient `&&`, `||` ou `;` ne peut pas recevoir de pipe
  (`a group that chains commands cannot receive a pipe`). Un groupe d'un seul pipeline le peut toujours.

*Recommandation : c).* Je ne vois pas de cas d'usage qui le justifie (`ls | (where { … } || "rien")` ne marche pas :
`where` ne fait pas échouer s'il ne trouve rien), c'est la partie la plus difficile à expliquer, et l'ajouter plus tard
ne cassera rien. Si tu as un cas d'usage, a).

**Q13 — Groupe à gauche arrêté par l'aval.** Dans `(A && B) | first 1`, une fois `first` servi, tout le groupe est
arrêté : `B` ne s'exécute pas, et le pipeline réussit.
*Recommandation : oui.*

**Q14 — Erreur bloquante dans un pipeline.** Une erreur bloquante dans un étage (groupe compris) arrête **tous** les
étages ; ce qui a déjà été émis et affiché reste affiché ; le pipeline échoue avec le statut de cet étage.
*Recommandation : oui.*

### Autres connecteurs et constructions

**Q15 — `&`.** Portée sur ce qui le précède :
- a) **Le pipeline qui le précède** (v1) : `sleep 1 && echo x &` exécute `sleep 1`, puis `echo x` en arrière-plan.
- b) Toute la chaîne `&&` / `||` qui le précède (bash).

Et `&` après une cmdlet, une commande interne, une expression ou un groupe : refusé **avant** que rien ne s'exécute ?
*Recommandation : a), et refus à la lecture de la ligne* (comme la fiche 08, question 6) ; un groupe en arrière-plan
supposerait l'arrière-plan pour autre chose que des natifs (feature 39).

**Q16 — Affectation et chaînes.**
- a) `$x = A && B` se lit **`($x = A) && B`** (v1) ; pour capter toute la chaîne, `$x = (A && B)` (si Q9 b).
- b) `$x = A && B` capte toute la chaîne (PowerShell 7).

*Recommandation : a)* : l'affectation reste une partie de l'instruction, et les parenthèses disent ce qu'on capte.

**Q17 — Redirections.** Une redirection termine un pipeline et porte sur sa sortie : `A | B > f && C` se lit
`(A | B > f) && C` ; `(A && B) > f` redirige la sortie du groupe. Les détails restent à la feature 29.
*Recommandation : oui.*

**Q18 — Négation.** Pas de `! cmd` comme en bash : `!` en début de ligne reste l'expansion d'historique (feature 13) ;
pour Java, `test { !… }` (si Q2 a) ; pour une commande, `cmd || …`.
*Recommandation : ne rien ajouter.*

**Q19 — Ctrl+C.** Ctrl+C annule l'instruction en cours et toutes celles qui restent, quel que soit leur connecteur
(`A || B` : `B` ne s'exécute pas comme repli) ; `$?` est faux, et le statut est marqué annulé.
*Recommandation : oui (feature 03).*

**Q20 — `$?` lu pendant une instruction.** Dans `A && where { … $? … }`, ou dans un bloc d'étage, `$?` est le statut
de l'instruction **précédente**, figé pendant toute l'instruction en cours.
*Recommandation : oui.*

**Q21 — Handlers `err` (feature 10).** On garde la règle v1, appuyée sur le nouveau statut : une ligne échoue quand sa
dernière instruction exécutée a échoué, sauf si un `&&` ou un `||` après elle l'a testée. Avec Q2 a), une valeur
`false` ne fait plus jamais tourner `err`, et `powerj -c 'false'` rend 0.
*Recommandation : oui.*

### Forme de la spécification

**Q22 — La matrice.** Elle devient les critères d'acceptation de la fiche 08, réécrite avec des commandes concrètes,
par exemple : `(sh -c "exit 3" || "b") | count` affiche `1` ; `sh -c "exit 3" | count && "ok"` n'affiche que `0`
(avec Q4 b) ; `("a" && sh -c "exit 3") | first 1` affiche `a`, n'exécute pas `sh` et réussit (Q13)… Les cas qui ne sont plus possibles (Q12 c) deviennent des cas d'erreur.
*Recommandation : oui.*

## 6. Journal des décisions

*Vide : rempli au fil des réponses dans la PR.*

| # | Question | Décision | Date |
|---|---|---|---|
