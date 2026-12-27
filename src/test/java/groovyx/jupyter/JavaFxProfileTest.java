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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The javafx and groovy-fx profiles: what they check before downloading, and, where asked, that they draw. */
class JavaFxProfileTest {

    @TempDir
    Path dir;

    private final GroovyKernel kernel = GroovyKernel.builder().build();
    private final GroovyEvaluator evaluator = kernel.getEvaluator();

    @BeforeEach
    void onlyBuiltInProfiles() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
    }

    @AfterEach
    void close() throws IOException {
        kernel.onShutdown(false);
        evaluator.getClassLoader().close();
    }

    private static boolean groovy7() {
        return Integer.parseInt(groovy.lang.GroovySystem.getVersion().split("\\.")[0]) >= 7;
    }

    @Test
    @EnabledForJreRange(maxVersion = 24)
    void anOlderJdkIsReportedBeforeDownloading() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'javafx'"));
        assertTrue(e.getMessage().startsWith("JavaFX 27 needs JDK 25+, but this kernel runs JDK "), e.getMessage());
    }

    @Test
    void groovy6IsReportedBeforeDownloading() {
        assumeTrue(!groovy7(), "for Groovy 6");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'groovy-fx'"));
        assertTrue(e.getMessage().startsWith("groovy-fx needs Groovy 7, but this kernel runs Groovy 6"), e.getMessage());
        assertTrue(e.getMessage().endsWith("docs/multiple-kernels.md#groovy-6-and-groovy-7"), e.getMessage());
    }

    private BufferedImage shown(String cell, int width, int height) throws IOException {
        DisplayData out = kernel.evalBuilder(cell).resolveMagics().renderResults().eval();
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(
                Base64.getDecoder().decode(String.valueOf(out.getData(MIMEType.parse("image/png"))))));
        JsonObject size = NotebookTest.wire(out).getAsJsonObject("metadata").getAsJsonObject("image/png");
        assertEquals(width + "x" + height, size.get("width").getAsInt() + "x" + size.get("height").getAsInt(), "shown at");
        assertEquals(2 * width + "x" + 2 * height, image.getWidth() + "x" + image.getHeight(), "drawn at");
        return image;
    }

    // Downloads from Maven Central, and starts JavaFX in this JVM, which works once: hence one test
    @Test
    @EnabledForJreRange(minVersion = 25)
    @EnabledIfEnvironmentVariable(named = "GROOVY_JUPYTER_JAVAFX_TESTS", matches = "true")
    void nodesShowAsPictures() throws IOException {
        kernel.onStartup(); // which the profile adds its renderers to
        evaluator.eval("profile '" + (groovy7() ? "groovy-fx" : "javafx") + "'");
        String box = "new javafx.scene.layout.VBox(style: '-fx-background-color: #ff0000', prefWidth: 40, prefHeight: 30)";
        assertEquals(0xffff0000, shown("box = " + box, 40, 30).getRGB(30, 30), "styled");
        shown("new javafx.scene.layout.StackPane(box, new javafx.scene.control.Label('Hi')).tap { setPrefSize(60, 50) }", 60, 50);
        shown("chart = plotFx(-10, 10, 'sin': { Math.sin(it) }, '1/x': { it ? 1 / it : null })", 560, 350);
        assertEquals("[401, 400]", evaluator.eval("chart.data.collect { it.data.size() }").toString(), "null has no point");
        BufferedImage window = shown("onFx { new Stage(scene: new Scene(new javafx.scene.Group("
                + "new javafx.scene.shape.Rectangle(60, 10, 50, 5)), 70, 20)) }", 70, 20);
        assertEquals("ffffffff ff000000 ffffffff", String.format("%x %x %x", window.getRGB(110, 25), window.getRGB(130, 25),
                window.getRGB(130, 35)), "all of the window, and no more");
        if (Boolean.TRUE.equals(evaluator.eval("Platform.isSupported(javafx.application.ConditionalFeature.SCENE3D)"))) { // a Mac with a GPU
            BufferedImage ball = shown("import javafx.scene.PerspectiveCamera\nimport javafx.scene.SubScene\nimport javafx.scene.shape.Sphere\n"
                    + "ball = new SubScene(new Group(new Sphere(1)), 40, 30)\n"
                    + "ball.camera = new PerspectiveCamera(true).tap { translateZ = -10 }\nball", 40, 30);
            assertTrue(ball.getRGB(0, 0) == 0xffffffff && ball.getRGB(40, 30) != 0xffffffff, "a ball in the middle");
        }
        assertEquals("x", assertThrows(IllegalStateException.class,
                () -> evaluator.eval("onFx { throw new IllegalStateException('x') }")).getMessage());
        assertThrows(IllegalArgumentException.class, () -> evaluator.eval("fxImage('text')"));
        // the box fills the pane it's in by now
        assertEquals("[120x100, 60x50, 30x25]", evaluator.eval("[fxImage(box), fxImage(box, 1), fxImage(box, 0.5)].collect { \"${it.width}x$it.height\" }").toString());
        assertEquals("70x20", evaluator.eval("fxImage(new Scene(new javafx.scene.Group(), 70, 20), 1).with { \"${width}x$height\" }").toString());
        assertThrows(IllegalArgumentException.class, () -> evaluator.eval("fxImage(box, 0)"));
        if (groovy7()) {
            shown("label = 'mine'\ndef wide() { 80 }\nfxNode { vbox(prefWidth: wide(), prefHeight: 60) { label('Hi') } }", 80, 60);
        }
    }
}
