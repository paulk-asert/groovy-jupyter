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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Runs another notebook's code cells in the session: see {@link Notebook#runNotebook}. */
final class NotebookRunner {

    private final GroovyEvaluator evaluator;
    private final Set<Path> running = new LinkedHashSet<>();

    NotebookRunner(GroovyEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    /** Runs the cells in order and returns the last one's value. */
    Object run(Path file) {
        Path path = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("no notebook " + path);
        }
        if (!running.add(path)) {
            throw new IllegalStateException("notebook " + path.getFileName() + " runs itself (via " + running + ")");
        }
        try {
            String name = path.getFileName().toString().replaceFirst("\\.ipynb$", "").replaceAll("[^A-Za-z0-9_]", "_");
            List<String> cells = codeCells(Files.readString(path), path.getFileName().toString());
            Object result = null;
            for (int i = 0; i < cells.size(); i++) {
                result = evaluator.evalCell(cells.get(i), "Notebook_" + name + "_" + (i + 1));
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            running.remove(path);
        }
    }

    /** The sources of the notebook's code cells that have any code. */
    static List<String> codeCells(String json, String name) {
        JsonObject notebook = JsonParser.parseString(json).getAsJsonObject();
        String language = language(notebook);
        if (language != null && !language.equalsIgnoreCase("groovy")) {
            throw new IllegalArgumentException(name + " is a " + language + " notebook, not a Groovy one");
        }
        JsonArray cells = notebook.getAsJsonArray("cells");
        if (cells == null) {
            throw new IllegalArgumentException(name + " has no cells: is it a notebook in Jupyter's current format (nbformat 4)?");
        }
        List<String> sources = new ArrayList<>();
        for (JsonElement element : cells) {
            JsonObject cell = element.getAsJsonObject();
            if (!"code".equals(cell.get("cell_type").getAsString())) {
                continue;
            }
            JsonElement source = cell.get("source"); // a string, or a list of lines that keep their line ends
            StringBuilder text = new StringBuilder();
            if (source.isJsonArray()) {
                source.getAsJsonArray().forEach(line -> text.append(line.getAsString()));
            } else {
                text.append(source.getAsString());
            }
            if (!text.toString().isBlank()) {
                sources.add(text.toString());
            }
        }
        return sources;
    }

    private static String language(JsonObject notebook) {
        JsonObject metadata = notebook.getAsJsonObject("metadata");
        for (String[] place : new String[][]{{"kernelspec", "language"}, {"language_info", "name"}}) {
            JsonElement holder = metadata == null ? null : metadata.get(place[0]);
            if (holder != null && holder.isJsonObject() && holder.getAsJsonObject().has(place[1])) {
                return holder.getAsJsonObject().get(place[1]).getAsString();
            }
        }
        return null;
    }
}
