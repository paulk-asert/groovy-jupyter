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
// Plotly charts, 3D ones included, with displayPlotly (drawn in the browser by plotly.js 4.4.0, from a CDN)
//
//   displayPlotly([type: 'surface', z: rows], [title: 'Heights'])
//
// Takes a trace, or a list of them, then plotly's layout and config, all as Groovy maps with the
// names plotly.js uses: https://plotly.com/javascript/reference/. The chart is HTML with a script,
// so it draws in a trusted notebook that's online, and GitHub doesn't show it.
import groovy.json.JsonOutput
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.DisplayData

provides 'displayPlotly'

/** plotly.js wants [text: 'Heights'] for the title of a chart, axis or colour bar, where a string reads better. */
private titled(value) {
    if (value instanceof Map) {
        return value.collectEntries { k, v ->
            [k, k == 'title' && v instanceof CharSequence ? [text: v] : k in ['customdata', 'meta'] ? v : titled(v)]
        }
    }
    value instanceof List && value.any { it instanceof Map } ? value.collect { titled(it) } : value
}

String displayPlotly(traces, Map layout = [:], Map config = [:]) {
    def all = traces instanceof Map ? [traces] : traces.toList()
    // "</script>" in a label would end the script
    def json = { JsonOutput.toJson(it).replace('</', '<\\/') }
    def element = 'plotly-' + UUID.randomUUID()
    def size = [height: 450, margin: [l: 50, r: 30, t: layout.title ? 60 : 30, b: 50]]
    def data = new DisplayData("<Plotly chart: ${all*.type.collect { it ?: 'scatter' }.unique().join(', ')}>".toString())
    // plotly.js would otherwise add a button to upload the chart to its makers' site
    def settings = [responsive: true, displaylogo: false, showSendToCloud: false] + config
    // loaded once a page, whatever other version its saved charts load. Without the "define" some frontends have, plotly.js puts itself in window.Plotly
    data.putHTML """<div id="$element"></div>
<script>
(() => {
  window.groovyPlotly4_4_0 ??= new Promise((loaded, failed) => {
    const script = document.createElement('script')
    const define = window.define
    window.define = undefined
    script.src = 'https://cdn.plot.ly/plotly-4.4.0.min.js'
    script.onload = () => { window.define = define; loaded(window.Plotly) }
    script.onerror = () => { window.define = define; window.groovyPlotly4_4_0 = undefined; failed() }
    document.head.append(script)
  })
  window.groovyPlotly4_4_0.then(
    plotly => plotly.newPlot('$element', ${json(titled(all))}, ${json(titled(size + layout))}, ${json(settings)}),
    () => { document.getElementById('$element').textContent = "Couldn't load plotly.js from cdn.plot.ly" })
})()
</script>""".toString()
    data.displayId = element
    BaseKernel.notebookKernel().display(data)
    element
}

// %%
'displayPlotly(trace or traces, layout, config) shows a Plotly chart'
