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
import org.codehaus.groovy.ast.ImportNode;
import org.codehaus.groovy.ast.ModuleNode;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.MethodPointerExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.ModuleImportHelper;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.control.customizers.ImportCustomizer;
import org.codehaus.groovy.syntax.Types;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.lang.module.ModuleFinder;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
 *   <li>A module's imports ({@code import module java.desktop}) are remembered as the packages
 *       the compiler found in it, so later cells needn't look for the module again.</li>
 *   <li>The classes the session defines win over star and module imports, as a Java package's
 *       own classes do: {@code import module java.desktop} doesn't take away a {@code Point}.</li>
 * </ul>
 * The kernel's own {@code import static groovyx.jupyter.Notebook.*} is always there, less any
 * helper whose name the user gave a closure or method, as an import would silently win over those;
 * and a profile's cells also have {@link ProfileSettings}' {@code setting}.
 */
final class SessionImports extends CompilationCustomizer {

    private static final String NOTEBOOK = "groovyx.jupyter.Notebook";
    private static final Set<String> HELPERS = helpers();
    private static final String FOR_PROFILES = "groovyx.jupyter.ProfileSettings";

    private static Set<String> helpers() {
        Set<String> names = new TreeSet<>(Set.of("HIDDEN"));
        for (Method method : Notebook.class.getMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                names.add(method.getName());
            }
        }
        return names;
    }

    // where the compiler has the packages of a module's import, it no longer has the module's name
    private static final Pattern MODULE = Pattern.compile("(?m)(?:^|;)\\s*import\\s+module\\s+([\\w.]+)");

    /**
     * One import; {@code key} is the name it binds, {@code alias} null unless it was given one, and
     * {@code packages} those of a module, each ending with a dot, or empty for any other import.
     */
    record Entry(String key, boolean isStatic, String target, String alias, List<String> packages) {

        Entry(String key, boolean isStatic, String target, String alias) {
            this(key, isStatic, target, alias, List.of());
        }

        /** Whether it brings whatever classes there are, rather than one it names. */
        boolean isWide() {
            return !isStatic && (target.endsWith(".*") || !packages.isEmpty());
        }

        String source() {
            return "import " + (isStatic ? "static " : "") + target + (alias != null ? " as " + alias : "");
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

    /** An import later cells get; {@code origin} is "cell" or "profile 'name'". */
    record Remembered(Entry entry, String origin) {
    }

    private final Map<String, Remembered> remembered = new LinkedHashMap<>();
    // per profile being loaded: its imports that yielded to the session's, still seen by its own later cells
    private final Map<String, Map<String, Remembered>> yielded = new HashMap<>();
    private Map<String, Remembered> visible = Map.of(); // what the source being compiled may see
    private Set<String> callable = Set.of();            // the closures and methods the session has
    private Set<String> classes = Set.of();             // the classes it defined
    private boolean forProfile;                         // whether it's a profile's
    private List<Entry> declared;                       // the imports it has itself
    private ImportCustomizer current;                   // what that leaves to add

    SessionImports() {
        super(CompilePhase.CONVERSION);
    }

    /** The imports a source declares itself, in order, from its parsed form. */
    private static List<Entry> declaredIn(SourceUnit source) {
        ModuleNode module = source.getAST();
        List<ImportNode> nodes = new ArrayList<>(module.getImports());
        nodes.addAll(module.getStarImports());
        nodes.addAll(module.getStaticImports().values());
        nodes.addAll(module.getStaticStarImports().values());
        nodes.sort(Comparator.comparingInt(ImportNode::getLineNumber).thenComparingInt(ImportNode::getColumnNumber));
        List<Entry> entries = new ArrayList<>();
        for (ImportNode node : nodes) {
            String target;
            String name; // what it's called without an alias
            if (node.isStar()) {
                // a package name ends with a dot
                target = node.isStatic() ? node.getClassName() + ".*" : node.getPackageName() + "*";
                name = target;
            } else if (node.isStatic()) {
                name = node.getFieldName();
                target = node.getClassName() + "." + name;
            } else {
                target = node.getClassName();
                name = target.substring(target.lastIndexOf('.') + 1);
            }
            String alias = node.isStar() || name.equals(node.getAlias()) ? null : node.getAlias();
            entries.add(new Entry((node.isStatic() ? "static " : "") + (alias != null ? alias : name),
                    node.isStatic(), target, alias));
        }
        if (!module.getModuleStarImports().isEmpty()) {
            entries.addAll(modulesIn(source));
        }
        return entries;
    }

    private static List<Entry> modulesIn(SourceUnit source) {
        Set<String> found = new HashSet<>();
        source.getAST().getModuleStarImports().forEach(node -> found.add(node.getPackageName()));
        StringWriter text = new StringWriter();
        try (Reader reader = source.getSource().getReader()) {
            reader.transferTo(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e); // can't happen: a cell's source is a string
        }
        List<Entry> entries = new ArrayList<>();
        ModuleFinder finder = ModuleImportHelper.moduleFinder(source);
        Matcher matcher = MODULE.matcher(text.toString());
        while (matcher.find()) {
            List<String> packages = new ArrayList<>();
            try {
                for (String name : ModuleImportHelper.resolveModulePackages(matcher.group(1), finder)) {
                    if (found.contains(name + ".")) {
                        packages.add(name + ".");
                    }
                }
            } catch (IllegalArgumentException e) {
                continue; // not an import after all, but in a string or a comment
            }
            if (!packages.isEmpty()) {
                String name = "module " + matcher.group(1);
                entries.add(new Entry(name, false, name, null, packages));
            }
        }
        return entries;
    }

    /** Sets up for compiling a cell or (with {@code profile}) a profile's cell. */
    void prepare(String profile, Set<String> callable, Set<String> classes) {
        this.callable = callable;
        this.classes = classes;
        visible = new LinkedHashMap<>(remembered);
        if (profile != null) {
            visible.putAll(yielded.getOrDefault(profile, Map.of()));
        }
        forProfile = profile != null;
        declared = null;
        current = null;
    }

    /** The imports of the source compiled since {@link #prepare}, for {@link #remember} once it has run. */
    List<Entry> declared() {
        return declared == null ? List.of() : declared;
    }

    /** Remembers the imports of a source which compiled and ran. */
    void remember(List<Entry> entries, String profile) {
        String origin = profile == null ? "cell" : "profile '" + profile + "'";
        for (Entry entry : entries) {
            Remembered existing = remembered.get(entry.key());
            if (existing != null && existing.entry().equals(entry)) {
                continue; // keeps where it first came from
            }
            Remembered wanted = new Remembered(entry, origin);
            if (profile != null && existing != null && entry.packages().isEmpty()) {
                yielded.computeIfAbsent(profile, p -> new LinkedHashMap<>()).put(entry.key(), wanted);
                System.err.println(yieldNote(profile, existing, entry));
                continue;
            }
            remembered.remove(entry.key()); // re-added last, so imports() shows the order they took effect
            remembered.put(entry.key(), wanted);
        }
    }

    /** A profile finished loading: its yielded imports go out of scope. */
    void endProfile(String profile) {
        yielded.remove(profile);
    }

    static String yieldNote(String profile, Remembered existing, Entry wanted) {
        String name = wanted.key().replaceFirst("^static ", "");
        String prefix = camel(profile);
        String alias = wanted.isStatic()
                ? Character.toLowerCase(prefix.charAt(0)) + prefix.substring(1)
                        + Character.toUpperCase(name.charAt(0)) + name.substring(1)
                : prefix + name;
        return "note: profile '" + profile + "' imports " + wanted.target() + ", but " + name + " stays "
                + existing.entry().target() + " (" + existing.origin() + "). Use the full name, or "
                + new Entry(wanted.key(), wanted.isStatic(), wanted.target(), alias).source();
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
        for (Remembered one : remembered.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", one.entry().key());
            row.put("import", one.entry().source());
            row.put("from", one.origin());
            rows.add(row);
        }
        return rows;
    }

    /** Adds the kernel's helpers, but for a cell, not those the user has their own of. */
    private void addHelpers(Set<String> own, ModuleNode module) {
        Set<String> users = new HashSet<>();
        if (!forProfile) {
            users.addAll(callable);
            users.addAll(definedIn(module));
            users.retainAll(HELPERS);
        }
        if (users.isEmpty()) {
            current.addStaticStars(NOTEBOOK);
            return;
        }
        for (String name : HELPERS) {
            String key = "static " + name;
            if (!users.contains(name) && !own.contains(key) && !visible.containsKey(key)) {
                current.addStaticImport(NOTEBOOK, name);
            }
        }
    }

    /** Keeps the names of the session's own classes from being taken by a star or module import. */
    private void addClasses(Set<String> own, ModuleNode module) {
        if (declared.stream().noneMatch(Entry::isWide)
                && visible.values().stream().noneMatch(one -> one.entry().isWide())) {
            return;
        }
        Set<String> redefined = new HashSet<>();
        module.getClasses().forEach(type -> redefined.add(type.getName()));
        for (String name : classes) {
            if (!redefined.contains(name) && !own.contains(name) && !visible.containsKey(name)) {
                current.addImports(name);
            }
        }
    }

    /** The methods a cell defines, and the variables it sets to closures, other than inside something. */
    private static Set<String> definedIn(ModuleNode module) {
        Set<String> names = new HashSet<>();
        module.getMethods().forEach(method -> names.add(method.getName()));
        for (Statement statement : module.getStatementBlock().getStatements()) {
            if (statement instanceof ExpressionStatement line
                    && line.getExpression() instanceof BinaryExpression set // a declaration is one too
                    && set.getOperation().getType() == Types.ASSIGN
                    && set.getLeftExpression() instanceof VariableExpression variable
                    && (set.getRightExpression() instanceof ClosureExpression
                            || set.getRightExpression() instanceof MethodPointerExpression)) {
                names.add(variable.getName());
            }
        }
        return names;
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
        if (current == null) { // called for each class, but only the first time are all the imports its own
            ModuleNode module = source.getAST();
            declared = declaredIn(source);
            Set<String> own = new HashSet<>();
            declared.forEach(entry -> own.add(entry.key()));
            current = new ImportCustomizer();
            addHelpers(own, module);
            if (forProfile) {
                current.addStaticStars(FOR_PROFILES);
            }
            visible.forEach((key, one) -> {
                if (own.contains(key)) {
                    return;
                }
                if (one.entry().packages().isEmpty()) {
                    one.entry().addTo(current);
                } else {
                    one.entry().packages().forEach(name -> module.addModuleStarImport(name, List.of()));
                }
            });
            addClasses(own, module);
        }
        current.call(source, context, classNode);
    }
}
