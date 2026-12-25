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

import groovy.lang.Closure;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroovyEvaluatorTest {

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @Test
    void evaluatesExpression() {
        assertEquals(42, evaluator.eval("6 * 7"));
    }

    @Test
    void emptyResultIsNull() {
        assertNull(evaluator.eval("null"));
    }

    @Test
    void undeclaredVariablesPersistAcrossCells() {
        evaluator.eval("x = 5");
        assertEquals(6, evaluator.eval("x + 1"));
    }

    @Test
    void classesPersistAcrossCells() {
        evaluator.eval("class Point { int x; int y }");
        assertEquals(3, evaluator.eval("new Point(x: 1, y: 2).x + new Point(x: 2).x"));
    }

    @Test
    void importsPersistAcrossCells() {
        evaluator.eval("import java.time.LocalDate");
        assertEquals(2026, evaluator.eval("LocalDate.of(2026, 8, 27).year"));
    }

    @Test
    void staticImportsPersistAcrossCells() {
        evaluator.eval("import static java.lang.Math.max");
        assertEquals(4, evaluator.eval("max(3, 4)"));
    }

    @Test
    void aliasedImportsPersistAcrossCells() {
        evaluator.eval("import java.time.LocalDate as LD");
        assertEquals(8, evaluator.eval("LD.of(2026, 8, 27).monthValue"));
    }

    @Test
    void repeatingAnImportIsHarmless() {
        evaluator.eval("import java.time.LocalDate");
        evaluator.eval("import java.time.LocalDate");
        assertEquals(2026, evaluator.eval("LocalDate.of(2026, 1, 1).year"));
    }

    @Test
    void defDeclarationsAreLiftedToTheSession() {
        evaluator.eval("def y = 10");
        assertEquals(11, evaluator.eval("y + 1"));
    }

    @Test
    void typedDeclarationsAreLiftedWithCoercion() {
        evaluator.eval("long total = 5");
        assertEquals("Long", evaluator.eval("total.class.simpleName"));
        assertEquals(6L, evaluator.eval("total + 1"));
    }

    @Test
    void declarationsWithoutInitializerGetDefaults() {
        evaluator.eval("def z");
        assertEquals(true, evaluator.eval("z == null"));
        evaluator.eval("int k");
        assertEquals(0, evaluator.eval("k"));
    }

    @Test
    void nestedDeclarationsStayLocal() {
        evaluator.eval("if (true) { def local = 99 }");
        assertFalse(evaluator.getBinding().hasVariable("local"));
    }

    @Test
    void fieldAnnotatedDeclarationsAreNotLifted() {
        assertEquals(14, evaluator.eval("@groovy.transform.Field int fx = 7\nfx * 2"));
    }

    @Test
    void typedDeclarationsCoerceAsGroovyDoes() {
        // Groovy converts a one-character String to int via its char code
        evaluator.eval("int code = '7'");
        assertEquals(55, evaluator.eval("code"));
        evaluator.eval("int whole = 1.9");
        assertEquals(1, evaluator.eval("whole"));
        assertEquals(5, evaluator.eval("int five = 5"));
        assertFalse(evaluator.getBinding().getVariables().keySet().stream().anyMatch(k -> k.toString().startsWith("__")));
    }

    @Test
    void typedDeclarationsRejectWhatGroovyRejects() {
        assertThrows(Exception.class, () -> evaluator.eval("Integer n = 'abc'"));
    }

    @Test
    void typedDeclarationsCanReferToTheirOldValue() {
        evaluator.eval("int count = 1");
        evaluator.eval("int count = count + 1");
        assertEquals(2, evaluator.eval("count"));
    }

    @Test
    void tupleDeclarationsAreLiftedToTheSession() {
        assertEquals(3, evaluator.eval("def (a, b) = [1, 2]\na + b"));
        assertEquals(30, evaluator.eval("(a + b) * 10"));
        evaluator.eval("def (p, q, r) = [1, 2]");
        assertEquals(Arrays.asList(1, 2, null), evaluator.eval("[p, q, r]"));
        evaluator.eval("def (m, n) = 'hi'");
        assertEquals(List.of("h", "i"), evaluator.eval("[m, n]"));
    }

    @Test
    void typedTupleDeclarationsCoerceAsGroovyDoes() {
        evaluator.eval("def (int x, String y) = ['7', 8]");
        assertEquals(List.of(55, "8"), evaluator.eval("[x, y]"));
    }

    @Test
    void restAndMapTupleDeclarationsAreLifted() {
        evaluator.eval("def (h, *t) = [1, 2, 3]");
        assertEquals(List.of(1, List.of(2, 3)), evaluator.eval("[h, t]"));
        evaluator.eval("def (f, *g, l) = [1, 2, 3, 4]");
        assertEquals(List.of(1, List.of(2, 3), 4), evaluator.eval("[f, g, l]"));
        evaluator.eval("def (name: nm, age: ag) = [name: 'Ada', age: 36]");
        assertEquals(List.of("Ada", 36), evaluator.eval("[nm, ag]"));
    }

    @Test
    void tuplePlaceholdersAreNotLifted() {
        evaluator.eval("def (_, _, w) = [1, 2, 3]");
        assertEquals(3, evaluator.eval("w"));
        assertFalse(evaluator.getBinding().hasVariable("_"));
        assertFalse(evaluator.getBinding().getVariables().keySet().stream().anyMatch(k -> k.toString().startsWith("__")));
    }

    @Test
    void tupleVariablesCanBeUpdatedLaterInTheCell() {
        evaluator.eval("def (s1, s2) = [1, 2]\n(s1, s2) = [s2, s1]\ns1 += 10");
        assertEquals(List.of(12, 1), evaluator.eval("[s1, s2]"));
    }

    @Test
    void cellEndingInATupleDeclarationShowsItsValue() {
        assertEquals(List.of(3, 4), evaluator.eval("def (z1, z2) = [3, 4]"));
        assertEquals(7, evaluator.eval("z1 + z2"));
        // the right-hand side is evaluated once
        evaluator.eval("calls = 0");
        evaluator.eval("def (c1, c2) = { calls++; [5, 6] }()");
        assertEquals(1, evaluator.eval("calls"));
    }

    @Test
    void closuresCaptureLiftedVariables() {
        evaluator.eval("def base = 40");
        evaluator.eval("addTwo = { base + 2 }");
        assertEquals(42, evaluator.eval("addTwo()"));
    }

    @Test
    void recordsPersistAcrossCells() {
        evaluator.eval("record Pt(int x, int y) {}");
        assertEquals(5, evaluator.eval("new Pt(1, 2).x + new Pt(3, 4).y"));
    }

    @Test
    void interfacesAndCoercionsWorkAcrossCells() {
        evaluator.eval("interface Greeter { String greet(String n) }");
        assertEquals("hi groovy", evaluator.eval("g = { n -> 'hi ' + n } as Greeter\ng.greet('groovy')"));
    }

    @Test
    void annotatedMethodsPersistAcrossCells() {
        evaluator.eval("import java.lang.annotation.*\n"
                + "@Retention(RetentionPolicy.RUNTIME) @interface Doc { String value() }");
        evaluator.eval("@Doc('adds') int add2(int a, int b) { a + b }");
        assertEquals(42, evaluator.eval("add2(20, 22)"));
    }

    @Test
    @Timeout(30)
    void interruptStopsHotLoop() throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread runner = new Thread(() -> {
            try {
                evaluator.eval("i = 0\nwhile (true) { i++ }");
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        runner.start();
        Thread.sleep(800);
        evaluator.interruptEval();
        runner.join(10_000);
        assertFalse(runner.isAlive());
        assertInstanceOf(InterruptedException.class, thrown.get());
    }

    @Test
    void kernelImplementationDependenciesAreHiddenFromCells() {
        Object visibility = evaluator.eval(
                "try { Class.forName('com.fasterxml.jackson.databind.ObjectMapper', false, this.class.classLoader); 'visible' }\n"
                        + "catch (ClassNotFoundException e) { 'hidden' }");
        assertEquals("hidden", visibility);
    }

    @Test
    void withoutAModulePathTheSessionParentHasNoParent() {
        // ServiceLoader then sees nothing beyond the session (see ModulePathTest for the other case)
        assertNull(evaluator.getClassLoader().getParent().getParent());
    }

    @Test
    void shippedGroovyModulesStillWorkOverHiddenDependencies() {
        // groovy-csv is cell-visible and internally links its (hidden) Jackson
        assertEquals(1, evaluator.eval(
                "new groovy.csv.CsvSlurper().parseText('a,b\\n1,2').size()"));
    }

    @Test
    void contextClassLoaderIsTheSessionLoaderDuringEval() {
        Object tccl = evaluator.eval("Thread.currentThread().contextClassLoader");
        assertEquals(evaluator.getClassLoader(), tccl);
        // and restored afterwards
        assertEquals(getClass().getClassLoader(), Thread.currentThread().getContextClassLoader());
    }

    @Test
    void classOutputDirWritesCellClasses(@TempDir Path dir) {
        System.setProperty("groovy.jupyter.classOutputDir", dir.toString());
        try {
            GroovyEvaluator dumping = new GroovyEvaluator();
            dumping.eval("class Dumped { int v }");
            assertTrue(Files.exists(dir.resolve("Dumped.class")));
        } finally {
            System.clearProperty("groovy.jupyter.classOutputDir");
        }
    }

    @Test
    void bindingStyleMethodsSeeBindingVariables() {
        // the BeakerX-corpus style: undeclared vars + dynamic script methods
        evaluator.eval("factor = 2");
        evaluator.eval("int scale(int n) { n * factor }");
        assertEquals(10, evaluator.eval("scale(5)"));
    }

    @Test
    void syntaxCheckDistinguishesCompleteIncompleteInvalid() {
        assertEquals(GroovyEvaluator.Syntax.COMPLETE, evaluator.checkSyntax("6 * 7"));
        assertEquals(GroovyEvaluator.Syntax.INCOMPLETE, evaluator.checkSyntax("for (i in 1..3) {"));
    }

    @Test
    void groovysOwnModulesNeedNoGrab() {
        assertEquals(List.of(1, 2), evaluator.eval("new groovy.json.JsonSlurper().parseText('[1, 2]')"));
        assertEquals("b", evaluator.eval("new groovy.xml.XmlSlurper().parseText('<a><b/></a>').children()[0].name()"));
        assertEquals("groovy.sql.Sql", evaluator.eval("groovy.sql.Sql.name"));
        // extension methods: groovy-datetime's LocalDate + days, and groovy-nio's Path.text
        assertEquals("2026-01-02", String.valueOf(evaluator.eval("java.time.LocalDate.of(2026, 1, 1) + 1")));
        assertEquals("hi", evaluator.eval("def p = java.nio.file.Files.createTempFile('nio', '.txt'); p.text = 'hi'; p.text"));
    }

    @Test
    void bundledSqlFindsAGrabbedJdbcDriver(@TempDir Path jar) throws Exception {
        // a driver the session declares in META-INF/services, as a grabbed jar would
        evaluator.eval(String.join("\n",
                "class FakeDriver implements java.sql.Driver {",
                "    java.sql.Connection connect(String url, Properties info) {",
                "        url.startsWith('jdbc:fake:') ? java.lang.reflect.Proxy.newProxyInstance(getClass().classLoader,",
                "                [java.sql.Connection] as Class[], { proxy, method, args -> null }) as java.sql.Connection : null",
                "    }",
                "    boolean acceptsURL(String url) { url.startsWith('jdbc:fake:') }",
                "    java.sql.DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { [] }",
                "    int getMajorVersion() { 1 }",
                "    int getMinorVersion() { 0 }",
                "    boolean jdbcCompliant() { false }",
                "    java.util.logging.Logger getParentLogger() { null }",
                "}"));
        Path services = Files.createDirectories(jar.resolve("META-INF/services"));
        Files.writeString(services.resolve("java.sql.Driver"), "FakeDriver\n");
        evaluator.getClassLoader().addURL(jar.toUri().toURL());
        // groovy.sql.Sql is the kernel's, so DriverManager wouldn't give it the session's driver
        assertEquals(true, evaluator.eval("groovy.sql.Sql.newInstance('jdbc:fake:db').connection != null"));
    }

    @Test
    @Tag("network")
    void grabResolvesIntoSessionClassLoader() {
        Object result = evaluator.eval(
                "@Grab('org.apache.commons:commons-lang3:3.17.0')\n" +
                        "import org.apache.commons.lang3.StringUtils\n" +
                        "StringUtils.capitalize('groovy')");
        assertEquals("Groovy", result);
        // and the grabbed classes stay available in later cells
        assertEquals("GROOVY", evaluator.eval("StringUtils.upperCase('groovy')"));
    }

    private static byte[] serialized(Object value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        return bytes.toByteArray();
    }

    private Object deserialized(byte[] bytes) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            protected Class<?> resolveClass(ObjectStreamClass type) throws ClassNotFoundException {
                return Class.forName(type.getName(), false, evaluator.getClassLoader());
            }
        }) {
            return in.readObject();
        }
    }

    @Test
    void closuresCanBeSerializedAndStillSeeTheSession() throws Exception {
        evaluator.eval("rate = 2\ndouble twice(n) { n * rate }");
        Object closure = evaluator.eval("def scale() { def base = 10; return { base + twice(it) + rate } }\nscale()");
        byte[] bytes = serialized(closure);
        assertTrue(bytes.length < 3000, "without the session: " + bytes.length);
        evaluator.eval("rate = 3");
        assertEquals(28.0, ((Closure<?>) deserialized(bytes)).call(5));
    }

    @Test
    void aClosureFromAnotherKernelSaysWhyItCantRun() throws Exception {
        byte[] bytes = serialized(evaluator.eval("x = { it }"));
        // as if from another kernel, with another id: a UUID's 16 bytes start 42 after the name of its class
        int uuid = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("java.util.UUID") + "java.util.UUID".length() + 42;
        for (int i = uuid; i < uuid + 16; i++) {
            bytes[i] ^= 1;
        }
        String message = assertThrows(IOException.class, () -> deserialized(bytes)).getMessage();
        assertTrue(message.startsWith("a closure from Cell1 can only run in the notebook's kernel"), message);
    }

    @Test
    void cellClassesHaveTheirClassFiles() {
        evaluator.eval("package demo\nclass Scale { int by(int factor) { factor } }");
        assertEquals(0xCAFEBABE, evaluator.eval("new DataInputStream(demo.Scale.classLoader.getResourceAsStream('demo/Scale.class')).readInt()"));
        assertEquals(0xCAFEBABE, evaluator.eval("new DataInputStream(demo.Scale.getResourceAsStream('Scale.class')).readInt()"));
        assertNull(evaluator.eval("demo.Scale.classLoader.getResource('demo/Missing.class')"));
    }

    @Test
    void aClassDefinedAgainReplacesTheFirst() throws Exception {
        evaluator.eval("class Cask { int litres }");
        assertEquals(200, evaluator.eval("@groovy.transform.CompileStatic int size() { new Cask(litres: 200).litres }\nsize()"));
        java.net.URL first = evaluator.getClassLoader().getResource("Cask.class");

        evaluator.eval("class Cask { String wood }");
        assertEquals("oak", evaluator.eval("@groovy.transform.CompileStatic String wood() { new Cask(wood: 'oak').wood }\nwood()"));
        // Groovy's compiler and language server remember class files by their URL
        assertFalse(first.toURI().equals(evaluator.getClassLoader().getResource("Cask.class").toURI()));
    }

    @Test
    void yourOwnClosureOrMethodComesBeforeAHelperOfThatName() {
        assertEquals("mine: x", evaluator.eval("latex = { 'mine: ' + it }\nlatex('x')"));
        assertEquals("mine: x", evaluator.eval("latex('x')"));
        assertEquals(List.of("mine: x"), evaluator.eval("['x'].collect { latex(it) }"));
        assertEquals("mine: x", evaluator.eval("def progress(a) { \"mine: $a\".toString() }\nprogress('x')"));
        assertEquals("mine: x", evaluator.eval("progress('x')"));
        assertEquals("mine: x", evaluator.eval("def displaySettings = { a -> 'mine: ' + a }\ndisplaySettings('x')"));
        // the others are still there, as are the kernel's own by their full name, or once yours has gone
        assertInstanceOf(java.util.List.class, evaluator.eval("imports()"));
        assertNull(evaluator.eval("HIDDEN"));
        assertInstanceOf(org.dflib.jjava.jupyter.kernel.display.DisplayData.class, evaluator.eval("groovyx.jupyter.Notebook.latex('x')"));
        evaluator.eval("latex = null");
        assertInstanceOf(org.dflib.jjava.jupyter.kernel.display.DisplayData.class, evaluator.eval("latex('x')"));
        // a variable that can't be called is no reason to lose one
        assertInstanceOf(java.util.List.class, evaluator.eval("imports = 3\nimports()"));
    }

    @Test
    void anImportOfYourOwnStillComesBeforeAHelper() {
        evaluator.eval("latex = { 'mine' }");
        assertEquals(4, evaluator.eval("import static java.lang.Math.max as progress\nprogress(3, 4)"));
        assertEquals(4, evaluator.eval("progress(3, 4)"));
    }

    @Test
    void aProfileHasTheKernelsHelpersWhateverYouCallYours() {
        evaluator.eval("latex = { 'mine' }");
        assertInstanceOf(org.dflib.jjava.jupyter.kernel.display.DisplayData.class, evaluator.eval("latex('x')", "Someones", "someones"));
    }
}
