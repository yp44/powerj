# 03 — Interruption et annulation (Ctrl+C)

| | |
|---|---|
| **Statut** | 🔄 Évolue |
| **Référence v1** | FR-03, FR-57 (et FR-39b pour les programmes interactifs, FR-82 pour l'événement `int`) ; recette [`step-1.md`](../docs/acceptance/step-1.md) |
| **Code v1** | `powerj-core` : `Supervisor` (thread de la commande, premier et second Ctrl+C), `java.Cancellation` (interruption d'un appel Java bloquant), `NativeRunner.destroyTree` (arrêt des processus), `Pipe` et `PipelineExecutor` (arrêt en cascade des étages) ; `powerj-api` : `CmdletContext.cancelled()` ; `powerj-shell` : `Repl` (`^C`, commandes abandonnées), `JvmSignals` (Ctrl+C dans un script) |

## 1. Fonctionnement en v1

Principe : **Ctrl+C arrête la commande en cours et rend la main, sans jamais quitter le shell.**

### 1.1 Selon le moment

| Moment | Effet de Ctrl+C |
|---|---|
| Pendant la saisie (invite ou `>> `) | La saisie est abandonnée, sans être exécutée ; une nouvelle invite s'affiche. |
| Pendant l'exécution d'une ligne | La ligne est annulée (1.2) ; `^C` est affiché, puis les gestionnaires `int` de `on-event` tournent (feature 10), puis l'invite revient. |
| Pendant l'évaluation de `$prompt` | L'invite par défaut est affichée aussitôt (feature 01). |
| Pendant `profile.pj` | La commande en cours est annulée et le reste du profil n'est pas exécuté (feature 07). |
| Pendant un gestionnaire de `on-event` | Le gestionnaire en cours s'arrête, les suivants tournent (feature 10). |
| Dans un script (`.pj`, `-c`) | La ligne en cours est annulée de la même façon ; sans gestionnaire `int`, le script s'arrête avec le code 130 (feature 09). |

### 1.2 Annulation d'une ligne, en trois niveaux

Chaque ligne s'exécute dans un thread dédié (platform thread, stack de 16 Mo), sous un **superviseur**.

1. **Coopératif (immédiat)** : le premier Ctrl+C interrompt le thread de la ligne. L'interpréteur vérifie l'interruption à
   chaque nœud évalué et à chaque appel de bloc `{ }`, le pipeline entre deux objets, et les cmdlets avec
   `ctx.cancelled()`. Cela arrête les boucles du shell et les appels Java qui rappellent un bloc
   (`Stream.iterate(0, { $_ + 1 }).forEach(…)`).
2. **Interruption** : l'interruption débloque les entrées-sorties, `sleep`, `HttpClient` et les files d'attente. Un appel
   Java bloquant interrompu (`InterruptedException`) arrête toute la ligne, au lieu de passer à l'instruction suivante.
   Les étages du pipeline s'arrêtent en cascade. Les **processus natifs** et tous leurs descendants reçoivent une demande
   d'arrêt (`destroy` : `SIGTERM` sous Linux et macOS), puis sont tués de force (`destroyForcibly`) s'ils ne se sont pas
   arrêtés au bout de **2 secondes** (valeur fixe).
3. **Abandon** : si la ligne ne s'arrête toujours pas (code du JDK qui ne vérifie pas l'interruption : expression
   régulière catastrophique, tri géant…), un **second Ctrl+C** l'abandonne : le shell rend la main avec
   `command abandoned, it keeps running in the background: <ligne>`, sa sortie est ignorée. Java ne permet pas de tuer un
   thread : le thread abandonné continue jusqu'à ce qu'il finisse de lui-même ou que le shell se termine. Avant chaque invite,
   un message compte les commandes abandonnées encore en cours (`2 abandoned command(s) still running in the background
   (each holds a thread and, if it spins, a processor core)`).

Le second Ctrl+C abandonne aussitôt, quel que soit le temps écoulé depuis le premier.

### 1.3 Programmes natifs au premier plan

- Le Ctrl+C du terminal est envoyé à tout le groupe de processus au premier plan : un programme natif qui tourne au
  premier plan (`ping`) le reçoit directement, en même temps que le shell.
- Un programme interactif qui lit la console (vim, ssh, python) la lit seul ; s'il gère Ctrl+C lui-même (vim), Ctrl+C ne
  l'arrête pas.
- Un programme lancé en arrière-plan (`&`, feature 39) est dans son propre groupe de processus : Ctrl+C ne l'atteint pas.

### 1.4 Ce que la ligne devient

Une ligne annulée a pour résultat `Cancelled` (`$?` faux) ; une ligne abandonnée, `Abandoned`. Les deux font tourner les
gestionnaires `int` une seule fois (pas de nouveau au second Ctrl+C).

### 1.5 Écarts et limites relevés pendant la revue

- Le délai de grâce de 2 secondes avant l'arrêt forcé d'un processus natif n'est pas réglable.
- Les commandes abandonnées ne sont visibles que par leur nombre, avant chaque invite : on ne sait pas lesquelles
  tournent encore, et on ne peut rien faire d'autre qu'attendre ou quitter le shell.
- Deux Ctrl+C rapprochés par réflexe abandonnent une commande qui se serait peut-être arrêtée proprement quelques
  millisecondes plus tard.

## 2. Décision et justification

Décisions prises le 2026-12-16 :

| # | Décision | Justification |
|---|---|---|
| 03-D1 | **Les trois niveaux sont conservés** : coopératif, interruption (avec arrêt des processus natifs), abandon au second Ctrl+C. | Mécanisme solide : rien de ce qu'exécute une ligne ne bloque le shell. |
| 03-D2 | Le délai de grâce avant l'arrêt forcé d'un processus natif devient la propriété **`$powerj.killGracePeriod`** (`Duration`, 2 secondes par défaut). | Un réglage typé dans l'objet de configuration (D-06). |
| 03-D3 | **Les commandes abandonnées sont visibles dans `jobs`**, avec leur ligne et l'heure de leur début ; l'aide de `jobs` les documente. | Savoir ce qui occupe encore un thread, voire un cœur. |
| 03-D4 | **Le second Ctrl+C n'abandonne la commande que s'il vient au moins 500 ms après le premier.** | Un double appui réflexe laisse à la commande le temps de s'arrêter proprement. |
| 03-D5 | Les commandes abandonnées sont des **`Job`**, comme les programmes lancés avec `&`, avec la même numérotation, `pid` et `exitCode` vides, et le booléen **`abandoned`** à vrai. **`kill` les refuse** en expliquant pourquoi. **Leur fin est signalée avant l'invite** comme celle d'un job, et les gestionnaires `job-end` tournent. **Le compteur affiché avant chaque invite disparaît.** | Un seul endroit, `jobs`, pour tout ce qui tourne encore ; un même type à filtrer (`jobs \| where { j -> j.abandoned }`) et à afficher. Un booléen plutôt qu'un champ à valeurs (`kind`, `origin`) : la question n'a que deux réponses, et il n'y a pas à choisir entre chaîne et enum. |
| 03-D6 | Si la commande ne s'est pas arrêtée **une seconde après le premier Ctrl+C**, le shell affiche une fois `the command does not stop: press Ctrl+C again to abandon it`. Un Ctrl+C venu moins de 500 ms après le premier est ignoré sans message. | Faire découvrir le second niveau sans lire la documentation, sans bruit quand la commande s'arrête vite. |
| 03-D7 | **`$powerj.killGracePeriod` est borné de 0 à 60 secondes** ; 0 arrête le processus de force aussitôt, sans demande d'arrêt. Le setter refuse une valeur hors bornes au moment de l'affectation. | Comme les délais de la feature 01 (01-D12) ; 60 s suffit à un programme qui enregistre son état avant de quitter. |

## 3. Spécification v2

### 3.1 Selon le moment

| Moment | Effet de Ctrl+C |
|---|---|
| Pendant la saisie (invite ou `>> `) | La saisie est abandonnée, sans être exécutée ; une nouvelle invite s'affiche (avec l'invite transitoire sur la saisie abandonnée, feature 01). |
| Pendant l'exécution d'une saisie | La saisie est annulée (3.2), **toutes ses instructions** : celles qui restent ne s'exécutent pas, qu'elles soient séparées par `;`, `&&`, `\|\|` ou un saut de ligne (feature 02). `^C` est affiché, puis les gestionnaires `int` tournent (feature 10), puis l'invite revient. |
| Pendant l'évaluation de `$powerj.prompt` ou `$powerj.transientPrompt` | L'évaluation s'arrête ; l'invite par défaut, ou l'invite d'origine, est affichée (feature 01). |
| Pendant `profile.pj` | La commande en cours est annulée et le reste du profil n'est pas exécuté (feature 07). |
| Pendant un gestionnaire de `on-event` | Le gestionnaire en cours s'arrête, les suivants tournent (feature 10). |
| Dans un script (`.pj`, `-c`) | La ligne en cours est annulée de la même façon ; sans gestionnaire `int`, le script s'arrête avec le code 130 (feature 09). |

