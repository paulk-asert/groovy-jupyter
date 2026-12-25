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
// Groovy's groovy-fx module: JavaFX scenes from a DSL, shown as pictures: fxNode { vbox { label 'Hi' } }; Groovy 7, JDK 25+
//
// The module is incubating, so it may change. It grabs the version of Groovy the kernel runs, as the
// other groovy-* profiles do, and groovy-fx first came with Groovy 7.
if (GroovySystem.version.tokenize('.')[0].toInteger() < 7) {
    throw new IllegalStateException("groovy-fx needs Groovy 7, but this kernel runs Groovy ${GroovySystem.version}. " +
            "Its 'javafx' profile shows JavaFX's charts and controls without the DSL. To add a Groovy 7 kernel beside this one, see " +
            'https://github.com/paulk-asert/groovy-jupyter/blob/main/docs/multiple-kernels.md#groovy-6-and-groovy-7')
}

// %%
provides 'fxNode'
profile 'javafx:27.0.1.1'

// %%
groovy.grape.Grape.grab(classLoader: this.class.classLoader,
        group: 'org.apache.groovy', module: 'groovy-fx', version: GroovySystem.version,
        excludes: [[group: 'org.apache.groovy', module: 'groovy']])

// %%
import org.apache.groovy.groovyfx.SceneGraphBuilder

// The builder warns of every method it lacks, before trying the notebook's own. One that neither has is still an error
Class.forName('groovy.util.FactoryBuilderSupport') // keeps its logger, and so the level
java.util.logging.Logger.getLogger('groovy.util.FactoryBuilderSupport').level = java.util.logging.Level.SEVERE

/** What a closure of SceneGraphBuilder's DSL builds, on JavaFX's own thread. */
def fxNode(@DelegatesTo(value = SceneGraphBuilder, strategy = Closure.DELEGATE_FIRST) Closure description) {
    def node = null
    SceneGraphBuilder.fxBuilder { builder ->
        // first, as the session may have a variable or method called label, say
        description.resolveStrategy = Closure.DELEGATE_FIRST
        description.delegate = builder
        node = description.call(builder)
    }
    node
}

"groovy-fx ${GroovySystem.version}: SceneGraphBuilder imported, and e.g. fxNode { vbox { label 'Hi' } }"
