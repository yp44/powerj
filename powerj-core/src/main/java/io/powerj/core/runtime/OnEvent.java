package io.powerj.core.runtime;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import io.powerj.api.Option;
import io.powerj.core.command.OptionBinder;
import io.powerj.core.error.PjException;
import io.powerj.core.i18n.Messages;
import io.powerj.core.java.Applicable;
import io.powerj.core.java.JavaClasses;

/**
 * {@code on-event}: runs a block when something happens to the shell (specification FR-82). It follows the model of
 * {@code env}: without arguments it lists the handlers, with arguments it changes them.
 * <pre>
 * on-event exit { (rm -r $tmp) } --name tmp
 * on-event err --type IOException { e -> "I/O problem: " + e.error.message } --name io
 * on-event --event exit,int --action { "bye" } --name bye
 * on-event --remove tmp,io
 * on-event | where { $_.events.contains("exit") }
 * </pre>
 * Every handler has a name, unique in the session: declaring it again replaces it, and {@code --remove} takes names. The
 * arguments are bound as those of a cmdlet ({@link OptionBinder}): a positional argument can also be given by its name.
 * None has a short form: they are rare, or take a block (FR-18b).
 */
public final class OnEvent {

    /** The name of the command, as the user types it. */
    public static final String NAME = "on-event";

    /**
     * The environment variable that asks for a warning when a declaration replaces a handler: {@code true}. Any other
     * value, or none, the default, replaces it silently, and is never an error: a typo in the environment must not stop the
     * declarations of a script. Read at each declaration.
     */
    public static final String WARN_REPLACE_VARIABLE = "POWERJ_ON_EVENT_WARN_REPLACE";

    /**
     * The events that happen in a subshell {@code $( … )} (FR-83): its end, its {@code cd} and its failure. It is not a
     * line ({@code line-start}, {@code line-end}), its jobs end after it ({@code job-end}), and a Ctrl+C there is the
     * {@code exit} of the subshell with the signal {@code INT}.
     */
    static final Set<ShellEvent> SUBSHELL_EVENTS = EnumSet.of(ShellEvent.EXIT, ShellEvent.CD, ShellEvent.ERR);

    /** A name: a letter, then letters, digits, {@code _} or {@code -}; case-sensitive (ADR 0012). */
    private static final Pattern HANDLER_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

    /**
     * The arguments of {@code on-event}.
     *
     * @param event  the event, or several separated by commas: {@code exit}; written exactly (ADR 0012)
     * @param action the block to run; it receives the {@link Event} as its parameter, or as {@code $_}
     * @param name   the name of the handler, required: declaring a name that exists replaces its handler, keeping its place
     * @param remove names of handlers, separated by commas: removes them; a name that no handler has is skipped
     * @param type   for {@code err}: the handler runs only when the error of the line is an instance of one of these
     *               classes, separated by commas ({@code IOException,TimeoutException}), resolved with the imports
     */
    public record Parameters(@Option(position = 0) String event, @Option(position = 1) Object action,
                             @Option String name, @Option String remove, @Option String type) { }

    private OnEvent() {
    }

    /**
     * The command, which records where each handler is declared: {@code origin} gives the place of the running line, and
     * the warnings that {@link #WARN_REPLACE_VARIABLE} asks for go to {@code warnings}.
     */
    static Builtin builtin(Supplier<String> origin, Consumer<String> warnings) {
        return (args, session) -> run(OptionBinder.bind(NAME, Parameters.class, args), session.eventHandlers(),
                session.java(), origin.get(), session.environment(), warnings, session.subshell());
    }

    static List<Object> run(Parameters parameters, EventHandlers handlers, JavaClasses java, String origin,
                            Map<String, String> environment, Consumer<String> warnings) {
        return run(parameters, handlers, java, origin, environment, warnings, false);
    }

    /**
     * @param subshell the handlers are those of a subshell (FR-83): only the events of {@link #SUBSHELL_EVENTS}
     */
    static List<Object> run(Parameters parameters, EventHandlers handlers, JavaClasses java, String origin,
                            Map<String, String> environment, Consumer<String> warnings, boolean subshell) {
        if (parameters.remove() != null) {
            if (parameters.event() != null || parameters.action() != null || parameters.name() != null
                    || parameters.type() != null) {
                throw new PjException(Messages.get("onEvent.removeAlone"));
            }
            handlers.remove(names(parameters.remove()));
            return List.of();
        }
        if (parameters.event() == null && parameters.action() == null && parameters.name() == null
                && parameters.type() == null) {
            return new ArrayList<>(handlers.list());
        }
        if (parameters.event() == null) {
            throw new PjException(Messages.get("onEvent.eventExpected", String.join(", ", ShellEvent.names())));
        }
        Set<ShellEvent> events = events(parameters.event());
        if (subshell) {
            for (ShellEvent event : events) {
                if (!SUBSHELL_EVENTS.contains(event)) {
                    throw new PjException(Messages.get("subshell.eventRefused", event.text()));
                }
            }
        }
        Applicable action = action(parameters.action(), parameters.event());
        String name = parameters.name();
        if (name == null) {
            throw new PjException(Messages.get("onEvent.nameExpected", parameters.event()));
        }
        checkName(name);
        ErrorTypes type = null;
        if (parameters.type() != null) {
            if (!events.equals(Set.of(ShellEvent.ERR))) {
                throw new PjException(Messages.get("onEvent.typeOnlyForErr"));
            }
            type = types(parameters.type(), java);
        }
        boolean warn = warnOnReplace(environment);
        EventHandler replaced = handlers.declare(new EventHandler(name, new Events(events), type, action, origin));
        if (replaced != null && warn) {
            warnings.accept(Messages.get("onEvent.replaced", name, replaced.origin(), origin));
        }
        return List.of();
    }

