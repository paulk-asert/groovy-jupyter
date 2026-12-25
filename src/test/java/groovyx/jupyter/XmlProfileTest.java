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
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XmlProfileTest {

    private static final String BAR = "<bar><whisky smoky=\"4\"><name>Ardbeg</name></whisky><whisky smoky=\"1\"><name>Scapa</name></whisky></bar>";

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @BeforeEach
    void load() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.eval("profile 'xml'");
        evaluator.eval("bar = '" + BAR + "'");
    }

    private String show(String code) {
        return String.valueOf(evaluator.eval(code));
    }

    @Test
    void parsesTextFilesAndTheRest() throws Exception {
        Path file = Files.writeString(dir.resolve("bar.xml"), BAR);
        String path = "'" + file.toString().replace('\\', '/') + "'";
        for (String source : new String[]{"bar", "'\\n ' + bar", "'\\uFEFF<?xml version=\"1.0\"?>' + bar", "\"${bar}\"", path, "new File(" + path + ")",
                "java.nio.file.Path.of(" + path + ")", "new File(" + path + ").toURI()", "new File(" + path + ").toURI().toURL()",
                "new File(" + path + ").toURI().toString()", "new StringReader(bar)", "new ByteArrayInputStream(bar.bytes)"}) {
            assertEquals("ArdbegScapa", show("xml.parse(" + source + ").whisky.name.text()"), source);
        }
        assertThrows(java.io.FileNotFoundException.class, () -> evaluator.eval("xml.parse('nope.xml')"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> evaluator.eval("xml.parse(null)")).getMessage().contains("not null"));
    }

    @Test
    void rowsAreAttributesThenTextByName() {
        for (String parse : new String[]{"xml.parse", "xml.slurper.parseText", "xml.parser.parseText"}) {
            evaluator.eval("doc = " + parse + "(bar)");
            assertEquals("[[smoky:4, name:Ardbeg], [smoky:1, name:Scapa]]", show("xml.rows(doc.whisky).toString()"));
            assertEquals("[[smoky:4, name:Ardbeg]]", show("xml.rows(doc.whisky[0]).toString()"));
            assertEquals("[[smoky:1, name:Scapa]]", show("xml.rows(doc.whisky.findAll { it.name.text() == 'Scapa' }).toString()"));
            assertEquals("[[name:Ardbeg], [name:Scapa]]", show("xml.rows(doc.whisky.name).toString()"));
            assertEquals("[]", show("xml.rows(doc.nope).toString()"));

            evaluator.eval("doc = " + parse + "('<r xmlns=\"urn:r\" xmlns:x=\"urn:x\"><a x:n=\"1\"><n>2</n><t>p</t><t>q</t><m>very <b>big</b> one</m>"
                    + "<in k=\"5\"><u>3</u></in><e/></a></r>')");
            assertEquals("[[@n:1, n:2, t:[p, q], m:very big one, in:[k:5, u:3], e:]]", show("xml.rows(doc.a).toString()"));
        }
    }

    @Test
    void rowsAreOnlyForElements() {
        for (String wrong : new String[]{"xml.parse(bar).whisky.@smoky", "'text'", "null", "[1]"}) {
            String message = assertThrows(IllegalArgumentException.class, () -> evaluator.eval("xml.rows(" + wrong + ")"), wrong).getMessage();
            assertTrue(message.startsWith("xml.rows needs elements"), message);
        }
    }

    @Test
    void textIsAllOfTheXml() {
        String whiskies = """
                <whisky smoky="4">
                  <name>Ardbeg</name>
                </whisky>
                <whisky smoky="1">
                  <name>Scapa</name>
                </whisky>""";
        for (String parse : new String[]{"xml.parse", "xml.parser.parseText"}) {
            evaluator.eval("doc = " + parse + "(bar)");
            assertEquals("<bar>\n" + whiskies.indent(2) + "</bar>", evaluator.eval("xml.text(doc)"));
            assertEquals(whiskies, evaluator.eval("xml.text(doc.whisky)"));
            assertEquals(whiskies, evaluator.eval("xml.text(doc.whisky.findAll { true })"));
            assertEquals("", evaluator.eval("xml.text(doc.nope)"));
            assertEquals(true, evaluator.eval("xml.text(xml.parse(xml.text(doc))) == xml.text(doc)"));
            assertEquals(502L, evaluator.eval("xml.text(" + parse + "('<r>' + '<i>1</i>' * 500 + '</r>')).lines().count()"));
        }
        assertTrue(assertThrows(IllegalArgumentException.class, () -> evaluator.eval("xml.text(xml.parse(bar).whisky.@smoky)")).getMessage()
                .startsWith("xml.text needs elements, such as doc.whisky, not attributes"));
    }

    @Test
    void builtElementsAreLikeParsedOnes() {
        evaluator.eval("built = xml.builder.bar(open: 'yes') { ['Ardbeg', 'Scapa'].each { n -> whisky(smoky: 4) { name n } } }");
        assertEquals("[[smoky:4, name:Ardbeg], [smoky:4, name:Scapa]]", show("xml.rows(built.whisky).toString()"));
        assertTrue(show("XmlUtil.serialize(built)").contains("<whisky smoky=\"4\">"));
        assertEquals(List.of(true, true, true), evaluator.eval("[!xml.slurper.is(xml.slurper), !xml.parser.is(xml.parser), !xml.builder.is(xml.builder)]"));
    }
}
