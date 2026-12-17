package io.powerj.bench.cwdfs;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * Benchmark of feature 05 (decision 05-D6), Java side: walks a tree with and without {@link CwdFileSystemProvider},
 * depending on how the JVM was started.
 * <p>
 * {@code java -cp cwdfs.jar io.powerj.bench.cwdfs.WalkBench create <dir>}: builds the tree (1,000 folders of 100 files of
 * 1 KB). {@code … WalkBench run <dir> [warmups] [runs]}: walks it, then prints one line per measured run and the medians.
 * {@code … WalkBench check}: shows that relative paths follow the current directory of the provider.
 */
public final class WalkBench {

    private WalkBench() {
    }

    public static void main(String[] args) throws IOException {
        String command = args.length > 0 ? args[0] : "run";
        switch (command) {
            case "create" -> create(Path.of(args[1]));
            case "run" -> run(Path.of(args[1]), args.length > 2 ? Integer.parseInt(args[2]) : 2,
                    args.length > 3 ? Integer.parseInt(args[3]) : 10);
            case "check" -> check();
            default -> throw new IllegalArgumentException("create <dir> | run <dir> [warmups] [runs] | check");
        }
    }

    private static void create(Path root) throws IOException {
        byte[] content = new byte[1024];
        for (int d = 0; d < 1000; d++) {
            Path dir = Files.createDirectories(root.resolve("d%04d".formatted(d)));
            for (int f = 0; f < 100; f++) {
                Files.write(dir.resolve("f%03d.txt".formatted(f)), content);
            }
        }
        System.out.println("created 100000 files under " + root.toAbsolutePath());
    }

    private static void run(Path root, int warmups, int runs) throws IOException {
        System.out.println("provider: " + FileSystems.getDefault().provider().getClass().getName());
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long self = Thread.currentThread().threadId();
        List<Long> wall = new ArrayList<>();
        List<Long> cpu = new ArrayList<>();
        List<Long> allocated = new ArrayList<>();
        for (int i = 0; i < warmups + runs; i++) {
            long w0 = System.nanoTime();
            long c0 = threads.getCurrentThreadCpuTime();
            long a0 = threads.getThreadAllocatedBytes(self);
            long count;
            try (Stream<Path> paths = Files.walk(root)) {
                count = paths.count();
            }
            long bytes = sizes(root);
            long w1 = System.nanoTime();
            long c1 = threads.getCurrentThreadCpuTime();
            long a1 = threads.getThreadAllocatedBytes(self);
            if (i >= warmups) {
                wall.add(w1 - w0);
                cpu.add(c1 - c0);
                allocated.add(a1 - a0);
                System.out.printf("run %2d: %6.1f ms, CPU %6.1f ms, %6.1f MB allocated (%d paths, %d bytes)%n",
                        i - warmups + 1, (w1 - w0) / 1e6, (c1 - c0) / 1e6, (a1 - a0) / 1e6, count, bytes);
            }
        }
        System.out.printf("median: %.1f ms, CPU %.1f ms, %.1f MB allocated (Files.walk().count() then walkFileTree + attributes)%n",
                median(wall) / 1e6, median(cpu) / 1e6, median(allocated) / 1e6);
    }

    /** What a recursive listing does: every file, with its size and dates. */
    private static long sizes(Path root) throws IOException {
        long[] total = new long[1];
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                total[0] += attrs.size() + attrs.lastModifiedTime().toMillis() % 2;
                return FileVisitResult.CONTINUE;
            }
        });
        return total[0];
    }

    private static double median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    /** Relative paths follow the provider's current directory; their Java form does not change. */
    private static void check() throws IOException {
        Path tmp = Files.createTempDirectory("cwdfs");
        Files.writeString(tmp.resolve("notes.txt"), "in " + tmp);
        CwdFileSystemProvider.changeDirectory(tmp.toString());
        Path notes = Path.of("notes.txt");
        System.out.println("Path.of(\"notes.txt\")              -> " + notes + " (absolute: " + notes.isAbsolute() + ")");
        System.out.println("toAbsolutePath()                    -> " + notes.toAbsolutePath());
        System.out.println("Files.readString(notes)             -> " + Files.readString(notes));
        System.out.println("Path.of(\"/opt\").resolve(notes)      -> " + Path.of("/opt").resolve(notes));
        System.out.println("System.getProperty(\"user.dir\")      -> " + System.getProperty("user.dir"));
        System.out.println("new java.io.File(\"notes.txt\").exists() -> " + new java.io.File("notes.txt").exists());
        try (Stream<Path> list = Files.list(Path.of("."))) {
            System.out.println("Files.list(Path.of(\".\"))            -> " + list.toList());
        }
    }
}
