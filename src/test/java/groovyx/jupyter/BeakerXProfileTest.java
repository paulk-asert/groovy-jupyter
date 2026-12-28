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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The beakerx profile, and the cell rewriting it relies on. */
class BeakerXProfileTest {

    @TempDir
    Path dir;

    private final GroovyKernel kernel = GroovyKernel.builder().build();
    private final GroovyEvaluator evaluator = kernel.getEvaluator();

    @BeforeEach
    void onlyBuiltInProfiles() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
    }

    /** Windows can't delete the temporary directory while a jar in it is open. */
    @AfterEach
    void closeJars() throws IOException {
        evaluator.getClassLoader().close();
    }

    private void loadProfile() {
        evaluator.eval("profile 'beakerx'");
    }

    private JsonObject chart(String cell) {
        DisplayData out = kernel.evalBuilder(cell).resolveMagics().renderResults().eval();
        Object spec = out.getData(MIMEType.parse(Notebook.VEGA_LITE_MIME));
        assertNotNull(spec, "a Vega-Lite chart");
        return JsonParser.parseString(new com.google.gson.Gson().toJson(spec)).getAsJsonObject();
    }

    @Test
    void cellsAreCompiledAsWrittenWithoutTheProfile() {
        assertThrows(Exception.class, () -> evaluator.eval("%import java.time.Month\nMonth.MAY"));
        assertEquals(GroovyEvaluator.Syntax.INVALID, evaluator.checkSyntax("%import java.time.Month"));
    }

    @Test
    void importsCarryToLaterCells() {
        loadProfile();
        evaluator.eval("%import java.time.Month\n%import static java.lang.Math.sqrt");
        assertEquals("MAY 3.0", String.valueOf(evaluator.eval("\"${Month.MAY} ${sqrt(9)}\"")));
        assertEquals(3, evaluator.eval("7 % 4"));
    }

    @Test
    void addedJarsCanBeUsedByTheSameCell() throws IOException {
        Path classes = Files.createDirectory(dir.resolve("classes"));
        Path jar = dir.resolve("lib one.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("hello.txt"));
            out.write("hi".getBytes());
        }
        loadProfile();
        String path = jar.toString().replace('\\', '/');
        assertEquals("added lib one.jar", String.valueOf(evaluator.eval("%%classpath add jar\n" + path)));
        assertEquals("hi", evaluator.eval("%classpath add jar " + classes.toString().replace('\\', '/')
                + "\nthis.class.classLoader.getResourceAsStream('hello.txt').text"));
        assertThrows(Exception.class, () -> evaluator.eval("%classpath add jar " + dir.resolve("none.jar").toString().replace('\\', '/')));
    }

    @Test
    void windowsLineEndings() {
        loadProfile();
        assertEquals("MAY", String.valueOf(evaluator.eval("%import java.time.Month\r\nMonth.MAY\r\n")));
        String path = dir.toString().replace('\\', '/');
        assertEquals(2, evaluator.eval("a = 1\r\n%classpath add jar " + path + "\r\na + 1"));
        evaluator.eval("%%classpath add jar\r\n" + path + "\r\n");
    }

    @Test
    void partsRunInOrderAndKeepLineNumbers() {
        loadProfile();
        Exception e = assertThrows(Exception.class, () -> evaluator.eval(
                "a = 1\n%classpath add jar " + dir.toString().replace('\\', '/') + "\n\nthrow new Exception('x')"));
        assertEquals(4, e.getStackTrace()[0].getLineNumber());
        assertEquals(1, evaluator.eval("a"));
    }

    @Test
    void malformedCoordinatesAndOtherMagicsSayWhatsWrong() {
        loadProfile();
        Exception e = assertThrows(Exception.class, () -> evaluator.eval("%%classpath add mvn\nonly two"));
        assertTrue(e.getMessage().contains("got: only two"), e.getMessage());
        e = assertThrows(UnsupportedOperationException.class, () -> evaluator.eval("%%html\n<b>hi</b>"));
        assertTrue(e.getMessage().contains("%%html") && e.getMessage().contains("displayHtml"), e.getMessage());
        assertThrows(UnsupportedOperationException.class, () -> evaluator.eval("%classpath reset"));
    }

    @Test
    void completenessChecksRunNothing() {
        loadProfile();
        assertEquals(GroovyEvaluator.Syntax.COMPLETE, evaluator.checkSyntax("%%classpath add jar\n/no/such.jar"));
        assertEquals(GroovyEvaluator.Syntax.COMPLETE, evaluator.checkSyntax("%%html\nhi"));
        assertEquals(GroovyEvaluator.Syntax.INCOMPLETE, evaluator.checkSyntax("%import java.time.Month\ndef f() {"));
    }

    @Test
    void hiddenOutputCell() {
        loadProfile();
        assertNull(evaluator.eval("x = 1\nOutputCell.HIDDEN"));
    }

    @Test
    void sharesASessionWithAnotherProfileThatRewritesCells() {
        loadProfile();
        evaluator.rewriteCells(source -> source.startsWith("%%shout") ? List.of("'" + source.substring(8).toUpperCase() + "'") : List.of(source));
        assertEquals("HELLO", evaluator.eval("%%shout hello")); // which beakerx on its own would refuse
        assertEquals(1970, evaluator.eval("%import java.time.LocalDate\nLocalDate.EPOCH.year"));
        assertEquals(3, evaluator.eval("1 + 2"));
        assertTrue(assertThrows(UnsupportedOperationException.class, () -> evaluator.eval("%%scala\n1")).getMessage().contains("%%scala"));
    }

    @Test
    void plotIsAVegaLiteChart() {
        loadProfile();
        JsonObject spec = chart("""
                plot = new Plot(title: 'T', xLabel: 'X', crosshair: 'ignored', xTickLabelsVisible: false)
                plot << new Text(x: 1, y: 2, text: 'J', showPointer: false)
                plot << new Points(x: [1, 2, 3], y: [4, null, 6], color: [Color.RED, Color.BLUE, new Color(1, 2, 3, 51)])
                plot << new Bars(x: [1, 2], y: [4, 5], width: 0.5)
                plot << new Line(y: [1, 2], displayName: 'named', style: StrokeType.DASH)
                plot << new Stems(y: [1, 2], base: [0, 1])
                """);
        assertEquals("T", spec.get("title").getAsString());
        var layers = spec.getAsJsonArray("layer");
        assertEquals(5, layers.size());
        assertEquals("text", layers.get(4).getAsJsonObject().getAsJsonObject("mark").get("type").getAsString(), "text is on top");
        var points = layers.get(0).getAsJsonObject().getAsJsonObject("data").getAsJsonArray("values");
        assertEquals(2, points.size(), "points without a value are left out");
        assertEquals("rgba(1, 2, 3, 0.200)", points.get(1).getAsJsonObject().get("color").getAsString());
        var bar = layers.get(1).getAsJsonObject().getAsJsonObject("data").getAsJsonArray("values").get(0).getAsJsonObject();
        assertEquals(0.75, bar.get("left").getAsDouble());
        var line = layers.get(2).getAsJsonObject().getAsJsonObject("encoding");
        assertEquals("named", line.getAsJsonObject("color").get("datum").getAsString());
        assertEquals("quantitative", line.getAsJsonObject("x").get("type").getAsString());
        // bars start at zero, so the axis does too
        assertEquals(0, line.getAsJsonObject("y").getAsJsonObject("scale").getAsJsonArray("domain").get(0).getAsInt());
    }

    private static List<Double> column(JsonObject spec, int layer, String field) {
        return spec.getAsJsonArray("layer").get(layer).getAsJsonObject().getAsJsonObject("data").getAsJsonArray("values")
                .asList().stream().map(row -> row.getAsJsonObject().get(field).getAsDouble()).toList();
    }

    @Test
    void histogramCountsInEqualBins() {
        loadProfile();
        JsonObject spec = chart("new Histogram(title: 'H', binCount: 4.0d, data: [0, 1, 1.5, 2, 2, 4, null, Double.NaN])");
        assertEquals("H", spec.get("title").getAsString());
        // each bin has the values at its start, and the last those at its end too
        assertEquals(List.of(1.0, 2.0, 2.0, 1.0), column(spec, 0, "y"));
        assertEquals(List.of(0.0, 1.0, 2.0, 3.0), column(spec, 0, "left"));
        assertEquals(List.of(1.0, 2.0, 3.0, 4.0), column(spec, 0, "right"));

        spec = chart("new Histogram(binCount: 4, rightClose: true, data: [0, 1, 1.5, 2, 2, 4])");
        assertEquals(List.of(1.0, 1.0, 3.0, 0.0, 1.0), column(spec, 0, "y"));
        assertEquals(List.of(-1.0, 0.0, 1.0, 2.0, 3.0), column(spec, 0, "left"));

        spec = chart("new Histogram(binCount: 2, rangeMin: 0, rangeMax: 2, cumulative: true, normed: true, data: [0, 1, 1, 2, 9])");
        assertEquals(List.of(0.25, 1.0), column(spec, 0, "y"));

        spec = chart("new Histogram(binCount: 2, log: true, data: [0, 1, 1])");
        assertTrue(column(spec, 0, "y2").get(0) > 0, "a log axis has no zero");

        assertEquals(2.0, column(chart("new Histogram(binCount: 1, data: [3, 3])"), 0, "y").get(0), "values all the same");
        assertEquals(0, chart("new Histogram()").getAsJsonArray("layer").size());
    }

    @Test
    void histogramOfSeveralDatasets() {
        loadProfile();
        String data = "binCount: 2, data: [[0, 2], [0, 0, 2]]";
        JsonObject spec = chart("new Histogram(displayMode: Histogram.DisplayMode.STACK, names: ['a', 'b'], " + data + ")");
        assertEquals(List.of(1.0, 1.0), column(spec, 1, "y2"));
        assertEquals(List.of(3.0, 2.0), column(spec, 1, "y"));
        assertEquals("b", spec.getAsJsonArray("layer").get(1).getAsJsonObject().getAsJsonObject("encoding")
                .getAsJsonObject("color").get("datum").getAsString());

        spec = chart("new Histogram(displayMode: Histogram.DisplayMode.SIDE_BY_SIDE, " + data + ")");
        assertEquals(List.of(0.0, 1.0), column(spec, 0, "left"));
        assertEquals(List.of(0.5, 1.5), column(spec, 1, "left"));

        spec = chart("new Histogram(" + data + ", color: [Color.RED, new Color(0, 0, 255, 51)])");
        assertEquals(List.of(2.0, 1.0), column(spec, 1, "y"));
        assertEquals("[\"rgba(255, 0, 0, 1.000)\",\"rgba(0, 0, 255, 0.200)\"]", spec.getAsJsonArray("layer").get(0).getAsJsonObject()
                .getAsJsonObject("encoding").getAsJsonObject("color").getAsJsonObject("scale").get("range").toString());
    }

    /** As tech.tablesaw.beakerx.TablesawDisplayer does it. */
    @Test
    void librariesRegisterDisplayers() {
        kernel.onStartup();
        try {
            loadProfile();
            String register = """
                    import com.twosigma.beakerx.jvm.object.OutputCell
                    import com.twosigma.beakerx.table.TableDisplay
                    jupyter.Displayers.register(Locale, new jupyter.Displayer<Locale>() {
                        Map<String, String> display(Locale value) {
                            new TableDisplay(150, 2, ['a<b', 'c'], { column, row -> "$value $column $row" as String } as TableDisplay.Element).display()
                            OutputCell.DISPLAYER_HIDDEN
                        }
                    })
                    jupyter.Displayers.register(Currency, new jupyter.Displayer<Currency>() {
                        Map<String, String> display(Currency value) { ['text/markdown': "*$value*" as String] }
                    })
                    OutputCell.HIDDEN""";
            assertNull(evaluator.eval(register));
            assertNull(evaluator.eval(register), "a cell can be run again");
            DisplayData out = kernel.evalBuilder("Locale.UK").resolveMagics().renderResults().eval();
            String html = String.valueOf(out.getData(MIMEType.TEXT_HTML));
            assertTrue(html.startsWith("<table><thead><tr><th>a&lt;b</th><th>c</th></tr></thead><tbody><tr><td>en_GB 0 0</td><td>en_GB 1 0</td></tr>"), html);
            assertTrue(html.contains("en_GB 1 99<") && html.endsWith("showing first 100 of 150 rows</em></p>"), html);
            assertEquals("en_GB", out.getData(MIMEType.TEXT_PLAIN));
            out = kernel.evalBuilder("Currency.getInstance('AUD')").resolveMagics().renderResults().eval();
            assertEquals("*AUD*", out.getData(MIMEType.TEXT_MARKDOWN));
            assertEquals("*AUD*", kernel.getRenderer().renderAs(java.util.Currency.getInstance("AUD"), "text/markdown").getData(MIMEType.TEXT_MARKDOWN));

            // ImageJ has one for every list: it shows those the kernel has nothing better for
            evaluator.eval("""
                    jupyter.Displayers.register(Iterable, new jupyter.Displayer<Iterable>() {
                        Map<String, String> display(Iterable value) { ['text/html': 'a list'] }
                    })
                    OutputCell.HIDDEN""");
            out = kernel.evalBuilder("[[a: 1]]").resolveMagics().renderResults().eval();
            assertTrue(String.valueOf(out.getData(MIMEType.TEXT_HTML)).contains("<th>a</th>"));
            out = kernel.evalBuilder("[1, 2]").resolveMagics().renderResults().eval();
            assertEquals("a list", out.getData(MIMEType.TEXT_HTML));
            assertEquals("[1, 2]", out.getData(MIMEType.TEXT_PLAIN));
        } finally {
            kernel.onShutdown(false);
        }
    }

    @Test
    void coloursAreBeakerXsAndAwts() {
        loadProfile();
        assertEquals("ok", evaluator.eval("f = { Color c -> 'ok' }\nf(Color.BLUE)"));
        chart("new Plot() << new Points(x: [1], y: [2], color: java.awt.Color.RED)");
    }

    @Test
    void timePlotDrawsLocalTimesAsTheyRead() {
        loadProfile();
        JsonObject spec = chart("""
                new TimePlot() << new Line(x: [java.time.LocalDate.of(1970, 1, 2), java.time.LocalDateTime.of(1970, 1, 3, 0, 0)], y: [1, 2])
                """);
        assertFalse(spec.has("title"));
        JsonObject layer = spec.getAsJsonArray("layer").get(0).getAsJsonObject();
        assertEquals(86_400_000L, layer.getAsJsonObject("data").getAsJsonArray("values").get(0).getAsJsonObject().get("x").getAsLong());
        JsonObject x = layer.getAsJsonObject("encoding").getAsJsonObject("x");
        assertEquals("temporal", x.get("type").getAsString());
        assertEquals("utc", x.getAsJsonObject("scale").get("type").getAsString());
    }
}
