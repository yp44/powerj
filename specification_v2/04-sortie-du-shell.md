# 04 — Sortie du shell

| | |
|---|---|
| **Statut** | 🔄 Évolue |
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

Décisions prises le 2026-12-16 :

| # | Décision | Justification |
|---|---|---|
| 04-D1 | **`exit` sans argument, Ctrl+D et la fin de stdin rendent le code de la dernière commande**, avec la même règle qu'à la fin d'un script : 0 si elle a réussi, le code de la dernière commande native si elle a échoué, 1 pour une erreur PowerJ, 130 si Ctrl+C l'a annulée. | Comme bash ; une seule règle pour le shell interactif et les scripts. |
| 04-D2 | **Le code de retour va de 0 à 255** : `exit` refuse toute autre valeur avec un message, et le shell continue. | Les codes au-delà sont tronqués par le système (300 devient 44) : mieux vaut une erreur qu'un code inattendu. |
| 04-D3 | **Le shell prévient avant de quitter s'il reste des jobs en cours** : au premier `exit` ou Ctrl+D, un message dit combien de programmes lancés avec `&` continueront et combien de commandes abandonnées seront arrêtées ; un second `exit` ou Ctrl+D, juste après, quitte. | On ne laisse pas des programmes tourner, ou on n'arrête pas des commandes, sans le savoir. Comme zsh et l'option `checkjobs` de bash. |
| 04-D4 | **Ctrl+D sur une ligne vide quitte aussitôt**, comme en v1, sous réserve de l'avertissement de 04-D3. | L'avertissement couvre le seul cas où un Ctrl+D accidentel fait perdre quelque chose. |
| 04-D5 | **`System.exit(n)`, `Runtime.getRuntime().exit(n)` et `Runtime.getRuntime().halt(n)` restent interceptés** et valent `exit n`, bornes de 04-D2 comprises. | Sans cela, une ligne Java fermerait la JVM sans handlers `exit` ni restauration du terminal. |
| 04-D6 | Le timeout des handlers `exit` après un signal devient la propriété **`$powerj.exitTimeout`** (`Duration`, 3 secondes par défaut), au lieu de `POWERJ_EXIT_TIMEOUT_MS`. | Un réglage typé dans l'objet de configuration (D-06). Le reste du comportement des handlers est discuté à la feature 10. |
| 04-D7 | **Les handlers `exit` tournent comme en v1**, une seule fois : dans le flux du shell pour une fin normale ; sinon (signal, `System.exit` non intercepté), depuis **l'unique shutdown hook de PowerJ**, qui les lance dans l'ordre puis restaure le terminal. Pas de shutdown hook Java par handler. | La JVM démarre ses hooks ensemble, sans ordre, en parallèle : on perdrait l'ordre des handlers, ils se gêneraient entre eux et avec la restauration du terminal ; dans un hook, `exit n` bloque, Ctrl+C n'arrête rien et un hook sans fin empêche la JVM de s'arrêter. Le hook unique garde la garantie (tout arrêt de la JVM sauf `SIGKILL`, crash, coupure de courant) sans ces défauts. |
| 04-D8 | **`Runtime.getRuntime().addShutdownHook(…)` est intercepté et refusé**, avec un message qui renvoie vers `on-event exit` (feature 34). | Un hook ajouté depuis le shell tournerait en même temps que celui de PowerJ, avec les défauts de 04-D7. |
| 04-D9 | Précisions de l'avertissement (04-D3) : le second `exit` ne quitte que sur la ligne qui suit l'avertissement ; l'`exit` qui avertit ne change ni `$?`, ni `$exit`, ni `$last` ; pas d'avertissement quand personne ne peut répondre (fin de stdin, terminal perdu, signal, `profile.pj`, handler, script, `-c`). | Comme zsh et bash ; le second `exit` rend le bon code. |

## 3. Spécification v2

### 3.1 Les façons de quitter le shell interactif

| Façon | Code de retour du processus |
|---|---|
| `exit` | Le code de la dernière commande (3.2). |
| `exit <n>` (`exit 3`, `exit $code`) | `n`, de 0 à 255 (3.3). |
| **Ctrl+D sur une ligne vide** | Le code de la dernière commande. Sur une ligne non vide, Ctrl+D efface le caractère sous le curseur. |
| Fin de stdin | Le code de la dernière commande. |
| Terminal perdu (fermé, déconnecté) pendant la lecture d'une ligne | 1 (consigné dans les logs). |
| `System.exit(n)`, `Runtime.getRuntime().exit(n)`, `Runtime.getRuntime().halt(n)` | Comme `exit n` (3.6). |
| `exit` dans `profile.pj` | Le profil s'arrête et le shell se termine, sans afficher de prompt (feature 07). |
| Un signal (`SIGTERM`, `SIGHUP`, fenêtre fermée) | 128 + numéro du signal (143, 129) ; détails à la feature 10. |

Rien n'est affiché à la sortie, sauf l'avertissement de 3.4.

### 3.2 Code de la dernière commande

