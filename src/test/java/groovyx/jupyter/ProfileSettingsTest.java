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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileSettingsTest {

    private static final String DB = String.join("\n",
            "// a database",
            "// %% settings",
            "private guess() { 'TE' + 'ST' }",
            "leaked = true",
            "setting 'server', 'which database', choices: ['test', 'production'], variable: 'dbServer', property: 'test.db.server', initial: { guess() }",
            "setting 'quiet', 'say less', choices: [true, false], variable: 'dbQuiet', initial: false",
            "setting 'password', 'if it needs one', shown: { '***' }",
            "// %%",
            "if (binding.hasVariable('broken') && broken) throw new IllegalStateException('broken')",
            "\"${setting('server')} ${setting('quiet')} ${setting('password')}\".toString()");

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @BeforeEach
    void searchOnlyTheTempDir() throws IOException {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
        write("db", DB);
        write("plain", "'plain'");
    }

    private void write(String name, String source) throws IOException {
        Files.writeString(dir.resolve(name + ".groovy"), source);
    }

    private String fails(String cell) {
        return assertThrows(RuntimeException.class, () -> evaluator.eval(cell)).getMessage();
    }

    @SuppressWarnings("unchecked")
    private String values(String cell) {
        return ((List<Map<String, Object>>) evaluator.eval(cell)).stream()
                .map(row -> row.get("profile") + "." + row.get("setting") + "=" + row.get("value")).toList().toString();
    }

    @Test
    void defaultsAreWorkedOutAndMatchedToAChoice() {
        assertEquals("test false null", evaluator.eval("profile 'db'"));
    }

    @Test
    void settingBeforeLoading() {
        assertEquals("[db.server=production, db.quiet=true, db.password=null]", values("profileSettings 'db', server: 'Production', quiet: 'true'"));
        assertEquals("production true null", evaluator.eval("profile 'db'"));
    }

    @Test
    void theFirstPlaceWithAValueWins() {
        System.setProperty("test.db.server", "production");
        try {
            assertEquals("[db.server=production, db.quiet=false, db.password=null]", values("profileSettings 'db'"));
            evaluator.eval("dbServer = 'test'; dbQuiet = false");
            assertEquals("[db.server=test, db.quiet=false, db.password=null]", values("profileSettings 'db'"));
            evaluator.eval("dbServer = ''"); // as if it weren't there
            assertEquals("production false null", evaluator.eval("profile 'db'"));
        } finally {
            System.clearProperty("test.db.server");
        }
    }

    @Test
    void nullPutsTheDefaultBack() {
        evaluator.eval("profileSettings 'db', server: 'production', quiet: true");
        assertEquals("[db.server=TEST, db.quiet=true, db.password=null]", values("profileSettings 'db', server: null"));
        assertEquals("test true null", evaluator.eval("profile 'db'"));
    }

    @Test
    void mistakesAreErrorsAndChangeNothing() {
        assertEquals("the db profile has no setting 'servr': there's server, quiet, password", fails("profileSettings 'db', quiet: true, servr: 'test'"));
        assertEquals("the db profile's server can't be prod. The choices: test, production", fails("profileSettings 'db', quiet: true, server: 'prod'"));
        assertEquals("the plain profile has no settings", fails("profileSettings 'plain', quiet: true"));
        assertTrue(fails("profileSettings 'dbx', quiet: true").startsWith("no profile 'dbx'"));
        assertEquals("the db profile's quiet can't be 3 (dbQuiet). The choices: true, false", fails("dbQuiet = 3; profile 'db'"));
        assertEquals("test false null", evaluator.eval("dbQuiet = null; profile 'db'"));
    }

    @Test
    void onceLoadedOnlyWhatItHasCanBeAskedFor() {
        evaluator.eval("profileSettings 'db', server: 'production', password: 'secret'\nprofile 'db'");
        evaluator.eval("dbQuiet = true"); // too late, so not what's shown
        assertEquals("[db.server=production, db.quiet=false, db.password=***]", values("profileSettings 'db', server: 'production', quiet: false"));
        String message = "the db profile has loaded, with %s. To change that, restart the kernel, and set it before loading the profile";
        assertEquals(message.formatted("server: production"), fails("profileSettings 'db', server: 'test'"));
        assertEquals(message.formatted("server: production"), fails("profileSettings 'db', server: null"));
        assertEquals(message.formatted("password: ***"), fails("profileSettings 'db', password: 'other'"));
    }

    @Test
    void aProfileThatFailedCanBeSetDifferently() {
        evaluator.eval("broken = true; profileSettings 'db', server: 'production'");
        assertEquals("broken", fails("profile 'db'"));
        assertEquals("test false null", evaluator.eval("broken = false; profileSettings 'db', server: 'test'; profile 'db'"));
    }

    @Test
    void askingLoadsAndLeavesNothing() {
        evaluator.eval("profileSettings 'db'");
        assertTrue(evaluator.getProfiles().loaded().isEmpty());
        assertFalse(evaluator.getBinding().hasVariable("leaked"));
        evaluator.eval("profile 'db'");
        assertFalse(evaluator.getBinding().hasVariable("leaked"));
    }

    @Test
    void allTheSettingsThereAre() {
        assertEquals("no loaded profile has settings; these have some to set before loading them: "
                + "db, djl, dl4j, duckdb, flink, iceberg, ignite, jitllm, jitnn, jitnn-gpu, monitor, python, spark, spark-connect", evaluator.eval("profile 'plain'; profileSettings()"));
        evaluator.eval("profile 'db'; profileSettings 'duckdb', url: 'jdbc:duckdb:md:?motherduck_token=secret'");
        assertEquals("[db.server=test, db.quiet=false, db.password=null, duckdb.url=jdbc:duckdb:md:]", values("profileSettings()"));
        assertEquals("the plain profile has no settings", evaluator.eval("profileSettings 'plain'"));
    }

    @Test
    void aSettingOfAProfileThatLoadsAnother() throws IOException {
        write("outer", "// %% settings\nsetting 'level', 'how much', initial: 1\n// %%\nprofileSettings 'db', quiet: true\nprofile 'db'\n// %%\nsetting('level')");
        assertEquals(5, evaluator.eval("profileSettings 'outer', level: 5\nprofile 'outer'"));
        assertEquals("[db.server=test, db.quiet=true, db.password=null, outer.level=5]", values("profileSettings()"));
    }

    @Test
    void anotherVersionMayNotHaveIt() throws IOException {
        Files.createDirectories(dir.resolve("lib"));
        Files.writeString(dir.resolve("lib/1.0.groovy"), "'one'");
        Files.writeString(dir.resolve("lib/2.0.groovy"), "// %% settings\nsetting 'level', 'how much'\n// %%\n'two'");
        evaluator.eval("profileSettings 'lib', level: 5");
        assertEquals("the lib profile has no settings", fails("profile 'lib:1.0'"));
        assertEquals("two", evaluator.eval("profile 'lib'"));
    }

    @Test
    void mistakesInAProfile() throws IOException {
        write("late", "setting 'a', 'too late'");
        assertEquals("the late profile should declare 'a' in a cell marked // %% settings", fails("profile 'late'"));
        write("option", "// %% settings\nsetting 'a', 'b', choice: []");
        assertEquals("a setting has no option 'choice': there are choices, env, initial, live, property, shown, variable", fails("profile 'option'"));
        write("early", "// %% settings\nsetting 'a', 'b'\nsetting('a')");
        assertTrue(fails("profile 'early'").startsWith("'a' has no value yet"));
        assertThrows(Exception.class, () -> evaluator.eval("setting('a')"), "a notebook's cells don't have it");
    }

    private static final String ENGINE = String.join("\n",
            "// %% settings",
            "setting 'backend', 'where it runs', choices: ['gpu', 'cpu', 'slow'], variable: 'engineBackend', initial: 'cpu', live: true",
            "setting 'jar', 'which one', initial: 'a'",
            "// %%",
            "enum Where { GPU, CPU, SLOW }",
            "engine = [backend: null, changes: 0, choices: ['cpu', 'slow']]",
            "setting 'backend', choices: { engine.choices }, get: { engine.backend }, note: 'only from now on',",
            "        set: { if (it == 'slow' && engine.stuck) throw new IllegalStateException('stuck'); engine.backend = Where.valueOf(it.toUpperCase()); engine.changes++ }",
            "setting('backend')");

    @Test
    void aLiveSettingCanChangeAtAnyTime() throws IOException {
        write("engine", ENGINE);
        assertEquals("[any time, before loading]", evaluator.eval("profileSettings('engine')*.change.toString()"));
        assertEquals("cpu", evaluator.eval("profile 'engine'"));
        assertEquals("[any time, after a restart]", evaluator.eval("profileSettings('engine')*.change.toString()"));
        assertEquals("[engine.backend=slow, engine.jar=a]", values("profileSettings 'engine', backend: 'Slow', jar: 'a'"));
        assertEquals("SLOW 2", evaluator.eval("\"$engine.backend $engine.changes\".toString()"));
        evaluator.eval("profileSettings 'engine', backend: 'slow'");
        assertEquals(2, evaluator.eval("engine.changes"), "it was that already");
        evaluator.eval("engine.backend = 'CPU'"); // by the library's own means
        assertEquals("[engine.backend=cpu, engine.jar=a]", values("profileSettings()"));
        assertEquals("[engine.backend=slow, engine.jar=a]", values("engineBackend = 'slow'; profileSettings 'engine', backend: null"));
    }

    @Test
    void aLiveSettingSetBeforeLoading() throws IOException {
        write("engine", ENGINE);
        evaluator.eval("profileSettings 'engine', backend: 'slow'");
        assertEquals("slow", evaluator.eval("profile 'engine'"));
    }

    @Test
    void aLiveSettingsChoicesCanChange() throws IOException {
        write("engine", ENGINE);
        evaluator.eval("profileSettings 'engine', backend: 'gpu'");
        assertEquals("the engine profile's backend can't be gpu. The choices: cpu, slow", fails("profile 'engine'"));
        evaluator.eval("profileSettings 'engine', backend: null; profile 'engine'");
        assertEquals("[engine.backend=gpu, engine.jar=a]", values("engine.choices << 'gpu'; profileSettings 'engine', backend: 'gpu'"));
    }

    @Test
    void aRefusedChangeStopsTheLiveOnesToo() throws IOException {
        write("engine", ENGINE);
        evaluator.eval("profile 'engine'");
        assertTrue(fails("profileSettings 'engine', backend: 'slow', jar: 'b'").startsWith("the engine profile has loaded, with jar: a."));
        assertEquals("stuck", fails("engine.stuck = true; profileSettings 'engine', backend: 'slow'"));
        assertEquals("[engine.backend=cpu, engine.jar=a]", values("profileSettings 'engine'"));
    }

    @Test
    void mistakesInALiveSetting() throws IOException {
        write("half", "// %% settings\nsetting 'a', 'b', live: true\n// %%\n1");
        assertEquals("the half profile says 'a' is live, but gives no get and set for it", fails("profile 'half'"));
        write("fixed", "// %% settings\nsetting 'a', 'b'\n// %%\nsetting 'a', get: { 1 }, set: { }");
        assertTrue(fails("profile 'fixed'").startsWith("the fixed profile should declare 'a' with live: true"));
        write("noset", "// %% settings\nsetting 'a', 'b', live: true\n// %%\nsetting 'a', get: { 1 }");
        assertEquals("'a' needs both get and set, as closures", fails("profile 'noset'"));
    }

    @Test
    void theBuiltInProfilesSettings() {
        for (String name : List.of("djl", "dl4j", "duckdb", "flink", "jitnn", "jitnn-gpu", "python", "spark", "spark-connect")) {
            assertFalse(values("profileSettings '" + name + "'").endsWith("=null]"), name);
        }
        for (String version : List.of("4.3", "4.1", "3.5")) {
            assertEquals("[spark.progress=true, spark.ui=false]", values("profileSettings 'spark:" + version + "'"));
        }
        assertEquals("[spark-connect.remote=sc://host]", values("profileSettings 'spark-connect', remote: 'sc://host;token=secret'"));
    }
}
