<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Groovy in notebooks

groovy-jupyter is an [Apache Groovy](https://groovy.apache.org/) kernel for [Jupyter](https://jupyter.org/). You write code in
cells, run them in any order, and keep the results, notes and charts beside the code, in one page you can share. If you know Java,
you already know enough Groovy to start.

These pages describe the kernel in development, and say "from 0.8.0" of what isn't released yet. Here are the
[docs for 0.7.0](https://github.com/paulk-asert/groovy-jupyter/tree/v0.7.0/docs), the latest release.

## Start here

* [Try it online](online.md), on Binder or Google Colab
* [Install it](installing.md)
* [Multiple kernels](multiple-kernels.md): Groovy 6 and 7, or different JDKs, side by side
* [Example notebooks](../notebooks/README.md): machine learning, charts, puzzles and more

## Use it

* [Display](display.md): tables, charts, pictures, animations, progress and widgets, and your variables and breakpoints
* [Profiles](profiles.md): one line sets a session up for Spark, Flink, maps, data frames, machine learning and more
* [Coming from BeakerX](beakerx-migration.md): running BeakerX notebooks, or porting them
* [Apache Zeppelin](zeppelin.md): using the kernel through Zeppelin's Jupyter bridge
* [JVM flags](jvm-flags.md): the ones the kernel starts with, and adding your own

## Work on it

* [Building from source](building.md), for Groovy 6 or 7, and the kernel on Maven Central
* [Design](design.md): how the kernel is built, and its current limitations
* [Profile settings](profile-settings.md): the design behind `profileSettings`, and what's still to come
* [Assessment](assessment.md): the background, the alternatives and the original plan
* [Demos](../demos/README.md): how the animations here are recorded
* [Releasing](releasing.md): for maintainers

## What it can do

### Ask questions of your data

Lists of maps or records, maps, arrays and GINQ results show as [tables](display.md#shown-as-tables). Progress bars and charts
update as a cell runs.

![Typing a GINQ query, a progress bar and an animated SVG chart into JupyterLab](../demos/live.gif)

### Use any library

`@Grab` brings a library from Maven Central, or your own repository:

```groovy
@Grab('org.apache.commons:commons-math3:3.6.1')
import org.apache.commons.math3.linear.*

m = MatrixUtils.createRealMatrix([[1, 1], [1, 0]] as double[][])
m**6   // Array2DRowRealMatrix{{13.0,8.0},{8.0,5.0}}
```

Languages are libraries too. In the [babel](../notebooks/babel.ipynb) notebook, JavaScript, Ruby, Kotlin, Python 2.7, Lua, BoxLang, Scala and
Clojure share one session with Groovy, through Java's own `javax.script` (JSR 223).

### Query files, tables and streams

Profiles bring [SQL engines](profiles.md) into the kernel: DuckDB, Apache DataFusion, Spark and Flink. An [Apache Iceberg](profiles.md#iceberg) table
remembers its past, so you can undo a mistake:

```groovy
profile 'iceberg'
iceberg.create 'whisky', [[name: 'Ardbeg', smoky: 4], [name: 'Scapa', smoky: 1]]
iceberg.update('whisky', [name: 'Scapa']) { it.smoky = 5 }
iceberg.rollback 'whisky', iceberg.history('whisky')[0].snapshot
```

### Put things on a map

From 0.8.0, `profile 'spark:4.1', 'sedona'` adds places to Spark's SQL with [Apache Sedona](profiles.md#sedona): how far apart they are, what's inside
what, and which is nearest. `sedona.map` draws the answers. The [whisky-map](../notebooks/whisky-map.ipynb) notebook finds out whether
whisky tastes of where it's made:

<img src="../demos/map.png" width="340" alt="A map of Scotland divided up by the nearest distillery, with darker areas where its whisky is smokier: the darkest are on Islay">

### Train a model, or ask one

There are profiles for [machine learning](profiles.md) with Smile, Tribuo, DeepLearning4j, DJL and jitNN. `profile 'jitllm'` runs a
[language model](profiles.md#language-models) inside the kernel, with no server or account:

```groovy
profile 'jitllm'
jitllm.stream 'Explain a closure to a Java programmer, in two sentences.'
```

The [clippy](../notebooks/clippy.ipynb) notebook takes a tiny one apart, to show how it works.

### Show results your way

An [output transform](display.md#output-transforms) chooses how a type shows. This one has the matrix above shown as maths:

```groovy
transforms << { if (it instanceof RealMatrix) latex("\\begin{pmatrix} ${it.data*.join(' & ').join(' \\\\ ')} \\end{pmatrix}") }
m**6
```

```math
\begin{pmatrix} 13.0 & 8.0 \\ 8.0 & 5.0 \end{pmatrix}
```

### Put controls on a closure

`profile 'widgets'` adds [sliders, checkboxes, dropdowns and text boxes](display.md#widgets):

![Dragging a slider changes how many rows a table has](../demos/slider.gif)

The [splines](../notebooks/splines.ipynb) notebook uses them to explain curves.

### Turn a chart around

`profile 'plotly'` draws [Plotly charts](display.md#plotly-charts), 3D ones included:

![Turning a 3D surface chart](../demos/surface.gif)

### Draw with JavaFX

`profile 'javafx'` shows [JavaFX](profiles.md#javafx) charts and controls as pictures. With a [Groovy 7 kernel](multiple-kernels.md#groovy-6-and-groovy-7),
`profile 'groovy-fx'` builds them in Groovy's own DSL. In the [butterflies](../notebooks/butterflies.ipynb) notebook, a panel shows a
tiny neural network turning noise into a butterfly that never existed:

<img src="../notebooks/butterflies/forming.gif" width="340" alt="A panel in which noise becomes a blur and then, in ten steps, a sharp brown and yellow butterfly, with a strip of small pictures below keeping each step">

The [rollercoaster](../notebooks/rollercoaster.ipynb) notebook builds a ride from thirty points, and [`saveGif`](display.md#animated-gifs) films it:

![On board a wireframe roller coaster, down the first drop and round a loop, with the speed and the g-force showing](../demos/rollercoaster.gif)

### Get the basics right

* Variables, methods, classes and imports carry from cell to cell, and `runNotebook 'setup.ipynb'` runs another notebook's cells in
  this session.
* Interrupting a cell stops it.
* A failed `assert` shows Groovy's power assertion, and other errors show the line of the cell that failed.
* Groovy's JSON, XML, SQL, CSV, GINQ, date-time and NIO modules come with the kernel, and [profiles](profiles.md#groovys-modules)
  bring the rest.

### See what's going on

From 0.8.0, JupyterLab lists [your variables](display.md#variables) beside the notebook. As an experiment, it also has
[breakpoints](display.md#breakpoints), to pause a cell and go on a step at a time, or to stop where an error came from:

![A cell paused at a division by zero, showing that people is 0](../demos/errors.png)

`profile 'monitor'` charts [how much of the CPU, memory and GPU](profiles.md#monitoring) some code takes.

### Complete and explain code

Completion knows your variables. A [Groovy 7 kernel](multiple-kernels.md#groovy-6-and-groovy-7) adds Groovy's own language server, which also knows
your classes and grabbed libraries, and shows a method's signature:

![Completing a chain of calls, then showing a method's signature, with a Groovy 7 kernel](../demos/completion.gif)
