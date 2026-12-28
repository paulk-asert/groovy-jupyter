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
// jitNN on a GPU via TornadoVM: Metal on macOS, CUDA with an NVIDIA GPU, else OpenCL (or set one); JDK 22+
//
// The driver is the one for this machine unless it's set: metal on macOS, cuda if nvidia-smi finds an NVIDIA
// GPU, else opencl, which Intel and AMD GPUs use (and NVIDIA's, through its display driver). It's
// chosen before grabbing, as TornadoVM sets itself up once per JVM.
// The cuda driver compiles with NVRTC, which comes with the CUDA Toolkit, not the display driver:
// without the toolkit, use opencl.
//
// No TornadoVM install needed: its runtime and one driver come from Maven Central. The kernelspec
// needs no flags beyond its defaults (their --enable-native-access=ALL-UNNAMED only silences a JDK warning).
// After the jitnn profile, this moves jitNN from the CPU to the GPU; tensors made before stay where they are.

// %% settings
/** Whether nvidia-smi, which comes with NVIDIA's display driver, lists a GPU. */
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

setting 'driver', 'the TornadoVM driver, for the GPU', choices: ['metal', 'cuda', 'opencl'],
        variable: 'tornadoDriver', property: 'groovy.jupyter.tornado.driver', env: 'GROOVY_JUPYTER_TORNADO_DRIVER',
        initial: { System.getProperty('os.name').startsWith('Mac') ? 'metal' : nvidiaGpu() ? 'cuda' : 'opencl' }

// %%
if (Runtime.version().feature() < 22) {
    throw new IllegalStateException("TornadoVM and jitNN need JDK 22+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}
def driver = setting('driver')
['tornado-runtime', "tornado-drivers-$driver"].each {
    groovy.grape.Grape.grab(classLoader: this.class.classLoader,
            group: 'io.github.beehive-lab', module: it.toString(), version: '8.3.1-jdk22plus')
}
tornadoDriver = driver

// %%
jitnnCameFirst = 'jitnn' in profiles().findAll { it.loaded }*.profile
profile 'jitnn:0.3.0' // the jitNN this version of the profile was made for

// %%
import ai.beestream.jitnn.Backend
import uk.ac.manchester.tornado.api.runtime.TornadoRuntimeProvider

def cameFirst = jitnnCameFirst
binding.removeVariable('jitnnCameFirst')
def device = null
def failure = null
try {
    device = TornadoRuntimeProvider.tornadoRuntime.defaultDevice?.physicalDevice
} catch (Throwable t) {
    failure = "TornadoVM's $tornadoDriver driver failed: $t"
}
if (device == null) {
    JitnnRuntime.setBackend(ModuleLayer.boot().findModule('jdk.incubator.vector').present ? Backend.CPU : Backend.REFERENCE)
    // Linux lists its GPUs in /dev, so there we can tell a machine without one, such as Binder's, from one with a driver to fix
    def gpus = new File('/dev').list()?.any { it ==~ /nvidia\d+|kfd|dxg/ } || new File('/dev/dri').list()?.any { it.startsWith('renderD') }
    if (System.getProperty('os.name') == 'Linux' && !gpus) {
        throw new IllegalStateException("No GPU found, so jitNN uses the ${JitnnRuntime.backend()}")
    }
    if (failure) System.err.println failure
    def other = tornadoDriver == 'cuda' ? 'opencl (cuda needs the CUDA Toolkit)' : tornadoDriver == 'opencl' ? 'cuda' : 'opencl'
    // for an operation it has no CPU code for, such as transpose, jitNN asks TornadoVM for a device, and it only looks for drivers once
    def restart = cameFirst ? 'The jitnn profile was loaded first, and if jitNN has been used since, it may be too late to add a driver: ' +
            'restart the kernel, and load jitnn-gpu before using jitNN. If that finds no device either, try ' : 'Try '
    throw new IllegalStateException("TornadoVM's $tornadoDriver driver found no device, so jitNN uses ${JitnnRuntime.backend()}. " +
            "$restart$other: in a new session, profileSettings 'jitnn-gpu', driver: '...' before loading this profile, " +
            'or GROOVY_JUPYTER_TORNADO_DRIVER in the kernelspec env')
}
if (JitnnRuntime.backend() != Backend.TORNADO) {
    JitnnRuntime.setBackend(Backend.TORNADO) // the jitnn profile, loaded earlier, chose the CPU
}
"jitNN $jitnnVersion, backend: ${JitnnRuntime.backend()} on ${device.deviceName} ($tornadoDriver)"
