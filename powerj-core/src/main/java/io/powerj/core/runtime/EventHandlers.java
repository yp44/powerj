package io.powerj.core.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The handlers that {@code on-event} declared in a session (specification FR-82), in the order of their declaration. Each
 * has a name, unique in the session: declaring a name that exists replaces its handler where it stands, so running the
 * profile again, or a script twice, adds no duplicate. They run from the last declared to the first, as {@code atexit} in
 * C or the resources of a {@code try}-with-resources: what was set up last is cleaned up first, and the profile comes
 * last.
 * <p>
 * Thread-safe: the command thread declares them, while the end of the shell, a shutdown hook (FR-59), reads them.
 */
public final class EventHandlers {

    /** In the order of declaration. Guarded by itself. */
    private final List<EventHandler> handlers = new ArrayList<>();

    /**
     * Declares a handler: replaces the one of the same name where it stands (its events, type, action and origin), or
     * adds it after the others.
     *
     * @return the handler replaced, or {@code null} if none had that name
     */
    EventHandler declare(EventHandler handler) {
        synchronized (handlers) {
            for (int i = 0; i < handlers.size(); i++) {
                EventHandler old = handlers.get(i);
                if (old.name().equals(handler.name())) {
                    handlers.set(i, handler);
                    return old;
                }
            }
            handlers.add(handler);
            return null;
        }
    }

    /**
     * Removes the handlers of these names; a name that no handler has is skipped, so that a script can always remove what
     * it may have declared.
     *
     * @return the handlers removed
     */
    List<EventHandler> remove(Collection<String> names) {
        synchronized (handlers) {
            List<EventHandler> removed = handlers.stream().filter(handler -> names.contains(handler.name())).toList();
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
            return handlers.stream().anyMatch(handler -> handler.events().includes(event));
        }
    }

    /**
     * The handlers of the event in the order they run: the last declared first, without those that {@code --type} leaves
     * out.
     */
    List<EventHandler> toRun(Event event) {
        synchronized (handlers) {
            return handlers.reversed().stream().filter(handler -> handler.accepts(event)).toList();
        }
    }
}
