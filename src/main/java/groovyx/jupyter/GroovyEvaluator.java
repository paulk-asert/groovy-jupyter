/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package groovyx.jupyter;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovyShell;
import groovy.lang.Script;
import groovy.transform.ThreadInterrupt;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer;
import org.codehaus.groovy.runtime.DefaultGroovyMethods;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.codehaus.groovy.runtime.MethodClosure;
import org.codehaus.groovy.runtime.typehandling.DefaultTypeTransformation;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.lang.reflect.Modifier;
import java.net.MalformedURLException;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The evaluation engine for the Groovy kernel: a session-long {@link GroovyClassLoader}
 * plus a shared {@link Binding}, with each cell compiled as its own script.
 * <p>
 * Session semantics (phase 0):
 * <ul>
 *   <li>undeclared assignments ({@code x = 1}) AND top-level declarations
 *       ({@code def x = 1}, {@code int x = 1}, {@code def (a, b) = [1, 2]} — lifted by {@link DeclarationLifting})
 *       go to the shared binding and persist across cells;</li>
 *   <li>classes defined in a cell persist (they live in the session classloader);</li>
 *   <li>methods defined in a cell persist: they are registered in the binding as
 *       {@link MethodClosure}s, and Groovy's script method-missing fallback dispatches
 *       later calls to them;</li>
 *   <li>top-level imports are remembered and re-applied to subsequent cells; a later
 *       import of the same name replaces an earlier one ({@link SessionImports});</li>
 *   <li>{@code @Grab} resolves into the session classloader, so grabbed dependencies
 *       are session-wide;</li>
 *   <li>every cell is compiled with {@link ThreadInterrupt}, so a kernel interrupt
 *       actually stops runaway loops in cell code (loops inside third-party jars
 *       remain uninterruptible — restart the kernel for those);</li>
 *   <li>if the {@code groovy.jupyter.classOutputDir} system property or
 *       {@code GROOVY_JUPYTER_CLASS_DIR} environment variable is set, compiled cell
 *       classes are also written there (e.g. for Spark's
 *       {@code spark.repl.class.outputDir} class-shipping, or bytecode inspection).</li>
 * </ul>
 */
public class GroovyEvaluator {

    public enum Syntax {COMPLETE, INCOMPLETE, INVALID}

    private final Binding binding = new Binding();
    private final SessionClassLoader loader;
    /** Where a library's jar may have output transforms. */
    private static final String LIBRARY_TRANSFORMS = "META-INF/groovy/OutputTransforms.groovy";
    private final List<Object> libraryTransforms = new CopyOnWriteArrayList<>();
    private final Set<String> transformScripts = new HashSet<>(); // those already run
    private int transformsUrlCount = -1;
    private final SessionDrivers drivers;
    private final SessionImports imports = new SessionImports();
    private Path transformsFile;
    private final AtomicInteger cellCounter = new AtomicInteger();
    private final AtomicInteger asideCounter = new AtomicInteger();
    private final Map<String, String> cellSources = new ConcurrentHashMap<>(); // by file name, as in stack traces
    private final Object evalLock = new Object();
    private Thread evalThread;
    private volatile Script running; // the innermost, if a cell runs others
    private volatile boolean interrupted; // the cell that's running, or ran last
    private final List<CellListener> cellListeners = new CopyOnWriteArrayList<>();
    private boolean inCell; // guarded by evalLock
    private final Profiles profiles = new Profiles(this);
    private final Debugger debugger = new Debugger(this);
    private final NotebookRunner notebookRunner = new NotebookRunner(this);
    private final List<Function<String, List<String>>> cellRewriters = new CopyOnWriteArrayList<>(); // from rewriteCells
    private final Map<String, Object> profileHelpers = new ConcurrentHashMap<>(); // closures that profiles added, by name

    /** The evaluator running the current thread's cell, for cell-facing helpers such as {@code profile}. */
    private static final ThreadLocal<GroovyEvaluator> CURRENT = new ThreadLocal<>();

    public GroovyEvaluator() {
        this(GroovyEvaluator.class.getClassLoader());
    }

