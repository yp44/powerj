# 08 (document de travail) — Ordonnancement : `;`, `&&`, `||`, `|`, `( )`, `&`

| | |
|---|---|
| **Statut** | 🗣️ En discussion — revues 1 à 11 intégrées, relecture de cohérence faite (2026-12-29) ; revue 12 en cours (points en attente : « Revue 12 — où on en est », avant le journal) ; restent Q0 et Q22 |
| **Fiche liée** | [08 — Enchaînement de commandes](08-enchainement-de-commandes.md) |
| **Objet** | Arriver à une spécification complète et cohérente de l'ordonnancement d'une ligne : connecteurs `;`, `&&`, `\|\|`, `&`, pipeline `\|`, groupe `( … )`, statut d'exécution (`$?`) et circulation des objets. |

## 0. Mode d'emploi

- Ce document part de la **pseudo-spécification du commanditaire** (§1), recopiée sans changement de fond. Suivent :
  un rappel de la v1 (§2), l'analyse (§3), les explications demandées pendant les revues (§4), des comparatifs bash /
  PowerShell / powerj (§5), des propositions de rédaction (§6), les **questions numérotées** (§7) et le journal des
  décisions (§8).
- Les réponses se donnent **dans la pull request** ou dans la conversation, en citant le numéro (`Q4 : b`) ou en commentant une ligne. Chaque
  réponse est reportée ici : une décision passe au journal (§8), et les propositions du §6 sont corrigées en
  conséquence.
- Chaque question porte un statut : ✅ décidée, 🟡 en partie décidée, 🗣️ ouverte.
- Un numéro de question ne change jamais. Une question nouvelle, née d'une réponse, prend le numéro suivant.
- Quand il n'y a plus de question ouverte, le résultat est reporté dans la fiche 08 (sections 2 à 4), et ce document
  est supprimé (voir Q0).
- **La v1 n'est jamais un argument** (D-07) : elle décrit l'existant (§2) et ce qu'on en a appris, rien de plus. Une
  recommandation s'appuie sur la cohérence du modèle, sur des cas d'usage, ou sur ce que d'autres shells ont appris
  (bash, zsh, PowerShell).
- Les comportements de bash et de PowerShell cités au §5 ont été **vérifiés** sur bash 5.2.21 et PowerShell 7.4.6
  (Linux), sauf mention « non vérifié ».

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
- **Décisions transverses déjà prises** : pas de `if`, `foreach` ni de fonctions dans la grammaire en v2 (**D-05** ;
  `if` existe comme cmdlet intégrée, 08-D23) ; variables
  automatiques en lecture seule (**D-12**) ; configuration dans `$powerj` (**D-06**) ; saut de ligne = `;` (**02-D5**) ;
  Ctrl+C annule les instructions qui restent (feature 03).


## 3. Analyse

Les points réglés par la revue 1 sont marqués **→ Réglé** ou **→ Réponse**, avec un renvoi.

### 3.1 Ce qui est bon

- **La précédence est la bonne** : `|` avant `&&`/`||`, et `&&`/`||` de même priorité, de gauche à droite. C'est le
  cas en bash, en zsh et en PowerShell 7 : aucune surprise pour l'utilisateur.
- **Séparer le statut de la valeur** (la règle d'or) est le bon principe pour un shell objet : une valeur qui passe dans
  le pipeline est une donnée, pas un code de retour (exemple au §4.1).
- **Un statut commun** aux commandes natives, aux cmdlets et au Java : c'est une leçon de la v1, où cette information
  est répartie entre `$?`, `$exit`, `$last` et `$errors`, qui se recouvrent en partie.
- **L'invariant « pas de rejeu »** est clair, et c'est la seule sémantique réaliste en streaming.

### 3.2 Contradictions avec des décisions déjà prises

1. **« Préférer `if` / `try-catch` »** (§1, partie 4) : la décision **D-05** exclut `if` et `try` de la v2.
   **→ Réglé** : pas de structure de contrôle ; une commande (cmdlet intégrée, 08-D23) transforme une condition Java en succès ou échec
   (08-D1, §4.5, Q2).
2. **La règle d'or rend impossible l'idiome actuel** `Files.exists(Path.of("build")) || mkdir build`.
   **→ Réglé** par la même commande : `if { Files.exists(Path.of("build")) } || mkdir build` (nom : `if`, 08-D19).
3. **`$?` devient un record**, alors que `$powerj.prompt` lit `$? ? "" : "✗ "`.
   **→ Réglé** : on écrira `$?.success ? "" : "✗ "` (08-D2).
4. **La fiche 08 recommande de garder un pipeline sans `pipefail`**, alors que la matrice du §1 le suppose.
   **→ Réglé** : `pipefail` vaut `true` par défaut (08-D38) ; explication au §4.2, comparatif au §5.1.

### 3.3 Contradictions internes au texte

1. **`||` et les parenthèses** : la règle de `||` dit que le repli ne reçoit rien « sauf si parenthésé à l'intérieur
   d'un `|` ». J'avais lu : « dans `A | (B || C)`, `C` reçoit les objets ». **→ Réglé** : le repli ne reçoit
   **jamais** d'objet du pipe ; dans `A | (B || C)`, seul `B` lit le flux, et `C` s'exécute si `B` échoue (08-D9). La
   clause « sauf si… » disparaît de la rédaction finale.
2. **`&&` « ne coupe pas ce qui a déjà été émis en aval »**. **→ Réglé** : remplacé par l'invariant « un objet émis
   ne se retire jamais » (§4.3, 08-D53).
3. **« Objets .NET en powerj »**. **→ Réglé** : les objets qui passent dans le pipe sont des objets Java (tout
   `Object`, dont les records et les `Map`). Lire une clé de `Map` comme une propriété : §4.10, Q30.
4. **`(A || B) || (C && D)`** : la flèche `C (si KO) -> D` laissait croire que `D` suit l'échec de `C`. **→ Réglé** :
   on est d'accord sur la sémantique — `A` ; `B` si `A` échoue ; `C` si `A` et `B` ont échoué ; `D` si `C` a réussi.
   La matrice sera réécrite en critères d'acceptation (Q22), sans flèches.

### 3.4 Ce qui manque pour que la spécification soit complète

1. **Le succès d'un pipeline n'est pas défini.** **→ Réglé** : `pipefail` à `true` par défaut (08-D38), un étage
   arrêté par l'aval ne compte pas (08-D49, 08-D51) ; comparaison au §5.1.
2. **Les erreurs non bloquantes.** **→ Réglé** : `$powerj.onError` (`CONTINUE`, `SILENT`, `STOP`) ; une erreur
   affichée fait échouer l'instruction, une erreur `SILENT` non (08-D8, 08-D39).
3. **Le statut des constructions composées.** **→ Réglé** (08-D7, 08-D46) ; tableau au §5.2.
4. **Le record proposé.** **→ Réglé sur le principe** : conçu sans état incohérent, avec la liste des erreurs des
   cmdlets, et couvrant les commandes internes et l'affectation (08-D3). Proposition au §6.3.
5. **La grammaire est incomplète.** **→ Réglé** : affectation (08-D5), `&` (08-D6, 08-D46), priorité (08-D43),
   redirections (08-D60, 08-D61), pas de négation (08-D44), Java en premier étage seulement (08-D68). La grammaire
   complète sera rédigée une fois toutes les règles à plat.
6. **Le groupe `( … )` change de nature.**
   - contenu et ambiguïté avec les parenthèses d'expression : **→ Réglé** (08-D55) ;
   - état partagé : **→ Réglé**, un `cd` dans un groupe change le répertoire du shell ; seuls `$( … )` et une tâche en
     arrière-plan travaillent sur une copie (08-D4, 08-D59, 08-D82) ;
   - streaming ou collecte : **→ Réglé**, streaming (08-D56) ;
   - à droite d'un `|` : **→ Réglé**, refusé sauf s'il contient un seul pipeline (08-D57, 08-D115) ;
   - en arrière-plan : **→ Réglé**, sur une copie de l'état (08-D59).
7. **L'arrêt par l'aval** dans un groupe : **→ Réglé** (08-D58).
8. **Qui arrête qui** sur une erreur bloquante : **→ Réglé** (08-D52).
9. **Ctrl+C**, **`$?` lu dans un bloc**, **handlers `err`** : **→ Réglé** (08-D63, 08-D47, 08-D65).

### 3.5 Remarques sur la matrice

- **`(A || B) | C`** : `C` reçoit la sortie **partielle** de `A`, **puis** toute celle de `B`. Avec
  `(curl primaire || curl miroir) | from-json`, on obtient un mélange des deux réponses. C'est la conséquence directe
  du streaming et du « pas de rejeu », et la collecte n'y change rien (§4.4) : il faut l'écrire comme un piège connu.
- **`A | (B && C)`** : **→ Réglé**, refusé comme en PowerShell (08-D57) ; on écrit `(A | B) && C` ou
  `(A | B && C) | …`.
- **La matrice se déduit des règles** : je propose qu'elle devienne les critères d'acceptation, avec des commandes
  concrètes (Q22).

## 4. Explications demandées pendant les revues

### 4.1 « De quel boolean parles-tu ? »

D'un booléen **produit comme donnée** par le pipeline. Exemple : `$list = [1, 5, 2]`, puis
`$list | map { x -> x > 3 }` émet trois objets : `false`, `true`, `false`. Ce sont des résultats, pas des statuts.
Dans `$list | map { x -> x > 3 } && "suite"`, le dernier `false` émis ne doit pas décider si `"suite"` s'exécute.
C'est la justification de la règle d'or : la valeur ne compte jamais, seule l'exécution compte (08-D1).

### 4.2 Qu'est-ce que `pipefail` ? (revues 1 et 2)

**Le problème.** Un pipeline fait tourner plusieurs commandes en même temps ; chacune finit avec son propre code de
sortie. Mais `&&`, `||` et `$?` ont besoin d'**un seul** verdict pour tout le pipeline. Il faut donc une règle qui
résume plusieurs codes en un seul.

**La règle par défaut de bash : seul le dernier étage compte.** Les codes des autres étages sont gardés dans le
tableau `PIPESTATUS`, mais ne décident de rien. Vérifié :

```bash
false | true          ; echo $?    # 0 : seul `true`, le dernier, compte (PIPESTATUS = 1 0)
true | false          ; echo $?    # 1 : le dernier échoue
```

**L'option `set -o pipefail` change la règle : le pipeline échoue si un étage quelconque échoue.** Il rend alors le
code du dernier étage en échec (le plus à droite) :

```bash
set -o pipefail
false | true          ; echo $?    # 1 : `false` a échoué, même si `true` a réussi
(exit 2) | (exit 3) | true ; echo $?    # 3 : le plus à droite des échecs
```

**Pourquoi c'est important.** Sans `pipefail`, une panne au début d'un pipeline est **masquée** par un étage suivant
qui, lui, réussit. La sauvegarde classique :

```bash
pg_dump prod | gzip > sauvegarde.gz && rm ancienne-sauvegarde.gz
```

1. `pg_dump` échoue (base inaccessible) et n'écrit rien ;
2. `gzip` compresse une entrée vide : c'est un succès pour lui ;
3. sans `pipefail`, le pipeline réussit (seul `gzip` compte), donc `rm` supprime l'ancienne sauvegarde ;
4. il ne reste qu'une archive vide.

Avec `pipefail`, l'étape 3 donne un échec, et `rm` ne s'exécute pas. C'est pour cela que la plupart des guides de
scripts bash recommandent de commencer par `set -euo pipefail`.

La même chose en powerj :

```text
curl -f https://api.exemple.com/clients | from-json | to-csv > clients.csv && "export terminé"
```

Si `curl` échoue (réseau, HTTP 500), `from-json` ne reçoit rien et réussit, `to-csv` écrit un fichier vide : sans
`pipefail`, « export terminé » s'affiche quand même.

**Le défaut de `pipefail`.** `yes | head -1` **échoue** (vérifié : code 141, `PIPESTATUS` = `141 0`) : `head` ferme le
pipe après une ligne, et `yes`, qui écrit encore, meurt de SIGPIPE. Rien ne s'est mal passé : `yes` a simplement été
arrêté par l'aval. D'où l'exception retenue en Q5 (08-D49), qui rend `pipefail` sans surprise.

**Un réglage pour choisir ?** Ta proposition (option de démarrage et `$powerj.pipefail`) est discutée en Q27 :
`$powerj.pipefail`, `true` par défaut (08-D12, 08-D38).

### 4.3 « `&&` ne coupe pas ce qui a déjà été émis en aval » : ce qui me gêne

Ta phrase, dans la règle de `&&`, parle d'un « aval ». Or dans `A && B`, `A` n'a pas d'aval : sa sortie part à
l'écran. Je pense que la phrase veut dire l'une de ces deux choses, qu'il vaut mieux écrire telles quelles :

1. **Ce qui est déjà affiché reste affiché** : si `B` échoue, ce que `A` a affiché n'est pas retiré.
2. **Dans un groupe placé dans un pipe**, `(A && B) | C` : les objets que `A` a émis sont déjà arrivés à `C` quand `B`
   démarre ; si `B` échoue, ils ne sont pas retirés.

Les deux sont vraies, et ce sont deux cas du même invariant : **un objet émis ne se retire jamais**. Je propose de le
poser une seule fois dans les invariants, et de retirer la phrase de la règle de `&&` (Q24).

### 4.4 « Quel est l'intérêt de bufferiser les objets d'un groupe ? »

PowerShell rassemble toute la sortie d'un `( … )` avant de la passer (vérifié : avec trois objets émis toutes les
400 ms, les trois arrivent ensemble à 1,2 s ; sans parenthèses, à 0,4 s, 0,8 s et 1,2 s). Il a trois raisons :

1. **Lire un fichier en entier avant de le réécrire** : `(Get-Content f) | Set-Content f`. En streaming, l'écriture
   viderait le fichier pendant sa lecture.
2. **Utiliser le résultat comme une valeur** : `(Get-ChildItem).Count`.
3. **Garantir que le groupe est terminé** avant que l'étage suivant ne démarre.

En powerj, ces besoins sont déjà couverts autrement : `collect` (feature 47) rassemble explicitement, et un groupe **utilisé comme valeur** (`(ls).size()`) est forcément rassemblé, comme
toute valeur (FR-31). La collecte ne règle pas non plus le mélange de `(A || B) | C` : ce que `A` a produit avant
d'échouer est déjà rassemblé. Ses coûts : mémoire, et le premier objet attend la fin du groupe.

**Lire un fichier et rediriger le pipe vers ce même fichier n'est pas supporté** (`cat f | sort > f`, 08-D95) : `f`
est ouvert, donc vidé, avant que le premier étage ne démarre (08-D61), comme en bash. On écrit dans un autre fichier.

**Je recommande donc le streaming pour un groupe placé dans un pipeline**, et la collecte seulement quand le groupe
sert de valeur (Q11).

### 4.5 La commande `if { … }` : remarques critiques

L'idée est bonne : une commande (une cmdlet intégrée, 08-D23) qui réussit si son bloc rend `true`, échoue s'il rend `false`, et n'affiche
rien, sans faire de powerj un langage. Trois remarques :

1. **`(A && B) || C` n'est pas un si/alors/sinon.** `C` s'exécute aussi quand `B` échoue. Avec
   `(if { Files.exists(p) } && mvn package) || mkdir build`, un échec de `mvn package` crée le dossier. C'est un piège
   connu de bash (`a && b || c`, avertissement SC2015 de ShellCheck). Acceptable s'il est documenté ; un vrai
   si/alors/sinon demanderait une structure que D-05 exclut.
2. **Le nom `if` promet une structure de contrôle.** Un utilisateur écrira `if { c } { … }` ou cherchera `else`. La
   commande devra refuser un second bloc avec un message clair. `test` est le nom POSIX de exactement cette commande
   (`[ -d build ] || mkdir build`) ; il masque `/usr/bin/test`, qui reste joignable par `^test` (feature 18).
3. **Ce que fait la commande hors du cas nominal** : un bloc qui ne rend pas un `boolean` est une erreur (booléens
   stricts, FR-33) ; une exception dans le bloc est une erreur ; dans les deux cas, échec et message.

Ma recommandation était `test` ; avec `--then` et `--else` (§4.7), elle passe à `if` : Q2a.

### 4.6 Que contiennent `$last` et `$exit` en v1 ? (revue 2)

- **`$last`** : un `NativeRun(command, args, pid, exitCode, duration)` qui décrit la **dernière commande native**
  exécutée : son chemin, ses arguments, son pid, son code de sortie et sa durée (`$last.duration`). Il ne change pas
  après une cmdlet ou une expression : après `git status ; "ok"`, `$last` décrit encore `git`.
- **`$exit`** : `$last.exitCode`, le code de sortie de cette dernière commande native. Il vaut `null` pour une
  application graphique détachée (FR-39) ou une commande lancée avec `&` (FR-75). Un natif arrêté par l'aval
  (`git log | first 1`) ne change pas `$exit` (FR-68b). C'est l'équivalent de `$LASTEXITCODE` en PowerShell.
- **`$?`** : un `Boolean`, le succès de la **dernière instruction**, quelle qu'elle soit.

La différence qui compte : `$?` change à **chaque** instruction, alors que `$last` et `$exit` ne changent qu'avec une
**commande native**. Après `mvn package ; "fini"`, `$?` dit que `"fini"` a réussi, et `$exit` garde le code de
`mvn`. C'est ce qui rend `$exit` utile dans un prompt (`"[" + $exit + "] > "`), et c'est pourquoi on ne peut pas le
remplacer purement par `$?` (Q7b).

**Revue 8 : à quoi servent-ils vraiment ?**

- **`$last`** donne trois choses que `$?` n'a pas : la **durée** de la dernière commande native, son **pid** et ses
  **arguments** résolus. Aucune ne tient : la durée ne couvre que les natifs (une cmdlet ou un appel Java lent n'y
  figure pas), le pid d'un processus terminé ne sert plus à rien, et les arguments sont ceux qu'on vient de taper. Je
  ne vois pas de cas que `$?` ne couvre pas mieux.
- **`$exit` dans le prompt** reprend un usage classique : afficher le code de la commande précédente quand il n'est
  pas nul (`PS1='[$?] '` en bash, `%(?..[%?] )` en zsh, le module `status` de starship). On voit un échec **qui n'a
  rien affiché** (`grep` sans correspondance, `diff`, un script qui fait `exit 1` en silence) sans taper `echo $?`.
  L'usage est réel, mais `$exit` le sert mal : il garde le code du dernier **natif**. Après un `mvn package` en échec
  puis un `ls` réussi, le prompt affiche encore `[1]`, ce qui est faux pour la ligne qui vient de s'exécuter.
- **Ce que le prompt doit montrer**, c'est le statut de la **dernière ligne**, quelle qu'elle soit. Avec Q32, tout
  statut a un `code`. Le bon endroit est le `PromptContext` que reçoit le bloc du prompt (01-D19) :
  `{ p -> (p.status.success ? "" : "[" + p.status.code + "] ") + p.directory + "> " }`. Pas `$?` dans le bloc : dès
  que le bloc exécute un groupe (`(git branch --show-current)`), `$?` change ; `p.status` reste celui de la ligne.
  On peut y ajouter `p.duration`, la durée de la dernière ligne (le « took 12 s » de starship), seul vrai usage de
  `$last.duration`.

Conséquence : **ma recommandation pour Q7b passe de b) à c)** : on supprime `$last` **et** `$exit`, et le
`PromptContext` gagne `status` et `duration` (à reporter dans la fiche 01).

### 4.7 `if` avec `--then` et `--else` ? (revue 2)

**Revue 7** : proposition acceptée telle quelle (08-D19).

Ta proposition :

```text
if --condition { Files.exists(Path.of("build")) } --then (cd build && mvn clean install) --else (mkdir build)
```

**Un groupe ne peut pas servir de branche.** Un argument entre parenthèses est une **valeur** : il est évalué
**avant** l'appel de la commande, comme `$( … )` ; s'il n'est pas en `SUCCESS`, la commande ne s'exécute pas
(08-D93). C'est une règle à garder pour elle-même : le sens d'un argument ne
dépend pas de la commande qui le reçoit, et on peut lire une ligne sans connaître chaque commande.
Ici, `cd build && mvn clean install` **et** `mkdir build` s'exécuteraient tous les deux, avant même que `if` ne
regarde la condition. Pour qu'un argument soit exécuté plus tard, il faut qu'il soit **différé** : c'est le rôle du
bloc `{ … }`.

**Un bloc peut contenir un groupe**, qui ne s'exécute qu'à l'appel du bloc, comme dans
`on-event exit { (jobs | kill) }`. La forme qui marche sans rien ajouter au langage :

```text
if { Files.exists(Path.of("build")) } --then { (cd build && mvn clean install) } --else { (mkdir build) }
```

La seule autre voie serait qu'un groupe passé à `--then` ne soit pas évalué. Mais alors le sens d'un argument
dépendrait de la commande qui le reçoit : le parseur devrait connaître `if` pour savoir s'il exécute ou non
`( … )`. C'est une exception à la règle « un argument est une valeur », et je la déconseille.

**Est-ce pertinent ?** Oui, à mon avis, si on s'arrête là :

- **pour** : un vrai si/alors/sinon, sans le piège de `(A && B) || C` (§4.5) ; aucune syntaxe nouvelle, juste une
  commande avec des blocs (une cmdlet intégrée, 08-D23) ; le statut se définit simplement (ci-dessous) ;
- **contre** : c'est un premier pas vers un langage (D-05). Après `if`, on demandera `while`. Je propose d'écrire
  explicitement que `if` est la **seule** commande de contrôle, et qu'il n'y aura pas de boucle (`map` et `where`
  couvrent le parcours d'une collection).

**Comportement proposé** :

- `if { cond }` seul : réussit si `cond` rend `true`, échoue si `false` : `if { Files.exists(p) } || mkdir build` ;
- avec `--then` et/ou `--else` : exécute le bloc qui correspond ; la sortie du bloc est celle de `if` (elle passe dans
  le pipe : `if { … } --then { (ls) } | count`) ;
- **statut** : celui de la branche exécutée ; **si aucune branche ne s'exécute** (condition fausse sans `--else`), le
  statut est celui de la condition, donc un échec. Une seule règle, et `if { c } || …` reste vrai. (Bash rend 0 pour
  `if false; then …; fi`, vérifié : c'est un écart à documenter.) ;
- un bloc de condition qui ne rend pas un `boolean`, ou qui lève une exception : erreur, échec ;
- `--condition` peut s'écrire en premier argument sans son nom (`if { … } --then { … }`), comme une option
  positionnelle (feature 20) ; `-c` en forme courte ; `--then` et `--else` facultatifs.

**Conséquence sur le nom** : avec `--then` et `--else`, la commande **est** un si/alors/sinon, et `if` est le bon nom.
Ma recommandation pour `test` tombe ; tu as raison aussi que l'argument POSIX ne pèse pas pour powerj. → Q2a, Q28.

### 4.8 Le record `Test` (revue 2)

C'était le statut de la commande `if { … }` / `test { … }` quand elle n'exécute aucune branche : il garde la valeur
rendue par la condition, et le succès est cette valeur. Avec le comportement du §4.7, je le renomme **`Condition`** :
c'est le statut de `if` quand aucune branche ne s'exécute. Quand une branche s'exécute, `$?` est directement le statut
de la branche (pas d'enveloppe). Voir §6.3.

**Revue 11 : `Condition` est supprimé (08-D70).** `if` est une cmdlet comme les autres (08-D21, §4.18) : une condition
fausse se dit avec `fail()` (`No`), une condition qui plante est une erreur (`Error`), une branche se reprend avec
`adopt` (08-D29). Le statut de `if` est donc un record `Cmdlet`, comme pour `map` ou `retry`.

### 4.9 Une redirection à la fin porte-t-elle sur tous les étages ? (revue 2)

Ta proposition : `A && B | C || D | E > /tmp/03.txt` envoie toute la ligne dans `03.txt` ; et une redirection peut
être posée à chaque étage : `A && B > /tmp/01.txt | C || D > /tmp/02.txt | E > /tmp/03.txt`.

**Le même `>` aurait deux portées selon qu'il est seul ou non.** Dans `A && B > f`, `> f` porterait sur toute la ligne
(il est seul, à la fin) ; dans `A && B > f1 || C > f2`, sur `C` seul ou sur toute la ligne ? Le sens d'une
redirection dépendrait de la présence d'autres redirections ailleurs dans la ligne : on ne peut plus lire un morceau
de ligne sans lire tout le reste. Et bash comme PowerShell redirigent `B` seul dans `A && B > f` (vérifié) :
l'utilisateur venu de l'un ou de l'autre serait surpris.

**Le groupe dit déjà « tout »** : `(A && B | C || D | E) > /tmp/03.txt` redirige toute la ligne, sans exception à la
règle. Je propose donc de garder une seule règle : **une redirection porte sur le pipeline qu'elle termine**, et on
met des parenthèses pour en rediriger plusieurs.

**Une redirection au milieu d'un pipeline** (`B > /tmp/01.txt | C`) : que reçoit `C` ? En bash et en PowerShell,
**rien** (vérifié) : c'est un piège silencieux. Zsh (option `MULTIOS`, active par défaut) envoie la sortie de `B` **à la fois** dans le
fichier et dans le pipe, comme `tee` (vérifié sur zsh 5.9). Trois options en Q17b : refuser, faire comme zsh, ou faire
comme bash. Après la revue 3, je recommande de faire comme zsh, pour la raison qui suit.

**En powerj, le pipe transporte des objets, pas des octets (revues 3 et 4).** Ta remarque change l'analyse : bash et
PowerShell vident le pipe parce que la redirection et le pipe se disputent **le même flux d'octets**. En powerj, ce
n'est pas le cas. Dans le modèle de powerj, une cmdlet n'a **pas de sortie standard à elle** : elle émet des objets
et signale des erreurs ; le texte n'existe qu'au moment où les objets sont **affichés**. Lu comme « les octets que
`ls` écrit sur stdout », `ls > out.txt | grep src --property path` donnerait donc un fichier **vide**, puisque `ls`
n'écrit rien. La lecture qui donne un sens à cette ligne est celle d'un `tee` : **`out.txt` reçoit la forme affichée
des objets de `ls`, et `grep` reçoit les objets eux-mêmes.**

**Pas d'exception pour une commande native** (revue 4) : ses objets sont les lignes `String` lues sur sa sortie.
`maCommande > out.txt | grep "test"` écrit la sortie standard de `maCommande` dans `out.txt`, et ses lignes partent
aussi dans le pipe, vers `grep`. Zsh fait de même (vérifié).

Deux précisions rendent la règle exacte :

1. **Le fichier reçoit ce que l'étage produit, sans transformation** : les octets bruts d'un natif, et non ses lignes
   décodées puis réencodées. Sinon, l'encodage (Windows-1252, UTF-16) et les fins de ligne (`\r\n`) changeraient, et un
   contenu binaire serait détruit (`curl -s https://…/logo.png > logo.png | count` corromprait l'image).
2. **L'étage suivant reçoit ce qu'il recevrait sans la redirection** : des lignes `String` pour une cmdlet, des
   octets pour un natif (entre deux natifs, il n'y a pas de lignes).

D'où une règle unique, qui ne mentionne ni cmdlet ni natif :

> **Une redirection est transparente.** `> f` (ou `>> f`) après un étage écrit dans `f` exactement ce que `f`
> recevrait sans `| …` (la forme affichée des objets, les octets d'un natif), et l'étage suivant reçoit exactement ce
> qu'il recevrait sans `> f`. En fin de pipeline, le fichier remplace la console. Ajouter `| B` derrière ne change
> pas le fichier ; ajouter `> f` ne change pas ce que reçoit `B`.

Conséquences :

- **`ls > out.txt | grep src --property path`** : `out.txt` contient la liste affichée par `ls`, et `grep` filtre les
  `FileEntry`.
- **Arrêt par l'aval** : dans `git log > log.txt | first 5`, `first` arrête `git` après cinq lignes ; `log.txt` ne
  contient que ce que `git` a produit avant d'être arrêté. C'est cohérent avec la règle de l'arrêt par l'aval, mais il
  faut l'écrire (Q17d).
- **Entre deux natifs**, une redirection au milieu oblige le shell à faire passer lui-même les octets (pour les copier
  dans le fichier), au lieu de relier directement les deux processus par un pipe du système. Le coût n'existe que
  dans ce cas.
- **`$x = A > f`** : par la même règle, `f` reçoit le texte et `$x` les objets, au lieu d'être refusé (Q17c).
- **Écart avec bash et PowerShell** (où `A > f | B` ne donne rien à `B`) : il est voulu et documenté ; zsh fait comme
  nous.
- La cmdlet `tee` du backlog n'est plus nécessaire pour ce cas ; elle ne servirait plus qu'à écrire dans plusieurs
  fichiers.

**« Une première passe du parser pour définir la redirection de chaque étage »** : oui, et c'est souhaitable quelle
que soit la règle. Avant d'exécuter quoi que ce soit, le shell sait où va la sortie de chaque étage (l'étage suivant,
un fichier, ou la console) et sa sortie d'erreur ; il ouvre les fichiers à ce moment, et si l'un ne peut pas l'être,
rien ne s'exécute (§5.3, dernière ligne).

### 4.10 Une `Map` vue comme un objet : `$_.aKey` (revue 5)

Ta proposition : `cmdletThatGenerateAMap | map { $_.aKey }` lit la même valeur que `$_.get("aKey")`.

**C'est une bonne idée**, et c'est ce que fait PowerShell avec ses tables de hachage. C'est indispensable pour les
données sans type : ce que produit `from-json` ou `from-csv` se lit comme un objet (`from-json | where { $_.age > 18 }`).
La v1 le fait déjà, mais avec une règle qui pose un problème : elle cherche la clé **en dernier**, après les getters.

**Le problème : une clé qui porte le nom d'une propriété de `Map`.** `isEmpty()` est un getter, donc `$m.empty` lit
`isEmpty()` et jamais la clé `"empty"` ; de même `$m.class` lit `getClass()`. Avec un JSON `{"class": "A1",
"empty": false}`, deux champs deviennent illisibles par `$_.`. PowerShell tranche dans l'autre sens : **la clé
l'emporte** (vérifié : `@{Count=5}.Count` donne `5`, pas le nombre d'entrées).

Règle proposée, simple et sans exception :

- **Sur une `Map`, `$m.nom` lit la clé `"nom"`, toujours.** Les méthodes de la `Map` restent joignables par l'appel
  avec parenthèses, qui est toujours un appel de méthode : `$m.size()`, `$m.isEmpty()`, `$m.keySet()`.
- **Une clé absente** :
  - a) `null`, comme `get` et comme PowerShell (vérifié) : naturel pour des données où un champ est facultatif
    (JSON) ; mais une faute de frappe (`$_.aeg`) passe en silence ;
  - b) une erreur, comme une propriété inconnue d'un record (`Map has no key 'aeg'`), non bloquante dans un étage
    (l'objet est sauté).
- **Une clé qui n'est pas un identifiant** (`"first-name"`, `"1"`) ou qui n'est pas une `String` : par l'indexation,
  `$_["first-name"]`.
- **La casse compte** (ADR 0012) : `$_.Name` ne lit pas la clé `"name"`.
- **Complétion** : les clés ne sont pas connues avant l'exécution ; la complétion ne peut proposer que celles d'un
  objet déjà là (`$x.` sur une variable).

Ce point relève de la feature 22 (modèle objet) plus que de l'ordonnancement : je le note en Q30 pour qu'il ne se
perde pas, à reporter dans la fiche 22. **Revue 6** : la clé l'emporte (08-D13) et une clé absente donne `null`
(08-D14) ; une option pour changer ce dernier point est discutée en Q34.

### 4.11 Réglage `pipefail`, arrêt à la première erreur, code d'erreur uniforme (revue 5)

**Le réglage `$powerj.pipefail`.** Noté (08-D12) : la propriété `$powerj.pipefail`, affectée dans le profil ou en
direct (08-D18) ; à `false`, le code d'un pipeline est celui de sa commande la plus à droite ; à `true`, celui de la
commande en erreur la plus à droite (exactement `set -o pipefail` de bash). Ma réserve du §7 (Q27) reste vraie : la
même ligne a deux sens selon la configuration de celui qui l'exécute. Deux mesures la limitent, tranchées en Q27 :
la valeur par défaut (`true`, 08-D38), et le fait qu'un script lancé par `powerj script.pj` parte de la valeur par défaut plutôt que de
la valeur du `config.properties` de celui qui l'exécute (**revue 7** : c'est décidé, 08-D17). L'exception de l'arrêt par l'aval (Q5) vaut dans les deux modes : sans elle, `yes | head` échoue à
`true`.

**« Quitter un pipeline à la première erreur. »** La phrase peut vouloir dire trois choses différentes :

1. **Une erreur non bloquante d'une cmdlet arrête le pipeline** : c'est `$powerj.onError = OnError.STOP` (08-D8, Q25, 08-D94).
2. **Un étage natif qui échoue arrête aussitôt les autres étages du pipeline**, au lieu de les laisser finir leur
   entrée. Dans `A | B`, si `B` échoue, `A` est déjà arrêté (son aval a disparu) ; si `A` échoue, `B` reçoit la fin
   de son entrée et finit normalement. Il ne reste donc que le cas d'un étage du milieu ou d'un étage qui échoue sans
   rien laisser à faire aux autres, et le gain est faible.
3. **Le script ou la ligne s'arrête à la première instruction en échec** : c'est `set -e` (*errexit*) en bash. En
   powerj, la règle serait simple : une instruction qui échoue sans être testée par `&&` ou `||` arrête
   la ligne, et le script qui la contient (décidé par 08-D40 : seulement en `ERROR`, jamais en `NO`, et seulement si
   `$powerj.exitOnError` vaut `true`). C'est exactement la condition des handlers `err` (Q21). Bash est critiqué
   pour son `set -e`, à cause de ses exceptions (conditions, fonctions, sous-shells) ; sans `if` comme structure ni
   fonctions (D-05), powerj n'en aurait presque pas.

→ Q31. Je recommande 3), qui est le vrai besoin des scripts (« ne pas continuer après un échec »), 1) existant déjà.

