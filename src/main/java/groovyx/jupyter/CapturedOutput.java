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
import org.dflib.jjava.jupyter.kernel.display.DisplayData;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Collects what some code prints, displays and returns, as a list of notebook
 * outputs, for showing somewhere other than below the running cell (a widget, say).
 */
final class CapturedOutput {

    private static final Gson GSON = new Gson();

    private final GroovyKernel kernel;
    private final List<Map<String, Object>> outputs = new ArrayList<>();
    private final List<String> displayIds = new ArrayList<>();
    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    CapturedOutput(GroovyKernel kernel) {
        this.kernel = kernel;
    }

    List<Map<String, Object>> of(Callable<?> body) {
        PrintStream out = System.out;
        PrintStream capture = new PrintStream(printed, true, StandardCharsets.UTF_8);
        System.setOut(capture);
        try {
            Object result = body.call();
            // display... helpers return the id of what they displayed, which isn't for showing
            if (result != null && !displayIds.contains(result.toString())) {
                add(kernel.getRenderer().render(result instanceof CharSequence ? result.toString() : result));
            }
        } catch (Throwable e) {
            addPrinted();
            outputs.add(Map.of("output_type", "error", "ename", e.getClass().getSimpleName(),
                    "evalue", String.valueOf(e.getMessage()), "traceback", kernel.formatError(e)));
        } finally {
            System.setOut(out);
        }
        addPrinted();
        return outputs;
    }

    void add(DisplayData data) {
        addPrinted();
        if (data.hasDisplayId()) {
            displayIds.add(data.getDisplayId());
        }
        Map<?, ?> bundle = GSON.fromJson(GSON.toJson(data), Map.class);
        outputs.add(Map.of("output_type", "display_data", "data", bundle.get("data"), "metadata", bundle.get("metadata")));
    }

    private void addPrinted() {
        if (printed.size() > 0) {
            outputs.add(Map.of("output_type", "stream", "name", "stdout", "text", printed.toString(StandardCharsets.UTF_8)));
            printed.reset();
        }
    }
}
