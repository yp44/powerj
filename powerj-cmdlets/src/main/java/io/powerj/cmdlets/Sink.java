package io.powerj.cmdlets;

import io.powerj.api.Cmdlet;
import io.powerj.api.CmdletContext;
import io.powerj.api.CmdletInfo;

/**
 * {@code sink}: reads every object it receives, to the end, and emits nothing, as {@code > /dev/null} does for text
 * (specification FR-84). It never stops its input, so the stages before it run to the end and all their side effects
 * happen; the errors of these stages are reported as usual.
 */
@CmdletInfo(name = "sink", preview = true, category = "Filters", summary = "Reads every pipeline object and emits nothing",
        examples = {"touch notes.txt | sink", "$files = $(touch notes.txt | sink; ls)", "mkdir -p build/out | sink"})
public final class Sink implements Cmdlet<Sink.Params, Object, Void> {

    /** {@code sink} has no options. */
    public record Params() {
    }

    /** The object is dropped: nothing is emitted and nothing is kept, so memory stays constant. */
    @Override
    public void process(Params p, Object input, CmdletContext<Void> context) {
        // nothing to do: swallowing the object is the whole job
    }
}
