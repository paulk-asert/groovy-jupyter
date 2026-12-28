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
import com.google.gson.JsonObject;
import org.dflib.jjava.jupyter.channels.ReplyEnvironment;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.Renderer;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.MessageType;

import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers JupyterLab's debugger, which is what its Variables panel belongs to. So far that's all there is: no
 * breakpoints, and nothing changes about how cells run.
 * <p>
 * JupyterLab has the debugger's button only for a kernel whose {@code kernel.json} says {@code "debugger": true}, and asks for
 * {@code debugInfo} as soon as a notebook opens. While it's on, it lists the variables again after each cell.
 */
final class DebugMessages {

    /** jjava-jupyter doesn't have these messages. To be dropped once it does. */
    static final MessageType<JsonObject> REQUEST = type("debug_request", JsonObject.class);
    @SuppressWarnings("rawtypes")
    static final MessageType<Map> REPLY = type("debug_reply", Map.class);

    private static final long LIST_MILLIS = 2_000;
    private static final long RENDER_MILLIS = 10_000; // for a chart, say, which someone asked to see

    private final GroovyEvaluator evaluator;
    private final Renderer renderer;
    private final Variables variables;
    private volatile boolean started;

    DebugMessages(GroovyEvaluator evaluator, Renderer renderer) {
        this.evaluator = evaluator;
        this.renderer = renderer;
        this.variables = new Variables(evaluator, LIST_MILLIS);
    }

    @SuppressWarnings("unchecked")
    private static <T> MessageType<T> type(String name, Class<T> content) {
        try {
            Constructor<?> constructor = MessageType.class.getDeclaredConstructor(String.class, Class.class);
            constructor.setAccessible(true);
            return (MessageType<T>) constructor.newInstance(name, content);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("jjava-jupyter's message types have changed", e);
        }
    }

    void handle(ReplyEnvironment env, Message<JsonObject> message) {
        env.setBusyDeferIdle();
        env.reply(new Message<>(message, REPLY, answer(message.getContent())));
    }

    Map<String, Object> answer(JsonObject request) {
        String command = request.has("command") ? request.get("command").getAsString() : "";
        int seq = number(request, "seq");
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("type", "response");
        reply.put("command", command);
        reply.put("seq", seq);
        reply.put("request_seq", seq);
        try {
            reply.put("body", body(command, request.get("arguments") instanceof JsonObject given ? given : new JsonObject()));
            reply.put("success", true);
        } catch (Exception | LinkageError | StackOverflowError e) {
            reply.put("body", Map.of());
            reply.put("success", false);
            reply.put("message", String.valueOf(e.getMessage() == null ? e : e.getMessage()));
        }
        return reply;
    }

    private Map<String, Object> body(String command, JsonObject arguments) throws Exception {
        return switch (command) {
            case "debugInfo" -> info();
            case "initialize" -> {
                started = true;
                yield Map.of("exceptionBreakpointFilters", List.of());
            }
            case "disconnect" -> {
                started = false;
                variables.forget();
                yield Map.of();
            }
            case "attach", "configurationDone", "setExceptionBreakpoints" -> Map.of();
            case "inspectVariables" -> Map.of("variables", variables.list());
            case "variables" -> Map.of("variables", variables.parts(number(arguments, "variablesReference")));
            case "richInspectVariables" -> rich(arguments.get("variableName").getAsString());
            case "dumpCell" -> Map.of("sourcePath", CELL_PREFIX + "cell" + CELL_SUFFIX);
            // JupyterLab shows the breakpoints it's told were set, so a click beside a line leaves no dot there
            case "setBreakpoints" -> Map.of("breakpoints", List.of());
            case "threads" -> Map.of("threads", List.of());
            case "stackTrace" -> Map.of("stackFrames", List.of(), "totalFrames", 0);
            case "scopes" -> Map.of("scopes", List.of());
            case "modules" -> Map.of("modules", List.of(), "totalModules", 0);
            default -> throw new UnsupportedOperationException("The Groovy kernel's debugger shows variables, but can't do this: " + command);
        };
    }

    private static final String CELL_PREFIX = "groovy-jupyter/";
    private static final String CELL_SUFFIX = ".groovy";

    private Map<String, Object> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("isStarted", started);
        // how JupyterLab is to name the file it takes each cell to be: it has to be told, though there are none
        info.put("hashMethod", "Murmur2");
        info.put("hashSeed", 0);
        info.put("tmpFilePrefix", CELL_PREFIX);
        info.put("tmpFileSuffix", CELL_SUFFIX);
        info.put("breakpoints", List.of());
        info.put("stoppedThreads", List.of());
        info.put("richRendering", true);
        info.put("exceptionPaths", List.of());
        info.put("copyToGlobals", false);
        return info;
    }

    /** A variable as a cell would show it, for JupyterLab to open in a tab. */
    private Map<String, Object> rich(String name) throws Exception {
        Map<String, Object> own = evaluator.ownVariables();
        if (!own.containsKey(name)) {
            return Map.of("data", Map.of(), "metadata", Map.of()); // it says so itself
        }
        Object value = own.get(name);
        JsonObject shown = variables.within(RENDER_MILLIS, () -> {
            DisplayData data = value == null ? new DisplayData("null") : renderer.render(value instanceof CharSequence ? value.toString() : value);
            return new Gson().toJsonTree(data).getAsJsonObject();
        });
        return Map.of("data", shown.get("data"), "metadata", shown.has("metadata") ? shown.get("metadata") : Map.of());
    }

    private static int number(JsonObject from, String name) {
        return from.has(name) && from.get(name).isJsonPrimitive() ? from.get(name).getAsInt() : 0;
    }
}
