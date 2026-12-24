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
// Eclipse DeepLearning4j 1.0.0-M2.1 neural networks on ND4J's CPU backend, with native libraries for this machine only
//
// Maven can't choose native libraries per machine, so the usual nd4j-native-platform brings
// ~170 jars for every platform. This profile grabs ND4J's natives (and JavaCPP's and OpenBLAS's)
// for one platform: this machine's, unless it's set (macosx-arm64, linux-x86_64, ...; on Linux x86 with AVX2, the
// -avx2 build).
// DL4J logs through SLF4J 1.7, so this brings a 1.7 backend (at the kernel's warn level).
// 1.0.0-M2.1 (August 2022) is DL4J's latest release on Maven Central.

// %% settings
/** This machine's, by ND4J's name for it. */
private String thisPlatform() {
    def os = System.getProperty('os.name').toLowerCase()
    def arch = System.getProperty('os.arch').toLowerCase()
    def osName = os.startsWith('mac') ? 'macosx' : os.startsWith('windows') ? 'windows' : os.startsWith('linux') ? 'linux' : os
    def archName = arch in ['aarch64', 'arm64'] ? 'arm64' : arch in ['amd64', 'x86_64'] ? 'x86_64' : arch
    def platform = "$osName-$archName".toString()
    def cpuinfo = new File('/proc/cpuinfo')
    if (platform == 'linux-x86_64' && cpuinfo.exists()
            && 'avx2' in (cpuinfo.readLines().find { it.startsWith('flags') } ?: '').tokenize(' :\t')) {
        platform += '-avx2'
    }
    platform
}

setting 'platform', 'the machine to grab native libraries for, such as linux-x86_64-avx2',
        variable: 'nd4jPlatform', property: 'groovy.jupyter.nd4j.platform', env: 'GROOVY_JUPYTER_ND4J_PLATFORM',
        initial: { thisPlatform() }

// %%
def platform = setting('platform')
// JavaCPP and OpenBLAS have one build per platform; ND4J also has CPU-feature variants (-avx2, -avx512, ...)
def base = platform.tokenize('-').take(2).join('-')
def supported = ['linux-x86_64', 'linux-arm64', 'linux-armhf', 'linux-ppc64le', 'macosx-x86_64', 'macosx-arm64', 'windows-x86_64']
if (!(base in supported)) {
    throw new IllegalStateException("ND4J has no native build for $platform: profileSettings 'dl4j', platform: '...' takes ${supported.join(', ')} " +
            '(with -avx2 or -avx512 on x86_64 for a faster ND4J build)')
}
groovy.grape.Grape.grab([classLoader: this.class.classLoader],
        [group: 'org.deeplearning4j', module: 'deeplearning4j-nn', version: '1.0.0-M2.1'],
        [group: 'org.deeplearning4j', module: 'deeplearning4j-datavec-iterators', version: '1.0.0-M2.1'],
        [group: 'org.nd4j', module: 'nd4j-native', version: '1.0.0-M2.1'],
        [group: 'org.nd4j', module: 'nd4j-native', version: '1.0.0-M2.1', classifier: platform],
        [group: 'org.nd4j', module: 'nd4j-native-preset', version: '1.0.0-M2.1'],
        [group: 'org.nd4j', module: 'nd4j-native-preset', version: '1.0.0-M2.1', classifier: platform],
        [group: 'org.bytedeco', module: 'javacpp', version: '1.5.7', classifier: base],
        [group: 'org.bytedeco', module: 'openblas', version: '0.3.19-1.5.7'],
        [group: 'org.bytedeco', module: 'openblas', version: '0.3.19-1.5.7', classifier: base],
        [group: 'org.slf4j', module: 'slf4j-simple', version: '1.7.36'])
nd4jPlatform = platform

// %%
import org.deeplearning4j.nn.conf.NeuralNetConfiguration
import org.deeplearning4j.nn.conf.layers.DenseLayer
import org.deeplearning4j.nn.conf.layers.OutputLayer
import org.deeplearning4j.nn.multilayer.MultiLayerNetwork
import org.deeplearning4j.nn.weights.WeightInit
import org.nd4j.evaluation.classification.Evaluation
import org.nd4j.linalg.activations.Activation
import org.nd4j.linalg.api.ndarray.INDArray
import org.nd4j.linalg.factory.Nd4j
import org.nd4j.linalg.lossfunctions.LossFunctions

"DeepLearning4j 1.0.0-M2.1, ND4J ${Nd4j.backend.class.simpleName} ($nd4jPlatform)"
