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
// Smile 7.3 machine learning (core and plotting, with Vega-Lite specs for displayVegaLite); JDK 25+; GPL or commercial licence
//
// Smile is licensed under the GPL (or commercially): this profile downloads it to your machine
// when you load it, and the kernel itself never includes it. Smile logs through SLF4J, and the
// kernel's own logging backend is hidden from cells, so this brings slf4j-simple (at the kernel's
// warn level). Imports are left to notebooks: Smile's class names (KMeans, PCA, ...) are generic.
if (Runtime.version().feature() < 25) {
    throw new IllegalStateException("Smile 7 needs JDK 25+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}

// %%
@Grab('com.github.haifengl:smile-core:7.3.0')
@Grab('com.github.haifengl:smile-plot:7.3.0')
@Grab('org.slf4j:slf4j-simple:2.0.20')
import smile.math.MathEx

"Smile ${MathEx.package.implementationVersion ?: '7.3.0'}: e.g. import smile.clustering.KMeans"
