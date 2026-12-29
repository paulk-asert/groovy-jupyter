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
import com.google.gson.JsonParser;
import org.dflib.jjava.jupyter.kernel.KernelConnectionProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.zeromq.ZMQException;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Talks to a kernel over its sockets, as Jupyter does. */
@Timeout(120)
class KernelProtocolTest {

    private record Msg(String type, String parent, JsonObject content) {
    }

    private final ZMQ.Context context = ZMQ.context(1);
    private ZMQ.Socket shell;
    private ZMQ.Socket iopub;
    private ZMQ.Socket control;
    private KernelConnection connection;
    private GroovyKernel kernel;
    private int sent;

    private static int[] freePorts() throws Exception {
        int[] ports = new int[5];
        List<ServerSocket> held = new ArrayList<>();
        for (int i = 0; i < ports.length; i++) {
            ServerSocket socket = new ServerSocket(0);
            held.add(socket);
            ports[i] = socket.getLocalPort();
        }
        for (ServerSocket socket : held) {
            socket.close();
        }
        return ports;
    }

    private void startKernel(int[] ports) throws Exception {
        connection = new KernelConnection(KernelConnectionProperties.parse(("{'ip':'127.0.0.1','transport':'tcp','key':'',"
                + "'signature_scheme':'hmac-sha256','shell_port':" + ports[0] + ",'iopub_port':" + ports[1] + ",'stdin_port':" + ports[2]
                + ",'control_port':" + ports[3] + ",'hb_port':" + ports[4] + "}").replace('\'', '"')));
        kernel = GroovyKernel.builder().build();
        kernel.onStartup();
        kernel.becomeHandlerForConnection(connection);
        connection.connect();
    }

    @BeforeEach
    void connect() throws Exception {
        int[] ports = null;
        for (int attempt = 1; ports == null; attempt++) {
            int[] free = freePorts();
            try {
                startKernel(free);
                ports = free;
            } catch (ZMQException e) { // something else took a port after it was found to be free
                kernel.onShutdown(false);
                connection.close();
                if (e.getErrorCode() != ZMQ.Error.EADDRINUSE.getCode() || attempt == 10) {
                    throw e;
                }
            }
        }
        shell = context.socket(SocketType.DEALER);
        shell.connect("tcp://127.0.0.1:" + ports[0]);
        control = context.socket(SocketType.DEALER);
        control.connect("tcp://127.0.0.1:" + ports[3]);
        control.setReceiveTimeOut(20_000);
        iopub = context.socket(SocketType.SUB);
        iopub.subscribe("");
        iopub.connect("tcp://127.0.0.1:" + ports[1]);
        // until the subscription is in place, nothing published arrives
        iopub.setReceiveTimeOut(200);
        while (true) {
            reply(send("kernel_info_request", "{}"));
            Msg status = receive(iopub);
            if (status != null) {
                while (status != null) {
                    status = receive(iopub);
                }
                break;
            }
        }
        iopub.setReceiveTimeOut(20_000);
        shell.setReceiveTimeOut(20_000);
    }

    @AfterEach
    void disconnect() throws InterruptedException {
        kernel.onShutdown(false);
        shell.close();
        control.close();
        iopub.close();
        // jjava closes each socket while that socket's own thread may still be using it, which JeroMQ doesn't
        // allow: now and then close() then waits forever. Closing isn't what's tested here, so don't wait with it
        Thread closing = new Thread(() -> {
            context.close();
            connection.close();
        }, "closing");
        closing.setDaemon(true);
        closing.start();
        closing.join(10_000);
    }

    private String send(String type, String content) {
        return send(shell, type, content);
    }

    private String send(ZMQ.Socket channel, String type, String content) {
        String id = "m" + ++sent;
        channel.sendMore("<IDS|MSG>");
        channel.sendMore("");
        channel.sendMore("{\"msg_id\":\"" + id + "\",\"username\":\"u\",\"session\":\"s\",\"date\":\"2026-01-01T00:00:00.000000Z\","
                + "\"msg_type\":\"" + type + "\",\"version\":\"5.3\"}");
        channel.sendMore("{}");
        channel.sendMore("{}");
        channel.send(content.getBytes(StandardCharsets.UTF_8));
        return id;
    }

