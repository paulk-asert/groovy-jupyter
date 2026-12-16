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

import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.control.customizers.ImportCustomizer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The imports a session remembers, re-applied to each later cell.
 * <p>
 * Each import is keyed by the name it binds: its alias, or the class's simple
 * name ({@code List} for {@code import java.util.List}), or for a static import
 * the member's name; a star import is keyed by itself, as star imports never clash.
 * <ul>
 *   <li>A cell's own imports win: remembered imports binding the same names are
 *       left out of that cell's compile (so it can't fail with "The name List is
 *       already declared"), and the cell's imports replace them from then on, as a
 *       later assignment replaces a variable. Code compiled earlier keeps the class
 *       it was compiled against.</li>
 *   <li>A profile's imports never take a name the session already has: they apply
 *       to that profile's own later cells, but the session keeps its meaning, and a
 *       note suggests an alias. Which profiles get combined can't be known in
 *       advance, so the first to claim a name keeps it.</li>
 * </ul>
 * The kernel's own {@code import static groovyx.jupyter.Notebook.*} is always there.
 */
final class SessionImports extends CompilationCustomizer {

    // a top-level import line: import [static] fq.Name[.*] [as Alias]
    private static final Pattern IMPORT_LINE = Pattern.compile(
            "^\\s*import\\s+(static\\s+)?([\\w$]+(?:\\.[\\w$]+)*(?:\\.\\*)?)(?:\\s+as\\s+([\\w$]+))?\\s*;?\\s*$",
            Pattern.MULTILINE);

    private static final String NOTEBOOK = "groovyx.jupyter.Notebook";

    /** One remembered import; {@code origin} is "cell" or "profile 'name'". */
    record Entry(String key, boolean isStatic, String target, String alias, String origin) {

        String source() {
            return "import " + (isStatic ? "static " : "") + target + (alias != null ? " as " + alias : "");
        }

        boolean sameImport(Entry other) {
            return source().equals(other.source());
        }

        void addTo(ImportCustomizer imports) {
            boolean star = target.endsWith(".*");
            String base = star ? target.substring(0, target.length() - 2) : target;
            if (isStatic && star) {
                imports.addStaticStars(base);
            } else if (isStatic) {
                int dot = base.lastIndexOf('.');
                if (alias != null) {
                    imports.addStaticImport(alias, base.substring(0, dot), base.substring(dot + 1));
                } else {
                    imports.addStaticImport(base.substring(0, dot), base.substring(dot + 1));
                }
            } else if (star) {
                imports.addStarImports(base);
            } else if (alias != null) {
                imports.addImport(alias, base);
            } else {
                imports.addImports(base);
            }
        }
    }

    private final Map<String, Entry> remembered = new LinkedHashMap<>();
    // per profile being loaded: its imports that yielded to the session's, still seen by its own later cells
    private final Map<String, Map<String, Entry>> yielded = new HashMap<>();
    private ImportCustomizer current;

    SessionImports() {
        super(CompilePhase.CONVERSION);
        prepare("", null);
    }

    static List<Entry> parse(String source, String origin) {
        List<Entry> entries = new ArrayList<>();
        Matcher m = IMPORT_LINE.matcher(source);
        while (m.find()) {
            boolean isStatic = m.group(1) != null;
            String target = m.group(2);
            String alias = m.group(3);
            String name;
            if (target.endsWith(".*")) {
                name = target;
            } else {
                name = alias != null ? alias : target.substring(target.lastIndexOf('.') + 1);
            }
            entries.add(new Entry((isStatic ? "static " : "") + name, isStatic, target, alias, origin));
        }
        return entries;
    }

    /** Sets up the imports for compiling {@code source}, a cell or (with {@code profile}) a profile's cell. */
    void prepare(String source, String profile) {
        Map<String, Entry> visible = new LinkedHashMap<>(remembered);
        if (profile != null) {
            visible.putAll(yielded.getOrDefault(profile, Map.of()));
        }
        Set<String> own = new HashSet<>();
        for (Entry entry : parse(source, null)) {
            own.add(entry.key());
        }
        ImportCustomizer imports = new ImportCustomizer();
        imports.addStaticStars(NOTEBOOK);
        for (Entry entry : visible.values()) {
            if (!own.contains(entry.key())) {
                entry.addTo(imports);
            }
        }
        current = imports;
    }

    /** Remembers the imports of {@code source}, which compiled and ran. */
    void remember(String source, String profile) {
        String origin = profile == null ? "cell" : "profile '" + profile + "'";
        for (Entry entry : parse(source, origin)) {
            Entry existing = remembered.get(entry.key());
            if (existing != null && existing.sameImport(entry)) {
                continue; // keeps where it first came from
            }
            if (profile != null && existing != null) {
                yielded.computeIfAbsent(profile, p -> new LinkedHashMap<>()).put(entry.key(), entry);
                System.err.println(yieldNote(profile, existing, entry));
                continue;
            }
            remembered.remove(entry.key()); // re-added last, so imports() shows the order they took effect
            remembered.put(entry.key(), entry);
        }
    }

    /** A profile finished loading: its yielded imports go out of scope. */
    void endProfile(String profile) {
        yielded.remove(profile);
    }

    static String yieldNote(String profile, Entry existing, Entry wanted) {
        String name = wanted.key().replaceFirst("^static ", "");
        String prefix = camel(profile);
        String alias = wanted.isStatic()
                ? Character.toLowerCase(prefix.charAt(0)) + prefix.substring(1)
                        + Character.toUpperCase(name.charAt(0)) + name.substring(1)
                : prefix + name;
        return "note: profile '" + profile + "' imports " + wanted.target() + ", but " + name + " stays "
                + existing.target() + " (" + existing.origin() + "). Use the full name, or "
                + new Entry(wanted.key(), wanted.isStatic(), wanted.target(), alias, null).source();
    }

    private static String camel(String name) {
        StringBuilder out = new StringBuilder();
        for (String part : name.split("[^A-Za-z0-9]+")) {
            if (!part.isEmpty()) {
                out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return out.length() > 0 && Character.isJavaIdentifierStart(out.charAt(0)) ? out.toString() : "P" + out;
    }

    /** The remembered imports, in the order they took effect, for {@code imports()}. */
    List<Map<String, Object>> table() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Entry entry : remembered.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", entry.key());
            row.put("import", entry.source());
            row.put("from", entry.origin());
            rows.add(row);
        }
        return rows;
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
        current.call(source, context, classNode);
    }
}
