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

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Profiles: named preload scripts that set a session up for one kind of work
 * (Spark, jitNN on a GPU, ...), the runtime half of what a kernel-per-stack
 * would otherwise do. Launch-time needs (JDK, JVM flags) stay in the kernelspec;
 * a profile checks for them and says what's missing.
 * <p>
 * A profile is a Groovy script made of one or more cells separated by
 * {@code // %%} lines (the jupytext percent format), evaluated in the session
 * like notebook cells, each compiled after the previous one ran. So an early
 * cell can check prerequisites before a later cell's {@code @Grab} downloads
 * anything, or put a jar on the classpath that a later cell imports.
 * Unlike notebook cells, {@code def} declarations stay local to their cell:
 * only undeclared assignments ({@code spark = ...}), methods and imports carry
 * into the session. A cell marked {@code // %% settings} declares what can be set
 * about the profile, and runs before the others: see {@link ProfileSettings}.
 * <p>
 * <b>Versions.</b> A profile is versioned after its main component (Spark's
 * version for {@code spark}), and every released version stays available:
 * {@code profile 'spark'} loads the newest, {@code 'spark:4'} the newest 4.x,
 * {@code 'spark:4.3'} the newest 4.3.x, {@code 'spark:4.3.0'} exactly that
 * (see {@link ProfileVersion} for ordering and matching; pre-releases are only
 * picked when asked for, or when nothing else matches). "Newest" means newest in
 * this kernel: a notebook's profiles change only when the kernel is upgraded.
 * A released version never changes, helpers included.
 * <p>
 * <b>Where profiles come from.</b> Each directory on the profile path
 * ({@code groovy.jupyter.profilePath} system property or
 * {@code GROOVY_JUPYTER_PROFILE_PATH}, path-separator separated), then
 * {@code ~/.groovy-jupyter/profiles}, then the kernel's built-in profiles. A
 * directory can hold {@code name/<version>.groovy} files, or an unversioned
 * {@code name.groovy}, which an unversioned request prefers. The first place
 * with a match wins, so a user's {@code spark.groovy} replaces the built-in
 * {@code spark}, while {@code 'spark:4.3'} still finds the built-in 4.3.x. A
 * name ending in {@code .groovy} is read as a file path.
 * <p>
 * Loading is idempotent: asking again for a loaded profile does nothing when the
 * loaded version matches; asking for a different version is an error, as a
 * session can't unload one. Profiles may load other profiles (pinned, so a
 * profile version always loads the same ones).
 * <p>
 * Profiles named by the {@code groovy.jupyter.profile} system property or
 * {@code GROOVY_JUPYTER_PROFILE} (comma separated, e.g. {@code spark:4.3,matrix})
 * load before the first cell runs, which lets a kernelspec pair its JVM flags
 * with a profile.
 */
public final class Profiles {

    /** Script class names of profile cells start with this (see {@link DeclarationLifting}). */
    static final String SCRIPT_PREFIX = "profile_";

    private static final String BUILT_IN_DIR = "profiles/";

    private static final Pattern CELL_SEPARATOR = Pattern.compile("(?m)^//\\s*%%(.*)$");

    /** A cell, and whether it's marked as one that declares settings. */
    record Cell(String source, boolean settings) {
    }

    /** One loadable profile: name, version (null: unversioned), where it's from, its source. */
    record Candidate(String name, String version, String from, Supplier<String> source) {

        String label() {
            return version == null ? name : name + ":" + version;
        }
    }

    private final GroovyEvaluator evaluator;
    private final List<Path> searchPath = new ArrayList<>();
    private final Map<String, Candidate> loaded = new LinkedHashMap<>();
    private final Set<String> loading = new LinkedHashSet<>();
    private final List<String> pending = new ArrayList<>();
    private final Map<String, ProfileSettings> settings = new HashMap<>(); // of the profiles loaded or loading
    private final Map<String, Map<String, Object>> asked = new LinkedHashMap<>(); // by profile, what profileSettings asked for
    private final Deque<ProfileSettings> loadingSettings = new ArrayDeque<>(); // innermost first

    Profiles(GroovyEvaluator evaluator) {
        this.evaluator = evaluator;
        String path = setting("groovy.jupyter.profilePath", "GROOVY_JUPYTER_PROFILE_PATH");
        if (path != null) {
            for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
                if (!entry.isBlank()) {
                    searchPath.add(Path.of(entry.trim()));
                }
            }
        }
        searchPath.add(Path.of(System.getProperty("user.home"), ".groovy-jupyter", "profiles"));
        String startup = setting("groovy.jupyter.profile", "GROOVY_JUPYTER_PROFILE");
        if (startup != null) {
            for (String name : startup.split(",")) {
                if (!name.isBlank()) {
                    pending.add(name.trim());
                }
            }
        }
    }

    private static String setting(String property, String env) {
        String value = System.getProperty(property, System.getenv(env));
        return value == null || value.isBlank() ? null : value;
    }

    /** Directories searched before the built-in profiles, in order (mutable, e.g. for tests). */
    List<Path> searchPath() {
        return searchPath;
    }

    /** Names of the profiles loaded so far, in load order. */
    public Set<String> loaded() {
        return Collections.unmodifiableSet(loaded.keySet());
    }

    /**
     * Loads profiles, in order: names ({@code spark}), names with a version
     * ({@code spark:4.3}) or {@code .groovy} file paths. Skips any already loaded.
     * Returns what each newly loaded profile's last cell evaluated to (one value,
     * or a list for several), or a note if there was nothing new.
     */
    public Object load(String... requests) {
        if (requests.length == 0) {
            throw new IllegalArgumentException("profile name expected; profiles() lists them");
        }
        List<Object> results = new ArrayList<>();
        for (String request : requests) {
            String name = nameOf(request);
            Candidate current = loaded.get(name);
            if (current != null) {
                String wanted = versionOf(request);
                if (wanted == null || (current.version() != null && ProfileVersion.matches(current.version(), wanted))) {
                    continue;
                }
                throw new IllegalStateException(current.label() + " is already loaded, and a session can't unload it: "
                        + "restart the kernel to load " + request);
            }
            if (!loading.add(name)) {
                throw new IllegalStateException("profile '" + name + "' loads itself (via " + loading + ")");
            }
            try {
                Candidate candidate = resolve(request);
                ProfileSettings own = declaredSettings(candidate);
                own.settle(asked(name), evaluator.getBinding().getVariables());
                settings.put(name, own);
                results.add(run(candidate, own));
                own.checkConnected();
                loaded.put(name, candidate);
            } finally {
                if (!loaded.containsKey(name)) {
                    ProfileSettings failed = settings.remove(name); // it can be set differently, and tried again
                    if (failed != null) {
                        failed.provided().forEach(evaluator.getBinding().getVariables()::remove);
                    }
                }
                loading.remove(name);
                evaluator.endProfile(name);
            }
        }
        if (results.isEmpty()) {
            return "already loaded: " + String.join(", ", requests);
        }
        return results.size() == 1 ? results.get(0) : results;
    }

    /** Runs a profile's cells, other than those for its settings. */
    private Object run(Candidate candidate, ProfileSettings own) {
        Object result = null;
        List<Cell> cells = parse(candidate.source().get());
        loadingSettings.push(own);
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (!cells.get(i).settings()) {
                    result = evaluator.eval(cells.get(i).source(), scriptName(candidate.name(), i + 1), candidate.name());
                }
            }
        } finally {
            loadingSettings.pop();
        }
        return result;
    }

    /** What a profile's settings cells declare, whether or not it's to be loaded. */
    private ProfileSettings declaredSettings(Candidate candidate) {
        ProfileSettings own = new ProfileSettings(candidate.name());
        List<Cell> cells = parse(candidate.source().get());
        loadingSettings.push(own);
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (cells.get(i).settings()) {
                    evaluator.evalApart(cells.get(i).source(), scriptName(candidate.name(), i + 1), candidate.name());
                }
            }
        } finally {
            loadingSettings.pop();
        }
        return own;
    }

    /** The settings of the profile whose cell is running, or null. */
    ProfileSettings loadingSettings() {
        return loadingSettings.peek();
    }

    private Map<String, Object> asked(String name) {
        return asked.getOrDefault(name, Map.of());
    }

    /**
     * The settings of the profiles that are loaded, or have been set ahead of loading, as table rows. If there
     * are none, a note of which profiles have some.
     */
    Object settings() {
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>(loaded.keySet());
        names.addAll(asked.keySet());
        names.forEach(name -> rows.addAll(settingsRows(name, settingsOf(name))));
        if (!rows.isEmpty()) {
            return rows;
        }
        List<String> having = names().stream()
                .filter(name -> parse(resolve(name).source().get()).stream().anyMatch(Cell::settings)).toList();
        return "no loaded profile has settings; these have some to set before loading them: " + String.join(", ", having);
    }

    /** Changes a profile's settings, all or none, and returns them all as table rows. */
    Object settings(String request, Map<String, ?> changes) {
        String name = nameOf(request);
        ProfileSettings own = settingsOf(request);
        Map<String, Object> checked = own.check(changes);
        if (settings.containsKey(name)) {
            own.change(checked, asked(name), evaluator.getBinding().getVariables());
        } else if (!checked.isEmpty()) {
            Map<String, Object> all = new HashMap<>(asked(name));
            all.putAll(checked);
            all.values().removeIf(java.util.Objects::isNull);
            if (all.isEmpty()) {
                asked.remove(name);
            } else {
                asked.put(name, all);
            }
        }
        return own.isEmpty() ? "the " + name + " profile has no settings" : settingsRows(name, own);
    }

    private ProfileSettings settingsOf(String request) {
        ProfileSettings own = settings.get(nameOf(request));
        return own != null ? own : declaredSettings(resolve(request));
    }

    private List<Map<String, Object>> settingsRows(String name, ProfileSettings own) {
        return own.rows(asked(name), evaluator.getBinding().getVariables());
    }

    /**
     * Loads {@code names}, then each {@code name: version} pair (a null or blank
     * version means the newest), as in {@code profile spark: '4.3', matrix: '2.6'}.
     */
    public Object load(Map<String, ?> versions, String... names) {
        List<String> requests = new ArrayList<>(List.of(names));
        versions.forEach((name, version) -> requests.add(version == null || version.toString().isBlank()
                ? name : name + ":" + version.toString().trim()));
        return load(requests.toArray(new String[0]));
    }

    /** Loads the startup profiles, once; called before the first cell runs. */
    Object loadPending() {
        if (pending.isEmpty()) {
            return null;
        }
        String[] names = pending.toArray(new String[0]);
        pending.clear(); // one attempt: a failing startup profile must not fail every cell
        return load(names);
    }

    /** Finds the profile a request names (package-private for tests). */
    Candidate resolve(String request) {
        if (request.endsWith(".groovy")) {
            Path file = Path.of(request);
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("no profile file " + file.toAbsolutePath());
            }
            return new Candidate(nameOf(request), null, file.toString(), () -> readFile(file));
        }
        String name = nameOf(request);
        String wanted = versionOf(request);
        List<List<Candidate>> sources = sources(name);
        for (List<Candidate> source : sources) {
            Candidate pick = pick(source, wanted);
            if (pick != null) {
                return pick;
            }
        }
        Set<String> versions = versions(sources);
        if (!versions.isEmpty()) {
            throw new IllegalArgumentException("no " + name + " profile matches " + wanted
                    + "; versions: " + String.join(", ", versions));
        }
        Path own = searchPath.get(searchPath.size() - 1);
        throw new IllegalArgumentException("no profile '" + name + "'; available: " + String.join(", ", names())
                + " (add your own as " + own.resolve(name + ".groovy") + " or "
                + own.resolve(name) + own.getFileSystem().getSeparator() + "<version>.groovy)");
    }

    /** The newest candidate matching {@code wanted}; an unversioned request prefers an unversioned file. */
    private static Candidate pick(List<Candidate> source, String wanted) {
        if (wanted == null) {
            for (Candidate candidate : source) {
                if (candidate.version() == null) {
                    return candidate;
                }
            }
        }
        List<Candidate> matching = new ArrayList<>();
        for (Candidate candidate : source) {
            if (candidate.version() != null && (wanted == null || ProfileVersion.matches(candidate.version(), wanted))) {
                matching.add(candidate);
            }
        }
        // pre-releases only when asked for, or when nothing else matches
        boolean wantRelease = wanted == null || ProfileVersion.isRelease(wanted);
        List<Candidate> releases = matching.stream().filter(c -> ProfileVersion.isRelease(c.version())).toList();
        List<Candidate> pool = wantRelease && !releases.isEmpty() ? releases : matching;
        return pool.stream().max((a, b) -> ProfileVersion.compare(a.version(), b.version())).orElse(null);
    }

    /** Each place, in search order, with its candidates for {@code name}. */
    private List<List<Candidate>> sources(String name) {
        List<List<Candidate>> sources = new ArrayList<>();
        for (Path dir : searchPath) {
            List<Candidate> found = new ArrayList<>();
            Path plain = dir.resolve(name + ".groovy");
            if (Files.isRegularFile(plain)) {
                found.add(new Candidate(name, null, plain.toString(), () -> readFile(plain)));
            }
            for (Path file : groovyFiles(dir.resolve(name))) {
                found.add(new Candidate(name, baseName(file), file.toString(), () -> readFile(file)));
            }
            if (!found.isEmpty()) {
                sources.add(found);
            }
        }
        List<Candidate> builtIn = new ArrayList<>();
        for (String version : builtIns().getOrDefault(name, List.of())) {
            builtIn.add(new Candidate(name, version, "built-in", () -> readBuiltIn(name, version)));
        }
        if (!builtIn.isEmpty()) {
            sources.add(builtIn);
        }
        return sources;
    }

    private static Set<String> versions(List<List<Candidate>> sources) {
        Set<String> versions = new TreeSet<>(ProfileVersion.ORDER);
        for (List<Candidate> source : sources) {
            for (Candidate candidate : source) {
                if (candidate.version() != null) {
                    versions.add(candidate.version());
                }
            }
        }
        return versions;
    }

    /** Every profile name: those on the profile path first, then the built-in ones. */
    private List<String> names() {
        Set<String> names = new LinkedHashSet<>();
        for (Path dir : searchPath) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> entries = Files.list(dir)) {
                entries.sorted().forEach(entry -> {
                    if (Files.isRegularFile(entry) && entry.toString().endsWith(".groovy")) {
                        names.add(baseName(entry));
                    } else if (Files.isDirectory(entry) && !groovyFiles(entry).isEmpty()) {
                        names.add(entry.getFileName().toString());
                    }
                });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        names.addAll(builtIns().keySet());
        return new ArrayList<>(names);
    }

    /**
     * The profiles that {@code profile} can find, as table rows: name, the version an
     * unversioned request loads, every version available, description, where it's
     * from, and the version loaded (empty if none).
     */
    public List<Map<String, Object>> available() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String name : names()) {
            Candidate newest = resolve(name);
            Candidate current = loaded.get(name);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("profile", name);
            row.put("version", newest.version() == null ? "unversioned" : newest.version());
            row.put("versions", String.join(", ", versions(sources(name))));
            row.put("description", description(newest.source().get()));
            row.put("from", newest.from());
            row.put("loaded", current == null ? "" : current.version() == null ? "unversioned" : current.version());
            rows.add(row);
        }
        return rows;
    }

    /** The first comment line, as a one-line description. */
    static String description(String source) {
        for (String line : source.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("//") && !CELL_SEPARATOR.matcher(trimmed).matches()) {
                return trimmed.substring(2).strip();
            }
        }
        return "";
    }

    static List<Cell> parse(String source) {
        List<Cell> cells = new ArrayList<>();
        Matcher separator = CELL_SEPARATOR.matcher(source);
        int start = 0;
        boolean settings = false;
        boolean more = true;
        while (more) {
            more = separator.find();
            String cell = source.substring(start, more ? separator.start() : source.length());
            if (!cell.isBlank()) {
                cells.add(new Cell(cell, settings));
            }
            if (more) {
                start = separator.end();
                settings = separator.group(1).strip().equals("settings");
            }
        }
        return cells;
    }

    /** A request's profile name: {@code spark} for {@code spark:4.3}, or a file's base name. */
    static String nameOf(String request) {
        if (request.endsWith(".groovy")) {
            return baseName(Path.of(request));
        }
        int colon = request.indexOf(':');
        return (colon < 0 ? request : request.substring(0, colon)).trim();
    }

    /** A request's version, or null for the newest. */
    static String versionOf(String request) {
        int colon = request.endsWith(".groovy") ? -1 : request.indexOf(':');
        String version = colon < 0 ? "" : request.substring(colon + 1).trim();
        return version.isEmpty() ? null : version;
    }

    private static String baseName(Path file) {
        return file.getFileName().toString().replaceFirst("\\.groovy$", "");
    }

    private static List<Path> groovyFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> Files.isRegularFile(f) && f.toString().endsWith(".groovy")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String scriptName(String name, int cell) {
        return SCRIPT_PREFIX + name.replaceAll("[^A-Za-z0-9_]", "_") + "_" + cell;
    }

    private static String readFile(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, List<String>> builtIns;

    /**
     * The built-in profiles and their versions, oldest first. They're listed in an
     * index the build generates ({@code profiles/index.txt}, one {@code name/version}
     * a line), as the resources in a jar can't be listed.
     */
    static synchronized Map<String, List<String>> builtIns() {
        if (builtIns == null) {
            Map<String, List<String>> index = new TreeMap<>();
            try (InputStream in = Profiles.class.getResourceAsStream(BUILT_IN_DIR + "index.txt")) {
                if (in == null) {
                    throw new IllegalStateException("built-in profile index missing: " + BUILT_IN_DIR + "index.txt");
                }
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                        .map(String::strip)
                        .filter(line -> line.contains("/"))
                        .forEach(line -> index.computeIfAbsent(line.substring(0, line.indexOf('/')), n -> new ArrayList<>())
                                .add(line.substring(line.indexOf('/') + 1)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            index.replaceAll((name, versions) -> versions.stream().sorted(ProfileVersion.ORDER).toList());
            builtIns = Collections.unmodifiableMap(index);
        }
        return builtIns;
    }

    static String readBuiltIn(String name, String version) {
        try (InputStream in = Profiles.class.getResourceAsStream(BUILT_IN_DIR + name + "/" + version + ".groovy")) {
            if (in == null) {
                throw new IllegalStateException("built-in profile resource missing: " + name + ":" + version);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