    private String execute(String code, boolean silent, boolean stopOnError) {
        JsonObject content = new JsonObject();
        content.addProperty("code", code);
        content.addProperty("silent", silent);
        content.addProperty("store_history", !silent);
        content.add("user_expressions", new JsonObject());
        content.addProperty("allow_stdin", false);
        content.addProperty("stop_on_error", stopOnError);
        return send("execute_request", content.toString());
    }

    private static Msg receive(ZMQ.Socket socket) {
        String frame = socket.recvStr();
        if (frame == null) {
            return null;
        }
        while (!frame.equals("<IDS|MSG>")) {
            frame = socket.recvStr();
        }
        socket.recvStr(); // signature
        JsonObject header = JsonParser.parseString(socket.recvStr()).getAsJsonObject();
        JsonObject parent = JsonParser.parseString(socket.recvStr()).getAsJsonObject();
        socket.recvStr(); // metadata
        JsonObject content = JsonParser.parseString(socket.recvStr()).getAsJsonObject();
        return new Msg(header.get("msg_type").getAsString(),
                parent.has("msg_id") ? parent.get("msg_id").getAsString() : null, content);
    }

    private Msg reply(String id) {
        Msg reply = receive(shell);
        assertEquals(id, reply == null ? "no reply" : reply.parent());
        return reply;
    }

    /** What was published for the request, up to its idle status. */
    private List<Msg> published(String id) {
        List<Msg> messages = new ArrayList<>();
        while (true) {
            Msg message = receive(iopub);
            assertTrue(message != null, "no idle status for " + id);
            if (id.equals(message.parent())) {
                if (message.type().equals("status") && message.content().get("execution_state").getAsString().equals("idle")) {
                    return messages;
                }
                messages.add(message);
            }
        }
    }

    private static List<String> types(List<Msg> messages) {
        return messages.stream().map(Msg::type).collect(Collectors.toList());
    }

    private static String status(Msg reply) {
        return reply.content().get("status").getAsString();
    }

    @Test
    void aFailedCellAbortsThoseQueuedBehindIt() {
        String failing = execute("sleep 300; throw new RuntimeException('x')", false, true);
        String second = execute("second = 'ran'", false, true);
        String completion = send("complete_request", "{\"code\":\"thro\",\"cursor_pos\":4}");
        String third = execute("third = 'ran'", false, true);
        assertEquals("error", status(reply(failing)));
        assertEquals("aborted", status(reply(second)));
        assertTrue(reply(completion).content().getAsJsonArray("matches").toString().contains("throw"));
        assertEquals("aborted", status(reply(third)));
        // a cell run after the failure is known about does run
        String next = execute("[binding.hasVariable('second'), binding.hasVariable('third')].toString()", false, true);
        Msg reply = reply(next);
        assertEquals("ok", status(reply));
        assertEquals(2, reply.content().get("execution_count").getAsInt()); // aborted cells take no number
        List<Msg> shown = published(next);
        assertTrue(shown.get(shown.size() - 1).content().toString().contains("[false, false]"), shown.toString());
    }

    @Test
    void aResultThatFailsToShowDoesNotStopTheKernel() {
        // as a library built for another version of one it uses does
        String failing = execute("class Bad { String toString() { throw new NoSuchMethodError('gone') } }\nnew Bad()", false, true);
        Msg reply = reply(failing);
        assertEquals("error", status(reply));
        assertEquals("NoSuchMethodError", reply.content().get("ename").getAsString());
        assertEquals("gone", reply.content().get("evalue").getAsString());
        assertEquals("ok", status(reply(execute("1", false, true))));
    }

    @Test
    void anErrorIsReportedByItsOwnName() {
        int count = 0;
        for (String[] failure : new String[][] {
                {"assert 6 * 7 == 43", "PowerAssertionError", "assert 6 * 7 == 43"},
                {"throw new StackOverflowError()", "StackOverflowError", ""},
                {"throw new AssertionError('a: b' as Object)", "AssertionError", "a: b"},
                {"throw new IOException('no')", "IOException", "no"}}) {
            String id = execute(failure[0], false, true);
            Msg reply = reply(id);
            List<Msg> messages = published(id);
            Msg shown = messages.get(messages.size() - 1);
            assertEquals("error", shown.type());
            assertEquals(++count, reply.content().get("execution_count").getAsInt());
            for (Msg message : List.of(reply, shown)) {
                assertEquals(failure[1], message.content().get("ename").getAsString());
                String text = message.content().get("evalue").getAsString();
                assertEquals(failure[2], text.isEmpty() ? "" : text.lines().findFirst().orElse(""));
            }
        }
    }

