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

* A `List` of `Map`s, such as `CsvSlurper` rows, shows as an HTML table.
* A `Map` shows as a two-column table.
* A GINQ result shows as a table, with a column for each selected value.

Tables show their first 100 rows and say how many there are. Everything also comes as plain
text, for console frontends.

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

## Libraries that display themselves

A library can register renderers for its own types with the kernel, through a ServiceLoader
`Extension`: grabbing its jar is enough. [DFLib](https://dflib.org/)'s data frames and
[Matrix](https://github.com/Alipsa/matrix)'s tables and charts work this way. Some profiles
add renderers too, such as `tablesaw`, which shows Tablesaw tables as HTML.

The kernel sends only standard Jupyter output: HTML, SVG, PNG, Markdown and Vega-Lite. There
is no custom JavaScript and there are no widgets, so output works the same in any frontend.
