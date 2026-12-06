package io.powerj.core.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import io.powerj.core.java.Applicable;

/**
 * The handlers that {@code on-event} declared in a session (specification FR-82), in the order of their declaration. A
 * handler declared without a name is added; one declared with the name of a handler of the same event replaces it, keeping
 * its id and its place. They run from the last declared to the first, as {@code atexit} in C or the resources of a
 * {@code try}-with-resources: what was set up last is cleaned up first, and the profile comes last.
 * <p>
 * Thread-safe: the command thread declares them, while the end of the shell, a shutdown hook (FR-59), reads them.
 */
public final class EventHandlers {

    /** In the order of declaration. Guarded by itself. */
    private final List<EventHandler> handlers = new ArrayList<>();

    /**
     * Declares a handler: replaces the one of the same event and name if there is one, otherwise adds it with the smallest
     * free id from 1, as the jobs are numbered (FR-75).
     *
     * @param name   {@code --name}, or {@code null}
     * @param type   {@code --type}, or {@code null}
     * @param origin where it is declared: {@code profile.pj:3}, {@code prompt}, {@code deploy.pj:12}, {@code -c}
     * @return the handler as recorded
     */
    EventHandler declare(ShellEvent event, String name, ErrorTypes type, Applicable action, String origin) {
        synchronized (handlers) {
            if (name != null) {
                for (int i = 0; i < handlers.size(); i++) {
                    EventHandler old = handlers.get(i);
                    if (old.event().equals(event.text()) && name.equals(old.name())) {
                        var replaced = new EventHandler(old.id(), old.event(), name, type, action, origin);
                        handlers.set(i, replaced);
                        return replaced;
                    }
                }
            }
            int id = 1;
            while (hasId(id)) {
                id++;
            }
            var handler = new EventHandler(id, event.text(), name, type, action, origin);
            handlers.add(handler);
            return handler;
        }
    }

    private boolean hasId(int id) {
        return handlers.stream().anyMatch(handler -> handler.id() == id);
    }

    /**
     * Removes the handler of this id, every handler of this event, or the handlers of this name: an id is a number, and a
     * name can be neither a number nor an event ({@link OnEvent}), so the three never meet.
     *
     * @return the handlers removed; empty if none matches
     */
    List<EventHandler> remove(String target) {
        Predicate<EventHandler> matches;
        if (target.matches("[0-9]{1,9}")) {
            int id = Integer.parseInt(target);
            matches = handler -> handler.id() == id;
        } else if (ShellEvent.named(target).isPresent()) {
            matches = handler -> handler.event().equals(target);
        } else {
            matches = handler -> target.equals(handler.name());
        }
        synchronized (handlers) {
            List<EventHandler> removed = handlers.stream().filter(matches).toList();
            handlers.removeAll(removed);
            return removed;
        }
    }

    /** Every handler, in the order of declaration. */
    public List<EventHandler> list() {
        synchronized (handlers) {
            return List.copyOf(handlers);
        }
    }

    /** {@code true} if at least one handler waits for this event: without one, an event costs only this check. */
    public boolean has(ShellEvent event) {
        synchronized (handlers) {
            return handlers.stream().anyMatch(handler -> handler.event().equals(event.text()));
        }
    }

    /**
     * The handlers of the event in the order they run: the last declared first, without those that {@code --type} leaves
     * out.
     */
    List<EventHandler> toRun(Event event) {
        synchronized (handlers) {
            return handlers.reversed().stream()
                    .filter(handler -> handler.event().equals(event.name()) && handler.accepts(event)).toList();
        }
    }
}
