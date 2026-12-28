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
import org.dflib.jjava.jupyter.kernel.BaseKernel;
import org.dflib.jjava.jupyter.kernel.BaseNotebookStatics;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntUnaryOperator;

/**
 * Cell-facing helpers, statically star-imported into every cell. Inherits the
 * base statics ({@code display(o)} returning a display id, {@code updateDisplay(id, o)},
 * {@code render(o)}, {@code eval(src)}, {@code printf}) and adds direct mime
 * emitters. Display ids allow in-place updates — the primitive behind streaming
 * output, progress reporting and live chart refresh:
 *
 * <pre>{@code
 * id = display('working...')
 * // ... later ...
 * updateDisplay(id, 'done')
 * }</pre>
 */
public class Notebook extends BaseNotebookStatics {

    /**
     * End a cell with {@code HIDDEN} to suppress its output — the
     * self-documenting equivalent of ending with {@code null} (a null result
     * publishes nothing), and the successor to BeakerX's {@code OutputCell.HIDDEN}.
     */
    public static final Object HIDDEN = null;

    private static final String PNG_MIME = "image/png";

    protected Notebook() {
    }

    /**
     * Load one or more profiles (see {@link Profiles}): {@code profile 'spark'} for the
     * newest, {@code profile 'spark:4.3'} for the newest 4.3.x. Put it in a cell of its
     * own, as a profile's imports reach only later cells.
     */
    public static Object profile(String... names) {
        return sessionProfiles().load(names);
    }

    /**
     * Load profiles at given versions: {@code profile spark: '4.3', matrix: '2.6'}.
     * Any names given as well load first ({@code profile 'smile', spark: '4.3'}).
     */
    public static Object profile(Map<String, ?> versions, String... names) {
        return sessionProfiles().load(versions, names);
    }

    /** The profiles {@code profile} can load, as a table. */
    public static java.util.List<Map<String, Object>> profiles() {
        return sessionProfiles().available();
    }

    /**
     * Change a profile's settings: {@code profileSettings 'jitnn-gpu', driver: 'opencl'}. Most can only be changed before loading the
     * profile, and some, such as Spark's {@code progress}, at any time: the table says which. A setting that's left out stays as it was, and null puts its default back. A misspelt name or a wrong value is an error, and changes nothing.
     *
     * @return all the profile's settings, as a table
     */
    public static Object profileSettings(Map<String, ?> settings, String profile) {
        return sessionProfiles().settings(profile, settings);
    }

    /** A profile's settings, as a table, whether or not it's loaded. */
    public static Object profileSettings(String profile) {
        return sessionProfiles().settings(profile, Map.of());
    }

    /** The settings of the profiles loaded, or set ahead of loading, as a table. */
    public static Object profileSettings() {
        return sessionProfiles().settings();
    }

    /**
     * The imports later cells get, as a table. A cell's import replaces an earlier
     * one of the same name; a profile's import never replaces one the session has.
     */
    public static java.util.List<Map<String, Object>> imports() {
        GroovyEvaluator evaluator = GroovyEvaluator.current();
        if (evaluator == null) {
            throw new IllegalStateException("imports() lists a session's imports from within a cell");
        }
        return evaluator.importsTable();
    }

    /**
     * How tables and arrays show from now on: {@code displaySettings rows: 20, decimals: 2}.
     * A setting that's left out stays as it was, and null puts its default back.
     * <ul>
     *   <li>{@code rows}: how many rows a table shows, or lines of parsed XML, 100 by default, or 0 for all of them</li>
     *   <li>{@code decimals}: how many decimal places floating-point and decimal numbers are
     *       rounded to, from 0 to 20; by default they show as they are</li>
     * </ul>
     *
     * @return all the settings
     */
    public static Map<String, Object> displaySettings(Map<String, ?> settings) {
        return GroovyDisplays.settings(settings);
    }

    /** The settings {@link #displaySettings(Map)} changes. */
    public static Map<String, Object> displaySettings() {
        return GroovyDisplays.settings(Map.of());
    }

    /**
     * Maths written in LaTeX, to end a cell with, {@code display}, or return from an output transform:
     * {@code latex('\\frac{1}{2}')}. The {@code $} signs around it are optional.
     */
    public static DisplayData latex(CharSequence math) {
        String source = math.toString().strip();
        DisplayData data = new DisplayData(source);
        // as IPython does: large, like $$, but on the left, like other output
        data.putLatex(source.startsWith("$") ? source : "$\\displaystyle " + source + "$");
        return data;
    }

    private static Profiles sessionProfiles() {
        GroovyEvaluator evaluator = GroovyEvaluator.current();
        if (evaluator == null) {
            throw new IllegalStateException("profiles load from within a cell");
        }
        return evaluator.getProfiles();
    }

