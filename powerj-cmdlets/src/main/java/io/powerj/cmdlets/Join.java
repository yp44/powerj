package io.powerj.cmdlets;

import java.lang.reflect.Array;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.BaseStream;

import io.powerj.api.Cmdlet;
import io.powerj.api.CmdletContext;
import io.powerj.api.CmdletInfo;
import io.powerj.api.Option;
import io.powerj.api.Row;
import io.powerj.api.ScriptBlock;
import io.powerj.api.UsageException;

/**
 * {@code join}: one {@link Row} per pair of a pipeline object and an object of {@code --right} with the same key
 * (specification FR-78).
 * <pre>
 * cat countries.csv | from-csv | join --right { (cat zip.csv | from-csv) } --left-key statezip --right-key zipcode
 * join --left { (cat a.csv | from-csv) } --right { (cat b.csv | from-csv) } -k code
 * ls | join --right { (cat sizes.csv | from-csv) } -k name -o
 * </pre>
 * The right side is read once and indexed by key; the left side is streamed. A row has the columns of the left object,
 * then those of the right object; a right column whose name is already taken is renamed {@code right_<name>}.
 */
@CmdletInfo(name = "join", preview = true, category = "Filters", summary = "Joins the objects with those of another source by key",
        examples = {"cat a.csv | from-csv | join --right { (cat b.csv | from-csv) } -k id",
                "cat countries.csv | from-csv | join --right { (cat zip.csv | from-csv) } --left-key statezip --right-key { $_.zipcode.toUpperCase() }",
                "join --left { (cat a.csv | from-csv) } --right { (cat b.csv | from-csv) } -k code",
                "ls | join --right { (cat sizes.csv | from-csv) } -k name -o"})
public final class Join implements Cmdlet<Join.Params, Object, Row> {

    /** Parameters of {@code join}. */
    public record Params(
            @Option(description = "Right side: block { … } evaluated once, its objects joined to the left ones")
            Object right,
            @Option(description = "Left side, at the head of a pipeline: block { … } evaluated once")
            Object left,
            @Option(shortName = 'k', description = "Key of both sides: property, property path or block { … }")
            Object key,
            @Option(description = "Key of the left objects: property, property path or block { … }")
            Object leftKey,
            @Option(description = "Key of the right objects (default: the left key): property, property path or block { … }")
            Object rightKey,
            @Option(shortName = 'o', description = "Keeps the left objects without a match, with empty right columns")
            boolean outer) {
    }

    /** Prefix of a right column whose name is already a left column. */
    static final String RIGHT_PREFIX = "right_";

    /**
     * Right side indexed by key.
     *
     * @param dropped   right column left out of the rows (the common key of {@code --key}), {@code null} if none
     * @param columns   columns of the first right object, for the left objects without a match
     */
    private record State(ScriptBlock leftKey, Map<Object, List<Object>> index, String dropped, List<String> columns,
                         ObjectProperties properties) {
    }

    @Override
    public void begin(Params p, CmdletContext<Row> context) {
        ScriptBlock right = side(p.right(), "join.right.expected");
        if (p.key() != null && (p.leftKey() != null || p.rightKey() != null)) {
            throw new UsageException(Messages.get("join.key.conflict"));
        }
        Object leftKeyArgument = p.key() != null ? p.key() : p.leftKey();
        if (leftKeyArgument == null) {
            throw new UsageException(Messages.get("join.key.expected"));
        }
        Object rightKeyArgument = p.rightKey() != null ? p.rightKey() : leftKeyArgument;
        ScriptBlock leftKey = KeyBlocks.block(leftKeyArgument, context, "join.key.invalid");
        ScriptBlock rightKey = KeyBlocks.block(rightKeyArgument, context, "join.key.invalid");
        ScriptBlock left = null;
        if (context.hasInput() && p.left() != null) {
            throw new UsageException(Messages.get("join.left.conflict"));
        }
        if (!context.hasInput()) {
            left = side(p.left(), "join.left.expected");
        }

        Map<Object, List<Object>> index = new HashMap<>();
        List<String> columns = null;
        for (Object object : objects(right, "--right")) {
            if (columns == null) {
                columns = ObjectProperties.columns(object);
            }
            var attempt = rightKey.tryInvoke(object);
            if (attempt.failed()) {
                Skipped.report(context, attempt.error(), object);
                continue;
            }
            Object key = attempt.value();
            if (key != null) {
                index.computeIfAbsent(KeyBlocks.normalized(key), k -> new ArrayList<>()).add(object);
            }
        }
        String dropped = p.key() instanceof String property && !property.contains(".") ? property : null;
        List<String> rightColumns = columns == null ? List.of() : columns;
        State state = context.state(State.class, () -> new State(leftKey, index, dropped, rightColumns,
                new ObjectProperties(context)));
        if (left != null) {
            for (Object object : objects(left, "--left")) {
                join(state, p, object, context);
            }
        }
    }