### 3.2 Annulation d'une saisie, en trois niveaux

Chaque saisie s'exécute dans un thread dédié, sous un superviseur.

1. **Coopératif (immédiat)** : le premier Ctrl+C interrompt le thread de la saisie. L'interpréteur vérifie l'interruption
   à chaque nœud évalué et à chaque appel de bloc, le pipeline entre deux objets, et les cmdlets avec
   `ctx.cancelled()`.
2. **Interruption** : l'interruption débloque les entrées-sorties, `sleep`, `HttpClient` et les files d'attente ; un
   appel Java bloquant interrompu arrête toute la saisie ; les étages du pipeline s'arrêtent en cascade. Les
   **processus natifs** de la saisie et tous leurs descendants reçoivent une demande d'arrêt, puis sont tués de force
   s'ils tournent encore au bout de **`$powerj.killGracePeriod`** (2 secondes par défaut, de 0 à 60 secondes ; à 0,
   ils sont tués de force aussitôt, sans demande d'arrêt).
   Sous Linux et macOS, la demande d'arrêt est `SIGTERM` et l'arrêt forcé `SIGKILL`. Sous Windows, Java ne sait
   qu'arrêter un processus de force : il n'y a pas de délai de grâce (les programmes en console ont déjà reçu le
   Ctrl+C de la console).
