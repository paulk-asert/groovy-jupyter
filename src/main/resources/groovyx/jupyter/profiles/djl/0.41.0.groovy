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
// DJL 0.41.0 (Deep Java Library) running PyTorch 2.7.1 models on the CPU, with native libraries for this machine only
//
// DJL's PyTorch engine loads TorchScript models. Left to itself it downloads PyTorch's native
// libraries when first used; this profile grabs them as jars instead, for one platform:
// djlPlatform set before loading this profile, else the groovy.jupyter.djl.platform system
// property, else GROOVY_JUPYTER_DJL_PLATFORM, else this machine's. It's read once, when the profile
// loads. DJL unpacks the libraries to ~/.djl.ai (ENGINE_CACHE_DIR moves it). PyTorch has no build
// for Intel Macs since 2.2. DJL logs through SLF4J: profile 'slf4j-fallback' brings a quiet
// backend if the session has none. Classifications show as a table and DJL's Image as a picture.
def platform = binding.hasVariable('djlPlatform') && djlPlatform ? djlPlatform.toString()
        : System.getProperty('groovy.jupyter.djl.platform', System.getenv('GROOVY_JUPYTER_DJL_PLATFORM'))
if (!platform) {
    def os = System.getProperty('os.name').toLowerCase()
    def arch = System.getProperty('os.arch').toLowerCase()
    def osName = os.startsWith('mac') ? 'osx' : os.startsWith('windows') ? 'win' : os.startsWith('linux') ? 'linux' : os
    def archName = arch in ['aarch64', 'arm64'] ? 'aarch64' : arch in ['amd64', 'x86_64'] ? 'x86_64' : arch
    platform = "$osName-$archName".toString()
}
def supported = ['linux-x86_64', 'linux-aarch64', 'osx-aarch64', 'win-x86_64']
if (!(platform in supported)) {
    throw new IllegalStateException("DJL has no PyTorch 2.7.1 CPU build for $platform: it has them for ${supported.join(', ')}")
}
djlPlatform = platform

// %%
profile 'slf4j-fallback:1.0.0'

// %%
// pytorch-jni is DJL's own bridge to PyTorch, versioned <PyTorch>-<DJL>
groovy.grape.Grape.grab([classLoader: this.class.classLoader],
        [group: 'ai.djl', module: 'api', version: '0.41.0'],
        [group: 'ai.djl.pytorch', module: 'pytorch-engine', version: '0.41.0'],
        [group: 'ai.djl.pytorch', module: 'pytorch-jni', version: '2.7.1-0.41.0'],
        [group: 'ai.djl.pytorch', module: 'pytorch-native-cpu', version: '2.7.1', classifier: djlPlatform])

// %%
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

// loads PyTorch, so a library that's missing or won't load says so here
"DJL ${Engine.djlVersion}, PyTorch ${Engine.getEngine('PyTorch').version} ($djlPlatform, CPU)"
