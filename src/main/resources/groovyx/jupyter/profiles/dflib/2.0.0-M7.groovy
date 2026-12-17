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
// DFLib 2.0.0-M7 data frames (CSV, Excel, Parquet, Avro, JSON, JDBC) and ECharts charts; frames shown as HTML tables; JDK 21+
//
// dflib-jupyter sets itself up as a kernel extension once this profile has loaded: it displays
// frames as text and charts as HTML, and imports DFLib's packages and Exp.* ($col, $int, ...).
// This adds HTML tables to that. Charts load ECharts from a CDN, so they need to be online.
// DFLib logs through SLF4J. It brings slf4j-jdk14, which would print INFO messages, so that's left
// out, and profile 'slf4j-fallback' brings a quiet backend instead if the session has none.
// 2.0.0-M7 is a milestone release: DFLib 2 has no final release yet.
if (Runtime.version().feature() < 21) {
    throw new IllegalStateException("DFLib 2 needs JDK 21+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}

// %%
profile 'slf4j-fallback:1.0.0'

// %%
@Grab('org.dflib:dflib-jupyter:2.0.0-M7')
@GrabExclude('org.slf4j:slf4j-jdk14')
import org.dflib.DataFrame
import org.dflib.Series
import groovyx.jupyter.GroovyDisplays
import org.dflib.jjava.jupyter.kernel.BaseKernel

def renderer = BaseKernel.notebookKernel().renderer
renderer.createRegistration(DataFrame).preferring('text/html').register { frame, context ->
    def columns = frame.columnsIndex.toArray() as List
    context.outputContainer.putHTML(GroovyDisplays.tableHtml(columns, frame.height()) { row, column ->
        frame.getColumn(column).get(row)
    })
}
renderer.createRegistration(Series).preferring('text/html').register { series, context ->
    context.outputContainer.putHTML(GroovyDisplays.tableHtml(['value'], series.size()) { row, _ -> series.get(row) })
}

'DFLib 2.0.0-M7: e.g. Csv.load(path), with DFLib\'s packages and Exp.* imported from the next cell on'