**« Que toutes les instructions retournent un code d'erreur : ça simplifierait ? »** Oui, pour une raison concrète :
un code entier est ce qu'attend le monde extérieur. `powerj -c '…'` ou un script `.pj` doit rendre un code de sortie
au système, et `exit $?.code` doit marcher quelle que soit la dernière instruction. Mais le code **ne remplace pas** le
statut : un entier perd l'exception d'une expression Java et la liste des erreurs d'une cmdlet. Je propose donc que
chaque statut **calcule** un code (sans le stocker, pour garder 08-D3), selon une table fixe :

| Statut | `code` |
|---|---|
| `Native` | son code de sortie ; 0 s'il a été arrêté par l'aval |
| `Cmdlet`, `Builtin`, `Java` | ~~0 en cas de succès, 1 en cas d'échec~~ remplacé par 08-D48 : 0 en cas de succès, 1 pour `NO`, 2 (ou le code de `Error`) pour `ERROR` |
| `Pipeline` | `pipefail` à `false` : le code de l'étage le plus à droite qui n'a pas été arrêté (08-D112) ; à `true` : celui de l'étage en `ERROR` le plus à droite, sinon de l'étage en `NO` le plus à droite, 0 s'il n'y en a pas (08-D76) |
| `Background` | 0 |
| `Cancelled` | 130 (128 + SIGINT, comme bash) |
| `SyntaxError` | 2 (comme bash) |

Et `success` devient simplement `code == 0` (revue 11 : défini comme `outcome == SUCCESS`, ce qui revient au même). Un appel de bloc (`$f()`) est une expression Java ; un groupe a le
statut, donc le code, de sa dernière instruction exécutée (08-D7). → Q32.

### 4.12 `if` et `while` comme cmdlets d'un module `controles` ? (revue 7)

Ta proposition :

```text
mod-load controles
if --condition {Files.exists(Path.of("project"))} --then {(cd build; mvn clean install)} --else {(mkdit build)}
if -c {Files.exists(Path.of("project"))} || $ansi.read("The project doesn't exist!")

$i = new java.util.concurrent.atomic.AtomicInteger(0)
while --condition { $i.get() < 10 } --do {Files.createFile($project.resolve("file_"+$i)); $i.incrementAndGet();} [--doWhile]
```

**Tu as raison sur le fond : ce n'est pas de la grammaire.** Une commande qui reçoit des blocs et décide de les
exécuter, ou pas, ou plusieurs fois, n'ajoute rien au parseur : le bloc diffère déjà l'exécution. C'est exactement le
modèle de Tcl, où `if`, `while` et `for` sont des commandes ordinaires qui reçoivent des scripts entre accolades, et ce
modèle marche depuis 35 ans. `if` est déjà une commande à blocs (08-D19). Mon « premier pas vers un langage » du §4.7
était donc mal formulé : le risque n'est pas la syntaxe.

**Le risque est ce qu'une boucle oblige à spécifier.** Que `while` soit une cmdlet ne fait disparaître aucune de ces
questions :

1. **Sortir d'une boucle** (`break`, `continue`) : dès la première boucle réelle, on en a besoin (« s'arrêter au
   premier fichier trouvé »). En Tcl, `break` est un code de retour spécial que `while` intercepte. En powerj, il
   faudrait un statut de plus dans `ExecutionStatus`, qui traverse les groupes et les blocs jusqu'à la cmdlet de
   boucle, et une règle pour un `break` hors de toute boucle.
2. **Écrire une variable depuis un bloc.** Ton exemple passe par `AtomicInteger` : c'est le symptôme. Si le corps d'un
   bloc est fait d'instructions powerj (un bloc peut contenir un groupe, 08-D19), alors `$i = $i + 1` doit modifier le
   `$i` du shell, et l'`AtomicInteger` est inutile. Si c'est du Java (une lambda), les variables capturées sont
   figées et chaque compteur demande un objet mutable. Il faut trancher ce que contient un bloc et ce qu'il peut
   modifier ; c'est la feature 22, mais une boucle rend la question pressante.
3. **Le statut d'une boucle** : celui de la dernière itération ? un succès quand le corps ne s'exécute jamais ? un
   échec de la condition elle-même (exception Java) ?
4. **Une erreur dans le corps** : arrête-t-elle la boucle ? Interaction avec `onError` (08-D8) et l'arrêt à la
   première erreur (Q31).
5. **La sortie** : chaque itération émet-elle dans le pipe au fil de l'eau (streaming) ? `while … | first 3` doit-il
   arrêter la boucle (arrêt par l'aval, Q5) ?
6. **Ctrl+C** pendant une boucle qui n'appelle aucun natif (feature 03) ; une boucle Java pure doit rester
   interruptible.
7. **Puis les fonctions** : avec `if` et `while`, on veut réutiliser un bloc avec des paramètres. D-05 annule aussi les
   fonctions.

Chacune a une réponse, mais l'ensemble est le cahier des charges d'un langage, que D-05 a choisi de ne pas écrire en
v2.

**Les cas d'usage réels d'une boucle dans un shell sont deux, et le pipeline les couvre mieux :**

- **Compter ou parcourir** : `IntStream.range(0, 10) | map { Files.createFile($project.resolve("file_" + $_)) }`
  (revue 8 : un flux Java en tête de pipeline émet déjà ses éléments un par un, FR-30b ; pas besoin d'une cmdlet
  génératrice). Pas d'état mutable, pas de `break` (on coupe avec `first`, `where`), sortie en streaming,
  Ctrl+C déjà traité par le pipeline. C'est le choix de PowerShell (`1..10 | ForEach-Object`) et de nushell.
- **Attendre ou réessayer** (« attendre que le serveur réponde ») : une cmdlet dédiée, par exemple
  `retry --timeout 30s --interval 1s { (curl -fs http://localhost:8080) }`, vaut mieux qu'un `while` : elle borne le
  temps, gère l'attente entre deux essais, et son statut est évident (succès si un essai réussit, échec au bout du
  délai). Un `while` écrit à la main oublie le délai maximal une fois sur deux.

**Un module `controles` pour `if` : non.** `if` fait partie du modèle de succès de cette fiche (08-D1 : c'est la seule
façon de transformer une condition en statut). S'il était dans un module optionnel, un script devrait commencer par
`mod-load controles` pour tester l'existence d'un fichier, et un script sans cette ligne échouerait chez quelqu'un qui
ne charge pas le module. `if` reste une commande interne. (Revue 9 : une cmdlet **intégrée**, toujours chargée, §4.14.)

**Un module tiers pourra-t-il écrire un `while` ?** Oui, si l'API d'extension (feature 64) permet à une cmdlet
d'appeler un bloc plusieurs fois, ce qui est de toute façon nécessaire pour `each` et `retry`. On ne peut pas
l'interdire et il n'y a pas de raison de le faire. Mais sans `break` dans le cœur (point 1), ce `while` resterait
limité, et c'est un choix assumé.

**Remarques sur les exemples :**

- `(cd build; mvn clean install)` : en bash, `( )` est un sous-shell et le `cd` ne sort pas. En powerj, un groupe
  **partage l'état du shell** (08-D4) : après cette ligne, le répertoire courant est `build`. Le réflexe bash trompe
  ici ; pour isoler, il faut `$( … )`, ou revenir avec `cd -`. Et `;` lance `mvn` même si `cd build` échoue, donc dans
  le mauvais dossier : `&&` est le bon connecteur.
- La condition teste `project`, les branches travaillent sur `build` (et `mkdit`) : sans doute une coquille.
- `$ansi` n'existe plus en v2 (01-D6 : classe `Ansi`), et un message d'erreur passe plutôt par une cmdlet d'écriture
  sur stderr.
- `--doWhile` : les options v2 s'écrivent en minuscules avec tirets (`--pass-thru`) ; ce serait `--do-first` ou
  `--at-least-once`. → Q36.

**Revue 8.** Accord sur les remarques ; le module `controles` est abandonné. Trois précisions :

- **`IntStream.range(0, 10)` suffit** pour compter : un flux en tête de pipeline émet ses éléments un par un
  (FR-30b). J'ai corrigé l'exemple ci-dessus.
- **La syntaxe de `retry`** : tu as raison, mon exemple était faux. Un bloc contient du **Java** (une expression, ou
  des instructions séparées par `;`), et une commande s'y exécute dans un **groupe** :
  `retry --timeout 30s --interval 1s { (curl -fs http://localhost:8080) }`, comme `on-event exit { (rm -r $tmp) }`.
  `retry` juge un essai au **statut** de l'exécution du bloc, jamais à sa valeur (08-D1) ; ce statut vient de la règle
  du §6.2 : une instruction échoue si une commande native qu'elle exécute rend un code non nul. Q36d est reformulée en
  conséquence.
- **Le nom de la cmdlet `range`** (fiche 50) : à revoir, je suis d'accord, pour trois raisons.
  1. **`range` évoque une génération** : `IntStream.range`, `range()` de Python, `seq`. On s'attend à ce que
     `range 0 10` produise des nombres, alors qu'elle filtre un flux.
  2. **Une même option a trois sens** : `--from 5` est une position, `--from Paul` une expression régulière (avec
     `--property`), `--from { … }` une condition. Le lecteur doit regarder le type de la valeur pour comprendre la
     ligne.
  3. **Les positions commencent à 1**, alors que tout le reste est Java, où les index commencent à 0 : ton exemple
     `IntStream.range(0, 10) | range --from 5 --to 7` donne `4 5 6`, ce qui surprend.

  Proposition, à reporter dans la fiche 50 : séparer les deux usages. Les **positions** passent par `skip n` et
  `first n` (`… | skip 4 | first 3` donne `4 5 6` sans question d'origine des index), comme `Stream.skip` et
  `Stream.limit`. Les **conditions** passent par une cmdlet **`section`** (revue 10 ; `between` au départ) : `section --from { $_ == 5 } --to { $_ == 7 }`,
  le « motif de plage » de `sed` et `awk` (`/début/,/fin/`), avec `--exclude` et `--repeat`. Les expressions
  régulières sur une propriété s'écrivent alors en bloc (`{ $_.name.matches("Paul.*") }`) ou restent une forme de
  `section` avec `--property`. → Q38.

### 4.13 `if { false }` : une erreur bloquante ? (revue 8)

Ta proposition : `if` étant une commande comme les autres, son succès se calcule comme celui des cmdlets ;
`if { false }` lèverait une erreur bloquante, et `if { false } || "Error!"` afficherait `Error!`.

**Oui, une cmdlet a deux sortes d'erreurs.** Une erreur **non bloquante** porte sur un objet : elle est affichée sur
stderr, et la cmdlet continue avec l'objet suivant (`ls -r` sur un dossier illisible). Une erreur **bloquante** arrête
la cmdlet, et tout le pipeline (Q14). Les deux font échouer l'instruction (§6.2, Q3), sauf une erreur non bloquante
sous `SILENT` (08-D39).

**Le résultat que tu veux est déjà celui de 08-D19** : sans branche exécutée, le statut de `if` est celui de la
condition, donc `if { false } || "Error!"` affiche `Error!`. La seule différence est le moyen : une erreur, ou un
échec sans erreur.

**Une condition fausse ne doit pas être une erreur**, parce qu'une erreur fait plus qu'échouer :

1. **elle s'affiche** : `if { Files.exists(p) } || mkdir build` écrirait un message d'erreur sur stderr chaque fois
   que le dossier n'existe pas, alors que c'est le cas prévu ;
2. **elle arrête le pipeline** si elle est bloquante (Q14), et elle est soumise à `onError` (08-D8) ;
3. **elle déclenche les handlers `err`** et l'arrêt à la première erreur (Q21, Q31), qui ne doivent réagir qu'aux
   vrais problèmes.

**Le modèle existe déjà pour les natifs** : `grep motif f` sans correspondance rend 1 **sans rien afficher**, et
`test -f x` rend 1 si le fichier n'existe pas. C'est un échec, pas une erreur. La règle cohérente est donc :

> **Une erreur entraîne un échec ; un échec n'est pas forcément une erreur.**

`if` a ainsi trois issues, comme `grep` :

| Condition | Statut | Affichage | Code |
|---|---|---|---|
| rend `true` | succès (ou statut de `--then`) | rien | 0 |
| rend `false` | échec (ou statut de `--else`) | rien | 1 |
| lève une exception, ou ne rend pas un `boolean` | échec, erreur bloquante | message sur stderr | 2 (08-D29, 08-D31) |

Le code 2 pour une condition en erreur suit `grep` et `test`, qui distinguent « non » (1) de « je n'ai pas pu
répondre » (2) → Q37, décidé (08-D29). La table complète des codes est celle de 08-D48.

**Corollaire** : la règle du §6.2 disait qu'une instruction échoue « si, et seulement si » elle affiche une erreur, lève
une erreur bloquante ou exécute un natif qui rend un code non nul. Elle oubliait la condition fausse de `if` : je l'ai
complétée.

### 4.14 Ce qu'une cmdlet fait d'un bloc ; un bloc peut-il modifier le shell ? (revue 9)

Vérifié dans le code et la spécification v1 (`ScriptBlock`, FR-31, FR-66, FR-81).

**Une cmdlet peut déjà exécuter un bloc plusieurs fois.** C'est ce que font `where` et `map` : une fois par objet.
`ScriptBlock.invoke(objet)` peut être appelé autant de fois qu'on veut, et chaque appel a ses propres variables
locales (FR-81), ce qui permet aussi les appels récursifs. Ma formule de Q36c (« si l'API le permet ») était donc
trompeuse : c'est déjà le cas, et rien ne le rend dangereux. Les deux points délicats sont déjà traités : Ctrl+C
(`invoke` lève une `CancellationException`), et l'aperçu (la vérification se fait au moment de chaque appel, FR-66).

**Ce qu'une cmdlet reçoit d'un bloc, en v1** : une **valeur**, ou une **exception**. `invoke` rend la valeur ;
`tryInvoke` rend un `Attempt` (valeur ou erreur), pour que `where` et `map` signalent l'erreur de cet objet et passent
au suivant. Il n'y a **pas de statut** : une commande native en échec dans un groupe du bloc
(`{ (curl -fs …) }`) ne se voit pas, puisque le groupe rend simplement sa sortie. C'est suffisant pour `map` et
`where`, qui travaillent sur des valeurs, mais pas pour `if --then` (« le statut de `if` est celui de la branche »)
ni pour `retry` (« un essai réussit si… »). Il faut donc que l'API donne aussi le **statut** de l'appel :
par exemple `BlockResult run(Object current)`, avec la valeur et l'`ExecutionStatus` (§6.3). → Q40.

Ce que `map` et `where` font d'un bloc qui échoue sans exception (un natif en échec dans un groupe) est à dire au
même endroit. Proposition : comme une exception, une erreur non bloquante pour cet objet (« le bloc a échoué : curl,
code 7 »), puisqu'un natif qui rend un code non nul fait échouer l'instruction (§6.2). `(^grep x $_ || void)` sert
quand un code non nul est attendu.

**Pourquoi un bloc ne peut pas modifier une variable du shell en v1.** C'est un **choix** (FR-31 : « une variable du
shell s'affecte en début de ligne »), et pas une impossibilité technique. Il repose sur trois contraintes réelles :

1. **Les étages d'un pipeline s'exécutent en parallèle**, chacun dans son virtual thread. Dans
   `ls | map { $n = $n + 1 } | where { $n > 3 }`, le troisième étage lit `$n` pendant que le deuxième l'écrit : le
   résultat dépend de l'ordonnancement. Et `$n = $n + 1` n'est pas atomique (lire, puis écrire) : deux threads qui le
   font en même temps perdent des incréments. C'est l'équivalent du piège de bash
   (`cmd | while read x; do n=$((n+1)); done` perd `n`, parce que chaque étage est un sous-shell) ; powerj, lui,
   aurait des écritures concurrentes.
2. **Certains blocs s'exécutent en arrière-plan, pendant qu'une ligne tourne** : le titre de la fenêtre (01-D17), les
   handlers `job-end` (FR-82, sur leur propre thread), les streams parallèles. Un tel bloc qui écrit une variable
   change l'état du shell au milieu d'une autre ligne.
3. **La v1 s'est alignée sur la règle des lambdas Java** : une variable capturée n'est pas réaffectée (FR-81). Un
   développeur Java retrouve ses repères.

`AtomicInteger` contourne la contrainte 3, et règle l'atomicité pour un compteur, mais pas l'ordre des lectures
entre étages (contrainte 1).

**L'incohérence que la v2 doit lever.** La grammaire du §6.1 fait d'un groupe une suite d'**instructions**
(`statement = [ assignment ] pipeline`), et un groupe **partage l'état du shell** (08-D4). Un bloc pouvant contenir
un groupe (08-D19), `{ ($i = $i + 1) }` et `{ (cd build) }` deviennent possibles en v2, alors que la v1 refuse le
premier (« `$i =` inattendu »). Et c'est voulu pour `if` : `if { … } --then { (cd build) }` doit changer de
répertoire. La vraie question n'est donc pas « les variables dans un bloc », mais **« un bloc peut-il changer l'état
du shell (variables, répertoire courant, environnement), et quand ? »** → Q39. Trois réponses possibles :

- a) **Jamais** : un bloc calcule une valeur ; un groupe dans un bloc travaille sur une copie de l'état, comme
  `$( … )`. Simple et sûr, mais `if … --then { (cd build) }` ne change pas de répertoire, ce qui rend `if` peu utile.
- b) **Toujours, comme un groupe** : un bloc est un morceau de ligne différé. Chaque écriture d'une variable est
  atomique ; un pipeline dont plusieurs étages écrivent la même variable a un résultat non défini, ce qui est
  documenté (comme en Java, où un compteur partagé entre threads demande un `AtomicInteger`). Les blocs exécutés en
  arrière-plan (titre, prompt, handlers `job-end`) ne peuvent pas changer l'état du shell : une affectation ou un
  `cd` y est une erreur (**revue 11 : interdiction supprimée, 08-D90** ; on documente la course, et `$( … )` isole).
  L'aperçu s'arrête déjà sur une affectation, vérifiée au moment de l'appel (FR-66).
- c) **Seulement sur le thread de la ligne** (branches de `if`, essais de `retry`, étage unique), pas dans un étage
  parallèle. Plus sûr que b), mais la règle dépend de la façon dont la cmdlet exécute le bloc, ce que l'utilisateur
  ne voit pas.

**Décidé : b) (08-D24).** *Recommandation : b).* C'est la seule réponse cohérente avec 08-D4 (« un groupe partage l'état ») et 08-D19 (« une
branche est un bloc »), et la seule qui rende `if --then { (cd build) }` utile. Le prix, un résultat non défini
quand plusieurs étages écrivent la même variable, est celui de tout langage à threads ; il se documente, et
`AtomicInteger` reste la réponse pour un compteur partagé.

**`if`, cmdlet intégrée.** Tu préfères que `if` soit une cmdlet fournie d'office par powerj, plutôt qu'une commande
interne. Je suis d'accord, et c'est même un bon test de l'API : une cmdlet intégrée n'utilise que l'API publique
(ADR 0003), donc si `if` peut s'écrire comme une cmdlet, un module tiers peut écrire `retry` ou `while` de la même
façon. Il lui faut exactement deux choses : le statut d'un appel de bloc (Q40), et des blocs qui peuvent changer
l'état du shell (Q39 b). Mon objection du §4.12 visait un module **optionnel** ; une cmdlet du module intégré,
toujours chargé comme `ls` et `where`, ne pose pas ce problème.

### 4.15 Deux façons d'exécuter un bloc, et le statut d'une cmdlet (revue 10)

Q40 couvre plus que « rendre un statut ». Il y a trois besoins distincts.

**1. Évaluer, ou exécuter à la place de la cmdlet.** `map` **évalue** son bloc : il veut une valeur ; `where` et la
condition de `if` le **testent** (revue 11, 08-D74). `if` et `retry` **exécutent** le leur : ils veulent que la commande se déroule. Si `if` évaluait
`--then { (mvn clean install) }`, la valeur du groupe serait la sortie **collectée** de `mvn` : rien ne s'afficherait
pendant le build, tout arriverait à la fin, la sortie entière resterait en mémoire, et `--then { (vim f) }` ne
marcherait pas (`vim` n'aurait pas le terminal). Bash et PowerShell exécutent le corps d'un `if` à la place de
l'instruction. D'où trois modes (le troisième, tester, ajouté par 08-D74) :

| Mode | Pour | La sortie du bloc | La cmdlet reçoit |
|---|---|---|---|
| **tester** (08-D74) | la condition de `if`, `where`, les bornes de `section` | la sortie d'une commande qu'il exécute (`{ ( … ) }`) s'affiche à l'écran, sans passer dans le pipe (08-D33) | `TRUE`, `FALSE` ou `ERROR` |
| **évaluer** | `map` | la valeur du bloc, sortie d'un groupe comprise | valeur + statut |
| **exécuter à la place** | branches de `if`, essais de `retry`, handlers | part dans la sortie de la cmdlet, au fil de l'eau ; un natif en fin de ligne garde le terminal | statut |

**2. Recevoir le statut.** Un résultat qui porte valeur et statut, plutôt qu'une exception quand le bloc échoue
(contrôle de flux par exceptions, valeur perdue, et `if` devrait attraper l'exception d'un `grep` sans
correspondance, qui n'est pas une erreur) ou qu'une propagation automatique (fausse pour `retry`, qui réussit après
deux essais ratés).

**3. Fixer son propre statut.** Aujourd'hui une cmdlet réussit, ou échoue en signalant une erreur. `if` doit en plus
**échouer en silence** (condition fausse sans `--else`, §4.13) et **prendre tel quel le statut de sa branche**
(08-D19 : « pas d'enveloppe »).

Esquisse (noms à fixer dans la feature 64 ; `test` ajouté par 08-D74, `invoke` retiré et `CmdletContext` complété
par 08-D75, revue 11) :

```java
public interface ScriptBlock {                // une méthode par sorte de bloc : condition, valeur, exécuté
    TestResult test(Object current);          // condition : TRUE, FALSE ou ERROR (if, where, section)
    Evaluation evaluate(Object current);      // valeur + statut, sans exception (remplace tryInvoke)
    BlockRun run(Object current);             // exécute à la place : la sortie va dans celle de la cmdlet
}
sealed interface TestResult { record True() … ; record False() … ; record Error(ExecutionStatus status) … }
record Evaluation(Object value, ExecutionStatus status) { }
// BlockRun : opaque, porte le statut ; seul le moteur en fabrique

interface CmdletContext {
    void error(…);                            // erreur non bloquante, pour un objet : traitée par onError (08-D39)
    void fail();                              // « non », sans erreur : No(1) (condition fausse)
    void fail(int code);                      // « non » avec un code de 1 à 125 : No(code) (08-D32)
    void adopt(BlockRun run);                 // le statut du bloc devient celui de la cmdlet
}
// erreur bloquante : une exception levée par la cmdlet (nom du type à fixer dans la feature 64)
```

`invoke` (la valeur, ou une exception), la méthode de la v1, n'est pas gardée (08-D75) : `evaluate` rend la même
valeur sans exception, avec le statut, et deux méthodes pour un bloc valeur feraient doublon.

`if` s'écrit alors comme une cmdlet ordinaire (08-D23) :

```java
switch (condition.test(null)) {
    case TestResult.True t  -> { if (then != null) context.adopt(then.run(null)); }
    case TestResult.False f -> { if (otherwise != null) context.adopt(otherwise.run(null)); else context.fail(); }
    case TestResult.Error e -> throw new BlockingError(e.status());   // aucune branche ; nom du type : feature 64
}
```

**`test`, la méthode des conditions (08-D74, revue 11).** Pour que le code 1 d'un natif soit un « non » et que la
sortie d'un groupe s'affiche au lieu de devenir une valeur, le moteur doit savoir que le bloc est une condition. La
cmdlet le lui dit en appelant `test` ; le moteur applique alors toutes les règles d'une condition, et aucune cmdlet
n'a à les connaître :

| Le bloc | `TRUE` | `FALSE` | `ERROR` |
|---|---|---|---|
| Java (`{ $_.size > 10 }`) | rend `true` | rend `false` | exception, ou valeur qui n'est pas un `boolean` |
| réduit à un groupe (`{ (^grep -q x f) }`) | code 0 | code 1 à 125 | tout autre code non nul : 126 et plus, négatif (08-D107) ; erreur d'une cmdlet du groupe |

Ctrl+C traverse `test` comme partout (08-D64). Le moteur garde le statut de la condition pour le `$?` des branches
(08-D34). `if`, `where` et `section` ont ainsi exactement le même comportement, et une cmdlet tierce qui teste une
condition l'obtient sans rien réimplémenter. Chaque bloc suit l'une des trois règles, selon ce qu'il représente, et
non selon la cmdlet :

- **condition** (`test`) : 08-D27 et 08-D34 ; pour `where`, `FALSE` écarte l'objet en silence, `ERROR` est une erreur
  non bloquante pour cet objet ;
- **valeur** (`evaluate`, `map`) : la dernière instruction exécutée donne la valeur et le statut, la sortie des commandes
  précédentes s'affiche à l'écran (08-D111) ; si elle échoue, c'est une erreur non bloquante pour cet objet (08-D26) ;
- **exécuté** (`run`, branches de `if`, `retry`) : la cmdlet reçoit le statut et décide (08-D41).

`BlockRun` est opaque pour qu'une cmdlet ne puisse adopter qu'un statut produit par le moteur : un `Native` dans `$?`
vient toujours du moteur, jamais d'une cmdlet : d'un vrai processus, ou d'un lancement qui a échoué (126 non
exécutable, 127 introuvable : `ProcessBuilder.start` n'a créé aucun processus, 08-D79). Un bloc Java pur réussit toujours ; son statut peut être une constante partagée,
et `map` sur un million d'objets n'alloue rien de plus.

**Une condition faite d'une commande.** `if { (^grep -q TODO f) }` : la valeur du groupe est sa sortie (vide), pas un
`boolean`. Règle retenue : **un bloc réduit à un seul groupe, utilisé comme condition, vaut le succès du groupe**.
Elle se voit à la lecture, ne cache aucune erreur Java (`if { $list.size() }` reste une erreur), et vaut partout où un
bloc sert de condition : `ls -r | where { (^grep -q TODO $_.path) }` garde les fichiers qui contiennent `TODO`. Ce n'est
pas une entorse à la règle d'or : la valeur ne décide toujours pas du succès, c'est le succès qui sert de condition.

**Un vrai échec de la condition** (revue 10) : `if { $i / 0 > 10 } --then { … } --else { … }`. La condition lève une
`ArithmeticException`. Ce n'est ni « vrai » ni « faux », c'est « je n'ai pas pu répondre ». Ce cas ne passe **pas** par
`fail()`, réservé à la condition fausse :

| Condition | Branche exécutée | Affichage | Statut de `if` |
|---|---|---|---|
| `true` | `--then` | celui de la branche | celui de la branche (`adopt`) |
| `false` | `--else` | celui de la branche | celui de la branche (`adopt`) |
| `false`, sans `--else` | aucune | rien | échec silencieux (`fail`), code 1 |
| exception, ou valeur qui n'est pas un `boolean` | **aucune**, ni `--then` ni `--else` | message d'erreur sur stderr (`if: condition failed: ArithmeticException: / by zero`) | **erreur bloquante**, code 2 (Q37b) |
| bloc `{ ( … ) }` dont le groupe rend 1 à 125 | `--else` (c'est un « non », Q40d, 08-D34) | celui du groupe et de la branche | celui de la branche |
| bloc `{ ( … ) }` dont le groupe rend 126, 127, ou est tué par un signal | **aucune** (08-D34) | message de powerj (`mvnn: command not found`) | erreur |

Deux points comptent :

- **`--else` ne s'exécute pas quand la condition plante.** Sinon, une condition boguée prendrait toujours le chemin
  « non » sans qu'on le voie : `if { $config.get("port") > 0 } --else { (rm -r cache) }` effacerait le cache chaque
  fois que `port` manque. Bash ne peut pas faire cette distinction (un `if cmd` dont `cmd` plante prend le `else`) ;
  powerj le peut, parce qu'une exception Java n'est pas un code de retour.
- **C'est une erreur comme les autres** : elle s'affiche, et elle est vue par `onError`, l'arrêt à la première erreur
  (Q31) et les handlers `err` (Q21) quand l'instruction n'est pas testée. `if { $i / 0 > 10 } || "x"` affiche l'erreur
  **puis** `x` : le `||` voit un échec, comme pour n'importe quelle commande.

Le cas d'un groupe qui échoue dans `{ ( … ) }` reste un « non » et pas une erreur, parce qu'un code non nul est la
façon normale pour une commande de répondre « non » (`grep -q`, `test`, `diff`). Si la commande elle-même plante
(`grep` rend 2, fichier absent), elle affiche son propre message, et la branche `--else` s'exécute : c'est le
comportement de bash, et la seule information disponible.

**Une option `--else-on-crash` ?** (revue 10) Ta proposition :
`if --else-on-crash --condition { $i / 0 > 10 } --then { … } --else { … }`, pour prendre le chemin « non » quand la
condition plante. Le besoin est réel (« si on ne peut pas savoir, c'est non »), mais une option sur `if` le sert mal :

1. **Elle attrape tous les plantages, bugs compris.** `if --else-on-crash { $confg.get("port") > 0 } --else { (rm -r cache) }` :
   la faute de frappe `$confg` donne `null`, une `NullPointerException`, et `--else` s'exécute à chaque fois, sans
   qu'on voie le bug (revue 12 : une variable non définie est désormais une erreur de powerj, 08-D103 ; l'argument
   vaut pour toute exception). C'est le piège que « aucune branche sur un plantage » évite.
2. **Seule la condition sait quel échec est normal** : la division par zéro quand `$i` vaut 0, oui ; une méthode qui
   n'existe pas, jamais.
3. **Une option en appelle d'autres** (`--then-on-crash`, afficher ou non l'erreur…) : une politique d'erreurs propre
   à `if`, alors que `onError` (08-D8) existe.
4. **Elle ne sert qu'à `if`**, alors que le même besoin existe dans `where`, `map`, le prompt.

**Ce qui est retenu : le repli s'écrit dans la condition.** Le plus souvent, du Java ordinaire suffit, parce qu'on
sait quel cas est attendu : `{ $i != 0 && 100 / $i > 10 }`, `{ $config.get("port") != null && $config.get("port") > 0 }`.
Pour un vrai « si ça plante, prends cette valeur », une méthode d'une classe **importée par défaut**, comme `Ansi`
(01-D6) :

```text
if { Try.orElse({ 100 / $i > 10 }, false) } --then { … } --else { … }
ls | where { Try.orElse({ $_.size / $_.count > 3 }, false) }
```

`Try.orElse(bloc, valeurDeRepli)` évalue le bloc ; s'il lève une exception, il rend la valeur de repli. C'est un
`try/catch` réduit à une expression, que Java n'a pas. L'intention se voit à l'endroit exact où le plantage est
toléré, le reste de la ligne garde sa protection, et la méthode marche partout où il y a une expression. Deux
précisions à fixer dans la feature 22 : une annulation (Ctrl+C) n'est jamais attrapée, elle remonte ; et l'exception
attrapée n'est ni affichée ni comptée comme une erreur, puisque le repli est voulu.

**Un nom Java mal écrit (classe, méthode, champ) n'est jamais un repli (08-D81, revue 11 ; formulation précisée
revue 12 ; une variable non définie est aussi une erreur de powerj, 08-D103).** L'analyse ne vérifie pas les types (08-D45) :
`Fles.exists(p)` est du Java, et l'erreur arrive à l'exécution (`Java(exception)`, `ERROR`, code 2 ; dans une
condition, aucune branche). Mais `Try.orElse({ Fles.exists(p) }, false)` rendrait `false` à chaque appel, en silence.
Java a la réponse : une classe ou une méthode introuvable à l'exécution lève `NoClassDefFoundError` ou
`NoSuchMethodError`, des `LinkageError`, donc des `Error`. L'interpréteur fait de même : une classe, une méthode ou un
champ introuvable lève une `Error` de powerj, que `Try.orElse` (qui n'attrape que les `Exception`) laisse passer, comme
l'annulation (08-D64).

### 4.16 Trois issues : succès, « non », erreur (revue 10)

**Bash ne connaît que « 0 = succès, le reste = échec ».** « 1 = non, 2 = erreur » est seulement la convention des
commandes qui répondent à une question (vérifié, bash 5.2) : `grep` (1 pas trouvé, 2 fichier absent), `test`
(1 faux), `diff` (1 différents, 2 problème). Beaucoup d'autres rendent 1 pour une vraie erreur (`false`, `mvn` dont le
build échoue) ou un code par type d'erreur (`curl`). Bash réserve 2 aux erreurs de syntaxe, 126 à « pas exécutable »,
127 à « introuvable », 128 + n à un arrêt par signal. Et `set -e` s'arrête sur le « non » de `grep` : un piège connu.

**Ta proposition** : coder l'issue par le signe du code (0 succès, négatif « non », positif erreur). L'idée des trois
issues est retenue, pas le signe : un code de sortie de processus va de 0 à 255 (`exit(-1)` devient 255, l'appelant
verrait une erreur) ; les natifs disent « non » avec un code positif (`grep`, `test`, `diff`), qu'on ne peut pas
reclasser ; et `$?` est un objet, qui peut nommer l'issue au lieu de la cacher dans un signe.

**Ce qui est retenu (08-D31)** : `$?` nomme son issue, et les mécanismes regardent l'issue, jamais le code.

| Issue | `$?.outcome` | `$?.code` | `&&` / `\|\|` | Message | Arrêt à la 1re erreur, handlers `err`, `onError` |
|---|---|---|---|---|---|
| succès | `SUCCESS` | 0 | succès | non | non |
| « non » | `NO` | 1 à 125 : `fail(n)` d'une cmdlet, natif exécuté comme condition (08-D34) | échec | non | **non** |
| erreur | `ERROR` | cmdlet, Java, syntaxe : 2 (ou le code de `Error`, 2 à 125) ; **natif hors condition : tout code non nul, 1 compris** | échec | oui | **oui**, si l'instruction n'est pas testée |
| annulation (Ctrl+C, 08-D67) | `CANCELLED` | 130 | la ligne est abandonnée (08-D63) | non | **non** : handlers `int` (08-D63) |

Le code suit la convention de `grep` et `test` pour les commandes de powerj : un script lancé depuis bash rend un code
que bash comprend. **Pour un natif, le code ne dit pas l'issue** (08-D73) : powerj ne connaît pas le sens de ses codes,
et ne distingue « non » d'« erreur » que dans une condition (08-D34). Ailleurs, tout code non nul est `ERROR` :
`mvn install` qui rend 1 arrête un script sous `exitOnError` et déclenche `err`. Pour l'opérande de gauche d'un `&&`
ou d'un `||`, cela ne change rien : les deux connecteurs réagissent de la même façon à `NO` et à `ERROR`, un opérande
testé ne déclenche ni `exitOnError` ni `err`, et powerj n'ajoute aucun message pour un natif.

| Ligne, `grep` rend 1 | Issue | Effet |
|---|---|---|
| `if { (^grep -q x f) } --else { "absent" }` | `NO` | `absent` s'affiche ; jamais d'arrêt |
| `^grep -q x f \|\| "absent"` | `ERROR`, testé | `absent` s'affiche ; pas d'arrêt, pas d'`err` |
| `^grep -q x f` seul, `exitOnError = true` | `ERROR` | `err`, puis le script s'arrête (comme `set -e`) ; `\|\| void` ou `if` l'évitent | L'exemple qui motive la règle : avec l'arrêt à la première erreur actif,
`if { Files.exists(Path.of("old.log")) } --then { (rm old.log) }` ne doit pas arrêter le script quand le fichier
n'existe pas ; c'est un « non ».

**L'objet que rend une cmdlet (08-D32 ; nommé `CmdletResult` par 08-D66).** Ta proposition : un objet qui porte
l'issue et le code, et refuse `SUCCESS` avec un code non nul. Retenue, en rendant les combinaisons incohérentes
**impossibles à écrire** plutôt que refusées à l'exécution (le principe de 08-D3) :

```java
public sealed interface CmdletResult {
    record Success() implements CmdletResult { }                          // pas de code : c'est 0
    record No(int code) implements CmdletResult { … }                     // 1 à 125, 1 par défaut
    record Error(String message, int code) implements CmdletResult { … }  // 2 à 125, 2 par défaut ; message obligatoire
    static CmdletResult success() { … }
    static CmdletResult no() { return new No(1); }
    static CmdletResult error(String message) { return new Error(message, 2); }
}
```

Le nom `Outcome` est réservé à l'enum de `$?.outcome` (`SUCCESS`, `NO`, `ERROR`, `CANCELLED` ; 08-D66, 08-D67),
importée par défaut : `if { $?.outcome == Outcome.NO } --then { … }` (08-D94).

Les codes 126 à 255 sont réservés au shell (une cmdlet ne peut pas se faire passer pour un Ctrl+C). Une cmdlet crée
rarement l'objet elle-même : sans rien faire, elle réussit ; une erreur signalée donne `Error` ; `context.fail()`
donne `No` (`fail(code)` pour un code précis) ; `context.adopt(run)` reprend le statut d'un bloc (08-D29).

**Une commande utilisée comme condition (08-D33, correction de Q40d).** `if -c {(mvn clean install)} || "Build on error..."` :
avec Q40a, la condition est évaluée, et la sortie d'un groupe évalué est collectée ; le journal de `mvn` (ses lignes
`[ERROR]` comprises, écrites sur la sortie standard) serait avalé, et on verrait `Build on error...` sans savoir
pourquoi. Correction : **une commande utilisée comme condition (`{ ( … ) }`) s'exécute avec sa sortie affichée à
l'écran**, comme en bash (`if grep motif f` affiche les lignes trouvées, d'où `-q`) ; cette sortie ne part jamais dans
le pipe, où elle se mêlerait aux objets de `where`. Ici, `if` n'apporte d'ailleurs rien :
`(mvn clean install) || "Build on error..."` fait la même chose.

