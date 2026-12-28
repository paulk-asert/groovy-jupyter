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
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class VariablesTest {

    private final GroovyKernel kernel = GroovyKernel.builder().build();
    private final GroovyEvaluator evaluator = kernel.getEvaluator();
    private final Variables variables = new Variables(evaluator, 2_000);

    private static Map<String, Object> values(List<Map<String, Object>> rows) {
        Map<String, Object> values = new LinkedHashMap<>();
        rows.forEach(row -> values.put((String) row.get("name"), row.get("value")));
        return values;
    }

    private static int reference(List<Map<String, Object>> rows, String name) {
        return (int) rows.stream().filter(row -> row.get("name").equals(name)).findFirst().orElseThrow().get("variablesReference");
    }

    private List<Map<String, Object>> partsOf(String name) {
        return variables.parts(reference(variables.list(), name));
    }

    @Test
    void listsTheNotebooksOwnVariablesByName() {
        evaluator.eval("def rate = 0.25\nname = 'Ada'\nnothing = null\nborn = [Ada: 1815]\ndef twice(n) { n * 2 }\nadd = { a, b -> a + b }\nHIDDEN");
        Map<String, Object> values = values(variables.list());
        assertEquals("[add, born, name, nothing, rate]", values.keySet().toString());
        assertEquals("a closure with 2 parameters", values.get("add"));
        assertEquals("'Ada'", values.get("name"));
        assertEquals("null", values.get("nothing"));
        assertEquals("0.25", values.get("rate"));
    }

    @Test
    void leavesOutWhatAProfileAddsForCellsToCall() {
        evaluator.eval("profile 'slf4j-quiet'");
        assertTrue(evaluator.getBinding().hasVariable("logLevel"), "it adds this one");
        assertEquals(Map.of(), values(variables.list()));
        evaluator.eval("logLevel = 'mine'");
        assertTrue(values(variables.list()).containsKey("logLevel"), "unless the notebook has its own by that name");
    }

    @Test
    void opensCollectionsArraysAndObjects() {
        evaluator.eval("""
                class Whisky { String name; int smoky; List casks = ['oak'] }
                list = [10, [20, 30]]; map = [a: 1]; array = [1.5d, 2.5d] as double[]; whisky = new Whisky(name: 'Ardbeg', smoky: 4)
                empty = []; text = 'plain'; date = java.time.LocalDate.of(2026, 1, 2)""");
        assertEquals("[[0], [1]]", values(partsOf("list")).keySet().toString());
        assertEquals("{a=1}", values(partsOf("map")).toString());
        assertEquals("{[0]=1.5, [1]=2.5}", values(partsOf("array")).toString());
        assertEquals("[casks, name, smoky]", values(partsOf("whisky")).keySet().toString());
        assertEquals("[[0]]", values(variables.parts(reference(partsOf("whisky"), "casks"))).keySet().toString(), "and what's in them");
        for (String closed : List.of("empty", "text", "date")) {
            assertEquals(0, reference(variables.list(), closed), closed);
        }
    }

    @Test
    void anOldReferenceFindsNothing() {
        evaluator.eval("a = [1]");
        int old = reference(variables.list(), "a");
        evaluator.eval("a = [2]");
        variables.list();
        assertEquals(List.of(), variables.parts(old));
    }

    @Test
    void showsOnlySomeOfALotOfValues() {
        evaluator.eval("list = (1..1000).toList(); array = new double[5_000_000]; text = 'x' * 10_000; HIDDEN");
        List<Map<String, Object>> rows = variables.list();
        values(rows).values().forEach(value -> assertTrue(value.toString().length() <= Variables.MAX_WIDTH, value.toString()));
        assertTrue(values(rows).get("array").toString().endsWith("5000000 values]"), values(rows).get("array").toString());
        List<Map<String, Object>> parts = variables.parts(reference(rows, "list"));
        assertEquals(Variables.MAX_PARTS + 1, parts.size());
        assertEquals("900 more", parts.get(Variables.MAX_PARTS).get("value"));
    }

    @Test
    void aValueThatCannotShowItselfDoesNotStopTheRest() {
        evaluator.eval("""
                class Broken { String toString() { throw new IllegalStateException('no') } }
                class Slow { String toString() { while (true) { sleep(10) { true } } } }
                a = new Broken(); b = 1; z = new Slow(); HIDDEN""");
        Map<String, Object> values = values(new Variables(evaluator, 300).list());
        assertEquals("1", values.get("b"));
        assertEquals("(took too long to show)", values.get("z"));
        assertTrue(values.containsKey("a"));
    }

    private JsonObject debug(String command, String arguments) {
        JsonObject request = JsonParser.parseString("{\"seq\":7,\"command\":\"" + command + "\",\"arguments\":" + arguments + "}").getAsJsonObject();
        return new Gson().toJsonTree(new DebugMessages(evaluator, kernel.getRenderer()).answer(request)).getAsJsonObject();
    }

    @Test
    void opensAVariableAsACellWouldShowIt() {
        evaluator.eval("rows = [[name: 'Ada', born: 1815]]; HIDDEN");
        JsonObject data = debug("richInspectVariables", "{\"variableName\":\"rows\"}").getAsJsonObject("body").getAsJsonObject("data");
        assertTrue(data.get("text/html").getAsString().contains("<table"), data.toString());
        assertEquals("{}", debug("richInspectVariables", "{\"variableName\":\"none\"}").getAsJsonObject("body").get("data").toString());
    }

    @Test
    void saysWhatItCannotDo() {
        JsonObject reply = debug("stepIn", "{}");
        assertFalse(reply.get("success").getAsBoolean());
        assertEquals(7, reply.get("request_seq").getAsInt());
        assertTrue(reply.get("message").getAsString().contains("stepIn"));
        assertEquals("[]", debug("setBreakpoints", "{\"breakpoints\":[{\"line\":1}]}").getAsJsonObject("body").get("breakpoints").toString());
    }
}
