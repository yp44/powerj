package io.powerj.cmdlets;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.powerj.api.CmdletInfo;
import io.powerj.testing.CmdletDriver;
import io.powerj.testing.TestContext;

/** {@code sink} reads every object to the end and emits nothing (FR-84). */
class SinkTest {

    private final TestContext<Void> context = new TestContext<>(Path.of("."));

    @Test
    void emitsNothingAndReadsEveryObject() throws Exception {
        context.hasInput = true;
        Object[] inputs = IntStream.rangeClosed(1, 1000).boxed().toArray();

        CmdletDriver.run(new Sink(), new Sink.Params(), context, inputs);

        assertThat(context.emitted).isEmpty();
        // unlike `first 0`, it never stops its input: the stages before it run to the end
        assertThat(context.stopInputCalls).isZero();
        assertThat(context.objectsSent).isEqualTo(1000);
        assertThat(context.errors).isEmpty();
    }

    @Test
    void takesAnyObjectNullIncluded() throws Exception {
        context.hasInput = true;

        CmdletDriver.run(new Sink(), new Sink.Params(), context, "text", null, Path.of("a"), 1L);

        assertThat(context.emitted).isEmpty();
        assertThat(context.objectsSent).isEqualTo(4);
        assertThat(context.errors).isEmpty();
    }

    @Test
    void aloneItEndsAtOnceAndEmitsNothing() throws Exception {
        CmdletDriver.run(new Sink(), new Sink.Params(), context);

        assertThat(context.emitted).isEmpty();
        assertThat(context.errors).isEmpty();
    }

    @Test
    void mayRunInPreviewAndIsAFilter() {
        CmdletInfo info = Sink.class.getAnnotation(CmdletInfo.class);

        assertThat(info.name()).isEqualTo("sink");
        assertThat(info.preview()).isTrue();
        assertThat(info.category()).isEqualTo("Filters");
        // it emits nothing, so completion has no type to carry to a next stage
        assertThat(info.passThrough()).isFalse();
    }
}