3. **Abandon** : si la saisie ne s'arrête toujours pas, un **second Ctrl+C**, venu **au moins 500 ms après le
   premier**, l'abandonne : le shell rend la main avec `command abandoned, it keeps running in the background: <ligne>`,
   et la sortie de la commande est ignorée. Un Ctrl+C qui vient moins de 500 ms après le premier est ignoré, sans
   message. Le thread abandonné continue jusqu'à ce qu'il finisse de lui-même ou que le shell se termine (Java ne permet
   pas de tuer un thread).

**Indication** : si la saisie tourne encore une seconde après le premier Ctrl+C, le shell affiche une fois, sur la
sortie d'erreur, `the command does not stop: press Ctrl+C again to abandon it`. Une saisie qui s'arrête dans la
seconde n'affiche rien de plus que `^C`.

### 3.3 Commandes abandonnées dans `jobs`

- Une commande abandonnée devient un **`Job`**, comme un programme lancé en arrière-plan avec `&` (feature 39) :
  - elle prend le numéro suivant, dans la même numérotation que les jobs (`[3]`) ;
  - `command` est sa ligne, `start` l'heure du début de la saisie, `running` vrai tant que son thread tourne ;
  - `pid` et `exitCode` sont vides : ce n'est pas un processus ;
  - **`abandoned`** est vrai (faux pour un programme lancé avec `&`) : `jobs | where { j -> j.abandoned }` ne garde
    que les commandes abandonnées ; `jobs` affiche la colonne `abandoned`.
- `jobs` liste donc les commandes abandonnées encore en cours, à côté des programmes lancés avec `&`.
- **`kill` refuse une commande abandonnée** en expliquant que Java ne sait pas arrêter un thread ; `jobs | kill` arrête
  les programmes lancés avec `&` et explique le refus pour chaque commande abandonnée (feature 57).
- **Quand une commande abandonnée finit d'elle-même**, sa fin est signalée avant l'invite suivante, comme celle d'un
  job : `[3] done <ligne> (abandoned)`. Les gestionnaires `job-end` tournent, avec ce `Job` (feature 10).
- Le message de la v1 qui comptait les commandes abandonnées avant chaque invite disparaît.
- L'aide de `jobs` (`help jobs`, `jobs --help`) explique ce qu'est une commande abandonnée : une ligne qui ne s'est
  pas arrêtée au premier Ctrl+C et qu'un second Ctrl+C a laissée tourner ; son thread continue jusqu'à ce qu'elle finisse
  d'elle-même ou que le shell se termine ; elle ne peut pas être arrêtée, car Java ne sait pas tuer un thread ; elle
  occupe un thread, et un cœur si elle boucle.

### 3.4 Programmes natifs au premier plan