**Le code d'une commande native dans une condition (08-D34).** powerj ne connaît pas le sens d'un code (13 est « réponse
FTP invalide » pour `curl`). Il ne l'interprète pas, mais distingue la commande qui **répond** de celle qui **n'a pas
pu répondre** :

| Code rendu | Issue | Message de powerj | Branche |
|---|---|---|---|
| 0 | succès | aucun | `--then` |
| 1 à 125 | « non » | aucun ; seulement ce que la commande écrit elle-même | `--else` |
| 126, 127 (pas exécutable, introuvable) | erreur | `mvnn: command not found` | aucune |
| 130 (Ctrl+C) | annulation | — | aucune, la ligne s'arrête |
| 128 + n, autre signal | erreur | `mvn: killed by SIGSEGV` | aucune |

Une faute de frappe (`if { (mvnn install) } --else { … }`) ne part donc pas en silence dans `--else`, ce que bash ne
sait pas éviter. **Dans une branche, `$?` est le statut de la condition**, comme dans le `else` de bash :
`if { (curl -fs $url) } --then { "ok" } --else { "curl a échoué : code " + $?.code }`.

### 4.17 Masquer la sortie : pas d'option sur `if`, une cible `void` (revue 10)

**Une option `--no-output` sur `if` ?** Ta proposition : `if --no-output --condition {(mvn clean install)} --then {...}`,
pour ne pas afficher la sortie d'une commande utilisée comme condition (08-D33). Non retenue (08-D35) :

1. **Elle ne servirait qu'à `if`**, alors que le même besoin existe dans `where { (^grep … $_.path) }`,
   `retry { (curl …) }`, et partout où une commande sert de condition.
2. **Son effet serait ambigu** : la condition seule, ou aussi les branches ? la sortie standard, ou aussi les
   erreurs ? À la lecture, on croirait que `if` ne produit plus rien.
3. **Elle referait ce que font les redirections** : le même raisonnement que pour `--else-on-crash` (Q41).

Ce qui existe déjà : l'option de silence de la commande elle-même (`grep -q`, `mvn -q`), ou une redirection dans le
groupe, comme en bash. L'endroit où l'on coupe se voit dans la ligne, on choisit quel flux masquer, et ça marche
partout.

**Le manque réel : une destination « nulle » portable.** `/dev/null` n'existe pas sous Windows (`NUL`). Ta
proposition : **`void`** comme cible de redirection (08-D36).

```text
if { (mvn clean install > void) } --then { … }         # masque la sortie, garde les erreurs
if { (mvn clean install > void 2>&1) } --then { … }    # masque tout
ls -r / 2> void | count                                # ignore les erreurs d'accès
```

- **Portable** : le même mot sous Linux, macOS et Windows, sans traduction de chemin.
- **Sans conflit** : `void` est un mot réservé de Java ; il ne peut nommer ni une variable ni une méthode, et powerj
  ne définit pas de méthodes.
- **Lisible** : un développeur Java comprend `> void` sans explication.
- **Des précédents** : bash donne déjà un sens spécial à certaines cibles de redirection (`/dev/tcp/hôte/port`,
  `/dev/stdin`, `/dev/fd/N`).

**Réalisation**, sans `PrintStream` maison : le JDK fournit déjà deux puits, et le choix dépend d'une seule
question : **powerj doit-il lire le flux de toute façon ?**

1. **Non : la sortie ne va nulle part ailleurs que dans `void`** → **`ProcessBuilder.Redirect.DISCARD`** (Java 9).
   C'est le cas d'un natif dont la sortie redirigée vers `void` n'est pas transmise à un autre étage : en fin de
   ligne (`mvn clean install > void`), ou dans une condition (`if { (mvn clean install > void) } …`). powerj donne
   au processus, à son lancement, le « fichier nul » du système (`/dev/null` sous Unix, `NUL` sous Windows) comme
   sortie. Le **système** jette les octets : ils ne passent jamais par powerj, aucun thread ne les lit, et un `mvn`
   très bavard ne coûte rien. Même chose pour `2> void` avec `redirectError(Redirect.DISCARD)`.

2. **Oui : powerj lit le flux pour une autre raison** → **`OutputStream.nullOutputStream()`** (Java 11 ; méthode
   statique de la classe `java.io.OutputStream`, vérifiée ; ses sœurs sont `InputStream.nullInputStream()`,
   `Reader.nullReader()` et `Writer.nullWriter()`). Son usage réel : une **cmdlet qui écrit des octets** (des
   données brutes plutôt que des objets) dans le flux que powerj lui donne. powerj ne peut pas l'empêcher d'écrire ;
   avec `> void`, il lui donne un `nullOutputStream()`, dont les `write` ne font rien.

   L'autre cas est un `> void` **juste avant un `|`** (`mvn clean install > void | grep ERROR`). Il est **permis,
   mais sans effet** (08-D37, ci-dessous) : `grep` reçoit toute la sortie de `mvn`, et la copie destinée à `void`
   n'est gardée nulle part. `Redirect.DISCARD` est impossible ici, puisqu'il jetterait tout avant `grep` ; la copie
   part dans un `nullOutputStream()`, ou n'est simplement pas faite : le résultat est le même.

3. **Les objets d'une cmdlet** sont jetés **avant d'être mis en forme**, dans les deux situations : `ls -r / > void`
   ne formate aucune ligne de tableau, et `ls -r / > void | count` passe les objets à `count` sans en formater la
   copie. Mettre en forme pour jeter serait du travail perdu.

| Situation | Exemple | Puits | Qui jette |
|---|---|---|---|
| sortie d'un natif qui ne va nulle part ailleurs | `mvn clean install > void` | `Redirect.DISCARD` | le système |
| erreurs d'un natif | `mvn clean install 2> void` | `Redirect.DISCARD` (`redirectError`) | le système |
| octets d'une cmdlet | cmdlet qui écrit des données brutes `> void` | `OutputStream.nullOutputStream()` | powerj |
| `> void` juste avant un `\|` (**sans effet**) | `mvn clean install > void \| grep ERROR` | `OutputStream.nullOutputStream()`, ou pas de copie | powerj ; `grep` reçoit tout |
| objets d'une cmdlet | `ls -r / > void`, `ls -r / > void \| count` | aucun : objets ignorés avant mise en forme | powerj |

- **Un fichier nommé `void`** s'écrit `> ./void` : le prix habituel d'un nom réservé.
- **`/dev/null` n'est pas traduit** : c'est un chemin ordinaire, qui marche sous Unix parce qu'il y existe ; sous
  Windows, on écrit `void`. Aucune magie sur les chemins, un seul moyen portable.
- **`> void` ne change pas le statut** : `if` voit toujours le code de `mvn`. `>> void` est permis et fait la même
  chose.

**Une redirection avant un `|` est un `tee`, `void` compris (08-D37).** C'est la règle de 08-D11, sans exception
pour `void` : l'étage suivant reçoit **toujours** toute la sortie, et la cible de la redirection en reçoit une copie.
Le choix de la cible appartient à l'utilisateur :

```text
mvn clean install > alllogs.txt | grep ERROR    # utile : grep filtre, et le journal complet est gardé
mvn clean install > void | grep ERROR           # permis, sans effet : la copie n'est gardée nulle part
mvn clean install | grep ERROR                  # identique à la ligne précédente
mvn clean install 2> void | grep ERROR          # utile : les erreurs de mvn, qui ne vont pas dans le pipe, sont jetées
```

powerj ne refuse pas `> void |` et n'avertit pas : une règle sans cas particulier vaut mieux qu'une exception, même
pour une ligne inutile. **Piège à documenter pour un utilisateur de bash** : en bash, `mvn > /dev/null | grep ERROR`
ne transmet **rien** à `grep`, puisque la sortie part dans `/dev/null` au lieu du pipe ; en powerj, `grep` reçoit
tout. Pour ne rien transmettre à l'étage suivant, on retire le `|`.

### 4.18 `onError` et `exitOnError` : deux réglages, deux moments (revue 11)

**Deux réglages, car ils n'agissent pas au même niveau** (08-D39). `onError` décide **à l'intérieur** d'une commande
(une cmdlet rencontre une erreur non bloquante : elle continue ou elle s'arrête ?). `exitOnError` décide **entre** les
instructions (une instruction s'est terminée en erreur : passe-t-on à la suivante ?). Exemple : `ls -r /data` parcourt
1 000 fichiers dont 3 illisibles, puis une ligne suit.

- `onError = CONTINUE`, `exitOnError = true` : `ls` liste tout ce qu'il peut, affiche les 3 erreurs, **puis** le
  script s'arrête. On finit le travail, puis on s'arrête.
- `onError = STOP` : `ls` s'arrête **au premier** fichier illisible ; le reste du listage est perdu.
- `onError = CONTINUE`, `exitOnError = false` : `ls` liste tout, et le script continue.

PowerShell n'a qu'un réglage : `$ErrorActionPreference = 'Stop'` fait les deux à la fois, et on ne peut pas dire
« finis le listage, puis arrête le script ». Les fusionner ferait perdre cette distinction.

| Réglage | Moment | Valeurs | Défaut | Priorité |
|---|---|---|---|---|
| `$powerj.onError` | à **chaque erreur non bloquante**, pendant une commande | enum `OnError` : `CONTINUE`, `SILENT`, `STOP` (08-D94) | `CONTINUE` | `--on-error` sur la commande l'emporte |
| `$powerj.exitOnError` | à la **fin de chaque instruction** en `ERROR` non testée | `boolean` | `false` | aucun réglage par commande : on écrit `\|\| …` |

Les deux sont des réglages de sens (08-D18) : affectés dans `profile.pj` en interactif, dans l'en-tête d'un script
sinon (08-D17).

**La décision appartient au moteur, jamais à la cmdlet.** Une cmdlet ne fait que **signaler** : `context.error(…)`
pour une erreur non bloquante, une exception pour une erreur bloquante, `context.fail()` pour un « non » (08-D32).
Aucune cmdlet ne lit `onError` ni `exitOnError` : toutes se comportent de la même façon, cmdlets tierces comprises.

**Les trois valeurs d'`onError`** :

- `CONTINUE` : l'erreur s'affiche, la commande continue ; l'instruction finit en `ERROR`.
- `SILENT` : l'erreur ne s'affiche pas ; elle est gardée dans `$?.errors` ; l'instruction **n'échoue pas** à cause
  d'elle. C'est la règle du §6.2 (une instruction échoue si elle **a affiché** une erreur) : `SILENT` veut dire
  « j'accepte ces erreurs ».
- `STOP` : la première erreur non bloquante devient bloquante ; elle s'affiche, arrête le pipeline (Q14), et
  l'instruction finit en `ERROR`.

`onError` est lu **au démarrage de chaque commande** : le changer pendant qu'un pipeline tourne ne change rien aux
commandes déjà lancées.

**Ce qui produit `ERROR`, selon la commande** :

| Commande | Ce qui produit `ERROR` | `onError` |
|---|---|---|
| expression Java | une exception qui en sort (bloquante, code 2), ou une classe, une méthode, un champ introuvable ; jamais la valeur (règle d'or). `Try.orElse` attrape l'exception : rien ne sort, donc pas d'erreur ; il laisse passer l'introuvable (08-D81) et l'annulation. | sans objet |
| cmdlet | une erreur affichée, non bloquante ou bloquante ; `fail()` donne `NO` | décide pour chaque erreur non bloquante |
| natif | un code non nul (le message est le stderr de la commande ; powerj n'ajoute rien, sauf pour 126, 127 et les signaux, 08-D34) | sans objet : powerj ne voit pas à l'intérieur d'un natif |

`if`, `map`, `where`, `retry` sont des cmdlets comme les autres : le moteur ne sait rien d'elles (voir « le bord d'un
bloc » ci-dessous).

**Comment l'erreur se combine et remonte (08-D40).** Trois niveaux : l'**étage** (une commande ou un groupe entre deux
`|`), l'**instruction** (un pipeline, d'un étage ou plus, avec son éventuelle affectation), la **ligne** (des
instructions reliées par `&&`, `||`, `;`, `&` ou un retour à la ligne). Un groupe `( … )` contient une ligne complète
et produit un seul statut, ce qui lui permet d'être un étage d'un pipeline parent.

| Construction | Statut | Ce que juge `exitOnError` |
|---|---|---|
| étage | — | rien : un étage n'est pas une instruction |
| instruction (pipeline) | selon `pipefail` (08-D38) ; à `true`, l'`ERROR` la plus à droite l'emporte sur un `NO` (08-D76) ; un étage arrêté par l'aval ne compte pas | elle-même, à sa fin |
| `&&`, `\|\|` | 08-D7 | l'opérande de gauche est **testé** ; le dernier ne l'est pas (règle de bash) |
| `;`, retour à la ligne | celui de la dernière instruction exécutée | chaque instruction |
| groupe `( … )` | celui de sa dernière instruction exécutée | une erreur arrête la ligne du groupe ; le groupe finit en `ERROR`, et la règle s'applique au niveau au-dessus |
| arrière-plan `&` | `Background` : succès dès le démarrage ; la fin de la tâche est signalée à part et ne juge rien (§5.2, §6.2, 08-D71) | jamais pour la ligne qui l'a lancée (comme bash) ; **dans** la tâche, les mêmes règles qu'au premier plan, avec le réglage copié au lancement (08-D78) |
| affectation `$x = cmd` | celui de `cmd` | comme une instruction (comme `x=$(false)` en bash) |

La règle tient en une phrase : **une instruction en `ERROR` qui n'est pas testée arrête la ligne qui la contient.**
Si cette ligne est celle d'un groupe, le groupe finit en `ERROR` ; il est un étage d'une instruction du niveau
au-dessus, où la même règle s'applique. L'erreur remonte jusqu'à un `&&` ou un `||` qui la teste, ou jusqu'au sommet,
comme une exception Java remonte jusqu'au premier `catch`. `NO` n'arrête jamais rien.

C'est là que powerj fait mieux que bash :

```text
$powerj.exitOnError = true
(cd /build; mvn install; cp target/app.jar /dist) || "Build failed"
```

En bash, `set -e` est **désactivé** dans tout ce qui se trouve à gauche d'un `||` : si `cd` échoue, `mvn install`
s'exécute quand même, dans le mauvais répertoire (un piège connu). En powerj, `cd` en erreur arrête le groupe, qui
finit en `ERROR` ; le `||` le teste : `Build failed` s'affiche et le script continue.

**Le bord d'un bloc (08-D41).** Une cmdlet reçoit un **bloc** `{ … }` ; ce bloc contient du Java, qui peut contenir un
groupe (`{ (mvn install) }`). **Le bord du bloc arrête la remontée d'une erreur, comme un groupe testé** : la cmdlet
exécute le bloc (`test`, `evaluate` ou `run`, 08-D25, 08-D74), récupère son statut, puis décide avec l'API commune :

- `adopt(run)` : elle reprend le statut, et l'erreur continue de remonter (les branches de `if`) ;
- `fail()` : elle répond « non » (une condition fausse) ;
- `context.error(…)` : une erreur non bloquante, traitée par `onError` (`map` et `where`, pour un objet, 08-D26) ;
- elle ignore le statut, et recommence (`retry`, dont seul l'abandon final est une erreur).

Ce choix est décrit dans la fiche de chaque cmdlet, pas dans le moteur. Deux limites :

- **ignorer un statut ne cache pas ce qui a déjà été affiché** : les lignes `[ERROR]` de `mvn` ou le message d'une
  cmdlet se voient au moment où ils se produisent ; ignorer veut dire « je n'échoue pas à cause de ça ». Pour
  masquer, on redirige (`> void`, 08-D36) ou on utilise `$powerj.onError = OnError.SILENT` (ou `--on-error silent` sur la commande, 08-D94) ;
- **une cmdlet ne peut pas ignorer Ctrl+C** : l'annulation traverse le bloc et la cmdlet, quoi qu'elle décide.

Le code Java d'un bloc suit les règles de Java : une exception interrompt le bloc ; il n'y a pas d'« instruction
suivante » à empêcher, donc `exitOnError` n'agit pas **dans** le Java, seulement dans les groupes qu'il contient.

**Le reste (08-D42)** :

- **au prompt**, `exitOnError` arrête **la ligne**, jamais le shell (en bash, `set -e` en interactif ferme le terminal
  à la première faute de frappe) ;
- **le code de sortie d'un script** arrêté est celui de l'instruction qui l'a arrêté ;
- **pour ignorer une ligne précise** : `cmd || void` (08-D106 ; `cmd || true` afficherait `true`) ;
- **les handlers `err` (Q21) s'exécutent avant l'arrêt** : l'erreur s'affiche, le handler s'exécute, puis le script
  s'arrête ;
- **les blocs d'arrière-plan** (prompt, titre, handlers de fin de tâche) ne sont pas dans le déroulement du script :
  une erreur y est affichée, sans effet sur le script ;
- **Ctrl+C** n'est pas une erreur et ne dépend pas d'`exitOnError` : au prompt, il arrête la ligne ; dans un script,
  il arrête le script, sauf si un handler `int` en décide autrement (précisé par 08-D63).

**Mise en œuvre dans le moteur.** Pendant une commande, à chaque `context.error(…)`, le moteur consulte la politique
de la commande (`--on-error`, sinon `onError` relevé à son démarrage) : il affiche l'erreur et continue, la garde sans
l'afficher, ou lève une erreur bloquante. À la fin de chaque instruction, si l'issue est `ERROR`, que l'instruction
n'est pas testée et qu'`exitOnError` vaut `true`, il lève un signal interne qui remonte les groupes jusqu'au premier
contexte qui teste, ou jusqu'au sommet : il termine alors le script (avec le code de l'instruction) ou abandonne la
ligne au prompt.

## 5. Comparatifs bash / PowerShell 7 / powerj

✓ = succès, ✗ = échec. « Ta règle » = « un pipeline est en succès si le dernier élément exécuté est en succès »
(revue 1). « Recommandé » = `pipefail` avec l'exception de l'arrêt par l'aval (Q4 b, Q5 a), **retenu** : `pipefail`
vaut `true` par défaut (08-D38), un étage arrêté par l'aval ne compte pas (08-D49, 08-D51).

### 5.1 Succès d'un pipeline (Q4)

| # | Cas | bash | bash `pipefail` | PowerShell 7 | Ta règle | Recommandé |
|---|---|---|---|---|---|---|
| 1 | `A(✗) \|\| B(✓)` | ✓ | ✓ | ✓ | ✓ | ✓ |
| 2 | `A(✗) \|\| B(✗)` | ✗ | ✗ | ✗ | ✗ | ✗ |
| 3 | `A(✗) && B` (`B` non exécuté) | ✗ | ✗ | ✗ | ✗ | ✗ |
| 4 | `A(✓) && B(✗)` | ✗ | ✗ | ✗ | ✗ | ✗ |
| 5 | `A(✗) ; B(✓)` | ✓ | ✓ | ✓ | ✓ | ✓ |
| 6 | `A(✓) \| B(✓)` | ✓ | ✓ | ✓ | ✓ | ✓ |
| 7 | `A(✗) \| B(✓)` — `pg_dump \| gzip` | ✓ | ✗ | ✗ | **✓** | ✗ |
| 8 | `A(✓) \| B(✗)` | ✗ | ✗ | ✗ | ✗ | ✗ |
| 9 | `A(✗) \| B(✗)` | ✗ | ✗ | ✗ | ✗ | ✗ |
| 10 | `A` arrêté par l'aval — `yes \| head -1`, `git log \| first 1` | ✓ | **✗** (141) | ✓ | ✓ | ✓ |
| 11 | `A` (erreur non bloquante affichée) `\| B(✓)` — `ls -r \| count` | — | — | ✗ | ✓ | ✗ (Q3 b, 08-D39 ; ✓ sous `SILENT`) |
| 12 | `A` (erreur bloquante en cours de route) `\| B` | — | — | ✗ | ? | ✗ (08-D52) |
| 13 | `(A(✗) \|\| B(✓)) \| C(✓)` | ✓ | ✓ | ✓ | ✓ | ✓ |
| 14 | `(A(✗) \|\| B(✗)) \| C(✓)` | ✓ | ✗ | **✓** | **✓** | ✗ |
| 15 | `(A(✓) && B(✗)) \| C(✓)` | ✓ | ✗ | **✓** | **✓** | ✗ |
| 16 | `A(✓) \| (B(✗) \|\| C(✓))` | ✓ | ✓ | refusé | ✓ | **refusé** (08-D57) : `A \| B \|\| C` |
| 17 | `A(✗) \| (B(✓) \|\| C)` | ✓ | ✗ | refusé | ✓ | **refusé** (08-D57) |
| 18 | `^grep motif f \| count` sans correspondance (`grep` rend 1) | ✓ | ✗ | ✗ | ✓ | **✗** |

Ce que montre le tableau :

- **Ta règle est le comportement par défaut de bash.** Dans un pipeline, tous les étages s'exécutent en même temps :
  « le dernier élément exécuté » est l'étage le plus à droite.
- **Ton dernier exemple la contredit.** Tu écris `(A(fail) || B(fail)) | C(success) => fail` : c'est le cas 14. Avec
  ta règle, `C` est le dernier élément exécuté et il réussit, donc le pipeline **réussit**. Le `fail` que tu attends
  est le résultat de `pipefail`. Ce n'est pas non plus un « broken pipe » : un broken pipe, c'est l'aval qui se ferme
  avant que l'amont ait fini d'écrire (cas 10). Ici, le groupe a fini d'écrire, en échec, et `C` a lu tout ce qu'il y
  avait.
- **Ta règle laisse passer le cas 7**, celui de `pg_dump | gzip` et de `curl | from-json` (§4.2).
- **PowerShell n'est pas cohérent** : un natif en échec en premier étage fait échouer le pipeline (cas 7 : `✗`), mais
  le même échec dans un groupe ne compte plus (cas 14 et 15 : `✓`). C'est un argument pour une règle explicite et
  uniforme.
- **Le prix de la recommandation**, c'est le cas 18 : un natif dont le code non nul ne signale pas une panne
  (`grep` sans correspondance, `diff` qui trouve des différences) fait échouer le pipeline. On s'en sort avec
  `(^grep motif f || void) | …` (08-D106) ou avec la cmdlet `grep`, qui n'échoue pas sans correspondance.

### 5.2 Statut des constructions (Q6)

| Cas | bash | PowerShell 7 | powerj (décidé, 08-D46) |
|---|---|---|---|
| `A && B`, `A` échoue | code de `A` (1) ; `B` non exécuté | `$?` faux ; `B` non exécuté | statut de `A` (08-D7) |
| `A \|\| B`, `A` réussit | 0 ; `B` non exécuté | `$?` vrai | statut de `A` (08-D7) |
| `A ; B` | code de `B` | celui de `B` | statut de `B` |
| Groupe `(A && B \| C)` | celui de la dernière commande exécutée (dans un sous-shell) | `$?` du groupe | statut de sa dernière instruction exécutée : vrai si `A` et `B \| C` réussissent (08-D7) |
| `$x = A`, `A` natif en échec | `x=$(exit 3)` → 3 | `$x = bash -c 'exit 3'` → faux | statut de `A` |
| `$x = false` | `x=false` → 0 | `$x = $false` → vrai | succès (08-D1 : la valeur ne compte pas) |
| `$x = A`, `A` cmdlet en erreur | — | `$x = Get-Item /nope` → faux | `ERROR` si l'erreur est affichée ; succès avec `SILENT` (08-D39) |
| `$cwd = 1` (affectation refusée, D-12) | variable `readonly` : erreur, code 1 au prompt ; un script s'arrête | variable en lecture seule : erreur, `$?` faux | `ERROR`, code 2, statut d'une commande interne |
| `A &` | 0, **même si `A` échoue ensuite** (`false &` → 0 ; `wait $!` → 1) | vrai ; renvoie un objet job (`PSRemotingJob`), même si `A` échoue | succès si `A` a démarré ; sa fin est signalée avant le prompt, avec son code (feature 39) |
| `A && B &` | **toute la chaîne** en arrière-plan | **toute la chaîne** dans un seul job | **`B` seul** en arrière-plan (08-D6) |
| `(A && B) &` | le sous-shell entier en arrière-plan | toute la chaîne (job) | le groupe entier en arrière-plan (08-D6), sur une copie de l'état du shell (08-D59) |
| Ctrl+C sur un natif | code 130 (128 + SIGINT) ; au prompt, le reste de la ligne est abandonné (Ctrl+C atteint tout le groupe de processus) | la ligne s'arrête ; `$?` faux (non vérifié) | `CANCELLED`, code 130 ; le reste de la ligne est abandonné, quel que soit le connecteur ; un script s'arrête, sauf handler `int` (08-D63, 08-D67) |
| Erreur de syntaxe au prompt | rien ne s'exécute ; `$?` = 2 | rien ne s'exécute | rien ne s'exécute ; `ERROR`, code 2 (08-D31), statut `SyntaxError` |
| Erreur de syntaxe dans un script (ligne 2) | la ligne 1 s'exécute, puis arrêt, code 2 | **rien** ne s'exécute : le fichier est analysé en entier d'abord ; code 1 | **rien** ne s'exécute, code 2 (08-D45) |
| `false \|\| B` (valeur, pas commande) | `false` est une commande (code 1) : `B` s'exécute | `$false \|\| 'B'` affiche `False`, `B` non exécuté, `$?` vrai | comme PowerShell (08-D1) ; `if { false } \|\| B` exécute `B` |
| Erreur non bloquante | — | `$?` faux, **même** avec `-ErrorAction SilentlyContinue` ou `Ignore` | `ERROR` si affichée (`CONTINUE`) ; succès avec `SILENT`, l'erreur reste dans `$?.errors` (08-D39) |

Ta proposition `A && B &` → `B` seul diffère de bash et de PowerShell, qui mettent toute la chaîne en arrière-plan.
Elle est pourtant **plus cohérente avec notre grammaire** : `&` porte sur le pipeline qui le précède, et un groupe est
un étage comme un autre, donc `(A && B) &` dit explicitement ce qui part en arrière-plan. Je la soutiens ; le
message d'aide de `&` devra signaler l'écart avec bash.

Pour l'affectation, ta proposition (`$x = A && B` affecte `A`, puis exécute `B` ; `$x = (A && B)` affecte les deux)
diffère aussi de PowerShell 7, qui affecte **toute la chaîne** (vérifié : `$x = 'a' && 'b'` donne `a, b`). Même
argument : elle suit la grammaire (l'affectation fait partie de l'instruction, les parenthèses disent ce qu'on capte).
Je la soutiens (08-D5).

### 5.3 Redirections (Q17)

| Ligne | bash | PowerShell 7 | powerj (proposition) |
|---|---|---|---|
| `A > f \| B` | `A` écrit dans `f` ; **`B` ne reçoit rien** | idem | `f` reçoit la forme affichée de ce qu'émet `A`, et **`B` reçoit tout** (comme `tee`, et comme zsh, vérifié) (revue 3) |
| `A \| B > f` | sortie de `B` dans `f` | idem | idem |
| `A \| B > f && C` | `B` dans `f`, puis `C` si le pipeline réussit | idem | idem |
| `A && B > f` | **seul `B`** est redirigé ; `A` s'affiche | idem | idem |
| `A \|\| B > f` | seul `B` est redirigé | idem | idem |
| `(A && B) > f` | les deux dans `f` (aussi avec `{ A && B; } > f`) | les deux dans `f` | les deux dans `f` ; statut du groupe |
| `A 2>&1 \| B` | stderr de `A` passe dans le pipe | les erreurs deviennent des objets `ErrorRecord` dans le pipeline | autorisé : `2>`, `2>>`, `2>&1` portent sur l'étage qu'ils suivent. Lignes `String` pour un natif ; pour une cmdlet : feature 29 |
| `A 2> err.txt \| B` | stderr de `A` dans `err.txt`, stdout dans le pipe | idem | idem |
| `$x = A > f` | `x=$(echo a > f)` : `x` vide, `f` contient `a` | `$x = 'a' > f` : `$x` vide | `f` reçoit le texte, `$x` les objets (revue 3) |
| `A > /absent/f` | `A` ne s'exécute pas ; code 1 | erreur | le fichier est ouvert avant de lancer le pipeline ; s'il ne peut pas l'être, rien ne s'exécute, `ERROR` (08-D61) |
| `A > f1 > f2` | seul `f2` reçoit la sortie (`f1` est vidé) | — | les deux fichiers reçoivent tout (08-D118) |
| `A 2>&1 > f` | sortie dans `f`, erreurs au terminal | — | comme `A > f 2>&1` : sortie et erreurs dans `f` (08-D118) |
| `A > void` | `A > /dev/null` (Unix) | `A > $null` | la sortie est jetée, sur tous les systèmes (08-D36) |
| `A > void \| B` | `B` ne reçoit rien | idem | permis et sans effet : `B` reçoit tout (08-D37) |
| `git log > f \| first 5` | `f` incomplet (`tee` meurt de `SIGPIPE`) | — | `f` incomplet ; `first 5 --drain` pour un `f` complet (08-D62) |

La règle tient en une phrase : **une redirection porte sur l'étage qu'elle suit et elle est transparente** : `>` et
`>>` copient la sortie de l'étage dans un fichier, sans transformation et sans rien retirer au pipe (en fin de
pipeline, à la place de la console) ; `2>`, `2>>`, `2>&1` redirigent sa sortie d'erreur (08-D11, §4.9). Plusieurs
redirections d'un même étage se cumulent, et leur ordre ne compte pas (08-D118). Pour rediriger
plusieurs pipelines d'un coup, on les met dans un groupe : `(A && B | C || D) > f`. Une redirection porte sur le
pipeline qu'elle termine (08-D60) ; la cible, une `String`, un `Path` ou un `File`, est évaluée au démarrage de son
pipeline (08-D61).

### 5.4 Groupes : état, flux, position, arrière-plan

| Aspect | bash | PowerShell 7 | powerj |
|---|---|---|---|
| `cd` dans `( … )` | invisible après (sous-shell) ; visible avec `{ …; }` | visible après | visible après (08-D4) ; invisible dans `$( … )`, le groupe isolé (08-D82) |
| `$( … )` après un `\|` | substitution : sa sortie est exécutée comme une commande (`echo aaa \| $(grep a)` → `aaa: command not found`) | — | un groupe isolé qui lit le pipe, comme `( … )` (08-D82) |
| Sortie d'un groupe dans un pipe | streaming | **collecte** | streaming ; rassemblé seulement quand le groupe sert de valeur (08-D56) |
| Groupe à droite d'un `\|` | permis : `cmd \| { a; b; }` ; les commandes partagent l'entrée, chacune prend ce qu'elle lit | **refusé** : `Expressions are only allowed as the first element of a pipeline` | **refusé** sauf s'il contient un seul pipeline, sans affectation (08-D57, 08-D115) ; réécrire `(X \| B \|\| C) \| Y` ; refusé aussi s'il commence par une expression Java (08-D89) |
| Groupe en arrière-plan | sous-shell (copie de l'état) | job (autre runspace : copie de l'état) | copie de l'état, dans le même processus (08-D59) |

## 6. Propositions de rédaction

Ces propositions suivent les décisions du §8 et mes recommandations pour les questions ouvertes.

### 6.1 Grammaire (brouillon)

```ebnf
line        = statements | { ";" | NL } ;
statements  = { ";" | NL } and_or { end and_or } [ end ] ;           (* une instruction vide ne fait rien (08-D43) *)
end         = ( ";" | "&" | NL ) { ";" | NL } ;                      (* & : le pipeline qui précède (08-D6) *)
and_or      = statement { ( "&&" | "||" ) { NL } statement } ;       (* même priorité, de gauche à droite *)
statement   = [ assignment ] pipeline ;                              (* $x = A && B  ==  ($x = A) && B (08-D5) *)
pipeline    = first_stage { "|" { NL } stage } ;
first_stage = java_expression                                        (* premier étage seulement (08-D68) ; ses &&, ||, <, >
                                                                        et >> sont ceux de Java (08-D98) *)
            | ( command | group | subshell ) { redirection }
            | ( command | piped_group ) { redirection } in_redirection { redirection } ;
stage       = ( command | piped_group ) { redirection } ;
piped_group = ( "(" | "$(" ) { NL } stage { "|" { NL } stage } { NL } ")" ;  (* un flux a un seul lecteur : exactement un
                                                                        pipeline, qui commence par une commande (08-D115) *)
redirection = out_redirection | err_redirection ;  (* sur l'étage qui précède ; > et >> : copie, rien n'est retiré au pipe
                                                      (08-D11) ; elles se cumulent, sans ordre (08-D118) *)
group       = "(" statements ")" ;   (* une seule expression Java → parenthèse Java ; sinon groupe (08-D55) *)
subshell    = "$(" statements ")" ;  (* toujours un sous-shell, jamais une parenthèse Java (08-D88) ; copie de l'état (08-D82) *)
in_redirection  = "<" ( "stdin" | "void" | path ) ;                  (* premier étage seulement (08-D109, 08-D117) *)
out_redirection = ( ">" | ">>" ) target ;
err_redirection = ( "2>" | "2>>" ) target | "2>&1" ;
target      = "void" | path ;          (* path : String, Path ou File, évalué au démarrage du pipeline (08-D36, 08-D61) *)
```

Ordre de priorité, du plus fort au plus faible : `( … )`, `|` (et redirections), affectation, `&&` / `||`,
`;` / `&` / saut de ligne. `&` met en arrière-plan **l'instruction** (le pipeline) qui le précède, et termine la chaîne comme `;` (08-D6) : `A && B &` lance `A` au premier plan, puis `B` en arrière-plan ; `(A && B) &` met toute la chaîne en arrière-plan.

### 6.2 Une règle unique pour le succès (brouillon)

> **Une instruction simple échoue si elle a affiché une erreur, levé une erreur bloquante, exécuté une
> commande native qui a rendu un code non nul** (hors étage arrêté ; avec `pipefail` à `false`, seul
> compte l'étage le plus à droite qui n'a pas été arrêté, 08-D112), **exécuté une cmdlet qui a répondu « non » (`fail()`), exécuté un `if` dont la
> condition est fausse sans branche à exécuter, été annulée par Ctrl+C, ou si elle n'a pas pu démarrer** (erreur de
> syntaxe, affectation refusée, redirection qui ne s'ouvre pas, argument en échec, 08-D93). **Une instruction
> composée** (`&&`, `||`, `;`, groupe, pipeline) **suit le tableau ci-dessous** : `(^grep x f || "b")` réussit alors
> qu'un natif a rendu 1 (revue 12 : « si, et seulement si » était faux). Sa valeur ne compte jamais (08-D1). Une erreur entraîne un échec ; un échec n'est pas forcément une erreur (`grep` sans correspondance,
> condition fausse : §4.13). L'issue nomme la différence : `NO` ou `ERROR` (08-D31) ; Ctrl+C donne `CANCELLED`
> (08-D67).

| Construction | Succès (`$?.success`) |
|---|---|
| Commande native | code de sortie 0, ou arrêtée par l'aval |
| Cmdlet, commande interne | aucune erreur affichée ni levée (08-D39 : une erreur `SILENT` ne compte pas), et pas de `fail()` |
| Expression Java | aucune exception ; la valeur ne compte pas, `false` compris ; un groupe utilisé comme valeur qui n'est pas en `SUCCESS` arrête l'expression, qui prend son statut (08-D96) |
| `if { … }` | sans branche exécutée : la condition rend `true` ; sinon, celui de la branche exécutée (§4.7) ; une condition qui plante donne `ERROR`, sans branche (08-D29) |
| Pipeline | `pipefail` à `true` (défaut, 08-D38) : tous les étages réussissent, sauf ceux arrêtés par l'aval (08-D49) ou à cause de l'erreur bloquante d'un autre étage (08-D86) ; sinon, statut de l'étage en `ERROR` le plus à droite, à défaut de l'étage en `NO` le plus à droite (08-D76) ; à `false` : l'étage le plus à droite qui n'a pas été arrêté (08-D112) |
| Affectation `$x = P` (n'émet rien, 08-D114) | celui de `P` ; échec si l'affectation est refusée (D-12). En `NO` ou `ERROR`, `$x` reçoit ce que `P` a émis, même partiel, et `null` s'il n'a rien émis ; sur Ctrl+C, `$x` garde sa valeur d'avant (08-D77) |
| `A && B` | celui de `A` si `A` échoue (`B` ne s'exécute pas), sinon celui de `B` (08-D7) |
| `A \|\| B` | celui de `A` si `A` réussit, sinon celui de `B` (08-D7) |
| `A ; B` | celui de `B` |
| Groupe `( … )`, sous-shell `$( … )` | celui de sa dernière instruction exécutée (08-D7, 08-D82) |
| `P &` | `P` a démarré |
| Ctrl+C | échec, statut `Cancelled`, issue `CANCELLED`, code 130 (08-D63, 08-D67) |
| Erreur de syntaxe | `ERROR`, code 2, statut `SyntaxError` ; rien ne s'exécute (08-D45) |

**À documenter (08-D20)** : `(if { c } && B) || C` n'est **pas** un si/alors/sinon. `C` s'exécute aussi quand `B`
échoue : avec `(if { Files.exists(p) } && mvn package) || mkdir build`, un échec de `mvn package` crée le dossier.
C'est le piège `a && b || c` de bash (avertissement SC2015 de ShellCheck). Le si/alors/sinon s'écrit
`if { c } --then { (B) } --else { (C) }`.

### 6.3 Statut d'exécution dans `$?` (brouillon)

`$?` contient le statut (08-D2) ; `$?.success` est le booléen. Pour qu'aucun état incohérent ne soit possible
(08-D3), chaque sorte d'instruction a son record, et `success` se **calcule** à partir de ses champs au lieu d'être
stocké à côté d'eux :

```java
public sealed interface ExecutionStatus {
    /** Code entier, calculé à partir des champs (08-D48), jamais stocké. */
    int code();
    /** SUCCESS, NO, ERROR ou CANCELLED (08-D31, 08-D67) : ce que regardent l'affichage, exitOnError, err et onError. */
    Outcome outcome();
    default boolean success() { return outcome() == Outcome.SUCCESS; }
    /** Toutes les erreurs non bloquantes de l'instruction, SILENT comprises, quelle que soit sa forme (08-D80) :
     *  vide par défaut ; celles d'un Cmdlet ; pour un Pipeline, celles de ses étages, dans l'ordre. */
    default List<PjError> errors() { return List.of(); }

    /** Commande native, ou lancement qui a échoué (126 non exécutable, 127 introuvable ; 08-D79).
     *  asCondition : exécutée par ScriptBlock.test (08-D74), 1 à 125 donnent NO (08-D34) ;
     *  sinon tout code non nul donne ERROR (§4.18). L'arrêt par l'aval est noté dans Pipeline.Stage (08-D102). */
    record Native(String command, int exitCode, boolean asCondition)
            implements ExecutionStatus { … }
    /** Cmdlet, if, map, where et retry compris (le moteur ne les distingue pas, §4.18).
     *  result : l'issue fixée par le moteur — Success, No(code) par fail(), Error(message, code) pour une erreur
     *  affichée ou bloquante (08-D32) ; errors : toutes les erreurs non bloquantes, SILENT comprises (08-D39). */
    record Cmdlet(String command, CmdletResult result, List<PjError> errors) implements ExecutionStatus { … }
    /** Commande interne (cd, exit, import…), affectation refusée, redirection qui ne s'ouvre pas (08-D79) :
     *  ERROR, code 2, si error n'est pas null. */
    record Builtin(String command, Throwable error) implements ExecutionStatus { … }
    /** Expression Java (appel, new, valeur…) : ERROR, code 2, si une exception en sort ; la valeur ne compte pas. */
    record Java(Throwable exception) implements ExecutionStatus { … }
    /** Pipeline de plusieurs étages : un statut par étage, comme PIPESTATUS ($?.stages[0].status.errors) ;
     *  errors() concatène les erreurs des étages (08-D80) ; issue selon pipefail (08-D38) :
     *  à true, l'étage en ERROR le plus à droite, sinon l'étage en NO le plus à droite (08-D76). */
    record Pipeline(List<Stage> stages, boolean pipefail) implements ExecutionStatus { … }
    /** Un étage et la façon dont il s'est arrêté : un étage arrêté ne compte pas (08-D49, 08-D86) ;
     *  pipefail est la valeur au lancement du pipeline (08-D102). */
    record Stage(ExecutionStatus status, Stop stop) { … }
    enum Stop { NONE, BY_DOWNSTREAM, BY_OTHER_STAGE_ERROR }
    /** Lancement en arrière-plan : SUCCESS, code 0 ; la fin du job est signalée à part (feature 39).
     *  Job porte le numéro et les pid : aucun pour une cmdlet ou un groupe, plusieurs pour un pipeline (03-D5).
     *  `commande-absente &` : SUCCESS, puis la tâche finit avec 127, signalée (comme bash ; 08-D100). */
    record Background(Job job) implements ExecutionStatus { … }
    /** Ctrl+C : CANCELLED, code 130 (08-D63). */
    record Cancelled() implements ExecutionStatus { … }
    /** Ligne ou script qui ne s'analyse pas : ERROR, code 2 ; rien ne s'exécute (08-D45). */
    record SyntaxError(String message, int line, int column) implements ExecutionStatus { … }
}
```

Précisions :

- une affectation qui réussit n'a pas de record propre : `$?` est le statut de sa valeur (08-D10) ;
- `if` n'a pas de record propre (08-D70) : sans branche exécutée, `$?` est un `Cmdlet` (`No` par `fail()` quand la
  condition est fausse, `Error` quand elle plante, 08-D29) ; avec une branche, `$?` est le statut de la branche
  (`adopt`, pas d'enveloppe, 08-D19) ;
- `$?.success` doit marcher alors que `success()` n'est pas un composant de record : la feature 22 (accès aux
  propriétés) devra accepter une méthode sans argument du même nom ;
- `$? ? …` est une erreur (booléens stricts) : le message pointera vers `$?.success` ;
- ~~le sort de `$exit` et `$last` (Q7b)~~ : supprimés (08-D22).

### 6.4 Circulation des objets (brouillon)

- **Streaming** : un objet émis passe à l'étage suivant aussitôt ; un groupe placé dans un pipe ne rassemble pas sa
  sortie (08-D56).
- **Un objet émis ne se retire jamais** (08-D53) : ni un échec, ni un repli, ni une erreur bloquante, ni un arrêt par
  l'aval, ni Ctrl+C ne reprend ce qui a déjà été affiché ou transmis à l'étage suivant. C'est ce qui rend le
  streaming possible : powerj ne garde jamais d'objets en réserve « au cas où ».
- **Pas de rejeu** : un objet consommé ne revient jamais ; un repli ne reçoit jamais d'objet du pipe (08-D9).
- **Arrêt par l'aval** : quand un étage ne veut plus d'objets (`first`, fin d'un natif), tout ce qui est à sa gauche,
  groupe compris, est arrêté ; ce qui restait à exécuter dans le groupe ne s'exécute pas ; rien de cela n'est un
  échec (Q13, 08-D49, 08-D51). Un natif qui ne se termine pas une fois son tube fermé est arrêté de force après
  `$powerj.killGracePeriod` (08-D49). Avec `--drain`, l'amont n'est pas arrêté : le moteur lit et jette le reste, et
  le code de l'amont compte (08-D50).
- **Erreur bloquante** dans un étage : tous les étages du pipeline sont arrêtés, l'aval ne termine pas sur ce qu'il a
  reçu ; le pipeline échoue avec le statut de cet étage (08-D52) ; les étages arrêtés à cause de lui ne comptent pas
  (08-D86). Un natif est arrêté par un signal, entrée laissée ouverte, qu'il soit en amont ou en aval (08-D116).
- **Piège documenté** : dans `(A || B) | C`, `C` voit la sortie partielle de `A` puis celle de `B`.

Règles ajoutées (revue 2, Q29 ; ✅ décidées par 08-D54, revue 11, avec les corrections de la revue 11) :

- **Ordre** : les objets d'un étage arrivent à l'étage suivant dans l'ordre où ils ont été émis ; dans un groupe, les
  instructions s'exécutent l'une après l'autre, donc tous les objets de `A` précèdent ceux de `B` dans
  `(A && B) | C`.
- **Concurrence** : les étages d'un pipeline tournent en même temps (un virtual thread chacun) ; les
  instructions d'une chaîne ou d'un groupe, jamais.
- **Contre-pression** : la file d'attente bornée est **dans le `|`**, entre les deux étages ; un étage lent freine
  celui qui le précède au lieu de laisser la file grossir (`ls -r / | where { lent }`). Ce qu'une cmdlet garde
  elle-même relève de cette cmdlet : `sort` lit tout ce qui arrive, et c'est son propre tampon qui grossit, puisqu'il
  doit tout recevoir avant de trier.
- **Fin du flux** : un étage apprend que son entrée est finie quand **tout** ce qui est à sa gauche est fini, groupe
  compris ; il est alors terminé (appel de `end` pour une cmdlet) une seule fois. La cmdlet n'a rien à deviner : le
  moteur appelle `begin` une fois, `process` pour chaque objet, puis `end` quand la file d'entrée est **fermée et
  vide**. La file est fermée après le `end` d'une cmdlet de gauche, à la fin de fichier de la sortie d'un natif (la
  lecture rend -1), ou après la fin de la **dernière** instruction d'un groupe. `sort` accumule dans `process`, trie
  et émet dans `end`.
- **Une redirection est transparente** : `> f` après un étage copie dans `f`, sans transformation, ce que l'étage
  produit (forme affichée des objets, octets d'un natif) ; l'étage suivant reçoit exactement ce qu'il recevrait sans
  elle (08-D11).
- **Les erreurs ne passent pas dans le pipe** : une erreur non bloquante part sur stderr aussitôt, entre les lignes de
  sortie, et non à l'étage suivant ; seul `2>&1` l'y envoie (Q17 ; sa forme pour une cmdlet : feature 29). Une erreur
  de cmdlet (`context.error(…)`) est aussi gardée dans `$?.errors` ; sous `SILENT`, elle n'est que gardée (08-D39).
- **`System.err` et `System.out` sont aiguillés** : une cmdlet tourne dans le processus de powerj, où `System.err` est
  unique pour toute la JVM ; sans précaution, `ma-cmdlet 2> erreurs.txt` ne capterait pas ce qu'elle y écrit, et deux
  étages simultanés mélangeraient leurs écritures. L'API demande d'écrire avec `context.error(…)` et sur les flux que
  donne le contexte, jamais sur `System.err` ; en filet de sécurité, powerj remplace au démarrage `System.err` et
  `System.out` par des flux qui aiguillent chaque écriture vers la destination de l'étage en cours (la même
  `ScopedValue` que pour `$?`, 08-D47). `2>` marche ainsi avec une bibliothèque Java qui écrit sur `System.err` depuis le thread de la cmdlet
  (ou un thread qui hérite de la `ScopedValue`, `StructuredTaskScope`). Depuis un thread qu'elle crée elle-même
  (`ExecutorService`), l'écriture part sur le stderr du shell : limite documentée (revue 12).
- **Frontière natif / objets** : d'un natif vers une cmdlet, des lignes `String` ; d'un natif vers un natif, des
  octets ; d'une cmdlet vers un natif, le texte des objets (feature 36).
- **Fin de ligne** : les objets qui sortent du dernier étage sont affichés (feature 23) ou capturés par l'affectation,
  qui attend la fin de **son instruction** pour constituer sa valeur (FR-31 ; `$x = A && B` n'affecte que `A`,
  08-D5).

## 7. Questions

Pour chaque question : statut, options, puis ma recommandation. Répondre dans la PR ou dans la conversation par `Qn : …`.

### Organisation

**Q0 — Devenir de ce document.** 🗣️ Ce document absorbe les questions de la fiche 08 (§6) : 08-Q1 → Q1, 08-Q2 →
Q3/Q4, 08-Q3 → Q2, 08-Q4 → Q16, 08-Q5 → Q18, 08-Q6 → Q15. À la fin, le résultat est reporté dans la fiche 08, et ce
document est supprimé.
*Recommandation : oui.*

### Grammaire

**Q1 — Priorité et associativité.** ✅ Décidé (08-D43), revue 11, avec les deux points sur les erreurs de syntaxe.
Rappel : `$a = A || B && C` se lit `(($a = A) || B) && C` (08-D5) ; `$a = (A || B && C)` capte toute la chaîne. Du plus fort au plus faible : `( … )`, `|` (et redirections), affectation,
`&&` = `||` (de gauche à droite), puis `;` = `&` = saut de ligne. Précision (revue 11) : `&` met en arrière-plan **l'instruction** (le pipeline) qui le précède, et termine la chaîne comme `;` (08-D6) : `A && B &` lance `A` au premier plan, puis `B` en arrière-plan ; `(A && B) &` met toute la chaîne en arrière-plan.
- **Pourquoi cet ordre** : c'est celui de bash, de zsh et de PowerShell 7, donc aucune surprise ; et il fait du
  pipeline l'unité que les connecteurs combinent, ce qui est la lecture naturelle de `A | B && C`.
- **Erreurs de syntaxe** : un connecteur sans instruction avant lui est refusé (`&& echo a`), comme une instruction
  coupée au milieu ; un `;` en trop est ignoré (`echo a;; echo b`), parce qu'une instruction vide ne fait rien.
- **Ce qui change par rapport à la v1** (revue 2) : un groupe `( … )` contient une liste d'instructions (Q9) ; `&` peut
  suivre un groupe (08-D6, Q23) ; une redirection se pose après n'importe quel étage (08-D11, Q17) ; un groupe peut
  recevoir un pipe ou non (Q12).

*Recommandation : oui ; les changements sont tranchés par Q9, Q12, Q17 et Q23.*

### Succès

**Q2 — Règle d'or et commande de test.** ✅ Décidé (08-D1, 08-D19, 08-D20) : la valeur d'une expression ne compte jamais ; une
commande (cmdlet intégrée, 08-D23) transforme une condition Java en succès ou échec. Sous-questions :
- **Q2a — le nom** : `if` ou `test` ? Avec `--then` et `--else` (Q28), la commande est un vrai si/alors/sinon, et
  `if` est le bon nom (§4.7). *Recommandation changée : `if`.* ✅ Retenu avec Q28 (08-D19).
- **Q2b — `(if { c } && B) || C`** : on documente que ce n'est pas un si/alors/sinon (`C` s'exécute aussi quand `B`
  échoue), et que `--then` / `--else` le sont ? *Recommandation : oui.* ✅ Décidé (08-D20), revue 8 : documenté au
  §6.2.
- **Q2c** ✅ — remplacée par Q28.

**Q3 — Une erreur non bloquante fait-elle échouer l'instruction ?** ✅ Décidé (08-D8, puis 08-D39, revue 11) :
**b)**. Une erreur affichée (`CONTINUE`) fait échouer l'instruction, dont l'issue est `ERROR` ; `SILENT` ne l'affiche
pas, la garde dans `$?.errors`, et l'instruction réussit ; `STOP` en fait une erreur bloquante (§4.18). Texte
d'origine :
- a) **Comme PowerShell** : toute erreur signalée fait échouer, même avec `--on-error silent` (vérifié :
  `-ErrorAction SilentlyContinue` et `Ignore` laissent `$?` faux). Argument : une erreur cachée reste une erreur.
- b) **Une erreur affichée fait échouer** ; `silent` signifie « erreurs ignorées », donc succès ; `stop` en fait une
  erreur bloquante.
