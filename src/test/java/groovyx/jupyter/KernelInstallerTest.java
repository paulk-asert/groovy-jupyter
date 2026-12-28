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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import groovy.lang.GroovySystem;
import groovyx.jupyter.KernelInstaller.InstallException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KernelInstallerTest {

    @TempDir
    Path dir;
    private Path java;
    private Path kernels;
    private String classPath;

    @BeforeEach
    void setUp() throws IOException {
        java = Files.writeString(dir.resolve("java"), "");
        kernels = dir.resolve("data").resolve("kernels");
        classPath = Files.writeString(dir.resolve("a.jar"), "a") + File.pathSeparator + Files.writeString(dir.resolve("b.jar"), "b");
    }

    private Path install(String... args) throws Exception {
        return KernelInstaller.install(List.of(args), classPath, java, kernels);
    }

    private static JsonObject spec(Path kernel) throws IOException {
        return JsonParser.parseString(Files.readString(kernel.resolve("kernel.json"))).getAsJsonObject();
    }

    private static List<String> argv(Path kernel) throws IOException {
        return spec(kernel).getAsJsonArray("argv").asList().stream().map(e -> e.getAsString()).toList();
    }

    private List<String> kernelNames() throws IOException {
        try (Stream<Path> files = Files.list(kernels)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void installsTheJarsItRunsFrom() throws Exception {
        Path kernel = install("--install");
        assertEquals(kernels.resolve("groovy"), kernel);
        assertEquals("a", Files.readString(kernel.resolve("lib/a.jar")));
        assertEquals("b", Files.readString(kernel.resolve("lib/b.jar")));
        assertEquals(List.of(java.toString(), "--add-modules=ALL-SYSTEM", "--enable-native-access=ALL-UNNAMED",
                "-cp", "{resource_dir}/lib/*", "groovyx.jupyter.GroovyKernelLauncher", "{connection_file}"), argv(kernel));
        assertEquals("Groovy " + GroovySystem.getVersion(), spec(kernel).get("display_name").getAsString());
        assertEquals("message", spec(kernel).get("interrupt_mode").getAsString());
        assertTrue(spec(kernel).getAsJsonObject("metadata").get("debugger").getAsBoolean(), "for JupyterLab's Variables panel");
        for (String logo : KernelInstaller.LOGOS) {
            assertTrue(Files.size(kernel.resolve(logo)) > 0, logo);
        }
        assertEquals(List.of("groovy"), kernelNames(), "nothing else is left behind");
    }

    @Test
    void takesANameAndJvmFlags() throws Exception {
        Path other = Files.writeString(dir.resolve("java17"), "");
        Path kernel = install("--install", "--name", "groovy17", "--display-name=Groovy (JDK 17)", "--java", other.toString(),
                "--java-opt=-Dx=y", "--java-opt", "-Xmx4g");
        assertEquals("groovy17", kernel.getFileName().toString());
        assertEquals("Groovy (JDK 17)", spec(kernel).get("display_name").getAsString());
        assertEquals(other.toString(), argv(kernel).get(0));
        assertEquals(List.of("-Dx=y", "-Xmx4g"), argv(kernel).subList(3, 5));
    }

    @Test
    void replacesAKernelOnlyWhenTold() throws Exception {
        Path kernel = install("--install");
        Files.writeString(kernel.resolve("lib/old.jar"), "old");
        String message = assertThrows(InstallException.class, () -> install("--install", "--display-name=New")).getMessage();
        assertTrue(message.contains("--force"), message);
        assertTrue(Files.exists(kernel.resolve("lib/old.jar")));

        install("--install", "--display-name=New", "--force");
        assertEquals("New", spec(kernel).get("display_name").getAsString());
        assertFalse(Files.exists(kernel.resolve("lib/old.jar")));
        assertEquals(List.of("groovy"), kernelNames());
    }

    @Test
    void anInstalledKernelCanInstallAnother() throws Exception {
        Path kernel = install("--install");
        classPath = kernel.resolve("lib/a.jar") + File.pathSeparator + kernel.resolve("lib/b.jar");
        install("--install", "--force", "--java-opt=-Xmx1g"); // over itself
        assertEquals("a", Files.readString(kernel.resolve("lib/a.jar")));
        install("--install", "--name=second");
        assertEquals(List.of("groovy", "second"), kernelNames());
    }

    @Test
    void aFailureLeavesTheKernelAsItWas() throws Exception {
        Path kernel = install("--install");
        classPath = dir.resolve("missing.jar").toString();
        assertThrows(InstallException.class, () -> install("--install", "--force"));
        classPath = dir.toString(); // classes, not a jar
        assertThrows(InstallException.class, () -> install("--install", "--force"));
        assertEquals("a", Files.readString(kernel.resolve("lib/a.jar")));
    }

    @Test
    void saysWhatIsWrongWithTheOptions() {
        for (String[] args : new String[][]{{"--install", "--name=.."}, {"--install", "--name=a/b"}, {"--install", "--name"},
                {"--install", "--nmae=x"}, {"--name=x"}, {"--install", "--force=yes"},
                {"--install", "--java=" + dir.resolve("nowhere/java")}}) {
            assertThrows(InstallException.class, () -> install(args), String.join(" ", args));
        }
        assertFalse(Files.exists(kernels));
    }

    @Test
    void findsJupytersDataDirectory() {
        Path home = dir;
        assertEquals(home.resolve("Library/Jupyter"), KernelInstaller.dataDir(Map.of(), "Mac OS X", home));
        assertEquals(home.resolve(".local/share/jupyter"), KernelInstaller.dataDir(Map.of(), "Linux", home));
        assertEquals(home.resolve("x/jupyter"), KernelInstaller.dataDir(Map.of("XDG_DATA_HOME", home.resolve("x").toString()), "Linux", home));
        assertEquals(home.resolve("r/jupyter"), KernelInstaller.dataDir(Map.of("APPDATA", home.resolve("r").toString()), "Windows 11", home));
        assertEquals(home.resolve("d"), KernelInstaller.dataDir(Map.of("JUPYTER_DATA_DIR", home.resolve("d").toString()), "Mac OS X", home));
    }
}
