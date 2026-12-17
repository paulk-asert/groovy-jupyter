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

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The slf4j-quiet profile, with the SLF4J jars the kernel itself uses, so nothing is downloaded.
 * Each test has its own session, so its own SLF4J.
 */
class Slf4jQuietProfileTest {

    @TempDir
    Path dir;

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    @BeforeEach
    void onlyBuiltInProfiles() {
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
    }

    @AfterEach
    void close() throws IOException {
        evaluator.getClassLoader().close();
        System.clearProperty("org.slf4j.simpleLogger.log.lib.a");
    }

    private void addToSession(String jarPrefix) throws IOException {
        File jar = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(File::new).filter(f -> f.getName().startsWith(jarPrefix)).findFirst().orElseThrow();
        evaluator.getClassLoader().addURL(jar.toURI().toURL());
    }

    @Test
    void levelsOfExistingLoggersChange() throws IOException {
        String kernelDefault = System.getProperty("org.slf4j.simpleLogger.defaultLogLevel");
        addToSession("slf4j-api-");
        addToSession("slf4j-simple-");
        String loaded = String.valueOf(evaluator.eval("profile 'slf4j-quiet'"));
        assertTrue(loaded.startsWith("SLF4J logs warnings and errors with slf4j-simple;"), loaded);
        evaluator.eval("import org.slf4j.LoggerFactory\na = LoggerFactory.getLogger('lib.a.b'); other = LoggerFactory.getLogger('lib.other')");
        assertEquals("[false, true, false]", String.valueOf(evaluator.eval("[a.isInfoEnabled(), a.isWarnEnabled(), other.isInfoEnabled()]")));

        assertEquals("lib.a: debug (slf4j-simple)", evaluator.eval("logLevel('lib.a', 'debug')"));
        assertEquals("[true, false, false]", String.valueOf(evaluator.eval(
                "[a.isDebugEnabled(), other.isInfoEnabled(), LoggerFactory.getLogger('lib.other.later').isInfoEnabled()]")));
        assertEquals(true, evaluator.eval("LoggerFactory.getLogger('lib.a.later').isDebugEnabled()"), "and those made later");

        evaluator.eval("logLevel('info')");
        assertEquals("[false, true, true]", String.valueOf(evaluator.eval("[a.isDebugEnabled(), a.isInfoEnabled(), other.isInfoEnabled()]")),
                "a level for all replaces those of named loggers");
        assertEquals(false, evaluator.eval("LoggerFactory.getLogger('lib.a.later2').isDebugEnabled()"));
        assertEquals(kernelDefault, System.getProperty("org.slf4j.simpleLogger.defaultLogLevel"), "the kernel's own logging reads it");
        evaluator.eval("logLevel('lib.a', 'WARN')");
        assertEquals(false, evaluator.eval("a.isInfoEnabled()"));
        assertThrows(IllegalArgumentException.class, () -> evaluator.eval("logLevel('loud')"));
    }

    @Test
    void tooLateOnceSlf4jFoundNoBackend() throws IOException {
        addToSession("slf4j-api-");
        evaluator.eval("org.slf4j.LoggerFactory.getLogger('early')");
        Exception e = assertThrows(IllegalStateException.class, () -> evaluator.eval("profile 'slf4j-quiet'"));
        assertTrue(e.getMessage().contains("restart the kernel"), e.getMessage());
    }
}