- c) **Seules les erreurs bloquantes font échouer.** Argument : une commande qui a fait l'essentiel de son travail
  réussit ; mais `ls a.txt absent.txt && …` continuerait sans signaler qu'un fichier manque.

*Recommandation : b).* La règle se lit sur l'écran : « une erreur affichée, c'est un échec », et `silent` devient le
moyen explicite de dire « ces erreurs ne comptent pas » (`ls -r --on-error silent && echo ok`). Avec a), il n'y a
aucun moyen de faire réussir `ls -r` sur un disque qui contient un dossier interdit.

**Q4 — Succès d'un pipeline.** ✅ Devenue Q27a, décidée par 08-D38 (`pipefail` à `true` par défaut). Tableau complet au §5.1.
- a) **Le dernier étage** (ta proposition, bash par défaut) : cas 7, 14 et 15 réussissent.
- b) **Tous les étages** (`pipefail`), sauf un étage arrêté par l'aval (Q5) : cas 7, 14 et 15 échouent.

*Recommandation : b).* C'est ce que ton dernier exemple attend, c'est la seule lecture où `A | B && C` protège
vraiment `C` (`pg_dump | gzip && rm`), et l'exception de l'arrêt par l'aval règle `yes | head` et `git log | first 5`.
Le prix est le cas 18 (`^grep` sans correspondance). Explication détaillée de `pipefail` au §4.2 ; un réglage
pour choisir est discuté en Q27.

**Q5 — Reconnaître un étage « arrêté par l'aval ».** ✅ Décidé (08-D49, 08-D50), revue 11 : a), un délai avant
l'arrêt forcé, et l'option commune `--drain`. Pour une cmdlet, c'est `stopInput()` (FR-68b). Entre deux
natifs, les octets passent par des pipes du système (`ProcessBuilder.startPipeline`) : sous Linux et macOS, le
producteur meurt de SIGPIPE (code 141) ; sous Windows, il n'y a pas de signal et son code est quelconque.
**Limites documentées (revue 12, 08-D104)** : un étage qui ferme sa sortie puis échoue finit après l'aval, et son
échec est ignoré ; dans `false | true`, si `true` finit le premier, l'échec de `false` est ignoré, et le résultat dépend
de l'ordre de fin. Écarté : n'excuser que 141 sous Unix, qui ferait échouer un programme qui rend 1 quand le tube se
ferme (Python, `python gen.py | first 1`).
- a) **Règle générale** : un étage qui se termine **après** l'étage suivant n'est jamais en échec à cause de son code
  de sortie. Identique sur toutes les plateformes ; seul défaut, `sh -c "sleep 1; exit 3" | true` réussit.
- b) **Seulement le code 141 sous Unix**, et rien sous Windows.
- c) Le shell fait lui-même passer les octets entre natifs pour savoir qui a fermé (coût en performance).

*Recommandation : a).*

Ce qui est retenu (revue 11) :

- **Comment ça marche.** Entre deux natifs (`git log | head -5`), les octets passent par un tube du noyau, sans
  powerj. Sous Linux et macOS, quand `head` se termine, la prochaine écriture de `git` lui vaut `SIGPIPE`, qui le tue
  avec le code 141. Avec `pipefail`, bash prend cela pour un échec (vérifié : `set -o pipefail; yes | head -1` → 141).
  Ce n'est même pas fiable sous Unix : un programme qui ignore `SIGPIPE` reçoit une erreur d'écriture et rend le code
  qu'il veut (Python affiche `BrokenPipeError` et rend 1, vérifié). Sous Windows, il n'y a pas de signaux :
  l'écriture échoue (`ERROR_NO_DATA`) et chaque programme réagit à sa façon. Aucun code n'est reconnaissable.
- **a) l'ordre de fin (08-D49)** : un étage qui se termine **après** que l'étage suivant s'est terminé n'est jamais en
  échec à cause de son code de sortie. Personne ne lisait plus ce qu'il écrivait ; powerj connaît l'ordre de fin,
  puisqu'il attend chaque processus. La règle marche partout et règle le piège de `pipefail` (`yes | head -1`
  réussit). b) est faux dès qu'un programme gère `SIGPIPE` lui-même, et ne dit rien sous Windows ; c) ferait passer
  chaque octet par la JVM (`tar | gzip`), alors que le noyau sait le faire sans copie.
- **Vers une cmdlet** (`git log | first 3`), powerj lit lui-même la sortie du natif : après `stopInput()`, il ferme
  son bout du tube ; `git` reçoit `SIGPIPE` (ou une erreur d'écriture) à sa prochaine écriture et se termine ; son
  code est ignoré. Le pipeline réussit avec le statut de `first`.
- **Un producteur qui n'écrit plus** ne reçoit jamais `SIGPIPE` (bash : `sleep 100 | head -1` dure 100 secondes). Une
  fois le tube fermé, powerj lui laisse `$powerj.killGracePeriod` pour se terminer, puis l'arrête de force
  (`destroyForcibly()` ; `destroy()` n'envoie que SIGTERM sous Unix, qu'un programme peut ignorer, 03-D7) : la ligne ne reste pas bloquée sur un producteur dont personne ne veut plus.

**Laisser l'amont aller au bout : `--drain` (08-D50).** Ton cas : `myCommand | first 5`, où `myCommand` calcule et
génère des fichiers (et son propre `error.log`) ; on ne veut voir que les 5 premières lignes, mais `myCommand` doit
aller au bout. Avec a) seule, il serait interrompu en plein travail.

- **Bash** n'a pas d'option : `head -5` le tue par `SIGPIPE`. On contourne avec un consommateur qui lit tout :
  `myCommand | sed -n '1,5p'`, ou `myCommand | { head -5; cat > /dev/null; }`. Il faut connaître `SIGPIPE` pour y
  penser.
- **PowerShell** a prévu le cas : `Select-Object -First 5 -Wait` (depuis PowerShell 3.0, documenté, non vérifié ici)
  laisse l'amont aller au bout, garde les 5 premiers objets et jette le reste.
- **powerj** : une **option commune, gérée par le moteur**, sur le modèle de `--on-error` :

  ```text
  myCommand | first 5 --drain
  myCommand > all.log | first 5 --drain      # en plus, le journal complet (08-D37)
  ```

  `first` reçoit ses 5 lignes et appelle `stopInput()` comme d'habitude ; avec `--drain`, le moteur **continue de
  lire** l'amont et jette le reste au lieu de fermer le tube. Les 5 lignes s'affichent tout de suite, puis la ligne
  attend la fin de `myCommand`. Toute cmdlet qui appelle `stopInput()` en profite (`first`, `section`, une cmdlet
  tierce) sans rien implémenter. **L'amont n'est plus « arrêté par l'aval » : son code compte** ; avec `pipefail`, si
  `myCommand` échoue, le pipeline échoue, ce qu'on veut puisqu'on l'a laissé finir. Ctrl+C arrête tout, comme
  toujours. Le nom dit ce qui se passe ; `--wait` (PowerShell) est moins précis, et powerj l'emploie ailleurs.
- **Écarté** : considérer qu'un étage redirigé vers un fichier (`myCommand > all.log | first 5`) n'est jamais
  arrêté. Cela contredirait Q17d, et ferait se comporter `> void |` autrement que l'absence de redirection (08-D37).

**Q6 — Statut des constructions composées.** ✅ Décidé (08-D7, puis 08-D46, revue 11) : `&&`, `||` et groupe ; le
reste du tableau du §5.2 est validé, mis à jour avec 08-D31, 08-D39 et 08-D45. Une contradiction relevée en revue 11 :
08-D43 mettait `&` au niveau de `;`, ce qui ferait lire `A && B &` comme `(A && B) &`, contre 08-D6. 08-D6 est gardé,
et la règle de priorité précise que `&` porte sur l'instruction (le pipeline) qui le précède. L'écart avec bash
(`make && ./run &` y met toute la chaîne en arrière-plan) n'est pas dangereux : `make` s'exécute au premier plan ; le
message d'aide de `&` le signalera. Ce qu'on peut mettre en arrière-plan : Q23.

### Statut d'exécution

**Q7 — Type de `$?`.** ✅ Décidé (08-D2) : `$?` contient le statut, `$?.success` est le booléen.
- **Q7b** ✅ Décidé (08-D22), revue 9 : c), on supprime les deux. — `$exit` et `$last` disparaissent-ils au profit de `$?` ? Ce qu'ils contiennent en v1 : §4.6. `$?`
  change à **chaque** instruction, alors que `$last` et `$exit` gardent la dernière **commande native**, même après
  `"ok"`.
  - a) On garde les deux.
  - b) On supprime `$last` (son contenu est dans `$?` quand la dernière instruction est un natif, et dans
    `$?.stages` pour un pipeline) et on garde `$exit`, utile dans un prompt (`"[" + $exit + "] > "`).
  - c) On supprime les deux.

  *Recommandation : b)* ; à confirmer avec les features 25 et 37. **Revue 8 : recommandation changée, c)** (§4.6) :
  on supprime les deux ; le prompt lit le statut et la durée de la dernière ligne dans son `PromptContext`
  (`p.status`, `p.duration`, à reporter dans la fiche 01).

**Q8 — Forme du statut.** ✅ Décidé (08-D3) : sans état incohérent, erreurs des cmdlets incluses, commandes
internes et affectation couvertes. Noms des records ✅ décidés (08-D69), revue 11 : `Native`, `Cmdlet`, `Builtin`,
`Java`, `Pipeline`, `Background` (ex-`Started`, qui ne disait pas l'arrière-plan), `Cancelled`, `SyntaxError` ;
`Condition` (ex-`Test`) est supprimé : `if` est une cmdlet, son statut est un `Cmdlet` (08-D70). Champs mis à jour
avec 08-D29, 08-D31, 08-D32, 08-D34, 08-D39 (§6.3).

### Groupes

**Q9 — Contenu d'un groupe `( … )`.** ✅ Ta matrice et ta réponse sur `cd` supposent qu'un groupe contient une
liste d'instructions (`;`, `&&`, `||`), et non plus un seul pipeline comme en v1. Reste à lever l'ambiguïté avec les
parenthèses d'expression : je propose la règle du sous-shell (feature 11) : **si tout le contenu est une seule
expression, c'est une expression** (`($a && $b)` est un et logique) ; sinon, une liste d'instructions
(`($ok && mvn package)`, puisque `mvn` est une commande).
*Recommandation : oui.*

✅ Décidé (08-D55), revue 11. Ce n'est pas une règle nouvelle : l'analyseur choisit déjà, pour chaque ligne, entre
Java et commande ; on applique le même choix à l'intérieur des parenthèses, comme le sous-shell `$( … )` (FR-83).

| Écrit | Contenu | Lu comme |
|---|---|---|
| `($a && $b)` | une expression | Java : un booléen |
| `($n + 1) * 2` | une expression | Java : un calcul |
| `(ls && pwd)` | deux commandes | groupe |
| `(ls)` | une commande | groupe |
| `(ls).size()` | une commande | groupe utilisé comme valeur (Q11) |

**Piège à documenter** : `($ok && mvn package)` est un groupe, puisque `mvn package` est une commande. `$ok` y est
une instruction, qui réussit toujours (sa valeur ne décide jamais du succès, 08-D1) : **`mvn` s'exécute toujours**,
même si `$ok` vaut `false`. On lit « si `$ok`, alors `mvn` » quand on vient de Java, et on se trompe. La bonne
écriture : `if { $ok } --then { (mvn package) }`.

**Q10 — État d'un groupe.** ✅ Décidé (08-D4).

**Q11 — Sortie d'un groupe : streaming ou collecte ?** ✅ Décidé (08-D56), revue 11 : a). Explication au §4.4.
- a) **Streaming** pour un groupe placé dans un pipe ; collecte seulement quand le groupe sert de valeur
  (`(ls).size()`).
- b) **Collecte** toujours (PowerShell).

*Recommandation : a).*

**Q12 — Groupe à droite d'un `|`.** ✅ Ta réponse fixe la sémantique : dans `A | (B || C)`, seul `B` lit le flux, et
`C` s'exécute si `B` échoue, sans rien recevoir (08-D9). Restent deux options :
- a) **Permis**, avec cette sémantique ; quand `B` se termine, `A` est arrêté (comme FR-68b), sans quoi `A` resterait
  bloqué.
- c) **Refusé en v2**, comme en PowerShell (vérifié) : un groupe qui contient `&&`, `||` ou `;` ne peut pas recevoir
  de pipe.

*Recommandation : c)*, faute de cas d'usage (`ls | (where { … } || "rien")` ne marche pas : `where` n'échoue pas
quand il ne trouve rien), et l'ajouter plus tard ne cassera rien. As-tu un cas d'usage pour a) ?

✅ Décidé (08-D57), revue 11 : **c), refusé en v2.**

- **La contrainte** : un flux n'a qu'un lecteur ; seul `B` lit (08-D9), et `C` ne reçoit rien. **Bash** donne la même
  entrée à toutes les commandes du groupe, avec un résultat qui dépend de la façon dont chaque programme lit
  (vérifié : `printf '1\n2\n3\n' | { head -n1; cat; }` → `cat` ne reçoit rien, `head` a avalé le tampon ;
  `{ read l; cat; }` → `cat` reçoit 2 et 3). L'idiome `ps aux | { read header; echo "$header"; grep java; }` ne marche
  qu'avec `read`. **PowerShell** refuse (`Expressions are only allowed as the first element of a pipeline`) et traite
  un flux avec un bloc (`& { begin { } process { } end { } }`), ce que powerj fait avec `map { … }`, `where { … }`.