    @Test
    void queuedCellsRunWhenTheFrontendAsksThemTo() {
        String failing = execute("sleep 300; throw new RuntimeException('x')", false, false);
        String second = execute("second = 'ran'", false, false);
        assertEquals("error", status(reply(failing)));
        assertEquals("ok", status(reply(second)));
    }

    @Test
    void aSilentRequestShowsNothingAndTakesNoNumber() {
        String silent = execute("6 * 7", true, false);
        assertEquals("ok", status(reply(silent)));
        assertEquals(List.of("status"), types(published(silent)));
        assertEquals(1, reply(execute("6 * 7", false, false)).content().get("execution_count").getAsInt());
    }

    @Test
    void historyIsEmptyRatherThanUnanswered() {
        String id = send("history_request", "{\"output\":false,\"raw\":true,\"hist_access_type\":\"tail\",\"n\":5}");
        assertEquals(0, reply(id).content().getAsJsonArray("history").size());
    }

    @Test
    void cursorPositionsCountCharactersNotChars() {
        reply(execute("foobar = 1", false, false));
        String code = "s = '\uD83C\uDF4E\uD83C\uDF4E'; foob";
        int cursor = code.codePointCount(0, code.length());
        JsonObject content = new JsonObject();
        content.addProperty("code", code);
        content.addProperty("cursor_pos", cursor);
        JsonObject reply = reply(send("complete_request", content.toString())).content();
        assertEquals("[\"foobar\"]", reply.getAsJsonArray("matches").toString());
        assertEquals(cursor - 4, reply.get("cursor_start").getAsInt());
        assertEquals(cursor, reply.get("cursor_end").getAsInt());
    }

    private static String printed(List<Msg> messages, String stream) {
        return messages.stream().filter(m -> m.type().equals("stream") && m.content().get("name").getAsString().equals(stream))
                .map(m -> m.content().get("text").getAsString()).collect(Collectors.joining());
    }

    @Test
    void everyLineOfALotOfOutputArrives() {
        String id = execute("(1..50000).each { println it }; null", false, false);
        assertEquals("ok", status(reply(id)));
        List<Msg> messages = published(id);
        String expected = IntStream.rangeClosed(1, 50_000).mapToObj(i -> i + "\n").collect(Collectors.joining());
        assertEquals(expected, printed(messages, "stdout").replace("\r", ""));
        assertTrue(messages.size() < 1000, messages.size() + " messages");
    }

    @Test
    void nothingIsDiscardedWhenLinesCannotBeBatched() {
        // changing between the streams sends a message each time, faster than they're read
        String id = execute("20000.times { System.out.print 'o'; System.out.flush(); System.err.print 'e'; System.err.flush() }", false, false);
        assertEquals("ok", status(reply(id)));
        List<Msg> messages = published(id);
        assertEquals(20_000, printed(messages, "stdout").length());
        assertEquals(20_000, printed(messages, "stderr").length());
    }

    @Test
    void outputKeepsItsOrder() {
        String id = execute("println 1; println 2; displayHtml '<b>3</b>'; println 4; println 5; System.err.println 6; println 7; 8", false, false);
        assertEquals("ok", status(reply(id)));
        List<String> order = new ArrayList<>();
        for (Msg message : published(id)) {
            switch (message.type()) {
                case "stream" -> order.add(message.content().get("text").getAsString().replaceAll("\\s", ""));
                case "display_data", "execute_result" -> order.add(message.type());
                default -> {
                    // status and input
                }
            }
        }
        assertEquals("12 display_data 45 6 7 execute_result",
                String.join(" ", order).replaceAll("(?<=\\b[14]) (?=[25]\\b)", ""));
    }