    /** {@link #WARN_REPLACE_VARIABLE}, as the session's environment has it now: {@code true}, case-sensitive (ADR 0012). */
    private static boolean warnOnReplace(Map<String, String> environment) {
        String value = environment.get(WARN_REPLACE_VARIABLE);
        return value != null && value.strip().equals("true");
    }

    /** {@code tmp,io}: names, each valid. */
    private static Set<String> names(String text) {
        Set<String> names = new LinkedHashSet<>();
        for (String part : text.split(",", -1)) {
            String name = part.strip();
            checkName(name);
            names.add(name);
        }
        return names;
    }

    /** {@code IOException,java.util.concurrent.TimeoutException}: classes of the imports or fully qualified, Throwables. */
    private static ErrorTypes types(String text, JavaClasses java) {
        List<Class<? extends Throwable>> classes = new ArrayList<>();
        for (String part : text.split(",", -1)) {
            String name = part.strip();
            java.checkAmbiguity(name);
            Class<?> type = java.find(name).orElseThrow(() -> new PjException(Messages.get("onEvent.typeNotFound", name)));
            if (!Throwable.class.isAssignableFrom(type)) {
                throw new PjException(Messages.get("onEvent.notThrowable", type.getName()));
            }
            classes.add(type.asSubclass(Throwable.class));
        }
        return new ErrorTypes(classes);
    }

    /** {@code exit}, or {@code exit,int}: each written exactly, none twice. */
    private static Set<ShellEvent> events(String text) {
        Set<ShellEvent> events = new LinkedHashSet<>();
        for (String part : text.split(",", -1)) {
            String name = part.strip();
            events.add(ShellEvent.named(name).orElseThrow(() -> new PjException(
                    Messages.get("onEvent.unknownEvent", name, String.join(", ", ShellEvent.names())))));
        }
        return events;
    }

    /**
     * A block, which receives the event: a lambda declares one parameter at most. Nothing else, not even a method
     * reference ({@code System.out::println}): it would receive the event without anything checking that it can.
     */
    private static Applicable action(Object value, String event) {
        if (value == null) {
            throw new PjException(Messages.get("onEvent.actionExpected", event));
        }
        if (!(value instanceof CompiledBlock block)) {
            throw new PjException(Messages.get("onEvent.notBlock", event));
        }
        if (block.parameters() != null && block.parameters().size() > 1) {
            throw new PjException(Messages.get("onEvent.tooManyParameters", block.source(), block.parameters().size(),
                    event));
        }
        return block;
    }

    /** A letter, then letters, digits, {@code _} or {@code -}: {@code tmp}, {@code build-dir}; may be an event's name. */
    private static void checkName(String name) {
        if (name.isEmpty()) {
            throw new PjException(Messages.get("onEvent.emptyName"));
        }
        if (!HANDLER_NAME.matcher(name).matches()) {
            throw new PjException(Messages.get("onEvent.invalidName", name));
        }
    }

    /**
     * The record that the block of {@code on-event <words> { e -> … }} receives, for completion (FR-82): that of the event,
     * {@link Event} for several events, whose fields are those that all have; {@code null} if the event is not known yet.
     *
     * @param words the words typed after {@code on-event}, before the block
     */
    public static Class<? extends Event> eventType(List<String> words) {
        String event = null;
        for (int i = 0; i < words.size() && event == null; i++) {
            String word = words.get(i);
            if (word.equals("--event")) {
                event = i + 1 < words.size() ? words.get(i + 1) : null;
                break;
            } else if (word.startsWith("--event=")) {
                event = word.substring("--event=".length());
            } else if (word.equals("--name") || word.equals("--remove") || word.equals("--type")) {
                i++; // its value
            } else if (!word.startsWith("-")) {
                event = word; // the first positional: the event
            }
        }
        if (event == null) {
            return null;
        }
        Set<Class<? extends Event>> types = new LinkedHashSet<>();
        for (String name : event.split(",", -1)) {
            var known = ShellEvent.named(name.strip());
            if (known.isEmpty()) {
                return null;
            }
            types.add(known.get().type());
        }
        return types.size() == 1 ? types.iterator().next() : Event.class;
    }

    /**
     * Calls the action of a handler with the event: as {@code e} of {@code { e -> … }}, as {@code $_} of a block without
     * a parameter; a lambda {@code () -> …} receives nothing.
     */
    static Object call(Applicable action, Event event) {
        boolean none = action instanceof CompiledBlock block && block.parameters() != null
                && block.parameters().isEmpty();
        return action.apply(none ? new Object[0] : new Object[] {event});
    }
}
