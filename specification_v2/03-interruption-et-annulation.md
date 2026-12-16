# 03 — Interruption et annulation (Ctrl+C)

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-03, FR-57 (et FR-39b pour les programmes interactifs, FR-82 pour l'événement `int`) ; recette [`step-1.md`](../docs/acceptance/step-1.md) |
| **Code v1** | `powerj-core` : `Supervisor` (fil de la commande, premier et second Ctrl+C), `java.Cancellation` (interruption d'un appel Java bloquant), `NativeRunner.destroyTree` (arrêt des processus), `Pipe` et `PipelineExecutor` (arrêt en cascade des étages) ; `powerj-api` : `CmdletContext.cancelled()` ; `powerj-shell` : `Repl` (`^C`, commandes abandonnées), `JvmSignals` (Ctrl+C dans un script) |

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

Chaque ligne s'exécute dans un fil dédié (fil plateforme, pile de 16 Mo), sous un **superviseur**.

1. **Coopératif (immédiat)** : le premier Ctrl+C interrompt le fil de la ligne. L'interpréteur vérifie l'interruption à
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
   fil : le fil abandonné continue jusqu'à ce qu'il finisse de lui-même ou que le shell se termine. Avant chaque invite,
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

*À décider.*

## 3. Spécification v2

*À écrire une fois la décision prise.*

## 4. Critères d'acceptation

*À écrire.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01** : Ctrl+C pendant l'évaluation de `$powerj.prompt`, `title` ou `transientPrompt` ; une saisie abandonnée
  par Ctrl+C reçoit l'invite transitoire (01-D18).
- **Features 07, 09, 10** : comportement de Ctrl+C dans le profil, les scripts et les gestionnaires.
- **Feature 39 (arrière-plan)** : Ctrl+C n'atteint pas les programmes lancés avec `&`.
- **Feature 64 (API)** : `CmdletContext.cancelled()`, que les cmdlets tierces doivent vérifier.

## 6. Questions ouvertes

1. **Trois niveaux** : conserver le mécanisme (coopératif, interruption et arrêt des processus, abandon au second
   Ctrl+C) ?
2. **Délai de grâce** des processus natifs : garder 2 secondes fixes, ou une propriété `$powerj.killGracePeriod`
   (`Duration`) ?
3. **Commandes abandonnées** : garder seulement le compteur avant l'invite, ou les rendre visibles (dans `jobs`, ou une
   commande dédiée), avec la ligne et depuis quand elles tournent ?
4. **Second Ctrl+C** : abandon immédiat, ou seulement après un court délai depuis le premier (par exemple 500 ms), pour
   qu'un double appui réflexe laisse à la commande le temps de s'arrêter proprement ?
