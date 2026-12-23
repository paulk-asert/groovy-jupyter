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
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The xchart and jfreechart profiles show charts as pictures. Downloads the libraries, about 2 MB, if they aren't cached. */
@Tag("network")
class ChartProfilesTest {

    @TempDir
    Path dir;

    private final GroovyKernel kernel = GroovyKernel.builder().build();

    @BeforeEach
    void onlyBuiltInProfiles() {
        kernel.onStartup(); // which the profiles add their renderers to
        kernel.getEvaluator().getProfiles().searchPath().clear();
        kernel.getEvaluator().getProfiles().searchPath().add(dir);
    }

    @AfterEach
    void close() throws IOException {
        kernel.onShutdown(false);
        kernel.getEvaluator().getClassLoader().close();
    }

    private DisplayData eval(String cell) {
        return kernel.evalBuilder(cell).resolveMagics().renderResults().eval();
    }

    /** Checks that a cell shows a picture of that size, with something drawn in {@code color}, and that text. */
    private void assertPicture(String cell, int width, int height, int color, String text) throws IOException {
        DisplayData out = eval(cell);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(
                Base64.getDecoder().decode(String.valueOf(out.getData(MIMEType.IMAGE_PNG)))));
        JsonObject size = NotebookTest.wire(out).getAsJsonObject("metadata").getAsJsonObject("image/png");
        assertEquals(width + "x" + height, size.get("width").getAsInt() + "x" + size.get("height").getAsInt(), "shown at");
        assertEquals(2 * width + "x" + 2 * height, image.getWidth() + "x" + image.getHeight(), "drawn at");
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        assertTrue(java.util.Arrays.stream(pixels).filter(p -> (p & 0xffffff) == color).count() > 1000, "is the data drawn?");
        if (text != null) {
            assertEquals(text, out.getData(MIMEType.TEXT_PLAIN));
        }
    }

    @Test
    void xchart() throws IOException {
        eval("profile 'xchart'");
        assertPicture("""
                chart = new CategoryChartBuilder().width(400).height(300).title('Bars').build()
                chart.styler.seriesColors = [java.awt.Color.RED] as java.awt.Color[]
                chart.addSeries('a', ['x', 'y'], [3, 5])
                chart""", 400, 300, 0xff0000, "CategoryChart: Bars");
        assertPicture("""
                pie = new PieChartBuilder().width(300).height(200).title('Pie').build()
                pie.styler.seriesColors = [java.awt.Color.RED, java.awt.Color.BLUE] as java.awt.Color[]
                [a: 3, b: 5].each { k, v -> pie.addSeries(k, v) }
                pie""", 300, 200, 0x0000ff, "PieChart: Pie");
    }

    @Test
    void jfreechart() throws IOException {
        eval("profile 'jfreechart'");
        assertPicture("""
                data = new DefaultPieDataset()
                [a: 3, b: 5].each { k, v -> data.setValue(k, v) }
                chart = ChartFactory.createPieChart('Pie', data)
                chart.plot.setSectionPaint('b', java.awt.Color.RED)
                chart""", 600, 400, 0xff0000, "JFreeChart: Pie");
        assertPicture("chartPicture(chart, 300, 200)", 300, 200, 0xff0000, "JFreeChart: Pie");
        assertPicture("new ChartPanel(chart, false).tap { preferredSize = [500, 350] as java.awt.Dimension }", 500, 350, 0xff0000, null);
    }
}
