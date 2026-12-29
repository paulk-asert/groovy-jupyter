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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SQL, and work shared between nodes, with the ignite profile. Downloads Ignite, about 65 MB, if it isn't cached. */
@Tag("network")
class IgniteProfileTest {

    @TempDir
    static Path dir;

    private static GroovyEvaluator evaluator;

    @BeforeAll
    static void load() {
        evaluator = new GroovyEvaluator();
        evaluator.getProfiles().searchPath().clear();
        evaluator.getProfiles().searchPath().add(dir);
        evaluator.eval("profileSettings 'ignite', nodes: 2");
        String loaded = String.valueOf(evaluator.eval("profile 'ignite'"));
        assertTrue(loaded.startsWith("Ignite 2.18.0 in the kernel (2 nodes) as ignite"), loaded);
    }

    @AfterAll
    static void close() {
        evaluator.eval("org.apache.ignite.Ignition.stopAll(true)");
    }

    @Test
    void rowsRunsSql() {
        assertNull(evaluator.eval("ignite.rows 'create table t (id int primary key, name varchar)'"));
        assertNull(evaluator.eval("ignite.rows 'insert into t values (?, ?), (2, null)', [1, 'Oban']"));
        assertEquals(List.of(Map.of("ID", 1, "N", "Oban")), evaluator.eval("ignite.rows 'select id, name as n from t where id = ?', [1]"));
        assertEquals(1, evaluator.eval("ignite.rows('select id from t order by id', 1).size()"));
        assertEquals(List.of(), evaluator.eval("ignite.rows 'select * from t where id = 3'"));
        // an aggregate reads fields of the JDK's own classes, which the profile has to open
        assertEquals(2L, evaluator.eval("ignite.rows('select count(*) as n from t')[0].N"));
        // not Ignite's 1024, which is slow with few processors
        assertEquals(64, evaluator.eval("ignite.affinity('SQL_PUBLIC_T').partitions()"));
    }

    @Test
    void nodesSendEachOtherWhatTheyWorkOut() {
        evaluator.eval("""
                class Greeting implements org.apache.ignite.lang.IgniteCallable<Map> {
                    @org.apache.ignite.resources.IgniteInstanceResource transient Ignite ignite
                    // as Ignite's k-means does, which without the package opened waits for hours
                    Map call() { new java.util.concurrent.ConcurrentHashMap([name: ignite.name()]) }
                }""");
        assertEquals(List.of("node1", "node2"), evaluator.eval("ignite.compute().broadcast(new Greeting())*.name.sort()"));
    }
}
