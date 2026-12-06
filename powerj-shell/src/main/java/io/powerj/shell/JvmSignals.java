package io.powerj.shell;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The signals of the JVM, for {@code on-event} (specification FR-82): what {@link SystemProcessEnd} uses to know which
 * signal ends the process, and to take Ctrl+C in a script. The name tells it from {@code io.powerj.fs.ProcessSignals},
 * which sends signals to other processes.
 * <ul>
 *   <li>{@link #watch}: tells which signal ends the process (the {@code signal} of an {@link ExitEvent}). The handler
 *       records the signal, then hands it to the handler that was there: the JVM's own, which ends the process with 128 +
 *       the number of the signal and runs the shutdown hooks. The process therefore ends as it would have; nothing here
 *       ends it.</li>
 *   <li>{@link #handle}: the signal no longer ends the process; it is handled instead. A script takes Ctrl+C this way, to
 *       cancel its line as the interactive shell does (the {@code int} event).</li>
 * </ul>
 * <p>
 * Through {@code sun.misc.Signal}, of the module {@code jdk.unsupported}, by reflection, as JLine does for Ctrl+C:
 * compiling against {@code sun.misc} is a warning that cannot be suppressed, and the build refuses warnings. Where that
 * module is missing, nothing is watched and the signals keep their effect. The signals of the process are a concern of
 * the shell, not of the engine: this class is the one exception, outside of the engine, to the rule of ArchUnit that only
 * the engine reflects (#130). That rule is about reading objects; this reflects on the API of the JDK.
 */
final class JvmSignals {

    private static final Logger LOG = Logger.getLogger(JvmSignals.class.getName());

    private JvmSignals() {
    }

    /**
     * Calls {@code received} when the signal comes, just before the process ends.
     *
     * @param name {@code TERM}, {@code HUP}, {@code INT}
     * @return {@code false} if nothing is watched: the platform has no such signal ({@code HUP} on Windows), the process
     *         ignores it ({@code nohup}), or the JVM keeps it for itself
     */
    static boolean watch(String name, Runnable received) {
        return install(name, received, true);
    }

    /**
     * Runs {@code received} when the signal comes, instead of what the signal did: it no longer ends the process. A signal
     * that the process ignores stays ignored: under {@code nohup}, or {@code SIGINT} for a command started in the
     * background by a shell without job control, which nobody means to stop with Ctrl+C.
     *
     * @param name {@code INT}
     * @return {@code false} if the signal is not handled: the platform has no such signal, the process ignores it, or the
     *         JVM keeps it for itself; it then keeps its effect
     */
    static boolean handle(String name, Runnable received) {
        return install(name, received, false);
    }

    private static boolean install(String name, Runnable received, boolean chain) {
        try {
            return new Api().install(name, received, chain);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.log(Level.FINE, () -> "SIG" + name + " is not handled: " + e);
            return false;
        }
    }

    /** {@code sun.misc.Signal} and {@code sun.misc.SignalHandler}. */
    private static final class Api {

        private final Class<?> signalType;
        private final Class<?> handlerType;
        private final Method install;
        private final Method handle;
        private final Object ignore;
        private final Object byDefault;

        Api() throws ReflectiveOperationException {
            signalType = Class.forName("sun.misc.Signal");
            handlerType = Class.forName("sun.misc.SignalHandler");
            install = signalType.getMethod("handle", signalType, handlerType);
            handle = handlerType.getMethod("handle", signalType);
            ignore = handlerType.getField("SIG_IGN").get(null);
            byDefault = handlerType.getField("SIG_DFL").get(null);
        }

        /** @param chain whether the handler that was there runs after {@code received}, the signal keeping its effect */
        boolean install(String name, Runnable received, boolean chain) throws ReflectiveOperationException {
            Object signal;
            try {
                signal = signalType.getConstructor(String.class).newInstance(name);
            } catch (InvocationTargetException e) {
                return false; // unknown signal on this platform
            }
            var previous = new CompletableFuture<Object>();
            Object handler = Proxy.newProxyInstance(JvmSignals.class.getClassLoader(), new Class<?>[] {handlerType},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "handle" -> {
                            received.run();
                            if (chain) {
                                chain(name, previous.join(), args[0]);
                            }
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> "PowerJ handler of SIG" + name;
                    });
            Object old;
            try {
                old = install.invoke(null, signal, handler);
            } catch (InvocationTargetException e) {
                return false; // used by the JVM or the system (-Xrs): nothing was installed
            }
            previous.complete(old); // a signal that came meanwhile waits for it
            if (old == ignore || chain && old == byDefault) {
                // SIG_IGN under nohup, or SIG_DFL when there is no Java handler to hand over to: the signal keeps its effect
                install.invoke(null, signal, old);
                return false;
            }
            return true;
        }

        /** Runs the handler that was there before: the JVM's ends the process. */
        private void chain(String name, Object previous, Object signal) {
            if (previous == null || previous == ignore || previous == byDefault) {
                return;
            }
            try {
                handle.invoke(previous, signal);
            } catch (InvocationTargetException e) {
                LOG.log(Level.WARNING, "The previous handler of SIG" + name + " failed", e.getCause());
            } catch (ReflectiveOperationException e) {
                LOG.log(Level.WARNING, "The previous handler of SIG" + name + " cannot be called", e);
            }
        }
    }
}
