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
// XChart 4.0.4 charts, shown as pictures: org.knowm.xchart.* imported, e.g. new XYChartBuilder().title('Waves').build()
//
// A chart that's a cell's result, or that you display, is drawn at its own size. That needs no window, so in code
// written for one, put the chart in place of new SwingWrapper(chart).displayChart().
@Grab('org.knowm.xchart:xchart:4.0.4')
import org.knowm.xchart.*
import org.knowm.xchart.style.Styler

// %%
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.knowm.xchart.internal.chartpart.IChart

import java.awt.Component
import java.awt.Graphics
import javax.swing.Icon

// The kernel draws icons at twice their size, so they're sharp on HiDPI screens, and needs no display to
def renderer = BaseKernel.notebookKernel().renderer
renderer.createRegistration(IChart).preferring('image/png').register { chart, context ->
    def icon = [getIconWidth : { chart.width },
                getIconHeight: { chart.height },
                paintIcon    : { Component c, Graphics g, int x, int y -> chart.paint(g, chart.width, chart.height) }] as Icon
    context.outputContainer.assign(renderer.render(icon))
    context.outputContainer.putText("${chart.class.simpleName}: ${chart.title}".toString())
}

"XChart 4.0.4: e.g. QuickChart.getChart('Squares', 'x', 'y', 'x²', [1, 2, 3], [1, 4, 9])"
