package io.powerj.core.runtime;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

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
 * on-event err --type IOException { e -> "I/O problem: " + e.error.message }
 * on-event --event exit --action { "bye" }
 * on-event --remove tmp
 * on-event | where { $_.event == "exit" }
 * </pre>
 * The arguments are bound as those of a cmdlet ({@link OptionBinder}): a positional argument can also be given by its
 * name. None has a short form: they are rare, or take a block (FR-18b).
 */
public final class OnEvent {

    /** The name of the command, as the user types it. */
    public static final String NAME = "on-event";

    /**
     * The arguments of {@code on-event}.
     *
     * @param event  the event, or several separated by commas: {@code exit}; written exactly (ADR 0012)
     * @param action the block to run; it receives the {@link Event} as its parameter, or as {@code $_}
     * @param name   replaces the handler of the same event that has this name, keeping its id and its place
     * @param remove an id, a name or an event: removes that handler, those handlers, or every handler of the event
     * @param type   for {@code err}: the handler runs only when the error of the line is an instance of one of these
     *               classes, separated by commas ({@code IOException,TimeoutException}), resolved with the imports
     */
    public record Parameters(@Option(position = 0) String event, @Option(position = 1) Object action,
                             @Option String name, @Option String remove, @Option String type) { }

    private OnEvent() {
    }

    /** The command, which records where each handler is declared: {@code origin} gives the place of the running line. */
    static Builtin builtin(Supplier<String> origin) {
        return (args, session) -> run(OptionBinder.bind(NAME, Parameters.class, args), session.eventHandlers(),
                session.java(), origin.get());
    }

    static List<Object> run(Parameters parameters, EventHandlers handlers, JavaClasses java, String origin) {
        if (parameters.remove() != null) {
            if (parameters.event() != null || parameters.action() != null || parameters.name() != null
                    || parameters.type() != null) {
                throw new PjException(Messages.get("onEvent.removeAlone"));
            }
            if (handlers.remove(parameters.remove()).isEmpty()) {
                throw new PjException(Messages.get("onEvent.noMatch", parameters.remove()));
            }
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
        Applicable action = action(parameters.action(), parameters.event());
        String name = parameters.name();
        if (name != null) {
            checkName(name);
        }
        ErrorTypes type = null;
        if (parameters.type() != null) {
            if (!events.equals(Set.of(ShellEvent.ERR))) {
                throw new PjException(Messages.get("onEvent.typeOnlyForErr"));
            }
            type = types(parameters.type(), java);
        }
        for (ShellEvent event : events) {
            handlers.declare(event, name, type, action, origin);
        }
        return List.of();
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

    /** A block or a method reference; a lambda receives the event, so it declares one parameter at most. */
    private static Applicable action(Object value, String event) {
        if (value == null) {
            throw new PjException(Messages.get("onEvent.actionExpected", event));
        }
        if (!(value instanceof Applicable action)) {
            throw new PjException(Messages.get("onEvent.notBlock", event));
        }
        if (action instanceof CompiledBlock block && block.parameters() != null && block.parameters().size() > 1) {
            throw new PjException(Messages.get("onEvent.tooManyParameters", block.source(), block.parameters().size(),
                    event));
        }
        return action;
    }

    /** A name is neither a number, which {@code --remove} reads as an id, nor an event, which it reads as all of them. */
    private static void checkName(String name) {
        if (name.isBlank()) {
            throw new PjException(Messages.get("onEvent.emptyName"));
        }
        if (name.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new PjException(Messages.get("onEvent.numericName", name));
        }
        if (ShellEvent.named(name).isPresent()) {
            throw new PjException(Messages.get("onEvent.eventName", name));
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