    @Test
    void outputBeforeAPauseShowsDuringIt() {
        String id = execute("println 'a'; println 'b'; sleep 3000; println 'c'", false, false);
        long started = System.nanoTime();
        String seen = "";
        while (!seen.contains("b")) {
            Msg message = receive(iopub);
            if (id.equals(message.parent()) && message.type().equals("stream")) {
                seen += message.content().get("text").getAsString();
            }
        }
        assertFalse(seen.contains("c"), seen);
        assertTrue(System.nanoTime() - started < 2_900_000_000L);
        assertEquals("ok", status(reply(id)));
        assertEquals("c", printed(published(id), "stdout").trim());
    }

    @Test
    void outputBeforeAFailureComesFirst() {
        String id = execute("println 'a'; println 'b'; throw new IOException('no')", false, false);
        assertEquals("error", status(reply(id)));
        List<Msg> messages = published(id);
        assertEquals("ab", printed(messages, "stdout").replaceAll("\\s", ""));
        assertEquals("error", messages.get(messages.size() - 1).type());
    }

    @Test
    void progressRedrawsOneDisplay() {
        String id = execute("progress(3, 'Doing') { sleep 120 }", false, false);
        assertEquals("ok", status(reply(id)));
        List<Msg> shown = published(id);
        assertEquals(List.of("status", "execute_input", "display_data", "update_display_data", "update_display_data", "update_display_data"),
                types(shown));
        assertEquals("Doing 3 / 3", shown.get(5).content().getAsJsonObject("data").get("text/plain").getAsString());
    }

    @Test
    void theMonitorRedrawsOneDisplayAsCodeRuns() {
        String id = execute("profile 'monitor'\nprofileSettings('monitor', every: 0.1)\nHIDDEN", false, true);
        assertEquals("ok", status(reply(id)));
        published(id);
        id = execute("monitor.during { sleep 1500; 42 }", false, true);
        assertEquals("ok", status(reply(id)));
        List<Msg> shown = published(id);
        List<Msg> drawn = shown.stream().filter(m -> m.type().endsWith("display_data")).toList();
        assertTrue(drawn.size() > 3, types(shown).toString());
        assertEquals("display_data", drawn.get(0).type());
        assertTrue(drawn.stream().skip(1).allMatch(m -> m.type().equals("update_display_data")), types(shown).toString());
        assertEquals(1, drawn.stream().map(m -> m.content().getAsJsonObject("transient")).distinct().count());
        assertTrue(drawn.get(1).content().getAsJsonObject("data").get("text/html").getAsString().contains("<polyline"), drawn.toString());
        JsonObject last = drawn.get(drawn.size() - 1).content().getAsJsonObject("data"); // an untrusted notebook only shows a chart that's a picture
        assertTrue(last.get("image/svg+xml").getAsString().contains("<polyline"), last.toString());
        assertTrue(last.get("image/svg+xml").getAsString().contains("Kernel&#39;s heap"), last.toString());
        assertTrue(last.has("image/png") && !last.has("text/html"), last.toString());
        assertTrue(last.get("text/plain").getAsString().matches("(?s).*\nRan for [1-9]\\.\\d s.*"), last.toString()); // longer on a busy machine
        assertEquals("42", shown.stream().filter(m -> m.type().equals("execute_result")).findFirst().orElseThrow()
                .content().getAsJsonObject("data").get("text/plain").getAsString());

        // the panel is drawn by its own cell, then again as later ones run
        id = execute("monitor.show()", false, true);
        reply(id);
        assertTrue(types(published(id)).contains("display_data"));
        id = execute("sleep 1000", false, true);
        reply(id);
        assertTrue(types(published(id)).contains("update_display_data"));
        id = execute("monitor.stop()", false, true);
        reply(id);
        published(id);
        id = execute("sleep 600", false, true);
        reply(id);
        assertFalse(types(published(id)).contains("update_display_data"));
    }

