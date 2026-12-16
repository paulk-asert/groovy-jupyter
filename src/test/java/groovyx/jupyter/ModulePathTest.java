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

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs only in the {@code modulePathTest} task, whose JVM has the fixture jars
 * on its module path, as a kernelspec would put e.g. TornadoVM's SDK there:
 * {@code fixture.modular} (an explicit module providing a service) and
 * {@code fixture.automatic} (a plain jar, so an automatic module).
 */
@Tag("modulePath")
class ModulePathTest {

    private final GroovyEvaluator evaluator = new GroovyEvaluator();

    private Object visibility(String className) {
        return evaluator.eval(
                "try { Class.forName('" + className + "', false, this.class.classLoader); 'visible' }\n"
                        + "catch (ClassNotFoundException e) { 'hidden' }");
    }

    @Test
    void explicitModuleClassesAreVisibleToCells() {
        assertEquals("visible", visibility("fixture.modular.Greeter"));
    }

    @Test
    void explicitModuleServiceProvidersAreFoundFromCells() {
        // ServiceLoader with the session loader as TCCL, as TornadoVM finds its backends
        assertEquals("Hello, Groovy", evaluator.eval(
                "ServiceLoader.load(fixture.modular.Greeter).findFirst().get().greet('Groovy')"));
    }

    @Test
    void automaticModulesStayHidden() {
        assertEquals("hidden", visibility("fixture.automatic.Hidden"));
    }

    @Test
    void kernelImplementationDependenciesStayHidden() {
        assertEquals("hidden", visibility("com.fasterxml.jackson.databind.ObjectMapper"));
    }

    @Test
    void sessionLoaderStillDoesNotDelegateToTheSystemLoader() {
        // the system loader is the parent only for ServiceLoader's sake: the class
        // path behind it (here JUnit's jars) stays out of reach
        assertEquals("hidden", visibility("org.junit.jupiter.api.Test"));
    }
}
