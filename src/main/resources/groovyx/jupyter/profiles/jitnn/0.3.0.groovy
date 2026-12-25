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
// jitNN 0.3.0 (tensors, autograd, layers and classical ML on TornadoVM), on the CPU; JDK 22+
//
// The CPU backend uses the Vector API when the kernel's JVM has the jdk.incubator.vector module
// (the kernelspec's default --add-modules=ALL-SYSTEM adds it), else jitNN's scalar reference backend. For a GPU, load jitnn-gpu instead (it loads this profile itself).
// To switch, at any time: profileSettings 'jitnn', backend: 'reference'

// %% settings
setting 'backend', "what runs jitNN's operators: tornado, a GPU, needs the jitnn-gpu profile", choices: ['tornado', 'cpu', 'reference'],
        property: 'jitnn.backend', live: true,
        initial: { ModuleLayer.boot().findModule('jdk.incubator.vector').present ? 'cpu' : 'reference' }

// %%
if (Runtime.version().feature() < 22) {
    throw new IllegalStateException("jitNN needs JDK 22+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}
if (ModuleLayer.boot().findModule('jdk.incubator.vector').empty) {
    System.err.println 'note: this JVM lacks the jdk.incubator.vector module, so jitNN uses its slower scalar reference backend ' +
            '(add --add-modules=ALL-SYSTEM to argv in the kernelspec\'s kernel.json, as the default kernelspec does)'
}

// %%
// jitNN declares TornadoVM's API and library modules provided, and refers to all of them
// whatever the backend (jitNN's docs/INSTALL.md), so they come along here
@Grab('ai.beestream:jitnn-nn:0.3.0')
@Grab('io.github.beehive-lab:tornado-api:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-cublas:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-cudnn:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-cufft:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-cusparse:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-cutlass:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-mlx:8.3.1-jdk22plus')
@Grab('io.github.beehive-lab:tornado-nccl:8.3.1-jdk22plus')
import ai.beestream.jitnn.Backend
import ai.beestream.jitnn.F
import ai.beestream.jitnn.Grad
import ai.beestream.jitnn.JitnnRuntime
import ai.beestream.jitnn.Tensor

// What can run here, fastest first. TornadoVM sets itself up once per JVM, when it's first asked for a device, so it's asked only
// once jitnn-gpu has grabbed a driver, which this service gives away: any earlier, and it would never find the GPU
def backends = {
    def usable = ['reference']
    if (ModuleLayer.boot().findModule('jdk.incubator.vector').present) {
        usable.add(0, 'cpu')
    }
    def loader = this.class.classLoader
    if (loader.getResource('META-INF/services/uk.ac.manchester.tornado.runtime.TornadoBackendProvider')) {
        try {
            def provider = Class.forName('uk.ac.manchester.tornado.api.runtime.TornadoRuntimeProvider', true, loader)
            if (provider.tornadoRuntime.defaultDevice?.physicalDevice) {
                usable.add(0, 'tornado')
            }
        } catch (Throwable ignored) {
            // no device, which jitnn-gpu reports
        }
    }
    usable
}
setting 'backend', choices: backends, initial: { backends().first() },
        get: { JitnnRuntime.backend() }, set: { JitnnRuntime.setBackend(Backend.valueOf(it.toUpperCase())) }
def pom = new Properties()
JitnnRuntime.getResourceAsStream('/META-INF/maven/ai.beestream/jitnn-core/pom.properties')?.withCloseable { pom.load(it) }
jitnnVersion = pom.version
"jitNN $jitnnVersion, backend: ${JitnnRuntime.backend()}"
