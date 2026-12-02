package io.powerj.core.assist;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import io.powerj.api.Row;

/**
 * Types known in a block: {@code $_}, lambda parameters and local variables.
 *
 * @param sample {@link Row} with the columns declared by an upstream cmdlet ({@code select}, FR-69), or {@code null}
 * @param locals local variables declared before the cursor ({@code var s = …;}, FR-81), typed by their value
 */
record Scope(Class<?> current, Row sample, Map<String, Class<?>> parameters, Map<String, TypeInfo> locals) {

    Scope {
        locals = Collections.unmodifiableMap(new LinkedHashMap<>(locals)); // in the order of declaration
    }

    /** No local variable. */
    Scope(Class<?> current, Row sample, Map<String, Class<?>> parameters) {
        this(current, sample, parameters, Map.of());
    }
}
