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

![Typing a GINQ query, a progress bar and an animated SVG chart into JupyterLab](demos/live.gif)

* **Results you can see:** tables, charts, pictures, maths, [JavaFX charts and controls](docs/profiles.md#javafx), animations and
  progress bars, updated as a cell runs
* **Any library:** `@Grab` it, or have a [profile](docs/profiles.md) set up Spark, data frames or machine learning in one line
* **Maps:** [Apache Sedona](docs/profiles.md#sedona) answers questions about places in SQL, and draws the results.
  [Does whisky taste of where it's made?](notebooks/whisky-map.ipynb)
* **Other languages alongside:** [Ruby, Scala, Kotlin, JavaScript and more](notebooks/babel.ipynb) in the same session, through Java's own scripting
  support (JSR 223)
* **Notebooks that carry on:** variables, methods, classes and imports pass from cell to cell, and from other notebooks
* **Clear errors:** the line of the cell that failed, and Groovy's power assertions
* **A look inside:** [your variables](docs/display.md#variables) listed beside the notebook, [breakpoints](docs/display.md#breakpoints) as
  an experiment, and [how hard the machine is working](docs/profiles.md#monitoring)

Try it
------

[Open it on Binder](https://mybinder.org/v2/gh/paulk-asert/groovy-jupyter/main?labpath=notebooks%2Fwhisky.ipynb), with nothing to
install: JupyterLab in your browser, with the kernel and the example notebooks ready to run.
[Google Colab](docs/online.md#google-colab) works too.

Install
-------

You need [Jupyter](https://jupyter.org/install) (`pip install jupyterlab`, if you don't have it) and a JDK, 17 or later. You don't
need to install Groovy. Download `groovy-jupyter-kernelspec-<version>.zip` from the
[latest release](https://github.com/paulk-asert/groovy-jupyter/releases/latest), then:

```
unzip groovy-jupyter-kernelspec-<version>.zip
jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
```

Start `jupyter lab` and pick "Groovy" as the kernel. [Installing](docs/installing.md) has more, including VS Code and choosing a JDK.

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

And `profile 'widgets'`, in a cell of its own, lets you put controls on a closure:

![Dragging a slider changes how many rows a table has](demos/slider.gif)

Then have a look at the [example notebooks](notebooks/README.md). [whisky](notebooks/whisky.ipynb) is a good first one.
Its 86 whiskies also make two maps. On the left, [whisky-map](notebooks/whisky-map.ipynb) asks how smoky your nearest one is. On the right,
in [whisky-jitnn](notebooks/whisky-jitnn.ipynb), those that taste alike are close together, and the very smoky ones are off by themselves:

<p>
<a href="notebooks/whisky-map.ipynb"><img src="demos/map.png" height="360" alt="A map of Scotland divided up by the nearest distillery, with darker areas where its whisky is smokier: the darkest are on Islay"></a>
<a href="notebooks/whisky-jitnn.ipynb"><img src="demos/map3d.gif" height="360" alt="Whiskies as dots in a slowly turning box, in four colors: light and floral, rich and honeyed, a little smoky, and very smoky, which are far from the rest"></a>
</p>

[rollercoaster](notebooks/rollercoaster.ipynb) builds a roller coaster from thirty points, then takes you for a ride:

![On board a wireframe roller coaster, down the first drop and round a loop, with the speed and the g-force showing](demos/rollercoaster.gif)

Documentation
-------------

* [Overview](docs/README.md): what it can do, with pictures, and a list of all the pages
* [Installing](docs/installing.md), and [multiple kernels](docs/multiple-kernels.md): Groovy 6 and 7, or different JDKs, side by side
* [Example notebooks](notebooks/README.md)
* [Display](docs/display.md): tables, charts, pictures, animations and widgets
* [Profiles](docs/profiles.md)

Questions, ideas and contributions
----------------------------------

All are welcome, and you don't need to know how the kernel works. If something doesn't work, or you'd like it to do more,
[open an issue](https://github.com/paulk-asert/groovy-jupyter/issues). For a problem, say which JDK and frontend you use, and
include a cell that shows it. For Groovy itself, there are its [mailing lists](https://groovy-lang.org/mailing-lists.html).

A notebook about something you enjoy, or a [profile](docs/profiles.md#your-own-profiles) for a library you use, makes a good first
pull request. So does fixing anything in the docs that confused you. `./gradlew build` runs the tests, and
`./gradlew installKernelSpec` installs the kernel you've built. [Building from source](docs/building.md) has the details, and
[Design](docs/design.md) explains how it fits together.

License
-------

This project is licensed under the [Apache License, Version 2.0](LICENSE); see
also [NOTICE](NOTICE). The kernelspec zip bundles third-party jars: its LICENSE
and NOTICE list each one with its licence and required notices (assembled from
[src/dist](src/dist) by `./gradlew binaryLegal`, which fails the build if a
bundled jar isn't listed), and its `licenses/` directory holds the
non-Apache licence texts.
