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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The python profile: what it checks before downloading, and, where there's a Python to try it with, that it works. */
class PythonProfileTest {

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @BeforeEach
    void searchOnlyTheTempDir() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
    }

    private void failToLoad() {
        evaluator.eval("pythonCommand = '/no/such/python'");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'python'"));
        assertTrue(e.getMessage().startsWith("can't run Python as '/no/such/python'. Name one before loading this profile, with profileSettings 'python', command:"), e.getMessage());
    }

    @Test
    void aMissingPythonIsReportedBeforeDownloading() {
        failToLoad();
    }

    @Test
    void pythonCellsBecomeOneLineOfGroovy() {
        failToLoad(); // but only after defining PythonCell
        evaluator.eval("cell = { PythonCell.rewrite(it) }");
        assertEquals("[1 + 1]", evaluator.eval("cell('1 + 1').toString()"));
        assertEquals("[PythonSession.run('print(\"$a\")\\nb = 1', [:]); HIDDEN]", evaluator.eval("cell('%%python\\nprint(\"$a\")\\nb = 1').toString()"));
        assertEquals("[PythonSession.run('x', [a: a, b: b]); c = PythonSession.value('c'); HIDDEN]", evaluator.eval("cell('%%python -i a, b -o c\\r\\nx').toString()"));
        assertEquals("[PythonSession.run('', [:]); HIDDEN]", evaluator.eval("cell('%%python').toString()"));
        assertEquals("[%%pythonic\\n1]", evaluator.eval("cell('%%pythonic\\n1').toString().replace('\\n', '\\\\n')"));
        for (String options : new String[] {"-x a", "a", "-i a.b"}) {
            assertThrows(IllegalArgumentException.class, () -> evaluator.eval("cell('%%python " + options + "\\n1')"), options);
        }
    }

    // Downloads from Maven Central, and loads the python on the PATH into this JVM, which works once: hence one test
    @Test
    @EnabledIfEnvironmentVariable(named = "GROOVY_JUPYTER_PYTHON_TESTS", matches = "true")
    void valuesPassBetweenGroovyAndPython() {
        evaluator.eval("profile 'python'");
        evaluator.eval("rows = GQ { from r in [[n: 1, name: 'caf\u00e9 \uD83C\uDF4E'], [n: 2, name: null]] select r.n, r.name }\n"
                + "when = java.time.LocalDate.of(2026, 1, 2); odd = [1.5, Double.NaN, true, \"${1 + 1}\"] as Object[]");
        evaluator.evalCell("%%python -i rows, when, odd -o total, back\n"
                + "total = sum(r['n'] for r in rows)\nback = {'rows': rows, 'when': when, 'odd': odd, 'pair': (1, float('inf'))}", "PythonCell1");
        assertEquals(3, evaluator.eval("total"));
        assertEquals("{rows=[{n=1, name=caf\u00e9 \uD83C\uDF4E}, {n=2, name=null}], when=2026-01-02, odd=[1.5, null, true, 2], pair=[1, null]}",
                evaluator.eval("back.toString()"));

        assertEquals(6, evaluator.eval("python('total = total * k', k: 2); fromPython('total')"));
        // in the code itself, which goes to Python another way
        evaluator.evalCell("%%python -o fruit\n# caf\u00e9\nfruit = ['caf\u00e9 \uD83C\uDF4E', len('\uD83C\uDF4E')]", "PythonCell3");
        assertEquals("[caf\u00e9 \uD83C\uDF4E, 1]", evaluator.eval("fruit.toString()"));
        RuntimeException failure = assertThrows(RuntimeException.class, () -> evaluator.evalCell("%%python\n1 / 0", "PythonCell2"));
        assertTrue(failure.getMessage().endsWith("ZeroDivisionError: division by zero"), failure.getMessage());
        failure = assertThrows(RuntimeException.class, () -> evaluator.eval("fromPython('object()')"));
        assertTrue(failure.getMessage().contains("can't pass a value of type object to Groovy"), failure.getMessage());
        assertEquals(6, evaluator.eval("fromPython('total')"));
    }
}
