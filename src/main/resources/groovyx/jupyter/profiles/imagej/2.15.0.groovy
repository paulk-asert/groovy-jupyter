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
// ImageJ 2.15.0 image processing, as ij: ij.io().open(path), ij.op().filter().gauss(image, 2), ... with images shown as pictures
//
// ImageJ2, for scientific images, with its Ops library and SCIFIO's file formats, but not its windows,
// script editor or updater. It has no Fiji plugins. These come from SciJava's own repository, not Maven Central.
//
// Later ones can't show every image: imagej-notebook 0.7.1, the newest, needs imglib2 6, and ImageJ
// 2.16 on have 7 or 8. So these are the versions that SciJava's list for 2.15.0 (pom-scijava 38.0.1) has together,
// each grabbed on its own, for one version of each. Nashorn is for Ops' formulas, given as JavaScript,
// which JDKs no longer include. ImageJ logs through SLF4J: profile 'slf4j-fallback' brings a quiet backend if
// the session has none.
provides 'ij'
profile 'slf4j-fallback:1.0.0'

// %%
groovy.grape.Grape.addResolver(name: 'scijava', root: 'https://maven.scijava.org/content/groups/public')
def modules = [
        'com.github.ben-manes.caffeine': 'caffeine:2.9.3',
        'com.google.code.gson': 'gson:2.10.1',
        'com.google.errorprone': 'error_prone_annotations:2.25.0',
        'com.miglayout': 'miglayout-core:5.3 miglayout-swing:5.3',
        'com.squareup.okhttp3': 'okhttp:4.12.0',
        'com.squareup.okio': 'okio-jvm:3.8.0 okio:3.8.0',
        'de.erichseifert.vectorgraphics2d': 'VectorGraphics2D:0.13',
        'edu.mines': 'mines-jtk:20151125',
        'edu.ucar': 'udunits:4.3.18',
        'gov.nist.math': 'jama:1.0.3',
        'io.scif': 'scifio-jai-imageio:1.1.1 scifio:0.46.0',
        'jitk': 'jitk-tps:3.0.4',
        'net.imagej': 'imagej-common:2.1.0 imagej-mesh:0.8.1 imagej-notebook:0.7.1 imagej-ops:2.0.0 ' +
                'imagej-updater:1.0.1 imagej:2.15.0',
        'net.imglib2': 'imglib2-algorithm-fft:0.2.1 imglib2-algorithm:0.14.0 imglib2-cache:1.0.0-beta-17 ' +
                'imglib2-realtransform:4.0.2 imglib2-roi:0.14.1 imglib2:6.3.0',
        'net.sf.trove4j': 'trove4j:3.0.3',
        'org.apache.commons': 'commons-lang3:3.14.0 commons-math3:3.6.1 commons-text:1.11.0',
        'org.checkerframework': 'checker-qual:3.42.0',
        'org.ejml': 'ejml-all:0.41 ejml-cdense:0.41 ejml-core:0.41 ejml-ddense:0.41 ejml-dsparse:0.41 ' +
                'ejml-fdense:0.41 ejml-fsparse:0.41 ejml-simple:0.41 ejml-zdense:0.41',
        'org.jetbrains': 'annotations:13.0',
        'org.jetbrains.kotlin': 'kotlin-stdlib-jdk7:1.9.22 kotlin-stdlib-jdk8:1.9.22 kotlin-stdlib:1.9.22',
        'org.joml': 'joml:1.10.5',
        'org.knowm.xchart': 'xchart:3.5.4',
        'org.ocpsoft.prettytime': 'prettytime:4.0.1.Final',
        'org.ojalgo': 'ojalgo:45.1.1',
        'org.openjdk.nashorn': 'nashorn-core:15.6',
        'org.ow2.asm': 'asm:9.7.1 asm-commons:9.7.1 asm-tree:9.7.1 asm-util:9.7.1 asm-analysis:9.7.1',
        'org.scijava': 'parsington:3.1.0 scijava-common:2.98.0 scijava-io-http:0.3.0 scijava-optional:1.0.1 ' +
                'scijava-search:2.0.4 scijava-table:1.0.2 scripting-javascript:1.0.0']
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *modules.collectMany { group, names ->
    names.split(' ').collect {
        def (module, version) = it.split(':')
        [group: group, module: module, version: version, transitive: false]
    }
})

// %%
import net.imagej.ImageJ
import net.imagej.notebook.mime.MIMEObject
import net.imglib2.RandomAccessibleInterval
import net.imglib2.roi.labeling.ImgLabeling
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.scijava.log.LogLevel

ij = new ImageJ()
ij.log().level = LogLevel.WARN

def imagej = ij // whatever a cell sets ij to
def renderer = BaseKernel.notebookKernel().renderer
renderer.createRegistration(RandomAccessibleInterval).preferring('image/png').register { image, context ->
    def shown = imagej.notebook().display(image instanceof ImgLabeling ? image.indexImg : image)
    if (shown instanceof java.awt.image.BufferedImage) {
        context.outputContainer.assign(renderer.render(shown))
    }
    context.outputContainer.putText(image.toString())
}
// what ij.notebook().display(...) gives for a table of images, among others
renderer.createRegistration(MIMEObject).preferring('text/html').register { shown, context ->
    context.outputContainer.putData(shown.mimeType(), shown.data())
    context.outputContainer.putText(shown.mimeType())
}

"ImageJ ${ij.version} as ij, e.g. ij.io().open(path)"
