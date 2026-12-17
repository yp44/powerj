# PowerJ v2 — Spécification

> Document rédigé en français, à la demande du commanditaire, comme l'[audit v2](../docs/AUDIT-v2-2026-11-14.md) et la
> [revue d'architecture](../docs/REVUE-ARCHITECTURE.md) (le reste du dépôt est en anglais, voir l'ADR 0008 et
> `CONTRIBUTING.md`).
>
> **Les termes techniques s'écrivent en anglais**, comme les emploient les développeurs en France (décision D-11) :
> **thread** et non « fil », **prompt** et non « invite », **handler** et non « gestionnaire »… La liste est dans la
> section [Vocabulaire](#vocabulaire). Le reste du texte est en français.

> **La v2 ne garde pas la compatibilité avec la v1** (décision D-07) : une commande, une variable, un réglage ou un
> fichier de la v1 peut changer ou disparaître, sans avertissement ni mécanisme de migration.

Ce répertoire contient la spécification de la **v2 de PowerJ**. Elle est construite **feature par feature**, à partir de
la v1 telle qu'elle est construite : [`docs/SPECIFICATION.md`](../docs/SPECIFICATION.md) version 0.11
(`0.2.0-SNAPSHOT`), au commit `92b04f6` de `main`.

Ce fichier est le **sommaire** : il liste toutes les features de PowerJ et renvoie vers la fiche de spécification v2 de
chacune. Une fiche est écrite quand la feature a été discutée ; tant qu'elle ne l'est pas, son lien ne mène encore nulle
part.

## Méthode

Pour chaque feature, dans l'ordre du sommaire (ou dans un autre ordre si on le décide) :

1. **État actuel** — comment la feature fonctionne et est implémentée en v1 : comportement, code, tests, limites connues.
2. **Décision** — on la conserve telle quelle, on la fait évoluer, on la supprime ; ou c'est une feature nouvelle.
3. **Fiche v2** — la fiche `NN-….md` est écrite (gabarit ci-dessous) et son statut est mis à jour dans le sommaire.

Les **issues GitHub ne sont pas prises en compte** : la v2 part de ce que le code et la spécification v1 font, pas du
backlog.

### Statuts

| Statut | Signification |
|---|---|
| ⏳ À discuter | La feature n'a pas encore été passée en revue. |
| 🗣️ En discussion | La revue est commencée, la décision n'est pas prise. |
| ✅ Conservée | Le comportement v1 est repris tel quel en v2. |
| 🔄 Évolue | La feature est reprise et modifiée (la fiche dit en quoi). |
| ➕ Nouvelle | La feature n'existe pas en v1. |
| ❌ Supprimée | La feature n'existe plus en v2 (la fiche dit pourquoi et par quoi la remplacer). |
| 🚫 Annulée | Piste pour la v2 écartée : elle n'existe pas en v1 et ne sera pas faite. Aucune fiche n'est écrite. |

### Vocabulaire

Les termes techniques s'écrivent en anglais, comme les emploient les développeurs en France (décision D-11).

| Terme employé | Au lieu de |
|---|---|
| thread, virtual thread, platform thread | fil, fil virtuel, fil plateforme |
| stack, stack trace | pile, pile d'appels |
| prompt, transient prompt, continuation prompt | invite, invite transitoire, invite de continuation |
| handler | gestionnaire (d'événement) |
| timeout | délai (maximal) |
| string | chaîne (de caractères) |
| logs | journal |
| queue | file d'attente |
| I/O, stdin, stdout, stderr | entrées-sorties, entrée standard, sortie standard, sortie d'erreur |

Restent en français les mots que les développeurs emploient couramment en français : saisie, historique, complétion,
raccourci, sous-shell, crochet, accolade, superviseur, délai de grâce, arrière-plan, premier plan.

### Gabarit d'une fiche

```markdown
# NN — Titre de la feature

| | |
|---|---|
| **Statut** | ✅ Conservée · 🔄 Évolue · ➕ Nouvelle · ❌ Supprimée |
| **Référence v1** | FR-xx, fiche de recette, plan, ADR |
| **Code v1** | classes et modules principaux |

## 1. Fonctionnement en v1
## 2. Décision et justification
## 3. Spécification v2
## 4. Critères d'acceptation
## 5. Impacts (autres features, compatibilité, migration)
## 6. Questions ouvertes
```

---

## Sommaire des features

### A. Shell et cycle de vie d'une session

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 01 | [Démarrage, bannière et prompt](01-demarrage-et-prompt.md) | Bannière, prompt `PJ <dir>> `, prompt configurable `$prompt`, `$ansi`, `$POWERJ_MODE_CURRENT`, timeout `POWERJ_PROMPT_TIMEOUT_MS` | FR-01, FR-79 | 🔄 Évolue |
| 02 | [Saisie multi-ligne](02-saisie-multi-ligne.md) | Continuation prompt `>> ` après `\|`, `&&`, `\|\|`, ou un bloc, une parenthèse, une string ouverts | FR-02 | 🔄 Évolue |
| 03 | [Interruption et annulation (Ctrl+C)](03-interruption-et-annulation.md) | Annulation en trois niveaux : coopérative, interruption des threads et des processus, abandon au second Ctrl+C | FR-03, FR-57 | 🔄 Évolue |
| 04 | [Sortie du shell](04-sortie-du-shell.md) | Ctrl+D, `exit [code]`, `System.exit` traité comme `exit`, commandes abandonnées terminées | FR-04, FR-58 | 🔄 Évolue |
| 05 | [Répertoire courant : `cd`, `pwd`, `$cwd`](05-repertoire-courant.md) | Commandes intégrées `cd`, `cd -`, `pwd` ; répertoire courant propre au shell | FR-04b | 🗣️ En discussion |
| 06 | [Tilde `~`](06-tilde.md) | Expansion de `~` dans les mots sans guillemets, d'après `HOME`, `USERPROFILE`, `user.home` | FR-62 | ⏳ À discuter |
| 07 | [Profil de démarrage `profile.pj`](07-profil-de-demarrage.md) | Fichier exécuté au démarrage du shell interactif, `--no-profile`, `$profile` | FR-63 | ⏳ À discuter |
| 08 | [Enchaînement de commandes](08-enchainement-de-commandes.md) | `;`, `&&`, `\|\|`, `&` ; définition du succès d'une commande | FR-04c | ⏳ À discuter |
| 09 | [Mode non interactif](09-mode-non-interactif.md) | `powerj -c`, scripts `.pj`, `$args`, stdin en pipeline, options `--cd`, `--debug`, `--no-profile`, `--version` | FR-04d | ⏳ À discuter |
| 10 | [Handlers d'événements `on-event`](10-handlers-d-evenements.md) | Événements `exit`, `int`, `err`, `cd`, `line-start`, `line-end`, `job-end` ; nommage, remplacement, ordre d'exécution | FR-82 | ⏳ À discuter |
| 11 | [Sous-shell `$( … )`](11-sous-shell.md) | Liste d'instructions exécutée sur une copie de l'état du shell, valeur, succès, handlers propres | FR-83 | ⏳ À discuter (voir D-10) |

### B. Édition de ligne et modes interactifs

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 12 | [Édition de ligne](12-edition-de-ligne.md) | Raccourcis Emacs (JLine) | FR-05 | ⏳ À discuter |
| 13 | [Historique](13-historique.md) | Navigation par préfixe, Ctrl+R, persistance, taille, doublons, ligne commençant par un espace, `history`, `!!`, `!n`, `!texte` | FR-06, FR-07, FR-09 à FR-11 | ⏳ À discuter |
| 14 | [Coloration syntaxique](14-coloration-syntaxique.md) | Couleurs des cmdlets, commandes natives, commandes inconnues, options, strings, variables | FR-08 | ⏳ À discuter |
| 15 | [Complétion (Tab)](15-completion.md) | Commandes, options, valeurs, chemins, propriétés, variables, Java (paquets, classes, membres) | FR-21 à FR-26, FR-24b | ⏳ À discuter |
| 16 | [Mode aperçu (Alt+V)](16-mode-apercu.md) | Évaluation en arrière-plan pendant la frappe, ensemble d'appels autorisés, limites par étage et timeout | FR-66 | ⏳ À discuter |
| 17 | [Mode perf (Alt+P) et `perf`](17-mode-perf.md) | Où un pipeline passe son temps : mesure par étage, profilage JFR | FR-76 | ⏳ À discuter |

### C. Commandes et paramètres

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 18 | [Nommage et résolution des commandes](18-nommage-et-resolution.md) | Noms courts, ordre de résolution, préfixe `^`, `which`, collisions `module:nom`, « did you mean » | FR-12 à FR-17 | ⏳ À discuter |
| 19 | [Sensibilité à la casse](19-sensibilite-a-la-casse.md) | Le shell compare tout à l'identique, sauf ce que décide le système ou ce que demande l'utilisateur | FR-12, ADR 0012 | ⏳ À discuter |
| 20 | [Syntaxe des options et liaison des paramètres](20-options-et-parametres.md) | Options Unix, `--`, littéraux d'unités, conversion vers le type déclaré, validation | FR-18 à FR-20 | ⏳ À discuter (voir D-08) |
| 21 | [Conventions communes des cmdlets](21-conventions-des-cmdlets.md) | Lettres d'options réservées, `String` reçue du pipeline (fichier ou texte), `--property`, `--on-error` | FR-18b, FR-42, §3.9 | ⏳ À discuter |

### D. Modèle objet et langage

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 22 | [Modèle objet et accès aux propriétés](22-modele-objet.md) | Tout objet Java dans le pipeline, propriétés (record, getter, champ, `Map`), opérateur `*.`, indexation | FR-27, FR-28 | ⏳ À discuter |
| 23 | [Affichage par défaut et formatage](23-affichage-et-formatage.md) | Table ou liste selon le type, `@Display`, `Row`, `Map`, scalaires, tailles, dates et durées | FR-30 | ⏳ À discuter |
| 24 | [Déroulage des collections](24-deroulage-des-collections.md) | `Iterable`, tableaux, `Stream`, `Iterator`, `Optional` émis élément par élément ; conservés dans une affectation | FR-30b | ⏳ À discuter |
| 25 | [Variables et variables automatiques](25-variables.md) | `$x = …`, `$_`, `$last`, `$exit`, `$?`, `$errors`, `$debug`, `$profile`, `$args`, `$pwd` (devenu `$cwd`, 05-D5) | FR-31 | ⏳ À discuter (voir D-12) |
| 26 | [Littéraux, strings et mots](26-litteraux-strings-et-mots.md) | Strings à échappements Java, interpolation, blocs de texte, caractères, nombres, listes, arguments sans guillemets, mots composés | FR-32, FR-32b, FR-32c | ⏳ À discuter (voir D-08, D-10) |
| 27 | [Opérateurs et expressions](27-operateurs-et-expressions.md) | Syntaxe Java dans `{ }`, comparaisons, arithmétique sur les unités, `now` | FR-33 | ⏳ À discuter (voir D-08) |
| 28 | [Blocs, lambdas, appel de bloc et variables locales](28-blocs-et-lambdas.md) | `{ … }` et `x -> …`, `$_`, `$f(a, b)`, `var`, `return`, réaffectation à la Java | FR-33b, FR-80, FR-81 | ⏳ À discuter |
| 29 | [Redirections](29-redirections.md) | `>`, `>>`, `2>`, `2>&1` hors des blocs | FR-34 | ⏳ À discuter |

### E. Interopérabilité Java

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 30 | [Appels Java](30-appels-java.md) | Méthodes et champs statiques, `new`, méthodes d'instance, règle lexicale qui distingue une expression d'une commande | FR-46, FR-48, FR-49 | ⏳ À discuter |
| 31 | [Imports](31-imports.md) | Paquets du JDK importés par défaut, `import` de session | FR-47 | ⏳ À discuter |
| 32 | [Conversions, surcharges et casts](32-conversions-et-surcharges.md) | Conversion des valeurs vers les types des paramètres, varargs, choix de la surcharge la plus spécifique, `[type] x` | FR-50 | ⏳ À discuter |
| 33 | [Lambdas et références de méthodes vers les interfaces fonctionnelles](33-interfaces-fonctionnelles.md) | Blocs, lambdas et `Classe::méthode` passés là où Java attend `Predicate`, `Function`, `Comparator`… | FR-51 | ⏳ À discuter |
| 34 | [Portée, sécurité et appels interceptés](34-portee-et-securite-java.md) | API publique du JDK seule, pas de `setAccessible`, `System.exit` et `System.setOut` interceptés | FR-52, FR-58 | ⏳ À discuter |
| 35 | [Introspection](35-introspection.md) | `help members`, `help <classe>` | FR-29, FR-54 | ⏳ À discuter |

### F. Commandes natives

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 36 | [Exécution des commandes natives](36-execution-des-commandes-natives.md) | Les flux restent des flux : sortie héritée, lignes `String` vers une cmdlet, octets de natif à natif, objets vers l'entrée d'un natif | FR-37 | ⏳ À discuter |
| 37 | [Métadonnées d'exécution](37-metadonnees-d-execution.md) | `NativeRun` dans `$last`, `$exit`, `$?` | FR-38 | ⏳ À discuter |
| 38 | [Programmes interactifs et graphiques](38-programmes-interactifs-et-graphiques.md) | Console laissée au programme (vim, ssh…), applications graphiques Windows détachées | FR-39b, FR-39 | ⏳ À discuter |
| 39 | [Exécution en arrière-plan et `jobs`](39-arriere-plan-et-jobs.md) | `cmd &`, groupe de processus propre, `[1] done …`, `jobs` | FR-75 | ⏳ À discuter |
| 40 | [Encodage des commandes natives](40-encodage-des-commandes-natives.md) | `POWERJ_NATIVE_ENCODING`, `POWERJ_NATIVE_ENCODING_<NOM>`, page de code de la console Windows | FR-40b | ⏳ À discuter |
| 41 | [Arguments et jokers](41-arguments-et-jokers.md) | Passage des arguments, jokers des programmes natifs (Linux, macOS) et des cmdlets, `POWERJ_GLOB_IGNORE_CASE` | FR-40 | ⏳ À discuter |

### G. Cmdlets intégrées

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 42 | [`ls`](42-ls.md) | Lister les fichiers (`FileEntry`) : récursion, profondeur, filtre, fichiers cachés, dossiers ou fichiers seuls, parcours parallèle | FR-35 | ⏳ À discuter |
| 43 | [`grep`](43-grep.md) | Chercher une expression régulière dans des fichiers ou du texte (`GrepMatch`) | FR-64 | ⏳ À discuter |
| 44 | [`cat`](44-cat.md) | Lire des fichiers : lignes, lignes numérotées, contenu entier | FR-65 | ⏳ À discuter |
| 45 | [`where`](45-where.md) | Filtrer par bloc ou par la forme courte `propriété opérateur valeur` | FR-36 | ⏳ À discuter |
| 46 | [`map`](46-map.md) | Transformer chaque objet | FR-36c | ⏳ À discuter |
| 47 | [`collect`](47-collect.md) | Rassembler les objets en une liste | FR-36d | ⏳ À discuter |
| 48 | [`env` et environnement de session](48-env.md) | Lister, définir, supprimer les variables de l'environnement de la session (`EnvVar`) | FR-36b | ⏳ À discuter |
| 49 | [`sort`](49-sort.md) | Trier par propriétés ou par bloc | FR-67 | ⏳ À discuter |
| 50 | [`first`, `last`, `range`](50-first-last-range.md) | Tranches du pipeline ; arrêt de l'étage précédent | FR-68, FR-68b | ⏳ À discuter |
| 51 | [`select`](51-select.md) | Choisir et calculer des colonnes (`Row`) | FR-69 | ⏳ À discuter |
| 52 | [`count`, `measure`](52-count-measure.md) | Compter, agréger (somme, moyenne, min, max) | FR-70 | ⏳ À discuter |
| 53 | [`group`](53-group.md) | Grouper les objets par clé (`Group`) | FR-71 | ⏳ À discuter |
| 54 | [`join`](54-join.md) | Jointure interne ou externe de deux sources par clé | FR-78 | ⏳ À discuter |
| 55 | [Opérations sur les fichiers](55-operations-sur-les-fichiers.md) | `mkdir`, `touch`, `cp`, `mv`, `rm` ; copie et suppression parallèles ; chemins protégés | FR-72, FR-72b | ⏳ À discuter |
| 56 | [Conversions JSON et CSV](56-json-et-csv.md) | `to-json`, `from-json`, `to-csv`, `from-csv` (écrits en interne, ADR 0009) | FR-73 | ⏳ À discuter |
| 57 | [Processus : `ps`, `kill`](57-ps-kill.md) | Lister les processus (`ProcessEntry`), les arrêter | FR-74 | ⏳ À discuter |
| 58 | [Fenêtre `grid` et module optionnel `powerj-fx`](58-grid-powerj-fx.md) | Table JavaFX : tri, filtre, chargement progressif, sélection, `--pass-thru`, `--wait` | FR-77 | ⏳ À discuter |

### H. Erreurs, aide et robustesse

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 59 | [Erreurs](59-erreurs.md) | Erreurs bloquantes et non bloquantes, `$errors`, exceptions Java en forme courte, mode debug | FR-41, FR-43, FR-53 | ⏳ À discuter |
| 60 | [Aide](60-aide.md) | `help`, `help <cmdlet>`, `<cmdlet> --help`, générés depuis les métadonnées | FR-45 | ⏳ À discuter |
| 61 | [Robustesse](61-robustesse.md) | Superviseur et `Outcome`, `OutOfMemoryError` avec réserve, `StackOverflowError`, terminal et historique toujours restaurés | FR-56, FR-59 | ⏳ À discuter |
| 62 | [Logs de diagnostic](62-logs-de-diagnostic.md) | `~/.powerj/logs/powerj.<n>.log`, rotation, toujours en anglais | FR-60 | ⏳ À discuter |
| 63 | [Internationalisation](63-internationalisation.md) | Messages en anglais et en français, résolution de la langue, fichiers de messages | FR-44, FR-61 | ⏳ À discuter |

### I. Extensibilité

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 64 | [API d'extension et modules tiers](64-api-d-extension-et-modules.md) | `powerj-api`, contrat `Cmdlet`, annotations, `ServiceLoader`, `ModuleLayer` par jar, `mod-load`, `mod-list`, consentement à l'accès natif | §4, FR-17 | ⏳ À discuter |

### J. Plateforme et socle technique

| # | Feature | Périmètre v1 | Réf. v1 | Statut |
|---|---|---|---|---|
| 65 | [Configuration](65-configuration.md) | Dossier `~/.powerj` (`POWERJ_HOME`), `config.properties`, `protected-paths`, variables `POWERJ_*` | §8 | ⏳ À discuter |
| 66 | [Plateformes, build et distribution](66-plateformes-build-et-distribution.md) | Windows, Linux, macOS ; jlink, jpackage, `powerj.exe` et installeur ; CI | §7, NFR-03 | ⏳ À discuter |
| 67 | [Architecture technique](67-architecture-technique.md) | Modules Maven et JPMS, couches du cœur, chaîne de traitement d'une ligne, pipeline en virtual threads, Java moderne, ADR | §5, §6, ADR 0001 à 0012 | ⏳ À discuter |
| 68 | [Exigences non fonctionnelles et stratégie de test](68-exigences-non-fonctionnelles-et-tests.md) | Démarrage, latence, mémoire, couverture ≥ 80 %, traçabilité FR-nn, recette manuelle | §9, §10 | ⏳ À discuter |

### K. Pistes pour la v2 (absentes de la v1)

Ces pistes viennent de la spécification v1 elle-même (pas des issues GitHub). On les discutera après le tour des
features existantes.

| # | Feature | Origine dans la spécification v1 | Statut |
|---|---|---|---|
| 69 | Langage de script : `if`, `foreach`, fonctions | Annoncé pour la v2 (§1.2, §11) | 🚫 Annulée (D-05) |
| 70 | [Alias utilisateur](70-alias.md) | Prévus dans l'ordre de résolution (FR-13) et la complétion (FR-21), jamais construits | ⏳ À discuter |
| 71 | [Cmdlets restées au backlog](71-cmdlets-du-backlog.md) | `tee`, `table`, `tree`, `http`, `ping`, `open` (§12.3) | ⏳ À discuter |
| 72 | [Questions ouvertes de la v1](72-questions-ouvertes-v1.md) | Thème de couleurs, signature du code, littéraux de dictionnaire, licence de l'API, désactivation de l'interop (§12.5) | ⏳ À discuter |

---

## Décisions transverses

| ID | Décision | Date |
|---|---|---|
| D-01 | La spécification v2 est rédigée en français. | 2026-12-15 |
| D-02 | Les issues GitHub ne sont pas prises en compte : la v2 part du code et de la spécification v1. | 2026-12-15 |
| D-03 | Le point de départ est la v1 au commit `92b04f6` de `main` (spécification v1 version 0.11). | 2026-12-15 |
| D-04 | La spécification v2 est développée sur la branche `powerj_v2`. | 2026-12-15 |
| D-05 | Pas de langage de script en v2 (`if`, `foreach`, fonctions) : la piste 69, annoncée par la spécification v1, est annulée. | 2026-12-15 |
| D-06 | PowerJ est un shell objet : la configuration du shell est regroupée dans un objet, la variable `$powerj` (`$powerj.prompt`…), et non dans des variables éparses. Elle contient la configuration (dont les réglages `POWERJ_*` de session et `$powerj.debug`) et des informations en lecture seule (`$powerj.version`, `$powerj.profile`) ; l'état d'exécution reste en variables automatiques (`$_`, `$?`, `$last`, `$exit`, `$errors`, `$cwd`, `$args`). `POWERJ_HOME`, `POWERJ_LANG` et `NO_COLOR` restent des variables d'environnement. Le détail est décidé feature par feature (première application : feature 01). | 2026-12-15 |
| D-07 | La v2 ne garde pas la compatibilité avec la v1 : pas d'avertissement ni de migration pour ce qui change ou disparaît. | 2026-12-15 |
| D-08 | Pas de littéraux d'unités en v2 : ni durées (`250ms`, `30s`, `5m`, `2h`, `7d`) ni tailles (`512b`, `2kb`, `1mb`, `1gb`, `1tb`). On écrit des appels Java : `Duration.ofSeconds(2)`, `1024 * 1024`, et une option de type `Duration` reçoit un tel appel (`kill --timeout Duration.ofSeconds(10)`). Ils compliquent le langage au début pour peu d'apport ; c'est cohérent avec un shell Java. Concerne surtout les features 20, 26 et 27. | 2026-12-15 |
| D-09 | `now` n'est plus un mot-clé du langage mais une **commande interne**, listée par `help`, qui renvoie `Instant.now()`. Dans une expression, elle s'écrit entre parenthèses, comme toute commande : `(now).minus(Duration.ofDays(7))`. Concerne les features 18, 26, 27 et 60. | 2026-12-15 |
| D-10 | **Pas d'interpolation dans les strings** en v2 : `"Hello $name"` est le texte `Hello $name`, et `$( … )` n'est pas évalué entre guillemets. On écrit `"Hello %s".formatted($name)` ou `String.format("Hello %s", $name)`, ou une concaténation. Concerne surtout les features 26 (strings, `\$`, blocs de texte) et 11 (sous-shell dans une string) ; le sort des mots composés hors guillemets (`$dir/out.txt`) est décidé avec la feature 26. | 2026-12-16 |
| D-11 | **Les termes techniques s'écrivent en anglais**, comme les emploient les développeurs en France : *thread* et non « fil », *prompt* et non « invite », *handler*, *timeout*, *string*, *logs*, *queue*, *I/O*… La liste est dans la section [Vocabulaire](#vocabulaire). | 2026-12-16 |
| D-12 | **Les variables automatiques sont en lecture seule** (`$_`, `$?`, `$last`, `$exit`, `$errors`, `$args`, `$cwd`…) : les affecter est refusé avec un message (`$cwd is read-only…`), au lieu de créer en silence une variable cachée par la variable automatique, comme en v1. Comme `$powerj` (feature 01). | 2026-12-17 |
