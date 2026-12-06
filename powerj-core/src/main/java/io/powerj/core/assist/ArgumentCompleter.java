package io.powerj.core.assist;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;

import io.powerj.core.assist.Completions.Candidate;
import io.powerj.core.assist.Completions.Result;
import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.command.ModuleLoader;
import io.powerj.core.command.OptionBinder;
import io.powerj.core.i18n.Messages;
import io.powerj.core.runtime.CommandCatalog;
import io.powerj.core.runtime.EventHandler;
import io.powerj.core.runtime.OnEvent;
import io.powerj.core.runtime.ShellEvent;

/** Suggestions for the arguments of a command: options (FR-22), their values (FR-23) and paths (FR-25). */
final class ArgumentCompleter {

    private final CommandCatalog catalog;
    private final PathCompleter paths;
    private final PackageCompleter packages;

    ArgumentCompleter(CommandCatalog catalog, PathCompleter paths, PackageCompleter packages) {
        this.catalog = catalog;
        this.paths = paths;
        this.packages = packages;
    }

    Result arguments(String line, Frame frame, int cursor) {
        int wordStart = cursor;
        while (wordStart > frame.stageStart() && !isArgumentBoundary(line.charAt(wordStart - 1))) {
            wordStart--;
        }
        String word = line.substring(wordStart, cursor);
        List<String> words = LineText.splitWords(line.substring(frame.stageStart(), wordStart));
        String command = words.getFirst();
        boolean forceNative = command.startsWith("^");
        String name = forceNative ? command.substring(1) : command;
        var cmdlet = forceNative ? Optional.<CmdletRegistry.Registered>empty() : catalog.cmdlet(name);

        if (name.equals("import")) {
            return packages.imports(wordStart, word);
        }
        if (!forceNative && name.equals("mod-load")) {
            return paths.paths(line, wordStart, cursor, ModuleLoader::isModuleFile); // a module: a folder or a jar
        }
        if (!forceNative && name.equals(OnEvent.NAME)) {
            return onEvent(word, wordStart, words, cursor);
        }
        if (cmdlet.isPresent()) {
            List<OptionBinder.OptionSpec> specs = OptionBinder.specs(cmdlet.get().parameters());
            if (word.startsWith("-")) {
                return new Result(wordStart, word, options(cmdlet.get(), specs, words));
            }
            Optional<OptionBinder.OptionSpec> expecting = valueOf(specs, words.getLast());
            if (expecting.isPresent()) {
                return optionValues(expecting.get(), line, wordStart, cursor);
            }
            // Textual positional parameter (often a path: ls docs), or one that says it takes paths (rm: a path or a
            // block); not for a block alone (where, map) or keys (sort, select).
            boolean pathPositional = specs.stream().anyMatch(s -> s.isPositional()
                    && (s.component().getType() == Path.class || s.component().getType() == String.class
                        || isPathList(s) || s.isList() && s.component().getGenericType().getTypeName().contains("String")
                        || s.isPath()));
            return pathPositional ? paths.paths(line, wordStart, cursor) : Result.none(cursor);
        }
        if (!forceNative && catalog.builtinNames().contains(name) && !name.equals("cd")) {
            return Result.none(cursor);
        }
        return paths.paths(line, wordStart, cursor); // cd and native commands: paths (FR-25)
    }

    /**
     * {@code on-event} (FR-82): its options, the events after {@code --event} or as the first argument (several separated
     * by commas), and for {@code --remove} the events and the names of the handlers.
     */
    private Result onEvent(String word, int wordStart, List<String> words, int cursor) {
        if (word.startsWith("-")) {
            List<Candidate> candidates = new ArrayList<>();
            for (var spec : OptionBinder.specs(OnEvent.Parameters.class)) {
                String option = "--" + spec.longName();
                if (words.stream().noneMatch(w -> w.equals(option) || w.startsWith(option + "="))) {
                    candidates.add(new Candidate(option, option, Messages.get("onEvent.option." + spec.longName()),
                            true));
                }
            }
            return new Result(wordStart, word, candidates);
        }
        String last = words.getLast();
        if (last.equals("--remove")) {
            List<Candidate> candidates = new ArrayList<>();
            ShellEvent.names().forEach(event -> candidates.add(new Candidate(event, event, "", true)));
            catalog.session().eventHandlers().list().stream().map(EventHandler::name).filter(Objects::nonNull).distinct()
                    .forEach(handler -> candidates.add(new Candidate(handler, handler, "", true)));
            return new Result(wordStart, word, candidates);
        }
        if (!eventExpected(words)) {
            return Result.none(cursor);
        }
        String typed = word.substring(word.lastIndexOf(',') + 1);
        String before = word.substring(0, word.length() - typed.length()); // exit,
        List<Candidate> candidates = new ArrayList<>();
        ShellEvent.names().forEach(event -> candidates.add(new Candidate(before + event, event, "", true)));
        return new Result(wordStart, word, candidates);
    }