- **En fin de ligne, le groupe n'apporte rien** : `A | (B || C)` équivaut à `A | B || C` (`|` est prioritaire sur
  `||`, 08-D43), puisque `C` ne reçoit rien. Exemple de la revue 11 :
  `ls --files | (touch --error-if-already-exists { $_.absolutePath() + ".bak" } || "The file already exists")` —
  `touch` affiche lui-même chaque erreur et continue ; le message du repli s'affiche une fois, à la fin, sans nommer
  le fichier ; la même ligne sans parenthèses fait la même chose. Pour un message par fichier, on traite chaque objet
  dans un bloc (`map { Try.orElse(…) }`).
- **Au milieu d'un pipeline**, la réécriture fait entrer dans le groupe tout ce qui est à sa gauche :
  `X | (B || C) | Y` s'écrit `(X | B || C) | Y` ; `(A || B) | (C || D) | E` s'écrit `((A || B) | C || D) | E`. Même
  résultat, sauf que le repli s'applique aussi quand le début échoue (`pipefail`), ce qui va plutôt dans le bon sens.
  Le refus ne fait donc perdre aucun cas d'usage, et l'autoriser plus tard ne cassera rien.
- **La règle** (généralisée par 08-D115) : un groupe qui reçoit un pipe contient exactement un pipeline ;
  `A | (B | C)` reste permis. Le message propose la réécriture :
  `a group that receives a pipe must contain a single pipeline: write (X | B || C) | Y`.
- **Piège commun** (§6.4) : si `B` émet une partie de sa sortie puis échoue, l'étage suivant reçoit ce début, puis la
  sortie de `C`. Pour une vraie valeur de repli sans mélange : une valeur (`Try.orElse`).

**Q13 — Groupe à gauche arrêté par l'aval.** ✅ Décidé (08-D58, qui reprend 08-D49, 08-D50, 08-D51 et 08-D54), revue 11 : Dans `(A && B) | first 1`, une fois `first` servi, tout le groupe
est arrêté : `B` ne s'exécute pas, et le pipeline réussit.
*Recommandation : oui.*

Déroulé de `(A && B) | first 1` :

1. `A` émet son premier objet, `first` le reçoit et appelle `stopInput()`.
2. Le groupe est arrêté : une cmdlet est arrêtée ; un natif voit son tube fermé, puis est arrêté de force après
   `$powerj.killGracePeriod` s'il ne se termine pas (08-D49).
3. **`B` ne s'exécute pas**, même si `A` n'a pas échoué : c'est le groupe entier qui est arrêté, pas seulement `A`
   (règle d'arrêt par l'aval du §6.4, validée par 08-D54).
4. Le pipeline **réussit**, avec le statut de `first` : un étage arrêté par l'aval n'est pas un échec, que `pipefail`
   vaille `true` ou `false` (08-D49, 08-D51).

Avec `(A && B) | first 1 --drain` (08-D50), le groupe va au bout : `A` se termine, `B` s'exécute, leur sortie au-delà
du premier objet est lue et jetée, et le statut du groupe compte.

**Q14 — Erreur bloquante dans un pipeline.** ✅ Décidé (08-D52), revue 11 : Une erreur bloquante dans un étage (groupe compris) arrête **tous**
les étages ; ce qui a déjà été émis et affiché reste affiché ; le pipeline échoue avec le statut de cet étage.
*Recommandation : oui.*

Exemple : dans `ls -r | map { Files.size($_.path) } | sort`, `map` plante au 50e fichier. **a) tout arrêter**
(retenu, comme PowerShell) : `ls` s'arrête, `sort` s'arrête **sans rien afficher**, le pipeline finit en `ERROR` avec
le statut de `map`. **b) une fin de flux** (bash, quand un processus meurt au milieu) : `sort` recevrait « fin des
données » et afficherait les 49 tailles triées, comme si c'était le résultat complet. Écarté : un résultat partiel qui
ressemble à un résultat complet (`sort`, `count`, `sum`) est pire qu'aucun résultat.

Hors de cette règle : un natif qui rend un code non nul n'est pas une erreur bloquante ; comme en bash, l'étage
suivant reçoit « fin des données » et termine normalement, puis `pipefail` décide du statut (08-D38). Un étage arrêté
par l'aval n'est pas en erreur (08-D49). **Un natif, en amont ou en aval de l'étage fautif, est arrêté de la même façon**
(08-D116) : un signal, entrée laissée ouverte, puis arrêt forcé après `$powerj.killGracePeriod`. Fermer l'entrée d'un natif
en aval serait une fin de données, et `^sort` trierait et afficherait ce qu'il a reçu (08-D97).

### Autres connecteurs et constructions

**Q15 — `&`.** ✅ Décidé (08-D6). Suite en Q23.

**Q16 — Affectation et chaînes.** ✅ Décidé (08-D5).

**Q17 — Redirections.** ✅ Tableau au §5.3, ta proposition discutée au §4.9.
- **Q17a — portée d'une redirection finale** ✅ :
  - a) **Le pipeline qu'elle termine** (bash, PowerShell) : `A && B > f` redirige `B` seul ; `(A && B) > f` redirige
    les deux.
  - b) **Toute la ligne quand elle est seule à la fin** (ta proposition) : `A && B > f` redirige `A` et `B`.

  *Recommandation : a)* : une seule règle, qui ne dépend pas du reste de la ligne ; le groupe dit « tout ».

  ✅ Décidé (08-D60), revue 11 : **a)**. C'est déjà la conséquence de la priorité (08-D43) : les redirections sont au
  niveau de `|`, plus fort que `&&`, donc `A && B > f` se lit `A && (B > f)` ; b) demanderait une exception. Bash
  (vérifié) : `echo a && echo b > f` affiche `a` et écrit `b` dans `f` ; `{ echo a && echo b; } > f` écrit les deux.
  PowerShell 7 (documenté, non vérifié ici) : `'a' && 'b' > f` écrit `b` seul ; `('a' && 'b') > f` écrit les deux.
- **Q17b — `>` au milieu d'un pipeline** (`B > f | C`). ✅ Décidé (08-D11) : comme un `tee`, sans exception pour
  les natifs ; une redirection est transparente (§4.9). Les options écartées : refuser `>` au milieu ; faire comme
  bash et PowerShell (`C` ne reçoit rien).
- **Q17c — le reste** ✅ : `2>`, `2>>`, `2>&1` portent sur l'étage qu'ils suivent ; `$x = A > f` est **permis** (le
  fichier reçoit le texte, `$x` les objets, conséquence de b) ; les fichiers sont ouverts avant le lancement, et rien
  ne s'exécute si l'un ne peut pas l'être. Les détails (forme des erreurs d'une cmdlet dans `2>&1`…) restent à la
  feature 29. *Recommandation : oui.*

  ✅ Décidé (08-D61), revue 11 :
  1. **`2>`, `2>>`, `2>&1` portent sur l'étage qu'ils suivent**, comme `>` (08-D60) : `A | B 2> e.txt` ne capte que
     les erreurs de `B`. Bash et PowerShell font pareil.
  2. **`$x = A > f`** : `f` reçoit le texte et `$x` les objets, conséquence de la redirection `tee` (08-D11, 08-D37).
     À documenter : bash (`x=$(cmd > f)`) et PowerShell (`$x = cmd > f`) laissent la variable vide.
  3. **Les fichiers d'un pipeline sont ouverts avant le lancement de son premier étage** ; si l'un ne s'ouvre pas,
     aucun étage de ce pipeline ne démarre (erreur affichée, `ERROR`), comme pour la syntaxe (08-D45) : mieux vaut
     ne rien faire que la moitié. Bash ouvre commande par commande (vérifié :
     `echo "A a tourné" | cat > /nonexistent/f` exécute `echo`, puis `cat` échoue). **Au début du pipeline, pas de
     la ligne** : dans `cd build && mvn package > build.log`, le fichier est créé dans `build`, après le `cd`. **La
     cible est évaluée une fois, au démarrage de son pipeline** :

     ```text
     $x = "/tmp/default.txt"
     if --condition { … } --then { $x = "/tmp/another.txt" }
     echo "A a tourné" > $x        # $x est lu ici, après le if
     ```

     Un étage du même pipeline qui modifierait la variable n'y change rien
     (`ls | map { $x = …; $_ } | sort > $x` utilise la valeur d'avant ; 08-D24).
  4. **Type de la cible** : une `String`, un `java.nio.file.Path` ou un `java.io.File` (ou le mot `void`, 08-D36) ;
     tout autre type est une erreur (`redirection target must be a String, a Path or a File`). Un chemin relatif se
     résout par rapport au répertoire courant du shell au démarrage du pipeline.
  5. La forme des erreurs d'une cmdlet dans `2>&1` reste à la feature 29.
- **Q17d — fichier d'un étage arrêté par l'aval** ✅ : dans `git log > log.txt | first 5`, `log.txt` ne contient que ce
  que `git` a émis avant d'être arrêté. *Recommandation : oui, et le documenter.*

  ✅ Décidé (08-D62), revue 11 : oui, sans exception (08-D37 avait écarté qu'une redirection empêche l'arrêt par
  l'aval). `log.txt` contient plus que 5 lignes (`git` écrit par blocs, le tube a un tampon), moins que le journal
  complet, et une longueur qui varie d'une exécution à l'autre. Bash fait pareil : dans
  `git log | tee log.txt | head -5`, `tee` meurt de `SIGPIPE` et `log.txt` reste incomplet. On documente le piège et
  la solution : `git log > log.txt | first 5 --drain` (08-D50) laisse `git` aller au bout ; `log.txt` est complet.

**Q18 — Négation.** ✅ Décidé (08-D44), revue 11. Pas de `! cmd` comme en bash : `!` en début de ligne reste
l'expansion d'historique (feature 13).

Ta proposition : une option `if --not --condition { Files.exists(…) }`, et une cmdlet
`not { Files.exists(…) } && "File doesn't exist"`. Ni l'une ni l'autre n'est retenue :

- **pour une condition Java**, le `!` de Java suffit : `if { !Files.exists(p) } --then { … }`. `--not` ferait la même
  chose avec un mot de plus, et `if --not { !Files.exists(p) }` deviendrait une double négation ;
- **pour une commande**, `--else` seul est la négation : `if { (^grep -q TODO f) } --else { "aucun TODO" }` ;
- **une cmdlet `not`** n'aurait d'intérêt que définie sur les trois issues (08-D31) : `SUCCESS` → `NO`,
  `NO` → `SUCCESS`, **`ERROR` reste `ERROR`**. Le `!` de bash inverse tout : `! commande_inexistante` réussit, une
  faute de frappe devient un « oui ». Mais `not { (^grep -q TODO f) } && "clean"` fait exactement ce que fait
  `if { (^grep -q TODO f) } --else { "clean" }` : une troisième façon de dire la même chose. Elle pourra venir plus
  tard si l'usage la demande, avec cette table.

**Le piège à documenter : `||` n'est pas une négation.** Il réagit à `NO` **et** à `ERROR` :

```text
if { Files.exists(p) } || "absent"              # affiche « absent » aussi si la condition plante
if { Files.exists(p) } --else { "absent" }      # seulement si le fichier est absent (08-D29 : un plantage n'exécute aucune branche)
```

**Q19 — Ctrl+C.** ✅ Décidé (08-D63, 08-D64), revue 11 : Ctrl+C annule l'instruction en cours et toutes celles qui restent, quel que soit leur
connecteur (`A || B` : `B` ne s'exécute pas comme repli) ; `$?` est le statut `Cancelled`. C'est aussi ce que fait
bash au prompt.
*Recommandation : oui (feature 03).*

- **Au prompt** : dans `mvn install || "Build failed"; ./deploy.sh`, un Ctrl+C pendant `mvn` arrête `mvn` ; ni le
  repli ni `./deploy.sh` ne s'exécutent : Ctrl+C n'est pas un échec de `mvn`, c'est la décision d'arrêter. `$?` est
  `Cancelled`, code 130 (128 + `SIGINT`). Bash fait pareil : quand une commande meurt de `SIGINT`, il abandonne la
  ligne au lieu de passer au `||`. Un natif qui rend 130 après un Ctrl+C compte comme annulé, même s'il s'est terminé
  lui-même : c'est ce que fait une JVM, donc `mvn` (08-D120).
- **Dans un script** (v1, FR-03, FR-04d, comme `trap … INT` en bash) : sans handler `int`, le script s'arrête avec le
  code 130 ; avec un handler `int` (`on-event --event int --action { … }`, FR-82), la ligne est annulée, le handler
  s'exécute, puis le script continue à la ligne suivante, sauf si le handler appelle `exit`.
- **Second Ctrl+C** : si la commande ne s'arrête pas, un second Ctrl+C force l'abandon (v1, §3.14).
- **Les tâches en arrière-plan ne sont pas touchées** (08-D72), qu'elles aient été lancées sur cette ligne ou avant,
  comme en bash, où elles ne reçoivent pas `SIGINT` : on les arrête avec `kill`, ou avec `fg` puis Ctrl+C (feature 39).
- **Indépendant d'`exitOnError`** : 08-D42 est précisé en ce sens.
- **Rien ne l'attrape** (08-D64). Ctrl+C arrive dans le code Java par un jeton d'annulation (`ScopedValue`), vérifié
  par l'interpréteur à chaque nœud et à chaque appel de bloc, et par `Thread.interrupt` (FR-57). Le signal
  d'annulation de powerj **hérite de `Error`**, pas d'`Exception` : ni `Try.orElse`, ni un `catch (Exception e)` dans
  un bloc ne l'attrape. Une interruption qui arrive sous forme d'`Exception` ordinaire (`InterruptedException`,
  `ClosedByInterruptException`, qui est une `IOException`) est relancée par `Try.orElse`, qui lit le jeton avant de
  rendre son repli :

  ```java
  public static <T> T orElse(Supplier<T> block, T fallback) {
      try {
          return block.get();
      } catch (Exception e) {
          Cancellation.throwIfCancelled();   // lit le jeton ; lève l'annulation (une Error) si Ctrl+C
          return fallback;
      }
  }
  ```

  Si une bibliothèque avale l'interruption (`catch (Exception e) {}`), l'interpréteur revérifie le jeton au nœud
  suivant : du code Java peut retarder l'annulation de quelques instructions, jamais l'empêcher. C'est le principe de
  `ThreadDeath`, l'ancien mécanisme d'arrêt de thread de Java.

**Q20 — `$?` lu pendant une instruction.** ✅ Décidé (08-D47), revue 11. **`$?` est le statut de la dernière
instruction terminée**, comme dans bash, zsh et dash (vérifié : `false || echo $?` → 1 ;
`(exit 3) && true || echo $?` → 3 ; `false; true | echo $?` → 1) ; fish (`$status`) et PowerShell 7 font de même.

- **Dans un pipeline**, `$?` est figé au statut de l'instruction précédente : le pipeline en cours n'est pas terminé.
  Tout groupe reçoit sa propre case `$?`, comme un bloc (08-D87, simplifié par 08-D92) :
  dans `A; (C; D) | where { $?.success }`, `D` lit le statut de `C`, et `where` lit toujours celui de `A`.
  `A; B | where { $?.success }` lit le statut de `A` pour chaque objet.
- **Après `&&` ou `||`**, c'est le statut de l'opérande de gauche, qui vient de se terminer :
  `A || "A a échoué : code " + $?.code`.
- **Dans une branche de `if`**, c'est le statut de la condition (08-D34).
- **Dans un bloc, `$?` est local** : il démarre au statut du dehors (les trois règles ci-dessus) et suit les groupes
  exécutés dans ce bloc : `ls *.txt | map { (^grep -q TODO $_.path) || "sans TODO : code " + $?.code }` affiche, pour
  chaque fichier sans `TODO`, le code rendu par `grep` (revue 12 : l'exemple d'avant, `(grep …); $?.success`, arrêtait
  le bloc par `exitOnError`, puisque `grep` hors condition est en `ERROR`). Rien n'est visible au dehors : la cmdlet récupère le statut du bloc (08-D41). Un `$?` global ferait courir
  deux étages, ou deux exécutions parallèles du même bloc, l'un sur le statut de l'autre.

**Réalisation.** `$?` est une variable automatique en lecture seule (D-12), pas une propriété de `$powerj` : le moteur
la cherche dans le **contexte d'exécution** du code qui la lit. Chaque exécution d'un bloc reçoit sa propre case, qui
contient au départ une référence vers le statut du dehors. Comme un `ExecutionStatus` est immuable (08-D3), copier
revient à copier une référence, et un groupe ne modifie pas un statut : il remplace la référence dans la case du bloc.
En Java, c'est le rôle de `ScopedValue` (finalisé en Java 25, la version du projet) :

```java
static final ScopedValue<StatusCell> STATUS = ScopedValue.newInstance();
// à chaque exécution d'un bloc :
ScopedValue.where(STATUS, new StatusCell(outerStatus)).run(() -> block.body(current));
// lire $? : STATUS.get().value() ; un groupe dans le bloc : STATUS.get().set(groupStatus)
```

La liaison ne vaut que pendant l'exécution du bloc, sur le thread qui l'exécute (threads virtuels compris), et rien
ne reste après, contrairement à un `ThreadLocal`. Le sous-shell `$( … )` de la v1 (FR-83) suit déjà ce principe : il
copie `$?` au démarrage et enregistre le sien pendant qu'il tourne. Les blocs d'arrière-plan (prompt, titre) lisent
`p.status` dans `PromptContext` (08-D22).

**Q21 — Handlers `err` (feature 10).** ✅ Décidé (08-D65), revue 11, règle mise à jour avec les trois issues (08-D31) et `exitOnError`
(08-D40). Texte d'origine : Une ligne échoue quand sa dernière instruction exécutée a échoué, sauf si
un `&&` ou un `||` après elle l'a testée ; les handlers reçoivent le statut. Une valeur `false` ne fait jamais
tourner `err` (08-D1), et `powerj -c 'false'` rend 0.
*Recommandation : oui.*

**La règle retenue** (simplifiée par 08-D119, Q93) : une erreur remonte jusqu'à ce que quelque chose la teste ; `err` se
déclenche **une fois, là où elle cesse de remonter sans avoir été testée**, et reçoit le statut de cette instruction. Une
erreur testée par un `&&`, un `||` ou une cmdlet ne déclenche jamais `err`, où qu'elle se soit produite. Ordre : l'erreur s'affiche, les
handlers `err` s'exécutent, puis le script s'arrête si `exitOnError` vaut `true` (08-D42). Ne déclenchent jamais
`err` : un `NO`, une erreur sous `SILENT` (l'instruction réussit, 08-D39), une valeur (`false`, 08-D1), une tâche en
arrière-plan, le prompt, l'aperçu et les handlers eux-mêmes.

Comparaison avec bash (vérifié, bash 5.2) : avec `trap … ERR` seul, le handler ne descend pas dans les groupes et
**rate** des erreurs ; avec `set -E`, il y descend mais se déclenche aussi pour le groupe, et **compte deux fois**
certaines erreurs. Dans les deux cas, tout ce qui est à gauche d'un `||` est ignoré, même dans un groupe.

| Ligne (`X` est une instruction en erreur) | bash, `trap … ERR` | bash, avec `set -E` | powerj |
|---|---|---|---|
| `(X; ok)` | rien | 1 fois | **1 fois** |
| `(ok; X)` | 1 fois | **2 fois** | **1 fois** |
| `(ok; X) \|\| "repli"` | rien | rien | rien : l'erreur remonte, le `\|\|` la teste (08-D119) |
| `(X; ok) \|\| "repli"` | rien | rien | **1 fois** : le groupe continue après `X`, que rien ne teste ; rien si `exitOnError` vaut `true`, l'erreur remonte alors jusqu'au `\|\|` |
| `X \|\| "repli"` | rien | rien | rien : `X` est testé |
| `ok && X` | 1 fois | 1 fois | 1 fois |

### Forme de la spécification

**Q22 — La matrice.** 🗣️ Elle devient les critères d'acceptation de la fiche 08, réécrite avec des commandes
concrètes, par exemple : `(sh -c "exit 3" || "b") | count` affiche `1` ; `sh -c "exit 3" | count && "ok"` n'affiche
que `0` (avec Q4 b) ; `("a" && sh -c "exit 3") | first 1` affiche `a`, n'exécute pas `sh` et réussit (Q13)… Les cas
qui ne sont plus possibles deviennent des cas d'erreur.
*Recommandation : oui.*

### Questions nées de la revue 1

**Q23 — Groupe en arrière-plan.** ✅ Avec 08-D4 (un groupe partage l'état du shell) et 08-D6 (`(A && B) &` met le
groupe en arrière-plan), un `cd` ou une affectation dans un groupe en arrière-plan changerait l'état du shell **à un
moment quelconque**, pendant que tu tapes autre chose. Et la feature 39 n'accepte `&` que sur des commandes natives.
- a) **Un groupe en arrière-plan ne contient que des commandes natives** (vérifié à la lecture de la ligne) :
  `(mvn package && ./deploy.sh) &` est permis, `(cd x && make) &` est refusé.
- b) Un groupe en arrière-plan travaille **sur une copie de l'état**, comme `$( … )` (et comme bash et PowerShell) ;
  il peut alors contenir des cmdlets, ce qui suppose l'arrière-plan pour autre chose que des natifs (feature 39).

*Recommandation : a)* pour la v2 ; b) pourra venir avec la feature 39 si on ouvre l'arrière-plan aux cmdlets.

✅ Décidé (08-D59), revue 11 : **b)**. Recommandation changée : a) rendait impossible l'idiome le plus courant,
`(cd build && make) &`. c) (partager l'état mais interdire de le modifier, comme les blocs d'arrière-plan, 08-D24)
le refusait aussi.

- **Bash** (vérifié) : tout ce qui part en arrière-plan est une copie du shell (`fork`) ; `cd /usr &` et `x=1 &`
  restent sans effet sur le shell ; `(cd /usr; pwd) &` affiche `/usr` dans le groupe, le shell reste où il est. La
  sortie va au terminal ; suivi par `jobs`, `fg`, `wait`, `$!`.
- **PowerShell 7** (documenté, non vérifié ici) : `pipeline &` crée un job dans un processus séparé ; les variables
  passent par `$using:` ; le job démarre dans le répertoire courant (depuis 7.0) ; la sortie est gardée et lue avec
  `Receive-Job`, sous forme d'objets sérialisés.
- **powerj** : une copie de l'état, dans le même processus, comme `$( … )` (pas de processus à lancer, pas de
  sérialisation). Au premier plan, un groupe partage l'état (08-D4) ; en arrière-plan, il travaille sur une copie,
  parce qu'il tourne en même temps que l'utilisateur. Une affectation y est perdue à la fin, comme en bash :
  `$x = A &` est permis et sans effet (comme `> void |`, 08-D37). La copie est non profonde (08-D83) : un objet partagé
  peut être modifié par la tâche pendant que le premier plan l'utilise (course documentée, comme 08-D24). Le groupe
  peut contenir des cmdlets, dont la sortie s'affiche dans le terminal en texte, comme celle d'un natif en
  arrière-plan ; une cmdlet seule (`ls -r / &`), que la v1 refuse, est autorisée aussi, par cohérence.

**Q24 — Reformulation de la règle de `&&`.** ✅ Décidé (08-D53), revue 11 : la phrase est retirée de la règle de
`&&` ; l'invariant est posé une fois au §6.4, étendu à l'erreur bloquante, à l'arrêt par l'aval et à Ctrl+C. Remplacer « ne coupe pas ce qui a déjà été émis en aval » par un
invariant unique, valable pour tous les connecteurs : **un objet émis ne se retire jamais** (§4.3, §6.4).
*Recommandation : oui.*

**Q25 — Le réglage des erreurs non bloquantes (08-D8).** ✅ Décidé par 08-D39 (revue 11, §4.18) : `$powerj.onError`,
enum `CONTINUE`, `SILENT`, `STOP`, sans effet sur les natifs ; affecté dans le profil ou l'en-tête du script
(08-D18), pas dans `config.properties`. Texte d'origine :
- **Nom** : `$powerj.onError`, valeurs `stop`, `continue`, `silent` (celles de `--on-error`), lu au démarrage dans
  `config.properties` (clé `on-error`), modifiable en direct (`$powerj.onError = "stop"`) ? C'est l'équivalent de
  `$ErrorActionPreference` en PowerShell. `--on-error` sur une commande l'emporte sur lui.
- **Type** : une enum Java plutôt qu'une string, refusée par le setter si invalide (comme 03-D7) ?
- **Commandes natives** : `stop` fait-il d'un code non nul une erreur bloquante, qui arrête la ligne (comme
  `set -e` en bash, ou `$PSNativeCommandUseErrorActionPreference` en PowerShell 7.3+) ?

*Recommandation : oui, enum, et non pour les natifs* : un code non nul n'est pas toujours une panne (`grep`, `diff`),
et `&&` suffit à arrêter une chaîne.

**Q26 — Erreur de syntaxe dans un script.** ✅ Décidé (08-D45), revue 11 : a) pour un fichier et `-c`, b) pour stdin. Bash exécute les lignes qui précèdent l'erreur, puis s'arrête
(vérifié) ; PowerShell analyse tout le fichier d'abord et n'exécute **rien** (vérifié).
- a) Comme PowerShell : un script dont la ligne 50 a une faute de frappe n'exécute pas les 49 premières.
- b) Comme bash : ligne par ligne. Argument : des commandes lues **au fur et à mesure** sur stdin
  (`… | powerj -c`, feature 07) ne peuvent pas être analysées en entier avant de commencer.

*Recommandation : a) pour un fichier, b) pour stdin*, à trancher avec la feature 09 (mode non interactif) ; le profil
(feature 07) garde sa règle.

Ce qui est retenu (revue 11) :

- **Un fichier ou `-c` : tout est analysé avant d'exécuter.** Une erreur de syntaxe n'exécute **rien** ; le message
  donne la position (`deploy.pj:50:14: syntax: ")" expected`), le code de sortie est 2 (celui de bash pour une erreur
  de syntaxe, et le code par défaut d'`ERROR`, 08-D31). Un script à moitié exécuté est le pire cas : bash aurait déjà exécuté les
  lignes 1 à 49, dont un `rm` ou un `git push`. C'est aussi ce que font `javac`, Python et PowerShell.
  `exitOnError` n'intervient pas : aucune instruction n'a été exécutée.
- **Stdin au fil de l'eau** (`générateur | powerj`) : instruction par instruction, comme bash ; une erreur de syntaxe
  s'affiche avec son numéro de ligne, puis la lecture s'arrête, code 2.
- **Ce que l'analyse vérifie** : la structure seulement (parenthèses, accolades et guillemets fermés, connecteur sans
  instruction devant lui, 08-D43, expression Java mal formée), et les positions interdites : après un `|` ou avec
  `<`, un groupe qui contient autre chose qu'un seul pipeline (08-D57, 08-D115) ; une expression Java après un `|`
  (08-D68) ; un groupe après un `|` qui commence par du Java (08-D89). **Pas** une commande inconnue (cherchée au lancement de son pipeline, 08-D113 ;
  une ligne précédente peut l'avoir rendue disponible), ni une option invalide, ni les types Java (vérifiés à
  l'appel) : ces erreurs arrivent à l'exécution, où `exitOnError` les traite.
- **Condition** : l'analyse ne dépend jamais de l'état à l'exécution. Pas d'alias qui change la syntaxe (la raison
  pour laquelle bash analyse ligne par ligne), pas de syntaxe qui dépend de la commande appelée.
- **Le profil** suit la même règle : une erreur de syntaxe dans `profile.pj` l'empêche de s'exécuter, mais le shell
  s'ouvre quand même, avec le message, pour qu'on puisse le corriger.
- **`powerj --check script.pj`** analyse sans exécuter, comme `bash -n` : utile en CI ou dans un éditeur.

### Questions nées de la revue 2

**Q27 — Le réglage `$powerj.pipefail`.** ✅ Décidé (08-D12, 08-D17, 08-D38, 08-D51) : le réglage existe, affecté dans le profil ou en
direct (08-D18) ; `false` = code de la commande la plus à droite, `true` = code de la commande en
erreur la plus à droite. Ma réserve (la même ligne a deux sens selon la configuration de celui qui l'exécute) est levée
pour les scripts par 08-D17 : un script ne dépend plus de la configuration de celui qui l'exécute. Restent :
- **Q27a — valeur par défaut** ✅ Décidé (08-D38) : **`true`**. Avec `pg_dump prod | gzip > b.gz && rm ancienne.gz`,
  un `pg_dump` en échec fait échouer le pipeline, et l'ancienne sauvegarde n'est pas supprimée (§4.2). L'inconvénient
  classique (`cmd | head`) ne se pose pas : un étage arrêté par l'aval ne compte pas (Q5). Q4 devient cette question.
- **Q27b — `config.properties` s'applique-t-il aux scripts ?** ✅ Décidé (08-D17) : non, comme bash. (reformulée, revue 5) « Le réglage de l'utilisateur »,
  c'est la valeur que **celui qui exécute** a mise dans son `~/.powerj/config.properties` (chargée dans
  `$powerj.pipefail` au démarrage). Scénario : Alice écrit `sauvegarde.pj`, qui contient
  `pg_dump prod | gzip > b.gz && rm ancienne.gz`, et le teste avec `pipefail=true` ; Bob a `pipefail=false` dans son
  `config.properties` et lance `powerj sauvegarde.pj`. Le même script supprime-t-il l'ancienne sauvegarde chez Bob
  quand `pg_dump` échoue ?
  - a) **Oui : `config.properties` s'applique partout** (prompt, `powerj -c`, `powerj script.pj`). Le script se
    comporte selon la machine qui l'exécute.
  - b) **Non : `config.properties` ne règle que le shell interactif.** `powerj -c` et `powerj script.pj` partent de la
    valeur par défaut et la changent eux-mêmes s'il le faut (`$powerj.pipefail = false` en tête du script). C'est la
    règle déjà prise pour le profil (07-D4) : le mode non interactif ne l'exécute jamais, pour qu'un script fasse la
    même chose chez tout le monde.

  Dans les deux cas, `source script.pj`, qui exécute le script **dans la session en cours**, voit la valeur courante de
  `$powerj.pipefail`, y compris une valeur changée en direct : c'est le but de `source`.
  *Recommandation : b).* Même question pour `$powerj.onError` (Q25). La règle générale est proposée en Q33.
  ✅ **Décidé (08-D17)** : b). Un script part des valeurs par défaut et règle lui-même ce dont il a besoin.
- **Q27c — arrêt par l'aval** ✅ Décidé (08-D51), revue 11 : l'exception de Q5 (08-D49) vaut dans les deux modes de
  `pipefail` ; avec `--drain` (08-D50), l'amont n'est pas arrêté par l'aval et son code compte.

**Q28 — `if` avec `--then` et `--else`.** ✅ Décidé (08-D19), revue 7 : oui aux quatre points. Analyse au §4.7.
- Forme : `if { condition } [--then { … }] [--else { … }]`, la condition étant aussi `--condition` / `-c` ; les
  branches sont des **blocs** (un groupe en argument serait exécuté avant l'appel), qui peuvent contenir un groupe :
  `--then { (cd build && mvn clean install) }`.
- Statut : celui de la branche exécutée ; sans branche exécutée, celui de la condition.
- Sortie : celle de la branche, qui passe dans le pipe.
- `if` est la **seule** commande de contrôle : pas de boucle (D-05).

*Recommandation : oui aux quatre points.*

**Q29 — Règles de circulation ajoutées au §6.4** (ordre, concurrence, contre-pression, fin du flux, erreurs hors du
pipe, frontière natif / objets, fin de ligne). ✅ Décidé (08-D54), revue 11, avec trois corrections (exemple de
contre-pression, affectation qui attend la fin de son instruction, `--drain` et arrêt forcé dans l'arrêt par l'aval),
l'explication de la fin du flux et l'aiguillage de `System.err` / `System.out`. Te conviennent-elles ? En vois-tu d'autres ?
*Recommandation : oui.*

### Questions nées de la revue 5

**Q30 — Clés de `Map` lues comme des propriétés** (à reporter dans la feature 22). ✅ Analyse au §4.10.
- **Q30a** ✅ Décidé (08-D13) : sur une `Map`, `$m.nom` lit **toujours** la clé `"nom"`, comme en PowerShell ; les
  méthodes restent joignables avec parenthèses (`$_.isEmpty()`).
- **Q30b** ✅ Décidé (08-D14) : une clé absente donne `null`. Une option pour choisir un autre comportement : Q34.
- **Q30c** ✅ Décidé (08-D15) — **les clés qu'on ne peut pas écrire après un point.** Ce n'était pas une question, mais une règle à
  valider ; je la précise. `$_.nom` ne marche que si `nom` s'écrit comme un identifiant Java. Certaines clés ne le
  peuvent pas :
  - `"first-name"` : `$_.first-name` se lit `$_.first - name`, une soustraction ;
  - `"date de naissance"` : le blanc coupe le mot ;
  - `"2024"` : un identifiant ne commence pas par un chiffre ;
  - une clé qui n'est pas une `String` : une `Map<Integer, …>`, dont la clé est le nombre `2024`.

  Pour celles-là, on passe par l'**indexation**, qui existe déjà sur une `Map` : `$_["first-name"]`,
  `$_["date de naissance"]`, `$_[2024]`. PowerShell accepte aussi `$h."first-name"` (un nom entre guillemets après le
  point) ; je ne le propose pas : l'indexation suffit et ressemble à Java.
  *Recommandation : l'indexation seule.*

**Q31 — « Quitter à la première erreur ».** ✅ Décidé (08-D39 à 08-D42), revue 11. Analyse au §4.18. Deux
réglages, qui agissent à deux moments : `$powerj.onError` (enum `CONTINUE`, `SILENT`, `STOP`, défaut `CONTINUE`) à
chaque erreur non bloquante pendant une commande ; `$powerj.exitOnError` (`boolean`, défaut `false`) à la fin de
chaque instruction en `ERROR` non testée par `&&` ou `||`, jamais sur `NO`. L'erreur arrête la ligne qui la contient
et remonte les groupes jusqu'au premier `&&` ou `||` qui la teste ; le bord d'un bloc arrête la remontée et la cmdlet
décide. Le sens 2) (un natif en échec arrête les autres étages) n'est pas retenu. Au prompt, seule la ligne s'arrête.

**Q32 — Un code entier pour toute instruction.** ✅ Chaque statut calcule un `code` (table du §4.11), sans le
stocker ; `success` vaut `code == 0` (défini depuis comme `outcome == SUCCESS`, §6.3) ; le code d'un pipeline suit `$powerj.pipefail` ; le code de sortie de
`powerj -c` et d'un script est le `code` de la dernière instruction exécutée (ou celui d'`exit n`). Le code ne
remplace pas le détail du statut (exception, erreurs). *Recommandation : oui.*