    /**
     * Run another notebook's code cells in this session, e.g. one with setup shared by
     * several: {@code runNotebook 'setup.ipynb'}. Its variables, methods, classes and imports
     * carry over, and what it displays shows below this cell. A relative path starts from
     * the kernel's directory, usually this notebook's. Put it in a cell of its own, as the
     * imports reach only later cells.
     *
     * @return the value of its last code cell
     */
    public static Object runNotebook(String path) {
        GroovyEvaluator evaluator = GroovyEvaluator.current();
        if (evaluator == null) {
            throw new IllegalStateException("runNotebook runs a notebook from within a cell");
        }
        return evaluator.getNotebookRunner().run(java.nio.file.Path.of(path));
    }

    /** Call {@code body} with 0 up to {@code total - 1}, showing a progress bar: {@code progress(100) { i -> ... }}. */
    public static void progress(int total, Closure<?> body) {
        progress(total, null, body);
    }

    /** As {@link #progress(int, Closure)}, with a label before the bar. */
    public static void progress(int total, String label, Closure<?> body) {
        ProgressBar bar = new ProgressBar(label, total);
        for (int i = 0; i < total; i++) {
            body.call((Object) i);
            bar.done(i + 1);
        }
    }

    /** Call {@code body} with each of {@code items}, showing a progress bar: {@code progress(files) { file -> ... }}. */
    public static void progress(Iterable<?> items, Closure<?> body) {
        progress(items, null, body);
    }

    /** As {@link #progress(Iterable, Closure)}, with a label before the bar. */
    public static void progress(Iterable<?> items, String label, Closure<?> body) {
        ProgressBar bar = new ProgressBar(label, items instanceof Collection<?> known ? known.size() : -1);
        int count = 0;
        for (Object item : items) {
            body.call(item);
            bar.done(++count);
        }
        if (!(items instanceof Collection<?>)) {
            bar.finish(count);
        }
    }

    public static String displayHtml(String html) {
        return displayMime("text/html", html);
    }

    /**
     * Display an SVG image. The bundle also carries a PNG rendering, so the image
     * still shows in an untrusted notebook (JupyterLab won't render SVG from one).
     */
    public static String displaySvg(String svg) {
        return publish(svgBundle(svg));
    }

    public static String displayMarkdown(String markdown) {
        return displayMime("text/markdown", markdown);
    }

    /** Display a PNG image at its natural size. */
    public static String displayPng(byte[] bytes) {
        return publish(pngBundle(bytes));
    }

    /**
     * Display a PNG image at {@code width} x {@code height}, e.g. at half the size
     * it was rendered so that it stays crisp on HiDPI screens.
     */
    public static String displayPng(byte[] bytes, int width, int height) {
        return publish(pngBundle(bytes, width, height));
    }

    /** Replace the PNG image shown by an earlier {@code displayPng}, e.g. to animate it. */
    public static void updatePng(String id, byte[] bytes) {
        republish(id, pngBundle(bytes));
    }

    /** As {@link #updatePng(String, byte[])}, shown at {@code width} x {@code height}. */
    public static void updatePng(String id, byte[] bytes, int width, int height) {
        republish(id, pngBundle(bytes, width, height));
    }

    /**
     * Save pictures as an animated GIF, which repeats forever and plays where a notebook's
     * live output doesn't, such as on GitHub: {@code saveGif('sweep.gif', frames, 200)}, then
     * {@code ![What it shows](sweep.gif)} in a Markdown cell.
     *
     * @param file a path, as a string, {@code Path} or {@code File}; its folder is created if need be
     * @param frames all the same size, each a {@code BufferedImage}, a PNG's bytes, or an SVG string
     * @param millis how long to show each frame, in milliseconds
     * @return the file's path
     */
    public static Path saveGif(Object file, Iterable<?> frames, int millis) {
        return writeGif(file, frames, i -> millis);
    }

    /**
     * As {@link #saveGif(Object, Iterable, int)}, with a closure giving the milliseconds for each
     * frame's index, e.g. to hold the last: {@code saveGif('sweep.gif', frames) { it == frames.size() - 1 ? 3000 : 200 }}.
     */
    public static Path saveGif(Object file, Iterable<?> frames, Closure<?> millis) {
        return writeGif(file, frames, i -> ((Number) millis.call((Object) i)).intValue());
    }

    private static Path writeGif(Object file, Iterable<?> frames, IntUnaryOperator millis) {
        Path path = file instanceof Path p ? p : file instanceof File f ? f.toPath() : Path.of(file.toString());
        try {
            byte[] gif = AnimatedGif.encode(frames, millis); // first, so that a bad frame leaves an existing file alone
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            return Files.write(path, gif);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("couldn't save " + path, e);
        }
    }

