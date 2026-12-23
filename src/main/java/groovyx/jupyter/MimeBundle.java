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
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What to show as a plain map, {@code ['image/png': bytes, 'text/plain': 'a clown']}, so that code
 * which makes one needs no Jupyter library.
 */
final class MimeBundle {

    // only the types a notebook might show, or a map of measurements in km/h would do
    private static final Pattern MIME = Pattern.compile("(?:application|audio|image|text|video)/[\\w.+-]+");

    private MimeBundle() {
    }

    /** Whether {@code value} is a map with nothing but MIME types for keys. */
    static boolean isOne(Object value) {
        return value instanceof Map<?, ?> map && !map.isEmpty()
                && map.keySet().stream().allMatch(key -> key instanceof CharSequence && MIME.matcher((CharSequence) key).matches());
    }

    /** The bundle as display data. It gets the plain text of {@code value}, which it shows, unless it has its own. */
    static DisplayData of(Map<?, ?> bundle, Object value) {
        DisplayData data = new DisplayData();
        bundle.forEach((type, content) -> {
            if (content != null) {
                String mime = type.toString();
                data.putData(mime, content(mime, content));
            }
        });
        if (!data.hasDataForType(MIMEType.TEXT_PLAIN)) {
            data.putText(String.valueOf(value));
        }
        return data;
    }

    /** Whether there's nothing but plain text in {@code data}, which has no way to list what it has. */
    static boolean isOnlyText(DisplayData data) {
        if (data.hasDataForType(MIMEType.TEXT_HTML) || data.hasDataForType(MIMEType.IMAGE_PNG)) {
            return false; // the usual cases, sooner
        }
        JsonElement contents = new Gson().toJsonTree(data).getAsJsonObject().get("data");
        return contents instanceof JsonObject types && types.keySet().equals(Set.of("text/plain"));
    }

    private static Object content(String mime, Object content) {
        boolean json = mime.equals("application/json") || mime.endsWith("+json");
        if (content instanceof byte[] bytes) {
            boolean text = json || mime.startsWith("text/") || mime.endsWith("+xml") || mime.endsWith("/javascript") || mime.endsWith("/xml");
            if (!text) {
                return Base64.getEncoder().encodeToString(bytes);
            }
            content = new String(bytes, StandardCharsets.UTF_8);
        }
        if (!json) {
            return content.toString();
        }
        // sent as JSON itself, not as a string of it
        try {
            JsonElement parsed = content instanceof CharSequence ? JsonParser.parseString(content.toString()) : Json.of(content);
            return parsed instanceof JsonObject object ? new Notebook.VegaLiteSpec(object) : parsed; // which keeps its nulls
        } catch (JsonParseException e) {
            return content.toString();
        }
    }
}