✅ Décidé (08-D48), revue 11, avec la table mise à jour selon les trois issues (08-D31) :

| Statut | Code |
|---|---|
| succès (toute sorte) | 0 |
| natif | son code de sortie ; 0 s'il a été arrêté par l'aval |
| cmdlet : `fail()` / `fail(n)` | 1 / `n` (`NO`) |
| cmdlet, commande interne, expression Java en erreur | 2, ou le code choisi par la cmdlet dans `Error` (08-D32) |
| condition fausse sans branche | 1 (`NO`) |
| condition qui plante | 2 (08-D29) |
| pipeline | selon `pipefail`, `true` par défaut (08-D38) ; à `true`, l'`ERROR` la plus à droite l'emporte sur un `NO` (08-D76) |
| arrière-plan démarré (`Background`) | 0 |
| Ctrl+C (`Cancelled`) | 130 |
| erreur de syntaxe | 2 (08-D45) |

**Code de sortie d'un script ou de `powerj -c`** : terminé normalement, le code de sa dernière instruction exécutée ;
`exit n`, `n` ; arrêté par `exitOnError`, le code de l'instruction fautive (08-D42) ; erreur de syntaxe, 2.

**Q33 — Quelles clés de `config.properties` s'appliquent aux scripts ?** ✅ Décidé (08-D17), revue 7 : comme bash,
une exécution non interactive ne lit **aucun fichier qui change le sens ou le déroulement** d'une ligne ; le script
règle lui-même `$powerj.pipefail`, `$powerj.onError`… dans son en-tête. Comparaison, inventaire des clés de confort
et question qui reste (Q35) à la suite ; l'analyse de la revue 5 est gardée ci-dessous.

*Comparaison vérifiée (bash 5.2, zsh 5.9, PowerShell 7.4)* :
- **bash** : `~/.bashrc` n'est lu que par un shell interactif ; ni `bash script.sh` ni `bash -c` ne le lisent. Un
  `set -o pipefail` dans `.bashrc` ne touche donc aucun script. Deux fuites existent : la variable `BASH_ENV`, qui
  nomme un fichier lu par les scripts, et `SHELLOPTS` exportée, qui transmet les options. `source` voit les options de
  la session ;
- **zsh** : `~/.zshenv` est lu par **tous** les zsh, scripts compris ; une option de sens qu'on y met change les
  scripts. C'est un piège connu : on recommande de n'y mettre que des variables d'environnement ;
- **PowerShell 7** : le profil est chargé même avec `pwsh -File script.ps1`, sauf avec `-NoProfile`. Les scripts
  dépendent donc du profil de celui qui les exécute.

powerj suit bash, sans ses deux fuites : aucune variable n'indique un fichier à lire au démarrage d'un script.

*Inventaire des clés de confort* (fiches 01 à 07) : une seule clé de `config.properties` est nommée,
**`profile.hintDelay`** (07-D9). Elle est dans le fichier parce qu'il faut la connaître **avant** que le profil ne
s'exécute. Tous les autres réglages sont des propriétés de `$powerj`, affectées dans le profil ou en direct :

| Réglage | Fiche | Sorte | Utile hors du prompt ? |
|---|---|---|---|
| `profile.hintDelay` (clé du fichier) | 07-D9 | confort | non : démarrage interactif seulement |
| `$powerj.prompt`, `title`, `transientPrompt` | 01-D4, D17, D18 | confort | non |
| `$powerj.promptTimeout`, `titleTimeout`, `transientPromptTimeout` | 01-D12 | confort | non |
| `$powerj.colors` | 01-D6 | confort | oui : les scripts utilisent `Ansi` |
| `$powerj.debug` | 01-D13 | confort (traces, sans effet sur le résultat) | oui |
| `$powerj.killGracePeriod` | 03-D2, D7 | confort (délai avant l'arrêt forcé) | oui : un script lance des natifs |
| `$powerj.exitTimeout` | 04-D6 | confort (délai des handlers `exit`) | oui : un script peut recevoir `SIGTERM` |
| `POWERJ_HOME`, `POWERJ_LANG`, `NO_COLOR` | 01-D13, D-06 | variables d'environnement | oui, par héritage de l'environnement |
| `$powerj.pipefail`, `$powerj.onError`, `$powerj.exitOnError` | 08-D12, D8, D39 | **sens** | — |

`$powerj.mode` n'est pas un réglage : c'est l'état de l'éditeur de ligne (01-D5). La feature 65 (configuration),
pas encore rédigée, fixera la liste définitive des clés du fichier.

*Analyse de la revue 5* : lire `config.properties` à
chaque démarrage ne pose pas de problème : c'est un petit fichier, lu en quelques millisecondes, et c'est déjà ce que
fait la clé `profile.hintDelay` (07-D9). Un fichier absent donne les valeurs par défaut ; une valeur invalide est
signalée et remplacée par sa valeur par défaut, comme pour `profile.hintDelay`. Le problème n'est pas la lecture,
c'est **ce que chaque clé change**. Il y a deux sortes de clés :
- **les clés de confort**, qui changent l'apparence ou les délais, jamais le résultat d'une commande : couleurs,
  timeout du prompt, délai de l'indication d'un profil lent, langue des messages. Les appliquer partout est sans
  risque ;
- **les clés de sens**, qui changent ce que fait une ligne : `pipefail`, `on-error`, et l'arrêt à la première erreur
  (Q31). Appliquées à un script, elles le font se comporter différemment selon la machine qui l'exécute (scénario de
  Q27b).

Règle proposée : **`config.properties` est lu à chaque démarrage, dans tous les modes ; ses clés de confort
s'appliquent partout ; ses clés de sens ne règlent que le shell interactif.** `powerj -c` et `powerj script.pj`
partent des valeurs par défaut pour les clés de sens ; `source` exécute dans la session en cours et voit ses valeurs.
Chaque clé déclare sa sorte dans la feature 65 (configuration).
*Recommandation : oui.* (Revue 7 : remplacée par 08-D17 et 08-D18. Les clés de sens ne sont pas dans
`config.properties`, la distinction entre deux sortes de clés du fichier disparaît.)

**Q34 — Une option pour le comportement d'une clé absente ?** ✅ Décidé (08-D16) : pas d'option en v2. (revue 6) Tu proposes une option `$powerj`
qui choisit entre `null`, une erreur non bloquante et une erreur bloquante.
- **Deux choix suffisent, pas trois** : `null` ou erreur. La gravité d'une erreur est déjà réglée par `onError`
  (08-D8, Q25) : dans un étage, une erreur sur un objet est non bloquante (l'objet est sauté) avec `continue`, et
  bloquante avec `stop`. Une option à trois valeurs referait ce que fait déjà `onError`.
- **C'est une clé de sens** (Q33) : la même ligne, `from-json | where { $_.age > 18 }`, saute ou non les objets sans
  `age` selon le réglage. Elle ne devrait donc régler que le shell interactif, et un script devrait la fixer lui-même.
- **Le précédent de PowerShell** : `Set-StrictMode -Version Latest` fait d'une propriété absente une erreur. Il se
  pose **dans le script ou la session**, pas dans une configuration globale, précisément pour qu'un script ne dépende
  pas de la machine qui l'exécute.
- Options :
  - a) **Pas d'option en v2** : `null`, toujours. Une faute de frappe se voit vite, puisque `null` n'est ni un booléen
    ni un nombre et qu'une condition ou un calcul l'arrête aussitôt (`where { $_.aeg > 18 }` donne une erreur).
  - b) **Un mode strict**, booléen (`$powerj.strict`, nom à choisir), `false` par défaut, posé par la session ou le
    script ; à `true`, une clé absente est une erreur, dont la gravité suit `onError`. Il pourrait couvrir d'autres
    cas plus tard (variable inconnue…).

*Recommandation : a)*, quitte à ajouter b) quand un besoin réel apparaît : l'ajouter plus tard ne cassera rien.

**Q35 — Où l'utilisateur interactif règle-t-il les clés de sens ?** ✅ Décidé (08-D18) : b), dans `profile.pj`. (revue 7) 08-D17 dit qu'un script ne lit aucun
fichier qui change le sens. Reste à dire où l'utilisateur met `pipefail=false` pour **son prompt** :
- a) **une clé de `config.properties`**, que le shell interactif applique et que les scripts ignorent. Le fichier
  contient alors deux sortes de clés, et chaque clé doit déclarer la sienne (feature 65) ;
- b) **une affectation dans `profile.pj`** : `$powerj.pipefail = false`. Le profil n'est exécuté qu'en interactif
  (07-D4), il ne touche donc jamais un script. C'est exactement le `set -o pipefail` dans `.bashrc`.
  `config.properties` ne garde que ce qu'il faut connaître avant le profil (`profile.hintDelay`, et ce que la feature
  65 ajoutera), et peut être lu dans tous les modes sans risque.

*Recommandation : b).* Un seul mécanisme de réglage (`$powerj`), un seul endroit pour la personnalisation interactive
(le profil), et pas de notion de « sorte de clé » à maintenir. b) étant retenu, « chargé depuis la configuration au
démarrage » dans 08-D8 et 08-D12 se lit « affecté dans le profil ou en direct » (08-D18).

**Q36 — `if` et `while` comme cmdlets, éventuellement dans un module `controles` ?** ✅ Décidé (08-D21, 08-D23),
revues 8 et 9 ; d) remplacée par Q39. Analyse aux §4.12 et §4.14.
- **Q36a** ✅ — ~~`if` reste une commande interne~~ (revue 9) **`if` est une cmdlet intégrée**, fournie d'office et
  toujours chargée comme `ls` et `where`, pas une cmdlet d'un module optionnel (08-D23). ✅
- **Q36b** ✅ — pas de `while` général dans le cœur en v2 ; les deux usages réels sont couverts par le pipeline
  (`IntStream.range(0, 10) | map { … }`) et par une cmdlet `retry` (ou `wait-until`) avec `--timeout` et
  `--interval`, à spécifier dans la fiche des cmdlets. *Recommandation : oui.* ✅ Si tu veux quand même `while`, il faut répondre aux sept points
  du §4.12 (sortie de boucle, écriture de variables, statut, erreurs, sortie, Ctrl+C, fonctions), et amender D-05.
- **Q36c** ✅ — l'API d'extension (feature 64) permet à une cmdlet d'appeler un bloc plusieurs fois, donc un module tiers
  peut écrire un `while` ; le cœur n'offre pas de `break` en v2. *Recommandation : oui*, à reporter dans la feature 64. ✅
  (Revue 9 : c'est déjà le cas en v1, `where` et `map` le font pour chaque objet, §4.14.)
- **Q36d** ✅ — remplacée par **Q39** (revue 9) : la question ne porte pas seulement sur les variables, mais sur tout
  l'état du shell qu'un bloc peut changer.

### Questions nées de la revue 8

**Q37 — Une condition fausse est un échec, pas une erreur.** ✅ Décidé (08-D31 à 08-D34), revue 10 : trois issues
nommées dans `$?` ; voir le §4.16, qui complète cette question. Analyse au §4.13. `if { false }` échoue sans rien
afficher, sans déclencher `err`, `onError` ni l'arrêt à la première erreur, comme `grep` sans correspondance.
Seule une condition qui lève une exception ou ne rend pas un `boolean` est une erreur (bloquante, affichée). La règle
du §6.2 est complétée : « une erreur entraîne un échec ; un échec n'est pas forcément une erreur ».
- **Q37a** ✅ — d'accord avec cette règle ? *Recommandation : oui.*
- **Q37b** ✅ — code 2 pour une condition en erreur (comme `grep` et `test`), au lieu de 1 ? *Recommandation : oui* ;
  elle distingue « non » de « je n'ai pas pu répondre ». (Ce n'est plus la seule exception à « 0 ou 1 » : voir 08-D48.)

**Q38 — Renommer et scinder la cmdlet `range`** (à reporter dans la fiche 50). ✅ Décidé (08-D30), revue 10, avec le
nom **`section`** pour les conditions. Analyse au §4.12, revue 8.
- positions : `skip n` et `first n` (`… | skip 4 | first 3`), comme `Stream.skip` / `Stream.limit`, sans question
  d'origine des index ;
- conditions : une cmdlet ~~`between`~~ **`section`** `--from { … } --to { … }` (motif de plage de `sed` et `awk`), avec `--exclude` et
  `--repeat` ;
- plus de bornes qui changent de sens selon leur type.

*Recommandation : oui.*

### Questions nées de la revue 9

**Q39 — Un bloc peut-il changer l'état du shell (variables, répertoire courant, environnement) ?** ✅ Décidé (08-D24) :
b). Analyse au
§4.14. La v1 l'interdit pour les variables (FR-31), par choix ; la grammaire v2 (un groupe dans un bloc, 08-D4)
le permet déjà de fait.
- a) jamais : un groupe dans un bloc travaille sur une copie ;
- b) toujours, comme un groupe : écritures atomiques, résultat non défini si plusieurs étages écrivent la même
  variable (documenté), interdit dans les blocs d'arrière-plan (titre, prompt, handlers `job-end`) — interdiction
  supprimée par 08-D90 ;
- c) seulement sur le thread de la ligne.

*Recommandation : b)*, avec `{ $i = $i + 1 }` permis directement (sans groupe), puisque c'est la même chose que
`{ ($i = $i + 1) }`. À reporter dans la feature 22.

