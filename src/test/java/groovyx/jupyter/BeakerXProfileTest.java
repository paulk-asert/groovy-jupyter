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

    private void loadProfile() {
        evaluator.eval("profile 'beakerx'");
    }

    private JsonObject chart(String cell) {
        DisplayData out = kernel.evalBuilder(cell).resolveMagics().renderResults().eval();
        Object spec = out.getData(org.dflib.jjava.jupyter.kernel.display.mime.MIMEType.parse(Notebook.VEGA_LITE_MIME));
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
                + "\nthis.class.classLoader.getResource('hello.txt').text"));
        assertThrows(Exception.class, () -> evaluator.eval("%classpath add jar " + dir.resolve("none.jar").toString().replace('\\', '/')));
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
    void onlyOneProfileRewritesCells() {
        evaluator.rewriteCells(List::of);
        assertThrows(IllegalStateException.class, this::loadProfile);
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
