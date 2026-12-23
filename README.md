<!--
SPDX-License-Identifier: Apache-2.0

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
-->

groovy-jupyter
==============

[![Binder](https://mybinder.org/badge_logo.svg)](https://mybinder.org/v2/gh/paulk-asert/groovy-jupyter/main?labpath=notebooks%2Fwhisky.ipynb)
[![Release](https://img.shields.io/github/v/release/paulk-asert/groovy-jupyter)](https://github.com/paulk-asert/groovy-jupyter/releases/latest)
[![Test](https://github.com/paulk-asert/groovy-jupyter/actions/workflows/test.yml/badge.svg?branch=main)](https://github.com/paulk-asert/groovy-jupyter/actions/workflows/test.yml)

A [Jupyter](https://jupyter.org/) kernel for [Apache Groovy](https://groovy.apache.org/)&trade;:
Groovy 6 in JupyterLab, Jupyter Notebook, [VS Code](docs/installing.md#vs-code), or anything else that runs Jupyter kernels.

Write a little code, see the answer, change it, and keep the notes, tables and charts with it, in one page you can share.
Any library on Maven Central is a line away. If you know Java, you already know enough Groovy to start.

**Try it without installing anything:** the Binder badge above opens JupyterLab in your
browser, with the kernel and the [example notebooks](#example-notebooks) ready to run.
(Binder [limits downloads](https://discourse.jupyter.org/t/mybinder-org-outbound-restrictions/39300)
for now, so notebooks that grab further libraries may not run there; `whisky` does.)

![Typing a GINQ query, a progress bar and an animated SVG chart into JupyterLab](demos/live.gif)

What you get
------------

* **Notebook sessions:** variables, methods, classes and imports carry from cell to cell.
* **Any library:** `@Grab` brings it from Maven Central, or your own repository. Groovy's JSON,
  XML, SQL, CSV, GINQ, date-time and NIO modules come with the kernel.
* **Rich output:** lists and sets of maps or records, maps, arrays and GINQ results show as tables, and SVG,
  PNG, HTML, Markdown and Vega-Lite charts display directly, updating in place if you like, and
  `saveGif` [animates them](docs/display.md#animated-gifs). Loops can show a
  [progress bar](docs/display.md#progress), and slow downloads say how far they've got.
* **Results your way:** [output transforms](docs/display.md#output-transforms), as in groovyConsole, choose how your own types
  show, `latex` typesets maths, and Swing components show as pictures.
* **Profiles:** one line, such as `profile 'spark'`, [sets a session up](#profiles) for data frames, machine learning,
  image processing, 3D charts, sliders and more.
* **Shared setup:** `runNotebook 'setup.ipynb'` runs another notebook's cells in this session.
* **The basics done well:** interrupting a cell stops it, failed `assert`s show Groovy's power
  assertions, other errors show the line of the cell that failed, and completion knows your
  variables. A kernel [built for Groovy 7](docs/installing.md#build-from-source) gets completion and tooltips from
  Groovy's own language server, which also knows your classes and grabbed libraries
  ([see it at work](docs/installing.md#build-from-source)).
* **Runs on JDK 17 or later;** JDK 25 is recommended.

Install
-------

You need [Jupyter](https://jupyter.org/install) (`pip install jupyterlab`, if you don't have it) and a JDK 17+ `java` on the
PATH. You don't need to install Groovy. Download
`groovy-jupyter-kernelspec-<version>.zip` from the
[releases page](https://github.com/paulk-asert/groovy-jupyter/releases), then:

```
unzip groovy-jupyter-kernelspec-<version>.zip
jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
```

Start `jupyter lab` and pick "Groovy" as the kernel, or run `jupyter console --kernel groovy`.
[Installing](docs/installing.md) covers choosing a JDK, JVM flags, several JDKs side by side,
building from source, and Google Colab.

A first notebook
----------------

A GINQ query shows as a table:

```groovy
languages = [[name: 'Groovy', born: 2003], [name: 'Java', born: 1995], [name: 'Kotlin', born: 2011]]
GQ { from l in languages where l.born > 2000 orderby l.born select l.name, l.born }
```

| name | born |
|---|---|
| Groovy | 2003 |
| Kotlin | 2011 |

And any library is a `@Grab` away:

```groovy
@Grab('org.apache.commons:commons-math3:3.6.1')
import org.apache.commons.math3.linear.*

m = MatrixUtils.createRealMatrix([[1, 1], [1, 0]] as double[][])
m**6   // Array2DRowRealMatrix{{13.0,8.0},{8.0,5.0}}
```

An [output transform](docs/display.md#output-transforms) shows its results your way:

```groovy
transforms << { if (it instanceof RealMatrix) latex("\\begin{pmatrix} ${it.data*.join(' & ').join(' \\\\ ')} \\end{pmatrix}") }
m**6
```

```math
\begin{pmatrix} 13.0 & 8.0 \\ 8.0 & 5.0 \end{pmatrix}
```

For bigger libraries, a profile does the setup: `profile 'tablesaw'` in a cell of its own grabs
Tablesaw, imports its classes, and shows its tables as HTML.

And `profile 'widgets'` puts controls on a closure:

![Dragging a slider changes how many rows a table has](demos/slider.gif)

While `profile 'plotly'` draws 3D charts you can turn:

![Turning a 3D surface chart](demos/surface.gif)

[Display](docs/display.md) has more on both.

On a kernel [built for Groovy 7](docs/installing.md#build-from-source), with JDK 25 or later, `profile 'groovy-fx'` lays out
[JavaFX](https://openjfx.io/) charts and controls in Groovy's own DSL, and shows them as pictures:

```groovy
fxNode {
    vbox(spacing: 10, padding: 16, alignment: 'CENTER') {
        label('Tasting notes', font: 20)
        pieChart(prefWidth: 340, prefHeight: 260, data: [Smoky: 9, Sweet: 28, Fruity: 40])
    }
}
```

<img src="demos/groovy-fx.png" width="300" alt="A pie chart headed Tasting notes, with slices for Smoky, Sweet and Fruity">

A panel can change as a cell works. In the [butterflies](notebooks/butterflies.ipynb) notebook, one shows a tiny neural
network turning noise into a butterfly that never existed:

<img src="notebooks/butterflies/forming.gif" width="340" alt="A panel in which noise becomes a blur and then, in ten steps, a sharp brown and yellow butterfly, with a strip of small pictures below keeping each step">

[JavaFX](docs/profiles.md#javafx) has more, including `profile 'javafx'`, which works on Groovy 6 too.

Example notebooks
-----------------

In [notebooks/](notebooks/), each with its data in a folder alongside. They open here on GitHub, with their results, so you
can read them before you install anything. Good ones to start with:

* [whisky](notebooks/whisky.ipynb) finds groups of similar whiskies, from data to charts
* [constraints](notebooks/constraints.ipynb) watches a solver work out a puzzle, one step at a time
* [diet](notebooks/diet.ipynb) looks for the cheapest healthy plate

Some libraries need a newer JDK than the kernel does, as listed.

**Machine learning**

| Notebook | What it shows | JDK |
|---|---|---|
| [whisky](notebooks/whisky.ipynb) | Clustering Scotch whiskies by flavour with Smile, and GINQ | 25+ |
| [whisky-matrix](notebooks/whisky-matrix.ipynb) | The same with Matrix's tables and charts | 25+ |
| [whisky-jitnn](notebooks/whisky-jitnn.ipynb) | k-means, PCA, t-SNE and an autoencoder with jitNN | 22+ |
| [whisky-python](notebooks/whisky-python.ipynb) | Experimental: Groovy and Python in one notebook, with a seaborn heatmap; needs Python with pandas, seaborn and SciPy, so not on Binder | 17+ |
| [iris](notebooks/iris.ipynb) | Classifying iris flowers with k-nearest neighbours, using Smile | 25+ |
| [iris-jitnn](notebooks/iris-jitnn.ipynb) | The same with jitNN | 22+ |
| [iris-dl4j](notebooks/iris-dl4j.ipynb) | A neural network with DeepLearning4j | 17+ |
| [iris-tribuo](notebooks/iris-tribuo.ipynb) | Where did this model come from? Tribuo's record of how a model was made, and a scikit-learn model loaded from ONNX | 17+ |
| [houseprices](notebooks/houseprices.ipynb) | Predicting house prices with linear regression, using Smile | 25+ |
| [houses-outliers](notebooks/houses-outliers.ipynb) | Which houses don't belong? Finding mistakes in the house prices with Tribuo's anomaly detection | 17+ |
| [butterflies](notebooks/butterflies.ipynb) | Butterflies from noise: a tiny diffusion model in jitNN, watched in a JavaFX panel built with Groovy's DSL; needs a kernel built for Groovy 7, so not on Binder | 25+ |

**Pictures and text**

| Notebook | What it shows | JDK |
|---|---|---|
| [resnet-djl](notebooks/resnet-djl.ipynb) | What's in the photo? A pretrained PyTorch ResNet run with DJL | 17+ |
| [visrec](notebooks/visrec.ipynb) | Which fruit is it? Four image classifiers behind JSR 381: a closure, DuckDB, Deep Netts and jitNN | 22+, or 17+ without jitNN |
| [blobs](notebooks/blobs.ipynb) | How many blobs? Counting and measuring with ImageJ, and how much the answer depends on the threshold | 17+ |
| [languageprocessing](notebooks/languageprocessing.ipynb) | Language detection, named entities and more with Apache OpenNLP | 21+ |

**Data and charts**

| Notebook | What it shows | JDK |
|---|---|---|
| [tornadoes](notebooks/tornadoes.ipynb) | 65 years of US tornadoes with Tablesaw and GINQ, mapped on a GPU | 22+, or 17+ without the map |
| [life-expectancy](notebooks/life-expectancy.ipynb) | World Bank data from CSV, Excel and JSON with DFLib, charted with ECharts and Matrix, moving bubbles included | 21+ |
| [candles](notebooks/candles.ipynb) | Did COVID-19 change scented candle reviews? Excel with Apache Fesod, and Vega-Lite charts | 17+ |
| [candles-svg](notebooks/candles-svg.ipynb) | The same with hand-rolled SVG charts | 17+ |
| [candles-beakerx](notebooks/candles-beakerx.ipynb) | The original BeakerX notebook, run unchanged with `profile 'beakerx'` | 17+ |
| [fruit](notebooks/fruit.ipynb) | Fruit salad with Eclipse Collections: multimaps, bags and partitions, and what colour a peach really is | 17+ |

**Maths and puzzles**

| Notebook | What it shows | JDK |
|---|---|---|
| [constraints](notebooks/constraints.ipynb) | Watching a constraint solver think: Choco solves SEND + MORE = MONEY, and records each step for an animation and a search tree | 17+ |
| [diet](notebooks/diet.ipynb) | The cheapest healthy plate: linear programming with Hipparchus, and how the plate changes as a limit moves | 17+ |
| [kalman](notebooks/kalman.ipynb) | Kalman filters for old-fashioned games, with moles: dodging a catapulted turnip and tracking a kart, using Hipparchus | 21+ |
| [matrices](notebooks/matrices.ipynb) | Fibonacci's rabbits, kangaroos and shapes with Commons Math and EJML, their matrices shown as maths by an output transform | 17+ |
| [shapes3d](notebooks/shapes3d.ipynb) | A spring, knots and a splash in 3D with JavaFX and FXyz; needs a Mac to draw them | 25+ |

**Spark, language models and Colab**

| Notebook | What it shows | JDK |
|---|---|---|
| [spark](notebooks/spark.ipynb) | Apache Spark 4.3 in the kernel: SQL and user-defined functions | 17, 21 or 25 |
| [spark-connect](notebooks/spark-connect.ipynb) | A Spark Connect client, with a server in Docker | 17+ |
| [ai](notebooks/ai.ipynb) | Local AI models with Ollama4j and LangChain4j; needs [Ollama](https://ollama.com/) running | 17+ |
| [neural-engine](notebooks/neural-engine.ipynb) | CPU, GPU or Neural Engine? A photo with ONNX Runtime and a Sherlock Holmes story with Gemma 4, on the chip in a Mac that most local AI doesn't use; needs an Apple silicon Mac, and macOS 27 for the story | 20+ |
| [colab-kernel-bootstrap](notebooks/colab-kernel-bootstrap.ipynb) | Installs the kernel on Google Colab, GPU included | |

On GitHub, Vega-Lite charts show as pictures saved with the notebook, so there's nothing to point at, and ECharts charts don't
show at all. Run the notebooks to see those, on Binder for example.

Profiles
--------

Load one in a cell of its own, as its imports apply to later cells. `profiles()` lists them all.

| Profile | What it sets up |
|---|---|
| `spark`, `spark-connect` | Apache Spark 4.3, in the kernel or as a Spark Connect client, with `sql 'select ...'` |
| `smile`, `dl4j` | Smile 7 and DeepLearning4j machine learning |
| `djl` | DJL running PyTorch models, with `Classifications` shown as a table and `Image` as a picture |
| `tribuo` | Tribuo machine learning, with ONNX models from Python and elsewhere, and models that say how they were made |
| `imagej` | ImageJ image processing, as `ij`, with images shown as pictures |
| `jitnn`, `jitnn-gpu` | jitNN machine learning on the CPU, or on a GPU through TornadoVM |
| `tablesaw`, `dflib`, `matrix` | Data frames and charts |
| `widgets` | Sliders, checkboxes, dropdowns and text boxes: `interact(n: 1..25) { n -> ... }` |
| `plotly` | Plotly charts, 3D ones included, with `displayPlotly` |
| `javafx`, `groovy-fx` | JavaFX charts, controls and shapes as pictures, `plotFx` for functions, and Groovy 7's DSL for them |
| `python` | Experimental: `%%python` cells, run by your own Python, passing values to and from Groovy |
| `duckdb` | DuckDB as `duckdb`, a Groovy `Sql`: `duckdb.rows "select * from 'data.csv'"` shows a table |
| `eclipse-collections` | Eclipse Collections, with bags, multimaps and partitions shown as tables |
| `groovy-yaml`, `groovy-toml`, `groovy-templates`, ... | Groovy's other modules, at the kernel's Groovy version |
| `slf4j-quiet`, `slf4j-fallback`, `log4j-quiet` | Quiet logging for libraries that use SLF4J or the Log4j 2 API, and `logLevel(...)` to see more |
| `beakerx` | Runs notebooks written for BeakerX nearly as they are |

[Profiles](docs/profiles.md) covers versions and pinning, writing your own, settings, imports
and logging.

More documentation
------------------

* [Installing](docs/installing.md): JDKs, JVM flags, building from source, Colab and Binder
* [Display](docs/display.md): tables, the `display...` helpers, and libraries that display
  themselves
* [Profiles](docs/profiles.md): the details
* [Coming from BeakerX](docs/beakerx-migration.md): running BeakerX notebooks, or porting them
* [Apache Zeppelin](docs/zeppelin.md): using the kernel through Zeppelin's Jupyter bridge
* [Design](docs/design.md): how the kernel is built, and its current limitations
* [Demos](demos/README.md): how the animations here are recorded
* [Releasing](docs/releasing.md): for maintainers

Questions, ideas and contributions
----------------------------------

All are welcome, and you don't need to know how the kernel works. If something doesn't work, or you'd like it to do more,
[open an issue](https://github.com/paulk-asert/groovy-jupyter/issues). For a problem, say which JDK and frontend you use, and
include a cell that shows it. For Groovy itself, there are its [mailing lists](https://groovy-lang.org/mailing-lists.html).

A notebook about something you enjoy, or a [profile](docs/profiles.md#your-own-profiles) for a library you use, makes a good first
pull request. So does fixing anything in the docs that confused you. `./gradlew build` runs the tests, and
`./gradlew installKernelSpec` installs the kernel you've built. [Design](docs/design.md) explains how it fits together.

License
-------

This project is licensed under the [Apache License, Version 2.0](LICENSE); see
also [NOTICE](NOTICE). The kernelspec zip bundles third-party jars: its LICENSE
and NOTICE list each one with its licence and required notices (assembled from
[src/dist](src/dist) by `./gradlew binaryLegal`, which fails the build if a
bundled jar isn't listed), and its `licenses/` directory holds the
non-Apache licence texts.
