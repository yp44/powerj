package io.powerj.core.runtime;

/**
 * What happened, as the block of an {@code on-event} handler receives it (specification FR-82): {@code { e -> e.name }},
 * or {@code $_} in a block without a parameter. Each event has a record of its own, with the fields of that event only, so
 * that completion offers {@code e.exitCode} after {@code on-event exit { e -> e.}; the fields that every event has are
 * here. The values are those of the moment of the event: unlike {@code $exit} or {@code $errors}, they cannot change by the
 * time the handler reads them.
 * <p>
 * {@link #line()} holds the text of a line the user typed. It is given to the user's own handler only, and never written to
 * the log (FR-60).
 */
public sealed interface Event permits ExitEvent, InterruptEvent, ErrorEvent, CdEvent, LineStartEvent, LineEndEvent,
        JobEvent {

    /** The name of the event, as {@code on-event} spells it: {@code exit}. */
    String name();

    /** The line the event is about, or {@code null} if there is none. */
    String line();
}
