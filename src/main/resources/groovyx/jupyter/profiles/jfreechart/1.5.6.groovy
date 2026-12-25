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
// JFreeChart 1.5.6 charts, shown as pictures: ChartFactory, the plots and common datasets imported
//
// A chart that's a cell's result, or that you display, is drawn 600 by 400: chartPicture(chart, 900, 300) gives another
// size. Neither needs a window. JFreeChart's ChartPanel shows too, as other Swing components do.
provides 'chartPicture'

// %%
@Grab('org.jfree:jfreechart:1.5.6')
import org.jfree.chart.*
import org.jfree.chart.plot.*
import org.jfree.data.category.DefaultCategoryDataset
import org.jfree.data.general.DefaultPieDataset
import org.jfree.data.xy.DefaultXYDataset
import org.jfree.data.xy.DefaultXYZDataset
import org.jfree.data.xy.XYSeries
import org.jfree.data.xy.XYSeriesCollection

// %%
import org.dflib.jjava.jupyter.kernel.BaseKernel

import java.awt.Component
import java.awt.Graphics
import java.awt.geom.Rectangle2D
import javax.swing.Icon

/** A chart as a picture of the size you ask for. The kernel draws it at twice that, so it's sharp on HiDPI screens. */
Icon chartPicture(JFreeChart chart, int width = 600, int height = 400) {
    new Icon() {
        int getIconWidth() { width }

        int getIconHeight() { height }

        void paintIcon(Component c, Graphics g, int x, int y) { chart.draw(g, new Rectangle2D.Double(x, y, width, height)) }

        String toString() { "JFreeChart: ${chart.title?.text ?: 'untitled'}" }
    }
}

def renderer = BaseKernel.notebookKernel().renderer
renderer.createRegistration(JFreeChart).preferring('image/png').register { chart, context ->
    context.outputContainer.assign(renderer.render(chartPicture(chart)))
}

"JFreeChart 1.5.6: e.g. ChartFactory.createLineChart('Sales', 'month', 'total', dataset)"
