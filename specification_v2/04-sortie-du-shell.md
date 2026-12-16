# 04 — Sortie du shell

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-04, FR-58 (et FR-59 pour la restauration du terminal, FR-75 pour les jobs, FR-82 pour les handlers `exit`) |
| **Code v1** | `powerj-core` : `Builtins.exit` (commande `exit`), `Session.requestExit`, `Interpreter.runSteps` (arrêt des instructions restantes), `java.CallPolicy` (interception de `System.exit`) ; `powerj-shell` : `Repl.loop` (Ctrl+D, fin de l'entrée, terminal perdu), `ExitHandlers`, `Main` (`System.exit` du processus) |

## 1. Fonctionnement en v1

Principe : **le shell se termine proprement, quelle que soit la façon de le quitter** : les handlers `exit` tournent, le
terminal est restauré, l'historique est déjà écrit.

### 1.1 Les façons de quitter le shell interactif

| Façon | Code de retour du processus |
|---|---|
| `exit` | 0 |
| `exit <n>` (`exit 3`, `exit $code`) | `n`, n'importe quel entier. `exit abc` est une erreur (`exit: invalid exit code "abc"`), `exit 1 2` aussi ; le shell continue. |
| **Ctrl+D sur une ligne vide** | 0. Sur une ligne non vide, Ctrl+D efface le caractère sous le curseur. |
| Fin de l'entrée (stdin fermé) | 0 |
| Terminal perdu (fermé, déconnecté) pendant la lecture d'une ligne | 1 (consigné dans les logs) |
| `System.exit(n)`, `Runtime.getRuntime().exit(n)`, `Runtime.getRuntime().halt(n)` | `n` : ces appels sont **interceptés** et valent `exit n` (FR-58), quelle que soit leur forme (appel direct, référence de méthode `System::exit`, lambda, `Method.invoke`). Un `MethodHandle`, du code natif ou un module tiers ne sont pas vus : c'est une protection contre les accidents, pas un bac à sable. |
| `exit` dans `profile.pj` | Le profil s'arrête et le shell se termine, sans afficher de prompt (feature 07). |
| Un signal (`SIGTERM`, `SIGHUP`, fenêtre fermée) | 128 + numéro du signal (143, 129) ; détails à la feature 10. |

### 1.2 Ce que `exit` fait à la ligne en cours

- `exit` demande la fin du shell ; **les instructions suivantes de la ligne ne s'exécutent pas** : `exit; "après"`
  n'affiche rien.
- `System.exit(n)` au milieu d'une instruction (dans un pipeline, un bloc) ne l'arrête pas : d'après le code,
  l'instruction va jusqu'au bout, les suivantes ne s'exécutent pas, et le dernier code demandé l'emporte
  (`[1, 2, 3] | map { x -> System.exit(x) }` termine avec 3).
- Le shell se termine quand la ligne est finie, sans handler `line-end` pour cette ligne.

### 1.3 Ce qui se passe à la sortie, dans l'ordre

1. Les handlers `job-end` des jobs déjà terminés tournent (feature 10).
2. Les **handlers `exit`** tournent, du dernier déclaré au premier, avec un `ExitEvent` (code de sortie, erreur, signal).
   Un handler qui appelle `exit n` change le code de retour. Ils n'ont pas de timeout, sauf après un signal
   (`POWERJ_EXIT_TIMEOUT_MS`, 3 s par défaut) : un handler qui ne finit jamais empêche le shell de se terminer jusqu'à
   ce que Ctrl+C l'arrête.
3. L'historique n'a rien à enregistrer : il est écrit après chaque commande (FR-59).
4. Le terminal est restauré (mode brut désactivé, couleurs remises à zéro) par le shutdown hook de PowerJ (FR-59).
5. Le processus se termine (`System.exit(code)` dans `Main`).

Rien n'est affiché à la sortie (bash affiche `exit` après un Ctrl+D).

### 1.4 Ce qui survit au shell

- **Les jobs lancés avec `&` continuent de tourner** : ils sont dans leur propre groupe de processus, comme avec
  `nohup` (FR-75). Rien ne le signale à la sortie. Pour les arrêter quand le shell se termine :
  `on-event exit { (jobs | kill) } --name jobs`.
- **Les commandes abandonnées s'arrêtent** : ce sont des threads de la JVM, qui disparaissent avec le processus (la
  spécification v1 dit que le shell « les termine avant de sortir » : en fait, elles meurent avec la JVM, sans
  message). C'est la seule façon de les arrêter (feature 03).

### 1.5 Écarts et limites relevés pendant la revue

- `exit` sans argument et Ctrl+D rendent toujours 0, même si la dernière commande a échoué ; bash rend le statut de la
  dernière commande. Un script, lui, finit avec un code tiré de sa dernière ligne (feature 09) : les deux règles
  diffèrent.
- Les codes ne sont pas bornés : `exit 300` est accepté, et le système le tronque (300 devient 44 sous Linux et macOS) ;
  `exit -1` donne 255. Windows garde les codes sur 32 bits.
- On peut quitter le shell sans savoir que des jobs tournent encore : ils survivent en silence. zsh et bash (option
  `checkjobs`) préviennent au premier `exit` et ne quittent qu'au second.
- Un Ctrl+D tapé par erreur sur une ligne vide ferme le shell aussitôt (bash propose `IGNOREEOF` pour l'éviter).

## 2. Décision et justification

*À rédiger après la discussion.*

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 03 (Ctrl+C)** : les commandes abandonnées, visibles dans `jobs`, s'arrêtent à la sortie.
- **Feature 07 (profil)** : `exit` dans `profile.pj`.
- **Feature 09 (mode non interactif)** : code de retour d'un script ; même règle qu'`exit` sans argument ?
- **Feature 10 (handlers)** : handlers `exit`, signaux, `POWERJ_EXIT_TIMEOUT_MS` (qui entrerait dans `$powerj`, D-06).
- **Feature 11 (sous-shell)** : que fait `exit` dans `$( … )` ?
- **Feature 34 (appels interceptés)** : `System.exit`, `Runtime.exit`, `Runtime.halt`.
- **Feature 39 (jobs)** : les jobs survivent au shell.
- **Feature 61 (robustesse)** : restauration du terminal à la sortie.

## 6. Questions ouvertes

1. **Code de `exit` sans argument et de Ctrl+D** : 0, comme en v1, ou la même règle qu'à la fin d'un script (0 si la
   dernière commande a réussi, le code de la dernière commande native si elle a échoué, 1 pour une erreur PowerJ) ?
2. **Bornes du code** : n'accepter que 0 à 255 et refuser le reste avec un message, le shell continuant (même règle
   pour `System.exit`) ?
3. **Jobs encore en cours à la sortie** : prévenir au premier `exit` ou Ctrl+D (combien de programmes lancés avec `&`
   continueront, combien de commandes abandonnées seront arrêtées), et ne quitter qu'au second ? Ou garder la sortie
   silencieuse de la v1 ?
4. **Ctrl+D sur une ligne vide** : garder la sortie immédiate ?
5. **`System.exit`, `Runtime.exit`, `Runtime.halt`** : toujours interceptés et traités comme `exit n` ?