    @Test
    void plotlyChartsKeepStringTitlesAndOfferNoUpload() {
        assertEquals("ok", status(reply(execute("profile 'plotly'", false, false))));
        String id = execute("def n = 1; displayPlotly([x: [1], y: [2], customdata: [[title: 'mine']], marker: [colorbar: [title: 'Bar']]], "
                + "[title: \"Chart $n\", xaxis: [title: 'X'], yaxis: [title: [text: 'Y']]]); null", false, false);
        assertEquals("ok", status(reply(id)));
        String html = published(id).stream().filter(m -> m.type().equals("display_data")).findFirst().orElseThrow()
                .content().getAsJsonObject("data").get("text/html").getAsString();
        for (String title : List.of("Chart 1", "X", "Y", "Bar")) {
            assertTrue(html.contains("\"title\":{\"text\":\"" + title + "\"}"), html);
        }
        assertTrue(html.contains("\"customdata\":[{\"title\":\"mine\"}]"), html);
        assertTrue(html.contains("\"showSendToCloud\":false"), html);
    }

    @Test
    void interactReactsToItsControls() {
        String id = execute("profile 'widgets'\ninteract(n: 1..9, loud: false) { n, loud -> print 'p'; loud ? \"$n!\" : n }", false, false);
        assertEquals("ok", status(reply(id)));
        String slider = null;
        String checkbox = null;
        String output = null;
        for (Msg message : published(id)) {
            if (message.type().equals("comm_open")) {
                String comm = message.content().get("comm_id").getAsString();
                JsonObject state = message.content().getAsJsonObject("data").getAsJsonObject("state");
                switch (state.get("_model_name").getAsString()) {
                    case "IntSliderModel" -> {
                        slider = comm;
                        assertEquals(5, state.get("value").getAsInt());
                    }
                    case "CheckboxModel" -> checkbox = comm;
                    case "OutputModel" -> {
                        output = comm;
                        assertTrue(state.get("outputs").toString().contains("\"text/plain\":\"5\""), state.toString());
                    }
                    default -> {
                        // layouts and the box around it all
                    }
                }
            }
        }
        published(send("comm_msg", "{\"comm_id\":\"" + slider + "\",\"data\":{\"method\":\"update\",\"state\":{\"value\":7}}}"));
        String last = send("comm_msg", "{\"comm_id\":\"" + checkbox + "\",\"data\":{\"method\":\"update\",\"state\":{\"value\":true}}}");
        List<Msg> updates = published(last).stream().filter(m -> m.type().equals("comm_msg")).toList();
        assertEquals(1, updates.size());
        assertEquals(output, updates.get(0).content().get("comm_id").getAsString());
        String outputs = updates.get(0).content().getAsJsonObject("data").getAsJsonObject("state").get("outputs").toString();
        assertTrue(outputs.contains("\"text/plain\":\"7!\""), outputs);
        assertTrue(outputs.contains("\"text\":\"p\""), outputs);
        assertFalse(outputs.contains("error"), outputs);
    }

    @Test
    void aPadGivesItsStrokes() {
        String id = execute("profile 'widgets'\ninteract('<b>': pad(size: 80, strokes: [[[1, 2], [3, 4]]])) { strokes -> strokes.sum { it.size() } }", false, false);
        assertEquals("ok", status(reply(id)));
        String box = null;
        String output = null;
        String canvas = null;
        for (Msg message : published(id)) {
            if (message.type().equals("comm_open")) {
                JsonObject state = message.content().getAsJsonObject("data").getAsJsonObject("state");
                switch (state.get("_model_name").getAsString()) {
                    case "TextModel" -> {
                        box = message.content().get("comm_id").getAsString();
                        assertEquals("[[[1,2],[3,4]]]", state.get("value").getAsString());
                    }
                    case "OutputModel" -> {
                        String outputs = state.get("outputs").toString();
                        if (outputs.contains("drawing pad")) {
                            canvas = state.getAsJsonArray("outputs").get(0).getAsJsonObject().getAsJsonObject("data").get("text/html").getAsString();
                        } else {
                            output = message.content().get("comm_id").getAsString();
                            assertTrue(outputs.contains("\"text/plain\":\"2\""), outputs);
                        }
                    }
                    default -> {
                        // layouts and the boxes around it all
                    }
                }
            }
        }
        assertTrue(canvas.contains("<canvas width=\"80\" height=\"80\""), canvas);
        assertTrue(canvas.contains(">&lt;b></div>"), canvas);
        assertFalse(canvas.contains("<script"), "VS Code doesn't run a script in a widget's HTML");
        String handler = canvas.substring(canvas.indexOf("onerror=\"") + 9);
        assertTrue(handler.substring(0, handler.indexOf('"')).endsWith("(this.parentElement)"), canvas);
        for (String[] each : new String[][]{{"[[[5,5]],[[6,6],[7,7]]]", "3"}, {"[]", "null"}}) {
            String drawn = send("comm_msg", "{\"comm_id\":\"" + box + "\",\"data\":{\"method\":\"update\",\"state\":{\"value\":\"" + each[0] + "\"}}}");
            Msg update = published(drawn).stream().filter(m -> m.type().equals("comm_msg")).findFirst().orElseThrow();
            assertEquals(output, update.content().get("comm_id").getAsString());
            String outputs = update.content().getAsJsonObject("data").getAsJsonObject("state").get("outputs").toString();
            assertFalse(outputs.contains("error"), outputs);
            assertTrue(each[1].equals("null") || outputs.contains("\"text/plain\":\"" + each[1] + "\""), outputs);
        }
    }

