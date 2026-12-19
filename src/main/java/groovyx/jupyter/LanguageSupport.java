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

import groovy.lang.Script;
import groovy.transform.CompileStatic;
import groovy.transform.TypeChecked;
import org.apache.groovy.lsp.GroovyLanguageClient;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.syntax.Types;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiler-backed completion and hover for the cell being typed, from Groovy's
 * language server (groovy-lsp) running in this JVM: the server groovysh and the
 * Groovy Console use, called the same way, with no JSON and no second process.
 * <p>
 * The server sees one script: the session's imports, then a typed declaration
 * for each binding variable ({@code java.lang.String name = null}), then the
 * cell. Classes, whether from earlier cells or from grabbed jars, resolve
 * through the session classloader. So {@code name.toUp}, a chain such as
 * {@code xs.collect { it * 2 }.su}, and a variable the cell itself declares all
 * complete against their static types.
 * <p>
 * Nothing here runs cell code or resolves a {@code @Grab}: the server leaves
 * both off. A query that fails, or takes longer than {@link #BUDGET_MS}, answers
 * as if there were nothing to offer, so the kernel's own completion still applies.
 */
final class LanguageSupport implements AutoCloseable {

    private static final String BUFFER_URI = "groovy-buffer:jupyter";

    /** Bound for one query. One still running when the next arrives makes that next one give up. */
    private static final long BUDGET_MS = 2_000L;

    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*");

    // the name an import line binds: its alias, else the last segment of what it imports
    private static final Pattern IMPORT_LINE = Pattern.compile(
            "(?m)^\\s*import\\s+(?:static\\s+)?[\\w.$]*?([\\w$]+)(?:\\s+as\\s+([\\w$]+))?\\s*;?\\s*$");

    /** What the server is sent: {@code script}, in which the cell starts at {@code cellStart}. */
    record Composed(String script, int cellStart) {
    }

    /**
     * Marks every class the server compiles {@code @TypeChecked}. The server works out what a method
     * call returns only in such code: elsewhere {@code name.trim().} is an {@code Object}. This is for
     * the server alone: cells still run as dynamic Groovy, and what type checking rejects costs
     * only the diagnostics, which the kernel never asks for. Not needed once the server does
     * this itself (GROOVY-12913).
     */
    private static final class TypeCheck extends CompilationCustomizer {

        TypeCheck() {
            super(CompilePhase.SEMANTIC_ANALYSIS);
        }

        @Override
        public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
            ClassNode typeChecked = ClassHelper.make(TypeChecked.class);
            if (classNode.getAnnotations(typeChecked).isEmpty()
                    && classNode.getAnnotations(ClassHelper.make(CompileStatic.class)).isEmpty()) {
                classNode.addAnnotation(new AnnotationNode(typeChecked));
            }
        }
    }

    private final GroovyEvaluator evaluator;
    private final ExecutorService queries = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "groovy-jupyter-language");
        thread.setDaemon(true);
        return thread;
    });
    private Future<?> inflight;
    private GroovyLanguageClient client; // opened by the first query, on the query thread
    private boolean unavailable;         // opening failed: don't try again
    private boolean closed;

    LanguageSupport(GroovyEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    /**
     * Names that complete the identifier ending at {@code at}: members after a
     * dot, otherwise what the cell declares and what its imports and the script
     * class bring into scope. Keywords and the binding are the kernel's to add.
     *
     * @return names in the server's order, each once; empty when there are none
     */
    List<String> complete(String code, int at) {
        return query(() -> {
            GroovyLanguageClient language = client();
            if (language == null) {
                return List.<String>of();
            }
            int start = identifierStart(code, at);
            String prefix = code.substring(start, at);
            boolean member = start > 0 && code.charAt(start - 1) == '.';
            Set<String> names = new LinkedHashSet<>();
            List<String> declared = language.scriptNames(code);
            if (!member) {
                for (String name : declared) {
                    if (!name.equals(prefix) && name.startsWith(prefix)) {
                        names.add(name);
                    }
                }
            }
            // a dot with no name after it doesn't parse, and the server's repair of that isn't type checked (GROOVY-12913)
            boolean nameless = member && start == at
                    && (at == code.length() || !Character.isJavaIdentifierPart(code.charAt(at)));
            Composed composed = compose(nameless ? code.substring(0, at) + "lsp" + code.substring(at) : code, declared);
            int[] position = GroovyLanguageClient.positionOf(composed.script(), composed.cellStart() + at);
            for (CompletionItem item : language.complete(composed.script(), position[0], position[1])) {
                String label = item.getLabel();
                CompletionItemKind kind = item.getKind();
                if (label == null || kind == CompletionItemKind.Keyword || kind == CompletionItemKind.Snippet
                        || label.contains("$") || !IDENTIFIER.matcher(label).matches()) {
                    continue;
                }
                names.add(label);
            }
            return new ArrayList<>(names);
        }, List.of());
    }

    /**
     * What the server says about the symbol at {@code at}, as Markdown. The
     * cursor may sit in the name, just after it, or after its opening
     * parenthesis, where it is when a notebook asks for a tooltip. A call still
     * being typed ({@code name.padLeft(}) is closed first, as the server
     * describes only code that parses.
     *
     * @return the hover text, or null when the server has none
     */
    String hover(String code, int at) {
        return query(() -> {
            GroovyLanguageClient language = client();
            if (language == null) {
                return null;
            }
            int end = Math.max(0, Math.min(at, code.length()));
            int back = end;
            // behind "(" and spaces is the name they follow
            while (back > 0 && (code.charAt(back - 1) == '(' || Character.isWhitespace(code.charAt(back - 1)))) {
                back--;
            }
            // within the name where there is one: at its end the server has only the word itself
            int probe = back > 0 && Character.isJavaIdentifierPart(code.charAt(back - 1)) ? back - 1 : end;
            List<String> sources = new ArrayList<>(List.of(code));
            if (code.substring(back, end).contains("(")) {
                sources.add(code.substring(0, end) + ")" + code.substring(end));
            }
            for (String source : sources) {
                Composed composed = compose(source, language.scriptNames(source));
                int[] position = GroovyLanguageClient.positionOf(composed.script(), composed.cellStart() + probe);
                String text = language.hover(composed.script(), position[0], position[1]);
                // a bare word is the server echoing the text under the cursor: it knows no more
                if (text != null && !IDENTIFIER.matcher(plain(text)).matches() && !text.isBlank()) {
                    return text.strip();
                }
            }
            return null;
        }, null);
    }

    /** Hover Markdown as plain text: the same, less the code fences. */
    static String plain(String markdown) {
        return markdown.replaceAll("(?m)^```\\w*\\R?", "").strip();
    }

    static int identifierStart(String code, int at) {
        int start = at;
        while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) {
            start--;
        }
        return start;
    }

    /**
     * The script the server compiles for {@code cell}: the session's imports
     * and binding, less the names the cell binds itself, then the cell.
     *
     * @param declared the names the cell declares at its top level
     */
    Composed compose(String cell, List<String> declared) {
        StringBuilder script = new StringBuilder("import static groovyx.jupyter.Notebook.*\n");
        Set<String> imported = new HashSet<>();
        Matcher importLine = IMPORT_LINE.matcher(cell);
        while (importLine.find()) {
            imported.add(importLine.group(2) != null ? importLine.group(2) : importLine.group(1));
        }
        for (Map<String, Object> row : evaluator.importsTable()) {
            // as when the cell runs, its own import of a name replaces the session's
            if (!imported.contains(String.valueOf(row.get("name")).replaceFirst("^static ", ""))) {
                script.append(row.get("import")).append('\n');
            }
        }
        ClassLoader loader = evaluator.getClassLoader();
        Map<?, ?> variables = evaluator.getBinding().getVariables();
        for (Map.Entry<?, ?> variable : new ArrayList<Map.Entry<?, ?>>(variables.entrySet())) {
            String name = String.valueOf(variable.getKey());
            Object value = variable.getValue();
            if (value == null || declared.contains(name) || Types.isKeyword(name)
                    || !IDENTIFIER.matcher(name).matches()) {
                continue;
            }
            script.append(typeLiteral(value.getClass(), loader)).append(' ').append(name).append(" = null\n");
        }
        return new Composed(script + cell, script.length());
    }

    /**
     * A type name the server's compile can resolve for a value of {@code type}.
     * A class it can't name (anonymous, not public, a closure or lambda, or no
     * longer the session's class of that name) becomes its public supertype
     * with the most methods: {@code java.util.List} for {@code List.of(1, 2)},
     * {@code groovy.lang.Closure} for a closure.
     */
    static String typeLiteral(Class<?> type, ClassLoader loader) {
        int rank = 0;
        while (type.isArray()) {
            rank++;
            type = type.getComponentType();
        }
        String base;
        if (type.isPrimitive()) {
            base = type.getName();
        } else if (nameable(type, loader)) {
            base = type.getCanonicalName();
        } else {
            Class<?> best = Object.class;
            Set<Class<?>> supertypes = new LinkedHashSet<>();
            collectSupertypes(type, supertypes);
            for (Class<?> candidate : supertypes) {
                if (nameable(candidate, loader) && candidate.getMethods().length > best.getMethods().length) {
                    best = candidate;
                }
            }
            base = best.getCanonicalName();
        }
        return base + "[]".repeat(rank);
    }

    private static void collectSupertypes(Class<?> type, Set<Class<?>> into) {
        for (Class<?> each = type; each != null; each = each.getSuperclass()) {
            if (each != type) {
                into.add(each);
            }
            for (Class<?> implemented : each.getInterfaces()) {
                if (into.add(implemented)) {
                    collectSupertypes(implemented, into);
                }
            }
        }
    }

    private static boolean nameable(Class<?> type, ClassLoader loader) {
        if (type.isAnonymousClass() || type.isLocalClass() || type.isSynthetic() || type.isHidden()
                || type.getCanonicalName() == null || Script.class.isAssignableFrom(type)) {
            return false;
        }
        for (Class<?> each = type; each != null; each = each.getEnclosingClass()) {
            if (!Modifier.isPublic(each.getModifiers()) || Script.class.isAssignableFrom(each)) {
                return false;
            }
        }
        try {
            return Class.forName(type.getName(), false, loader) == type;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private GroovyLanguageClient client() {
        if (client == null && !unavailable) {
            try {
                GroovyLanguageClient opened = GroovyLanguageClient.open(BUFFER_URI, "", true);
                // classes from earlier cells and from grabbed jars both resolve through this loader
                opened.parentLoader(evaluator.getClassLoader());
                CompilerConfiguration typed = new CompilerConfiguration();
                typed.addCompilationCustomizers(new TypeCheck());
                opened.hostConfiguration(typed);
                client = opened;
            } catch (Exception | LinkageError e) {
                unavailable = true;
            }
        }
        return client;
    }

    /** Runs {@code action} on the query thread, giving {@code fallback} if it fails, is slow, or one is still running. */
    private synchronized <T> T query(Callable<T> action, T fallback) {
        if (closed || inflight != null && !inflight.isDone()) {
            return fallback;
        }
        Future<T> future = queries.submit(action);
        inflight = future;
        try {
            return future.get(BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fallback;
        } catch (Exception e) {
            // a timeout leaves the compile running: cancelling would leave the interrupt set for the next query
            return fallback;
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        queries.submit(() -> {
            if (client != null) {
                client.close();
            }
        });
        queries.shutdown();
    }
}
