package io.powerj.bench.cwdfs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.ProviderMismatchException;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.spi.FileSystemProvider;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Prototype for the PowerJ v2 specification, feature 05 (decision 05-D6): a default file system provider that wraps the
 * platform's one and resolves relative paths against a current directory that the shell owns, instead of the directory
 * the JVM started in. Installed with {@code -Djava.nio.file.spi.DefaultFileSystemProvider=io.powerj.bench.cwdfs.CwdFileSystemProvider}.
 * <p>
 * Paths keep their Java meaning: {@code Path.of("x")} stays relative, prints {@code x}, and {@code dir.resolve(Path.of("x"))}
 * stays under {@code dir}; only the operations that reach the file system (open, read attributes, list, delete…) and
 * {@code toAbsolutePath()} see the current directory.
 * <p>
 * The code avoids lambdas and streams: the JDK loads this class while it starts, before everything that a lambda needs
 * is ready.
 * <p>
 * {@code -Dio.powerj.bench.cwdfs.nameCache=false} turns off the cache of {@link Path#getFileName()}, for a fair
 * comparison with the platform's provider, which has none.
 */
public final class CwdFileSystemProvider extends FileSystemProvider {

    private final FileSystemProvider delegate;
    private final CwdFileSystem fileSystem;
    /** The current directory, a path of the platform's provider, absolute. */
    private volatile Path currentDirectory;
    /** Changes at each {@code cd}: a path keeps the platform path it reached while this has not changed. */
    private volatile long directoryVersion;
    /** Whether a path keeps its {@link Path#getFileName()} (system property {@code io.powerj.bench.cwdfs.nameCache}). */
    final boolean nameCache;

    private static volatile CwdFileSystemProvider instance;

    /** Called by the JDK at startup, with the platform's default provider. */
    public CwdFileSystemProvider(FileSystemProvider delegate) {
        this.delegate = delegate;
        FileSystem platform = delegate.getFileSystem(URI.create("file:///"));
        this.fileSystem = new CwdFileSystem(this, platform);
        String start = System.getProperty("user.dir");
        this.currentDirectory = platform.getPath(start).toAbsolutePath();
        this.nameCache = !"false".equals(System.getProperty("io.powerj.bench.cwdfs.nameCache"));
        instance = this;
    }

    /** What the shell would call on {@code cd}: the directory is absolute. */
    public static void changeDirectory(String directory) {
        CwdFileSystemProvider provider = instance;
        if (provider == null) {
            throw new IllegalStateException("CwdFileSystemProvider is not the default file system provider");
        }
        Path target = provider.fileSystem.platform.getPath(directory);
        if (!target.isAbsolute()) {
            target = provider.currentDirectory.resolve(target);
        }
        provider.currentDirectory = target.normalize();
        provider.directoryVersion++;
    }

    public static Optional<String> currentDirectory() {
        CwdFileSystemProvider provider = instance;
        return provider == null ? Optional.empty() : Optional.of(provider.currentDirectory.toString());
    }

    CwdPath wrap(Path platformPath) {
        return platformPath == null ? null : new CwdPath(fileSystem, platformPath);
    }

    static Path unwrap(Path path) {
        if (path instanceof CwdPath cwdPath) {
            return cwdPath.platform();
        }
        if (path == null) {
            throw new NullPointerException();
        }
        throw new ProviderMismatchException();
    }

    /** The platform path that an operation on {@code path} must reach: relative paths start at the current directory. */
    Path reach(Path path) {
        if (path instanceof CwdPath cwdPath) {
            return cwdPath.reached();
        }
        throw path == null ? new NullPointerException() : new ProviderMismatchException();
    }

    @Override
    public String getScheme() {
        return delegate.getScheme();
    }

    @Override
    public FileSystem newFileSystem(URI uri, Map<String, ?> env) {
        throw new FileSystemAlreadyExistsException();
    }

    @Override
    public FileSystem getFileSystem(URI uri) {
        return fileSystem;
    }

    @Override
    public Path getPath(URI uri) {
        return wrap(delegate.getPath(uri));
    }

    @Override
    public SeekableByteChannel newByteChannel(Path path, Set<? extends OpenOption> options, FileAttribute<?>... attrs)
            throws IOException {
        return delegate.newByteChannel(reach(path), options, attrs);
    }

    @Override
    public FileChannel newFileChannel(Path path, Set<? extends OpenOption> options, FileAttribute<?>... attrs)
            throws IOException {
        return delegate.newFileChannel(reach(path), options, attrs);
    }

    @Override
    public AsynchronousFileChannel newAsynchronousFileChannel(Path path, Set<? extends OpenOption> options,
            ExecutorService executor, FileAttribute<?>... attrs) throws IOException {
        return delegate.newAsynchronousFileChannel(reach(path), options, executor, attrs);
    }

    @Override
    public InputStream newInputStream(Path path, OpenOption... options) throws IOException {
        return delegate.newInputStream(reach(path), options);
    }

    @Override
    public OutputStream newOutputStream(Path path, OpenOption... options) throws IOException {
        return delegate.newOutputStream(reach(path), options);
    }

    @Override
    public DirectoryStream<Path> newDirectoryStream(Path dir, DirectoryStream.Filter<? super Path> filter)
            throws IOException {
        Path asGiven = unwrap(dir);
        // The entries keep the form of the directory as it was given (relative stays relative), as in Java.
        return new CwdDirectoryStream(this, asGiven, delegate.newDirectoryStream(reach(dir), AcceptAll.INSTANCE), filter);
    }

    @Override
    public void createDirectory(Path dir, FileAttribute<?>... attrs) throws IOException {
        delegate.createDirectory(reach(dir), attrs);
    }

    @Override
    public void createSymbolicLink(Path link, Path target, FileAttribute<?>... attrs) throws IOException {
        delegate.createSymbolicLink(reach(link), unwrap(target), attrs); // the target is written as given
    }

    @Override
    public void createLink(Path link, Path existing) throws IOException {
        delegate.createLink(reach(link), reach(existing));
    }

    @Override
    public void delete(Path path) throws IOException {
        delegate.delete(reach(path));
    }

    @Override
    public boolean deleteIfExists(Path path) throws IOException {
        return delegate.deleteIfExists(reach(path));
    }

    @Override
    public Path readSymbolicLink(Path link) throws IOException {
        return wrap(delegate.readSymbolicLink(reach(link))); // the target as written in the link
    }

    @Override
    public void copy(Path source, Path target, CopyOption... options) throws IOException {
        delegate.copy(reach(source), reach(target), options);
    }

    @Override
    public void move(Path source, Path target, CopyOption... options) throws IOException {
        delegate.move(reach(source), reach(target), options);
    }

    @Override
    public boolean isSameFile(Path path, Path path2) throws IOException {
        return delegate.isSameFile(reach(path), reach(path2));
    }

    @Override
    public boolean isHidden(Path path) throws IOException {
        return delegate.isHidden(reach(path));
    }

    @Override
    public FileStore getFileStore(Path path) throws IOException {
        return delegate.getFileStore(reach(path));
    }

    @Override
    public void checkAccess(Path path, AccessMode... modes) throws IOException {
        delegate.checkAccess(reach(path), modes);
    }

    @Override
    public <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type, LinkOption... options) {
        return delegate.getFileAttributeView(reach(path), type, options);
    }

    @Override
    public <A extends BasicFileAttributes> A readAttributes(Path path, Class<A> type, LinkOption... options)
            throws IOException {
        return delegate.readAttributes(reach(path), type, options);
    }

    @Override
    public Map<String, Object> readAttributes(Path path, String attributes, LinkOption... options) throws IOException {
        return delegate.readAttributes(reach(path), attributes, options);
    }

    @Override
    public void setAttribute(Path path, String attribute, Object value, LinkOption... options) throws IOException {
        delegate.setAttribute(reach(path), attribute, value, options);
    }

    @Override
    public boolean exists(Path path, LinkOption... options) {
        return delegate.exists(reach(path), options);
    }

    @Override
    public <A extends BasicFileAttributes> A readAttributesIfExists(Path path, Class<A> type, LinkOption... options)
            throws IOException {
        return delegate.readAttributesIfExists(reach(path), type, options);
    }

    /** Accepts every entry: the caller's filter sees the wrapped paths. */
    private static final class AcceptAll implements DirectoryStream.Filter<Path> {
        static final AcceptAll INSTANCE = new AcceptAll();

        @Override
        public boolean accept(Path entry) {
            return true;
        }
    }

    /** The default file system, seen through the provider. */
    static final class CwdFileSystem extends FileSystem {
        final CwdFileSystemProvider provider;
        final FileSystem platform;

        CwdFileSystem(CwdFileSystemProvider provider, FileSystem platform) {
            this.provider = provider;
            this.platform = platform;
        }

        @Override
        public FileSystemProvider provider() {
            return provider;
        }

        @Override
        public void close() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public boolean isReadOnly() {
            return false;
        }

        @Override
        public String getSeparator() {
            return platform.getSeparator();
        }

        @Override
        public Iterable<Path> getRootDirectories() {
            List<Path> roots = new ArrayList<>();
            for (Path root : platform.getRootDirectories()) {
                roots.add(provider.wrap(root));
            }
            return roots;
        }

        @Override
        public Iterable<FileStore> getFileStores() {
            return platform.getFileStores();
        }

        @Override
        public Set<String> supportedFileAttributeViews() {
            return platform.supportedFileAttributeViews();
        }

        @Override
        public Path getPath(String first, String... more) {
            return provider.wrap(platform.getPath(first, more));
        }

        @Override
        public PathMatcher getPathMatcher(String syntaxAndPattern) {
            return new CwdPathMatcher(platform.getPathMatcher(syntaxAndPattern));
        }

        @Override
        public UserPrincipalLookupService getUserPrincipalLookupService() {
            return platform.getUserPrincipalLookupService();
        }

        @Override
        public WatchService newWatchService() throws IOException {
            return platform.newWatchService();
        }
    }

    private static final class CwdPathMatcher implements PathMatcher {
        private final PathMatcher platform;

        CwdPathMatcher(PathMatcher platform) {
            this.platform = platform;
        }

        @Override
        public boolean matches(Path path) {
            return platform.matches(unwrap(path));
        }
    }

    /** The entries of a directory, wrapped, in the form of the directory as given. */
    private static final class CwdDirectoryStream implements DirectoryStream<Path> {
        private final CwdFileSystemProvider provider;
        private final Path asGiven;
        private final DirectoryStream<Path> platform;
        private final DirectoryStream.Filter<? super Path> filter;

        CwdDirectoryStream(CwdFileSystemProvider provider, Path asGiven, DirectoryStream<Path> platform,
                DirectoryStream.Filter<? super Path> filter) {
            this.provider = provider;
            this.asGiven = asGiven;
            this.platform = platform;
            this.filter = filter;
        }

        @Override
        public Iterator<Path> iterator() {
            return new FilteringIterator(provider, asGiven, platform.iterator(), filter);
        }

        @Override
        public void close() throws IOException {
            platform.close();
        }
    }

    private static final class FilteringIterator implements Iterator<Path> {
        private final CwdFileSystemProvider provider;
        private final Path asGiven;
        private final boolean relative;
        private final Iterator<Path> platform;
        private final DirectoryStream.Filter<? super Path> filter;
        private Path next;

        FilteringIterator(CwdFileSystemProvider provider, Path asGiven, Iterator<Path> platform,
                DirectoryStream.Filter<? super Path> filter) {
            this.provider = provider;
            this.asGiven = asGiven;
            this.relative = !asGiven.isAbsolute();
            this.platform = platform;
            this.filter = filter;
        }

        @Override
        public boolean hasNext() {
            while (next == null && platform.hasNext()) {
                Path entry = platform.next();
                // the platform's entry is the path reached; the form as given (relative) is built only if asked
                CwdPath wrapped = relative ? new CwdPath(provider.fileSystem, asGiven, entry, provider.directoryVersion)
                        : provider.wrap(entry);
                try {
                    if (filter == null || filter.accept(wrapped)) {
                        next = wrapped;
                    }
                } catch (IOException e) {
                    throw new java.nio.file.DirectoryIteratorException(e);
                }
            }
            return next != null;
        }

        @Override
        public Path next() {
            if (!hasNext()) {
                throw new java.util.NoSuchElementException();
            }
            Path result = next;
            next = null;
            return result;
        }
    }

    /** A path of the default file system: a platform path, and the provider that knows the current directory. */
    static final class CwdPath implements Path {
        final CwdFileSystem fileSystem;
        /** The path as Java sees it (relative or absolute); built from {@link #parent} on first use if null. */
        private Path platform;
        /** For an entry of a relative directory: that directory, as given. */
        private final Path parent;
        /** The absolute platform path that operations reach, valid while {@link #version} is the provider's. */
        private Path reached;
        private long version;
        /** {@link #getFileName()}, kept: sorting by name asks for it at each comparison. */
        private Path fileName;

        CwdPath(CwdFileSystem fileSystem, Path platform) {
            this.fileSystem = fileSystem;
            this.platform = platform;
            this.parent = null;
            if (platform.isAbsolute()) {
                this.reached = platform;
                this.version = -1; // absolute: always valid
            }
        }

        /** An entry of the relative directory {@code parent}, which the platform listed as {@code reached}. */
        CwdPath(CwdFileSystem fileSystem, Path parent, Path reached, long version) {
            this.fileSystem = fileSystem;
            this.parent = parent;
            this.reached = reached;
            this.version = version;
        }

        Path platform() {
            Path p = platform;
            if (p == null) {
                p = parent.resolve(reached.getFileName());
                platform = p;
            }
            return p;
        }

        Path reached() {
            Path r = reached;
            if (r != null && (version == -1 || version == fileSystem.provider.directoryVersion)) {
                return r;
            }
            long v = fileSystem.provider.directoryVersion;
            r = fileSystem.provider.currentDirectory.resolve(platform());
            reached = r;
            version = v;
            return r;
        }

        private CwdPath wrap(Path path) {
            return fileSystem.provider.wrap(path);
        }

        @Override
        public FileSystem getFileSystem() {
            return fileSystem;
        }

        @Override
        public boolean isAbsolute() {
            return platform().isAbsolute();
        }

        @Override
        public Path getRoot() {
            return wrap(platform().getRoot());
        }

        @Override
        public Path getFileName() {
            if (!fileSystem.provider.nameCache) {
                return wrap(platform().getFileName());
            }
            Path name = fileName;
            if (name == null) {
                name = wrap(platform().getFileName());
                fileName = name;
            }
            return name;
        }

        @Override
        public Path getParent() {
            return wrap(platform().getParent());
        }

        @Override
        public int getNameCount() {
            return platform().getNameCount();
        }

        @Override
        public Path getName(int index) {
            return wrap(platform().getName(index));
        }

        @Override
        public Path subpath(int beginIndex, int endIndex) {
            return wrap(platform().subpath(beginIndex, endIndex));
        }

        @Override
        public boolean startsWith(Path other) {
            return other instanceof CwdPath cwdPath && platform().startsWith(cwdPath.platform());
        }

        @Override
        public boolean endsWith(Path other) {
            return other instanceof CwdPath cwdPath && platform().endsWith(cwdPath.platform());
        }

        @Override
        public Path normalize() {
            return wrap(platform().normalize());
        }

        @Override
        public Path resolve(Path other) {
            return wrap(platform().resolve(unwrap(other)));
        }

        @Override
        public Path relativize(Path other) {
            return wrap(platform().relativize(unwrap(other)));
        }

        @Override
        public URI toUri() {
            return fileSystem.provider.reach(this).toUri();
        }

        @Override
        public Path toAbsolutePath() {
            return platform().isAbsolute() ? this : wrap(reached());
        }

        @Override
        public Path toRealPath(LinkOption... options) throws IOException {
            return wrap(fileSystem.provider.reach(this).toRealPath(options));
        }

        @Override
        public WatchKey register(WatchService watcher, WatchEvent.Kind<?>[] events, WatchEvent.Modifier... modifiers)
                throws IOException {
            return fileSystem.provider.reach(this).register(watcher, events, modifiers);
        }

        @Override
        public int compareTo(Path other) {
            return platform().compareTo(unwrap(other));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof CwdPath cwdPath && platform().equals(cwdPath.platform());
        }

        @Override
        public int hashCode() {
            return platform().hashCode();
        }

        @Override
        public String toString() {
            return platform().toString();
        }
    }
}