**Q40 — Ce qu'une cmdlet fait d'un bloc.** ✅ Décidé (08-D25 à 08-D27, 08-D29), revue 10. Analyse aux §4.14 et §4.15.
- **Q40a** ✅ — deux modes d'exécution d'un bloc (trois depuis 08-D74 : tester, évaluer, exécuter) : **évaluer** (valeur + statut ; la sortie d'une commande exécutée s'affiche à l'écran, 08-D33)
  et **exécuter à la place** de la cmdlet (la sortie part au fil de l'eau, un natif en fin de ligne garde le terminal ;
  la cmdlet reçoit le statut). Noms à fixer dans la feature 64.
- **Q40b** ✅ — `map` et `where` traitent un bloc qui échoue (exception, ou natif en échec dans un groupe) comme une
  erreur non bloquante pour cet objet ; `(^grep x $_ || void)` quand un code non nul est attendu.
- **Q40c** ✅ (08-D29, avec Q41) — une cmdlet peut **échouer en silence** (`fail()`, pour une condition fausse) et **adopter** le statut
  d'un bloc qu'elle a exécuté (`adopt(run)`, avec un `BlockRun` opaque que seul le moteur fabrique). Un vrai échec de
  la condition (exception, valeur qui n'est pas un `boolean`) n'est **pas** un `fail()` : c'est une erreur bloquante,
  affichée, code 2, et **aucune branche** ne s'exécute, `--else` compris (§4.15, table). *Recommandation : oui.*
  Pas d'option pour changer ce comportement : Q41.
- **Q40d** ✅ — un bloc réduit à un seul groupe, utilisé comme condition (`if`, `where`…), vaut le succès du groupe :
  `if { (^grep -q TODO f) } --then { … }`. Corrigé (08-D33) : la commande s'exécute avec sa sortie affichée à
  l'écran, jamais collectée ni envoyée dans le pipe ; codes : 08-D34.

### Questions nées de la revue 10

**Q41 — Une option `--else-on-crash` sur `if` ?** ✅ Décidé (08-D28) : non. Analyse au §4.15. Le repli s'écrit dans
la condition : du Java ordinaire (`$i != 0 && …`, test de `null`), ou la méthode **`Try.orElse(bloc, valeurDeRepli)`**
d'une classe importée par défaut, qui rend la valeur de repli si le bloc lève une exception
(`if { Try.orElse({ 100 / $i > 10 }, false) } …`). À reporter dans la feature 22.

**Q42 — Une option `--no-output` sur `if` ?** ✅ Décidé (08-D35) : non. Analyse au §4.17. On masque la sortie d'une
commande avec sa propre option de silence (`grep -q`, `mvn -q`) ou avec une redirection dans le groupe :
`if { (mvn clean install > void) } --then { … }`.

**Q43 — Une cible de redirection qui jette la sortie.** ✅ Décidé (08-D36). Analyse au §4.17. **`void`** :
`> void`, `2> void`, `> void 2>&1`, portable sur tous les systèmes ; `Redirect.DISCARD` quand la sortie d'un natif ne
va nulle part ailleurs, `OutputStream.nullOutputStream()` quand `void` n'en reçoit qu'une copie, objets d'une cmdlet
ignorés avant mise en forme. `./void` désigne un fichier de ce nom ; `/dev/null` reste un chemin ordinaire,
sans traduction. Avant un `|`, `> void` est permis et sans effet, comme toute redirection y est un `tee` (08-D37) :
`mvn clean install > alllogs.txt | grep ERROR` garde le journal complet, `> void |` ne garde rien. À reporter avec les redirections (Q17, feature 34).

### Questions nées de la revue 11

**Q44 — Le nom `Outcome` désignait trois choses.** ✅ Décidé (08-D66) : l'issue de `$?` (08-D31), le type que rend
une cmdlet (08-D32) et le résultat du superviseur de la v1 (FR-56). `Outcome` reste l'enum de `$?.outcome` ; le type
que rend une cmdlet devient `CmdletResult`.

**Q45 — L'issue de Ctrl+C.** ✅ Décidé (08-D67) : le statut `Cancelled` (code 130) n'est ni `NO` ni `ERROR` : il ne
déclenche ni `err` ni `exitOnError` (08-D63, 08-D65). Une quatrième valeur : `CANCELLED`.

**Q46 — Une expression Java au milieu d'un pipeline.** ✅ Décidé (08-D68) : `ls | $x.size()` n'avait jamais été
tranché, et la grammaire du §6.1 l'acceptait partout. Une expression Java ne lit pas le pipe : elle n'est permise
qu'en **premier** étage (`IntStream.range(0, 10) | map { … }`) ; au-delà, on passe par `map { … }`. Le message le
dit : `a Java expression can only start a pipeline: use map { … }`.

**Q47 — Le statut de `A &`.** ✅ Décidé (08-D71) : le §4.18 disait « celui de la tâche, à sa fin », les §5.2 et §6.2
« succès dès le démarrage ». Aligné sur ces derniers : `Background`, succès, code 0 ; la fin de la tâche est signalée à
part (feature 39) et ne juge rien.

**Q48 — Ctrl+C et les tâches en arrière-plan.** ✅ Décidé (08-D72) : Ctrl+C ne touche pas les tâches en arrière-plan,
lancées sur la ligne ou avant, comme en bash ; on les arrête avec `kill`, ou avec `fg` puis Ctrl+C (feature 39).

**Q49 — Un natif qui rend 1 : `NO` ou `ERROR` ?** ✅ Décidé (08-D73) : le tableau du §4.16 donnait `NO` = 1 et
`ERROR` = 2 ou plus, alors que le §4.18 fait de tout code non nul d'un natif un `ERROR` hors condition. La règle du
§4.18 est gardée, le tableau corrigé : pour un natif, le code ne dit pas l'issue ; seule une condition distingue
« non » (1 à 125) d'« erreur ». Sans effet pour `&&` et `||` ; seule une ligne non testée le voit.

**Q50 — Qui dit au moteur qu'un bloc est une condition ?** ✅ Décidé (08-D74) : 08-D26 (natif en échec dans
`where` → erreur) contredisait 08-D27 et 08-D34 (`where { ( … ) }` → « non »). La cmdlet le dit par la méthode
qu'elle appelle : `ScriptBlock.test` rend `TRUE`, `FALSE` ou `ERROR` (§4.15). La règle suit ce que le bloc
représente (condition, valeur, exécuté), pas la cmdlet.

**Q51 — L'issue d'un pipeline qui mélange `NO` et `ERROR`.** ✅ Décidé (08-D76) : `NO` n'est pas une erreur. Avec
`pipefail` à `true`, le pipeline prend le statut de l'étage en `ERROR` le plus à droite ; s'il n'y en a pas, celui de
l'étage en `NO` le plus à droite. Dans `A | B`, `A` en `ERROR` et `B` en `NO` : le pipeline est en `ERROR`, avec le
code de `A`, et déclenche `err` et `exitOnError` s'il n'est pas testé. Avec `pipefail` à `false`, l'étage le
plus à droite qui n'a pas été arrêté décide (08-D112). Bash n'a pas ce cas : il ne connaît pas `NO`.

**Q52 — Ce que reçoit `$x` quand `$x = A` échoue.** ✅ Décidé (08-D77) : en `NO` ou en `ERROR`, `$x` reçoit ce que `A`
a émis, même partiel (un objet émis ne se retire jamais, 08-D53), selon la règle de toute affectation : aucun objet
donne `null`, un objet l'objet, plusieurs une liste. Une commande en erreur qui n'a rien émis donne donc `null`
(bash : `x=$(false)` affecte une chaîne vide ; en powerj, `null`, pas `""`). Sur Ctrl+C, la ligne est abandonnée et `$x` garde sa valeur d'avant, comme en bash. `$?` dit dans tous les cas ce qui s'est
passé.

**Q53 — `exitOnError` dans une tâche en arrière-plan.** ✅ Décidé (08-D78) : comme bash. La tâche travaille sur une
copie de l'état (08-D59), réglages compris : elle suit `exitOnError` tel qu'il était au lancement ; une erreur arrête
la ligne de la tâche, dont la fin est signalée avec son statut ; le script qui l'a lancée n'est jamais arrêté (08-D42).
Bash (vérifié) : avec `set -e`, `(false; echo "après false") &` s'arrête sur `false`, le script continue ; c'est un
`wait $!` non testé qui l'arrêterait. PowerShell 7 (documenté, non vérifié ici) : le job repart des réglages par défaut,
`$ErrorActionPreference` n'est pas transmis ; la même ligne s'arrête alors au premier plan et continue en arrière-plan,
ce qu'on évite.

**Q54 — Le statut d'un lancement qui échoue.** ✅ Décidé (08-D79) : une commande introuvable (127) ou non exécutable
(126) n'a pas de processus. Son statut est un `Native` fabriqué par le moteur ; « un `Native` vient d'un vrai
processus » devient « un `Native` vient toujours du moteur, jamais d'une cmdlet ». Une redirection qui ne s'ouvre pas
(08-D61) donne un `Builtin` (une erreur du shell lui-même), code 2.

**Q55 — `$?.errors` pour un pipeline.** ✅ Décidé (08-D80) : `errors()` devient une méthode de `ExecutionStatus` (vide
par défaut ; les erreurs d'un `Cmdlet` ; pour un `Pipeline`, celles de tous ses étages, dans l'ordre). Le détail par
étage reste dans `$?.stages[i]`, comme `$PIPESTATUS` (`$?.stages[0].status.errors`, sans transtypage : les propriétés se
lisent à l'exécution, feature 22). `$?.errors` est un raccourci qui marche quelle que soit la forme de la ligne
(`ls -r /` donne un `Cmdlet`, `ls -r / | count` un `Pipeline`).

**Q56 — Une classe ou une méthode Java introuvable.** ✅ Décidé (08-D81) : erreur à l'exécution, `Java(exception)`,
`ERROR`, code 2 ; aucune branche dans une condition. C'est une `Error` de powerj, comme `NoClassDefFoundError` et
`NoSuchMethodError` en Java : `Try.orElse` ne l'attrape pas, un nom Java mal écrit (classe, méthode, champ) n'est jamais pris pour un repli. Une
variable non définie (`$confg`) est aussi une erreur de powerj (08-D103).

**Q57 — Où se place `$( … )` ?** ✅ Décidé (08-D82), revue 11 : **`$( … )` fonctionne comme `( … )`**, aux mêmes
places et avec les mêmes règles ; la seule différence est qu'il travaille sur une **copie de l'état** du shell, pour
l'isoler au mieux. C'est le couple de bash, inversé : en bash, `( … )` est le sous-shell et `{ …; }` le groupe qui
partage l'état ; en powerj, `( … )` partage (08-D4) et `$( … )` isole. Conséquences, sans règle nouvelle :

- **mêmes places** : premier étage, après un `|` (`echo aaa | $(grep "a")` affiche `aaa`), argument (une valeur,
  évaluée avant l'appel, §4.7), affectation (`$x = $(cd /tmp && ls)`), arrière-plan ;
- **mêmes règles, sauf 08-D55** : `$(` est toujours un sous-shell, même autour d'une seule expression Java (08-D88) ;
  streaming dans un pipe, rassemblé
  seulement quand il sert de valeur (08-D56) ; après un `|`, un seul pipeline (08-D57) ; arrêt par l'aval du groupe
  entier (08-D58) ; statut de sa dernière instruction exécutée (08-D7) ; `exitOnError` et `err` comme pour un groupe
  (08-D40, 08-D65) ;
- **ce qui est copié** : variables, répertoire courant, environnement, réglages de `$powerj` ; `$?` démarre au statut
  du dehors (comme un bloc, 08-D47). Rien de ce qui change dedans n'est visible après ;
- **la copie n'est pas profonde** : une variable contient une référence vers un objet Java ; la copie copie les
  références, pas les objets, comme en Java. Réaffecter une variable dedans ne se voit pas après ; modifier l'objet
  qu'elle désigne, si :

  ```text
  $list = new ArrayList()
  $( $list.add("x") )      # $list contient "x" après : l'objet est partagé
  $( $list = [] )          # $list est inchangé après : la variable est copiée
  ```

  Une copie profonde serait coûteuse et souvent impossible (une connexion, un fichier ouvert ne se copient pas) ;
- **l'état du shell est copié par valeur, les objets de l'utilisateur sont partagés** (08-D83) : le répertoire courant,
  l'environnement, les liaisons des variables (quelle variable désigne quel objet) et les **réglages de `$powerj`**
  sont copiés par le moteur ; un objet mis dans une variable (`$list`) est partagé. `$( $powerj.pipefail = false )`
  ne change donc rien après, `$( $list.add("x") )` si ;
- **au milieu d'un pipe, l'isolation protège** : un `( … )` qui écrit une variable pendant que d'autres étages tournent
  crée une course (08-D24) ; un `$( … )` écrit dans sa copie ;
- **`exit n` dedans** termine le sous-shell avec le code `n`, pas le shell, comme `(exit 3)` en bash ; de même dans une
  tâche en arrière-plan, qui travaille sur la même copie (08-D91) ;
- **écart avec bash, à documenter** : en bash, `$( … )` est une substitution, dont la sortie est exécutée comme une
  commande quand elle est seule (`echo aaa | $(grep "a")` → `aaa: command not found`, vérifié) ; en powerj, la sortie
  d'un `$( … )` n'est jamais exécutée comme une commande ;
- **écart avec PowerShell, à documenter** : `$( … )` y est une sous-expression qui **partage** l'état ; un `cd` dedans
  y reste visible après, pas en powerj.

Revue 11 : la première analyse rangeait `$( … )` avec les expressions Java, comme une valeur à part, et proposait de
l'interdire après un `|`. Elle reprenait le modèle de la v1 (FR-83) sans le remettre en question (D-07) ; ses deux
usages comme valeur (argument, affectation) sont couverts par la règle générale d'un groupe utilisé comme valeur
(08-D56).

**Q58 — Ce que copie `$( … )`.** ✅ Décidé (08-D83) : 08-D82 copiait « les réglages de `$powerj` » avec une copie non
profonde, alors que `$powerj` désigne un objet, qui serait partagé. Règle : **l'état du shell est copié par valeur**
(répertoire courant, environnement, liaisons des variables, réglages de `$powerj`) ; **les objets de l'utilisateur
sont partagés**. Vaut pour `$( … )` et pour une tâche en arrière-plan (08-D59).

**Q59 — `cd` ou `exit` comme étage d'un pipeline.** ✅ Décidé (08-D84) : `( … )` est le même shell, un simple
regroupement (08-D4) ; `(A | B | C) || D` exécute `D` si le groupe finit en échec. Dans un étage :

- **`cd`** change le répertoire du shell ; les étages déjà lancés ne sont pas touchés : chaque étage a reçu le
  répertoire courant et l'environnement au lancement du pipeline (08-D105) ;
- **`exit n`** arrête tous les étages, comme une erreur bloquante (08-D52), puis termine le shell avec le code `n` ;
- pour qu'un étage n'ait aucun effet sur le shell : `$( … )`.

Bash : chaque étage est un sous-shell, `cd` et `exit` y sont sans effet sur le shell. PowerShell (documenté, non
vérifié ici) : tout tourne dans le même espace, `exit` dans un étage termine le script.

**Q60 — Une commande `export` pour sortir une variable d'un `$( … )` ?** ✅ Décidé (08-D85) : non. Le nom tromperait
(en bash, `export` met une variable dans l'environnement des processus enfants, il ne la fait jamais remonter d'un
sous-shell) ; une porte de sortie casserait la garantie de `$( … )`, et, `&` partageant la même copie, écrirait une
variable du parent à un moment quelconque (ce qu'évite 08-D59). Le besoin est couvert : la sortie comme valeur
(`$version = $(cd build && mvn -q …)`), un objet pour plusieurs valeurs (`$r = $( … ; Map.of("version", $v, "ok", $?.success) )`),
ou `( … )` quand tout doit changer le shell. Pourra venir plus tard, sous un autre nom, si un vrai cas l'exige.

**Q61 — Les étages arrêtés par une erreur bloquante.** ✅ Décidé (08-D86) : 08-D52 donne au pipeline le statut de
l'étage fautif, 08-D76 celui de l'`ERROR` la plus à droite. Dans `ls -r | map { Files.size($_.path) } | ^sort -n`,
`map` plante, powerj arrête `^sort`, qui meurt d'un signal (143, `ERROR` par 08-D73) et deviendrait l'`ERROR` la plus
à droite. Règle : **un étage arrêté par powerj parce qu'un autre étage a levé une erreur bloquante ne compte pas**,
comme un étage arrêté par l'aval (08-D49) ; son statut reste dans `$?.stages`, il ne décide pas de l'issue. Le
pipeline prend le statut de l'étage fautif.

**Q62 — `$?` dans un groupe placé au milieu d'un pipeline.** ✅ Décidé (08-D87) : un groupe partage l'état (08-D4),
donc une instruction terminée dans `(C; D)` changerait le `$?` du shell pendant que les autres étages tournent, contre
08-D47. Règle : **un groupe qui est un étage d'un pipeline à plusieurs étages reçoit sa propre case `$?`**, comme un
bloc (même `ScopedValue`) ; elle démarre au statut du dehors, suit les instructions du groupe, rien n'en sort ; après
la ligne, `$?` est le statut du pipeline. Un groupe seul sur sa ligne partage le `$?` du shell (**simplifié par
08-D92 : tout groupe a sa propre case**, sans cas particulier).

Alternative écartée : faire copier l'état à **tout** groupe et abandonner `$( … )`. Le coût serait faible (un petit
état, des structures immuables partagées), mais une commande ne s'exécute dans un bloc que dans un groupe (§4.12) :
aucune branche de `if` ni aucun essai de `retry` ne pourrait plus changer le shell
(`--then { (cd build && mvn install) }` perdrait son `cd`), ce que 08-D24 a écarté. `( … )` regroupe dans le même
shell, `$( … )` isole.

**Q63 — `$( … )` autour d'une seule expression Java.** ✅ Décidé (08-D88) : **`$(` est toujours un sous-shell**, le `$`
collé à la parenthèse le dit ; la règle de 08-D55 (une seule expression Java → parenthèse Java) ne vaut que pour
`( … )`. Sans cela, `$( $list.add("x") )` n'isolerait rien, alors qu'on écrit `$` pour isoler ; or une expression peut
appeler un bloc qui change le shell (08-D24). Rien n'est perdu : `$( 1 + 2 )` émet `3`, avec l'isolation en plus ; une
parenthèse Java sans isolation s'écrit `( … )`. Pas d'ambiguïté d'analyse : `$(` est un mot à part, powerj ne définit
pas de méthode nommée `$`, et `$name` désigne toujours une variable du shell.

**Q64 — Un groupe après un `|` qui commence par du Java.** ✅ Décidé (08-D89) : `ls | $( $x.size() )` et
`ls | ( $x.size() | B )` passaient 08-D68, alors que le premier étage du groupe, du Java, ne lit pas le flux : il serait
perdu en silence. Règle : **un groupe `( … )` ou un sous-shell `$( … )` placé après un `|` ne peut pas commencer par
une expression Java** (08-D68 appliqué au premier étage du groupe). Message :
`a group after | cannot start with a Java expression: it would not read the pipe; use map { … }`.

**Q65 — Changer l'état du shell dans un bloc d'arrière-plan.** ✅ Décidé (08-D90) : **l'interdiction de 08-D24 est
supprimée** ; c'est l'utilisateur qui choisit, et `$( … )` isole là où il le veut. Tous ces blocs ne tournent pas au
même moment :

| Bloc | Quand il tourne | Changer l'état du shell |
|---|---|---|
| prompt, transient prompt | entre deux lignes | sans risque (comme `PROMPT_COMMAND` en bash, qui tourne dans le shell) |
| titre (01-D17) | en arrière-plan après le prompt, jusqu'à `titleTimeout` : il peut chevaucher la ligne suivante | course possible |
| handlers `job-end` | sur leur propre thread, à n'importe quel moment | course possible |

On documente, comme en 08-D24 : dans le titre et les handlers `job-end`, changer l'état du shell crée une course ; on
écrit alors `$( … )` : `$powerj.title = { p -> $(cd $p.directory; git branch --show-current) }`. Écartées : une
interdiction qui ne vaudrait qu'hors d'un `$( … )` (une règle spéciale), et une copie implicite pour tous ces blocs (un
comportement caché ; un bloc se comporte partout de la même façon).

**Q66 — `exit` dans une tâche en arrière-plan.** ✅ Décidé (08-D91) : **`exit n` dans une copie de l'état termine la
copie**. Dans `(mvn package || exit 3) &`, la tâche finit avec le code 3, sa fin est signalée avec ce code, et le shell
continue. Une seule règle pour `$( … )` (08-D82) et `&` (08-D59). Bash (vérifié) : `(echo tâche; exit 3) &` finit avec
le code 3, le shell continue.

**Q67 — `$?` dans tout groupe.** ✅ Décidé (08-D92) : un groupe utilisé comme valeur (`(ls).size() > 3`) posait le
problème d'un étage : sa dernière instruction changerait `$?` pendant que l'instruction qui le contient n'est pas
finie. **Tout groupe a sa propre case `$?`**, sans cas particulier. Pour un groupe seul sur sa ligne, rien ne change :
dedans, `B` voit le statut de `A` ; après, `$?` vaut le statut du groupe, celui de sa dernière instruction (08-D7).

**Q68 — Un argument qui échoue.** ✅ Décidé (08-D93) : un groupe en argument est évalué avant l'appel (§4.7). **S'il
n'est pas en `SUCCESS`, la commande ne s'exécute pas** ; l'instruction prend le statut de l'argument, que
`exitOnError` et `err` traitent normalement. C'est la règle des redirections (08-D61) : tout est préparé avant de
lancer, rien ne s'exécute si la préparation échoue. Bash lance la commande avec un argument vide
(`rm -r $(find-build-dir)/cache` devient `rm -r /cache`) et `set -e` ne voit pas l'échec : un piège connu. Pour
accepter un argument qui peut échouer : `cmd (find-x || "défaut")`. Trois précisions :

- **différent de l'affectation, et voulu** : `$x = (find-build-dir)` affecte ce qui a été émis, `null` si rien
  (08-D77), alors que `rm -r (find-build-dir)/cache` ne s'exécute pas. Une affectation n'a pas d'effet hors du shell,
  et `$?` dit ce qui s'est passé ; une commande lancée avec un mauvais argument peut faire des dégâts irréversibles ;
- **la cible d'une redirection** calculée par un groupe (`> $(mktemp)`) suit la même règle : rien ne s'exécute, comme
  pour un fichier qui ne s'ouvre pas (08-D61) ;
- **`err` ne se déclenche qu'une fois** : dans `cmd (A)`, l'instruction prend le statut de `A`, et `err` se déclenche
  pour elle si rien ne la teste (08-D119) ; dans `cmd (A) || B`, il ne se déclenche pas.

**Q69 — Comment on écrit une valeur d'enum.** ✅ Décidé (08-D94) : les exemples se contredisaient
(`$powerj.onError = stop`, `onError = SILENT`, `--on-error silent`), et l'enum de `onError` n'avait pas de nom. Deux
enums **nommées et importées par défaut**, comme `Ansi` et `Try` : **`OnError`** (`CONTINUE`, `SILENT`, `STOP`) et
**`Outcome`** (`SUCCESS`, `NO`, `ERROR`, `CANCELLED`). On écrit du Java ordinaire, que la complétion propose :
`$powerj.onError = OnError.SILENT`, `if { $?.outcome == Outcome.NO } --then { … }`. L'option garde un mot en
minuscules, `--on-error silent`, comme les options en ligne de commande (`--color always`) ; sa forme exacte relève de
la feature 20.

### Questions nées de la revue 12

**Q70 — Lire et réécrire le même fichier.** ✅ Décidé (08-D95) : `cat f | collect | … > f` ne marchait pas, puisque
les fichiers sont ouverts, donc `f` vidé, avant le premier étage (08-D61). **Lire un fichier et rediriger le pipe vers
ce même fichier n'est pas supporté**, comme en bash ; on écrit dans un autre fichier. C'est documenté au §4.4.

**Q71 — Un groupe qui échoue dans une expression Java.** ✅ Décidé (08-D96) : dans `(git status).size()`, si `git`
échoue, **l'expression s'arrête là et l'instruction prend le statut du groupe** (`Native`, `Cmdlet` ou `Pipeline`),
comme un argument en échec (08-D93). Le record `Java` reste réservé aux exceptions.

**Q72 — Arrêter un natif en aval.** ✅ Décidé (08-D97) : fermer l'entrée d'un natif en aval est une fin de données :
`… | ^sort` trierait et afficherait un résultat partiel, ce que 08-D52 interdit. **Un natif en amont** est arrêté en
fermant le tube (08-D49) ; **un natif en aval** est arrêté sans que son entrée soit
fermée. Simplifié par 08-D116 : sur une erreur bloquante, un seul geste pour tous les natifs, le signal.

**Q73 — Les opérateurs dans une expression Java.** ✅ Décidé (08-D98) : rien ne disait si `$x > 3` est une comparaison
ou une redirection vers le fichier `3`, ni si `$a && $b` est un ET Java ou deux instructions. Le cas grave :
`where { $a > 3 && $b < 5 }`, où un `&&` du shell ferait réussir `$a > 3` quelle que soit sa valeur (08-D1), et seul
`$b < 5` déciderait, en silence. Règle : **une expression Java s'étend jusqu'au prochain `|`, `;`, `&` seul, saut de
ligne, ou jusqu'à la fin de son groupe ; dedans, `&&`, `||`, `<`, `>` et `>>` sont ceux de Java.** Conséquences :

- `$x > 3` et `{ $_.size > 3 }` sont des comparaisons ;
- `Files.exists(p) || mkdir build` est une erreur de syntaxe, dont le message propose `if { … } || mkdir build` : le
  piège de 08-D1 disparaît ; de même `($ok && mvn package)` (08-D55) ;
- pour rediriger ou enchaîner une valeur Java : `$( $x ) > f`, `$( $x.save() ) && echo ok` ;
- un `|` ou un `&` seul reste celui du shell ; le OU et le ET bit à bit de Java s'écrivent entre parenthèses
  (`($a | $b)`, 08-D55) ;
- 08-D5 et 08-D55 restent cohérents : `$x = ($a && $b)` est un booléen, `$x = (A && B)` les deux sorties.

La grammaire en tiendra compte.

**Q74 — Un bloc mixte comme condition.** ✅ Décidé (08-D99) : **un bloc utilisé comme condition vaut sa dernière
instruction exécutée** : une expression Java donne sa valeur ; une commande ou un groupe donne son issue (08-D27,
08-D34). Les instructions d'avant s'exécutent normalement. `{ (cmd) && $y }` : `cmd` en `NO` donne `FALSE`, en `ERROR`
donne `ERROR`, sinon la valeur de `$y`. Un bloc Java exécuté par `run` émet sa valeur : `--then { "ok" }` affiche `ok`.

**Q75 — Le statut d'un lancement en arrière-plan.** ✅ Décidé (08-D100) : `Background(int job, long pid)` ne convenait
ni à une cmdlet ou un groupe (pas de pid) ni à un pipeline (plusieurs). **`Background(Job job)`**, le `Job` portant le
numéro et les pid (03-D5). `commande-absente &` fait comme bash (vérifié) : le lancement réussit, puis la tâche finit
avec 127, et sa fin est signalée.

**Q76 — `err` et les blocs.** ✅ Décidé (08-D101) : 08-D65 s'étend aux blocs. `err` se déclenche une fois, là où
l'erreur se produit, sauf si l'instruction est testée. **Les essais de `retry` sont testés** : seul l'échec final de
`retry`, son propre `ERROR`, déclenche `err`. **Une erreur dans une branche de `if`** déclenche `err` dans la branche ;
`if`, qui l'adopte, ne le redéclenche pas : c'est une propagation, comme pour un groupe. Simplifié par 08-D119 (Q93) :
`err` attend que l'erreur ait fini de remonter, donc `if { c } --then { (X) } || B` ne le déclenche pas.

**Q77 — Passer un paramètre de lambda à une commande.** ✅ Décidé (08-D110). Le problème : dans
`{ p -> $(cd $p.directory; …) }`, `$p` désignait une variable du shell, et `p.directory` dans un mot de commande est un
simple texte. **`$nom` désigne le paramètre ou la variable locale du bloc, sinon la variable du shell.** Dans le Java du
bloc, `p` et `$p` sont équivalents ; dans un mot de commande, seul `$p` est une variable, comme `$_`. Un nom introuvable
aux deux endroits est une erreur (08-D103).

L'esquisse du §6.3 suit aussi la revue 12 (08-D102) : `Pipeline(List<Stage> stages, boolean pipefail)`, où chaque
`Stage` porte son statut et la façon dont il s'est arrêté (`NONE`, `BY_DOWNSTREAM`, `BY_OTHER_STAGE_ERROR`) ;
`stoppedByDownstream` sort de `Native`. Sans cela, l'issue d'un pipeline ne se calculait pas.

**Q78 — Variable non définie.** ✅ Décidé (08-D103) : **lire une variable qui n'existe pas est une erreur de powerj**,
comme un nom Java introuvable (08-D81) : `variable not defined: $confg`, `ERROR`, code 2, aucune branche dans une
condition ; `Try.orElse` ne l'attrape pas. Une faute de frappe ne devient jamais une valeur (`null`). Le moyen de
tester qu'une variable existe relève de la feature des variables.

**Q79 — Étage terminé après l'aval.** ✅ Décidé (08-D104) : on garde 08-D49 et on documente ses limites (§Q5) : un
étage qui ferme sa sortie puis échoue, et `false | true`, dont le résultat dépend de l'ordre de fin.

**Q80 — Répertoire courant des étages.** ✅ Décidé (08-D105) : **chaque étage reçoit le répertoire courant et
l'environnement, lus une fois au lancement du pipeline** ; un `cd` dans un étage change le shell pour les instructions
suivantes, sans toucher les étages déjà lancés. Rien d'autre n'est copié : les variables restent partagées, ce n'est
pas l'isolation de `$( … )`. Un natif les reçoit déjà ainsi au lancement.

**Q81 — Ignorer un échec sans rien émettre.** ✅ Décidé (08-D106) : `cmd || true` affichait `true`, et
`(^grep motif f || "") | count` donnait 1. **`void` est une cmdlet** qui lit son entrée s'il y en a une, n'émet rien
et réussit (comme `Out-Null` en PowerShell, documenté) :

| Écriture | Ce que ça fait |
|---|---|
| `cat $f \| grep "foo" \| void` | la sortie est jetée ; un échec de `grep` compte toujours (`pipefail`) |
| `cat $f \| grep "foo" \|\| void` | si le pipeline échoue, `void` s'exécute sans entrée et réussit : l'échec est ignoré |
| `(^grep motif f \|\| void) \| count` | `0` sans correspondance ; sans les parenthèses, `\| count` s'attacherait à `void` (08-D43) |

- `| void` jette la sortie, pas l'échec : c'est le fonctionnement normal d'un étage, rappelé dans la documentation ;
- en fin de ligne, `> void` et `| void` font la même chose ; **`> void` est préférable** (le moteur jette la sortie
  d'un natif sans la lire, 08-D36), ce que la documentation dit ; `| void` reste une cmdlet ordinaire, sans cas
  particulier dans le moteur ;
- après `>`, `void` est une cible de redirection ; en position de commande, la cmdlet ; jamais du Java (`void` seul
  n'est pas une expression Java, 08-D98) ; la cmdlet refuse les arguments ;
- `null` est une valeur : une expression qui vaut `null` émet `null` ; un appel de méthode `void` n'émet rien ;
- le repli masque aussi le code 2 : limite documentée, comme `|| true` en bash.

**Q82 — Les codes hors des plages prévues, dans une condition.** ✅ Décidé (08-D107) : un natif peut rendre 128
(`git`, erreur fatale) ou 255 (`ssh`, connexion impossible) sans signal, et sous Windows des codes très grands ou
négatifs (`0xC0000005`). **Dans une condition, seul un code de 1 à 125 donne `NO` ; tout autre code non nul (126 et
plus, négatif) donne `ERROR`**, sauf l'annulation (130, 08-D34). Quand la condition de `if` est en erreur, le code de
`if` est 2 (§4.13) ; le statut de la condition (par exemple 127) est gardé dans l'erreur.

**Q83 — Un natif qui gère lui-même Ctrl+C.** ✅ Décidé (08-D108) : comme bash. **Un natif tué par Ctrl+C donne
`CANCELLED`** (08-D63) ; **un natif qui intercepte Ctrl+C et se termine normalement voit son code compter**, comme
n'importe quel code de sortie, et la ligne n'est pas annulée, sauf s'il rend 130 (précisé par 08-D120). Sans cela, quitter un programme interactif (REPL Python,
`less`) par Ctrl+C annulerait toute la ligne. À reporter dans la fiche 03.

**Q84 — L'entrée standard et `<`.** ✅ Décidé (08-D109) :

- **un natif hors d'un pipe lit l'entrée standard du shell** (le terminal au prompt, l'entrée du processus powerj dans
  un script) ; une cmdlet n'a rien à lire, sauf avec `< stdin` (corrigé par 08-D117, Q91) : dans `A | B || C`, `C` lit cette entrée si c'est un natif. Piège documenté, comme en bash (vérifié) : quand
  le script arrive lui-même par l'entrée standard (`générateur | powerj`), une commande qui la lit (natif, ou cmdlet avec `< stdin`) mange les lignes
  suivantes du script ; on écrit `cmd < void` ;
- **une tâche `&` a une entrée vide**, partout, comme bash dans un script (vérifié : `/dev/null`). Au prompt, bash
  suspend une tâche qui lit le terminal (SIGTTIN, contrôle des tâches) ; Java ne permet ni groupe de processus ni
  passage du terminal à un groupe. Un contrôle des tâches relèverait de la feature 39 ;
- **`<` est accepté sur le premier étage seulement** : `sort < f` lit `f`. Une cmdlet reçoit une `String` par ligne,
  décodée comme la sortie d'un natif (feature 36) ; un natif reçoit les octets du fichier tels quels (frontière
  natif/natif, §6.4). **`< void`** donne 0 `String` à une cmdlet et une entrée vide à un natif. `<` sur un autre étage
  est une erreur de syntaxe (`< is only allowed on the first stage`) ; le fichier est ouvert avant le lancement
  (08-D61) ; dans une expression Java, `<` reste la comparaison (08-D98). La grammaire en tiendra compte.

**Q85 — Un bloc valeur à plusieurs instructions.** ✅ Décidé (08-D111) : 08-D99 ne parlait que des conditions. **La
dernière instruction exécutée d'un bloc valeur donne sa valeur et son statut** ; la sortie des commandes précédentes
s'affiche à l'écran (08-D33). `map { $n = $_.size; $n * 2 }` émet `$n * 2`. Un bloc exécuté par `run` ne change pas : tout
ce qu'il émet sort, comme pour un groupe.

**Q86 — `pipefail` à `false` et un dernier étage arrêté.** ✅ Décidé (08-D112) : « le dernier étage décide » (08-D76) ne
disait rien quand ce dernier étage est arrêté par l'erreur bloquante d'un autre (08-D86). **L'étage le plus à droite qui
n'a pas été arrêté décide** : dans `A | B`, si `A` lève une erreur bloquante, `B` est arrêté et le pipeline a le statut de
`A`. `Stop.NONE` (08-D102) suffit à le calculer.

**Q87 — La préparation d'un pipeline.** ✅ Décidé (08-D113) : **un pipeline se prépare en entier avant de lancer un étage** :
chercher les commandes de tous les étages, évaluer leurs arguments et leurs cibles de gauche à droite, ouvrir les
fichiers. Si la préparation échoue, aucun étage ne démarre et l'instruction prend le statut de ce qui a échoué. Dans
`A | absente`, `A` ne démarre pas : `ERROR`, code 127 (bash lance `A`). Dans `absente > f`, `f` n'est pas vidé. Avec `&`, la
préparation a lieu dans la tâche : `absente &` réussit au lancement (08-D100).

**Q88 — Ce qu'émet une affectation.** ✅ Décidé (08-D114) : **rien**. `($x = A) | count` donne `0`, et `$x = A && B`
n'affiche que la sortie de `B`.

**Q89 — Un flux a un seul lecteur.** ✅ Décidé (08-D115) : 08-D57 listait `&&`, `||` et `;`, et oubliait `&`, le saut de ligne
et l'affectation. **Un groupe ou un sous-shell qui reçoit un pipe, ou `< f`, contient exactement un pipeline, qui commence
par une commande.** Tout le reste est une erreur de syntaxe. `(A && B) < f` est donc refusé comme `X | (A && B)`.

**Q90 — Arrêter les natifs après une erreur bloquante.** ✅ Décidé (08-D116) : 08-D97 donnait deux gestes, fermer le tube en
amont et le signal en aval. **Un seul geste pour tous les étages : le signal, entrée laissée ouverte, puis l'arrêt forcé
après `$powerj.killGracePeriod`.** L'arrêt par l'aval (08-D49) ne change pas : on ferme le tube. À l'implémentation, le
signal passe par `process.toHandle().destroy()` : `Process.destroy()` ferme aussi l'entrée du processus (vérifié sous
Linux), et un natif qui ignore SIGTERM verrait alors une fin de données.

**Q91 — Ce que lit une cmdlet hors d'un pipe.** ✅ Décidé (08-D117) : selon 08-D109, une commande hors d'un pipe lit
l'entrée du shell ; `void` lit toute son entrée (08-D106) ; `A || void` aurait donc attendu le clavier. **Une cmdlet lit le
pipe ou ce qui suit `<`, jamais le clavier ; sinon elle n'a rien à lire.** Un natif lit l'entrée du shell, puisqu'il peut
être interactif (`python`, `ssh`). **`< stdin` donne l'entrée du shell à une cmdlet**, une `String` par ligne, jusqu'à la fin
des données (Ctrl+D au clavier) :

| Écriture | Ce qui est lu |
|---|---|
| `sort`, `A \|\| void` | rien : la cmdlet se termine tout de suite |
| `^sort` | l'entrée du shell |
| `sort < stdin` | l'entrée du shell, ligne par ligne |
| `cat data \| powerj -c "sort < stdin"` | `data` |
| `^sort &`, `sort < stdin &` | rien : l'entrée d'une tâche est vide (08-D109) |

Après `<`, `stdin` est un mot réservé, comme `void` ; `./stdin` désigne un fichier de ce nom. Écartés : une option
`--no-input` (un oubli bloquerait la ligne, et `< void` le fait déjà) ; une cmdlet `stdin` (`stdin | sort` ferait doublon).

**Q92 — Plusieurs redirections sur un étage.** ✅ Décidé (08-D118) : **elles se cumulent, et leur ordre ne compte pas.**
`A > f1 > f2` écrit dans les deux fichiers ; `A 2>&1 > f` et `A > f 2>&1` mettent tous deux la sortie et les erreurs dans `f`
(écart avec bash, où l'ordre compte). C'est la suite de 08-D11 : une redirection est une copie.

**Q93 — `err` et les erreurs testées.** ✅ Décidé (08-D119), simplifie 08-D65 et 08-D101 : **une erreur remonte jusqu'à ce que
quelque chose la teste.** Quand une instruction finit en `ERROR`, le premier cas qui s'applique :

1. **testée** : un `&&` ou un `||` la suit, ou la cmdlet qui a lancé le bloc traite son statut. Rien d'autre ne se passe ;
2. **transmise** : elle est la dernière du groupe ou du bloc, ou `exitOnError` vaut `true` et l'arrête là. Le groupe ou le
   bloc prend son statut, et on recommence au niveau au-dessus ;
3. **non testée** : `err` se déclenche, une fois ; puis la ligne continue, ou s'arrête si `exitOnError` vaut `true`.

`(ok; X) || B` et `if { c } --then { (X) } || B` ne déclenchent donc plus `err`.

**Q94 — Un natif qui rend 130 après Ctrl+C.** ✅ Décidé (08-D120), précise 08-D108 : une JVM arrêtée par Ctrl+C n'est pas
tuée par le signal, elle se termine elle-même avec le code 130 (vérifié sous Linux) : `mvn install || "échec"` aurait affiché
`échec`. **Après un Ctrl+C, un natif est annulé s'il rend 130, qu'il ait été tué ou non** ; tout autre code compte
normalement. Sous Windows, le code d'un programme arrêté par Ctrl+C est `0xC000013A` (à vérifier, fiche 03).

### Revue 12 — où on en est

Corrigé sans nouvelle décision : A2 (`^grep` pour le natif), A3 (exemple de `$?` local), A4 (exemple de Q20), A6
(formulation de 08-D81), B1 (`100 / $i`), B3 (règle du §6.2), B4 (`destroyForcibly`), B6 (limite de l'aiguillage de
`System.err`). C9, C10 et C11 sont réglés par 08-D113, 08-D114, 08-D115 et 08-D118. En attente :

- **C12** (`$errors` remplacé par `$?.errors`) : proposition faite, pas encore validée.
- **D1 à D10** (forme et coquilles) : pas encore validés.

## 8. Journal des décisions

| # | Question | Décision | Date |
|---|---|---|---|
| 08-D1 | Q2 | **La valeur d'une expression ne décide jamais du succès** (règle d'or) : `Files.exists(p) \|\| mkdir build` ne crée jamais le dossier (depuis 08-D98 : erreur de syntaxe, le `\|\|` d'une expression Java est celui de Java). Pas de structure de contrôle (D-05) : une **commande** transforme une condition Java en succès ou échec, `if { Files.exists(p) } \|\| mkdir build` (nom : `if`, 08-D19 ; cmdlet intégrée, 08-D23). | 2026-12-19 |
| 08-D2 | Q7 | **`$?` contient le statut d'exécution** (un objet), et `$?.success` le booléen : `$powerj.prompt` écrit `$?.success ? "" : "✗ "`. | 2026-12-19 |
| 08-D3 | Q8 | **Le statut est conçu pour qu'aucun état incohérent ne soit possible.** Il garde la liste des erreurs d'une cmdlet, et couvre aussi les commandes internes et l'affectation. | 2026-12-19 |
| 08-D4 | Q10 | **Un groupe `( … )` partage l'état du shell** : un `cd` dans un groupe change le répertoire courant du shell. Seul le sous-shell `$( … )` travaille sur une copie (et une tâche en arrière-plan, 08-D59 ; copie non profonde, 08-D83). | 2026-12-19 |
| 08-D5 | Q16 | **`$x = A && B` affecte la sortie de `A`, puis exécute `B`** ; `$x = (A && B)` affecte la sortie de `A` et celle de `B`. (PowerShell 7 affecte toute la chaîne.) | 2026-12-19 |
| 08-D6 | Q15 | **`&` porte sur le pipeline qui le précède** : `A && B &` met `B` seul en arrière-plan ; `(A && B) &` met tout le groupe en arrière-plan. (Bash et PowerShell mettent toute la chaîne.) Suite : Q23, réglée par 08-D59 ; confirmé par 08-D46. | 2026-12-19 |
| 08-D7 | Q6 | **Quand `B` ne s'exécute pas, `$?` est le statut de `A`** : `A(✗) && B` et `A(✓) \|\| B`. **Un groupe a le statut de sa dernière instruction exécutée** : `(A && B \| C)` réussit si `A` et `B \| C` réussissent. | 2026-12-19 |
| 08-D8 | Q3 | **Le traitement par défaut des erreurs non bloquantes se règle** : une propriété de `$powerj`, affectée dans le profil ou en direct (nom : Q25 ; précisé par 08-D18 ; réglé par 08-D39 : `$powerj.onError`). | 2026-12-19 |
| 08-D9 | Q12 | **Un repli ne reçoit jamais d'objet du pipe** : dans `A \| (B \|\| C)`, seul `B` lit le flux produit par `A` ; `C` s'exécute si `B` échoue (Q12 réglée par 08-D57 : cette forme est refusée ; la règle vaut pour la réécriture `(X \| B \|\| C) \| Y`). | 2026-12-19 |
| 08-D10 | Q8 | **Une affectation qui réussit n'a pas de statut propre** : `$?` est le statut de sa valeur. | 2026-12-19 |
| 08-D11 | Q17b | **Une redirection est transparente.** `> f` après un étage écrit dans `f`, sans transformation, ce que l'étage produit (la forme affichée des objets, les octets bruts d'un natif), et l'étage suivant reçoit exactement ce qu'il recevrait sans elle : `ls > out.txt \| grep src --property path`, `maCommande > out.txt \| grep "test"`. Pas d'exception pour les natifs, dont les objets sont les lignes lues sur la sortie. En fin de pipeline, le fichier remplace la console. | 2026-12-20 |
| 08-D12 | Q27 | **Un réglage `$powerj.pipefail`**, affecté dans le profil ou en direct (précisé par 08-D18) : à `false`, le code d'un pipeline est celui de sa commande la plus à droite ; à `true`, celui de la commande en erreur la plus à droite. Valeur par défaut et portée dans les scripts : Q27a, Q27b, réglées par 08-D38 (`true`) et 08-D17. | 2026-12-20 |
| 08-D13 | Q30a | **Sur une `Map`, `$m.nom` lit toujours la clé `"nom"`** : la clé l'emporte sur les getters, comme en PowerShell ; les méthodes restent joignables avec parenthèses (`$_.isEmpty()`). À reporter dans la feature 22. | 2026-12-20 |
| 08-D14 | Q30b | **Une clé absente donne `null`.** Une option pour un autre comportement : Q34. À reporter dans la feature 22. | 2026-12-20 |
| 08-D15 | Q30c | **Une clé qu'on ne peut pas écrire après un point se lit par l'indexation** : `$_["first-name"]`, `$_["date de naissance"]`, `$_[2024]` (pas de `$_."first-name"`). À reporter dans la feature 22. | 2026-12-20 |
| 08-D16 | Q34 | **Pas d'option pour le comportement d'une clé absente en v2** : elle donne toujours `null`. Un mode strict, posé par la session ou le script, pourra venir plus tard. | 2026-12-20 |
| 08-D17 | Q33, Q27b | **Comme bash, une exécution non interactive (`powerj -c`, `powerj script.pj`) ne lit aucun fichier qui change le sens ou le déroulement d'une ligne** : `$powerj.pipefail`, `$powerj.onError` et l'arrêt à la première erreur (`$powerj.exitOnError`, 08-D39) partent de leur valeur par défaut, et le script les règle dans son en-tête. `source` exécute dans la session et voit ses valeurs. Où l'utilisateur interactif les règle : Q35. | 2026-12-20 |
| 08-D18 | Q35 | **Les clés de sens (`pipefail`, `onError`, arrêt à la première erreur, nommé `exitOnError` par 08-D39) ne sont pas des clés de `config.properties`** : ce sont des propriétés de `$powerj`. L'utilisateur interactif les affecte dans `profile.pj` (`$powerj.pipefail = false`), exécuté seulement en interactif (07-D4), comme un `set -o pipefail` dans `.bashrc`. `config.properties` ne garde que ce qu'il faut connaître avant le profil (`profile.hintDelay`, et ce que la feature 65 ajoutera) et se lit dans tous les modes. | 2026-12-20 |
| 08-D19 | Q28, Q2a | **La commande s'appelle `if` (une cmdlet intégrée, 08-D23) : `if { condition } [--then { … }] [--else { … }]`** (condition aussi par `--condition` / `-c`). Les branches sont des **blocs**, qui peuvent contenir un groupe (`--then { (cd build && mvn clean install) }`) ; un groupe en argument reste une valeur, évaluée avant l'appel. Statut : celui de la branche exécutée, ou celui de la condition si aucune ne l'est. Sortie : celle de la branche, qui passe dans le pipe. `if` est la **seule** commande de contrôle : pas de boucle (D-05). | 2026-12-20 |
| 08-D20 | Q2b | **On documente que `(if { c } && B) \|\| C` n'est pas un si/alors/sinon** : `C` s'exécute aussi quand `B` échoue (piège SC2015 de bash) ; le si/alors/sinon s'écrit avec `--then` et `--else` (§6.2). | 2026-12-20 |
| 08-D21 | Q36a-c | **Pas de module `controles` ni de `while` dans le cœur en v2.** `if` reste fourni d'office (le modèle de succès en dépend ; cmdlet intégrée, 08-D23). On compte ou parcourt avec un flux Java et le pipeline (`IntStream.range(0, 10) \| map { … }`) ; on attend ou réessaie avec une cmdlet `retry` (`--timeout`, `--interval`), à spécifier dans la fiche des cmdlets. L'API d'extension permet à une cmdlet d'appeler un bloc plusieurs fois (feature 64) ; le cœur n'offre pas de `break`. | 2026-12-20 |
| 08-D22 | Q7b | **`$last` et `$exit` sont supprimés**, sans équivalent dans `$?` : le record `Native` du statut garde seulement ce que le succès demande (commande, code, arrêt par l'aval), ni pid, ni arguments, ni durée. Le bloc du prompt lit le statut et la durée de la **dernière ligne** dans son `PromptContext` (`p.status`, `p.duration`), à reporter dans la fiche 01. | 2026-12-20 |
| 08-D23 | Q36a | **`if` est une cmdlet intégrée**, fournie d'office et toujours chargée (comme `ls`, `where`), pas une commande interne ni une cmdlet d'un module optionnel. Elle n'utilise que l'API publique : statut d'un appel de bloc (Q40), blocs qui changent l'état du shell (Q39). | 2026-12-20 |
| 08-D24 | Q39 | **Un bloc peut changer l'état du shell comme un groupe** (variables, répertoire courant, environnement) : c'est un morceau de ligne différé. `{ $i = $i + 1 }` est permis directement, comme `{ ($i = $i + 1) }`. Chaque écriture d'une variable est atomique ; quand plusieurs étages d'un pipeline écrivent la même variable, le résultat n'est pas défini, et c'est documenté (`AtomicInteger` pour un compteur partagé). ~~Dans un bloc exécuté en arrière-plan (titre, prompt, transient prompt, handlers `job-end`), une affectation ou un `cd` est une erreur.~~ Remplacé par 08-D90 : permis, la course est documentée. L'aperçu s'arrête sur une affectation, vérifiée à l'appel (FR-66). À reporter dans la feature 22. | 2026-12-20 |
| 08-D25 | Q40a | (complété par 08-D74 : un troisième mode, tester, pour les conditions) **Deux modes d'exécution d'un bloc** : évaluer (valeur + statut : `map`, `where`, condition de `if` ; la sortie d'une commande qu'il exécute s'affiche, 08-D33) et exécuter à la place de la cmdlet (sortie au fil de l'eau, un natif en fin de ligne garde le terminal, statut : branches de `if`, `retry`, handlers). À reporter dans la feature 64. | 2026-12-23 |
| 08-D26 | Q40b | (précisé par 08-D74 : vaut pour un bloc valeur, `evaluate` ; dans `where`, un bloc est une condition) **Un bloc qui échoue dans `map` ou `where`** (exception, ou natif en échec dans un groupe) est une erreur non bloquante pour cet objet. | 2026-12-23 |
| 08-D27 | Q40d | (réalisé par `ScriptBlock.test`, 08-D74) **Un bloc réduit à un seul groupe, utilisé comme condition, vaut le succès du groupe** : `if { (^grep -q TODO f) }`, `where { (^grep -q TODO $_.path) }`. | 2026-12-23 |
| 08-D28 | Q41 | **Pas d'option `--else-on-crash` sur `if`.** Le repli d'une condition qui plante s'écrit dans la condition : en Java ordinaire, ou avec **`Try.orElse(bloc, valeurDeRepli)`**, méthode d'une classe `Try` importée par défaut (comme `Ansi`), qui rend la valeur de repli si le bloc lève une exception. Une annulation (Ctrl+C) n'est jamais attrapée ; l'exception attrapée n'est ni affichée ni comptée comme une erreur. Utilisable partout où il y a une expression. À reporter dans la feature 22. | 2026-12-23 |
| 08-D29 | Q40c | **Une cmdlet peut échouer en silence (`fail()`) et adopter le statut d'un bloc qu'elle a exécuté (`adopt`, `BlockRun` opaque fabriqué par le moteur).** Une condition de `if` qui plante (exception, valeur qui n'est pas un `boolean`) est une erreur bloquante, affichée, code 2, et aucune branche ne s'exécute, `--else` compris. À reporter dans la feature 64. | 2026-12-23 |
| 08-D30 | Q38 | **La cmdlet `range` est remplacée** : les positions par `skip n` et `first n` (`… \| skip 4 \| first 3`, comme `Stream.skip` / `Stream.limit`, sans question d'origine des index) ; les conditions par une cmdlet **`section --from { … } --to { … }`** (motif de plage de `sed` et `awk`), avec `--exclude` et `--repeat`. Plus de bornes qui changent de sens selon leur type. À reporter dans la fiche 50. | 2026-12-23 |
| 08-D31 | Q37 | **Trois issues nommées dans `$?`** : `$?.outcome` vaut `SUCCESS` (code 0), `NO` (« non », code 1, de 1 à 125) ou `ERROR` (code 2 ou plus ; précisé par 08-D73 : un natif hors condition est `ERROR` pour tout code non nul). `&&`, `\|\|` et `$?.success` voient un échec pour `NO` et `ERROR` ; seul `ERROR` affiche un message et déclenche l'arrêt à la première erreur, les handlers `err` et `onError` (si l'instruction n'est pas testée). Les mécanismes regardent l'issue, jamais le code. Pas de code négatif. | 2026-12-23 |
| 08-D32 | Q37 | **Une cmdlet rend un `CmdletResult`** (nom fixé par 08-D66 ; `Success`, `No(code)`, `Error(message, code)`), où une combinaison incohérente ne peut pas s'écrire : `Success` n'a pas de code, `No` et `Error` ont un code de 1 à 125 (2 à 125 pour `Error`), `Error` exige un message ; 126 à 255 sont réservés au shell. En pratique : erreur signalée → `Error` ; `context.fail()` → `No` ; `context.adopt(run)`. À reporter dans la feature 64. | 2026-12-23 |
| 08-D33 | Q40d | **Une commande utilisée comme condition (`{ ( … ) }`) s'exécute avec sa sortie affichée à l'écran**, comme en bash ; sa sortie n'est ni collectée ni envoyée dans le pipe. | 2026-12-23 |
| 08-D34 | Q37 | **Code d'une commande native utilisée comme condition** : 0 → succès (`--then`) ; 1 à 125 → « non » (`--else`, aucun message de powerj) ; 126, 127 et un arrêt par signal autre que Ctrl+C → erreur affichée, aucune branche (généralisé par 08-D107 : tout code hors de 0 à 125, sauf 130) ; 130 → annulation. Dans une branche, `$?` est le statut de la condition. | 2026-12-23 |
| 08-D35 | Q42 | **Pas d'option `--no-output` sur `if`.** La sortie d'une commande utilisée comme condition se masque avec l'option de silence de la commande (`grep -q`, `mvn -q`) ou avec une redirection dans le groupe (`{ (mvn clean install > void) }`). | 2026-12-24 |
| 08-D36 | Q43 | **`void` est une cible de redirection qui jette la sortie**, sur tous les systèmes : `> void`, `>> void`, `2> void`, `> void 2>&1`. Puits (§4.17) : `ProcessBuilder.Redirect.DISCARD` quand la sortie d'un natif ne va nulle part ailleurs (le système jette les octets, powerj ne les lit pas) ; `OutputStream.nullOutputStream()` quand powerj lit le flux de toute façon et que `void` n'en reçoit qu'une copie (`mvn clean install > void \| grep ERROR`, octets d'une cmdlet) ; les objets d'une cmdlet sont ignorés avant mise en forme. `./void` désigne un fichier nommé `void` ; `/dev/null` reste un chemin ordinaire, sans traduction. La redirection ne change pas le statut. À reporter avec les redirections. | 2026-12-24 |
| 08-D37 | Q43 | **Une redirection avant un `\|` est un `tee`, `void` compris** (08-D11 sans exception) : l'étage suivant reçoit toujours toute la sortie. `mvn clean install > alllogs.txt \| grep ERROR` garde le journal complet ; `> void \|` est permis, sans effet, sans refus ni avertissement. À documenter comme piège pour les utilisateurs de bash (où `> /dev/null \|` ne transmet rien). | 2026-12-27 |
| 08-D38 | Q27a | **`$powerj.pipefail` vaut `true` par défaut** : un pipeline échoue si l'un de ses étages échoue (hors étage arrêté par l'aval, Q5) ; son code est celui de la commande en erreur la plus à droite. Bash et zsh valent `false` par défaut : un utilisateur qui veut leur comportement écrit `$powerj.pipefail = false` (profil ou en-tête de script). | 2026-12-27 |
| 08-D39 | Q31, Q25 | **Deux réglages** : `$powerj.onError` (enum `CONTINUE`, `SILENT`, `STOP` ; défaut `CONTINUE` ; `--on-error` l'emporte ; lu au démarrage de chaque commande) décide à chaque erreur non bloquante d'une cmdlet ; `$powerj.exitOnError` (`boolean`, défaut `false`) décide à la fin de chaque instruction. `SILENT` : erreur non affichée, gardée dans `$?.errors`, l'instruction n'échoue pas à cause d'elle. `STOP` : la première erreur non bloquante devient bloquante. `onError` est sans effet sur les natifs et les expressions Java. La décision appartient au moteur : une cmdlet signale (`context.error`, exception, `fail()`), elle ne lit aucun des deux réglages. | 2026-12-28 |
| 08-D40 | Q31 | **Une instruction en `ERROR` qui n'est pas testée arrête la ligne qui la contient** (si `exitOnError` vaut `true`). Est testé l'opérande de gauche d'un `&&` ou d'un `\|\|` ; le dernier opérande ne l'est pas. Une ligne de groupe arrêtée met le groupe en `ERROR`, et la règle s'applique au niveau au-dessus : l'erreur remonte jusqu'au premier `&&` ou `\|\|` qui la teste, ou jusqu'au sommet. `NO` n'arrête jamais rien. Un étage n'est pas jugé seul : seul le pipeline entier l'est, à sa fin. | 2026-12-28 |
| 08-D41 | Q31 | **Le bord d'un bloc arrête la remontée d'une erreur, comme un groupe testé** : la cmdlet qui exécute le bloc récupère son statut et décide (`adopt`, `fail()`, `context.error(…)`, ou l'ignorer), selon sa fiche. Ignorer un statut ne cache pas ce qui a été affiché ; une cmdlet ne peut pas ignorer Ctrl+C. Dans le code Java d'un bloc, seules les règles de Java s'appliquent. | 2026-12-28 |
| 08-D42 | Q31 | **Au prompt, `exitOnError` arrête la ligne, jamais le shell.** Un script arrêté rend le code de l'instruction qui l'a arrêté ; `cmd \|\| void` ignore une ligne (08-D106) ; les handlers `err` s'exécutent avant l'arrêt ; une tâche en arrière-plan (`&`) et les blocs d'arrière-plan (prompt, titre, handlers de fin de tâche) ne déclenchent jamais l'arrêt ; Ctrl+C ne dépend pas d'`exitOnError` (précisé par 08-D63 : un handler `int` peut faire continuer un script). | 2026-12-28 |
| 08-D43 | Q1 | **Priorité, du plus fort au plus faible** : `( … )`, `\|` (et redirections), affectation, `&&` = `\|\|` (de gauche à droite), `;` = `&` = retour à la ligne ; `&` met en arrière-plan l'instruction (le pipeline) qui le précède et termine la chaîne comme `;` (08-D6, précisé revue 11 : `A && B &` met `B` seul en arrière-plan). Ainsi `$a = A \|\| B && C` se lit `(($a = A) \|\| B) && C` (08-D5). Un connecteur sans instruction devant lui est refusé (`&& echo a`) ; un `;` en trop est ignoré (`echo a;; echo b`). | 2026-12-28 |
| 08-D44 | Q18 | **Pas d'opérateur ni de cmdlet de négation en v2**, ni `--not` sur `if`. La négation s'écrit avec le `!` de Java (`if { !Files.exists(p) }`) ou avec `--else` seul pour une commande (`if { (^grep -q TODO f) } --else { … }`). On documente que `\|\|` n'est pas une négation (il réagit aussi à `ERROR`). Une cmdlet `not` future inverserait `SUCCESS` et `NO` et laisserait `ERROR` intact. | 2026-12-28 |
| 08-D45 | Q26 | **Un fichier ou `-c` est analysé en entier avant d'exécuter** : une erreur de syntaxe n'exécute rien, affiche sa position et rend le code 2. Stdin est lu instruction par instruction. L'analyse ne vérifie que la structure, positions interdites comprises (08-D57, 08-D68, 08-D89) (pas les commandes inconnues, les options ni les types Java) et ne dépend jamais de l'état à l'exécution. Une erreur de syntaxe dans `profile.pj` l'empêche de s'exécuter, sans empêcher le shell de s'ouvrir. `powerj --check script.pj` analyse sans exécuter. À reporter dans la feature 09. | 2026-12-28 |
| 08-D46 | Q6 | **Le tableau du §5.2 est validé**, mis à jour avec 08-D31, 08-D39 et 08-D45. **08-D6 est gardé** contre la lecture que suggérait 08-D43 : `&` met en arrière-plan l'instruction (le pipeline) qui le précède, et termine la chaîne comme `;` ; `A && B &` lance `A` au premier plan puis `B` en arrière-plan ; `(A && B) &` met toute la chaîne en arrière-plan. Le message d'aide de `&` signale l'écart avec bash. | 2026-12-28 |
| 08-D47 | Q20 | **`$?` est le statut de la dernière instruction terminée** (comme bash) : figé au statut de l'instruction précédente dans un pipeline ; statut de l'opérande de gauche après `&&` ou `\|\|` ; statut de la condition dans une branche de `if`. **Dans un bloc, `$?` est local** : il démarre au statut du dehors et suit les groupes exécutés dans ce bloc, sans rien rendre visible au dehors (réalisation : `ScopedValue`, une case par exécution de bloc). L'esquisse du §6.3 reçoit `outcome()` (08-D31). | 2026-12-28 |
| 08-D48 | Q32 | **Toute instruction a un code entier, calculé à partir de son statut** (jamais stocké) : 0 succès ; natif, son code (0 s'il a été arrêté par l'aval) ; `NO` 1 (ou `n` avec `fail(n)`) ; `ERROR` 2 (ou le code de `Error`) ; pipeline selon `pipefail` ; `Started` 0 (renommé `Background`, 08-D69) ; `Cancelled` 130 ; erreur de syntaxe 2. **Code de sortie d'un script ou de `powerj -c`** : celui de sa dernière instruction exécutée, `n` avec `exit n`, celui de l'instruction fautive s'il est arrêté par `exitOnError`, 2 pour une erreur de syntaxe. Le code ne remplace pas le détail du statut. | 2026-12-28 |
| 08-D49 | Q5 | (précisé par 08-D116 pour une erreur bloquante) (limites documentées : 08-D104) **Un étage qui se termine après que l'étage suivant s'est terminé n'est jamais en échec à cause de son code de sortie** (toutes plateformes, quel que soit le code : 141, 1, autre). Vers une cmdlet, après `stopInput()`, powerj ferme son bout du tube. Un producteur qui ne se termine pas une fois le tube fermé est arrêté de force après `$powerj.killGracePeriod`. | 2026-12-28 |
| 08-D50 | Q5 | **Option commune `--drain`**, gérée par le moteur comme `--on-error` : quand la cmdlet appelle `stopInput()`, le moteur continue de lire l'amont et jette le reste au lieu de fermer le tube ; l'amont va au bout, et son code compte (il n'est plus « arrêté par l'aval »). `myCommand \| first 5 --drain`. Équivalent de `Select-Object -First 5 -Wait` en PowerShell. À reporter dans la feature des options communes et dans FR-68b. | 2026-12-28 |
| 08-D51 | Q27c | **Un étage arrêté par l'aval (08-D49) ne compte pas comme un échec, que `pipefail` vaille `true` ou `false`.** Avec `--drain` (08-D50), l'amont n'est pas arrêté par l'aval : son code compte. | 2026-12-28 |
| 08-D52 | Q14 | **Une erreur bloquante dans un étage (groupe compris) arrête tous les étages du pipeline** ; l'aval ne termine pas sur ce qu'il a reçu (`sort`, `count` n'affichent rien) ; ce qui a déjà été affiché reste affiché ; le pipeline finit en `ERROR` avec le statut de cet étage. Un natif au code non nul n'est pas une erreur bloquante : l'aval reçoit la fin du flux, puis `pipefail` décide. | 2026-12-28 |
| 08-D53 | Q24 | **Un objet émis ne se retire jamais**, invariant posé une seule fois (§6.4) à la place de la phrase « `&&` ne coupe pas ce qui a déjà été émis en aval » : ni un échec, ni un repli, ni une erreur bloquante, ni un arrêt par l'aval, ni Ctrl+C ne reprend ce qui a déjà été affiché ou transmis à l'étage suivant. | 2026-12-28 |
| 08-D54 | Q29 | **Les règles de circulation du §6.4 sont retenues** : ordre d'émission conservé ; étages simultanés, instructions d'une chaîne ou d'un groupe successives ; file bornée dans le `\|` (le tampon propre d'une cmdlet comme `sort` relève d'elle) ; fin du flux signalée par le moteur (`begin`, `process` par objet, `end` quand la file est fermée et vide) ; redirection transparente ; erreurs hors du pipe sauf `2>&1` ; frontière natif / objets ; affectation qui attend la fin de son instruction. **`System.err` et `System.out` sont aiguillés** vers la destination de l'étage en cours, pour que `2>` marche même avec du code qui y écrit directement. | 2026-12-28 |
| 08-D55 | Q9 | (ne vaut pas pour `$( … )`, toujours un sous-shell, 08-D88) **Un groupe `( … )` contient une ligne complète** (instructions reliées par `&&`, `\|\|`, `;`, `&`). **Une parenthèse dont tout le contenu est une seule expression Java est une parenthèse Java** (`($a && $b)`, `($n + 1) * 2`) ; sinon c'est un groupe (`(ls && pwd)`, `(ls)`, `(ls).size()`), comme pour `$( … )` (FR-83). Piège documenté : `($ok && mvn package)` exécute toujours `mvn` (depuis 08-D98 : erreur de syntaxe, le `&&` d'une expression Java est celui de Java) ; on écrit `if { $ok } --then { (mvn package) }`. | 2026-12-28 |
| 08-D56 | Q11 | **Un groupe placé dans un pipe transmet sa sortie au fil de l'eau** ; il n'est rassemblé que quand il sert de valeur (`(ls).size()`, `$x = (A && B)`). Une commande utilisée comme condition affiche sa sortie (08-D33). Lire un fichier et rediriger le pipe vers ce même fichier n'est pas supporté (08-D95). Avec la contre-pression (08-D54), un groupe plus rapide que l'étage suivant est freiné. | 2026-12-28 |
| 08-D57 | Q12 | (généralisé par 08-D115) **Un groupe qui contient `&&`, `\|\|` ou `;` ne peut pas recevoir de pipe** (erreur de syntaxe, comme PowerShell) ; `A \| (B \| C)` reste permis. Le message propose la réécriture qui fait entrer dans le groupe tout ce qui est à sa gauche : `X \| (B \|\| C) \| Y` → `(X \| B \|\| C) \| Y`. En fin de ligne, `A \| B \|\| C` suffit. | 2026-12-28 |
| 08-D58 | Q13 | **Un groupe à gauche d'un `\|` est arrêté en entier quand l'aval ne veut plus d'objets** : dans `(A && B) \| first 1`, `A` est arrêté (tube fermé, arrêt forcé après `$powerj.killGracePeriod` pour un natif), `B` ne s'exécute pas, et le pipeline réussit avec le statut de `first` (08-D49, 08-D51, 08-D54). Avec `--drain`, le groupe va au bout et son statut compte (08-D50). | 2026-12-28 |
| 08-D59 | Q23 | **Ce qui part en arrière-plan (`&`) travaille sur une copie de l'état du shell**, comme `$( … )` et comme bash : `(cd build && make) &` ne change pas le répertoire du shell ; une affectation y est perdue à la fin (`$x = A &` est permis et sans effet, comme `x=$(cmd) &` en bash ; précisé revue 11). La copie est celle de `$( … )`, non profonde (08-D83) : un objet partagé peut être modifié par la tâche pendant que le premier plan l'utilise, ce qui est documenté comme en 08-D24. Un groupe en arrière-plan peut contenir des cmdlets, et une cmdlet seule peut être mise en arrière-plan ; leur sortie s'affiche dans le terminal en texte. À reporter dans la feature 39. | 2026-12-28 |
| 08-D60 | Q17a | **Une redirection porte sur le pipeline qu'elle termine** (comme bash et PowerShell, et comme le veut la priorité de 08-D43) : `A && B > f` redirige `B` seul ; `(A && B) > f` redirige les deux. | 2026-12-28 |
| 08-D61 | Q17c | (complété par 08-D113 et 08-D118) **`2>`, `2>>`, `2>&1` portent sur l'étage qu'ils suivent.** `$x = A > f` : `f` reçoit le texte, `$x` les objets (à documenter, bash et PowerShell laissent la variable vide). **Les fichiers d'un pipeline sont ouverts avant le lancement de son premier étage** ; si l'un ne s'ouvre pas, aucun étage ne démarre. La cible est évaluée une fois, au démarrage de son pipeline (après les instructions qui le précèdent). Elle est une `String`, un `Path` ou un `File` (ou `void`) ; un chemin relatif se résout par rapport au répertoire courant du shell. Une cible calculée par un groupe qui n'est pas en `SUCCESS` : rien ne s'exécute (08-D93). | 2026-12-29 |
| 08-D62 | Q17d | **Le fichier d'un étage arrêté par l'aval ne contient que ce que l'étage a écrit avant d'être arrêté** (`git log > log.txt \| first 5`), comme `tee` en bash. Documenté, avec la solution : `--drain` (08-D50) laisse l'étage aller au bout. | 2026-12-29 |
| 08-D63 | Q19 | **Ctrl+C annule l'instruction en cours et tout le reste de la ligne, quel que soit le connecteur** (le repli d'un `\|\|` ne s'exécute pas) ; `$?` est `Cancelled`, code 130. Dans un script : arrêt avec le code 130 sans handler `int` ; avec un handler `int`, la ligne est annulée, le handler s'exécute et le script continue à la ligne suivante, sauf `exit` (v1, comme `trap … INT`). Second Ctrl+C : abandon forcé. Indépendant d'`exitOnError` (08-D42 précisé). À reporter dans la feature 03. | 2026-12-29 |
| 08-D64 | Q19, Q41 | **Le signal d'annulation hérite de `Error`** : ni `Try.orElse` ni un `catch (Exception e)` ne l'attrape. `Try.orElse` relance l'annulation quand l'exception attrapée vient d'une interruption (il lit le jeton avant de rendre son repli) ; l'interpréteur revérifie le jeton à chaque nœud, donc du code Java qui avale l'interruption ne peut que retarder l'annulation. Précise 08-D28. | 2026-12-29 |
| 08-D65 | Q21 | (simplifié par 08-D119) (étendu aux blocs par 08-D101) **`err` se déclenche une fois par erreur, là où elle se produit** : pour toute instruction en `ERROR` non testée par `&&` ou `\|\|` sur sa propre ligne, avec son statut ; une erreur qui remonte d'un groupe ne le redéclenche pas. Ordre : affichage, handlers `err`, puis arrêt si `exitOnError`. Jamais pour `NO`, `SILENT`, une valeur, l'arrière-plan, le prompt, l'aperçu ni les handlers. Contrairement à bash, aucune erreur n'est ratée ni comptée deux fois. À reporter dans la feature 10. | 2026-12-29 |
| 08-D66 | Q44 | **`Outcome` est l'enum de `$?.outcome`** ; le type que rend une cmdlet (08-D32) s'appelle `CmdletResult`. | 2026-12-29 |
| 08-D67 | Q45 | **Une quatrième issue, `CANCELLED`**, pour Ctrl+C (code 130) : ni `NO` ni `ERROR` ; elle ne déclenche ni `err` ni `exitOnError`, seulement les handlers `int` (08-D63). | 2026-12-29 |
| 08-D68 | Q46 | **Une expression Java n'est permise qu'en premier étage d'un pipeline** : elle ne lit pas le pipe ; au-delà, on passe par `map { … }`. | 2026-12-29 |
| 08-D69 | Q8 | **Noms des records de `ExecutionStatus`** : `Native`, `Cmdlet`, `Builtin`, `Java`, `Condition` (supprimé par 08-D70), `Pipeline`, `Background` (ex-`Started` : le nom doit dire l'arrière-plan ; `Job` écarté, confondu avec l'objet job de la feature 39), `Cancelled`, `SyntaxError`. | 2026-12-29 |
| 08-D70 | Q8 | **Le record `Condition` est supprimé** : `if` est une cmdlet, son statut est un `Cmdlet` (`No` par `fail()`, `Error` si la condition plante, statut de la branche par `adopt`). Champs de l'esquisse (§6.3) : `Native` gagne `asCondition` (1 à 125 donnent `NO` dans une condition, `ERROR` ailleurs) ; `Cmdlet` porte un `CmdletResult` et toutes ses erreurs non bloquantes, `SILENT` comprises ; `success()` se calcule depuis `outcome()`. | 2026-12-29 |
| 08-D71 | Q47 | **`A &` a le statut `Background`, succès dès le démarrage** (§4.18 aligné sur §5.2 et §6.2) ; la fin de la tâche est signalée à part et ne juge rien. | 2026-12-29 |
| 08-D72 | Q48 | **Ctrl+C ne touche pas les tâches en arrière-plan**, lancées sur la ligne ou avant (comme bash) ; on les arrête avec `kill`, ou `fg` puis Ctrl+C. À reporter dans les features 03 et 39. | 2026-12-29 |
| 08-D73 | Q49 | **Pour un natif, le code ne dit pas l'issue** : hors condition, tout code non nul est `ERROR`, 1 compris ; dans une condition, 1 à 125 sont `NO` (08-D34). Sans effet pour l'opérande de gauche d'un `&&` ou d'un `\|\|` ; une ligne non testée s'arrête sous `exitOnError`. Le tableau du §4.16 est corrigé. | 2026-12-29 |
| 08-D74 | Q50 | **`ScriptBlock.test(current)` rend `TRUE`, `FALSE` ou `ERROR`** : la méthode des conditions (`if`, `where`, `section`). Le moteur y applique les règles d'une condition : valeur Java `true` / `false` ; pour un bloc réduit à un groupe, 0 / 1 à 125 / 126, 127, signal ; exception ou valeur non booléenne → `ERROR` ; sortie du groupe affichée (08-D33). Trois règles selon ce que le bloc représente : condition (`test`), valeur (`evaluate`, 08-D26), exécuté (`run`, 08-D41). À reporter dans la feature 64. | 2026-12-29 |
| 08-D75 | Q50 | **Esquisse de l'API des blocs complétée** : `ScriptBlock` n'a que trois méthodes, une par sorte de bloc (`test`, `evaluate`, `run`) ; `invoke`, la méthode de la v1, est retirée (doublon d'`evaluate`). `CmdletContext` liste `error(…)`, `fail()`, `fail(int code)` et `adopt(run)` ; une erreur bloquante est une exception levée par la cmdlet, dont le type est à nommer dans la feature 64. | 2026-12-29 |
| 08-D76 | Q51 | (précisé par 08-D112) **Avec `pipefail` à `true`, un pipeline prend le statut de l'étage en `ERROR` le plus à droite, sinon de l'étage en `NO` le plus à droite** (`NO` n'est pas une erreur) ; son code est celui de cet étage. Avec `pipefail` à `false`, le dernier étage décide. | 2026-12-29 |
| 08-D77 | Q52 | **`$x = A` affecte ce que `A` a émis, même partiel, quand `A` finit en `NO` ou en `ERROR`** (08-D53), selon la règle de toute affectation : rien → `null`, un objet → l'objet, plusieurs → une liste ; une commande en erreur qui n'a rien émis donne `null` ; sur Ctrl+C, la ligne est abandonnée et `$x` garde sa valeur d'avant. `$?` dit ce qui s'est passé. | 2026-12-29 |
| 08-D78 | Q53 | **Une tâche en arrière-plan suit `exitOnError` comme au premier plan**, avec la valeur copiée au lancement (08-D59) : une erreur arrête la ligne de la tâche, sa fin est signalée avec son statut ; le script qui l'a lancée n'est jamais arrêté (comme bash). À reporter dans la feature 39. | 2026-12-29 |
| 08-D79 | Q54 | **Un lancement qui échoue (126, 127) donne un `Native` fabriqué par le moteur** ; un `Native` vient toujours du moteur, jamais d'une cmdlet. Une redirection qui ne s'ouvre pas donne un `Builtin`, `ERROR`, code 2. | 2026-12-29 |
| 08-D80 | Q55 | **`errors()` est une méthode de `ExecutionStatus`** : vide par défaut, les erreurs d'un `Cmdlet`, pour un `Pipeline` celles de tous ses étages dans l'ordre. Le détail par étage reste dans `$?.stages[i]` (comme `$PIPESTATUS`). | 2026-12-29 |
| 08-D81 | Q56 | **Une classe, une méthode ou un champ Java introuvable est une `Error` de powerj** (comme `LinkageError` en Java) : `ERROR`, code 2, aucune branche dans une condition ; `Try.orElse` ne l'attrape pas. Précise 08-D28. À reporter dans la feature 22. | 2026-12-29 |
| 08-D82 | Q57 | **`$( … )` est un groupe isolé** : permis partout où `( … )` l'est (premier étage, après un `\|`, argument, affectation, arrière-plan), avec les mêmes règles (08-D7, 08-D56 à 08-D58 ; pas 08-D55, voir 08-D88) ; seule différence, il travaille sur une copie **non profonde** de l'état (variables, répertoire courant, environnement, réglages) : les références sont copiées, pas les objets ; réaffecter une variable dedans ne se voit pas après, modifier l'objet qu'elle désigne, si. `exit n` dedans termine le sous-shell, pas le shell. Sa sortie n'est jamais exécutée comme une commande (écart avec bash). Remplace FR-83 (v1). | 2026-12-29 |
| 08-D83 | Q58 | **L'état du shell est copié par valeur, les objets de l'utilisateur sont partagés** : `$( … )` et `&` copient le répertoire courant, l'environnement, les liaisons des variables et les réglages de `$powerj` ; un objet mis dans une variable est partagé. Précise 08-D59 et 08-D82. | 2026-12-29 |
| 08-D84 | Q59 | (précisé par 08-D105)  **`cd` et `exit` dans un étage d'un pipeline agissent sur le shell** (un groupe est le même shell, 08-D4) : `cd` change le répertoire sans toucher les étages déjà lancés ; `exit n` arrête tous les étages puis termine le shell avec le code `n`. `$( … )` pour un étage sans effet sur le shell. | 2026-12-29 |
| 08-D85 | Q60 | **Pas de commande `export` en v2** pour faire sortir une variable d'un `$( … )` : la sortie comme valeur, un objet pour plusieurs valeurs, ou `( … )` couvrent le besoin. | 2026-12-29 |
| 08-D86 | Q61 | **Un étage arrêté par powerj à cause de l'erreur bloquante d'un autre étage ne compte pas** dans l'issue du pipeline (comme un étage arrêté par l'aval) ; son statut reste dans `$?.stages`. Le pipeline prend le statut de l'étage fautif (08-D52). | 2026-12-29 |
| 08-D87 | Q62 | **Un groupe étage d'un pipeline à plusieurs étages a sa propre case `$?`**, comme un bloc (08-D47) ; un groupe seul sur sa ligne partage celui du shell (généralisé par 08-D92 : tout groupe). On garde `( … )` (même shell) et `$( … )` (isolé) : faire copier tout groupe rendrait inutiles les commandes des blocs (08-D24). | 2026-12-29 |
| 08-D88 | Q63 | **`$( … )` est toujours un sous-shell, jamais une parenthèse Java** : 08-D55 ne vaut que pour `( … )`. `$( 1 + 2 )` émet `3` sur une copie de l'état. | 2026-12-29 |
| 08-D89 | Q64 | **Un groupe ou un sous-shell placé après un `\|` ne peut pas commencer par une expression Java** : elle ne lirait pas le flux (08-D68 appliqué au premier étage du groupe). | 2026-12-29 |
| 08-D90 | Q65 | **Plus d'interdiction d'affectation ni de `cd` dans un bloc d'arrière-plan** (remplace cette partie de 08-D24). Le prompt tourne entre deux lignes, sans risque ; le titre et les handlers `job-end` peuvent tourner pendant une ligne : y changer l'état du shell crée une course, documentée, et `$( … )` l'évite. À reporter dans les fiches 01 et 10. | 2026-12-29 |
| 08-D91 | Q66 | **`exit n` dans une copie de l'état termine la copie** : dans un `$( … )`, le sous-shell ; dans une tâche `&`, la tâche, dont la fin est signalée avec le code `n` ; le shell continue (comme bash). | 2026-12-29 |
| 08-D92 | Q67 | **Tout groupe a sa propre case `$?`**, comme un bloc : étage, valeur, argument ou seul sur sa ligne (où rien ne change : après, `$?` vaut le statut du groupe). Remplace la distinction de 08-D87. | 2026-12-29 |
| 08-D93 | Q68 | **Un argument qui n'est pas en `SUCCESS` empêche la commande de s'exécuter** ; l'instruction prend son statut (comme une redirection qui ne s'ouvre pas, 08-D61). Écart voulu avec bash. Différent de l'affectation (08-D77), voulu : une commande peut faire des dégâts, une affectation non. Vaut aussi pour la cible d'une redirection calculée par un groupe. `err` ne se déclenche qu'une fois, pour l'erreur dans l'argument (08-D65). | 2026-12-29 |
| 08-D94 | Q69 | **Deux enums importées par défaut : `OnError` (`CONTINUE`, `SILENT`, `STOP`) et `Outcome` (`SUCCESS`, `NO`, `ERROR`, `CANCELLED`)** : `$powerj.onError = OnError.SILENT`, `$?.outcome == Outcome.NO`. L'option s'écrit en minuscules : `--on-error silent` (feature 20). | 2026-12-29 |
| 08-D95 | Q70 | **Lire un fichier et rediriger le pipe vers ce même fichier n'est pas supporté** (`cat f \| sort > f`) : `f` est vidé avant le premier étage (08-D61), comme en bash. | 2026-12-29 |
| 08-D96 | Q71 | **Un groupe utilisé comme valeur qui n'est pas en `SUCCESS` arrête l'expression Java**, et l'instruction prend le statut du groupe (comme 08-D93). Le record `Java` est réservé aux exceptions. | 2026-12-29 |
| 08-D97 | Q72 | (simplifié par 08-D116) **Un natif en aval est arrêté sans que son entrée soit fermée** (fermer serait une fin de données : `^sort` afficherait un résultat partiel) ; un natif en amont, en fermant le tube (08-D49). | 2026-12-29 |
| 08-D98 | Q73 | **Une expression Java s'étend jusqu'au prochain `\|`, `;`, `&` seul, saut de ligne ou fin de son groupe ; dedans, `&&`, `\|\|`, `<`, `>`, `>>` sont ceux de Java.** `Files.exists(p) \|\| mkdir build` devient une erreur de syntaxe ; une valeur Java se redirige ou s'enchaîne avec `$( … )`. | 2026-12-29 |
| 08-D99 | Q74 | (étendu aux blocs valeur par 08-D111) **Un bloc utilisé comme condition vaut sa dernière instruction exécutée** : valeur d'une expression Java, issue d'une commande ou d'un groupe. Un bloc Java exécuté par `run` émet sa valeur. | 2026-12-29 |
| 08-D100 | Q75 | **`Background(Job job)`** : le `Job` porte le numéro et les pid (aucun ou plusieurs). `commande-absente &` réussit au lancement, puis la tâche finit avec 127 (comme bash). | 2026-12-29 |
| 08-D101 | Q76 | (simplifié par 08-D119) **`err` avec les blocs** : les essais de `retry` sont testés, seul son échec final déclenche `err` ; une erreur dans une branche de `if` déclenche `err` dans la branche, et `if` qui l'adopte ne le redéclenche pas. | 2026-12-29 |
| 08-D102 | — | **`Pipeline(List<Stage> stages, boolean pipefail)`**, chaque `Stage` portant son statut et son arrêt (`NONE`, `BY_DOWNSTREAM`, `BY_OTHER_STAGE_ERROR`) ; `stoppedByDownstream` sort de `Native`. Noms : feature 64. | 2026-12-29 |
| 08-D103 | Q78 | **Lire une variable non définie est une erreur de powerj** (comme 08-D81) : `ERROR`, code 2, aucune branche dans une condition, `Try.orElse` ne l'attrape pas. Tester l'existence : feature des variables. | 2026-12-30 |
| 08-D104 | Q79 | **08-D49 est gardé, ses limites documentées** : un étage qui ferme sa sortie puis échoue voit son échec ignoré ; `false \| true` dépend de l'ordre de fin. | 2026-12-30 |
| 08-D105 | Q80 | **Chaque étage reçoit le répertoire courant et l'environnement au lancement du pipeline** ; `cd` dans un étage agit sur les instructions suivantes. Rien d'autre n'est copié. | 2026-12-30 |
| 08-D106 | Q81 | **`void` est une cmdlet qui lit son entrée, n'émet rien et réussit** : `cmd \| void` jette la sortie (pas l'échec), `cmd \|\| void` ignore l'échec. En fin de ligne, `> void` est préférable ; `\| void` sans cas particulier dans le moteur. Une expression qui vaut `null` émet `null`. | 2026-12-30 |
| 08-D107 | Q82 | **Dans une condition, seul un code natif de 1 à 125 donne `NO`** ; tout autre code non nul (126 et plus, négatif, grands codes Windows) donne `ERROR`, sauf 130 (08-D34). Le code de `if` est alors 2, le statut de la condition est gardé dans l'erreur. | 2026-12-31 |
| 08-D108 | Q83 | (précisé par 08-D120) **Un natif qui intercepte Ctrl+C et se termine normalement voit son code compter** ; la ligne n'est annulée que si le natif est tué par le signal (comme bash). À reporter dans la fiche 03. | 2026-12-31 |
| 08-D109 | Q84 | (corrigé par 08-D117) **Entrée standard** : hors d'un pipe, une commande lit celle du shell (piège documenté pour un script lu sur stdin) ; une tâche `&` a une entrée vide ; **`<` sur le premier étage seulement** (cmdlet : une `String` par ligne ; natif : les octets), **`< void`** pour une entrée vide. | 2027-01-01 |
| 08-D110 | Q77 | **`$nom` désigne le paramètre ou la variable locale du bloc, sinon la variable du shell.** En Java, `p` et `$p` sont équivalents dans le bloc ; dans un mot de commande, seul `$p` est une variable. À reporter dans la feature 22. | 2027-01-02 |
| 08-D111 | Q85 | **La dernière instruction exécutée d'un bloc valeur (`map`) donne sa valeur et son statut** ; la sortie des commandes précédentes s'affiche à l'écran. | 2027-01-02 |
| 08-D112 | Q86 | **Avec `pipefail` à `false`, l'étage le plus à droite qui n'a pas été arrêté décide** du statut du pipeline. | 2027-01-02 |
| 08-D113 | Q87 | **Un pipeline se prépare en entier avant de lancer un étage** : commandes, arguments et cibles, fichiers. Un échec : rien ne démarre (`A \| absente` : code 127 ; `absente > f` : `f` n'est pas vidé). | 2027-01-02 |
| 08-D114 | Q88 | **Une affectation n'émet rien** : `($x = A) \| count` donne `0`. | 2027-01-02 |
| 08-D115 | Q89 | **Un groupe ou un sous-shell qui reçoit un pipe, ou `< f`, contient exactement un pipeline, qui commence par une commande** ; sinon, erreur de syntaxe. | 2027-01-02 |
| 08-D116 | Q90 | **Après une erreur bloquante, tous les natifs sont arrêtés par un signal, entrée laissée ouverte**, puis de force après `$powerj.killGracePeriod`. L'arrêt par l'aval ferme toujours le tube (08-D49). | 2027-01-02 |
| 08-D117 | Q91 | **Une cmdlet lit le pipe ou ce qui suit `<`, jamais le clavier** ; sinon elle n'a rien à lire (`A \|\| void` finit tout de suite). **`< stdin` lui donne l'entrée du shell**, une `String` par ligne. Un natif hors d'un pipe lit l'entrée du shell. | 2027-01-02 |
| 08-D118 | Q92 | **Les redirections d'un étage se cumulent, et leur ordre ne compte pas** : `A > f1 > f2` écrit dans les deux, `2>&1 > f` équivaut à `> f 2>&1` (écart avec bash). | 2027-01-02 |
| 08-D119 | Q93 | **Une erreur remonte jusqu'à ce que quelque chose la teste ; `err` se déclenche une fois, seulement si rien ne l'a testée.** `(ok; X) \|\| B` et `if { c } --then { (X) } \|\| B` ne le déclenchent pas. À reporter dans la feature 10. | 2027-01-02 |
| 08-D120 | Q94 | **Après un Ctrl+C, un natif qui rend 130 est annulé, qu'il ait été tué par le signal ou non** (une JVM, donc `mvn`) ; tout autre code compte normalement. À reporter dans la fiche 03. | 2027-01-02 |
