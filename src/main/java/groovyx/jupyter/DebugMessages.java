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
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.dflib.jjava.jupyter.channels.ReplyEnvironment;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.Renderer;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.MessageType;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Answers JupyterLab's debugger, which is what its Variables panel belongs to, in the Debug Adapter Protocol. Breakpoints and
 * stepping are an experiment, and {@link Debugger}'s doing.
 * <p>
 * JupyterLab has the debugger's button only for a kernel whose {@code kernel.json} says {@code "debugger": true}, and asks for
 * {@code debugInfo} as soon as a notebook opens. While it's on, it lists the variables again after each cell.
 */
final class DebugMessages {

    /** jjava-jupyter doesn't have these messages. To be dropped once it does. */
    static final MessageType<JsonObject> REQUEST = type("debug_request", JsonObject.class);
    @SuppressWarnings("rawtypes")
    static final MessageType<Map> REPLY = type("debug_reply", Map.class);

    /** What happened by itself, rather than because JupyterLab asked. */
    @SuppressWarnings("rawtypes")
    static final MessageType<Map> EVENT = type("debug_event", Map.class);

    private static final long LIST_MILLIS = 2_000;
    private static final long RENDER_MILLIS = 10_000; // for a chart, say, which someone asked to see
    private static final long EVALUATE_MILLIS = 10_000;
    private static final int FRAMES = 40_000; // more than a stack has of them

    private final GroovyEvaluator evaluator;
    private final Renderer renderer;
    private final Variables variables;
    private final Debugger debugger;
    private final AtomicInteger eventCount = new AtomicInteger();
    private final AtomicInteger stackTraceCount = new AtomicInteger();
    private volatile Message<?> latest; // which an event is taken to come from

