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

import org.dflib.jjava.jupyter.kernel.BaseKernel;
import org.dflib.jjava.jupyter.kernel.ReplacementOptions;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GroovyKernelTest {

    private final GroovyKernel kernel = GroovyKernel.builder().build();

    @Test
    void evalPipelineRendersTextResult() {
        DisplayData out = kernel.evalBuilder("6 * 7").resolveMagics().renderResults().eval();
        assertEquals("42", out.getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void nullResultRendersNothing() {
        DisplayData out = kernel.evalBuilder("x = 1\nnull").resolveMagics().renderResults().eval();
        assertNull(out);
    }

    @Test
    void hiddenConstantSuppressesOutput() {
        DisplayData out = kernel.evalBuilder("hi = 'there'\nHIDDEN").resolveMagics().renderResults().eval();
        assertNull(out);
        assertEquals("there", kernel.getEvaluator().getBinding().getVariable("hi"));
    }

    @Test
    void gstringResultsRenderAsText() {
        kernel.evalBuilder("who = 'world'").resolveMagics().eval();
        DisplayData out = kernel.evalBuilder("\"hi ${who}\"").resolveMagics().renderResults().eval();
        assertEquals("hi world", out.getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void percentSignIsNotAMagic() {
        DisplayData out = kernel.evalBuilder("7 % 4").resolveMagics().renderResults().eval();
        assertEquals("3", out.getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void completionOffersBindingVariablesAndKeywords() {
        kernel.evalBuilder("myCounter = 1").resolveMagics().eval();
        ReplacementOptions options = kernel.complete("myCou", 5);
        assertTrue(options.getReplacements().contains("myCounter"));
        assertEquals(0, options.getSourceStart());
        assertEquals(5, options.getSourceEnd());

        ReplacementOptions keywordOptions = kernel.complete("whi", 3);
        assertTrue(keywordOptions.getReplacements().contains("while"));
    }

    @Test
    void memberCompletionUsesTheMetaClass() {
        kernel.evalBuilder("txt = 'hello'").resolveMagics().eval();
        ReplacementOptions jdkMethod = kernel.complete("txt.toUp", 8);
        assertTrue(jdkMethod.getReplacements().contains("toUpperCase"));
        assertEquals(4, jdkMethod.getSourceStart());

        ReplacementOptions dgmMethod = kernel.complete("txt.rev", 7);
        assertTrue(dgmMethod.getReplacements().contains("reverse"));
    }

    @Test
    void memberCompletionFollowsAChainOfCalls() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("xs = [1, 2, 3]").resolveMagics().eval();
        String code = "xs.collect { it * 2 }.su";
        ReplacementOptions options = kernel.complete(code, code.length());
        assertTrue(options.getReplacements().contains("sum"), options.getReplacements().toString());
        assertEquals(code.length() - 2, options.getSourceStart());
    }

    @Test
    void memberCompletionKnowsWhatACallReturns() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("txt = 'hello'; nums = [1, 2, 3]").resolveMagics().eval();
        kernel.evalBuilder("class Mole { String name; Mole friend() { this } }").resolveMagics().eval();
        kernel.evalBuilder("specs = new Mole(name: 'Specs')").resolveMagics().eval();
        assertCompletes("txt.toUpperCase().sub", "substring", "subList");
        assertCompletes("txt.trim().toUpperCase().sub", "substring", "subList");
        assertCompletes("def t = txt.trim()\nt.sub", "substring", "subList");
        assertCompletes("nums.collect { it * 2 }.sub", "subList", "substring");
        assertCompletes("specs.friend().fri", "friend", null);
        // straight after the dot, with nothing typed yet
        assertCompletes("txt.trim().", "substring", "subList");
        assertCompletes("txt.", "substring", "subList");
        ReplacementOptions inside = kernel.complete("println(txt.trim().)", 19);
        assertTrue(inside.getReplacements().contains("substring"), inside.getReplacements().toString());
        assertCompletes("specs.friend().name.trim().sub", "substring", "subList");
    }

    @Test
    void completionCopesWithCodeThatTypeCheckingRejects() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("txt = 'hello'; nums = [1, 2, 3]").resolveMagics().eval();
        // each runs, or may, as dynamic Groovy
        for (String before : List.of(
                "nobodyDeclaredThis = 3",
                "nums.nosuchMethod(1).other.thing()",
                "String.metaClass.shout = { -> delegate.toUpperCase() + '!' }\ntxt.shout()",
                "new groovy.json.JsonBuilder().call { a 1; b { c 2 } }",
                "nums.each { it.foo.bar = it }",
                "GQ { from n in nums select n, n * n }",
                "def (a, b) = [1, 'x']\nb.toUpperCase()",
                "class Local { def methodMissing(String n, args) { n } }\nnew Local().anything().more()")) {
            assertCompletes(before + "\ntxt.trim().sub", "substring", "subList");
        }
    }

    /** Completing at the end of {@code code} offers {@code wanted}, and not {@code unwanted} if that isn't null. */
    private void assertCompletes(String code, String wanted, String unwanted) {
        ReplacementOptions options = kernel.complete(code, code.length());
        List<String> offered = options == null ? List.of() : options.getReplacements();
        assertTrue(offered.contains(wanted), code + " offers " + offered);
        assertTrue(unwanted == null || !offered.contains(unwanted), code + " offers " + offered);
    }

    @Test
    void completionKnowsWhatTheCellItselfDeclares() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        String code = "def greeting = 'hi'\ngreeting.toUp";
        ReplacementOptions member = kernel.complete(code, code.length());
        assertTrue(member.getReplacements().contains("toUpperCase"), member.getReplacements().toString());

        String bare = "def greeting = 'hi'\nprintln gree";
        ReplacementOptions name = kernel.complete(bare, bare.length());
        assertTrue(name.getReplacements().contains("greeting"), name.getReplacements().toString());
    }

    @Test
    void completionSeesClassesAndImportsOfEarlierCells() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("class Point { int x; String describe() { \"at $x\" } }").resolveMagics().eval();
        kernel.evalBuilder("import java.time.LocalDate").resolveMagics().eval();
        kernel.evalBuilder("p = new Point(x: 1)").resolveMagics().eval();

        ReplacementOptions ofVariable = kernel.complete("p.desc", 6);
        assertTrue(ofVariable.getReplacements().contains("describe"), ofVariable.getReplacements().toString());

        String fresh = "new Point().desc";
        ReplacementOptions ofNew = kernel.complete(fresh, fresh.length());
        assertTrue(ofNew.getReplacements().contains("describe"), ofNew.getReplacements().toString());

        ReplacementOptions classNames = kernel.complete("def q = new Poi", 15);
        assertTrue(classNames.getReplacements().contains("Point"), classNames.getReplacements().toString());
        ReplacementOptions importNames = kernel.complete("LocalD", 6);
        assertTrue(importNames.getReplacements().contains("LocalDate"), importNames.getReplacements().toString());

        String imported = "LocalDate.no";
        ReplacementOptions ofImport = kernel.complete(imported, imported.length());
        assertTrue(ofImport.getReplacements().contains("now"), ofImport.getReplacements().toString());
    }

    @Test
    void completionSeesAClassDefinedAgain() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        String code = "new Cask().";
        kernel.evalBuilder("class Cask { void fill() {} }").resolveMagics().eval();
        assertTrue(kernel.complete(code, code.length()).getReplacements().contains("fill"));
        kernel.evalBuilder("class Cask { void drain() {} }").resolveMagics().eval();
        assertTrue(kernel.complete(code, code.length()).getReplacements().contains("drain"));
        assertFalse(kernel.complete(code, code.length()).getReplacements().contains("fill"));
    }

    @Test
    void completionSurvivesACellRedeclaringABindingVariable() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("def total = 41").resolveMagics().eval();
        // run again while being edited: total is both in the binding and declared by the cell
        String code = "def total = 'forty-one'\ntotal.toUp";
        ReplacementOptions options = kernel.complete(code, code.length());
        assertTrue(options.getReplacements().contains("toUpperCase"), options.getReplacements().toString());
    }

    @Test
    void completionOfAValueOfANonPublicClassUsesItsPublicSupertype() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("fixed = List.of(1, 2)").resolveMagics().eval();
        String code = "fixed.collect { it }.su";
        ReplacementOptions options = kernel.complete(code, code.length());
        assertTrue(options.getReplacements().contains("sum"), options.getReplacements().toString());
        assertEquals("java.util.List",
                LanguageSupport.typeLiteral(List.of(1, 2).getClass(), getClass().getClassLoader()));
    }

    @Test
    void inspectionDescribesTheSymbolAtTheCursor() {
        assumeTrue(GroovyKernel.hasLanguageServer(), "needs groovy-lsp (Groovy 7)");
        kernel.evalBuilder("txt = 'hello'").resolveMagics().eval();
        DisplayData inName = kernel.inspect("txt.toUpperCase()", 10, false);
        assertTrue(String.valueOf(inName.getData(MIMEType.TEXT_PLAIN)).startsWith("String String.toUpperCase()"));
        assertTrue(String.valueOf(inName.getData(MIMEType.TEXT_MARKDOWN)).contains("```groovy"));

        // where a notebook's tooltip key finds the cursor: after the parenthesis of a call being typed
        DisplayData afterParen = kernel.inspect("txt.toUpperCase(", 16, false);
        assertTrue(String.valueOf(afterParen.getData(MIMEType.TEXT_PLAIN)).startsWith("String String.toUpperCase()"));

        assertNull(kernel.inspect("   ", 1, false));
    }

    @Test
    void powerAssertsRenderInErrors() {
        Throwable caught = org.junit.jupiter.api.Assertions.assertThrows(Throwable.class,
                () -> kernel.evalBuilder("assert 6 * 7 == 43").resolveMagics().eval());
        String rendered = String.join("\n", kernel.formatError(caught));
        assertTrue(rendered.contains("assert 6 * 7 == 43"), rendered);
        assertTrue(rendered.contains("42"), rendered);
    }

    /** What the frontend shows for a failing cell, without the colours. */
    private String errorFrom(String cell) {
        Throwable caught = org.junit.jupiter.api.Assertions.assertThrows(Throwable.class,
                () -> kernel.evalBuilder(cell).resolveMagics().eval());
        return String.join("\n", kernel.formatError(caught)).replaceAll("\u001B\\[[0-9;]*m", "");
    }

    @Test
    void errorsShowTheLineOfTheCellThatFailed() {
        assertEquals("""
                |   ArithmeticException: Division by zero
                at Cell1.run(Cell1.groovy:4)
                    2  b = 2
                    3  c = 3
                --> 4  d = a / 0
                    5  e = 5
                    6  f = 6""", errorFrom("a = 1\nb = 2\nc = 3\nd = a / 0\ne = 5\nf = 6\ng = 7"));
        // a cell of one line has nothing to add
        assertEquals("|   ArithmeticException: Division by zero\nat Cell2.run(Cell2.groovy:1)", errorFrom("1 / 0"));
    }

    @Test
    void errorsInAnEarlierCellsMethodShowBothCells() {
        kernel.evalBuilder("def half(n) {\n    n.intdiv(0)\n}").resolveMagics().eval();
        String shown = errorFrom("x = 1\nhalf(x)");
        assertTrue(shown.contains("at Cell1.half(Cell1.groovy:2)\n    1  def half(n) {\n--> 2      n.intdiv(0)\n    3  }"), shown);
        assertTrue(shown.endsWith("at Cell2.run(Cell2.groovy:2)\n    1  x = 1\n--> 2  half(x)"), shown);
    }

    @Test
    void errorsShowTheCellsLineHoweverDeepTheTrace() {
        String deep = errorFrom("def dig(n) {\n    n ? dig(n - 1) : 1 / 0\n}\n\ndig(500)");
        assertTrue(deep.contains("--> 2      n ? dig(n - 1) : 1 / 0"), deep);
        assertTrue(deep.lines().count() < 40, deep);
        assertTrue(deep.endsWith("..."), deep);
        // the cell comes after more library frames than are shown
        String library = errorFrom("""
                source = 'class Deep { static sink(int n, Closure c) { n ? sink(n - 1, c) : c() } }'
                deep = new GroovyClassLoader().parseClass(source, 'Deep.groovy')
                deep.sink(60) { 1 / 0 }""");
        assertTrue(library.contains("--> 3  deep.sink(60) { 1 / 0 }"), library);
        String below = errorFrom("""
                y = 2
                bottom = new GroovyClassLoader().parseClass('class Bottom { static f(int n) { n ? f(n - 1) : 1 / 0 } }', 'Bottom.groovy')
                bottom.f(60)
                z = 3""");
        assertTrue(below.contains("...\nat Cell3.run(Cell3.groovy:3)\n    1  y = 2\n"), below);
        assertTrue(below.contains("--> 3  bottom.f(60)\n    4  z = 3"), below);
    }

    @Test
    void errorsFromTheKernelsOwnHelpersShowWhereTheyWereCalled() {
        String shown = errorFrom("x = 1\nrunNotebook 'nope.ipynb'");
        assertTrue(shown.contains("no notebook"), shown);
        assertTrue(shown.endsWith("at Cell1.run(Cell1.groovy:2)\n    1  x = 1\n--> 2  runNotebook 'nope.ipynb'"), shown);
        assertFalse(shown.contains("groovyx.jupyter"), shown);
    }

    @Test
    void errorsShowWhereTheyBeganHoweverOftenTheyWereWrapped() {
        String shown = errorFrom("""
                task = {
                    throw new IllegalStateException('no peat')
                }
                failure = null
                thread = Thread.start { try { task() } catch (e) { failure = e } }
                thread.join()
                wrapped = new java.util.concurrent.ExecutionException(new IOException('job failed', failure))
                throw new RuntimeException('no result', wrapped)""");
        assertTrue(shown.startsWith("|   RuntimeException: no result\nat Cell1.run(Cell1.groovy:8)"), shown);
        assertTrue(shown.contains("\nCaused by: java.io.IOException: job failed\nCaused by: java.lang.IllegalStateException: no peat\nat "), shown);
        assertFalse(shown.contains("ExecutionException: java.io"), shown); // says nothing more
        assertTrue(shown.endsWith("--> 2      throw new IllegalStateException('no peat')\n    3  }\n    4  failure = null"), shown);
        // one that began where it's already shown to have failed, and one that is its own cause's cause
        String here = errorFrom("first = new IOException('a')\nsecond = new IOException('b', first)\nfirst.initCause(second)\nthrow second");
        assertTrue(here.endsWith("Caused by: java.io.IOException: a\nat Cell2.run(Cell2.groovy:1)\n"
                + "--> 1  first = new IOException('a')\n    2  second = new IOException('b', first)\n    3  first.initCause(second)"), here);
    }

    @Test
    void powerAssertsShowTheirCodeOnce() {
        String shown = errorFrom("x = 1\nassert x == 2");
        assertEquals(1, shown.split("assert x == 2", -1).length - 1, shown);
    }

    @Test
    void anInterruptedCellSaysSoHoweverItsLibraryPutsIt() throws Exception {
        String[] endings = {"new RuntimeException('no result', e)", "new IllegalStateException('gone')"};
        String[] shown = {"Execution interrupted.", "Execution interrupted.\nIt ended with: java.lang.IllegalStateException: gone"};
        for (int i = 0; i < endings.length; i++) {
            String cell = "try { Thread.sleep(20000) } catch (InterruptedException e) { throw " + endings[i] + " }";
            java.util.concurrent.FutureTask<String> run = new java.util.concurrent.FutureTask<>(() -> errorFrom(cell));
            new Thread(run).start();
            while (!run.isDone()) {
                Thread.sleep(50);
                kernel.interrupt();
            }
            assertEquals(shown[i], run.get());
        }
        assertTrue(errorFrom("throw new IllegalStateException('gone')").startsWith("|   IllegalStateException: gone"));
    }

    @Test
    void interruptionRendersAsOneFriendlyLine() {
        String rendered = String.join("\n", kernel.formatError(new InterruptedException()));
        assertTrue(rendered.contains("Execution interrupted"));
    }

    @Test
    void isCompleteAnswers() {
        assertEquals(BaseKernel.IS_COMPLETE_YES, kernel.isComplete("println 'hi'"));
        assertEquals("", kernel.isComplete("if (true) {"));
    }

    @Test
    void bannerNamesGroovyAndJvmVersions() {
        String banner = kernel.getBanner();
        assertTrue(banner.contains("Groovy " + kernel.getLanguageInfo().getVersion()), banner);
        assertTrue(banner.contains("JDK " + System.getProperty("java.version")), banner);
        assertTrue(banner.contains(GroovyKernel.KERNEL_NAME), banner);
    }

    @Test
    void reportsTheVersionTheBuildRecorded() {
        // build.gradle's version, as Jupyter's kernel_info shows it
        assertTrue(GroovyKernel.KERNEL_VERSION.matches("\\d+\\.\\d+\\.\\d+.*"), GroovyKernel.KERNEL_VERSION);
        assertTrue(kernel.getBanner().contains(GroovyKernel.KERNEL_VERSION), kernel.getBanner());
    }

    @Test
    void listOfMapsRendersAsHtmlTable() {
        Object rows = kernel.evalBuilder("[[name: 'a', v: 1], [name: 'b', v: 2]]").resolveMagics().eval();
        DisplayData out = kernel.getRenderer().render(rows);
        String html = String.valueOf(out.getData(MIMEType.parse("text/html")));
        assertTrue(html.contains("<table"), html);
        assertTrue(html.contains("<th>name</th>"), html);
        assertTrue(html.contains("<td>2</td>"), html);
        assertTrue(out.hasDataForType(MIMEType.TEXT_PLAIN)); // console fallback kept
    }

    private DisplayData rendered(String cell) {
        return kernel.getRenderer().render(kernel.evalBuilder(cell).resolveMagics().eval());
    }

    private static String html(DisplayData data) {
        return String.valueOf(data.getData(MIMEType.TEXT_HTML));
    }

    @Test
    void recordsRenderAsHtmlTable() {
        String declare = "record Planet(String name, Integer moons) {}\n";
        String table = "<table><thead><tr><th>name</th><th>moons</th></tr></thead>"
                + "<tbody><tr><td>Mars</td><td>2</td></tr><tr><td>Venus</td><td>null</td></tr></tbody></table>";
        DisplayData list = rendered(declare + "[new Planet('Mars', 2), new Planet('Venus', null)]");
        assertEquals(table, html(list));
        assertEquals("[Planet[name=Mars, moons=2], Planet[name=Venus, moons=null]]", list.getData(MIMEType.TEXT_PLAIN));
        assertEquals(table, html(rendered("[new Planet('Mars', 2), new Planet('Venus', null)] as Planet[]")));
        assertEquals(table, html(rendered("GQ { from p in [new Planet('Mars', 2), new Planet('Venus', null)] select p }")));
        // of different types, or with something else among them, they're not rows
        assertFalse(rendered("record Moon(String name) {}\n[new Planet('Mars', 2), new Moon('Io')]").hasDataForType(MIMEType.TEXT_HTML));
        assertFalse(rendered("[new Planet('Mars', 2), null]").hasDataForType(MIMEType.TEXT_HTML));
        assertFalse(rendered("record Nothing() {}\n[new Nothing()]").hasDataForType(MIMEType.TEXT_HTML));
    }

    @Test
    void otherCollectionsRenderAsListsDo() {
        String table = "<table><thead><tr><th>name</th><th>moons</th></tr></thead>"
                + "<tbody><tr><td>Mars</td><td>2</td></tr><tr><td>Venus</td><td>0</td></tr></tbody></table>";
        DisplayData records = rendered("record Planet(String name, int moons) {}\n"
                + "planets = [new Planet('Mars', 2), new Planet('Venus', 0)]\nplanets as LinkedHashSet");
        assertEquals(table, html(records));
        assertEquals("[Planet[name=Mars, moons=2], Planet[name=Venus, moons=0]]", records.getData(MIMEType.TEXT_PLAIN));
        assertEquals(table, html(rendered("planets as ArrayDeque")));
        assertEquals(table, html(rendered("planets.collectEntries(new LinkedHashMap()) { [it.name(), it] }.values()")));
        assertEquals(table, html(rendered("[[name: 'Mars', moons: 2], [name: 'Venus', moons: 0]] as LinkedHashSet")));
        assertEquals("<table><tbody><tr><td>1</td><td>2</td></tr></tbody></table>", html(rendered("[[1, 2] as int[]] as Set")));
        // others stay as text, with the values of any arrays
        DisplayData plain = rendered("[1, 2] as LinkedHashSet");
        assertFalse(plain.hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("[1, 2]", plain.getData(MIMEType.TEXT_PLAIN));
        assertEquals("[[1, 2], x]", rendered("[[1, 2] as int[], 'x'] as LinkedHashSet").getData(MIMEType.TEXT_PLAIN));
        assertEquals("[]", rendered("[] as Set").getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void arraysShowTheirValues() {
        DisplayData doubles = rendered("[1.5, 2.5] as double[]");
        assertEquals("[1.5, 2.5]", doubles.getData(MIMEType.TEXT_PLAIN));
        assertFalse(doubles.hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("[a, null]", rendered("['a', null] as String[]").getData(MIMEType.TEXT_PLAIN));
        assertEquals("[]", rendered("new int[0]").getData(MIMEType.TEXT_PLAIN));
        assertEquals("hi", rendered("'hi'.toCharArray()").getData(MIMEType.TEXT_PLAIN));
        assertEquals("[[[1], [2]]]", rendered("[[[1], [2]]] as int[][][]").getData(MIMEType.TEXT_PLAIN));
        String many = String.valueOf(rendered("new int[1000000]").getData(MIMEType.TEXT_PLAIN));
        assertTrue(many.endsWith("0, 0, … (1000000 in all)]") && many.length() < 400, many);
        assertTrue(String.valueOf(rendered("a = new Object[1]; a[0] = a; a").getData(MIMEType.TEXT_PLAIN)).contains("…"));
        // and within a table
        assertTrue(html(rendered("[[name: 'w', values: [1, 2] as int[]]]")).contains("<td>[1, 2]</td>"));
    }

    @Test
    void arraysOfArraysRenderAsGrid() {
        String grid = "<table><tbody><tr><td>1</td><td>2</td></tr><tr><td>3</td><td></td></tr></tbody></table>";
        DisplayData ints = rendered("int[][] m = [[1, 2], [3]]\nm");
        assertEquals(grid, html(ints));
        assertEquals("[[1, 2], [3]]", ints.getData(MIMEType.TEXT_PLAIN));
        DisplayData list = rendered("[[1, 2] as int[], [3] as int[]]"); // as K-means centres often come
        assertEquals(grid, html(list));
        assertEquals("[[1, 2], [3]]", list.getData(MIMEType.TEXT_PLAIN));
        String large = html(rendered("new double[200][784]"));
        assertTrue(large.contains("showing first 100 of 200 rows") && large.contains("showing first 50 of 784 columns"), large.substring(large.length() - 200));
        assertFalse(rendered("new int[2][0]").hasDataForType(MIMEType.TEXT_HTML));
        assertFalse(rendered("Object.newInstance()").hasDataForType(MIMEType.TEXT_HTML));
    }

    private static BufferedImage png(DisplayData data) throws Exception {
        byte[] bytes = java.util.Base64.getDecoder().decode((String) data.getData(MIMEType.parse("image/png")));
        return javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
    }

    @Test
    void interpolatedStringsAreSentAsText() {
        assertEquals("<b>7</b>", kernel.getRenderer().renderAs(kernel.evalBuilder("\"<b>${3 + 4}</b>\"").resolveMagics().eval(), "text/html")
                .getData(MIMEType.TEXT_HTML)); // not a GString, which would be sent as JSON
        assertEquals("n7", rendered("\"n${3 + 4}\"").getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void latexShowsAsMaths() {
        DisplayData half = rendered("latex(/\\frac{1}{2}/)");
        assertEquals("$\\displaystyle \\frac{1}{2}$", half.getData(MIMEType.TEXT_LATEX));
        assertEquals("\\frac{1}{2}", half.getData(MIMEType.TEXT_PLAIN));
        assertEquals("$$x$$", rendered("latex('$$x$$')").getData(MIMEType.TEXT_LATEX));
    }

    @Test
    void transformsReplaceWhatIsShown() {
        kernel.onStartup(); // for the render(..) helper
        try {
            kernel.evalBuilder("""
                    transforms << { if (it instanceof Map) latex("m_{${it.size()}}") }
                    transforms << { if (it instanceof Integer) render("<b>$it</b>", 'text/html') }
                    transforms << { if (it == 'rows') [[a: 1]] }
                    transforms << { if (it instanceof Number) 'too late for an integer' }""").resolveMagics().eval();
            DisplayData map = rendered("[a: 1]");
            assertEquals("$\\displaystyle m_{1}$", map.getData(MIMEType.TEXT_LATEX));
            assertEquals("{a=1}", map.getData(MIMEType.TEXT_PLAIN)); // the value's own, for consoles
            assertFalse(map.hasDataForType(MIMEType.TEXT_HTML));
            assertEquals("<b>7</b>", html(rendered("7")));
            assertEquals("7", rendered("7").getData(MIMEType.TEXT_PLAIN));
            assertTrue(html(rendered("'rows'")).contains("<th>a</th>")); // shown as any list of maps is
            assertEquals("too late for an integer", rendered("2.5").getData(MIMEType.TEXT_PLAIN));
            assertEquals("other", rendered("'other'").getData(MIMEType.TEXT_PLAIN));
            // a cell's own value is untouched, and an emptied list transforms nothing
            assertEquals(7, kernel.evalBuilder("7").resolveMagics().eval());
            assertTrue(html(rendered("transforms.clear()\n[a: 1]")).contains("<td>a</td>"));
        } finally {
            kernel.onShutdown(false);
        }
    }

    @Test
    void transformsCanBeReplacedOrMisused() {
        kernel.onStartup(); // for the render(..) helper
        try {
            assertEquals("one", rendered("transforms = [{ it == 1 ? 'one' : null }]\n1").getData(MIMEType.TEXT_PLAIN));
            assertEquals("1", rendered("transforms = ['mine', 3]\n1").getData(MIMEType.TEXT_PLAIN));
            assertEquals("1", rendered("transforms = null\n1").getData(MIMEType.TEXT_PLAIN));
            // one that fails is skipped, and one that renders something itself isn't asked about that
            assertEquals("next", rendered("transforms = [{ it.nope() }, { 'next' }]\n1").getData(MIMEType.TEXT_PLAIN));
            assertEquals("<1>", rendered("transforms = [{ '<' + render(it).getData(org.dflib.jjava.jupyter.kernel.display.mime.MIMEType.TEXT_PLAIN) + '>' }]\n1").getData(MIMEType.TEXT_PLAIN));
        } finally {
            kernel.onShutdown(false);
        }
    }

    @Test
    void transformsCanReturnAMapOfMimeTypes() throws Exception {
        kernel.evalBuilder("""
                transforms << { if (it == 1) ['image/png': 'png'.bytes, 'text/html': "<b>${it}</b>", 'image/jpeg': null] }
                transforms << { if (it == 2) ['image/svg+xml': "<svg xmlns='http://www.w3.org/2000/svg' width='6' height='4'/>".bytes, 'text/plain': 'two'] }
                transforms << { if (it == 3) ['application/vnd.vegalite.v5+json': [mark: 'bar', legend: null]] }
                transforms << { if (it == 4) ['application/json': '{"a": [1]}', 'text/plain': 'four', 'text/latex': '$4$'] }
                transforms << { if (it == 5) ['application/json': '{"a": '] }
                transforms << { if (it == 6) ['km/h': 100] }
                transforms << { if (it == 7) ['text/html': 'x', other: 1] }
                transforms << { if (it == 8) ['image/png': 'cG5n', 'text/plain': 'eight'] }""").resolveMagics().eval();
        DisplayData one = rendered("1");
        assertEquals("cG5n", one.getData(MIMEType.IMAGE_PNG));
        assertEquals("<b>1</b>", one.getData(MIMEType.TEXT_HTML));
        assertEquals("1", one.getData(MIMEType.TEXT_PLAIN));
        assertFalse(one.hasDataForType(MIMEType.IMAGE_JPEG));
        DisplayData two = rendered("2");
        assertTrue(String.valueOf(two.getData(MIMEType.IMAGE_SVG)).startsWith("<svg"));
        assertTrue(png(two).getWidth() > 0); // as other SVG gets
        assertEquals("two", two.getData(MIMEType.TEXT_PLAIN));
        com.google.gson.Gson gson = new com.google.gson.Gson();
        assertEquals("{\"mark\":\"bar\",\"legend\":null}", gson.toJson(rendered("3").getData(MIMEType.parse("application/vnd.vegalite.v5+json"))));
        assertEquals("{\"a\":[1]}", gson.toJson(rendered("4").getData(MIMEType.APPLICATION_JSON)));
        assertEquals("four", rendered("4").getData(MIMEType.TEXT_PLAIN));
        assertEquals("{\"a\": ", rendered("5").getData(MIMEType.APPLICATION_JSON));
        assertEquals("eight", rendered("8").getData(MIMEType.TEXT_PLAIN));
        // other maps are tables, as is one that a cell returns
        assertTrue(html(rendered("6")).contains("<td>km/h</td>"));
        assertTrue(html(rendered("7")).contains("<td>other</td>"));
        assertTrue(html(rendered("['text/html': 'x']")).contains("<td>text/html</td>"));
    }

    @Test
    void jvmReprsObjectsShowThemselves() {
        // stand-ins for a library's: the interface as it is there, and Displayers as far as the kernel uses it
        kernel.evalBuilder("package jupyter\ninterface AsDisplayData { Map<String, String> display() }").resolveMagics().eval();
        kernel.evalBuilder("""
                class Shape implements jupyter.AsDisplayData {
                    int sides
                    Map<String, String> display() {
                        if (!sides) throw new IllegalStateException('no sides')
                        ['text/html': "<i>$sides</i>".toString()]
                    }
                    String toString() { "shape $sides" }
                }
                class Square extends Shape { }""").resolveMagics().eval();
        DisplayData square = rendered("new Square(sides: 4)");
        assertEquals("<i>4</i>", html(square));
        assertEquals("shape 4", square.getData(MIMEType.TEXT_PLAIN));
        DisplayData broken = rendered("new Shape()");
        assertFalse(broken.hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("shape 0", broken.getData(MIMEType.TEXT_PLAIN));
        assertEquals("<i>4</i>", html(kernel.getRenderer().renderAs(kernel.evalBuilder("new Square(sides: 4)").resolveMagics().eval(), "text/html")));
        // a transform comes first, and may return one
        assertEquals("<i>3</i>", html(rendered("transforms << { if (it == 'triangle') new Shape(sides: 3) }\n'triangle'")));
        assertEquals("mine", rendered("transforms << { if (it instanceof Shape) 'mine' }\nnew Square(sides: 4)").getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void jvmReprsDisplayersShowWhatWouldOnlyBeText() {
        kernel.evalBuilder("""
                package jupyter
                class Displayers {
                    static <T> Map<String, String> display(T value) {
                        value.class.array ? ['text/plain': value.toString()] : ['text/html': 'shown']
                    }
                }""").resolveMagics().eval();
        assertEquals("shown", html(rendered("5")));
        assertEquals("5", rendered("5").getData(MIMEType.TEXT_PLAIN));
        assertTrue(html(rendered("[[a: 1]]")).contains("<th>a</th>"));
        assertEquals("[1.5]", rendered("[1.5] as double[]").getData(MIMEType.TEXT_PLAIN)); // not [D@...
        kernel.getRenderer().createRegistration(java.time.Year.class).preferring(MIMEType.APPLICATION_JSON)
                .register((year, context) -> context.getOutputContainer().putData("application/x-year+json", "{}"));
        assertFalse(rendered("java.time.Year.of(2026)").hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("shown", html(rendered("java.time.Month.MAY")));
    }

    @Test
    void swingComponentsAndIconsShowAsImages() throws Exception {
        DisplayData label = rendered("""
                import javax.swing.*
                new JLabel('hi').tap { opaque = true; background = java.awt.Color.RED; preferredSize = new java.awt.Dimension(60, 20) }""");
        assertEquals(0xFFFF0000, png(label).getRGB(110, 5));
        assertEquals(120, png(label).getWidth()); // twice the size it shows at
        DisplayData icon = rendered("""
                import java.awt.*
                transforms << { if (it == 'square') [getIconWidth: { 10 }, getIconHeight: { 10 },
                    paintIcon: { c, g, x, y -> g.color = Color.BLUE; g.fillRect(0, 0, 5, 10) }] as javax.swing.Icon }
                'square'""");
        assertEquals(0xFF0000FF, png(icon).getRGB(2, 2));
        assertEquals(0xFFFFFFFF, png(icon).getRGB(18, 2)); // on white
        assertEquals("square", icon.getData(MIMEType.TEXT_PLAIN));
        // groovyConsole's documentation has this one
        DisplayData table = rendered("""
                import javax.swing.*
                transforms << { result ->
                    if (result instanceof Map) {
                        def table = new JTable(result.collect { k, v -> [k, v?.inspect()] as Object[] } as Object[][], ['Key', 'Value'] as Object[])
                        table.preferredScrollableViewportSize = table.preferredSize
                        new JScrollPane(table)
                    }
                }
                [a: 1, b: 'two']""");
        assertTrue(png(table).getWidth() > 100);
        assertFalse(table.hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("3", rendered("transforms << { if (it == 3) new java.awt.image.BufferedImage(2, 2, 1) }\n3").getData(MIMEType.TEXT_PLAIN));
        // nothing to draw
        assertFalse(rendered("new javax.swing.JLabel()").hasDataForType(MIMEType.parse("image/png")));
    }

    @Test
    void theUsersOwnTransformsLoadAheadOfTheFirstCell(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("OutputTransforms.groovy"), """
                binding.count = 0
                def sup(n) { "n^{$n}" }
                transforms << { if (it instanceof Integer) latex(sup(it) + "_{${++count}}") }""");
        kernel.getEvaluator().setTransformsFile(file);
        assertEquals("$\\displaystyle n^{5}_{1}$", rendered("5").getData(MIMEType.TEXT_LATEX));
        assertEquals("$\\displaystyle n^{6}_{2}$", rendered("6").getData(MIMEType.TEXT_LATEX));
        assertFalse(kernel.getEvaluator().getBinding().hasVariable("count"));

        GroovyKernel other = GroovyKernel.builder().build();
        other.getEvaluator().setTransformsFile(Files.writeString(dir.resolve("Broken.groovy"), "transforms << {"));
        assertEquals(1, other.evalBuilder("1").resolveMagics().eval());
    }

    private static Path library(Path dir, String transforms) throws Exception {
        Files.createDirectories(dir.resolve("META-INF/groovy"));
        Files.writeString(dir.resolve("META-INF/groovy/OutputTransforms.groovy"), transforms);
        return dir;
    }

    private static String grab(Path library) {
        return "groovyx.jupyter.GroovyEvaluator.current().classLoader.addURL(new URL('" + library.toUri() + "'))\n";
    }

    @Test
    void librariesBringTheirOwnTransforms(@TempDir Path dir) throws Exception {
        assertEquals("1", rendered("import java.time.Year as Integer2\ntransforms << { if (it == 'mine') 'user' }\n1").getData(MIMEType.TEXT_PLAIN));
        String first = grab(library(dir.resolve("first"), """
                assert binding.variables.keySet() == ['transforms'] as Set && !transforms
                def html(n) { ['text/html': "<b>$n</b>"] }
                transforms << { if (it instanceof Integer) html(it) }
                transforms << { if (it == 'mine') 'library' }"""));
        // it's there for the cell that adds it, and later ones
        assertEquals("<b>7</b>", html(rendered(first + "7")));
        assertEquals("7", rendered("7").getData(MIMEType.TEXT_PLAIN));
        assertEquals("user", rendered("'mine'").getData(MIMEType.TEXT_PLAIN));
        assertEquals(0, kernel.evalBuilder("transforms.count { it.call(7) }").resolveMagics().eval());
        // another library's comes after, and one that fails adds nothing and stops nothing
        assertEquals("<b>8</b>", html(rendered(grab(library(dir.resolve("second"), "transforms << { 'second' }")) + "8")));
        assertEquals("second", rendered("2.5").getData(MIMEType.TEXT_PLAIN));
        String broken = grab(library(dir.resolve("broken"), "transforms.add(0, { 'broken' })\nthrow new IOException('no')"));
        assertEquals("second", rendered(broken + "2.5").getData(MIMEType.TEXT_PLAIN));
        // a transform that returns the value has the kernel show it as usual
        assertFalse(rendered("transforms << { if (it instanceof Integer) it }\n9").hasDataForType(MIMEType.TEXT_HTML));
        assertEquals("<b>9</b>", html(rendered("transforms.clear()\n9")));
    }

    @Test
    void resultsAreShownWithTheSessionsClassLoader() {
        ClassLoader before = Thread.currentThread().getContextClassLoader();
        // libraries may look for their services with it
        assertEquals("true", rendered("mine = Thread.currentThread().contextClassLoader\n"
                + "transforms << { if (it == 'same?') Thread.currentThread().contextClassLoader.is(mine) }\n'same?'").getData(MIMEType.TEXT_PLAIN).toString());
        assertEquals(before, Thread.currentThread().getContextClassLoader());
    }

    @AfterEach
    void defaultDisplaySettings() {
        Map<String, Object> defaults = new HashMap<>();
        defaults.put("rows", null);
        defaults.put("decimals", null);
        assertEquals(100, Notebook.displaySettings(defaults).get("rows"));
    }

    @Test
    void displaySettingsLimitRows() {
        String rows = "(1..150).collect { [n: it] }";
        assertTrue(html(rendered(rows)).contains("showing first 100 of 150 rows"));
        rendered("displaySettings rows: 2");
        assertEquals("<table><thead><tr><th>n</th></tr></thead><tbody><tr><td>1</td></tr><tr><td>2</td></tr></tbody></table>"
                + "<p><em>… showing first 2 of 150 rows</em></p>", html(rendered(rows)));
        for (String other : new String[]{"(1..150).collectEntries { [it, it] }", "GQ { from n in 1..150 select n }", "new int[150][1]",
                "record Row(int n) {}\n(1..150).collect { new Row(it) }"}) {
            String html = html(rendered(other));
            assertTrue(html.contains("showing first 2 of 150 rows") && html.split("<td>1?[0-9]</td>").length <= 5, html);
        }
        rendered("displaySettings rows: 0");
        assertTrue(html(rendered(rows)).endsWith("<td>150</td></tr></tbody></table>"));
        assertEquals("{rows=0, decimals=null}", String.valueOf(kernel.evalBuilder("displaySettings()").resolveMagics().eval()));
    }

    @Test
    void displaySettingsRoundNumbers() {
        kernel.evalBuilder("displaySettings decimals: 2").resolveMagics().eval();
        assertEquals("[2.50, 1.01, -0.33, NaN, 1.0E300]",
                rendered("[2.5, 1.005, -1 / 3, Double.NaN, 1e300] as double[]").getData(MIMEType.TEXT_PLAIN));
        String row = html(rendered("[[f: 0.1f, d: 3.14159d, b: 2.675, whole: 7, text: '1.234', none: null]]"));
        assertTrue(row.contains("<td>0.10</td><td>3.14</td><td>2.68</td><td>7</td><td>1.234</td><td>null</td>"), row);
        kernel.evalBuilder("displaySettings rows: 5").resolveMagics().eval(); // leaves decimals alone
        assertTrue(html(rendered("[[1.234d] as double[]]")).contains("<td>1.23</td>"));
        kernel.evalBuilder("displaySettings decimals: null").resolveMagics().eval();
        assertTrue(html(rendered("[[1.234d] as double[]]")).contains("<td>1.234</td>"));
    }

    @Test
    void wrongDisplaySettingsChangeNothing() {
        for (String wrong : new String[]{"rows: 5, columns: 3", "rows: 5, decimals: -1", "rows: 5, decimals: 21", "rows: 'all'", "rows: 2.5"}) {
            String shown = errorFrom("displaySettings " + wrong);
            assertTrue(shown.contains("IllegalArgumentException"), shown);
            assertEquals(100, Notebook.displaySettings().get("rows"));
        }
    }

    private static final String BAR = """
            src = '''<bar open="yes">
              <!-- peat -->
              <whisky smoky="4"><name>Ardbeg &amp; co</name><note>very <b>smoky</b> one</note></whisky>
              <whisky smoky="1"><name>Scapa</name><empty/></whisky>
            </bar>'''
            """;
    private static final String WHISKIES = """
            <whisky smoky="4">
              <name>Ardbeg &amp; co</name>
              <note>very <b>smoky</b> one</note>
            </whisky>
            <whisky smoky="1">
              <name>Scapa</name>
              <empty/>
            </whisky>""";

    private String xml(String code) {
        DisplayData data = rendered(code);
        String xml = String.valueOf(data.getData(MIMEType.TEXT_PLAIN));
        assertEquals("```xml\n" + xml + "\n```", data.getData(MIMEType.parse("text/markdown")));
        return xml;
    }

    @Test
    void parsedXmlShowsIndented() {
        for (String parser : new String[]{"XmlSlurper", "XmlParser"}) {
            String doc = BAR + "doc = new groovy.xml." + parser + "().parseText(src)\n";
            assertEquals("<bar open=\"yes\">\n" + WHISKIES.indent(2) + "</bar>", xml(doc + "doc"));
            assertEquals(WHISKIES, xml(doc + "doc.whisky"));
            assertEquals(WHISKIES, xml(doc + "doc.whisky.findAll { it.@smoky.toString() > '0' }"));
            assertEquals("<name>Scapa</name>", xml(doc + "doc.whisky[1].name"));
            assertEquals("<b>smoky</b>", xml(doc + "doc.'**'.findAll { !(it instanceof String) && it.name() == 'b' }"));
            assertFalse(rendered(doc + "doc.whisky.@smoky").hasDataForType(MIMEType.parse("text/markdown")));
            assertFalse(rendered(doc + "doc.nope").hasDataForType(MIMEType.parse("text/markdown")));
        }
        assertEquals("very\n<b>smoky</b>\none", xml(BAR + "new groovy.xml.XmlParser().parseText(src).whisky[0].note[0].children()"));
        assertEquals("<a b=\"&lt;&quot;\">1</a>", xml("new groovy.util.Node(null, 'a', [b: '<\"'], 1)"));
    }

    @Test
    void parsedXmlKeepsItsNamespaces() {
        String src = "'<bar xmlns=\"urn:bar\" xmlns:w=\"urn:w\" xml:lang=\"en\"><w:whisky w:smoky=\"4\"><name/></w:whisky><none xmlns=\"\"/></bar>'";
        for (String parser : new String[]{"XmlSlurper", "XmlParser"}) {
            String doc = "doc = new groovy.xml." + parser + "().parseText(" + src + ")\n";
            assertEquals("""
                    <bar xmlns="urn:bar" xml:lang="en">
                      <w:whisky xmlns:w="urn:w" w:smoky="4">
                        <name/>
                      </w:whisky>
                      <none xmlns=""/>
                    </bar>""", xml(doc + "doc"));
            // as they're written, for a parser that knows nothing of namespaces
            String raw = "new groovy.xml." + parser + "(false, false).parseText(" + src + ")";
            assertTrue(xml(raw).contains("<w:whisky w:smoky=\"4\">"), xml(raw));
        }
    }

    @Test
    void longXmlIsCutOff() {
        String big = "new groovy.xml.XmlSlurper().parseText('<r>' + '<i>1</i>' * 500 + '</r>')";
        DisplayData data = rendered(big);
        String text = String.valueOf(data.getData(MIMEType.TEXT_PLAIN));
        assertEquals("<r>\n" + "  <i>1</i>\n".repeat(99) + "… showing the first 100 lines", text);
        assertTrue(String.valueOf(data.getData(MIMEType.parse("text/markdown"))).endsWith("</i>\n```\n\n*… showing the first 100 lines*"));
        // however few lines there are
        String wide = String.valueOf(rendered("new groovy.xml.XmlParser().parseText('<r>' + 'x' * 1000000 + '</r>')").getData(MIMEType.TEXT_PLAIN));
        assertTrue(wide.length() < 21000 && wide.endsWith("x…\n… showing the first line"), wide.length() + "");
        String tall = String.valueOf(rendered("new groovy.xml.XmlParser().parseText('<r>' + 'x\\n' * 1000 + '</r>')").getData(MIMEType.TEXT_PLAIN));
        assertEquals("<r>" + "x\n".repeat(100) + "… showing the first 100 lines", tall);
        rendered("displaySettings rows: 0");
        assertEquals(502, xml(big).lines().count());
        assertTrue(String.valueOf(rendered("new groovy.xml.XmlParser().parseText('<r>```</r>')").getData(MIMEType.parse("text/markdown")))
                .startsWith("````xml\n<r>```</r>\n````"));
    }

    @Test
    void mapsRenderAsKeyValueTable() {
        Object counts = kernel.evalBuilder("[alpha: 1, beta: 2]").resolveMagics().eval();
        String html = String.valueOf(kernel.getRenderer().render(counts).getData(MIMEType.parse("text/html")));
        assertTrue(html.contains("<td>alpha</td>"), html);
        assertTrue(html.contains("<td>2</td>"), html);
    }

    @Test
    void tableCellsAreHtmlEscaped() {
        Object rows = kernel.evalBuilder("[[snippet: '<script>alert(1)</script>']]").resolveMagics().eval();
        String html = String.valueOf(kernel.getRenderer().render(rows).getData(MIMEType.parse("text/html")));
        assertTrue(html.contains("&lt;script&gt;"), html);
        assertTrue(!html.contains("<script>"), html);
    }

    @Test
    void plainListsStayTextOnly() {
        Object list = kernel.evalBuilder("[1, 2, 3]").resolveMagics().eval();
        DisplayData out = kernel.getRenderer().render(list);
        assertTrue(!out.hasDataForType(MIMEType.parse("text/html")));
        assertEquals("[1, 2, 3]", out.getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void ginqResultsRenderAsHtmlTable() {
        Object queryable = kernel.evalBuilder("GQ { from n in [2, 3] select n, n * n }")
                .resolveMagics().eval();
        String html = String.valueOf(kernel.getRenderer().render(queryable).getData(MIMEType.parse("text/html")));
        assertTrue(html.contains("<table"), html);
        assertTrue(html.contains("<td>9</td>"), html);
    }

    @Test
    void grabbedExtensionsAreInstalledWhenClasspathGrows(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        // compile an Extension implementation into a directory, services file included,
        // then simulate a grab by adding that directory to the session classloader
        org.codehaus.groovy.control.CompilerConfiguration config = new org.codehaus.groovy.control.CompilerConfiguration();
        config.setTargetDirectory(dir.toFile());
        try (groovy.lang.GroovyClassLoader compiler = new groovy.lang.GroovyClassLoader(getClass().getClassLoader(), config)) {
            compiler.parseClass(
                    "class TestExt implements org.dflib.jjava.jupyter.Extension {\n"
                            + "    void install(org.dflib.jjava.jupyter.kernel.BaseKernel k) {\n"
                            + "        System.setProperty('groovyx.jupyter.testExt', 'installed')\n"
                            + "    }\n"
                            + "}", "TestExt.groovy");
        }
        java.nio.file.Path services = dir.resolve("META-INF/services");
        java.nio.file.Files.createDirectories(services);
        java.nio.file.Files.writeString(services.resolve("org.dflib.jjava.jupyter.Extension"), "TestExt\n");
        try {
            kernel.getEvaluator().getClassLoader().addURL(dir.toUri().toURL());
            kernel.evalBuilder("1 + 1").resolveMagics().eval();
            assertEquals("installed", System.getProperty("groovyx.jupyter.testExt"));
        } finally {
            System.clearProperty("groovyx.jupyter.testExt");
        }
    }

    private record SvgChart(String svg, String png) {
    }

    private void registerSvgChart() {
        MIMEType pngType = MIMEType.parse("image/png");
        kernel.getRenderer().createRegistration(SvgChart.class)
                .preferring(MIMEType.IMAGE_SVG).supporting(MIMEType.TEXT_PLAIN)
                .register((chart, context) -> {
                    context.renderIfRequested(MIMEType.IMAGE_SVG, () -> chart.svg());
                    if (chart.png() != null) {
                        context.getOutputContainer().putData(pngType, chart.png());
                    }
                });
    }

    private static final String RED_SVG = "<svg xmlns='http://www.w3.org/2000/svg' width='60' height='40'>"
            + "<rect width='60' height='40' fill='#ff0000'/></svg>";

    @Test
    void extensionSvgGetsAPngCopy() throws Exception {
        registerSvgChart();
        DisplayData out = kernel.getRenderer().render(new SvgChart(RED_SVG, null));
        assertEquals(RED_SVG, out.getData(MIMEType.IMAGE_SVG));
        byte[] png = java.util.Base64.getDecoder().decode((String) out.getData(MIMEType.parse("image/png")));
        java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        assertEquals(60 * SvgRaster.SCALE, image.getWidth());
        assertEquals(0xFFFF0000, image.getRGB(5, 5));
    }

    @Test
    void extensionPngIsKept() {
        registerSvgChart();
        DisplayData out = kernel.getRenderer().render(new SvgChart(RED_SVG, "AQID"));
        assertEquals("AQID", out.getData(MIMEType.parse("image/png")));
    }

    @Test
    void renderAsSvgAddsNoPng() {
        registerSvgChart();
        DisplayData out = kernel.getRenderer().renderAs(new SvgChart(RED_SVG, null), "image/svg+xml");
        assertEquals(RED_SVG, out.getData(MIMEType.IMAGE_SVG));
        assertNull(out.getData(MIMEType.parse("image/png")));
    }

    @Test
    void languageInfoDescribesGroovy() {
        assertEquals("groovy", kernel.getLanguageInfo().getName());
        assertEquals(".groovy", kernel.getLanguageInfo().getFileExtension());
    }
}
