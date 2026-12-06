package io.powerj.core.runtime;

import io.powerj.api.Display;
import io.powerj.core.java.Applicable;

/**
 * A block that runs when an event happens, as {@code on-event} lists it (specification FR-82).
 *
 * @param id     number of the handler, the smallest free one from 1, as for the jobs
 * @param event  the event: {@code exit}
 * @param name   the name given with {@code --name}, or {@code null}
 * @param type   the classes of {@code --type}, for {@code err}: it runs only for an error of one of them; {@code null}
 *               for every error
 * @param action the block
 * @param origin where it was declared: {@code profile.pj:3}, {@code prompt}, {@code deploy.pj:12}, {@code -c}
 */
@Display(columns = {"id", "event", "name", "type", "action", "origin"})
public record EventHandler(int id, String event, String name, ErrorTypes type, Applicable action, String origin) {

    /** {@code true} if it runs for this event, which is its own: always, unless {@code --type} leaves the error out. */
    boolean accepts(Event happened) {
        return type == null || happened instanceof ErrorEvent failed && type.matches(failed.error());
    }

    /** The label of the handler in a message: {@code exit #2 (tmp, prompt)}. */
    String label() {
        return event + " #" + id + " (" + (name == null ? "" : name + ", ") + origin + ")";
    }
}
