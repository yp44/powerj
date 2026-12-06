package io.powerj.core.runtime;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The events of a handler (specification FR-82), in the order written: {@code on-event --event exit,int} lists them as
 * {@code exit, int}, and {@code on-event | where { $_.events.contains("exit") }} finds the handlers of {@code exit}.
 */
public final class Events {

    /** In the order written, each once. */
    private final Set<ShellEvent> events;

    Events(Collection<ShellEvent> events) {
        if (events.isEmpty()) {
            throw new IllegalArgumentException("a handler has at least one event");
        }
        this.events = Collections.unmodifiableSet(new LinkedHashSet<>(events));
    }

    /** {@code true} if the handler runs for the event of this name, written exactly ({@code "exit"}, ADR 0012). */
    public boolean contains(String name) {
        return ShellEvent.named(name).map(events::contains).orElse(false);
    }

    /** The names of the events, in the order written. */
    public List<String> names() {
        return events.stream().map(ShellEvent::text).toList();
    }

    /** {@code true} if the handler runs for this event. */
    boolean includes(ShellEvent event) {
        return events.contains(event);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Events that && names().equals(that.names());
    }

    @Override
    public int hashCode() {
        return names().hashCode();
    }

    /** As {@code on-event} lists it: {@code exit, int}. */
    @Override
    public String toString() {
        return events.stream().map(ShellEvent::text).collect(Collectors.joining(", "));
    }
}
