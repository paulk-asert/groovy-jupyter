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

import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the choco profile shows its types, and its operators. Downloads the library, about 8 MB, if it isn't cached. */
@Tag("network")
class ChocoProfileTest {

    @TempDir
    static Path dir;

    private static GroovyKernel kernel;

    @BeforeAll
    static void load() {
        kernel = GroovyKernel.builder().build();
        kernel.onStartup(); // which the profile adds its renderers to
        kernel.getEvaluator().getProfiles().searchPath().clear();
        kernel.getEvaluator().getProfiles().searchPath().add(dir);
        shown("profile 'choco'");
    }

    @AfterAll
    static void close() throws IOException {
        kernel.onShutdown(false);
        kernel.getEvaluator().getClassLoader().close();
    }

    private static DisplayData shown(String cell) {
        return kernel.evalBuilder(cell).resolveMagics().renderResults().eval();
    }

    private static String text(String cell) {
        DisplayData out = shown(cell);
        assertFalse(out.hasDataForType(MIMEType.TEXT_HTML), cell);
        return String.valueOf(out.getData(MIMEType.TEXT_PLAIN));
    }

    private static void assertTable(String cell, String... rows) {
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < rows.length; i++) {
            String tag = i == 0 ? "th" : "td";
            expected.append(i == 0 ? "<table><thead>" : "").append("<tr>");
            List.of(rows[i].split("\\|")).forEach(value -> expected.append("<" + tag + ">" + value + "</" + tag + ">"));
            expected.append("</tr>").append(i == 0 ? "</thead><tbody>" : "");
        }
        assertEquals(expected + "</tbody></table>", String.valueOf(shown(cell).getData(MIMEType.TEXT_HTML)), cell);
    }

    /** A cell that ends with {@code result}, after a model with a few variables. */
    private static String with(String result) {
        return """
                model = new Model('demo')
                (a, b) = ['a', 'b'].collect { model.intVar(it, 1, 3) }
                """ + result;
    }

    private static String html(String cell) {
        return String.valueOf(shown(cell).getData(MIMEType.TEXT_HTML));
    }

    @Test
    void solutionsAreRowsOfATable() {
        assertTable(with("a.lt(b).post()\nmodel.solver.findAllSolutions()"), "a|b", "1|2", "1|3", "2|3");
        assertTable(with("a.lt(b).post()\nmodel.solver.findAllSolutions() as Solution[]"), "a|b", "1|2", "1|3", "2|3");
        assertTable(with("a.lt(b).post()\nmodel.solver.findSolution()"), "variable|value", "a|1", "b|2");
        assertEquals("[]", text(with("a.gt(3).post()\nmodel.solver.findAllSolutions()")));
    }

    @Test
    void variablesChocoMakesForItselfAreLeftOut() {
        assertTable(with("(a * b).eq(9).post()\nmodel.solver.findAllSolutions()"), "a|b", "3|3");
        assertTrue(html(with("(a * b).eq(9).post()\nmodel")).contains("that Choco made for its own use"));
        // but not if there's nothing else to show
        assertTrue(html("model = new Model()\nmodel.intVar(1, 1 + 1)\nmodel.solver.findSolution()").contains("<td>IV_"));
    }

    @Test
    void solutionsCanHaveSetsAndRealNumbers() {
        assertTable("model = new Model()\nmodel.setVar('s', [1] as int[], [1, 2] as int[])\nmodel.realVar('r', 1.5d)\n"
                + "model.boolVar('t').eq(1).post()\nmodel.solver.findAllSolutions()", "s|t", "[1, 2]|1", "[1]|1");
    }

    @Test
    void variablesShowWhatTheyCouldBe() {
        assertTable(with("[a, b]"), "variable|values", "a|{1..3}", "b|{1..3}");
        assertTable(with("model.intVarArray('q', 2, 0, 5)"), "variable|values", "q[0]|{0..5}", "q[1]|{0..5}");
        assertEquals("a = {1..3}", text(with("a")));
        assertEquals("<table><tbody><tr><td>{0..5}</td><td>{0..5}</td></tr></tbody></table>", html("new Model().intVarMatrix('g', 1, 2, 0, 5)"));
    }

    @Test
    void aModelShowsItsVariablesAndConstraints() {
        String html = html(with("model.allDifferent(a, b).post()\nmodel.arithm(a, '>', 1).post()\nmodel.setObjective(Model.MAXIMIZE, b)\nmodel"));
        assertTrue(html.startsWith("<p>demo: maximize b, with 2 variables and 2 constraints</p>"), html);
        assertTrue(html.contains("<td>b</td><td>{1..3}</td>"), html);
        assertTrue(html.contains("<td>ALLDIFFERENT</td><td>a, b</td>"), html);
        assertTrue(html(with("model.allDifferent((a + 2).intVar(), (b - 1).intVar()).post()\nmodel")).contains("<td>a + 2, b - 1</td>"));
        assertTrue(html.contains("<td>ARITHM</td><td>a &gt;= 2</td>"), html);
    }

    @Test
    void aSolverShowsItsStatistics() {
        String html = html(with("model.setObjective(Model.MAXIMIZE, b)\nwhile (model.solver.solve()) { }\nmodel.solver"));
        assertTrue(html.contains("<td>search</td><td>terminated</td>"), html);
        assertTrue(html.contains("<td>best so far</td><td>3</td>"), html);
        assertTrue(html(with("model.solver.measures")).contains("<td>solutions</td><td>0</td>"));
    }

    @Test
    void operatorsBuildExpressions() {
        String solve = "\nmodel.solver.findAllSolutions().collect { [it.getIntVal(a), it.getIntVal(b)] }.sort { it.toString() }";
        assertEquals("[[1, 3], [2, 1]]", text(with("(2 * a + b - 1).eq(4).post()" + solve)));
        assertEquals("[[1, 2], [2, 1]]", text(with("(10 - a - b).eq(7).post()" + solve)));
        assertEquals("[[3, 3]]", text(with("(a ** 2 * b).eq(27).post()" + solve)));
        assertEquals("[[1, 1], [2, 2], [2, 3]]", text(with("(-a + 1).eq(-(b / 2)).post()" + solve)));
        assertEquals("[[3, 2]]", text(with("(a % 3).eq(0).post()\n[a, b].sum().eq(5).post()" + solve)));
        assertEquals("7", text("1 + 2 * 3"));
    }
}