    DebugMessages(GroovyEvaluator evaluator, Renderer renderer) {
        this.evaluator = evaluator;
        this.renderer = renderer;
        this.variables = new Variables(evaluator, LIST_MILLIS);
        this.debugger = evaluator.getDebugger();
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

    /** Has {@code publisher} send the debugger's events, from whichever thread they're on. */
    DebugMessages publishing(Consumer<Message<?>> publisher) {
        debugger.onEvent((event, body) -> {
            Message<?> parent = latest;
            if (parent != null) {
                publisher.accept(new Message<>(parent, EVENT, Map.of("type", "event", "seq", eventCount.incrementAndGet(), "event", event, "body", body)));
            }
        });
        return this;
    }

    void handle(ReplyEnvironment env, Message<JsonObject> message) {
        latest = message;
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
                debugger.turnOn();
                yield Map.of("exceptionBreakpointFilters", List.of());
            }
            case "disconnect" -> {
                debugger.turnOff();
                variables.forget();
                yield Map.of();
            }
            case "attach", "configurationDone", "setExceptionBreakpoints" -> Map.of();
            case "inspectVariables" -> Map.of("variables", variables.list());
            case "variables" -> Map.of("variables", variables.parts(number(arguments, "variablesReference")));
            case "richInspectVariables" -> rich(arguments.get("variableName").getAsString());
            case "dumpCell" -> Map.of("sourcePath", debugger.add(arguments.get("code").getAsString()));
            case "setBreakpoints" -> setBreakpoints(path(arguments), arguments.get("breakpoints"));
            case "source" -> source(path(arguments));
            case "threads" -> Map.of("threads", List.of(Map.of("id", 1, "name", "cell")));
            case "stackTrace" -> stackTrace();
            case "scopes" -> scopes(number(arguments, "frameId"));
            case "evaluate" -> evaluate(arguments.get("expression").getAsString());
            case "continue" -> resume(null, Map.of("allThreadsContinued", true));
            case "next" -> resume(Debugger.Step.OVER, Map.of());
            case "stepIn" -> resume(Debugger.Step.INTO, Map.of());
            case "stepOut" -> resume(Debugger.Step.OUT, Map.of());
            case "modules" -> Map.of("modules", List.of(), "totalModules", 0);
            default -> throw new UnsupportedOperationException("The Groovy kernel's debugger can't do this: " + command);
        };
    }

    private static String path(JsonObject arguments) {
        return arguments.getAsJsonObject("source").get("path").getAsString();
    }

    /** JupyterLab shows those it's told were set, which may not be where they were asked for. */
    private Map<String, Object> setBreakpoints(String path, JsonElement wanted) {
        List<Integer> lines = new ArrayList<>();
        if (wanted instanceof JsonArray each) {
            each.forEach(breakpoint -> lines.add(number(breakpoint.getAsJsonObject(), "line")));
        }
        return Map.of("breakpoints", breakpoints(path, debugger.setBreakpoints(path, lines)));
    }

    private static List<Map<String, Object>> breakpoints(String path, Set<Integer> lines) {
        return lines.stream().map(line -> Map.<String, Object>of("verified", true, "line", line, "source", Map.of("path", path))).toList();
    }

    private Map<String, Object> source(String path) {
        String source = debugger.source(path);
        if (source == null) {
            throw new IllegalArgumentException("There's no cell with the path " + path);
        }
        return Map.of("content", source, "mimeType", "text/x-groovy");
    }

    /**
     * A frame's number is never the same twice, or JupyterLab, having evaluated something, would take it that the variables
     * it's just emptied its panel of are still there.
     */
    private Map<String, Object> stackTrace() {
        Debugger.Stop stop = debugger.stop();
        int before = FRAMES * (stackTraceCount.incrementAndGet() % FRAMES);
        List<Map<String, Object>> frames = new ArrayList<>();
        if (stop != null) {
            for (Debugger.Frame frame : stop.frames()) {
                frames.add(Map.of("id", before + frames.size() + 1, "name", frame.name(), "line", frame.line(), "column", 1,
                        "source", Map.of("path", frame.path(), "name", frame.path())));
            }
        }
        return Map.of("stackFrames", frames, "totalFrames", frames.size());
    }

    /** Only the innermost frame's own variables are known: those of the code that called it aren't. */
    private Map<String, Object> scopes(int frame) {
        Debugger.Stop stop = debugger.stop();
        if (stop == null) {
            return Map.of("scopes", List.of());
        }
        List<Map<String, Object>> scopes = new ArrayList<>();
        if (frame % FRAMES <= 1) {
            scopes.add(scope("Locals", stop.locals()));
        }
        scopes.add(scope("Globals", new TreeMap<>(evaluator.ownVariables())));
        return Map.of("scopes", scopes);
    }

    private Map<String, Object> scope(String name, Map<String, Object> values) {
        return Map.of("name", name, "variablesReference", variables.refer(values), "expensive", false);
    }

    private Map<String, Object> evaluate(String expression) {
        Debugger.Stop stop = debugger.stop();
        if (stop == null) {
            throw new IllegalStateException("No cell is paused");
        }
        try {
            Object value = variables.within(EVALUATE_MILLIS, () -> evaluator.evalAside(expression, stop.locals()));
            Map<String, Object> shown = variables.describe(value);
            return Map.of("result", shown.get("value"), "variablesReference", shown.get("variablesReference"));
        } catch (TimeoutException e) {
            return Map.of("result", "(took too long)", "variablesReference", 0);
        } catch (Exception e) {
            // JupyterLab doesn't say what went wrong with a request that fails
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            return Map.of("result", String.valueOf(cause), "variablesReference", 0);
        }
    }

    private Map<String, Object> resume(Debugger.Step how, Map<String, Object> body) {
        variables.forget();
        debugger.resume(how);
        return body;
    }

    private Map<String, Object> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("isStarted", debugger.isOn());
        info.putAll(Debugger.naming());
        List<Map<String, Object>> breakpoints = new ArrayList<>();
        debugger.breakpoints().forEach((path, lines) -> breakpoints.add(Map.of("source", path, "breakpoints", breakpoints(path, lines))));
        info.put("breakpoints", breakpoints);
        info.put("stoppedThreads", debugger.stop() == null ? List.of() : List.of(1));
        info.put("richRendering", true);
        info.put("exceptionPaths", List.of());
        info.put("copyToGlobals", false);
        return info;
    }

    /** A variable as a cell would show it, for JupyterLab to open in a tab. */
    private Map<String, Object> rich(String name) throws Exception {
        Map<String, Object> own = evaluator.ownVariables();
        Debugger.Stop stop = debugger.stop();
        if (stop != null) {
            own.putAll(stop.locals());
        }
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
