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

# Demos

The animations in the [README](../README.md) and docs are recorded from a real JupyterLab, by
[record.groovy](record.groovy). It types and runs the cells of each demo script here, with
[Geb](https://groovy.apache.org/geb/) driving Chrome through its Playwright module, and turns
what the browser drew into a GIF with ffmpeg.

You need Groovy 5 or later, Chrome, ffmpeg, the kernel (`./gradlew installKernelSpec`), and a
JupyterLab with `jupyterlab_widgets`:

```
groovy demos/record.groovy                     # all of them
groovy demos/record.groovy demos/slider.groovy # one
groovy demos/record.groovy --jupyter 'uvx --from jupyterlab --with jupyterlab_widgets jupyter-lab'
```

`--kernel`, `--out` and `--format mp4` are there too: see `--help`. Record them again when a
change to the kernel shows in one, and before a release. A recording fails if a cell does, so
it's also a quick check of the kernel in JupyterLab; `<demo>-failed.png` shows the page as it was.

The completion demo needs a second kernel, built for Groovy 7:
`./gradlew installKernelSpec -PgroovyVersion=7 -PkernelName=groovy7`.

`geb-playwright` is experimental and not in a Geb release yet, so the script takes a snapshot from
Apache's repository. Move it to a release once there is one.

`zeppelin.png` isn't recorded by the script: it's a screenshot of a note in Zeppelin 0.12.1, for
[docs/zeppelin.md](../docs/zeppelin.md). Nor is `groovy-fx.png`: it's what the `groovy-fx` cell in [docs/profiles.md](../docs/profiles.md#javafx) shows. `variables.png`, `breakpoints.png` and
`errors.png` are screenshots of JupyterLab 4 for [docs/display.md](../docs/display.md#variables), and `monitor.png` one of a cell for
[docs/profiles.md](../docs/profiles.md#monitoring). `spark-ui.png` is Spark 4.3's own page
for a query, with the `spark` profile's `ui` setting on, for [docs/profiles.md](../docs/profiles.md#spark). `map.png` is from the [whisky-map](../notebooks/whisky-map.ipynb) notebook,
and `map3d.gif` is the turning map at the end of [whisky-jitnn](../notebooks/whisky-jitnn.ipynb), drawn smaller, with 40 frames and four names.

`rollercoaster.gif` is frames 28 to 118 of the [notebook's](../notebooks/rollercoaster.ipynb) `onboard.gif`, made smaller by ffmpeg:

```
ffmpeg -i notebooks/rollercoaster/onboard.gif -r 12.5 -filter_complex "select='between(n,28,118)',setpts=N/12.5/TB,scale=400:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=24[p];[b][p]paletteuse=dither=none:diff_mode=rectangle" demos/rollercoaster.gif
```

The spark demo's kernel needs [Spark's JVM flags](../docs/jvm-flags.md).

## Demo scripts

`// %%` starts a cell, and can be followed by options:

* `pause=2000`: how long to wait after the cell ran, in milliseconds
* `wait=.js-plotly-plot`: a CSS selector to wait for, for output that takes a moment to draw
* `offcamera`: run the cell before recording starts, then hide it, with whatever it logs. For setup, in cells before the others
* `drag=.noUi-handle:165,-95`: drag the element a selector finds sideways, by each distance in turn

`// %demo height=440 typing=12`, before the first cell, sets the height of the window, and the milliseconds
each key takes; `kernel=groovy7` runs the demo with that kernel, whatever `--kernel` says. Lines
have to fit the window: about 60 characters.

Within a line, these press keys rather than being typed:

* `«tab»`: asks for completions, and waits for the list
* `«pick name»`: moves down the list to `name` and picks it
* `«tooltip»`: shows the tooltip for the call the cursor is in, until the next key