    @Test
    void interactLeavesSomethingToSeeWithoutWidgets() {
        assertEquals("ok", status(reply(execute("profile 'widgets'", false, false))));
        String svg = "\"<svg xmlns='http://www.w3.org/2000/svg' width='${n * 10}' height='20'><rect width='9' height='9'/></svg>\"";
        JsonObject shown = interactive("interact(n: slider(2, 1..9)) { n -> println 'p'; displaySvg(" + svg + ") }");
        JsonObject data = shown.getAsJsonObject("data");
        assertTrue(data.has("application/vnd.jupyter.widget-view+json"), data.toString());
        assertTrue(data.get("image/svg+xml").getAsString().contains("width='20'"), data.toString());
        assertTrue(data.has("image/png"), data.toString());
        assertEquals("<interactive: n>", data.get("text/plain").getAsString());
        assertEquals(20, shown.getAsJsonObject("metadata").getAsJsonObject("image/png").get("width").getAsInt());

        data = interactive("interact(n: slider(2, 1..9)) { n -> [[a: n], [a: 3]] }").getAsJsonObject("data");
        assertTrue(data.get("text/html").getAsString().contains("<td"), data.toString());

        data = interactive("interact(n: slider(2, 1..9)) { n -> println 'p'; \"$n!\" }").getAsJsonObject("data");
        assertEquals("<interactive: n>\np\n2!", data.get("text/plain").getAsString().replace("\r\n", "\n"));

        data = interactive("interact(n: slider(2, 1..9)) { n -> displayHtml('<script>draw()</script>') }").getAsJsonObject("data");
        assertFalse(data.has("text/html"), data.toString()); // GitHub would show nothing at all

        data = interactive("interact(n: slider(2, 1..9)) { n -> throw new IllegalStateException() }").getAsJsonObject("data");
        assertEquals("<interactive: n>", data.get("text/plain").getAsString());
    }

    private JsonObject interactive(String code) {
        String id = execute(code, false, false);
        assertEquals("ok", status(reply(id)));
        return published(id).stream().filter(m -> m.type().equals("display_data")).findFirst().orElseThrow().content();
    }

    private JsonObject debug(String command, String arguments) {
        String id = send(control, "debug_request", "{\"type\":\"request\",\"seq\":" + (sent + 1) + ",\"command\":\"" + command
                + "\",\"arguments\":" + arguments + "}");
        Msg reply = receive(control);
        assertEquals("debug_reply", reply.type());
        assertEquals(id, reply.parent());
        assertEquals(command, reply.content().get("command").getAsString());
        assertTrue(reply.content().get("success").getAsBoolean(), () -> reply.content().toString());
        return reply.content().getAsJsonObject("body");
    }

    /** What JupyterLab asks for its Variables panel: on opening a notebook, turning the debugger on, and after a cell. */
    @Test
    void listsVariablesForTheDebugger() {
        assertFalse(debug("debugInfo", "{}").get("isStarted").getAsBoolean());
        debug("initialize", "{}");
        debug("attach", "{}");
        assertTrue(debug("debugInfo", "{}").get("isStarted").getAsBoolean());
        reply(execute("answer = 42", false, true));
        assertEquals("[{\"name\":\"answer\",\"value\":\"42\"}]", debug("inspectVariables", "{}").getAsJsonArray("variables").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .map(v -> "{\"name\":" + v.get("name") + ",\"value\":" + v.get("value") + "}").toList().toString());
        debug("disconnect", "{}");
        assertFalse(debug("debugInfo", "{}").get("isStarted").getAsBoolean());
    }

