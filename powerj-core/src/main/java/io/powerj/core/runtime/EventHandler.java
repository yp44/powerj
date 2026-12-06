package io.powerj.core.runtime;

import io.powerj.api.Display;
import io.powerj.core.java.Applicable;

/**
 * A block that runs when an event happens, as {@code on-event} lists it (specification FR-82).
 *
 * @param name   the name given with {@code --name}: unique among the handlers of the session
 * @param events the events it runs for: {@code exit}, or {@code exit, int}
 * @param type   the classes of {@code --type}, for {@code err}: it runs only for an error of one of them; {@code null}
 *               for every error
 * @param action the block
 * @param origin where it was declared: {@code profile.pj:3}, {@code prompt}, {@code deploy.pj:12}, {@code -c}
 */
@Display(columns = {"name", "events", "type", "action", "origin"})
public record EventHandler(String name, Events events, ErrorTypes type, Applicable action, String origin) {

    /** {@code true} if it runs for this event: one of its own, unless {@code --type} leaves the error out. */
    boolean accepts(Event happened) {
        return events.contains(happened.name())
                && (type == null || happened instanceof ErrorEvent failed && type.matches(failed.error()));
    }

    /** The label of the handler in a message, for the event that ran it: {@code exit tmp (prompt)}. */
    String label(Event happened) {
        return happened.name() + " " + name + " (" + origin + ")";
    }
}
