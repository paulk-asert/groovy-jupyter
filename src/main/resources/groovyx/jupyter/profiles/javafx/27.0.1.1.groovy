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
// JavaFX 27.0.1.1 charts and controls, shown as pictures: plotFx(-10, 10) { Math.sin(it) }, or any JavaFX node; JDK 25+
//
// JavaFX runs headless, so there's no window, and it needs no display. There's nothing to click, either:
// what shows is a picture of the node as it is when it's shown. 3D needs a GPU, which JavaFX can use
// without a display only on a Mac; elsewhere it draws in software, and leaves 3D shapes out.
if (Runtime.version().feature() < 25) {
    throw new IllegalStateException("JavaFX 27 needs JDK 25+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}
provides 'plotFx', 'displayFx', 'updateFx', 'fxImage', 'onFx'
// JavaFX reads these once, as it starts
def os = System.getProperty('os.name')
System.setProperty('glass.platform', 'headless')
System.setProperty('prism.order', os.startsWith('Mac') ? 'mtl,sw' : 'sw') // Metal if it can
// each platform has jars of its own, with its native libraries; the ones without a classifier are empty
def platform = (os.startsWith('Mac') ? 'mac' : os.startsWith('Windows') ? 'win' : 'linux') +
        (System.getProperty('os.arch') == 'aarch64' && !os.startsWith('Windows') ? '-aarch64' : '')
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *[
        [group: 'org.openjfx', module: 'javafx-base', version: '27.0.1.1'],
        [group: 'org.openjfx', module: 'javafx-graphics', version: '27.0.1.1'],
        [group: 'org.openjfx', module: 'javafx-controls', version: '27.0.1.1']
].collect { it + [classifier: platform, transitive: false] })

// %%
import javafx.application.Platform
import javafx.geometry.Rectangle2D
import javafx.scene.Group
import javafx.scene.Node
import javafx.scene.Scene
import javafx.scene.SnapshotParameters
import javafx.scene.chart.LineChart
import javafx.scene.chart.NumberAxis
import javafx.scene.chart.XYChart
import javafx.scene.image.Image
import javafx.scene.image.PixelFormat
import javafx.scene.transform.Scale
import javafx.stage.Stage
import org.dflib.jjava.jupyter.kernel.BaseKernel

import javax.imageio.ImageIO
import java.awt.image.BufferedImage
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Runs a closure on JavaFX's own thread, which showing windows and changing what they show need, and returns its result. */
def onFx(Closure work) {
    if (Platform.fxApplicationThread) {
        return work.call()
    }
    def task = new FutureTask<Object>(work as Callable)
    Platform.runLater(task)
    try {
        task.get()
    } catch (ExecutionException e) {
        throw e.cause
    }
}

/**
 * A picture of a JavaFX node, scene, window or image, e.g. as a frame for saveGif. All but images
 * are drawn at twice their size, to stay crisp on HiDPI screens, unless you give another scale.
 */
BufferedImage fxImage(shown, Number scale = 2) {
    if (!(scale > 0)) {
        throw new IllegalArgumentException("the scale should be more than 0, not $scale")
    }
    onFx {
        def image = shown
        if (shown instanceof Stage) {
            shown = shown.scene
        }
        if (shown instanceof Scene) {
            shown.snapshot(null) // lays it out
            // all of the scene, which its root might not fill, or might overflow
            def area = new Rectangle2D(0, 0, shown.width * scale, shown.height * scale)
            image = shown.root.snapshot(new SnapshotParameters(fill: shown.fill, transform: new Scale(scale, scale), viewport: area), null)
        } else if (shown instanceof Node) {
            // styles and layout need a scene. A node without one borrows this, then is free to go in another
            def group = shown.scene || shown.parent ? null : new Group(shown)
            def scene = group ? new Scene(group) : shown.scene
            try {
                scene?.root?.with { applyCss(); layout() }
                image = shown.snapshot(new SnapshotParameters(transform: new Scale(scale, scale)), null)
            } finally {
                group?.children?.clear()
            }
        }
        if (!(image instanceof Image)) {
            throw new IllegalArgumentException("not a JavaFX node, scene, window or image: $shown")
        }
        int width = image.width, height = image.height
        def pixels = new int[width * height]
        image.pixelReader.getPixels(0, 0, width, height, PixelFormat.intArgbInstance, pixels, 0, width)
        def copy = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        copy.setRGB(0, 0, width, height, pixels, 0, width)
        copy
    }
}

/** The PNG of a picture, and the size to show it at. */
private List fxPng(shown) {
    def image = fxImage(shown)
    int scale = shown instanceof Image ? 1 : 2
    def out = new ByteArrayOutputStream()
    ImageIO.write(image, 'png', out)
    [out.toByteArray(), image.width.intdiv(scale), image.height.intdiv(scale)]
}

/** Shows a JavaFX node, scene, window or image, and returns an id for updateFx. */
String displayFx(shown) {
    def (bytes, width, height) = fxPng(shown)
    displayPng(bytes, width, height)
}

/** Replaces the picture that displayFx showed, e.g. to animate it. */
void updateFx(String id, shown) {
    def (bytes, width, height) = fxPng(shown)
    updatePng(id, bytes, width, height)
}

/** A line chart of some functions, by name: plotFx(-10, 10, 'sin(x)': { Math.sin(it) }, 'cos(x)': { Math.cos(it) }). */
LineChart plotFx(Map<String, Closure> functions, Number from, Number to) {
    def chart = new LineChart(new NumberAxis(), new NumberAxis())
    chart.createSymbols = false
    chart.animated = false
    chart.setPrefSize(560, 350)
    double start = from, step = (to - from) / 400
    functions.each { name, function ->
        def points = (0..400).collect { start + it * step }.collect { x -> [x, function(x)] }
                .findAll { x, y -> y != null && Double.isFinite(y as double) }
        def line = new XYChart.Series()
        line.name = name
        line.data.addAll(points.collect { x, y -> new XYChart.Data(x, y as double) })
        chart.data.add(line)
    }
    chart
}

/** A line chart of a function: plotFx(-10, 10) { Math.sin(it) }. */
LineChart plotFx(Number from, Number to, Closure function) {
    def chart = plotFx(from, to, '': function)
    chart.legendVisible = false
    chart
}

// JavaFX warns that it's on the class path, not the module path, as everything a notebook grabs is
def logger = java.util.logging.Logger.getLogger('javafx')
def level = logger.level
logger.level = java.util.logging.Level.SEVERE
try {
    def started = new CountDownLatch(1)
    Platform.startup { started.countDown() }
    if (!started.await(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("JavaFX didn't start within 30 seconds")
    }
} finally {
    logger.level = level
}
Platform.implicitExit = false // closing a window would otherwise stop JavaFX, for good
try {
    fxImage(new javafx.scene.text.Text('Aa'))
} catch (Throwable e) { // and nothing with text in it can be drawn, even if fonts are installed later in the session
    throw new IllegalStateException('JavaFX can\'t draw text' + (System.getProperty('os.name') == 'Linux' ? '. It needs the FreeType and Pango ' +
            'libraries, and a font: on Debian and Ubuntu, install libpangoft2-1.0-0, then restart the kernel' : ''), e)
}

def renderer = BaseKernel.notebookKernel().renderer
[Node, Scene, Stage, Image].each { type ->
    renderer.createRegistration(type).preferring('image/png').register { shown, context ->
        def (bytes, width, height) = fxPng(shown)
        def out = context.outputContainer
        out.putData('image/png', bytes.encodeBase64().toString())
        out.putMetaData('image/png', [width: width, height: height])
        out.putText(shown.toString())
    }
}

"JavaFX ${System.getProperty('javafx.runtime.version')}: charts and controls show as pictures, e.g. plotFx(-10, 10) { Math.sin(it) }"