    @Override
    public void process(Params p, Object input, CmdletContext<Row> context) {
        join(ExecutionState.begun(context, State.class), p, input, context);
    }

    private static void join(State state, Params p, Object left, CmdletContext<Row> context) {
        var attempt = state.leftKey().tryInvoke(left);
        if (attempt.failed()) {
            Skipped.report(context, attempt.error(), left);
            return;
        }
        Object key = attempt.value();
        List<Object> matches = key == null ? List.of() : state.index().getOrDefault(KeyBlocks.normalized(key), List.of());
        if (matches.isEmpty()) {
            if (p.outer()) {
                emit(state, left, null, context);
            }
            return;
        }
        for (Object right : matches) {
            emit(state, left, right, context);
        }
    }

    /** Emits the row of a pair; an object with a property that cannot be read is skipped, as by {@code to-json}. */
    private static void emit(State state, Object left, Object right, CmdletContext<Row> context) {
        Row row;
        try {
            row = row(state, left, right);
        } catch (ObjectProperties.Unreadable e) {
            context.error(Messages.get("pipeline.object.skipped", e.getMessage(), Texts.abbreviate(left)));
            return;
        }
        context.emit(row);
    }

    /** Row of the columns of {@code left}, then of {@code right} ({@code null}: empty right columns). */
    private static Row row(State state, Object left, Object right) {
        Map<String, Object> values = new LinkedHashMap<>();
        Set<String> sizes = new HashSet<>();
        for (String column : ObjectProperties.columns(left)) {
            values.put(column, state.properties().get(left, column));
            if (isSize(left, column)) {
                sizes.add(column);
            }
        }
        for (String column : right == null ? state.columns() : ObjectProperties.columns(right)) {
            if (column.equals(state.dropped())) {
                continue;
            }
            String name = values.containsKey(column) ? RIGHT_PREFIX + column : column;
            values.put(name, right == null ? null : state.properties().get(right, column));
            if (right != null && isSize(right, column)) {
                sizes.add(name);
            }
        }
        return Row.of(values, sizes);
    }

    private static boolean isSize(Object value, String column) {
        return value instanceof Row row ? row.sizeColumns().contains(column) : Sizes.isSizeProperty(value, column);
    }

    private static ScriptBlock side(Object argument, String expectedKey) {
        if (argument instanceof ScriptBlock block) {
            return block;
        }
        throw new UsageException(Messages.get(expectedKey));
    }

    /** Objects given by a side, a collection, an array or a stream being unrolled as by the pipeline (FR-30b). */
    private static List<Object> objects(ScriptBlock side, String option) {
        var attempt = side.tryInvoke(); // without an object: { () -> … }, $list::stream, { (ls a) }
        if (attempt.failed()) {
            throw new UsageException(Messages.get("join.side.failed", option, attempt.error().getMessage()),
                    attempt.error());
        }
        Object value = attempt.value();
        List<Object> objects = new ArrayList<>();
        switch (value) {
            case null -> {
            }
            case Path path -> objects.add(path);
            case Collection<?> items -> objects.addAll(items);
            case Iterable<?> items -> items.forEach(objects::add);
            case BaseStream<?, ?> stream -> {
                try (stream) {
                    stream.iterator().forEachRemaining(objects::add);
                }
            }
            case Iterator<?> iterator -> iterator.forEachRemaining(objects::add);
            case Optional<?> optional -> optional.ifPresent(objects::add);
            case Object array when array.getClass().isArray() -> {
                for (int i = 0; i < Array.getLength(array); i++) {
                    objects.add(Array.get(array, i));
                }
            }
            default -> objects.add(value);
        }
        return objects;
    }
}
