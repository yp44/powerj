package io.powerj.core.runtime;

import java.util.List;
import java.util.stream.Collectors;

/**
 * The classes of {@code on-event err --type IOException,TimeoutException} (specification FR-82): the handler runs only
 * when the error of the line is an instance of one of them, subclasses included, as a Java multi-catch matches. Resolved
 * once, when {@code on-event} runs; each event then costs one {@link Class#isInstance} per class.
 *
 * @param classes the classes, in the order written
 */
public record ErrorTypes(List<Class<? extends Throwable>> classes) {

    public ErrorTypes {
        classes = List.copyOf(classes);
    }

    /** {@code true} if {@code error} is an instance of one of the classes; a native command's code has no error. */
    boolean matches(Throwable error) {
        return error != null && classes.stream().anyMatch(type -> type.isInstance(error));
    }

    /** As {@code on-event} lists it: {@code IOException, TimeoutException}. */
    @Override
    public String toString() {
        return classes.stream().map(Class::getSimpleName).collect(Collectors.joining(", "));
    }
}