    public static void updateHtml(String id, String html) {
        updateMime(id, "text/html", html);
    }

    public static void updateSvg(String id, String svg) {
        republish(id, svgBundle(svg));
    }

    static DisplayData svgBundle(String svg) {
        DisplayData data = bundle("image/svg+xml", SvgRaster.withoutApostrophes(svg));
        putPngCopy(data, svg);
        return data;
    }

    /** Add a PNG rendering of {@code svg}, if it can be rendered. */
    static void putPngCopy(DisplayData data, String svg) {
        SvgRaster.rasterize(svg).ifPresent(png -> {
            putPng(data, png.bytes());
            putPngSize(data, png.width(), png.height());
        });
    }

    static DisplayData pngBundle(byte[] bytes) {
        DisplayData data = new DisplayData();
        putPng(data, bytes);
        data.putText("<PNG image>"); // not the base64, which would only be saved twice
        return data;
    }

    static DisplayData pngBundle(byte[] bytes, int width, int height) {
        DisplayData data = pngBundle(bytes);
        putPngSize(data, width, height);
        return data;
    }

    private static void putPng(DisplayData data, byte[] bytes) {
        data.putData(PNG_MIME, Base64.getEncoder().encodeToString(bytes));
    }

    private static void putPngSize(DisplayData data, int width, int height) {
        data.putMetaData(PNG_MIME, Map.of("width", width, "height", height));
    }

    public static void updateMarkdown(String id, String markdown) {
        updateMime(id, "text/markdown", markdown);
    }

    /** The Vega-Lite mime type JupyterLab 4 renders natively (it registers v3-v5, not v6). */
    static final String VEGA_LITE_MIME = "application/vnd.vegalite.v5+json";

    /**
     * Display a Vega-Lite chart. {@code spec} may be a JSON string, a {@code Map}
     * (e.g. a Groovy map literal), or any object whose {@code toString()} is the
     * spec's JSON, such as a Jackson {@code ObjectNode} or Smile's
     * {@code smile.plot.vega.VegaLite}.
     */
    public static String displayVegaLite(Object spec) {
        return publish(vegaLiteBundle(spec));
    }

    public static void updateVegaLite(String id, Object spec) {
        republish(id, vegaLiteBundle(spec));
    }

    static DisplayData vegaLiteBundle(Object spec) {
        JsonElement json = vegaLiteJson(spec);
        if (!json.isJsonObject()) {
            throw new IllegalArgumentException("a Vega-Lite spec must be a JSON object, got: " + json);
        }
        DisplayData data = new DisplayData();
        JsonObject obj = json.getAsJsonObject();
        data.putData(VEGA_LITE_MIME, new VegaLiteSpec(obj));
        String title = obj.has("title") && obj.get("title").isJsonPrimitive()
                ? ": " + obj.get("title").getAsString() : "";
        data.putText("<Vega-Lite chart" + title + ">");
        return data;
    }

    /**
     * A spec to be sent with its nulls, which are significant in Vega-Lite
     * ({@code legend: null} hides a legend) but which jjava's message writer omits.
     */
    @JsonAdapter(VegaLiteSpec.Adapter.class)
    record VegaLiteSpec(JsonObject json) {

        static final class Adapter extends TypeAdapter<VegaLiteSpec> {

            private static final Gson WITH_NULLS = new GsonBuilder().serializeNulls().create();

            @Override
            public void write(JsonWriter out, VegaLiteSpec spec) {
                WITH_NULLS.toJson(spec.json(), out); // leaves the writer's own settings as they were
            }

            @Override
            public VegaLiteSpec read(JsonReader in) {
                throw new UnsupportedOperationException("display data is only ever written");
            }
        }
    }

    private static JsonElement vegaLiteJson(Object spec) {
        if (spec == null) {
            throw new IllegalArgumentException("a Vega-Lite spec is required");
        }
        if (spec instanceof JsonElement || spec instanceof Map<?, ?>) {
            return Json.of(spec);
        }
        return JsonParser.parseString(spec.toString());
    }

    private static String displayMime(String mime, Object content) {
        return publish(bundle(mime, content));
    }

    private static void updateMime(String id, String mime, Object content) {
        republish(id, bundle(mime, content));
    }

    private static String publish(DisplayData data) {
        data.setDisplayId(UUID.randomUUID().toString());
        BaseKernel.notebookKernel().display(data);
        return data.getDisplayId();
    }

    private static void republish(String id, DisplayData data) {
        BaseKernel.notebookKernel().getIO().display.updateDisplay(id, data);
    }

    private static DisplayData bundle(String mime, Object content) {
        DisplayData data = new DisplayData();
        data.putData(mime, content);
        data.putText(String.valueOf(content));
        return data;
    }
}
