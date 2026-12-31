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

# Example notebooks

Each opens here on GitHub with its results, so you can read them before you install anything. Its data is in a folder alongside.
To run them, [install the kernel](../docs/installing.md), or open them
[on Binder](https://mybinder.org/v2/gh/paulk-asert/groovy-jupyter/main?labpath=notebooks%2Fwhisky.ipynb), where
[a few won't run](../docs/online.md#binder).

Good ones to start with:

* [whisky](whisky.ipynb) finds groups of similar whiskies, from data to charts
* [constraints](constraints.ipynb) watches a solver work out a puzzle, one step at a time
* [diet](diet.ipynb) looks for the cheapest healthy plate

Some libraries need a newer JDK than the kernel does, as listed. A few notebooks need something else running or installed,
which they say at the top.

## Machine learning

| Notebook | What it shows | JDK |
|---|---|---|
| [whisky](whisky.ipynb) | Clustering Scotch whiskies by flavour with Smile, and GINQ | 25+ |
| [whisky-matrix](whisky-matrix.ipynb) | The same with Matrix's tables and charts | 25+ |
| [whisky-jitnn](whisky-jitnn.ipynb) | k-means, PCA, t-SNE and an autoencoder with jitNN, then maps with anchors, flat and in 3D, and what the groups on them taste like | 22+ |
| [whisky-flink](whisky-flink.ipynb) | k-means written with Apache Flink, SQL included, an animation of it at work, and an XChart radar chart of what it finds | 17+ |
| [whisky-ignite](whisky-ignite.ipynb) | A table shared by three Apache Ignite nodes, k-means that goes to the data, and what happens when a node is unplugged | 17+ |
| [whisky-wayang](whisky-wayang.ipynb) | k-means with Apache Wayang, which runs it on Java streams or Apache Spark, and two checkboxes to choose | 17+ |
| [whisky-iceberg](whisky-iceberg.ipynb) | An Apache Iceberg table that remembers its past: a bad SQL update, seen and undone, with Spark 4.1 beside it | 17+ |
| [whisky-map](whisky-map.ipynb) | Does whisky taste of where it's made? Maps, distances from the sea and a tour of Islay with Apache Sedona, on Spark 4.1 | 17+ |
| [whisky-jfreechart](whisky-jfreechart.ipynb) | If you like this whisky, try... Flavours as spider charts with JFreeChart, and groups with Hipparchus | 21+ |
| [whisky-python](whisky-python.ipynb) | Experimental: Groovy and Python in one notebook, with a seaborn heatmap; needs Python with pandas, seaborn and SciPy, so not on Binder | 17+ |
| [iris](iris.ipynb) | Classifying iris flowers with k-nearest neighbours, using Smile | 25+ |
| [iris-jitnn](iris-jitnn.ipynb) | The same with jitNN | 22+ |
| [iris-dl4j](iris-dl4j.ipynb) | A neural network with DeepLearning4j | 17+ |
| [iris-tribuo](iris-tribuo.ipynb) | Where did this model come from? Tribuo's record of how a model was made, and a scikit-learn model loaded from ONNX | 17+ |
| [houseprices](houseprices.ipynb) | Predicting house prices with linear regression, using Smile | 25+ |
| [houses-outliers](houses-outliers.ipynb) | Which houses don't belong? Finding mistakes in the house prices with Tribuo's anomaly detection | 17+ |
| [butterflies](butterflies.ipynb) | Butterflies from noise: a tiny diffusion model in jitNN, watched in a JavaFX panel built with Groovy's DSL; needs a [Groovy 7 kernel](../docs/multiple-kernels.md#groovy-6-and-groovy-7), which Binder has | 25+ |

## Pictures and text

| Notebook | What it shows | JDK |
|---|---|---|
| [resnet-djl](resnet-djl.ipynb) | What's in the photo? A pretrained PyTorch ResNet run with DJL | 17+ |
| [handwriting](handwriting.ipynb) | Draw a digit, and two neural networks say what it is: one made by hand from matrices, and one with jitNN; needs the [ipywidgets extension](../docs/display.md#widgets) to draw | 22+ |
| [visrec](visrec.ipynb) | Which fruit is it? Four image classifiers behind JSR 381: a closure, DuckDB, Deep Netts and jitNN | 22+, or 17+ without jitNN |
| [christmas-trees](christmas-trees.ipynb) | Which bit of science is the most Christmas tree? Three judges: geometry, CLIP and ResNet-50, both imported from ONNX by jitNN; downloads 400 MB of models and its pictures, so not on Binder | 22+ |
| [anchored-maps](anchored-maps.ipynb) | Flattening 3D emojis, and then handwriting: why t-SNE's maps can mislead, and how anchors, an idea from AnchorMap, put that right, on a GPU with jitNN; too much for Binder | 22+ |
| [blobs](blobs.ipynb) | How many blobs? Counting and measuring with ImageJ, and how much the answer depends on the threshold | 17+ |
| [languageprocessing](languageprocessing.ipynb) | Language detection, named entities and more with Apache OpenNLP | 21+ |
| [clippy](clippy.ipynb) | It looks like you're writing a notebook. Would you like help? A 3 MB language model for microcontrollers, taken apart and run in plain Groovy, with no library | 21+ |
| [bard](bard.ipynb) | From monkeys to the bard: typing at random, evolving, copying from the plays, and a 1.5 MB language model in plain Groovy, then a quiz to tell them from Shakespeare | 21+ |

## Data and charts

| Notebook | What it shows | JDK |
|---|---|---|
| [tornadoes](tornadoes.ipynb) | 65 years of US tornadoes with Tablesaw and GINQ, mapped on a GPU, which races the CPU | 22+, or 17+ without the map |
| [heatwave](heatwave.ipynb) | She's 48 today, mate! A weather map of Australia from 600 thermometers with Apache Sedona, on Spark 4.1, how far to believe it, where the heat is unusual, and animations of it crossing the country | 17+ |
| [life-expectancy](life-expectancy.ipynb) | World Bank data from CSV, Excel and JSON with DFLib, charted with ECharts and Matrix, moving bubbles included | 21+ |
| [candles](candles.ipynb) | Did COVID-19 change scented candle reviews? Excel with Apache Fesod, and Vega-Lite charts | 17+ |
| [candles-svg](candles-svg.ipynb) | The same with hand-rolled SVG charts | 17+ |
| [candles-beakerx](candles-beakerx.ipynb) | The original BeakerX notebook, run unchanged with `profile 'beakerx'` | 17+ |
| [rides-datafusion](rides-datafusion.ipynb) | The quickest way to read a file is not to: Apache DataFusion answers a question from 0.1 MB of a 147 MB file, and shows how; needs a Mac or Linux | 17+ |
| [datasketches](datasketches.ipynb) | Counting without remembering: 3 million strings from the JDK in a few kilobytes with Apache DataSketches, how it works, and how far off it is | 25+ |
| [fruit](fruit.ipynb) | Fruit salad with Eclipse Collections: multimaps, bags and partitions, and what colour a peach really is | 17+ |

## Maths and puzzles

| Notebook | What it shows | JDK |
|---|---|---|
| [constraints](constraints.ipynb) | Watching a constraint solver think: Choco solves SEND + MORE = MONEY, and records each step for an animation and a search tree | 17+ |
| [puzzles](puzzles.ipynb) | Eight queens, sudoku, knights and knaves, the shortest ruler and unsellable nuggets, all solved by Choco | 17+ |
| [diet](diet.ipynb) | The cheapest healthy plate: linear programming with Hipparchus, and how the plate changes as a limit moves | 21+ |
| [whisky-run](whisky-run.ipynb) | Six vans, 62 distilleries, one day: Timefold plans the rounds as you watch, and again when a van breaks down, then OptaPlanner has a go | 21+ |
| [kalman](kalman.ipynb) | Kalman filters for old-fashioned games, with moles: dodging a catapulted turnip and tracking a kart, using Hipparchus | 21+ |
| [matrices](matrices.ipynb) | Fibonacci's rabbits, kangaroos and shapes with Commons Math and EJML, their matrices shown as maths by an output transform | 17+ |
| [loops](loops.ipynb) | Large scary maths symbols are just loops: Σ and Π next to the many ways Groovy can say them, and maths drawn from a closure | 17+ |
| [pour](pour.ipynb) | Text turned to water, and poured: a little language for cups, leaks, honey and oil, inspired by a winner of the obfuscated C contest, with complex numbers for vectors. It pours its own source code too | 17+ |
| [flood](flood.ipynb) | The maths behind the splash: the word Groovy falls as 73,000 drops, live on a GPU with TornadoVM, which races the CPU | 22+, and a GPU |
| [splines](splines.ipynb) | Curves made from straight lines, with sliders to pull them about, and a box that leaps: highlights of Freya Holmér's video on splines | 17+ |
| [rollercoaster](rollercoaster.ipynb) | A roller coaster from thirty points and a spline, to watch or ride, with the g-force; drawn with Groovy's DSL for JavaFX, so it needs a [Groovy 7 kernel](../docs/multiple-kernels.md#groovy-6-and-groovy-7), which Binder has | 25+ |
| [shapes3d](shapes3d.ipynb) | A spring, knots and a splash in 3D with JavaFX and FXyz; needs a Mac to draw them | 25+ |

## Spark, Flink, Beam, other languages, language models and Colab

| Notebook | What it shows | JDK |
|---|---|---|
| [spark](spark.ipynb) | Apache Spark 4.3 in the kernel: SQL and user-defined functions | 17, 21 or 25 |
| [spark-connect](spark-connect.ipynb) | A Spark Connect client, with a server in Docker | 17+ |
| [flink-streaming](flink-streaming.ipynb) | Orders at a busy bar, with Apache Flink: a chart that grows as they arrive, what to do about late ones, and an alert | 17+ |
| [quiz-beam](quiz-beam.ipynb) | Who won the quiz? Scores held up in a tunnel, and when to give an answer or take it back, with Apache Beam | 17+ |
| [babel](babel.ipynb) | One JVM, nine languages: JavaScript, Ruby, Kotlin, Python 2.7, Lua, BoxLang, Scala and Clojure build a tower with Groovy, handing each other their objects through `javax.script` (JSR 223) | 21+ |
| [jitllm](jitllm.ipynb) | How big does a language model need to be? Three sizes of one, run inside the kernel by jitLLM, caught out and put to work; downloads up to 7.5 GB of models, so not on Binder | 22+ |
| [ai](ai.ipynb) | Local AI models with Ollama4j and LangChain4j; needs [Ollama](https://ollama.com/) running | 17+ |
| [neural-engine](neural-engine.ipynb) | CPU, GPU or Neural Engine? A photo with ONNX Runtime and a Sherlock Holmes story with Gemma 4, on the chip in a Mac that most local AI doesn't use; needs an Apple silicon Mac, and macOS 27 for the story | 20+ |
| [colab-kernel-bootstrap](colab-kernel-bootstrap.ipynb) | Installs the kernel on Google Colab, GPU included | |

On GitHub, Vega-Lite charts show as pictures saved with the notebook, so there's nothing to point at, and in place of sliders is what
they first showed. ECharts charts don't show at all. Run the notebooks to see those, on Binder for example.
