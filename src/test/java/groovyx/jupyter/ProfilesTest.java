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
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class ProfilesTest {

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @BeforeEach
    void searchOnlyTheTempDir() {
        // keep the developer's own ~/.groovy-jupyter/profiles out of it
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
    }

    private void write(String name, String source) throws IOException {
        Files.writeString(dir.resolve(name + ".groovy"), source);
    }

    private static final String GREET = String.join("\n",
            "// says hello",
            "def scratch = 'stays local'",
            "greeting = 'hello'",
            "loads = (binding.hasVariable('loads') ? loads : 0) + 1",
            "String shout(String s) { s.toUpperCase() }",
            "// %%",
            "import java.util.concurrent.atomic.AtomicInteger",
            "\"loaded $greeting\"");

    @Test
    void loadsCellsIntoTheSession() throws IOException {
        write("greet", GREET);
        assertEquals("loaded hello", String.valueOf(evaluator.eval("profile 'greet'")));
        assertEquals("hello", evaluator.eval("greeting"));
        assertEquals("HI", evaluator.eval("shout 'hi'"));
        assertEquals(3, evaluator.eval("new AtomicInteger(3).get()"));
    }

    @Test
    void defStaysLocalToTheProfileCell() throws IOException {
        write("greet", GREET);
        evaluator.eval("profile 'greet'");
        assertFalse(evaluator.getBinding().hasVariable("scratch"));
    }

    @Test
    void loadingTwiceIsANoOp() throws IOException {
        write("greet", GREET);
        evaluator.eval("profile 'greet'");
        assertEquals("already loaded: greet", evaluator.eval("profile 'greet'"));
        assertEquals(1, evaluator.eval("loads"));
    }

    @Test
    void aLaterCellCompilesAfterAnEarlierOneRan() throws IOException {
        // cell 1 grows the classpath; cell 2 imports from it, which would not compile as one script
        Path lib = dir.resolve("lib");
        Files.createDirectories(lib.resolve("demo"));
        Files.writeString(lib.resolve("demo/Answer.groovy"), "package demo\nclass Answer { static int get() { 42 } }");
        write("grow", "this.class.classLoader.addClasspath('" + lib.toString().replace('\\', '/') + "')\n"
                + "// %%\nimport demo.Answer\nAnswer.get()");
        assertEquals(42, evaluator.eval("profile 'grow'"));
        assertEquals(42, evaluator.eval("Answer.get()"));
    }

    @Test
    void profilesLoadOtherProfiles() throws IOException {
        write("greet", GREET);
        write("outer", "profile 'greet'\n// %%\n\"outer after $greeting\"");
        assertEquals("outer after hello", String.valueOf(evaluator.eval("profile 'outer'")));
        assertEquals(List.of("greet", "outer"), List.copyOf(evaluator.getProfiles().loaded()));
    }

    @Test
    void aProfileThatLoadsItselfFails() throws IOException {
        write("loop", "profile 'loop'");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'loop'"));
        assertTrue(e.getMessage().contains("loads itself"), e.getMessage());
    }

    @Test
    void aFailedProfileIsNotMarkedLoaded() throws IOException {
        write("flaky", "if (!binding.hasVariable('ready')) throw new IllegalStateException('not ready')\n'ok'");
        assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'flaky'"));
        evaluator.eval("ready = true");
        assertEquals("ok", evaluator.eval("profile 'flaky'"));
    }

    @Test
    void aProfileDoesNotReplaceAVariableOfYours() throws IOException {
        write("tool", "// a tool\nprovides 'tool'\n// %%\nif (binding.hasVariable('fail')) { tool = 'half done'; throw new IOException('oops') }\ntool = 'theirs'");
        evaluator.eval("tool = 'mine'");
        String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'tool'")).getMessage();
        assertTrue(message.contains("you already have a variable called that") && message.contains("tool = null"), message);
        assertEquals("mine", evaluator.eval("tool"));

        // what it set before it failed isn't yours, so it can be tried again
        evaluator.eval("tool = null\nfail = true");
        assertThrows(IOException.class, () -> evaluator.eval("profile 'tool'"));
        evaluator.getBinding().getVariables().remove("fail");
        assertEquals("theirs", evaluator.eval("profile 'tool'"));
        assertEquals("already loaded: tool", evaluator.eval("tool = 'mine now'\nprofile 'tool'"));
    }

    @Test
    void aProfileCanUseAVariableOfYoursThatSuitsIt() throws IOException {
        write("tool", "provides('tool') { it instanceof Number }\nif (tool == 3) throw new IOException('oops')\ntool");
        evaluator.eval("def tool() { 1 }");
        String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'tool'")).getMessage();
        assertTrue(message.contains("already have a method called that"), message);
        evaluator.eval("tool = 3");
        assertThrows(IOException.class, () -> evaluator.eval("profile 'tool'"));
        assertEquals(3, evaluator.eval("tool")); // still there
        assertEquals(7, evaluator.eval("tool = 7\nprofile 'tool'"));
    }

    @Test
    void sparkFlinkAndTheRestCheckTheirNamesBeforeDownloading() {
        evaluator.getProfiles().searchPath().clear();
        for (String[] each : new String[][]{{"spark", "spark"}, {"spark-connect", "spark"}, {"flink", "flink"}, {"wayang", "wayang"}, {"duckdb", "duckdb"}, {"datafusion", "datafusion"}, {"iceberg", "iceberg"}, {"jitllm", "jitllm"}, {"imagej", "ij"},
                {"widgets", "slider"}, {"widgets", "interact"}, {"python", "python"}, {"plotly", "displayPlotly"}, {"jfreechart", "chartPicture"},
                {"slf4j-fallback", "logLevel"}, {"xml", "xml"}, {"monitor", "monitor"}}) {
            evaluator.eval(each[1] + " = 'mine'");
            String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile '" + each[0] + "'")).getMessage();
            evaluator.eval(each[1] + " = null");
            assertTrue(message.startsWith("the " + each[0] + " profile calls what it adds " + each[1]), message);
        }
    }

    @Test
    void unknownProfilesListWhatIsAvailable() throws IOException {
        write("greet", GREET);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> evaluator.eval("profile 'nope'"));
        assertTrue(e.getMessage().contains("greet, beakerx, choco, datafusion, dflib, djl, dl4j, duckdb, eclipse-collections, flink, groovy-contracts, groovy-dateutil, groovy-fx, groovy-jmx, groovy-templates, groovy-toml, groovy-typecheckers, groovy-yaml, iceberg, imagej, javafx, jfreechart, jitllm, jitnn, jitnn-gpu, log4j-quiet, matrix, monitor, plotly, python, slf4j-fallback, slf4j-quiet, smile, spark, spark-connect, tablesaw, tribuo, wayang, widgets, xchart, xml"), e.getMessage());
    }

    @Test
    void loadsAFileByPath() throws IOException {
        Path file = dir.resolve("elsewhere/custom.groovy");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "custom = 7");
        evaluator.eval("profile '" + file.toString().replace('\\', '/') + "'");
        assertEquals(7, evaluator.eval("custom"));
        assertTrue(evaluator.getProfiles().loaded().contains("custom"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void profilesListsUserProfilesFirstAndTheyReplaceBuiltIns() throws IOException {
        write("spark", "// my own spark\n'mine'");
        write("greet", GREET);
        evaluator.eval("profile 'greet'");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) evaluator.eval("profiles()");
        assertEquals(List.of("greet", "spark", "beakerx", "choco", "datafusion", "dflib", "djl", "dl4j", "duckdb", "eclipse-collections", "flink", "groovy-contracts", "groovy-dateutil", "groovy-fx", "groovy-jmx", "groovy-templates", "groovy-toml", "groovy-typecheckers", "groovy-yaml", "iceberg", "imagej", "javafx", "jfreechart", "jitllm", "jitnn", "jitnn-gpu", "log4j-quiet", "matrix", "monitor", "plotly", "python", "slf4j-fallback", "slf4j-quiet", "smile", "spark-connect", "tablesaw", "tribuo", "wayang", "widgets", "xchart", "xml"),
                rows.stream().map(r -> r.get("profile")).toList());
        assertEquals("says hello", rows.get(0).get("description"));
        assertEquals("unversioned", rows.get(0).get("loaded"));
        assertEquals("my own spark", rows.get(1).get("description"));
        assertEquals("", rows.get(1).get("loaded"));
        assertEquals("built-in", rows.get(2).get("from"));
        // an unversioned request gets the user's file; a versioned one still finds the built-in
        assertEquals("built-in", evaluator.getProfiles().resolve("spark:4.3").from());
        assertEquals("mine", evaluator.eval("profile 'spark'"));
    }

    @Test
    void sparkHasTheVersionIcebergNeedsToo() throws IOException {
        assertEquals("4.1.4", evaluator.getProfiles().resolve("spark:4.1").version());
        assertEquals("4.3.0", evaluator.getProfiles().resolve("spark").version());
    }

    @Test
    void startupProfilesLoadBeforeTheFirstCell() throws IOException {
        write("greet", GREET);
        GroovyEvaluator started;
        System.setProperty("groovy.jupyter.profile", "greet");
        try {
            started = new GroovyEvaluator();
        } finally {
            System.clearProperty("groovy.jupyter.profile");
        }
        started.getProfiles().searchPath().clear();
        started.getProfiles().searchPath().add(dir);
        assertEquals("HELLO", started.eval("shout greeting"));
        assertEquals(1, started.eval("loads"));
    }

    @Test
    void interruptsStillReachACellAfterANestedProfileLoad() throws Exception {
        write("greet", GREET);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread runner = new Thread(() -> {
            try {
                evaluator.eval("profile 'greet'\ni = 0\nwhile (true) { i++ }");
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        runner.start();
        Thread.sleep(800);
        evaluator.interruptEval();
        runner.join(10_000);
        assertFalse(runner.isAlive());
        assertInstanceOf(InterruptedException.class, thrown.get());
    }

    @Test
    void builtInProfilesParseAndDescribeThemselves() {
        assertFalse(Profiles.builtIns().isEmpty());
        Profiles.builtIns().forEach((name, versions) -> versions.forEach(version -> {
            String source = Profiles.readBuiltIn(name, version);
            assertFalse(Profiles.description(source).isEmpty(), name);
            List<String> cells = Profiles.parse(source).stream().map(Profiles.Cell::source).toList();
            assertTrue(cells.size() > 1, name);
            for (String cell : cells) {
                assertEquals(GroovyEvaluator.Syntax.COMPLETE, evaluator.checkSyntax(cell), name + ":\n" + cell);
            }
        }));
    }

    @Test
    void aBuiltInProfileUsesAnothersClassesOnlyInALaterCell() {
        // a cell is compiled before it runs, so before a profile that it loads has defined anything
        Pattern loads = Pattern.compile("(?m)^\\s*profile '([\\w-]+)");
        Pattern defines = Pattern.compile("(?m)^class (\\w+)");
        Profiles.builtIns().forEach((name, versions) -> versions.forEach(version -> {
            for (Profiles.Cell cell : Profiles.parse(Profiles.readBuiltIn(name, version))) {
                loads.matcher(cell.source()).results().map(m -> m.group(1)).forEach(other ->
                        Profiles.builtIns().get(other).forEach(v -> defines.matcher(Profiles.readBuiltIn(other, v)).results().forEach(m ->
                                assertFalse(Pattern.compile("\\b" + m.group(1) + "\\b").matcher(cell.source()).find(),
                                        name + " uses " + m.group(1) + " in the cell that loads " + other))));
            }
        }));
    }

    // ---- versions: lib has 4.2.0, 4.10.0, a 4.10.1 release candidate and a 5.0.0 preview

    private void writeLib() throws IOException {
        for (String version : List.of("4.2.0", "4.10.0", "4.10.1-rc1", "5.0.0-preview1")) {
            Files.createDirectories(dir.resolve("lib"));
            Files.writeString(dir.resolve("lib/" + version + ".groovy"),
                    "// lib " + version + "\nlibVersion = '" + version + "'\n'lib " + version + "'");
        }
    }

    private String resolved(String request) {
        return evaluator.getProfiles().resolve(request).version();
    }

    @Test
    void theNewestReleaseIsPickedNumericallyNotAlphabetically() throws IOException {
        writeLib();
        assertEquals("4.10.0", resolved("lib"));
    }

    @Test
    void aVersionPrefixMatchesWholeSegments() throws IOException {
        writeLib();
        assertEquals("4.10.0", resolved("lib:4"));
        assertEquals("4.2.0", resolved("lib:4.2"));
        assertEquals("4.10.0", resolved("lib:4.10"));
        assertEquals("4.2.0", resolved("lib:4.2.0"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> resolved("lib:4.1"));
        assertTrue(e.getMessage().contains("no lib profile matches 4.1; versions: 4.2.0, 4.10.0, 4.10.1-rc1, 5.0.0-preview1"),
                e.getMessage());
    }

    @Test
    void preReleasesOnlyWhenAskedForOrNothingElseMatches() throws IOException {
        writeLib();
        assertEquals("4.10.1-rc1", resolved("lib:4.10.1"));
        assertEquals("4.10.1-rc1", resolved("lib:4.10.1-rc1"));
        assertEquals("5.0.0-preview1", resolved("lib:5"));
    }

    @Test
    void loadingAVersionThenAskingAgain() throws IOException {
        writeLib();
        assertEquals("lib 4.2.0", evaluator.eval("profile 'lib:4.2'"));
        assertEquals("already loaded: lib", evaluator.eval("profile 'lib'"));
        assertEquals("already loaded: lib:4.2.0", evaluator.eval("profile 'lib:4.2.0'"));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'lib:4.10'"));
        assertTrue(e.getMessage().contains("lib:4.2.0 is already loaded"), e.getMessage());
        assertEquals("4.2.0", evaluator.eval("libVersion"));
    }

    @Test
    void versionsAsNamedArguments() throws IOException {
        writeLib();
        write("greet", GREET);
        assertEquals(List.of("loaded hello", "lib 4.2.0"),
                ((List<?>) evaluator.eval("profile 'greet', lib: 4.2")).stream().map(String::valueOf).toList());
    }

    @Test
    void anUnversionedFileIsPreferredUnlessAVersionIsAsked() throws IOException {
        writeLib();
        write("lib", "'my lib'");
        assertEquals(null, resolved("lib"));
        assertEquals("4.2.0", resolved("lib:4.2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void profilesShowsVersions() throws IOException {
        writeLib();
        evaluator.eval("profile 'lib:4.2'");
        Map<String, Object> lib = ((List<Map<String, Object>>) evaluator.eval("profiles()")).get(0);
        assertEquals("lib", lib.get("profile"));
        assertEquals("4.10.0", lib.get("version"));
        assertEquals("4.2.0, 4.10.0, 4.10.1-rc1, 5.0.0-preview1", lib.get("versions"));
        assertEquals("lib 4.10.0", lib.get("description"));
        assertEquals("4.2.0", lib.get("loaded"));
    }

    @Test
    void sparkConnectChecksItsServerBeforeDownloading() {
        // the server is checked before anything is grabbed
        System.setProperty("spark.remote", "sc://localhost:1");
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> evaluator.eval("profile 'spark-connect'"));
            assertTrue(e.getMessage().contains("No Spark Connect server at sc://localhost:1"), e.getMessage());
            assertFalse(evaluator.getBinding().hasVariable("spark"));
        } finally {
            System.clearProperty("spark.remote");
        }
    }

    @Test
    void aSparkRemoteVariableSetBeforeLoadingPicksTheServerAndHidesItsToken() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> evaluator.eval("sparkRemote = 'sc://localhost:2/;token=secret'\nprofile 'spark-connect'"));
        assertTrue(e.getMessage().contains("No Spark Connect server at sc://localhost:2/ "), e.getMessage());
        assertFalse(e.getMessage().contains("secret"), e.getMessage());
    }

    @Test
    void aTornadoDriverVariableIsChecked() { // before anything is grabbed
        Exception e = assertThrows(Exception.class,
                () -> evaluator.eval("tornadoDriver = 'vulkan'\nprofile 'jitnn-gpu'"));
        assertEquals("the jitnn-gpu profile's driver can't be vulkan (tornadoDriver). The choices: metal, cuda, opencl", e.getMessage());
    }

    @Test
    void sparkAndSparkConnectDontMix() throws IOException {
        write("spark", "spark = 'a stand-in for the spark profile'");
        evaluator.eval("profile 'spark'");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> evaluator.eval("profile 'spark-connect'"));
        assertTrue(e.getMessage().contains("can't share a session"), e.getMessage());
    }

    @Test
    void wayangDoesntMixWithTheOtherSparks() throws IOException {
        write("spark", "spark = 'a stand-in for the spark profile'");
        write("wayang", "wayang = 'a stand-in for the wayang profile'");
        evaluator.eval("profile 'spark'");
        evaluator.getProfiles().searchPath().clear();
        String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'wayang'")).getMessage();
        assertTrue(message.startsWith("wayang can't share a session with the spark profile"), message);

        for (String other : List.of("spark", "spark-connect")) {
            GroovyEvaluator another = new GroovyEvaluator();
            another.getProfiles().searchPath().clear();
            another.getProfiles().searchPath().add(dir);
            another.eval("profile 'wayang'");
            another.getProfiles().searchPath().clear();
            message = assertThrows(IllegalStateException.class, () -> another.eval("profile '" + other + "'")).getMessage();
            assertTrue(message.startsWith(other + " can't share a session with the wayang profile"), message);
        }
    }

    @Test
    void datafusionAndIcebergDontMixWithWayang() throws IOException {
        for (String[] each : new String[][]{{"wayang", "datafusion"}, {"datafusion", "wayang"}, {"wayang", "iceberg"}, {"iceberg", "wayang"}}) {
            write(each[0], "// a stand-in\n1");
            GroovyEvaluator session = new GroovyEvaluator();
            session.getProfiles().searchPath().clear();
            session.getProfiles().searchPath().add(dir);
            session.eval("profile '" + each[0] + "'");
            session.getProfiles().searchPath().clear();
            String message = assertThrows(IllegalStateException.class, () -> session.eval("profile '" + each[1] + "'")).getMessage();
            assertTrue(message.startsWith(each[1] + " can't share a session with the " + each[0] + " profile"), message);
        }
    }

    @Test
    void datafusionChecksTheMachineAndJvmBeforeDownloading() {
        assumeFalse(Object.class.getModule().isOpen("java.nio", getClass().getModule()));
        evaluator.getProfiles().searchPath().clear();
        String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'datafusion'")).getMessage();
        assertTrue(message.contains(System.getProperty("os.name").startsWith("Windows") ? "no Windows version" : "--add-opens=java.base/java.nio=ALL-UNNAMED"), message);
    }

    @Test
    void jitllmChecksTheJvmAndItsSettingsBeforeDownloading() {
        assumeFalse(ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent());
        evaluator.getProfiles().searchPath().clear();
        assertEquals("the jitllm profile's device can't be gpu. The choices: cpu, metal, cuda, opencl",
                assertThrows(IllegalArgumentException.class, () -> evaluator.eval("profileSettings 'jitllm', device: 'gpu'")).getMessage());
        String message = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'jitllm'")).getMessage();
        assertTrue(message.contains(Runtime.version().feature() < 22 ? "JDK 22+" : "--add-modules=ALL-SYSTEM"), message);
    }

    @Test
    void sparkProfileChecksJvmFlagsBeforeDownloading() {
        // the test JVM lacks Spark's --add-opens, so it must stop before its @Grab
        assumeFalse(ModuleLayer.boot().findModule("java.security.jgss").get()
                .isOpen("sun.security.krb5", getClass().getModule()));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'spark'"));
        assertTrue(e.getMessage().contains("--add-opens=java.security.jgss/sun.security.krb5=ALL-UNNAMED"), e.getMessage());
        assertFalse(evaluator.getBinding().hasVariable("spark"));
    }
}
