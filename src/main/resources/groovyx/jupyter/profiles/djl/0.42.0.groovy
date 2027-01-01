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
// DJL 0.42.0 (Deep Java Library) running PyTorch 2.7.1 models on the CPU, or an NVIDIA GPU, with native libraries for this machine only
//
// DJL's PyTorch engine loads TorchScript models. Left to itself it downloads PyTorch's native
// libraries when first used; this profile grabs them as jars instead, for one platform.
// DJL unpacks the libraries to ~/.djl.ai (ENGINE_CACHE_DIR moves it). PyTorch has no build
// for Intel Macs since 2.2. DJL logs through SLF4J: profile 'slf4j-fallback' brings a quiet
// backend if the session has none. Classifications show as a table and DJL's Image as a picture.
//
// With the device setting at cuda, models run on an NVIDIA GPU, on Windows or Linux (x86_64). Maven Central
// has no jar of PyTorch 2.7.1 for CUDA, so DJL downloads its own build for CUDA 12.8 when first used:
// 3 GB, which become 4.6 GB in ~/.djl.ai. It brings CUDA's libraries, so the GPU's driver is all that's
// needed. djlDevice is the device, for where DJL asks for one, and DJL's default device is set to it.
// A TorchScript model saved on a CPU needs .optOption('mapLocation', 'true') in its Criteria to move to the GPU.
// Engine.getGpuCount() is still 0 unless a CUDA Toolkit is on the PATH, so for Engine.getDevices() give the device.

// %% settings
/** This machine's, by DJL's name for it. */
private String thisPlatform() {
    def os = System.getProperty('os.name').toLowerCase()
    def arch = System.getProperty('os.arch').toLowerCase()
    def osName = os.startsWith('mac') ? 'osx' : os.startsWith('windows') ? 'win' : os.startsWith('linux') ? 'linux' : os
    def archName = arch in ['aarch64', 'arm64'] ? 'aarch64' : arch in ['amd64', 'x86_64'] ? 'x86_64' : arch
    "$osName-$archName"
}

setting 'platform', 'the machine to grab a PyTorch 2.7.1 CPU build for', choices: ['linux-x86_64', 'linux-aarch64', 'osx-aarch64', 'win-x86_64'],
        variable: 'djlPlatform', property: 'groovy.jupyter.djl.platform', env: 'GROOVY_JUPYTER_DJL_PLATFORM',
        initial: { thisPlatform() }
setting 'device', 'what runs the models: cuda is an NVIDIA GPU, and downloads PyTorch for it, 3 GB', choices: ['cpu', 'cuda'],
        property: 'groovy.jupyter.djl.device', env: 'GROOVY_JUPYTER_DJL_DEVICE', initial: 'cpu'

// %%
djlPlatform = setting('platform')
djlCuda = setting('device') == 'cuda'
// DJL downloads the CUDA build for the machine it's on, so the platform has to be this one
if (djlCuda && !(djlPlatform in ['linux-x86_64', 'win-x86_64'])) {
    throw new IllegalStateException("DJL has PyTorch for CUDA on linux-x86_64 and win-x86_64, and this is $djlPlatform: " +
            "leave the djl profile's device setting at cpu")
}

// %%
profile 'slf4j-fallback:1.0.0'

// %%
// pytorch-jni is DJL's own bridge to PyTorch, versioned <PyTorch>-<DJL>. With no native jar, DJL downloads PyTorch,
// and PYTORCH_FLAVOR says which build: left to itself it looks for a CUDA Toolkit, which few machines with a GPU have
def djlJars = [[group: 'ai.djl', module: 'api', version: '0.42.0'],
               [group: 'ai.djl.pytorch', module: 'pytorch-engine', version: '0.42.0'],
               [group: 'ai.djl.pytorch', module: 'pytorch-jni', version: '2.7.1-0.42.0']]
if (djlCuda) {
    if (!System.getProperty('PYTORCH_FLAVOR') && !System.getenv('PYTORCH_FLAVOR')) System.setProperty('PYTORCH_FLAVOR', 'cu128')
} else {
    djlJars << [group: 'ai.djl.pytorch', module: 'pytorch-native-cpu', version: '2.7.1', classifier: djlPlatform]
}
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *djlJars)

