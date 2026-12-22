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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotebookRunnerTest {

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    private String notebook(String name, String language, String... cells) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, "{'nbformat':4,'metadata':{'kernelspec':{'language':'".replace('\'', '"') + language + "\"}},\"cells\":["
                + String.join(",", cells) + "]}");
        return "runNotebook '" + file.toString().replace('\\', '/') + "'";
    }

    private static String code(String... lines) {
        return "{\"cell_type\":\"code\",\"source\":[" + java.util.Arrays.stream(lines)
                .map(line -> "\"" + line.replace("\"", "\\\"") + "\\n\"").collect(java.util.stream.Collectors.joining(",")) + "]}";
    }

    @Test
    void carriesVariablesMethodsClassesAndImports() throws IOException {
        String run = notebook("my setup.ipynb", "groovy",
                "{\"cell_type\":\"markdown\",\"source\":\"# not code\"}",
                code("import java.util.concurrent.atomic.AtomicInteger", "def base = 40"),
                code("class Pair { int a, b }", "int plus(int n) { base + n }"),
                "{\"cell_type\":\"code\",\"source\":\"plus(2)\"}");
        assertEquals(42, evaluator.eval(run));
        assertEquals(43, evaluator.eval("new AtomicInteger(plus(new Pair(a: 3).a)).get()"));
    }

    @Test
    void runsAgainWhenAskedAgain() throws IOException {
        String run = notebook("count.ipynb", "groovy", code("count = (binding.hasVariable('count') ? count : 0) + 1"));
        evaluator.eval(run);
        assertEquals(2, evaluator.eval(run));
    }

    @Test
    void refusesANotebookThatRunsItself() throws IOException {
        String self = dir.resolve("loop.ipynb").toString().replace('\\', '/');
        String run = notebook("loop.ipynb", "groovy", code("runNotebook '" + self + "'"));
        assertTrue(assertThrows(IllegalStateException.class, () -> evaluator.eval(run)).getMessage().contains("runs itself"));
    }

    @Test
    void refusesOtherLanguagesAndMissingFiles() throws IOException {
        String python = notebook("py.ipynb", "python", code("print('hi')"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> evaluator.eval(python)).getMessage().contains("python notebook"));
        assertThrows(IllegalArgumentException.class, () -> evaluator.eval("runNotebook 'nowhere.ipynb'"));
    }

    @Test
    void acceptsANotebookThatDoesNotNameItsLanguage() {
        assertEquals(List.of("1"), NotebookRunner.codeCells("{\"cells\":[{\"cell_type\":\"code\",\"source\":\"1\"}]}", "x"));
    }
}