    /** After {@code --event}, or where the first positional argument of {@code on-event} goes: the event. */
    private static boolean eventExpected(List<String> words) {
        Set<String> valued = Set.of("--event", "--action", "--name", "--remove", "--type");
        for (int i = 1; i < words.size(); i++) {
            String word = words.get(i);
            if (valued.contains(word)) {
                if (i == words.size() - 1) {
                    return word.equals("--event"); // the value of this option is typed now
                }
                i++;
            } else if (word.startsWith("--event=") || !word.startsWith("-")) {
                return false; // the event is already there
            }
        }
        return true;
    }

    private static boolean isArgumentBoundary(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '|' || c == ';' || c == '(' || c == '>';
    }

    private static boolean isPathList(OptionBinder.OptionSpec spec) {
        return spec.isList() && spec.component().getGenericType().getTypeName().contains("Path");
    }

    /** Options of the cmdlet, excluding those already typed (FR-22). */
    private static List<Candidate> options(CmdletRegistry.Registered cmdlet, List<OptionBinder.OptionSpec> specs,
                                           List<String> words) {
        List<Candidate> candidates = new ArrayList<>();
        for (var spec : specs) {
            if (spec.isPositional() && spec.shortName() == '\0' && !spec.isFlag()) {
                continue; // purely positional
            }
            boolean used = words.stream().anyMatch(w -> w.equals("--" + spec.longName())
                    || w.startsWith("--" + spec.longName() + "=")
                    || (spec.shortName() != '\0' && groupsLetter(w, spec.shortName(), false)));
            if (!used || spec.isList()) {
                String label = "--" + spec.longName() + (spec.shortName() != '\0' ? ", -" + spec.shortName() : "");
                candidates.add(new Candidate("--" + spec.longName(), label,
                        cmdlet.optionDescription(spec.longName(), spec.description()), true));
            }
        }
        if (words.stream().noneMatch(w -> w.startsWith("--on-error"))) {
            candidates.add(new Candidate("--on-error", "--on-error", Messages.get("completion.onError"), true));
        }
        candidates.add(new Candidate("--help", "--help", Messages.get("completion.help"), true));
        return candidates;
    }

    /**
     * Is {@code word} a group of short options ({@code -ra}) that holds {@code letter}, or ends with it? Not a regular
     * expression built from the letter: {@code ?} or {@code .} as a short name would break it.
     */
    private static boolean groupsLetter(String word, char letter, boolean last) {
        if (word.length() < 2 || word.charAt(0) != '-' || word.indexOf('-', 1) >= 0) {
            return false;
        }
        return last ? word.charAt(word.length() - 1) == letter : word.indexOf(letter, 1) >= 0;
    }

    /** Option expecting a value, designated by the last typed word ({@code --filter}, {@code -f}). */
    private static Optional<OptionBinder.OptionSpec> valueOf(List<OptionBinder.OptionSpec> specs, String word) {
        for (var spec : specs) {
            if (spec.isFlag()) {
                continue;
            }
            if (word.equals("--" + spec.longName())
                    || (spec.shortName() != '\0' && groupsLetter(word, spec.shortName(), true))) {
                return Optional.of(spec);
            }
        }
        return Optional.empty();
    }

    /** Values of an option according to its type (FR-23): enum constants, paths. */
    private Result optionValues(OptionBinder.OptionSpec spec, String line, int start, int cursor) {
        Class<?> type = spec.component().getType();
        if (type.isEnum()) {
            List<Candidate> candidates = new ArrayList<>();
            for (Object constant : type.getEnumConstants()) {
                String value = ((Enum<?>) constant).name().toLowerCase(Locale.ROOT);
                candidates.add(new Candidate(value, value, "", true));
            }
            return new Result(start, line.substring(start, cursor), candidates);
        }
        if (type == Path.class || isPathList(spec)) {
            return paths.paths(line, start, cursor);
        }
        return Result.none(cursor);
    }
}
