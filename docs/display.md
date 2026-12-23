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


# Display

A cell's last value is shown in the richest form the kernel knows for it, and any cell can
display more along the way.

## Shown as tables

* A `List` of `Map`s, such as `CsvSlurper` rows, shows as an HTML table. So does a list or array of
  records, if they're all of one type.
* A `Map` shows as a two-column table.
* A GINQ result shows as a table, with a column for each selected value.
* A two-dimensional array, or a list of arrays, shows as a grid of values, up to 50 columns wide.

Tables show their first 100 rows, unless you [change that](#settings), and say how many there are. Other arrays show as text, such as
`[1.5, 2.5]`, up to 100 values. Everything also comes as plain
text, for console frontends.

### Settings

`displaySettings` changes how many rows tables show, and rounds the numbers in tables and arrays:

```groovy
displaySettings rows: 20, decimals: 2
```

* `rows`: the most rows a table shows, or 0 for all of them, which can make for a very large notebook. The default is 100.
* `decimals`: how many decimal places to round to, so that 2.5 shows as 2.50. Only what's shown is rounded, and whole-number
  types such as `int` stay whole. By default, numbers show in full.

They last for the session. A setting you leave out stays as it was, `null` puts its default back, and `displaySettings()` shows them
all.

Both also apply to DFLib's data frames, in the `dflib` profile. Tablesaw's tables take `rows`, but each of their columns formats its
own numbers. Matrix draws its own tables, so neither applies to those.

## Display helpers

Each `display...` helper returns a display id that the matching `update...` call
(`updateSvg(id, svg)`, `updateVegaLite(id, spec)`, ...) redraws in place. End a cell with
`HIDDEN` to suppress its own result.

```groovy
displaySvg("<svg xmlns='http://www.w3.org/2000/svg' width='120' height='40'>...</svg>")
displayVegaLite([mark: 'point', data: [values: rows],
                 encoding: [x: [field: 'a', type: 'quantitative'], y: [field: 'b', type: 'quantitative']]])
```

* `displaySvg` also sends a PNG rendering of the SVG. JupyterLab won't render SVG from an
  untrusted notebook (one just cloned, say) but does render PNG; frontends that can show the
  SVG still prefer it, keeping hover titles. SVG from renderer extensions (e.g.
  `matrix-jupyter` charts) gets the same PNG copy.
* `displayVegaLite` takes a Groovy map, a JSON string, or anything whose `toString()` is the
  spec, e.g. a Smile `smile.plot.vega.View` or the Jackson `ObjectNode` from its `spec()`. It
  is sent as `application/vnd.vegalite.v5+json`, which JupyterLab renders natively (Smile 7's
  v6 specs render fine) and treats as safe in untrusted notebooks. GitHub and nbviewer don't
  render Vega-Lite; they show a short text placeholder.
* `displayPng(bytes)` shows a PNG at its natural size; `displayPng(bytes, width, height)` sets
  the displayed size, e.g. half of what it was rendered at, to stay crisp on HiDPI screens.
  `updatePng(id, bytes)` (or `updatePng(id, bytes, width, height)`) replaces it, e.g. to
  animate the frames of a simulation.
* Also: `displayHtml`, `displayMarkdown`.

## Animated GIFs

Updating a picture in place animates it only while the cell runs. `saveGif` saves the frames as a GIF, which plays
anywhere, GitHub included:

```groovy
frames = (1..20).collect { n -> "<svg xmlns='http://www.w3.org/2000/svg' width='220' height='40'><circle cx='${n * 10}' cy='20' r='9'/></svg>" }
saveGif('images/ball.gif', frames, 100)
```

The number is how long to show each frame, in milliseconds. A closure can give each its own time, here holding the last for
three seconds:

```groovy
saveGif('images/ball.gif', frames) { it == frames.size() - 1 ? 3000 : 100 }
```

Each frame is a `BufferedImage`, the bytes of a PNG, or an SVG string, and they must all be the same size. To show the GIF, put
`![A ball rolling](images/ball.gif)` in a Markdown cell. GIFs have 256 colours a frame and no half-transparent pixels, so
anything see-through is drawn on white. The [constraints](../notebooks/constraints.ipynb), [diet](../notebooks/diet.ipynb) and
[life-expectancy](../notebooks/life-expectancy.ipynb) notebooks each make one.

## Progress

`progress` goes through a number of steps, or the items of a collection, with a bar that shows how
far it is and how long it has taken:

```groovy
progress(100) { i -> train(i) }
progress(files, 'Reading') { file -> read(file) }
```

A cell whose `@Grab` or `profile` takes a while to download shows the file it's on, then how many
there were. Nothing shows for what's already downloaded.

## Plotly charts

`profile 'plotly'` adds `displayPlotly(traces, layout, config)`, which takes Groovy maps with the
names [plotly.js](https://plotly.com/javascript/reference/) uses:

```groovy
displayPlotly([type: 'surface', z: rows], [title: 'Heights'])
```

![Turning a 3D surface chart](../demos/surface.gif)

The chart is HTML with a script that loads plotly.js from its CDN, so it draws only when online and
in a trusted notebook, and GitHub doesn't show it. Where Vega-Lite has the chart you want, prefer it.

plotly.js 4 dropped some of what version 2 had, such as `scattermapbox` (use `scattermap`): `profile 'plotly:2.35'`
still brings version 2. The profile leaves out plotly.js 4's button to upload a chart to Plotly's site; `[showSendToCloud: true]`
as the config brings it back.

## Widgets

`profile 'widgets'` adds `interact`, which shows a control for each value it's given and runs the
closure again when one changes:

```groovy
interact(n: 1..25, squared: true) { n, squared -> squared ? n * n : n }
```

A range is a slider, a boolean a checkbox, a list a dropdown and a string a text box;
`slider(5, 1..25)` is a slider that starts at 5. What the closure returns, prints or displays
replaces what it showed before.

![Dragging a slider changes how many rows a table has](../demos/slider.gif)

The controls are ipywidgets' own, so the frontend needs its extension: `pip install
jupyterlab_widgets` for JupyterLab and Notebook. They work only while the kernel runs, and a
control changed while a cell runs takes effect once the cell finishes.

## Libraries that display themselves

A library can register renderers for its own types with the kernel, through a ServiceLoader
`Extension`: grabbing its jar is enough. [DFLib](https://dflib.org/)'s data frames and
[Matrix](https://github.com/Alipsa/matrix)'s tables and charts work this way. Some profiles
add renderers too, such as `tablesaw`, which shows Tablesaw tables as HTML.

Unless you load one of those two profiles, the kernel sends only standard Jupyter output: HTML,
SVG, PNG, Markdown and Vega-Lite, which works the same in any frontend.