`exit` sans argument, Ctrl+D et la fin de stdin rendent le code de la **dernière commande exécutée**, d'après `$?` et
`$exit` à ce moment :

| Dernière commande | Code |
|---|---|
| Aucune commande exécutée | 0 |
| Elle a réussi (`$?` vrai) | 0 |
| C'est une commande native qui a échoué avec un code (`$exit`) | Ce code (`sh -c "exit 3"` puis `exit` : 3) |
| Elle a échoué autrement (erreur PowerJ, ligne qui ne s'analyse pas) | 1 |
| Sa ligne a été annulée ou abandonnée par Ctrl+C | 130 |

La dernière commande est celle qui précède `exit`, sur la même ligne ou sur une ligne d'avant : `sh -c "exit 3"; exit`
rend 3. Une ligne vide, une ligne faite seulement d'un commentaire (feature 02) et les handlers (feature 10) ne la
changent pas. C'est la même règle qu'à la fin d'un script (feature 09).

### 3.3 `exit <n>`

- `exit` prend au plus un argument, un entier de **0 à 255** : `exit 3`, `exit $code`.
- Refusés avec un message, le shell continuant et la ligne échouant :
  - `exit abc` : `exit: invalid exit code "abc"` ;
  - `exit 256`, `exit -1` : `exit: the exit code must be between 0 and 255, not 256` ;
  - `exit 1 2` : `exit` prend un seul argument.

### 3.4 Jobs en cours à la sortie

- Quand on quitte le shell (`exit` sous l'une de ses formes, ou Ctrl+D) alors que `jobs` montre des jobs en cours
  (feature 39), le shell **ne quitte pas** : il affiche ce qui continuerait et ce qui serait arrêté, par exemple
  `1 program started with & keeps running, 1 abandoned command will be stopped: exit again to leave (jobs lists them)`.
  Seule la partie utile est affichée (`2 programs started with & keep running: exit again to leave (jobs lists them)`).
  Le message est traduit en français avec `POWERJ_LANG=fr` (feature 63).
- Un **second `exit` ou Ctrl+D**, sur la ligne qui suit l'avertissement, quitte le shell : les programmes lancés avec `&`
  continuent de tourner, les commandes abandonnées s'arrêtent avec la JVM. Toute autre ligne entre les deux réarme
  l'avertissement.
- L'`exit` qui avertit ne change ni `$?`, ni `$exit`, ni `$last` : le second `exit` sans argument rend le code de la
  dernière commande d'avant. Les instructions qui le suivent sur la ligne ne s'exécutent pas.
- Pas d'avertissement quand personne ne peut répondre : fin de stdin, terminal perdu, signal, `exit` dans `profile.pj`
  ou dans un handler, script et `-c` (feature 09).

### 3.5 Ce que `exit` fait à la ligne en cours

Comme en v1 : les instructions qui suivent `exit` sur la ligne ne s'exécutent pas (`exit; "après"` n'affiche rien) ; le
shell se termine quand la ligne est finie, sans handler `line-end` pour elle.

### 3.6 `System.exit` et apparentés

`System.exit(n)`, `Runtime.getRuntime().exit(n)` et `Runtime.getRuntime().halt(n)` sont interceptés, quelle que soit la
forme de l'appel (appel direct, référence de méthode `System::exit`, lambda, `Method.invoke`), et valent `exit n` :
mêmes bornes (un code hors de 0 à 255 est une erreur de l'appel, le shell continue), même avertissement (3.4). Comme en
v1, l'instruction en cours va jusqu'au bout, les suivantes ne s'exécutent pas, et le dernier code demandé l'emporte. Un
`MethodHandle`, du code natif ou un module tiers ne sont pas vus : c'est une protection contre les accidents, pas un bac
à sable (feature 34).

### 3.7 Ce qui se passe à la sortie, dans l'ordre

1. Les handlers `job-end` des jobs déjà terminés tournent (feature 10).
2. Les handlers `exit` tournent, du dernier déclaré au premier ; un handler qui appelle `exit n` change le code de
   retour. Après un signal, ils ont au plus **`$powerj.exitTimeout`** (3.8) ; sinon, ils n'ont pas de timeout
   (feature 10).
3. Le terminal est restauré (feature 61). L'historique est déjà écrit, après chaque commande.
4. Le processus se termine : les programmes lancés avec `&` continuent, les commandes abandonnées s'arrêtent avec la JVM.

**Les handlers `exit` tournent une seule fois, quelle que soit la façon dont le shell se termine** (comme en v1) :

- **Fin normale** (`exit` sous toutes ses formes, Ctrl+D, fin de stdin, terminal perdu, fin d'un script) : ils tournent
  dans le flux du shell, avant que le processus se termine, dans l'ordre ci-dessus.
- **Toute autre fin de la JVM** (signal, `System.exit` appelé par un module tiers ou un `MethodHandle`, que PowerJ
  n'intercepte pas) : PowerJ a **un seul shutdown hook**. Il arrête la ligne en cours comme Ctrl+C, lance les handlers
  qui n'ont pas encore tourné, du dernier déclaré au premier, dans un thread qu'il n'attend pas au-delà de
  `$powerj.exitTimeout`, puis restaure le terminal. Le code de retour est déjà fixé : `exit n` ne le change pas.
- Rien ne tourne après `SIGKILL`, un crash de la JVM ou une coupure de courant, comme en bash.

PowerJ n'enregistre pas un shutdown hook Java par handler : la JVM les démarrerait ensemble, sans ordre, en même temps
que la restauration du terminal, et un handler ne pourrait plus ni changer le code ni être arrêté (04-D7). Pour la même
raison, **`Runtime.getRuntime().addShutdownHook(…)` tapé dans le shell est refusé**, avec un message qui renvoie vers
`on-event exit` (feature 34) :
`addShutdownHook is not allowed in PowerJ: use on-event exit { … } --name <name> to run code when the shell ends`.

### 3.8 Propriété de `$powerj`

| Propriété | Type | Accès | Défaut | Rôle |
|---|---|---|---|---|
| `exitTimeout` | `Duration` | lecture, écriture | 3 s | Temps laissé aux handlers `exit` après un signal (`SIGTERM`, `SIGHUP`), compté depuis le signal ; au-delà, le processus se termine sans les attendre. De 1 ms à 30 s, comme en v1 ; le setter refuse une valeur hors bornes. Remplace `POWERJ_EXIT_TIMEOUT_MS`. |

## 4. Critères d'acceptation

- `exit` après une ligne réussie rend 0 ; `sh -c "exit 3"` puis `exit` rend 3 ; `Files.readString(Path.of("absent"))`
  puis `exit` rend 1 ; `sleep 60` puis Ctrl+C puis `exit` rend 130 ; même chose avec Ctrl+D à la place de `exit`.
- `sh -c "exit 3"` puis une ligne vide puis `exit` rend 3 ; `sh -c "exit 3"; exit` rend 3.
- `exit 0` et `exit 255` sont acceptés ; `exit 256`, `exit -1`, `exit abc` et `exit 1 2` affichent une erreur et le
  shell continue ; `System.exit(300)` affiche une erreur et le shell continue.
- `exit; "après"` n'affiche rien et termine le shell.
- `sleep 60 &` puis `exit` affiche `1 program started with & keeps running: exit again to leave (jobs lists them)` et
  le shell continue ; un second `exit` le quitte et `sleep` tourne encore ; `sleep 60 &`, `exit`, `ls`, `exit` avertit
  deux fois.
- Après une commande abandonnée (feature 03), `exit` avertit que la commande sera arrêtée ; un second `exit` quitte.
- `sleep 60 &`, puis `sh -c "exit 3"`, puis `exit` (avertissement), puis `exit` rend 3 : l'`exit` qui avertit ne
  change pas le code.
- Sans jobs, Ctrl+D sur une ligne vide quitte aussitôt ; sur une ligne non vide, il efface le caractère sous le curseur.
- `echo 'sleep 60 &' | powerj` ne demande rien et se termine.
- `$powerj.exitTimeout = Duration.ofMillis(500)` : après `SIGTERM`, un handler `exit` qui dort 60 s retarde la fin
  d'environ une demi-seconde ; `$powerj.exitTimeout = Duration.ofSeconds(31)` est refusé.
- `kill -TERM` au shell, avec `on-event exit { "bye" } --name bye` : `bye` s'affiche une fois, puis le terminal est
  restauré ; le code est 143.
- `Runtime.getRuntime().addShutdownHook(new Thread({ -> "x" }))` est refusé avec un message qui montre `on-event exit` ;
  il l'est aussi par une référence de méthode ou par `Method.invoke`.

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 03 (Ctrl+C)** : les commandes abandonnées, visibles dans `jobs`, sont annoncées par l'avertissement et
  s'arrêtent à la sortie.
- **Feature 07 (profil)** : `exit` dans `profile.pj`, sans avertissement.
- **Feature 09 (mode non interactif)** : la règle du code de la dernière commande est partagée ; bornes 0 à 255 pour
  `exit n` dans un script ; pas d'avertissement.
- **Feature 10 (handlers)** : handlers `exit`, signaux ; `POWERJ_EXIT_TIMEOUT_MS` devient `$powerj.exitTimeout`.
- **Feature 11 (sous-shell)** : l'effet d'`exit` dans `$( … )` reste à discuter.
- **Feature 34 (appels interceptés)** : `System.exit`, `Runtime.exit`, `Runtime.halt` vérifient les bornes 0 à 255 ;
  `Runtime.addShutdownHook` est intercepté et refusé (04-D8).
- **Feature 39 (jobs)** : l'avertissement à la sortie lit `jobs` ; les jobs survivent au shell.
- **Feature 61 (robustesse)** : restauration du terminal à la sortie.
- **Feature 63 (langue)** : le message d'avertissement existe en anglais et en français.

## 6. Questions ouvertes

Aucune.
