package io.powerj.core.runtime;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The events that {@code on-event} handles (specification FR-82), with the record that describes each of them. The name is
 * written exactly as here: the shell is case-sensitive (ADR 0012).
 */
public enum ShellEvent {

    /** The shell ends. */
    EXIT("exit", ExitEvent.class),
    /** Ctrl+C cancelled a line. */
    INT("int", InterruptEvent.class),
    /** A line failed. */
    ERR("err", ErrorEvent.class),
    /** The current directory has changed. */
    CD("cd", CdEvent.class),
    /** A line typed at the prompt begins. */
    LINE_START("line-start", LineStartEvent.class),
    /** A line typed at the prompt has ended. */
    LINE_END("line-end", LineEndEvent.class),
    /** A background job has ended. */
    JOB_END("job-end", JobEvent.class);

    private final String text;
    private final Class<? extends Event> type;

    ShellEvent(String text, Class<? extends Event> type) {
        this.text = text;
        this.type = type;
    }

    /** The name as the user writes it: {@code exit}. */
    public String text() {
        return text;
    }

    /** The record that a handler of this event receives. */
    public Class<? extends Event> type() {
        return type;
    }

    /** The event of that name, written exactly. */
    public static Optional<ShellEvent> named(String text) {
        return Arrays.stream(values()).filter(event -> event.text.equals(text)).findFirst();
    }

    /** The names of every event, in the order of the declaration. */
    public static List<String> names() {
        return Arrays.stream(values()).map(ShellEvent::text).toList();
    }
}
