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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionImportsTest {

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private PrintStream originalErr;

    @BeforeEach
    void setUp() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
        originalErr = System.err;
        System.setErr(new PrintStream(err, true));
    }

    @AfterEach
    void restoreErr() {
        System.setErr(originalErr);
    }

    private void profile(String name, String source) throws IOException {
        Files.writeString(dir.resolve(name + ".groovy"), source);
    }

    @Test
    void aLaterImportOfTheSameNameReplacesTheEarlierOne() {
        assertEquals("java.awt.List", evaluator.eval("import java.awt.List\nList.name"));
        assertEquals("java.util.List", evaluator.eval("import java.util.List\nList.name"));
        assertEquals("java.util.List", evaluator.eval("List.name"));
    }

    @Test
    void codeCompiledEarlierKeepsItsClass() {
        evaluator.eval("import java.awt.List\nawtName = { -> List.name }");
        evaluator.eval("import java.util.List");
        assertEquals("java.awt.List", evaluator.eval("awtName()"));
        assertEquals("java.util.List", evaluator.eval("List.name"));
    }

    @Test
    void importsAreRememberedHoweverTheyAreWritten() {
        evaluator.eval("import java.util.concurrent.TimeUnit // a comment");
        evaluator.eval("import java.util.zip.CRC32; import java.util.jar.JarFile");
        evaluator.eval("import java.nio.charset .*");
        evaluator.eval("import static java.util.Map.Entry.comparingByKey as byKey /* another */; x = 1");
        assertEquals("DAYS CRC32 JarFile UTF-8", String.valueOf(evaluator.eval(
                "\"$TimeUnit.DAYS $CRC32.simpleName $JarFile.simpleName $StandardCharsets.UTF_8\"")));
        assertTrue(evaluator.eval("byKey()") instanceof java.util.Comparator);
        evaluator.eval("text = \"\"\"\nimport java.security.KeyStore\n\"\"\"");
        assertThrows(Exception.class, () -> evaluator.eval("KeyStore"), "only text");
    }

    @Test
    void aCellThatLoadsAProfileKeepsItsOwnImports() throws IOException {
        profile("dates", "import java.util.zip.CRC32");
        evaluator.eval("import java.util.concurrent.TimeUnit\nprofile 'dates'");
        assertEquals("TimeUnit CRC32", String.valueOf(evaluator.eval("\"$TimeUnit.simpleName $CRC32.simpleName\"")));
    }

    @Test
    void aliasesLetBothStay() {
        evaluator.eval("import java.awt.List");
        evaluator.eval("import java.util.List as UList");
        assertEquals(List.of("java.awt.List", "java.util.List"), evaluator.eval("[List.name, UList.name]"));
    }

    @Test
    void staticImportsOfTheSameNameReplaceToo() {
        evaluator.eval("import static java.lang.Math.PI as C");
        evaluator.eval("import static java.lang.Math.E as C");
        assertEquals(Math.E, evaluator.eval("C"));
    }

    @Test
    void aFailedCellRemembersNoImports() {
        evaluator.eval("import java.awt.List");
        assertThrows(Exception.class, () -> evaluator.eval("import java.util.List\nthrow new IllegalStateException()"));
        assertEquals("java.awt.List", evaluator.eval("List.name"));
    }

    @Test
    void aProfileImportYieldsToTheSessionsButItsOwnCellsSeeIt() throws IOException {
        profile("lists", "import java.util.List\nfirst = List.name\n// %%\nsecond = List.name");
        evaluator.eval("import java.awt.List");
        evaluator.eval("profile 'lists'");
        assertEquals("java.util.List", evaluator.eval("first"));
        assertEquals("java.util.List", evaluator.eval("second"));
        assertEquals("java.awt.List", evaluator.eval("List.name"));
        String note = err.toString();
        assertTrue(note.contains("List stays java.awt.List (cell)"), note);
        assertTrue(note.contains("import java.util.List as ListsList"), note);
    }

    @Test
    void aProfileImportOfAFreeNameIsKept() throws IOException {
        profile("dates", "import java.time.LocalDate");
        evaluator.eval("profile 'dates'");
        assertEquals("java.time.LocalDate", evaluator.eval("LocalDate.name"));
    }

    @Test
    void aCellImportReplacesAProfileImport() throws IOException {
        profile("lists", "import java.util.List");
        evaluator.eval("profile 'lists'");
        assertEquals("java.awt.List", evaluator.eval("import java.awt.List\nList.name"));
        assertEquals("java.awt.List", evaluator.eval("List.name"));
    }

    @Test
    void theFirstProfileToClaimANameKeepsIt() throws IOException {
        profile("awt", "import java.awt.List");
        profile("util", "import java.util.List");
        evaluator.eval("profile 'awt', 'util'");
        assertEquals("java.awt.List", evaluator.eval("List.name"));
        assertTrue(err.toString().contains("(profile 'awt')"), err.toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void importsListsWhatLaterCellsGetAndWhereFrom() throws IOException {
        profile("dates", "import java.time.LocalDate");
        evaluator.eval("import java.awt.List\nimport static java.lang.Math.max\nimport java.util.concurrent.*");
        evaluator.eval("profile 'dates'");
        evaluator.eval("import java.util.List");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) evaluator.eval("imports()");
        assertEquals(List.of(
                Map.of("name", "static max", "import", "import static java.lang.Math.max", "from", "cell"),
                Map.of("name", "java.util.concurrent.*", "import", "import java.util.concurrent.*", "from", "cell"),
                Map.of("name", "LocalDate", "import", "import java.time.LocalDate", "from", "profile 'dates'"),
                Map.of("name", "List", "import", "import java.util.List", "from", "cell")), rows);
    }
}
