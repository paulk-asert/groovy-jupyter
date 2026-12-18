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
// jitNN on a GPU via TornadoVM: Metal on macOS, CUDA with an NVIDIA GPU, else OpenCL (tornadoDriver or GROOVY_JUPYTER_TORNADO_DRIVER picks one); JDK 22+
//
// The driver: a tornadoDriver variable set before loading this profile, else the
// groovy.jupyter.tornado.driver system property, else GROOVY_JUPYTER_TORNADO_DRIVER (e.g. in the
// kernelspec's env), else the one for this machine: metal on macOS, cuda if nvidia-smi finds an NVIDIA
// GPU, else opencl, which Intel and AMD GPUs use (and NVIDIA's, through its display driver). It's
// chosen before grabbing, as TornadoVM sets itself up once per JVM. It's read once, when the profile loads.
// The cuda driver compiles with NVRTC, which comes with the CUDA Toolkit, not the display driver:
// without the toolkit, use opencl.
//
// No TornadoVM install needed: its runtime and one driver come from Maven Central. The kernelspec
// needs no flags beyond its defaults (their --enable-native-access=ALL-UNNAMED only silences a JDK warning).
// After the jitnn profile, this moves jitNN from the CPU to the GPU; tensors made before stay where they are.
/** Whether nvidia-smi, which comes with NVIDIA's display driver, lists a GPU. Private: not for later cells. */
private boolean nvidiaGpu() {
    try {
        def process = ['nvidia-smi', '-L'].execute()
        process.consumeProcessErrorStream(new StringBuilder())
        def gpus = process.text
        process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0 && gpus.contains('GPU')
    } catch (IOException e) {
        false // no nvidia-smi
    }
}

if (Runtime.version().feature() < 22) {
    throw new IllegalStateException("TornadoVM and jitNN need JDK 22+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}
def driver = (binding.hasVariable('tornadoDriver') && tornadoDriver ? tornadoDriver
        : System.getProperty('groovy.jupyter.tornado.driver', System.getenv('GROOVY_JUPYTER_TORNADO_DRIVER'))
        ?: (System.getProperty('os.name').startsWith('Mac') ? 'metal' : nvidiaGpu() ? 'cuda' : 'opencl')).toString().toLowerCase()
if (!(driver in ['cuda', 'opencl', 'metal'])) {
    throw new IllegalArgumentException("unknown TornadoVM driver '$driver': use cuda, opencl or metal")
}
['tornado-runtime', "tornado-drivers-$driver"].each {
    groovy.grape.Grape.grab(classLoader: this.class.classLoader,
            group: 'io.github.beehive-lab', module: it.toString(), version: '8.3.0-jdk22plus')
}
tornadoDriver = driver

// %%
profile 'jitnn:0.1.0' // the jitNN this version of the profile was made for

// %%
import ai.beestream.jitnn.Backend
import uk.ac.manchester.tornado.api.runtime.TornadoRuntimeProvider

def device = null
try {
    device = TornadoRuntimeProvider.tornadoRuntime.defaultDevice?.physicalDevice
} catch (Throwable t) {
    System.err.println "TornadoVM's $tornadoDriver driver failed: $t"
}
if (device == null) {
    JitnnRuntime.setBackend(ModuleLayer.boot().findModule('jdk.incubator.vector').present ? Backend.CPU : Backend.REFERENCE)
    def other = tornadoDriver == 'cuda' ? 'opencl (cuda needs the CUDA Toolkit)' : tornadoDriver == 'opencl' ? 'cuda' : 'opencl'
    throw new IllegalStateException("TornadoVM's $tornadoDriver driver found no device, so jitNN uses ${JitnnRuntime.backend()}. " +
            "Try $other: set tornadoDriver before loading this profile (in a new session), " +
            'or GROOVY_JUPYTER_TORNADO_DRIVER in the kernelspec env')
}
if (JitnnRuntime.backend() != Backend.TORNADO) {
    JitnnRuntime.setBackend(Backend.TORNADO) // the jitnn profile, loaded earlier, chose the CPU
}
"jitNN $jitnnVersion, backend: ${JitnnRuntime.backend()} on ${device.deviceName} ($tornadoDriver)"