Comme en v1 : le Ctrl+C du terminal atteint aussi le programme au premier plan (`ping` s'arrête de lui-même) ; un
programme interactif qui gère Ctrl+C (vim) n'est pas arrêté ; un programme lancé avec `&` n'est pas atteint.

### 3.5 Ce que la saisie devient

Une saisie annulée a pour résultat `Cancelled` (`$?` faux) ; une saisie abandonnée, `Abandoned`. Les gestionnaires `int`
tournent une seule fois par saisie (pas de nouveau au second Ctrl+C).

### 3.6 Propriété de `$powerj`

| Propriété | Type | Accès | Défaut | Rôle |
|---|---|---|---|---|
| `killGracePeriod` | `Duration` | lecture, écriture | 2 s | Délai entre la demande d'arrêt d'un processus natif annulé et son arrêt forcé (Linux, macOS), de 0 à 60 secondes ; le setter refuse une valeur hors bornes. |

## 4. Critères d'acceptation

- `ls -r /` puis Ctrl+C rend l'invite ; `Stream.iterate(0, { x -> x + 1 }).forEach({ x -> x })` puis Ctrl+C rend
  l'invite ; `ping localhost` puis Ctrl+C arrête `ping`.
- `sleep 60; "après"` (deux instructions), puis Ctrl+C pendant `sleep` : `après` n'est pas affiché.
- `sh -c 'trap "" TERM; sleep 60'` puis Ctrl+C : le processus est tué de force environ 2 secondes plus tard ; avec
  `$powerj.killGracePeriod = Duration.ofSeconds(5)`, environ 5 secondes plus tard (Linux, macOS).
- `"a".repeat(30) + "!"` soumis à une expression régulière catastrophique, puis Ctrl+C : la commande continue ; un
  second Ctrl+C plus de 500 ms après le premier rend la main avec `command abandoned…` ; deux Ctrl+C à moins de 500 ms
  d'intervalle ne l'abandonnent pas.
- `$powerj.killGracePeriod = Duration.ZERO` : le processus est tué de force aussitôt ;
  `$powerj.killGracePeriod = Duration.ofSeconds(61)` et `$powerj.killGracePeriod = Duration.ofSeconds(-1)` sont
  refusés avec un message, et la valeur reste inchangée.
- Une commande qui ne s'arrête pas au premier Ctrl+C affiche `the command does not stop: press Ctrl+C again to abandon
  it` une seconde plus tard, une seule fois ; `sleep 60` puis Ctrl+C n'affiche que `^C`.
- Après un abandon, `jobs` montre la commande abandonnée, avec son numéro, sa ligne, son heure de début, `pid` et
  `exitCode` vides et `abandoned` vrai ; `jobs | where { j -> j.abandoned }` ne garde qu'elle ; `help jobs` explique ce qu'est une commande abandonnée.
- Aucun message ne compte les commandes abandonnées avant l'invite.
- `kill` sur une commande abandonnée la refuse en expliquant pourquoi ; `jobs | kill` arrête les programmes lancés
  avec `&` et explique le refus pour les commandes abandonnées.
- Quand une commande abandonnée finit d'elle-même, `[n] done <ligne> (abandoned)` s'affiche avant l'invite suivante et
  les gestionnaires `job-end` tournent, avec un `Job` dont `abandoned` est vrai.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01** : Ctrl+C pendant l'évaluation de `$powerj.prompt`, `title` ou `transientPrompt` ; une saisie abandonnée
  par Ctrl+C reçoit l'invite transitoire (01-D18).
- **Feature 02** : une saisie de plusieurs instructions est annulée en entier.
- **Features 07, 09, 10** : comportement de Ctrl+C dans le profil, les scripts et les gestionnaires.
- **Feature 10 (événements)** : `job-end` est aussi déclenché par la fin d'une commande abandonnée.
- **Feature 39 (arrière-plan et `jobs`)** : `Job` gagne le booléen `abandoned` ; `pid` et
  `exitCode` peuvent être vides ; `jobs` liste aussi les commandes abandonnées et son aide les documente ; Ctrl+C
  n'atteint pas les programmes lancés avec `&`.
- **Feature 57 (`kill`)** : refuse les commandes abandonnées, avec une explication.
- **Feature 64 (API)** : `CmdletContext.cancelled()`, que les cmdlets tierces doivent vérifier.

## 6. Questions ouvertes

Aucune.
