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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the eclipse-collections profile shows its types. Downloads the library, about 13 MB, if it isn't cached. */
@Tag("network")
class EclipseCollectionsProfileTest {

    @TempDir
    static Path dir;

    private static GroovyKernel kernel;

    @BeforeAll
    static void load() {
        kernel = GroovyKernel.builder().build();
        kernel.onStartup(); // which the profile adds its renderers to
        kernel.getEvaluator().getProfiles().searchPath().clear();
        kernel.getEvaluator().getProfiles().searchPath().add(dir);
        shown("profile 'eclipse-collections'");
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

    @ParameterizedTest
    @CsvSource({"mutable", "immutable"})
    void bagsShowTheirCounts(String kind) {
        assertTable("Bags." + kind + ".with('a', 'b', 'b', 'c', 'b', 'c')", "item|count", "b|3", "c|2", "a|1");
        assertTable("SortedBags." + kind + ".with('a', 'b', 'b')", "item|count", "a|1", "b|2"); // in its own order
        assertTable("IntBags." + kind + ".with(7, 8, 8)", "item|count", "8|2", "7|1");
        assertTable("BooleanBags." + kind + ".with(true, true, false)", "item|count", "true|2", "false|1");
        assertTable("Bags." + kind + ".empty()", "item|count");
        assertEquals("{a=2}", shown("Bags." + kind + ".with('a', 'a')").getData(MIMEType.TEXT_PLAIN));
        assertEquals("{a=2, b=1}", shown("SortedBags." + kind + ".with('b', 'a', 'a')").getData(MIMEType.TEXT_PLAIN));
        assertEquals("{7=2}", shown("IntBags." + kind + ".with(7, 7)").getData(MIMEType.TEXT_PLAIN));
        assertTable("Lists." + kind + ".with('a', 'bb', 'cc').countBy({ it.size() } as Function)", "item|count", "2|2", "1|1");
    }

    @ParameterizedTest
    @CsvSource({"mutable", "immutable"})
    void multimapsShowEachKeysValues(String kind) {
        assertTable("Lists." + kind + ".with('a', 'bb', 'cc').groupBy({ it.size() } as Function)", "key|values", "1|[a]", "2|[bb, cc]");
        assertTable("Lists." + kind + ".with('<b>').groupByEach { it.toList() }.selectKeysValues { k, v -> k == '<' }", "key|values", "&lt;|[&lt;b&gt;]");
        assertTable("Sets." + kind + ".with('a').groupBy({ 1 } as Function)", "key|values", "1|[a]");
    }

    @ParameterizedTest
    @CsvSource({"mutable", "immutable"})
    void partitionsShowBothSides(String kind) {
        String cell = "Lists." + kind + ".with(1, 2, 3).partition { it > 1 }";
        assertTable(cell, "partition|values", "selected|[2, 3]", "rejected|[1]");
        assertEquals("selected: [2, 3]\nrejected: [1]", shown(cell).getData(MIMEType.TEXT_PLAIN));
    }

    @ParameterizedTest
    @CsvSource({"mutable", "immutable"})
    void primitiveMapsShowAsMapsDo(String kind) {
        assertTable("ObjectIntMaps." + kind + ".empty()" + (kind.equals("mutable") ? ".withKeyValue" : ".newWithKeyValue") + "('a', 1)", "key|value", "a|1");
        assertTable("IntObjectMaps." + kind + ".of(1, 'a')", "key|value", "1|a");
        assertTable("IntIntMaps." + kind + ".of(1, 2)", "key|value", "1|2");
        assertTable("ObjectBooleanMaps." + kind + ".of('a', true)", "key|value", "a|true");
        assertTable("Maps." + kind + ".of('a', 1)", "key|value", "a|1");
        assertTable("BiMaps." + kind + ".of('a', 1).inverse()", "key|value", "1|a");
    }

    @ParameterizedTest
    @CsvSource({"mutable", "immutable"})
    void primitiveCollectionsShowAsArraysDo(String kind) {
        assertEquals("[1, 2]", text("IntLists." + kind + ".with(1, 2)"));
        assertEquals("[1.5]", text("DoubleSets." + kind + ".with(1.5d)"));
        assertEquals("[]", text("LongLists." + kind + ".empty()"));
        assertEquals("[true]", text("BooleanLists." + kind + ".with(true)"));
        assertEquals("[2, 1]", text("IntStacks." + kind + ".with(1, 2)"));
        assertEquals("[a, b]", text("CharLists." + kind + ".with('a' as char, 'b' as char)"));
        shown("displaySettings decimals: 2");
        try {
            assertEquals("[1.23, 2.00]", text("DoubleLists." + kind + ".with(1.234d, 2d)"));
        } finally {
            shown("displaySettings decimals: null");
        }
    }

    @Test
    void longOnesAreCutShort() {
        String many = text("IntInterval.oneTo(1000000000)"); // more than would fit in memory
        assertTrue(many.startsWith("[1, 2, 3, ") && many.endsWith(", 99, 100, … (1000000000 in all)]"), many);
        assertTrue(text("IntInterval.oneTo(100)").endsWith(", 99, 100]"));
    }

    @Test
    void stringsAndListsStayAsTheyWere() {
        assertEquals("hi there", text("Strings.asChars('hi there')"));
        assertEquals("[a, b]", text("Lists.immutable.with('a', 'b')"));
        assertEquals("[a, b]", text("Sets.immutable.with('a', 'b')"));
        assertTable("record P(String n) {}\nSets.immutable.with(new P('x'))", "n", "x");
    }
}