    /**
     * Package prefixes the session shares with the kernel classpath. Everything
     * else on the kernel classpath (Jackson, Gson, JeroMQ, slf4j, ...) is an
     * implementation detail kept invisible to cells, so {@code @Grab}bed libraries
     * bring their own versions without parent-first conflicts (e.g. Spark's
     * jackson-module-scala vs the Jackson that groovy-csv uses internally).
     */
    private static final String[] SHARED_PREFIXES = {
            "groovy.", "org.codehaus.groovy.", "org.apache.groovy.",
            "groovyx.jupyter.", "org.dflib.jjava.jupyter."
    };

    /**
     * Parent for the session classloader: shares only {@link #SHARED_PREFIXES}
     * classes with the kernel. Resources delegate fully (Groovy extension-module
     * and ServiceLoader discovery for the shipped modules relies on them).
     */
    static final class SessionParentClassLoader extends ClassLoader {

        private final ClassLoader kernelLoader;

        SessionParentClassLoader(ClassLoader kernelLoader) {
            // With explicit modules on the module path, the system loader becomes the
            // parent, but only so that ServiceLoader (which follows getParent())
            // finds the providers those modules declare: TornadoVM discovers its
            // backends that way, with the session loader as TCCL. Class loading
            // never delegates to it (loadClass below); without a module path the
            // parent stays null, as before.
            super(MODULE_PATH_MODULES.isEmpty() ? null : ClassLoader.getSystemClassLoader());
            this.kernelLoader = kernelLoader;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if (c == null) {
                    c = findClass(name); // no parent-first delegation: findClass decides what's shared
                }
                if (resolve) {
                    resolveClass(c);
                }
                return c;
            }
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            // the whole JDK first (platform loader covers every JDK module —
            // java.sql, org.ietf.jgss, jdk.incubator, ... — without package lists).
            // The JDK's built-in loaders share one package-to-module map, so the
            // platform loader also answers for the boot layer's module-path
            // modules: keep explicit ones (a kernelspec's deliberate launch-time
            // choice, e.g. TornadoVM's SDK), drop automatic ones (plain jars,
            // which stay hidden as they would be on the class path)
            try {
                Class<?> c = ClassLoader.getPlatformClassLoader().loadClass(name);
                Module module = c.getModule();
                if (JDK_MODULES.find(module.getName()).isPresent() || MODULE_PATH_MODULES.contains(module)) {
                    return c;
                }
            } catch (ClassNotFoundException ignored) {
                // not a JDK class; fall through to the shared kernel packages
            }
            for (String prefix : SHARED_PREFIXES) {
                if (name.startsWith(prefix)) {
                    return kernelLoader.loadClass(name);
                }
            }
            throw new ClassNotFoundException(name);
        }

        private static final java.lang.module.ModuleFinder JDK_MODULES = java.lang.module.ModuleFinder.ofSystem();

        /**
         * The boot layer's explicit (module-info) modules outside the JDK, i.e.
         * those a kernelspec put on the module path. JDK modules don't count, even
         * those the system loader defines (jdk.compiler, ...), nor do automatic ones.
         */
        private static final java.util.Set<Module> MODULE_PATH_MODULES = ModuleLayer.boot().modules().stream()
                .filter(m -> !m.getDescriptor().isAutomatic() && JDK_MODULES.find(m.getName()).isEmpty())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        @Override
        public URL getResource(String name) {
            return sharedResource(name) ? kernelLoader.getResource(name) : null;
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            return sharedResource(name) ? kernelLoader.getResources(name)
                    : java.util.Collections.emptyEnumeration();
        }