// %%
import ai.djl.Device
import ai.djl.engine.Engine
import ai.djl.inference.Predictor
import ai.djl.modality.Classifications
import ai.djl.modality.cv.Image
import ai.djl.modality.cv.ImageFactory
import ai.djl.ndarray.NDArray
import ai.djl.ndarray.NDList
import ai.djl.ndarray.NDManager
import ai.djl.ndarray.types.Shape
import ai.djl.repository.zoo.Criteria
import ai.djl.repository.zoo.ZooModel
import ai.djl.translate.Translator

// %%
import groovyx.jupyter.GroovyDisplays
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType

def renderer = BaseKernel.notebookKernel().renderer
// the five likeliest classes, as toString() gives
renderer.createRegistration(Classifications).preferring('text/html').register { classifications, context ->
    def top = classifications.topK(5)
    context.outputContainer.putHTML(GroovyDisplays.tableHtml(['class', 'probability'], top.size()) { row, column ->
        column == 0 ? top[row].className : String.format('%.5f', top[row].probability)
    })
}
renderer.createRegistration(Image).preferring('image/png').register { image, context ->
    def png = new ByteArrayOutputStream()
    image.save(png, 'png')
    context.outputContainer.putData(MIMEType.parse('image/png'), png.toByteArray().encodeBase64().toString())
}

// %%
// Loads PyTorch, so a library that's missing or won't load says so here.
def pytorch = {
    if (!djlCuda) return Engine.getEngine('PyTorch')
    def flavor = System.getProperty('PYTORCH_FLAVOR') ?: System.getenv('PYTORCH_FLAVOR')
    def libraries = ai.djl.util.Utils.getEngineCacheDir('pytorch').resolve("2.7.1-$flavor-$djlPlatform")
    if (!java.nio.file.Files.exists(libraries)) println "Downloading PyTorch 2.7.1 for CUDA to $libraries: 3 GB, this once"
    // DJL loads CUDA's libraries in alphabetical order, and some need a later one, which Windows then looks for on the
    // PATH (deepjavalibrary/djl#3967). Without a CUDA Toolkit there, the load fails. With one, it takes the toolkit's
    // copies, and a mix of two CUDA versions gives cuBLAS errors. So load those three first. JNA, not System.load,
    // which would stop DJL loading them itself.
    def loadFirst = {
        if (djlPlatform.startsWith('win')) ['cublasLt64_12.dll', 'nvJitLink_120_0.dll', 'cusparse64_12.dll'].collect { libraries.resolve(it) }
                .findAll { java.nio.file.Files.exists(it) }.each { com.sun.jna.NativeLibrary.getInstance(it.toString()) }
    }
    loadFirst()
    try {
        return Engine.getEngine('PyTorch')
    } catch (ai.djl.engine.EngineException e) {
        if (!djlPlatform.startsWith('win')) throw e
        loadFirst() // they weren't there before the download, and DJL can try again
        return Engine.getEngine('PyTorch')
    }
}()

djlDevice = djlCuda ? Device.gpu() : Device.cpu()
if (djlCuda) {
    // DJL's default is the GPU only if it finds a CUDA Toolkit on the PATH, though PyTorch has brought its own.
    // Set before the first NDManager is made, as PyTorch's own manager keeps the default it finds then.
    if (pytorch.defaultDevice() != djlDevice) {
        Engine.getDeclaredField('defaultDevice').tap { accessible = true }.set(pytorch, djlDevice)
    }
    try {
        NDManager.newBaseManager(djlDevice).withCloseable { it.ones(new Shape(1)).sum().getFloat() }
    } catch (ai.djl.engine.EngineException e) {
        throw new IllegalStateException("PyTorch can't use a GPU here: is there an NVIDIA one, with its driver? (${e.message?.readLines()?.first()})", e)
    }
}

"DJL ${Engine.djlVersion}, PyTorch ${pytorch.version} ($djlPlatform, ${djlCuda ? 'CUDA' : 'CPU'})"
