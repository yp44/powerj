# 05 — Répertoire courant : `cd`, `pwd`, `$pwd`

| | |
|---|---|
| **Statut** | 🗣️ En discussion |
| **Référence v1** | FR-04b (et FR-62 pour `~`, FR-82 pour les handlers `cd`, FR-83 pour le sous-shell) |
| **Code v1** | `powerj-core` : `Builtins.cd`, `Builtins.pwd`, `Session.changeDirectory` (handlers `cd`), `SessionState.changeDirectory` (résolution, vérifications), `AutomaticVariable.PWD`, `java.JavaInvoker` (conversion d'une string en `Path` ou `File`) |

## 1. Fonctionnement en v1

Principe : **le répertoire courant appartient au shell**, pas à la JVM. Java ne sait pas changer le répertoire de
travail de son processus : PowerJ garde le sien dans la session et le donne à ce qui sait l'utiliser.

### 1.1 Les commandes

| Commande | Effet |
|---|---|
| `cd <chemin>` | Change de répertoire : chemin absolu, relatif, `..`, `~` (feature 06), lecteur `D:` sous Windows. |
| `cd` | Va dans le dossier personnel, comme `cd ~`. |
| `cd -` | Revient au répertoire précédent ; n'affiche rien. |
| `pwd` | Renvoie le répertoire courant, un objet `Path`. |
| `$pwd` | Variable automatique : le même `Path`. |

- `cd` et `pwd` sont des commandes internes, pas des cmdlets. Le chemin de `cd` peut être une string ou un objet
  (`cd $proj`, où `$proj` est un `Path`).
- Le chemin est résolu par rapport au répertoire courant, rendu absolu et normalisé (`..` et `.` retirés), **sans
  résoudre les liens symboliques** : après `cd lien`, `$pwd` montre `…/lien`, et `cd ..` revient au parent du lien,
  comme `cd` (logique) de bash.
- `cd D:` va à la racine `D:\` (cmd.exe, lui, se souvient d'un répertoire courant par lecteur).
- La casse tapée est gardée : sous Windows, `cd c:\users` donne `c:\users` dans le prompt, pas `C:\Users`.
- Erreurs, le répertoire ne changeant pas : `cd: directory not found: x`, `cd: not a directory: x`,
  `cd: no previous directory` (pour `cd -` au démarrage), `cd: invalid path: x`, `cd: only one argument expected` ;
  `pwd: no arguments expected`.
- `cd` vers le répertoire courant ne déclenche pas les handlers `cd`, mais le répertoire précédent devient le courant.

### 1.2 Qui suit le répertoire courant

| Utilisateur | Suit `cd` ? |
|---|---|
| Les cmdlets (`ls x`, `cat notes.txt`, `rm build`) | Oui : leurs chemins relatifs partent du répertoire courant. |
| Les commandes natives (`git status`, `mvn package`) | Oui : elles démarrent dans le répertoire courant (`ProcessBuilder.directory`). |
| Les redirections (`> out.txt`) | Oui. |
| Les handlers `cd` (feature 10) | Ils tournent juste après le changement, avant l'instruction suivante de la ligne. |
| Le prompt (feature 01) | Oui. |
| **Les appels Java** (`Path.of("x")`, `Files.readString(…)`, `new File("x")`, une string convertie en `Path`) | **Non** : un chemin relatif part du répertoire où `powerj` a démarré (le répertoire de la JVM). |

Le dernier point est un piège. Si `powerj` a démarré dans `~` :

```text
[normal] ~> cd dev/projet
[normal] ~/dev/projet> Files.readString(Path.of("notes.txt"))
```

lit `~/notes.txt`, pas `~/dev/projet/notes.txt`. Il faut écrire `Files.readString($pwd.resolve("notes.txt"))`. La
spécification v1 le dit pour le sous-shell (FR-83) ; FR-04b laisse croire le contraire (« base for relative paths of
… Java calls going through PowerJ ») : seule la conversion d'une string en `Path` passe par PowerJ, et elle produit un
chemin relatif, résolu ensuite par la JVM.

### 1.3 Ce que les commandes natives voient

Le répertoire de travail du processus lancé est le bon. Mais PowerJ ne met pas à jour les variables d'environnement
`PWD` et `OLDPWD` : un programme lancé reçoit le `PWD` hérité du shell qui a lancé `powerj`, qui ne correspond plus au
répertoire courant après un `cd`. Les shells (`sh`, `bash`) le corrigent d'eux-mêmes ; un programme qui lit `PWD` sans
vérifier voit l'ancien répertoire.

### 1.4 Écarts et limites relevés pendant la revue

- **Les appels Java ne suivent pas `cd`** (1.2) : le piège le plus probable pour un shell Java.
- `PWD` et `OLDPWD` ne sont pas mis à jour pour les commandes natives (1.3).
- La casse tapée est gardée sur les systèmes de fichiers insensibles à la casse (Windows, macOS) : le prompt peut
  montrer `~/documents` pour `~/Documents`.
- Pas de pile de répertoires (`pushd`, `popd`, `dirs`), pas de `CDPATH`, pas d'« auto-cd » (taper un nom de dossier
  pour y aller).

## 2. Décision et justification

*À rédiger après la discussion.*

## 3. Spécification v2

*À rédiger après la discussion.*

## 4. Critères d'acceptation

*À rédiger après la discussion.*

## 5. Impacts (autres features, compatibilité, migration)

- **Feature 01 (prompt)** : le chemin du prompt est celui de `$pwd`.
- **Feature 06 (tilde)** : `cd ~`, `cd` sans argument.
- **Feature 09 (mode non interactif)** : l'option `--cd` fixe le répertoire courant de départ.
- **Feature 10 (handlers)** : les handlers `cd`.
- **Feature 11 (sous-shell)** : un `cd` dans `$( … )` ne change pas le répertoire du shell.
- **Feature 30 et suivantes (interop Java)** : chemins relatifs des appels Java (question 1).
- **Feature 67 (architecture)** : la solution technique de la question 1.

## 6. Questions ouvertes

1. **Les appels Java doivent-ils suivre `cd` ?**
   - (a) Non, comme en v1 : on documente le piège et `$pwd.resolve("x")`.
   - (b) Oui : dans une ligne, un chemin Java relatif part de `$pwd` pour toutes les opérations de `java.nio.file`
     (`Files.*`, `toAbsolutePath()`…), sans que `Path.of("x")` change (il s'affiche toujours `x`, et
     `$dir.resolve(Path.of("x"))` reste sous `$dir`). Piste technique, à valider par un prototype : un
     `FileSystemProvider` par défaut qui enveloppe celui de la plateforme (propriété
     `java.nio.file.spi.DefaultFileSystemProvider`, documentée par le JDK, que le lanceur de PowerJ fixe). Limites :
     l'ancienne API `java.io` (`new File("x").exists()`, `new FileInputStream("x")`) et
     `System.getProperty("user.dir")` restent sur le répertoire de démarrage.
2. **`PWD` et `OLDPWD`** : les donner, à jour, aux commandes natives lancées, comme bash ?
3. **`cd -`** : afficher le répertoire où l'on arrive, comme bash, ou rien, comme la v1 (le prompt le montre déjà) ?
4. **Casse réelle** : sous Windows et macOS, montrer les noms de dossiers avec leur casse réelle (`cd c:\users` donne
   `C:\Users`) ?
5. **Pile de répertoires** (`pushd`, `popd`, `dirs`) : en v2, ou pas ?