    /** The next event from the debugger, which isn't an answer to anything. */
    private JsonObject debugEvent() {
        while (true) {
            Msg message = receive(iopub);
            if (message.type().equals("debug_event")) {
                return message.content();
            }
        }
    }

    private String locals() {
        JsonElement frame = debug("stackTrace", "{\"threadId\":1}").getAsJsonArray("stackFrames").get(0).getAsJsonObject().get("id");
        JsonObject scope = debug("scopes", "{\"frameId\":" + frame + "}").getAsJsonArray("scopes").get(0).getAsJsonObject();
        assertEquals("Locals", scope.get("name").getAsString());
        return debug("variables", "{\"variablesReference\":" + scope.get("variablesReference") + "}").getAsJsonArray("variables").asList().stream()
                .map(JsonElement::getAsJsonObject).map(v -> v.get("name").getAsString() + "=" + v.get("value").getAsString()).toList().toString();
    }

    /** What JupyterLab asks for when someone puts a breakpoint beside a line, runs the cell, and steps. */
    @Test
    void pausesAtABreakpoint() {
        debug("initialize", "{}");
        String code = "factor = 3\ndef scale(n) {\n  def scaled = n * factor\n  scaled\n}\nscale(2)";
        String path = debug("dumpCell", new Gson().toJson(Map.of("code", code))).get("sourcePath").getAsString();
        String source = "\"source\":{\"path\":\"" + path + "\"}";
        JsonObject set = debug("setBreakpoints", "{\"breakpoints\":[{\"line\":2}]," + source + "}").getAsJsonArray("breakpoints").get(0).getAsJsonObject();
        assertEquals(3, set.get("line").getAsInt(), "where there's something to run");
        assertEquals(1, debug("debugInfo", "{}").getAsJsonArray("breakpoints").size());

        String id = execute(code, false, true);
        JsonObject stopped = debugEvent();
        assertEquals("stopped", stopped.get("event").getAsString());
        assertEquals("breakpoint", stopped.getAsJsonObject("body").get("reason").getAsString());
        assertEquals("[1]", debug("debugInfo", "{}").get("stoppedThreads").toString());
        JsonArray frames = debug("stackTrace", "{\"threadId\":1}").getAsJsonArray("stackFrames");
        assertEquals(2, frames.size());
        assertEquals("scale", frames.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(path, frames.get(0).getAsJsonObject().getAsJsonObject("source").get("path").getAsString());
        assertEquals(6, frames.get(1).getAsJsonObject().get("line").getAsInt());
        assertEquals("[n=2]", locals());
        assertNotEquals(frames.get(0).getAsJsonObject().get("id"),
                debug("stackTrace", "{\"threadId\":1}").getAsJsonArray("stackFrames").get(0).getAsJsonObject().get("id"), "or JupyterLab's panel stays empty");
        assertEquals("Globals", debug("scopes", "{\"frameId\":" + frames.get(1).getAsJsonObject().get("id") + "}").getAsJsonArray("scopes")
                .get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(code, debug("source", "{" + source + "}").get("content").getAsString());

        debug("next", "{\"threadId\":1}");
        assertEquals("continued", debugEvent().get("event").getAsString());
        assertEquals("step", debugEvent().getAsJsonObject("body").get("reason").getAsString());
        assertEquals("[n=2, scaled=6]", locals());
        assertEquals("60", debug("evaluate", "{\"expression\":\"scaled * 10\"}").get("result").getAsString());
        assertTrue(debug("evaluate", "{\"expression\":\"none\"}").get("result").getAsString().contains("No such property: none"));
        assertEquals("6", debug("richInspectVariables", "{\"variableName\":\"scaled\",\"frameId\":1}").getAsJsonObject("data").get("text/plain").getAsString());

        debug("continue", "{\"threadId\":1}");
        assertEquals("ok", reply(id).content().get("status").getAsString());
        assertEquals("[]", debug("debugInfo", "{}").get("stoppedThreads").toString());
    }

    @Test
    void pausesWhenAConditionIsTrueAndAtAnError() {
        JsonArray filters = debug("initialize", "{}").getAsJsonArray("exceptionBreakpointFilters");
        debug("attach", "{}");
        assertEquals("initialized", debugEvent().get("event").getAsString(), "or JupyterLab's list of them stays empty");
        String filter = filters.get(0).getAsJsonObject().get("filter").getAsString();
        String code = "def inverse(n) {\n  100.intdiv(n)\n}\nfor (i in 3..0) {\n  inverse(i) // pause if i == 2\n}";
        String path = debug("dumpCell", new Gson().toJson(Map.of("code", code))).get("sourcePath").getAsString();
        debug("setBreakpoints", "{\"breakpoints\":[{\"line\":5}],\"source\":{\"path\":\"" + path + "\"}}");
        debug("setExceptionBreakpoints", "{\"filters\":[\"" + filter + "\"]}");
        String id = execute(code, false, true);
        assertEquals("breakpoint", debugEvent().getAsJsonObject("body").get("reason").getAsString());
        assertEquals("[i=2]", locals());
        // a client that can ask for a condition doesn't need the comment
        debug("setBreakpoints", "{\"breakpoints\":[{\"line\":2,\"condition\":\"n < 2\"}],\"source\":{\"path\":\"" + path + "\"}}");
        debug("continue", "{\"threadId\":1}");
        debugEvent();
        assertEquals("breakpoint", debugEvent().getAsJsonObject("body").get("reason").getAsString());
        assertEquals("[n=1]", locals());
        debug("setBreakpoints", "{\"breakpoints\":[],\"source\":{\"path\":\"" + path + "\"}}");
        debug("continue", "{\"threadId\":1}");
        debugEvent();
        assertEquals("exception", debugEvent().getAsJsonObject("body").get("reason").getAsString());
        assertEquals("[n=0]", locals());
        JsonElement caller = debug("stackTrace", "{\"threadId\":1}").getAsJsonArray("stackFrames").get(1).getAsJsonObject().get("id");
        assertEquals("Locals", debug("scopes", "{\"frameId\":" + caller + "}").getAsJsonArray("scopes").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("0", debug("evaluate", "{\"expression\":\"i\",\"frameId\":" + caller + "}").get("result").getAsString());
        debug("continue", "{\"threadId\":1}");
        assertEquals("ArithmeticException", reply(id).content().get("ename").getAsString().replaceFirst(".*\\.", ""));
        debug("setExceptionBreakpoints", "{\"filters\":[]}");
        assertEquals("error", status(reply(execute(code, false, true))));
    }

    @Test
    void theStopButtonWorksWhileACellIsPaused() {
        debug("initialize", "{}");
        String path = debug("dumpCell", "{\"code\":\"x = 1\"}").get("sourcePath").getAsString();
        debug("setBreakpoints", "{\"breakpoints\":[{\"line\":1}],\"source\":{\"path\":\"" + path + "\"}}");
        String id = execute("x = 1", false, true);
        debugEvent();
        send(control, "interrupt_request", "{}");
        assertEquals("interrupt_reply", receive(control).type());
        assertEquals("error", reply(id).content().get("status").getAsString());

        id = execute("x = 1", false, true);
        debugEvent();
        debugEvent();
        debug("disconnect", "{}");
        assertEquals("ok", reply(id).content().get("status").getAsString());
    }

    @Test
    void listsVariablesWhileACellRuns() {
        reply(execute("ready = true", false, true));
        String running = execute("while (true) { sleep 5 }", false, true);
        while (true) {
            Msg message = receive(iopub);
            if (message.type().equals("execute_input") && running.equals(message.parent())) {
                break;
            }
        }
        assertEquals(1, debug("inspectVariables", "{}").getAsJsonArray("variables").size());
        send(control, "interrupt_request", "{}");
        assertEquals("interrupt_reply", receive(control).type());
        assertEquals("error", reply(running).content().get("status").getAsString());
    }
}
