package io.powerj.core.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.powerj.core.command.CmdletRegistry;
import io.powerj.core.runtime.Interpreter;
import io.powerj.core.runtime.Session;
import io.powerj.core.runtime.ShellIo;
import io.powerj.core.support.FakeCmdlets;
import io.powerj.core.support.Waits;

/** Java interoperability (specification §3.13, step 5). */
class JavaInteropTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final List<String> errors = new ArrayList<>();
    private Session session;
    private Interpreter interpreter;

    @BeforeEach
    void setUp() {
        session = new Session(tmp, tmp, Map.of("PATH", ""));
        interpreter = new Interpreter(session, new PrintWriterIo(out, errors).io(), Map.of(),
                CmdletRegistry.of(FakeCmdlets.all()));
    }

    /** In-memory outputs. */
    private record PrintWriterIo(StringWriter out, List<String> errors) {
        ShellIo io() {
            return new ShellIo(new PrintWriter(out, true), errors::add, false);
        }
    }

    private String run(String line) throws Exception {
        out.getBuffer().setLength(0);
        errors.clear();
        interpreter.execute(line);
        return out.toString().replace(System.lineSeparator(), "\n");
    }

    private Object value(String expression) throws Exception {
        run("$r = " + expression);
        assertThat(errors).isEmpty();
        return session.variable("r");
    }

    @Test
    void staticCallsAndFields() throws Exception {
        assertThat(run("java.util.List.of(\"apple\", \"banana\", \"orange\")")).isEqualTo("apple\nbanana\norange\n");
        assertThat(run("java.lang.Math.max(3, 7)")).isEqualTo("7\n");
        assertThat(run("Math.max(3, 7)")).isEqualTo("7\n");
        assertThat(value("java.lang.Math.PI")).isEqualTo(Math.PI);
        assertThat(value("Math.PI")).isEqualTo(Math.PI);
        assertThat(value("java.time.DayOfWeek.MONDAY")).isEqualTo(DayOfWeek.MONDAY);
        assertThat(value("Integer.MAX_VALUE")).isEqualTo(Integer.MAX_VALUE);
        assertThat(value("Math.max(2.5, 1)")).isEqualTo(2.5);
        assertThat(value("Math.max(1L, 2)")).isEqualTo(2L);
    }

    @Test
    void defaultImportsAndExplicitImports() throws Exception {
        assertThat(value("LocalDate.now().plusDays(10).dayOfWeek")).isEqualTo(LocalDate.now().plusDays(10).getDayOfWeek());
        assertThat(value("UUID.randomUUID().toString().length()")).isEqualTo(36);
        run("MessageDigest.getInstance(\"SHA-256\")");
        assertThat(errors).singleElement().asString().contains("\"MessageDigest\" unknown");
        run("import java.security.*");
        assertThat(value("MessageDigest.getInstance(\"SHA-256\").algorithm")).isEqualTo("SHA-256");
        assertThat(run("import")).contains("java.util.*", "java.security.*");
        run("import java.awt.List");
        assertThat(run("help List")).contains("class java.awt.List");
    }

    @Test
    void importErrors() throws Exception {
        run("import java.nope.*");
        assertThat(errors).containsExactly("import: package not found in the Java library: java.nope");
        run("import io.powerj.core.runtime.Session");
        assertThat(errors).containsExactly("import: class not found in the Java library: io.powerj.core.runtime.Session");
        run("import java.awt.*");
        run("List.of(1)");
        assertThat(errors).singleElement().asString().contains("ambiguous name: List", "java.util.List", "java.awt.List");
    }

    @Test
    void instantiationAndInstanceCalls() throws Exception {
        assertThat(value("new StringBuilder(\"ab\").reverse().toString()")).isEqualTo("ba");
        assertThat(value("new BigDecimal(\"0.1\").add(new BigDecimal(\"0.2\"))")).isEqualTo(new BigDecimal("0.3"));
        assertThat(value("new java.io.File(\"x\")")).isEqualTo(new File("x"));
        assertThat(value("\"abc\".toUpperCase().length()")).isEqualTo(3);
        run("$l = java.util.List.of(\"apple\", \"banana\")");
        assertThat(run("$l.size()")).isEqualTo("2\n");
        assertThat(value("$l.get(1).charAt(0)")).isEqualTo('b');
        assertThat(value("String.join(\", \", $l)")).isEqualTo("apple, banana");
        assertThat(value("(items).size()")).isEqualTo(3);
    }

    @Test
    void varargsAndConversions() throws Exception {
        assertThat(value("String.format(\"%s-%05d\", \"id\", 42)")).isEqualTo("id-00042");
        assertThat(value("List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11).size()")).isEqualTo(11);
        assertThat(value("Path.of(\"a\", \"b\", \"c\")")).isEqualTo(Path.of("a", "b", "c"));
        assertThat(value("Files.exists(\"" + tmp.toString().replace("\\", "\\\\") + "\")")).isEqualTo(true);
        assertThat(value("Character.isDigit(\"7\")")).isEqualTo(true);
        assertThat(value("LocalDate.of(2024, \"MARCH\", 1).monthValue")).isEqualTo(3);
        assertThat(value("Arrays.asList([3, 1, 2]).size()")).isEqualTo(3);
        assertThat(value("Collections.max([3, 9, 2])")).isEqualTo(9);
        assertThat(value("Long.valueOf(5)")).isEqualTo(5L);
        assertThat(value("BigInteger.ONE.add(5)")).isEqualTo(java.math.BigInteger.valueOf(6));
    }

    @Test
    void casts() throws Exception {
        assertThat(value("[long] 5")).isEqualTo(5L);
        assertThat(value("[int] 3.9")).isEqualTo(3);
        assertThat(value("[char] 65")).isEqualTo('A');
        assertThat(value("[Path] \"a/b\"")).isEqualTo(Path.of("a/b"));
        run("$l = List.of(1)");
        assertThat(value("[java.util.List] $l")).isEqualTo(List.of(1));
        run("[java.util.ArrayList] $l");
        assertThat(errors).singleElement().asString().contains("cannot convert", "ArrayList");
    }

    @Test
    void blocksBecomeFunctionalInterfaces() throws Exception {
        run("$l = List.of(\"apple\", \"banana\", \"kiwi\")");
        assertThat(run("$l.stream().filter({ $_.length() > 4 }).map({ s -> s.toUpperCase() }).toList()"))
                .isEqualTo("APPLE\nBANANA\n");
        assertThat(run("$m = new java.util.ArrayList($l); $m.sort({ (a, b) -> a.length() - b.length() }); $m"))
                .isEqualTo("kiwi\napple\nbanana\n");
        assertThat(value("$l.stream().reduce(\"\", (acc, s) -> acc + s.charAt(0))")).isEqualTo("abk");
        assertThat(value("Stream.iterate(1, n -> n * 2).limit(5).toList()")).isEqualTo(List.of(1, 2, 4, 8, 16));
        assertThat(value("Optional.empty().orElseGet(() -> \"vide\")")).isEqualTo("vide");
        assertThat(value("$l.stream().anyMatch({ $_.startsWith(\"k\") })")).isEqualTo(true);
        run("$l.stream().filter({ $_.length() }).toList()");
        assertThat(errors).singleElement().asString().contains("the block must return a boolean");
    }

    @Test
    void aBlockIsInvokedWithAsManyArgumentsAsItsParameters() throws Exception {
        run("$b = { (q, s) -> (q.toString() + s.toString()).toUpperCase() }");
        assertThat(value("$b.invoke(\"ttt\", \"eee\")")).isEqualTo("TTTEEE");
        assertThat(value("{ (a, b, c) -> a + b + c }.invoke(1, 2, 3)")).isEqualTo(6);
        assertThat(value("{ x -> x }.invoke(\"v\")")).isEqualTo("v");
        assertThat(value("{ $_ }.invoke(\"w\")")).isEqualTo("w");
        assertThat(value("{ x -> x }.invoke(null)")).isNull();
        assertThat(value("{ () -> \"x\" }.invoke()")).isEqualTo("x");
        assertThat(value("{ x -> x }.invoke(null)")).isNull();
        assertThat(value("{ (a, b) -> b }.invoke(null, 5)")).isEqualTo(5);
        run("$c = String::concat");
        assertThat(value("$c.invoke(\"a\", \"b\")")).isEqualTo("ab");

        run("$b.invoke(\"ttt\")");
        assertThat(errors).singleElement().asString().contains("declares 2 parameters, 1 received");
        run("{ $_ }.invoke(1, 2)");
        assertThat(errors).singleElement().asString().contains("this block receives 2 arguments");
    }

    @Test
    void aBlockHeldByAVariableIsCalledByItsName() throws Exception {
        run("$hello = { p -> \"Hello \" + p }");
        assertThat(run("$hello(\"Peter\")")).isEqualTo("Hello Peter\n");
        assertThat(value("$hello(\"Peter\").length()")).isEqualTo(11);
        assertThat(value("$hello(\"a\") + $hello(\"b\")")).isEqualTo("Hello aHello b");
        run("$add = { (a, b) -> a + b }");
        assertThat(value("$add(1, 2)")).isEqualTo(3);
        assertThat(value("$add($add(1, 2), 3)")).isEqualTo(6);
        assertThat(value("Math.max($add(1, 2), 0)")).isEqualTo(3);
        run("$three = { (a, b, c) -> a + b + c }");
        assertThat(value("$three(1, 2, 3)")).isEqualTo(6);
        run("$s = { () -> \"x\" }");
        assertThat(value("$s()")).isEqualTo("x");
        run("$b = { $_ }");
        assertThat(value("$b(5)")).isEqualTo(5);
        assertThat(value("$b()")).isNull();
        run("$c = String::concat");
        assertThat(value("$c(\"a\", \"b\")")).isEqualTo("ab");
        run("$apply = { (f, x) -> f.invoke(x) }");
        assertThat(value("$apply(s -> s.toUpperCase(), \"abc\")")).isEqualTo("ABC");
        assertThat(value("$apply({ $_.length() }, \"abcd\")")).isEqualTo(4);
        assertThat(run("items | filter { $hello($_.name).endsWith(\"item2\") } | count")).isEqualTo("1\n");
    }

    @Test
    void aBlockIsCalledWithTheArgumentsAsGiven() throws Exception {
        run("$t = { (a, b, c) -> c }");
        assertThat(value("$t(1, 2, [3, 4])")).isEqualTo(List.of(3, 4));
        assertThat(value("$t(1, 2, [])")).isEqualTo(List.of());
        assertThat(value("$t(1, 2, null)")).isNull();
        // $t.invoke(…) is $t(…): the list is not spread into the array of invoke(first, second, more...)
        assertThat(value("$t.invoke(1, 2, [3, 4])")).isEqualTo(List.of(3, 4));
        assertThat(value("$t.invoke(1, 2, [])")).isEqualTo(List.of());
        assertThat(value("$t.invoke(1, 2, null)")).isNull();
        assertThat(value("{ x -> x }.invoke([1, 2])")).isEqualTo(List.of(1, 2));
        assertThat(value("[$t]*.invoke(1, 2, [3, 4])")).isEqualTo(List.of(List.of(3, 4))); // *.invoke as .invoke
        assertThat(value("[$t]*.invoke(1, 2, null)")).isEqualTo(java.util.Arrays.asList((Object) null));
        run("$r = $t::invoke"); // $f::invoke is $f
        assertThat(value("$r(1, 2, [3, 4])")).isEqualTo(List.of(3, 4));
        run("$hello = { p -> \"Hi \" + p }");
        assertThat(value("List.of(1, 2).stream().map($hello::invoke).toList()")).isEqualTo(List.of("Hi 1", "Hi 2"));
        run("$t.invoke(1, 2, 3, 4)");
        assertThat(errors).singleElement().asString().contains("declares 3 parameters, 4 received");
        run("$apply = { (g, x) -> $g(x) }"); // a lambda parameter is called with its $
        assertThat(value("$apply({ $_ * 2 }, 3)")).isEqualTo(6);
    }

    @Test
    void aMethodReferenceWithoutArgumentsReceivesNone() throws Exception {
        run("$u = UUID::randomUUID");
        assertThat(value("$u()")).isInstanceOf(java.util.UUID.class);
        assertThat(value("$u.invoke()")).isInstanceOf(java.util.UUID.class);
        run("$l = List.of(1, 2)");
        run("$s = $l::size");
        assertThat(value("$s()")).isEqualTo(2);
    }

    @Test
    void aBlockIsCalledWithoutAnObjectByInvokeWithoutArguments() throws Exception {
        run("$now = { () -> \"x\" }");
        assertThat(value("$now()")).isEqualTo("x");
        var now = (io.powerj.api.ScriptBlock) session.variable("now");
        assertThat(now.invoke()).isEqualTo("x");
        assertThat(now.tryInvoke().value()).isEqualTo("x"); // as join calls a side without an object
        // invoke(null) is one argument, null, whatever it is: the arity does not depend on the data
        assertThat(now.tryInvoke(null).error()).hasMessageContaining("declares no parameters, 1 received");
        run("$now(null)");
        assertThat(errors).singleElement().asString().contains("declares no parameters, 1 received");
        run("$l = [null, \"a\"]; $l.forEach(() -> \"x\")");
        assertThat(errors).singleElement().asString().contains("declares no parameters, 1 received");
        run("$u = UUID::randomUUID"); // a method reference: invoke() and tryInvoke() too
        var uuid = (io.powerj.api.ScriptBlock) session.variable("u");
        assertThat(uuid.tryInvoke().value()).isInstanceOf(java.util.UUID.class);
        run("$list = List.of(1, 2)");
        run("$s = $list::stream");
        var stream = (io.powerj.api.ScriptBlock) session.variable("s");
        assertThat(stream.tryInvoke().value()).isInstanceOf(java.util.stream.Stream.class);
    }

    @Test
    void noArgumentWrittenIsNoArgumentGiven() throws Exception {
        run("$var = { p -> \"Hello \" + p }");
        run("$var()");
        assertThat(errors).singleElement().asString().contains("declares 1 parameter, 0 received");
        run("$var.invoke()");
        assertThat(errors).singleElement().asString().contains("declares 1 parameter, 0 received");
        assertThat(value("$var(null)")).isEqualTo("Hello null"); // written: one null
        run("$two = { (a, b) -> a }");
        run("$two()");
        assertThat(errors).singleElement().asString().contains("declares 2 parameters, 0 received");
        run("$b = { $_ }");
        assertThat(value("$b()")).isNull(); // a $_ block without an object
        run("[$var]*.invoke()");
        assertThat(errors).singleElement().asString().contains("declares 1 parameter, 0 received");
        run("$r = $var::invoke; $r()");
        assertThat(errors).singleElement().asString().contains("declares 1 parameter, 0 received");
        // Java code keeps invoke() = invoke(null): a cmdlet calls a block without an object so.
        var block = (io.powerj.api.ScriptBlock) session.variable("var");
        assertThat(block.invoke()).isEqualTo("Hello null");
    }

    /** FR-56: a short error, not a Java exception nor an internal error, in any stage. */
    @Test
    void aRecursionTooDeepSaysSo() throws Exception {
        run("$fact = { n -> n <= 1 ? 1L : n * $fact(n - 1) }");
        assertThat(value("$fact(20)")).isEqualTo(2_432_902_008_176_640_000L);
        run("$fact(100000)");
        assertThat(errors).containsExactly("recursion too deep");
        run("$deep = { n -> n <= 1 ? 1L : n * Optional.of(n - 1).map($deep).get() }"); // through reflection: Optional.map
        assertThat(value("$deep(20)")).isEqualTo(2_432_902_008_176_640_000L);
        run("$deep(100000)");
        assertThat(errors).containsExactly("recursion too deep");
        // An intermediate stage: the cmdlet reports the error for each object and goes on (FR-36).
        assertThat(run("items | eval-each { $fact(100000) } | count")).isEqualTo("0\n");
        assertThat(errors).hasSize(3).allSatisfy(e -> assertThat(e).isEqualTo("eval-each: recursion too deep"));
    }

    @Test
    void callingABlockChecksItsArityAsInvokeDoes() throws Exception {
        run("$add = { (a, b) -> a + b }");
        run("$add(1)");
        assertThat(errors).singleElement().asString().contains("declares 2 parameters, 1 received");
        run("$b = { $_ }");
        run("$b(1, 2)");
        assertThat(errors).singleElement().asString().contains("this block receives 2 arguments");
    }

    @Test
    void onlyABlockCanBeCalledByItsName() throws Exception {
        run("$x = \"abc\"");
        run("$x(1)");
        assertThat(errors).singleElement().asString()
                .isEqualTo("$x does not hold a block (String \"abc\"): it cannot be called with (…);"
                        + " call a method of a Java object by its name, e.g. $x.apply(…)");
        run("$n = null");
        run("$n(1)");
        assertThat(errors).singleElement().asString().startsWith("$n does not hold a block (null)");
        run("$nothing(1)");
        assertThat(errors).singleElement().asString().doesNotContain("block"); // the unknown variable, as for $nothing.x
        run("$f = java.util.function.Function.identity()");
        run("$f(1)");
        assertThat(errors).singleElement().asString().startsWith("$f does not hold a block (");
        assertThat(value("$f.apply(1)")).isEqualTo(1);
        run("$m = \"\".getClass().getMethod(\"length\")");
        run("$m(\"abc\")");
        assertThat(errors).singleElement().asString().startsWith("$m does not hold a block (Method");
        run("$x($undefinedSideEffect.toString())");
        assertThat(errors).singleElement().asString().startsWith("$x does not hold a block"); // before the arguments
    }

    @Test
    void javaExceptionsAreShortErrorsKeptInErrors() throws Exception {
        run("Integer.parseInt(\"x\")");
        assertThat(errors).containsExactly("java.lang.NumberFormatException: For input string: \"x\"");
        assertThat(run("$errors[0].class.simpleName")).isEqualTo("NumberFormatException\n");
        run("$debug = true");
        run("Integer.parseInt(\"y\")");
        assertThat(errors).singleElement().asString().contains("For input string: \"y\"", "at java.base/");
    }

    @Test
    void javaExpressionsInPipelinesAndBlocks() throws Exception {
        assertThat(run("java.util.List.of(\"apple\", \"banana\", \"orange\") | filter { $_.contains(\"b\") }"))
                .isEqualTo("banana\n");
        assertThat(run("items | filter { List.of(\"item1\", \"item3\").contains($_.name) } | count")).isEqualTo("2\n");
        Files.createDirectories(tmp.resolve("sous"));
        Files.writeString(tmp.resolve("f.txt"), "x");
        assertThat(run("new java.io.File(\"" + tmp.toString().replace("\\", "\\\\")
                + "\").listFiles() | filter { $_.directory }")).contains("sous").doesNotContain("f.txt");
        assertThat(value("\"$(Math.max(1, 2)) et $(items -n 1).name\"")).isEqualTo("2 et Item[name=item1, size=10].name");
    }

    @Test
    void commandsStayCommands() throws Exception {
        run("java -version");
        assertThat(errors).containsExactly("unknown command: java");
        run("notepad.exe x");
        assertThat(errors).containsExactly("unknown command: notepad.exe");
    }

    @Test
    void unknownNamesAndMembers() throws Exception {
        run("java.utl.List.of(1)");
        assertThat(errors).containsExactly("class not found: java.utl.List");
        run("Math.nope(1)");
        assertThat(errors).containsExactly("Math has no static method nope()");
        run("Math.max(\"a\", 1)");
        assertThat(errors).singleElement().asString().contains("no overload of max", "max(int, int)");
        run("new Runnable()");
        assertThat(errors).singleElement().asString().contains("abstract class or interface");
        run("$x = Math.NOPE");
        assertThat(errors).containsExactly("Math has no static field NOPE");
    }

    @Test
    void systemExitAndRefusedCalls() throws Exception {
        run("System.setOut(null)");
        assertThat(errors).singleElement().asString().contains("System.setOut is refused");
        run("System.exit(4)");
        assertThat(session.exitRequest()).hasValue(4);
    }

    @Test
    void helpForJavaClasses() throws Exception {
        assertThat(run("help java.util.List")).contains("interface java.util.List", "Static methods:",
                "of(Object...) → List", "Methods:", "size() → int");
        assertThat(run("help StringBuilder")).contains("class java.lang.StringBuilder", "Constructors:",
                "new StringBuilder(String)");
        assertThat(run("help Math")).contains("static PI : double");
        run("help Nope");
        assertThat(errors).containsExactly("help: unknown command or class: Nope");
    }

    @Test
    void cancellationIsCooperativeInJavaCallbacks() throws Exception {
        var calls = new java.util.concurrent.atomic.AtomicLong();
        session.setVariable("calls", calls);
        var runner = Thread.ofPlatform().start(() -> {
            try {
                interpreter.execute("Stream.iterate(0, { $_ + 1 }).forEach({ $calls.incrementAndGet() })");
            } catch (Exception _) {
                // expected: cancellation
            }
        });
        Waits.until("the callback runs", () -> calls.get() > 0);
        runner.interrupt();
        runner.join(5_000);
        assertThat(runner.isAlive()).isFalse();
    }

    @Test
    void primitiveStreamsAreUnrolledLikeStreams() throws Exception {
        // Pipeline: IntStream, LongStream, DoubleStream emit their elements (boxed).
        assertThat(run("IntStream.range(0, 3) | filter { i -> i > 0 }")).isEqualTo("1\n2\n");
        assertThat(run("LongStream.of(5, 6) | filter { n -> n > 5 }")).isEqualTo("6\n");
        assertThat(run("IntStream.range(0, 4) | count")).isEqualTo("4\n");
        // Displaying a stream directly: its elements, not "IntPipeline$Head@…".
        assertThat(run("IntStream.rangeClosed(1, 3)")).isEqualTo("1\n2\n3\n");
        assertThat(run("Stream.of(\"a\", \"b\")")).isEqualTo("a\nb\n");
        assertThat(run("DoubleStream.of(1.5)")).isEqualTo("1.5\n");
        // *. on a stream of primitives.
        assertThat(run("IntStream.range(0, 2)*.toString()")).isEqualTo("0\n1\n");
        // Primitive optionals: unrolled in a pipeline (empty → nothing).
        assertThat(run("IntStream.range(0, 5).max() | filter { m -> m == 4 }")).isEqualTo("4\n");
        assertThat(run("IntStream.empty().max() | count")).isEqualTo("0\n");
        assertThat(errors).isEmpty();
    }
}