        /**
         * Resources follow the class-visibility rules, or ServiceLoader-driven
         * lookups (run with the session TCCL) would discover provider files whose
         * classes are hidden — e.g. the JDK's XMLInputFactory FactoryFinder seeing
         * a kernel-internal Woodstox registration it can't instantiate. Only
         * Groovy/kernel-owned service registrations and shared-package resources
         * are delegated; JDK factories then fall back to their platform defaults.
         */
        private static boolean sharedResource(String name) {
            if (name.startsWith("META-INF/services/")) {
                String service = name.substring("META-INF/services/".length());
                return service.startsWith("groovy.")
                        || service.startsWith("org.codehaus.groovy.")
                        || service.startsWith("org.apache.groovy.")
                        || service.startsWith("groovyx.jupyter.")
                        || service.startsWith("org.dflib.jjava.jupyter.");
            }
            if (name.startsWith("META-INF/groovy/")) {
                return true; // extension-module descriptors of the shipped modules
            }
            String dotted = name.replace('/', '.');
            for (String prefix : SHARED_PREFIXES) {
                if (dotted.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class SessionClassLoader extends GroovyClassLoader {

        private static final AtomicLong DEFINED = new AtomicLong();

        private final Map<String, URL> classFiles = new ConcurrentHashMap<>(); // of classes defined in cells, by path

        SessionClassLoader(ClassLoader parent, CompilerConfiguration config) {
            super(parent, config);
        }

        Class<?> loaded(String name) {
            Class<?> compiled = getClassCacheEntry(name);
            return compiled != null ? compiled : findLoadedClass(name);
        }

        @Override
        protected ClassCollector createCollector(CompilationUnit unit, SourceUnit source) {
            return new ClassCollector(new InnerLoader(this), unit, source) {
                @Override
                protected Class<?> createClass(byte[] code, ClassNode classNode) {
                    String path = classNode.getName().replace('.', '/') + ".class";
                    // Groovy remembers what it reads by URL, in the whole JVM, so a class defined again needs another
                    classFiles.put(path, inMemory(DEFINED.incrementAndGet() + "/" + path, code));
                    return super.createClass(code, classNode);
                }
            };
        }

        /** A cell's class files too, as those of a library's jar can be: Flink, for one, reads a function's to learn its parameters. */
        @Override
        public URL findResource(String name) {
            URL classFile = classFiles.get(name);
            return classFile == null ? super.findResource(name) : classFile;
        }

        @SuppressWarnings("deprecation") // its replacement needs JDK 20
        private static URL inMemory(String path, byte[] content) {
            try {
                return new URL(null, "cell:" + path, new URLStreamHandler() {
                    @Override
                    protected URLConnection openConnection(URL url) {
                        return new URLConnection(url) {
                            @Override
                            public void connect() {
                            }

                            @Override
                            public InputStream getInputStream() {
                                return new ByteArrayInputStream(content);
                            }

                            @Override
                            public int getContentLength() {
                                return content.length;
                            }
                        };
                    }
                });
            } catch (MalformedURLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public GroovyEvaluator(ClassLoader parent) {
        CompilerConfiguration config = new CompilerConfiguration();
        config.setScriptBaseClass(CellScript.class.getName());
        config.addCompilationCustomizers(
                imports,
                new DeclarationLifting(),
                new PausePoints(debugger::covers),
                new ASTTransformationCustomizer(ThreadInterrupt.class));
        String classDir = System.getProperty("groovy.jupyter.classOutputDir",
                System.getenv("GROOVY_JUPYTER_CLASS_DIR"));
        if (classDir != null && !classDir.isBlank()) {
            File dir = new File(classDir);
            dir.mkdirs();
            config.setTargetDirectory(dir);
        }
        this.loader = new SessionClassLoader(new SessionParentClassLoader(parent), config);
        this.drivers = new SessionDrivers(loader);
    }

    public Binding getBinding() {
        return binding;
    }

    public GroovyClassLoader getClassLoader() {
        return loader;
    }

    /** The class of that name, from a cell or a library, if the session has used it already, or null. */
    Class<?> loadedClass(String name) {
        return loader.loaded(name);
    }

    /** The imports later cells get, as a table: the name each binds, the import, where it came from. */
    public java.util.List<java.util.Map<String, Object>> importsTable() {
        return imports.table();
    }

    /** A profile finished loading (see {@link SessionImports}). */
    void endProfile(String profile) {
        imports.endProfile(profile);
    }

    Debugger getDebugger() {
        return debugger;
    }

    NotebookRunner getNotebookRunner() {
        return notebookRunner;
    }

    public Profiles getProfiles() {
        return profiles;
    }

    /** The evaluator whose cell is running on this thread, or null outside a cell. */
    public static GroovyEvaluator current() {
        return CURRENT.get();
    }

    /**
     * Compiles and runs one cell. The returned value is the value of the last
     * expression in the cell (Groovy script semantics), or null. A cell containing
     * only declarations (classes, interfaces, etc.) is compiled into the session
     * classloader without running anything.
     */
    public Object eval(String source) {
        // startup profiles (GROOVY_JUPYTER_PROFILE) run ahead of the first cell, once
        Object started = evalNamed(null, null, null);
        if (started != null) {
            System.out.println(started);
        }
        loadTransforms();
        return asCell(() -> evalCell(source, "Cell" + cellCounter.incrementAndGet()));
    }

    /**
     * Tells {@code listener} of the cells that run from now on. If one is running, as when it loads the profile that
     * adds the listener, it's told of that one straight away.
     */
    public void addCellListener(CellListener listener) {
        boolean running;
        synchronized (evalLock) {
            cellListeners.add(listener);
            running = inCell;
        }
        if (running) {
            tell(listener, CellListener::started);
        }
    }

    private Object asCell(Supplier<Object> body) {
        return inSession(() -> {
            boolean nested;
            synchronized (evalLock) {
                nested = inCell;
                inCell = true;
            }
            if (nested) {
                return body.get();
            }
            interrupted = false;
            try {
                cellListeners.forEach(listener -> tell(listener, CellListener::started));
                return body.get();
            } catch (Throwable e) { // thrown again, once whoever is debugging it has had a look
                if (!interrupted) {
                    debugger.failed(e);
                }
                throw e;
            } finally {
                synchronized (evalLock) { // from here, an interrupt is too late for the cell
                    inCell = false;
                }
                Thread.interrupted(); // it's done its work, and mustn't stop what the listeners do
                debugger.ended();
                cellListeners.forEach(listener -> tell(listener, CellListener::finished));
            }
        });
    }

    /** A listener that fails is no reason for the cell to. */
    private static void tell(CellListener listener, Consumer<CellListener> what) {
        try {
            what.accept(listener);
        } catch (Exception | LinkageError | AssertionError e) {
            System.err.println("A cell listener failed: " + e);
        }
    }

    /** Where the user's own output transforms are, for the first cell to load. */
    void setTransformsFile(Path file) {
        transformsFile = file;
    }

    /**
     * Runs the user's {@code OutputTransforms.groovy} ahead of the first cell, with the session's {@code transforms}
     * to add to. As in groovyConsole, its own variables are kept to itself. A mistake in it doesn't stop the cell.
     */
    private void loadTransforms() {
        Path file = transformsFile;
        transformsFile = null; // once
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            String source = Files.readString(file);
            inSession(() -> {
                imports.prepare(null, Set.of(), Set.of());
                Class<?> parsed = loader.parseClass(source, "OutputTransforms.groovy");
                Binding own = new Binding();
                own.setVariable(OutputTransforms.VARIABLE, binding.getVariables().get(OutputTransforms.VARIABLE));
                InvokerHelper.createScript(parsed, own).run();
                return null;
            });
        } catch (Exception | LinkageError | AssertionError e) {
            System.err.println("Output transforms from " + file + " failed to load: " + e);
        }
    }

    /**
     * The output transforms of the libraries on the session's classpath, so far. Each is a script like the user's own,
     * but it sees none of the session's imports or variables, only {@code transforms}. One added by the cell
     * that's running is found too, since this is asked for each value shown.
     */
    synchronized List<?> libraryTransforms() {
        int urlCount = loader.getURLs().length;
        if (urlCount == transformsUrlCount) {
            return libraryTransforms;
        }
        transformsUrlCount = urlCount;
        ClassLoader previousContextLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(loader);
        try {
            for (URL script : Collections.list(loader.getResources(LIBRARY_TRANSFORMS))) {
                if (transformScripts.add(script.toString())) {
                    loadLibraryTransforms(script);
                }
            }
        } catch (IOException e) {
            System.err.println("Couldn't look for the output transforms of libraries: " + e);
        } finally {
            Thread.currentThread().setContextClassLoader(previousContextLoader);
        }
        return libraryTransforms;
    }

    private void loadLibraryTransforms(URL script) {
        try (InputStream in = script.openStream()) {
            List<Object> added = new ArrayList<>();
            Binding own = new Binding();
            own.setVariable(OutputTransforms.VARIABLE, added);
            new GroovyShell(loader, own).evaluate(new String(in.readAllBytes(), StandardCharsets.UTF_8), "LibraryOutputTransforms.groovy");
            libraryTransforms.addAll(added); // all of them, or none if it fails
        } catch (Exception | LinkageError | AssertionError e) {
            System.err.println("Output transforms from " + script + " failed to load: " + e);
        }
    }

    /** Runs the source of a notebook cell, this notebook's or another's, as {@code name}. */
    Object evalCell(String source, String name) {
        List<String> parts = cellParts(source);
        Object result = null;
        for (int i = 0; i < parts.size(); i++) {
            // the last part is the cell proper, as far as stack traces are concerned
            String part = i == parts.size() - 1 ? name : name + "_" + (i + 1);
            cellSources.put(part + ".groovy", parts.get(i));
            if (parts.get(i).equals(source)) {
                debugger.compiling(part + ".groovy", source);
            }
            result = evalNamed(parts.get(i), part, null);
        }
        return result;
    }

    /** The source of the cell a stack frame's file name stands for, or null if it isn't a cell's. */
    String cellSource(String fileName) {
        return fileName == null ? null : cellSources.get(fileName);
    }

    /**
     * Lets a compatibility profile accept cells that aren't Groovy, such as BeakerX's
     * {@code %%classpath}: {@code rewriter} gets the source of each later notebook cell
     * (not of profiles) and returns the Groovy to run instead, as one or more parts, each
     * compiled after the previous one ran. It must have no side effects, as it's also asked
     * about cells still being typed; it may throw to reject a cell. Of several, the first
     * to change a cell has it, whatever another may have thrown. Internal: there's no
     * rewriter unless a profile adds one, and cells are then compiled just as written.
     */
    public void rewriteCells(Function<String, List<String>> rewriter) {
        cellRewriters.add(rewriter);
    }

    private List<String> cellParts(String source) {
        List<String> asIs = List.of(source);
        RuntimeException refused = null;
        for (Function<String, List<String>> rewriter : cellRewriters) {
            try {
                List<String> parts = rewriter.apply(source);
                if (!asIs.equals(parts)) {
                    return parts;
                }
            } catch (RuntimeException e) { // unless it's for another
                refused = refused == null ? e : refused;
            }
        }
        if (refused != null) {
            throw refused;
        }
        return asIs;
    }

    /**
     * Compiles and runs source as a script named {@code scriptName}. Re-entrant:
     * a cell may evaluate further source (a profile it loads) on the same thread.
     * A null source loads the pending startup profiles instead.
     */
    Object eval(String source, String scriptName, String profile) {
        return evalNamed(source, scriptName, profile);
    }

    /** Runs code a cell left behind, such as a widget's listener, the way a cell runs. */
    void callback(Runnable body) {
        asCell(() -> {
            body.run();
            return null;
        });
    }

    private Object evalNamed(String source, String scriptName, String profile) {
        return inSession(() -> {
            if (source == null) {
                return profiles.loadPending();
            }
            imports.prepare(profile, callable(), definedClasses());
            Class<?> parsed = loader.parseClass(source, scriptName + ".groovy");
            drivers.registerNew(); // compiling may have grabbed a JDBC driver this source uses
            List<SessionImports.Entry> declared = imports.declared(); // before running, which may load a profile
            Set<String> before = profile == null ? Set.of() : callable();
            Object result = null;
            if (Script.class.isAssignableFrom(parsed)) {
                Script script = (Script) InvokerHelper.createScript(parsed, binding);
                Script outer = running;
                running = script;
                try {
                    result = script.run();
                } finally {
                    running = outer;
                }
                methods(script).forEach(binding::setVariable);
            }
            if (profile != null) {
                for (String name : callable()) {
                    if (!before.contains(name)) {
                        profileHelpers.put(name, binding.getVariables().get(name));
                    }
                }
            }
            // only remember imports from cells that compiled (and, for scripts, ran)
            imports.remember(declared, profile);
            return result;
        });
    }

    /** The names a cell can call that aren't the kernel's: closures and methods from earlier cells. */
    private Set<String> callable() {
        Set<String> names = new HashSet<>();
        for (Object variable : new ArrayList<>(binding.getVariables().entrySet())) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) variable;
            if (entry.getValue() instanceof Closure) {
                names.add(String.valueOf(entry.getKey()));
            }
        }
        return names;
    }

    /**
     * The session's variables, less what only looks like one: methods from cells, and what the kernel and its profiles add for
     * cells to call or set. For any thread, though a cell may be changing them.
     */
    Map<String, Object> ownVariables() {
        Map<String, Object> own = new LinkedHashMap<>();
        for (Map.Entry<?, ?> variable : snapshot()) {
            String name = String.valueOf(variable.getKey());
            Object value = variable.getValue();
            if (!(value instanceof MethodClosure) && !name.equals(OutputTransforms.VARIABLE)
                    && (value == null || profileHelpers.get(name) != value)) {
                own.put(name, value);
            }
        }
        return own;
    }

    private List<Map.Entry<?, ?>> snapshot() {
        while (true) {
            try {
                List<Map.Entry<?, ?>> all = new ArrayList<>();
                for (Object entry : binding.getVariables().entrySet()) {
                    Map.Entry<?, ?> variable = (Map.Entry<?, ?>) entry;
                    all.add(new AbstractMap.SimpleEntry<>(variable.getKey(), variable.getValue()));
                }
                return all;
            } catch (ConcurrentModificationException e) {
                Thread.onSpinWait(); // a cell has just added one
            }
        }
    }

    /** The classes earlier cells defined, by name. */
    Set<String> definedClasses() {
        Set<String> names = new TreeSet<>();
        for (Class<?> type : loader.getLoadedClasses()) {
            if (!Script.class.isAssignableFrom(type) && type.getName().indexOf('.') < 0 && type.getName().indexOf('$') < 0) {
                names.add(type.getName());
            }
        }
        return names;
    }

    /** Runs a profile's settings cell: with the session's imports, but in a scope of its own, which leaves nothing behind. */
    void evalApart(String source, String scriptName, String profile) {
        inSession(() -> {
            imports.prepare(profile, Set.of(), definedClasses());
            return InvokerHelper.createScript(loader.parseClass(source, scriptName + ".groovy"), new Binding()).run();
        });
    }

    /**
     * The value of code typed while a cell is paused, on a thread other than the cell's. It sees the session's variables
     * and imports, and {@code locals} ahead of those, but what it assigns is gone when it's done.
     */
    Object evalAside(String source, Map<String, Object> locals) {
        Binding own = new Binding();
        for (Map.Entry<?, ?> variable : snapshot()) {
            own.setVariable(String.valueOf(variable.getKey()), variable.getValue());
        }
        runningMethods().forEach(own::setVariable);
        locals.forEach((name, value) -> {
            if (!name.equals("this")) {
                own.setVariable(name, value);
            }
        });
        return InvokerHelper.createScript(compileAside(source), own).run();
    }

    /** The methods of the cell that's running, which later cells can't call until it's done. */
    private Map<String, Object> runningMethods() {
        Script script = running;
        return script == null ? Map.of() : methods(script);
    }

    Class<?> compileAside(String source) {
        imports.prepare(null, Set.of(), definedClasses());
        return loader.parseClass(source, "Aside" + asideCounter.incrementAndGet() + ".groovy");
    }

    /**
     * Whether code from {@link #compileAside} gives something Groovy takes as true, on the cell's own thread. It sees what
     * {@link #evalAside} does, and the properties of the object whose method it's in, but doesn't copy them, as it may be asked often.
     */
    boolean isTrueAside(Class<?> compiled, Map<String, Object> locals) {
        Object owner = locals.get("this");
        Binding own = new Binding() {
            @Override
            public Object getVariable(String name) {
                if (super.hasVariable(name)) {
                    return super.getVariable(name);
                }
                if (locals.containsKey(name)) {
                    return locals.get(name);
                }
                if (hasProperty(name)) {
                    return InvokerHelper.getProperty(owner, name);
                }
                Object method = !binding.hasVariable(name) || binding.getVariable(name) instanceof MethodClosure ? runningMethods().get(name) : null;
                return method == null ? binding.getVariable(name) : method;
            }

            @Override
            public boolean hasVariable(String name) {
                return super.hasVariable(name) || locals.containsKey(name) || hasProperty(name) || binding.hasVariable(name) || runningMethods().containsKey(name);
            }

            private boolean hasProperty(String name) {
                return owner != null && DefaultGroovyMethods.hasProperty(owner, name) != null;
            }
        };
        return DefaultTypeTransformation.castToBoolean(InvokerHelper.createScript(compiled, own).run());
    }

    private Object inSession(Supplier<Object> body) {
        boolean outermost;
        synchronized (evalLock) {
            outermost = evalThread != Thread.currentThread();
            evalThread = Thread.currentThread();
        }
        GroovyEvaluator previousCurrent = CURRENT.get();
        CURRENT.set(this);
        // TCCL must be the session classloader while cell code runs: grabbed
        // libraries that use ServiceLoader/TCCL discovery (Spark's SparkSession
        // facade, JDBC DriverManager, logging bindings, ...) look there
        ClassLoader previousContextLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(loader);
        try {
            return body.get();
        } finally {
            Thread.currentThread().setContextClassLoader(previousContextLoader);
            CURRENT.set(previousCurrent);
            if (outermost) {
                synchronized (evalLock) {
                    evalThread = null;
                }
                // don't leak a pending interrupt into the channel loop / next cell
                Thread.interrupted();
            }
        }
    }

    /**
     * Interrupts the currently executing cell, if any. Cell code is compiled with
     * {@link ThreadInterrupt}, so loops and method entries in cell-defined code
     * observe the interrupt and abort with an InterruptedException.
     */
    public void interruptEval() {
        synchronized (evalLock) {
            if (evalThread != null) {
                evalThread.interrupt();
                if (inCell) {
                    interrupted = true;
                    cellListeners.forEach(listener -> tell(listener, CellListener::interrupted));
                }
            }
        }
    }

    /** Whether the user interrupted the cell that ran last. */
    boolean wasInterrupted() {
        return interrupted;
    }

    /**
     * The methods declared in a cell, which are callable from later cells once each is bound
     * as a MethodClosure, as Groovy's script method-missing fallback invokes.
     */
    private static Map<String, Object> methods(Script script) {
        Map<String, Object> methods = new LinkedHashMap<>();
        for (Method method : script.getClass().getDeclaredMethods()) {
            String name = method.getName();
            if (method.isSynthetic()
                    || !Modifier.isPublic(method.getModifiers())
                    || name.contains("$")
                    || name.equals("run")
                    || name.equals("main")) {
                continue;
            }
            methods.put(name, new MethodClosure(script, name));
        }
        return methods;
    }

    /**
     * Syntax-only probe used to answer is_complete_request. Compiles to the
     * CONVERSION phase with the Grab transformation disabled so probing never
     * triggers dependency resolution.
     */
    public Syntax checkSyntax(String code) {
        List<String> parts;
        try {
            parts = cellParts(code);
        } catch (RuntimeException e) {
            return Syntax.COMPLETE; // rejected by the rewriter: running the cell says why
        }
        for (String part : parts) {
            Syntax syntax = checkPart(part);
            if (syntax != Syntax.COMPLETE) {
                return syntax;
            }
        }
        return Syntax.COMPLETE;
    }

    /** Parses code without compiling it, or fetching what it grabs. */
    private SourceUnit parse(String code) throws IOException {
        CompilerConfiguration probeConfig = new CompilerConfiguration();
        probeConfig.setDisabledGlobalASTTransformations(Set.of("groovy.grape.GrabAnnotationTransformation"));
        try (GroovyClassLoader probeLoader = new GroovyClassLoader(loader, probeConfig)) {
            CompilationUnit unit = new CompilationUnit(probeConfig, null, probeLoader);
            SourceUnit source = unit.addSource("IsCompleteProbe.groovy", code);
            unit.compile(Phases.CONVERSION);
            return source;
        }
    }

    /** The lines of a cell with a statement to pause at: none if the cell isn't Groovy, and null if it can't be told yet. */
    NavigableSet<Integer> statementLines(String cell) {
        try {
            return cellParts(cell).equals(List.of(cell)) ? PausePoints.lines(parse(cell)) : new TreeSet<>();
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private Syntax checkPart(String code) {
        try {
            parse(code);
            return Syntax.COMPLETE;
        } catch (CompilationFailedException e) {
            // The Groovy parser reports code that stops mid-construct as "Missing '<token>'"
            // (or an explicit <EOF> mention); genuine errors report "Unexpected input/character".
            String message = String.valueOf(e.getMessage());
            return message.contains("Missing '") || message.contains("<EOF>")
                    ? Syntax.INCOMPLETE
                    : Syntax.INVALID;
        } catch (Exception e) {
            return Syntax.COMPLETE; // abstain on unexpected probe failures
        }
    }
}
