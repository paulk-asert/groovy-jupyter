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

# Using the Groovy kernel from Apache Zeppelin

Apache Zeppelin ships a kernel-agnostic
[Jupyter bridge interpreter](https://zeppelin.apache.org/docs/latest/interpreter/jupyter.html)
that can run any installed Jupyter kernel — including this one, with **no
kernel-side changes**. Verified against Zeppelin 0.12.1.

## Prerequisites

1. The Groovy kernelspec installed for the user running Zeppelin
   (`./gradlew installKernelSpec ...`: see [Building from source](building.md)).
2. A Python environment for the bridge's sidecar process, findable as
   `python` on the Zeppelin daemon's `PATH` (or configured via the
   `zeppelin.python` interpreter property):

   ```
   pip install jupyter-client grpcio 'protobuf==3.20.3'
   ```

   Zeppelin checks for these with `pip freeze`, so the environment needs `pip`
   itself. One made by `uv venv` doesn't have it: add `--seed`.

   The `protobuf==3.20.3` pin matters: Zeppelin's bundled gRPC stubs were
   generated with an older protoc, and protobuf ≥ 4 refuses them — the symptom
   is paragraphs failing with *"Fail to launch Jupyter Kernel as the python
   process is failed"*.

## Usage

Prefix a paragraph with `%jupyter(kernel=groovy)`:

```
%jupyter(kernel=groovy)
import groovy.csv.CsvSlurper

data = 'https://raw.githubusercontent.com/paulk-asert/groovy-jupyter/main/notebooks/whisky/whisky.csv'
rows = data.toURL().withReader { new CsvSlurper().parse(it) }
"${rows.size()} whiskies"
```

One kernel session backs the whole note, so **state persists across
paragraphs** — variables, classes, methods, imports and `@Grab`bed
dependencies defined in one paragraph are available in the next, exactly as in
Jupyter cells. The first paragraph is slow (Zeppelin starts the bridge, its
Python sidecar, and the kernel JVM); later paragraphs are immediate.

Here two more paragraphs query those rows and chart the answer, in Zeppelin 0.12.1:

![A Zeppelin note with three Groovy paragraphs: one loads a CSV file, one shows a query's result as a table, and one draws it as a bar chart](../demos/zeppelin.png)

## Display mapping

The bridge translates Jupyter mime bundles into Zeppelin's display system:

| Kernel output | Zeppelin result type | Rendered? |
|---|---|---|
| text results, `println`, errors | TEXT | yes |
| tables (`List<Map>`, `Map`, GINQ), `displayHtml` | HTML | yes |
| `displayPng`, and images and Swing components as results | IMG | yes |
| `displaySvg` | IMG | yes, as a picture at twice its size, without hover titles |
| `displayPlotly`, from the `plotly` profile | HTML | yes, when online |
| `displayVegaLite` | TEXT | no: shows `<Vega-Lite chart>` |
| `displayMarkdown`, `latex` | TEXT | no: shows the source |
| `interact`, from the `widgets` profile | as for what it first shows | only that, without its controls (from 0.7.0) |
| `update...` calls, `progress` | none | no: what was first shown stays, so a progress bar stays at 0 |

[Output transforms](display.md#output-transforms) work too, if they return something
that's rendered here.

So tables just work. For charts, use Plotly, or SVG. To keep an SVG's size and hover titles,
pass it to `displayHtml` rather than `displaySvg`:

```
%jupyter(kernel=groovy)
displayHtml("<svg width='60' height='60'><circle cx='30' cy='30' r='25' fill='green'><title>A circle</title></circle></svg>")
HIDDEN
```

`HIDDEN` stops the paragraph from also showing its own result, which here would be the id
`displayHtml` returns. For animation, make a GIF with [`saveGif`](display.md#animated-gifs) and
show it from HTML:

```
%jupyter(kernel=groovy)
frames = (1..20).collect { n -> "<svg xmlns='http://www.w3.org/2000/svg' width='220' height='40'><circle cx='${n * 10}' cy='20' r='9'/></svg>" }
gif = saveGif('/tmp/ball.gif', frames, 100)
displayHtml("<img src='data:image/gif;base64,${gif.toFile().bytes.encodeBase64()}'>")
HIDDEN
```

Anything printed after HTML in the same paragraph is added to that HTML, so print first, or
in another paragraph.

## Notebook portability

Zeppelin's `zeppelin-jupyter` module converts between the two notebook formats
(`.ipynb` ↔ `.zpln`) in both directions, so notebooks written for this kernel
can move into Zeppelin notes and back.
