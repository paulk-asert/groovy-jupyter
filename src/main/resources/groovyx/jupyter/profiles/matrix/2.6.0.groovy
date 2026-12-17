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
// Matrix (matrix-bom 2.6.0) for tables, statistics and charts: core, csv, stats, pict and jupyter; Matrix and CsvReader imported; JDK 21+
//
// Matrix's modules are released separately; these are the versions its BOM 2.6.0 pins together
// (@Grab can't import a BOM). matrix-jupyter registers renderers with the kernel, so a matrix
// shows as a table and a chart as SVG. Smile's machine learning is in the smile profile:
// profile 'matrix', 'smile'.
//
// slf4j-simple (at the kernel's warn level) comes first so that it's the logging backend used: without one
// SLF4J prints a warning, and matrix-parquet, if you add it, brings Logback, which would print debug messages.
if (Runtime.version().feature() < 21) {
    throw new IllegalStateException("Matrix needs JDK 21+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}

// %%
@Grab('org.slf4j:slf4j-simple:2.0.20')
@Grab('se.alipsa.matrix:matrix-core:3.9.0')
@Grab('se.alipsa.matrix:matrix-csv:2.5.0')
@Grab('se.alipsa.matrix:matrix-stats:2.5.3')
@Grab('se.alipsa.matrix:matrix-pict:0.6.0')
@Grab('se.alipsa.matrix:matrix-jupyter:0.1.0')
import se.alipsa.matrix.core.Matrix
import se.alipsa.matrix.csv.CsvReader

'Matrix (BOM 2.6.0): Matrix and CsvReader imported; charts in se.alipsa.matrix.pict and se.alipsa.matrix.charm'
