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
import org.dflib.jjava.jupyter.kernel.BaseNotebookStatics;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.Base64;
import java.lang.reflect.Array;
import java.util.Map;
import java.util.UUID;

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

    protected Notebook() {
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

    public static String displayPng(byte[] bytes) {
        return displayMime("image/png", Base64.getEncoder().encodeToString(bytes));
    }

    public static void updateHtml(String id, String html) {
        updateMime(id, "text/html", html);
    }

    public static void updateSvg(String id, String svg) {
        republish(id, svgBundle(svg));
    }

    static DisplayData svgBundle(String svg) {
        DisplayData data = bundle("image/svg+xml", svg);
        SvgRaster.rasterize(svg).ifPresent(png -> {
            data.putData("image/png", Base64.getEncoder().encodeToString(png.bytes()));
            data.putMetaData("image/png", Map.of("width", png.width(), "height", png.height()));
        });
        return data;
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
        data.putData(VEGA_LITE_MIME, json);
        JsonObject obj = json.getAsJsonObject();
        String title = obj.has("title") && obj.get("title").isJsonPrimitive()
                ? ": " + obj.get("title").getAsString() : "";
        data.putText("<Vega-Lite chart" + title + ">");
        return data;
    }

    private static JsonElement vegaLiteJson(Object spec) {
        if (spec == null) {
            throw new IllegalArgumentException("a Vega-Lite spec is required");
        }
        if (spec instanceof JsonElement || spec instanceof Map<?, ?>) {
            return toJson(spec);
        }
        return JsonParser.parseString(spec.toString());
    }

    /** Maps, lists, arrays and scalars to JSON; GStrings and other CharSequences become strings. */
    private static JsonElement toJson(Object value) {
        if (value == null) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof JsonElement json) {
            return json;
        }
        if (value instanceof Map<?, ?> map) {
            JsonObject obj = new JsonObject();
            map.forEach((k, v) -> obj.add(String.valueOf(k), toJson(v)));
            return obj;
        }
        if (value instanceof Iterable<?> items) {
            JsonArray arr = new JsonArray();
            items.forEach(v -> arr.add(toJson(v)));
            return arr;
        }
        if (value.getClass().isArray()) {
            JsonArray arr = new JsonArray();
            for (int i = 0, n = Array.getLength(value); i < n; i++) {
                arr.add(toJson(Array.get(value, i)));
            }
            return arr;
        }
        if (value instanceof Number n) {
            return new JsonPrimitive(n);
        }
        if (value instanceof Boolean b) {
            return new JsonPrimitive(b);
        }
        return new JsonPrimitive(value.toString());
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
