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

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotebookTest {

    private final GroovyKernel kernel = GroovyKernel.builder().build();

    /** The bundle as sent to the frontend: like jjava's message writer, a plain {@code Gson} (which omits nulls). */
    static JsonObject wire(DisplayData data) {
        return JsonParser.parseString(new Gson().toJson(data)).getAsJsonObject();
    }

    private static JsonObject spec(DisplayData data) {
        JsonElement json = wire(data).getAsJsonObject("data").get(Notebook.VEGA_LITE_MIME);
        assertInstanceOf(JsonObject.class, json); // an object on the wire, not a JSON string
        return json.getAsJsonObject();
    }

    @Test
    void vegaLiteSpecFromJsonString() {
        DisplayData data = Notebook.vegaLiteBundle("{\"mark\":\"point\",\"title\":\"Iris\"}");
        assertEquals("point", spec(data).get("mark").getAsString());
        assertEquals("<Vega-Lite chart: Iris>", data.getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void vegaLiteSpecFromGroovyMapWithGStrings() {
        Object map = kernel.evalBuilder(
                "def f = 'petal'; [mark: 'point', encoding: [x: [field: \"${f}Length\", type: 'quantitative']],"
                        + " data: [values: [[a: 1, b: 2.5d], [a: 2, b: null]]]]").resolveMagics().eval();
        JsonObject spec = spec(Notebook.vegaLiteBundle(map));
        assertEquals("petalLength", spec.getAsJsonObject("encoding").getAsJsonObject("x").get("field").getAsString());
        assertEquals(2.5d, spec.getAsJsonObject("data").getAsJsonArray("values").get(0).getAsJsonObject().get("b").getAsDouble());
        assertEquals("<Vega-Lite chart>", Notebook.vegaLiteBundle(map).getData(MIMEType.TEXT_PLAIN));
    }

    @Test
    void vegaLiteSpecKeepsNulls() { // e.g. "legend: null" hides a legend, which omitting it doesn't
        Object map = kernel.evalBuilder("[encoding: [color: [field: 'a', legend: null]], data: [values: [null, [a: null]]]]")
                .resolveMagics().eval();
        for (Object source : new Object[]{map, "{'encoding':{'color':{'field':'a','legend':null}},'data':{'values':[null,{'a':null}]}}"}) {
            JsonObject spec = spec(Notebook.vegaLiteBundle(source));
            assertEquals(JsonNull.INSTANCE, spec.getAsJsonObject("encoding").getAsJsonObject("color").get("legend"));
            assertEquals(JsonNull.INSTANCE, spec.getAsJsonObject("data").getAsJsonArray("values").get(0));
            assertEquals(JsonNull.INSTANCE, spec.getAsJsonObject("data").getAsJsonArray("values").get(1).getAsJsonObject().get("a"));
        }
    }

    @Test
    void vegaLiteSpecFromObjectWhoseToStringIsJson() {
        Object specObject = new Object() {
            @Override
            public String toString() {
                return "{\"mark\":\"bar\"}";
            }
        };
        assertEquals("bar", spec(Notebook.vegaLiteBundle(specObject)).get("mark").getAsString());
    }

    @Test
    void svgBundleCarriesAPngFallback() throws Exception {
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' width='60' height='40'>"
                + "<rect width='60' height='40' fill='#ff0000'/><text x='5' y='20'>hi</text></svg>";
        DisplayData data = Notebook.svgBundle(svg);
        assertEquals(svg, data.getData(MIMEType.parse("image/svg+xml")));
        byte[] png = java.util.Base64.getDecoder().decode((String) data.getData(MIMEType.parse("image/png")));
        java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        assertEquals(60 * SvgRaster.SCALE, image.getWidth());
        assertEquals(40 * SvgRaster.SCALE, image.getHeight());
        assertEquals(0xFFFF0000, image.getRGB(image.getWidth() - 2, image.getHeight() - 2)); // the red rect was painted
    }

    @Test
    void unparseableSvgFallsBackToSvgOnly() {
        DisplayData data = Notebook.svgBundle("not svg at all");
        assertTrue(data.hasDataForType(MIMEType.parse("image/svg+xml")));
        assertFalse(data.hasDataForType(MIMEType.parse("image/png")));
    }

    @Test
    void svgWithThousandsOfElementsStillGetsAPng() { // a scatter plot, say: jsvg's own limit is 2000
        StringBuilder svg = new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='100' height='100'>");
        for (int i = 0; i < 5000; i++) {
            svg.append("<circle cx='").append(i % 100).append("' cy='").append(i / 50).append("' r='1'/>");
        }
        assertTrue(SvgRaster.rasterize(svg.append("</svg>").toString()).isPresent());
    }

    @Test
    void svgThatMultipliesUseCopiesIsStillRefused() {
        // each level draws the one below 10 times: 10^7 circles from a few hundred bytes
        StringBuilder svg = new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink'"
                + " width='10' height='10'><defs><circle id='l0' r='1'/>");
        for (int level = 1; level <= 7; level++) {
            svg.append("<g id='l").append(level).append("'>");
            for (int i = 0; i < 10; i++) {
                svg.append("<use xlink:href='#l").append(level - 1).append("'/>");
            }
            svg.append("</g>");
        }
        svg.append("</defs><use xlink:href='#l7'/></svg>");
        java.util.List<java.util.logging.LogRecord> logged = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) { logged.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        java.util.logging.Logger jsvg = SvgRaster.JSVG_LOGGER;
        jsvg.addHandler(handler);
        try {
            long start = System.nanoTime();
            assertFalse(SvgRaster.rasterize(svg.toString()).isPresent());
            assertTrue(System.nanoTime() - start < 10_000_000_000L, "refused without drawing it");
            assertEquals(java.util.List.of(), logged, "and without a stack trace in the cell's output");
        } finally {
            jsvg.removeHandler(handler);
        }
    }

    @Test
    void svgRasterNeverLoadsExternalResources(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path secret = dir.resolve("secret.png");
        java.awt.image.BufferedImage blue = new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = blue.createGraphics();
        g.setColor(java.awt.Color.BLUE);
        g.fillRect(0, 0, 10, 10);
        g.dispose();
        javax.imageio.ImageIO.write(blue, "png", secret.toFile());
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' width='10' height='10'>"
                + "<image width='10' height='10' xlink:href='" + secret.toUri() + "'/></svg>";
        byte[] png = SvgRaster.rasterize(svg).orElseThrow().bytes();
        java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        assertEquals(0, image.getRGB(5, 5) >>> 24, "external image must not be drawn"); // still transparent
    }

    @Test
    void pngIsNotDuplicatedAsText() {
        byte[] png = {1, 2, 3};
        DisplayData data = Notebook.pngBundle(png);
        assertEquals("AQID", data.getData(MIMEType.parse("image/png")));
        assertEquals("<PNG image>", data.getData(MIMEType.TEXT_PLAIN));
        assertFalse(wire(data).getAsJsonObject("metadata").has("image/png"));
    }

    @Test
    void pngDisplaySize() {
        DisplayData data = Notebook.pngBundle(new byte[]{1, 2, 3}, 600, 380);
        assertEquals("AQID", data.getData(MIMEType.parse("image/png")));
        JsonObject size = wire(data).getAsJsonObject("metadata").getAsJsonObject("image/png");
        assertEquals(600, size.get("width").getAsInt());
        assertEquals(380, size.get("height").getAsInt());
    }

    @Test
    void vegaLiteSpecMustBeAnObject() {
        assertThrows(IllegalArgumentException.class, () -> Notebook.vegaLiteBundle("[1, 2]"));
        assertThrows(IllegalArgumentException.class, () -> Notebook.vegaLiteBundle(null));
    }

    private static final String BLUE_SVG = "<svg xmlns='http://www.w3.org/2000/svg' width='30' height='20'>"
            + "<rect width='30' height='20' fill='#0000ff'/></svg>";

    private static BufferedImage image(int width, int height, int type) {
        return new BufferedImage(width, height, type);
    }

    /** What a GIF holds: its frames, how long each shows in hundredths of a second, and whether it repeats forever. */
    private record Gif(List<BufferedImage> frames, List<Integer> delays, boolean forever) {
        static Gif read(Path file) throws Exception {
            ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
            try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
                reader.setInput(in);
                List<BufferedImage> frames = new ArrayList<>();
                List<Integer> delays = new ArrayList<>();
                boolean forever = false;
                for (int i = 0; i < reader.getNumImages(true); i++) {
                    frames.add(reader.read(i));
                    var root = (IIOMetadataNode) reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                    var control = (IIOMetadataNode) root.getElementsByTagName("GraphicControlExtension").item(0);
                    delays.add(Integer.parseInt(control.getAttribute("delayTime")));
                    var applications = root.getElementsByTagName("ApplicationExtension");
                    if (i == 0 && applications.getLength() == 1) {
                        var netscape = (IIOMetadataNode) applications.item(0);
                        byte[] loop = (byte[]) netscape.getUserObject();
                        forever = "NETSCAPE".equals(netscape.getAttribute("applicationID")) && loop[1] == 0 && loop[2] == 0;
                    }
                }
                return new Gif(frames, delays, forever);
            } finally {
                reader.dispose();
            }
        }
    }

    @Test
    void saveGifTakesImagesPngsAndSvgs(@TempDir Path dir) throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image(30, 20, BufferedImage.TYPE_INT_ARGB), "png", png); // see-through
        Path file = dir.resolve("not/there/yet.gif");
        assertEquals(file, Notebook.saveGif(file, List.of(image(30, 20, BufferedImage.TYPE_INT_RGB), png.toByteArray(), BLUE_SVG), 120));

        Gif gif = Gif.read(file);
        assertTrue(gif.forever());
        assertEquals(List.of(12, 12, 12), gif.delays());
        assertEquals(List.of(0xFF000000, 0xFFFFFFFF, 0xFF0000FF), gif.frames().stream().map(f -> f.getRGB(15, 10)).toList());
        assertEquals(30, gif.frames().get(2).getWidth());
    }

    /** Its frames are done side by side, but jsvg can't meet several new fonts at once. */
    @Test
    void anSvgWithBothKindsOfQuoteLosesItsApostrophes() {
        String same = "<svg width='4'><text>it's</text></svg>";
        assertEquals(same, SvgRaster.withoutApostrophes(same)); // GitHub shows these as they are
        assertEquals("<svg a=\"it&#39;s\" b=\"say &quot;$1&quot; > \\\"><!-- it's --><text>it&#39;s</text><style><![CDATA[a'b]]></style></svg>",
                SvgRaster.withoutApostrophes("<svg a=\"it's\" b='say \"$1\" > \\'><!-- it's --><text>it's</text><style><![CDATA[a'b]]></style></svg>"));
        String big = "<svg w=\"1\">" + "<path d='M0 0' s=\"x\"/>it's".repeat(200_000) + "</svg>";
        assertFalse(SvgRaster.withoutApostrophes(big).contains("'"));
        String wide = "<svg " + "a='1' b=\"2\" ".repeat(100_000) + "/>";
        assertFalse(SvgRaster.withoutApostrophes(wide).contains("'"));
        String broken = "<svg a=\"1\"><text>it's <b";
        assertEquals("<svg a=\"1\"><text>it&#39;s <b", SvgRaster.withoutApostrophes(broken));
    }

    @Test
    void saveGifTakesManySvgsWithText(@TempDir Path dir) throws Exception {
        List<String> frames = IntStream.range(0, 200).mapToObj(i -> "<svg xmlns='http://www.w3.org/2000/svg' width='30' height='20'>"
                + "<text x='1' y='15' font-size='" + (8 + i / 10.0) + "'>" + i + "</text></svg>").toList();
        assertEquals(200, Gif.read(Notebook.saveGif(dir.resolve("text.gif"), frames, 50)).frames().size());
    }

    @Test
    void saveGifFromACellWithATimeForEachFrame(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("cell.gif");
        Object saved = kernel.evalBuilder("def size = 30\n"
                + "def frames = ['red', 'blue', 'green'].collect { \"<svg xmlns='http://www.w3.org/2000/svg' width='$size' height='20'>"
                + "<rect width='30' height='20' fill='$it'/></svg>\" }\n"
                + "saveGif(new File('" + file.toString().replace("\\", "/") + "'), frames) { it == frames.size() - 1 ? 3000 : it }")
                .resolveMagics().eval();
        assertEquals(file, saved);
        assertEquals(List.of(2, 2, 300), Gif.read(file).delays()); // browsers slow down anything quicker than 2
    }

    @Test
    void saveGifKeepsManyFramesInOrderEvenIfDrawnOnOneImage(@TempDir Path dir) throws Exception {
        BufferedImage canvas = image(40, 30, BufferedImage.TYPE_INT_RGB);
        Iterable<BufferedImage> frames = () -> IntStream.range(0, 100).mapToObj(i -> {
            for (int x = 0; x < 40; x++) {
                for (int y = 0; y < 30; y++) {
                    canvas.setRGB(x, y, x < 20 ? i * 2 : (i % 7) * 0x200000 + x * 0x500);
                }
            }
            return canvas;
        }).iterator();
        Gif gif = Gif.read(Notebook.saveGif(dir.resolve("many.gif"), frames, 50));
        assertTrue(gif.forever());
        assertEquals(100, gif.frames().size());
        for (int i = 0; i < 100; i++) {
            assertEquals(0xFF000000 | i * 2, gif.frames().get(i).getRGB(5, 5));
            assertEquals(0xFF000000 | (i % 7) * 0x200000 + 30 * 0x500, gif.frames().get(i).getRGB(30, 5));
        }
    }

    @Test
    void saveGifLeavesTheFileAloneWhenAFrameIsWrong(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("old.gif"), "old");
        BufferedImage frame = image(30, 20, BufferedImage.TYPE_INT_RGB);
        for (List<?> frames : List.of(List.of(), List.of(frame, "no svg"), List.of(frame, 42), List.of(frame, new byte[]{1, 2}),
                List.of(frame, image(31, 20, BufferedImage.TYPE_INT_RGB)))) {
            assertThrows(IllegalArgumentException.class, () -> Notebook.saveGif(file.toString(), frames, 100));
            assertEquals("old", Files.readString(file));
        }
    }
}
