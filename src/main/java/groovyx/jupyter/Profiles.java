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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * into the session.
 * <p>
 * {@code profile 'name'} looks for {@code name.groovy} on the profile path
 * ({@code groovy.jupyter.profilePath} system property or
 * {@code GROOVY_JUPYTER_PROFILE_PATH}, path-separator separated), then in
 * {@code ~/.groovy-jupyter/profiles}, then among the profiles built into the
 * kernel; the first found wins, so a user's {@code spark.groovy} replaces the
 * built-in one. A name ending in {@code .groovy} is read as a file path.
 * Loading is idempotent, and profiles may load other profiles.
 * <p>
 * Profiles named by the {@code groovy.jupyter.profile} system property or
 * {@code GROOVY_JUPYTER_PROFILE} (comma separated) load before the first cell
 * runs, which lets a kernelspec pair its JVM flags with a profile.
 */
public final class Profiles {

    /** Script class names of profile cells start with this (see {@link DeclarationLifting}). */
    static final String SCRIPT_PREFIX = "profile_";

    /** Built-in profiles, shipped as resources under {@code groovyx/jupyter/profiles/}. */
    static final List<String> BUILT_IN = List.of("spark", "spark-connect", "jitnn", "jitnn-gpu", "matrix", "smile");

    private static final Pattern CELL_SEPARATOR = Pattern.compile("(?m)^//\\s*%%.*$");

    private final GroovyEvaluator evaluator;
    private final List<Path> searchPath = new ArrayList<>();
    private final Set<String> loaded = new LinkedHashSet<>();
    private final Set<String> loading = new LinkedHashSet<>();
    private final List<String> pending = new ArrayList<>();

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
        return java.util.Collections.unmodifiableSet(loaded);
    }

    /**
     * Loads the named profiles, in order, skipping any already loaded.
     * Returns what each newly loaded profile's last cell evaluated to
     * (one value, or a list for several), or a note if there was nothing new.
     */
    public Object load(String... names) {
        if (names.length == 0) {
            throw new IllegalArgumentException("profile name expected; profiles() lists them");
        }
        List<Object> results = new ArrayList<>();
        for (String name : names) {
            String key = key(name);
            if (loaded.contains(key)) {
                continue;
            }
            if (!loading.add(key)) {
                throw new IllegalStateException("profile '" + name + "' loads itself (via " + loading + ")");
            }
            try {
                Object result = null;
                List<String> cells = cells(read(name));
                for (int i = 0; i < cells.size(); i++) {
                    result = evaluator.eval(cells.get(i), scriptName(key, i + 1), key);
                }
                loaded.add(key);
                results.add(result);
            } finally {
                loading.remove(key);
                evaluator.endProfile(key);
            }
        }
        if (results.isEmpty()) {
            return "already loaded: " + String.join(", ", names);
        }
        return results.size() == 1 ? results.get(0) : results;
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

    /** The profiles that {@code profile} can find: name, description, where it's from, whether it's loaded. */
    public List<Map<String, Object>> available() {
        Map<String, Map<String, Object>> found = new LinkedHashMap<>();
        for (Path dir : searchPath) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(f -> f.getFileName().toString().endsWith(".groovy"))
                        .sorted()
                        .forEach(f -> {
                            String name = f.getFileName().toString().replaceFirst("\\.groovy$", "");
                            found.computeIfAbsent(name, n -> entry(n, readFile(f), f.toString()));
                        });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        for (String name : BUILT_IN) {
            found.computeIfAbsent(name, n -> entry(n, readBuiltIn(n), "built-in"));
        }
        return new ArrayList<>(found.values());
    }

    private Map<String, Object> entry(String name, String source, String from) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("profile", name);
        row.put("description", description(source));
        row.put("from", from);
        row.put("loaded", loaded.contains(name));
        return row;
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

    static List<String> cells(String source) {
        List<String> cells = new ArrayList<>();
        for (String cell : CELL_SEPARATOR.split(source)) {
            if (!cell.isBlank()) {
                cells.add(cell);
            }
        }
        return cells;
    }

    private String read(String name) {
        if (name.endsWith(".groovy")) {
            Path file = Path.of(name);
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("no profile file " + file.toAbsolutePath());
            }
            return readFile(file);
        }
        for (Path dir : searchPath) {
            Path file = dir.resolve(name + ".groovy");
            if (Files.isRegularFile(file)) {
                return readFile(file);
            }
        }
        if (BUILT_IN.contains(name)) {
            return readBuiltIn(name);
        }
        List<String> names = new ArrayList<>();
        for (Map<String, Object> row : available()) {
            names.add(String.valueOf(row.get("profile")));
        }
        throw new IllegalArgumentException("no profile '" + name + "'; available: " + String.join(", ", names)
                + " (add your own as " + searchPath.get(searchPath.size() - 1).resolve(name + ".groovy") + ")");
    }

    /** Files load by path; their key is the file's base name, like a named profile's. */
    private static String key(String name) {
        return name.endsWith(".groovy")
                ? Path.of(name).getFileName().toString().replaceFirst("\\.groovy$", "")
                : name;
    }

    private static String scriptName(String key, int cell) {
        return SCRIPT_PREFIX + key.replaceAll("[^A-Za-z0-9_]", "_") + "_" + cell;
    }

    private static String readFile(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String readBuiltIn(String name) {
        try (InputStream in = Profiles.class.getResourceAsStream("profiles/" + name + ".groovy")) {
            if (in == null) {
                throw new IllegalStateException("built-in profile resource missing: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
