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
  records, if they're all of one type, and any other collection of either, such as a `Set`.
* A `Map` shows as a two-column table.
* A GINQ result shows as a table, with a column for each selected value.
* A two-dimensional array, or a list of arrays, shows as a grid of values, up to 50 columns wide.

Tables show their first 100 rows, unless you [change that](#settings), and say how many there are. Other arrays show as text, such as
`[1.5, 2.5]`, up to 100 values. Everything also comes as plain
text, for console frontends.

### Parsed XML

What `XmlSlurper` and `XmlParser` give you shows as XML, indented, and highlighted where the frontend does that for
code in Markdown:

```groovy
import groovy.xml.XmlSlurper

doc = new XmlSlurper().parseText('<bar><whisky smoky="4"><name>Ardbeg</name></whisky><whisky smoky="1"><name>Scapa</name></whisky></bar>')
doc.whisky
```

```xml
<whisky smoky="4">
  <name>Ardbeg</name>
</whisky>
<whisky smoky="1">
  <name>Scapa</name>
</whisky>
```

That's only how it shows: `doc.whisky.name.text()` is still `ArdbegScapa`, as is `println doc`. Attributes, such as
`doc.whisky.@smoky`, show as their text. For a table instead, see the [`xml` profile](profiles.md#xml). The first 100 lines are shown, unless you [change that](#settings).

### Settings

`displaySettings` changes how many rows tables show, and rounds the numbers in tables and arrays:

```groovy
displaySettings rows: 20, decimals: 2
```

* `rows`: the most rows a table shows, and the most lines of parsed XML, or 0 for all of them, which can make for a very large notebook. The default is 100.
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
  SVG still prefer it, keeping hover titles. GitHub leaves out any `<image>` in an SVG, and what follows it,
  so there use `displayPng` for pictures. SVG from renderer extensions (e.g.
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
* `latex(/\frac{1}{2}/)` typesets maths. It returns what to show rather than showing it, so end a cell with
  it, or pass it to `display`. The [loops](../notebooks/loops.ipynb) notebook has examples, with colours.
* Also: `displayHtml`, `displayMarkdown`.

## Output transforms

An output transform changes how your results show, without changing the results. If you've used groovyConsole's, these are the
same: add closures to `transforms`. Each is given a cell's result, or whatever you `display`, and returns what to show instead, or
`null` if it isn't interested. The first with an answer wins.

```groovy
import static groovy.xml.XmlUtil.escapeXml

transforms << { if (it instanceof BigDecimal) latex("\\mathbf{${it}}") }
transforms << { if (it instanceof File) render("<b>${escapeXml(it.name)}</b>", 'text/html') }
```

A transform can return maths from `latex`, HTML from `render`, an image, or any value the kernel already knows how to show, such as
a list of maps for a table. The [matrices](../notebooks/matrices.ipynb) notebook uses one to show matrices from two libraries as
maths. Transforms last for the session, and `transforms.clear()` removes them. One that throws an exception is skipped, with a note
saying why.

Escape any text you put in HTML, as `escapeXml` does here. Otherwise markup in your data, such as a file's name, becomes part of the
page, scripts included.

A transform can also return a map from MIME types to their content. Nothing in it is specific to this kernel, so that's the form to
use in code that other tools might share. `byte[]` content, such as a PNG's, is encoded for you, and the value's own text is added
if you leave out `text/plain`:

```groovy
transforms << { if (it instanceof Thumbnail) ['image/png': it.bytes, 'text/plain': "thumbnail of $it.name"] }
```

Only a transform's result is read that way. Such a map from a cell still shows as a table.

Swing components and icons show as pictures, with or without a transform, so many of groovyConsole's own transforms work unchanged.
This one shows maps as a `JTable`:

```groovy
import javax.swing.*

transforms << { result ->
    if (result instanceof Map) {
        def table = new JTable(result.collect { k, v -> [k, v?.inspect()] as Object[] } as Object[][], ['Key', 'Value'] as Object[])
        table.preferredScrollableViewportSize = table.preferredSize
        new JScrollPane(table)
    }
}
```

Charts from libraries that draw with Java's own graphics show the same way: there are [profiles for XChart and JFreeChart](profiles.md#xchart-and-jfreechart).

They are only pictures: buttons in them can't be clicked. For those, see [Widgets](#widgets).

### In every notebook

To have your transforms in every notebook, put them in `~/.groovy-jupyter/OutputTransforms.groovy`. It runs before a session's first
cell, and if it fails, says so and carries on. To share the ones you have for groovyConsole, make this its only line:

```groovy
evaluate(new File(System.getProperty('user.home'), '.groovy/OutputTransforms.groovy'))
```

groovyConsole has no `latex` or `render`, so transforms using those belong in the kernel's own file.

Others who run your notebook won't have that file, so put any transforms it relies on in the notebook itself.

Transforms are code, and can do whatever a cell can, so only use ones you trust. The kernel looks for the file only in your home
directory, never beside a notebook, so a repository you clone can't bring its own. Libraries you grab [can](#in-a-library-of-your-own),
but they're code you've chosen to run.

## Libraries that show themselves

Some libraries already say how their values should look in a notebook, and need nothing from you:

* those with an `Extension` for [JJava](https://github.com/dflib/jjava)-based kernels like this one
* those with output transforms in their jar, as below
* those using [jvm-repr](https://github.com/jupyter/jvm-repr), which several JVM kernels share: objects that are a
  `jupyter.AsDisplayData`, or whose type has a displayer registered with `jupyter.Displayers`

Your own transforms come first. A registered displayer is asked only about what would otherwise show as plain text, so one for every
list, say, doesn't take the place of the kernel's tables. To prefer it, use a transform:

```groovy
transforms << { if (it instanceof List) jupyter.Displayers.display(it) }
```

### In a library of your own

*Experimental: the name of the file may change if Groovy adopts this.*

A library can bring transforms for its types in `META-INF/groovy/OutputTransforms.groovy` in its jar. Anyone who grabs it gets them,
in that cell and later ones:

```groovy
import com.example.Thumbnail

transforms << { if (it instanceof Thumbnail) ['image/png': it.bytes, 'text/plain': "thumbnail of $it.name"] }
```

It has only `transforms` to work with, not the kernel's helpers such as `latex`, so return a map of MIME types, as here, or anything
the kernel already knows how to show. A library then depends on nothing of Jupyter's. Notebooks' own transforms are asked before a
library's. To see a value as the kernel would show it without them, have one return the value itself: `transforms << { if (it instanceof Thumbnail) it }`.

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

## Variables

JupyterLab can list your variables beside the notebook, and update the list after each cell. Click the bug button at the
top right of the notebook, then the bug at the right-hand edge of the window if the panel isn't open.

![The Variables panel beside a notebook, with a list of maps opened](../demos/variables.png)

* Click a list, map, array or object to see what's in it, up to 100 items.
* The magnifier beside a variable opens it in a tab, as a cell would show it: a list of maps is a table, for instance. It's only for the
  variables in the list itself, not for what's inside them.
* Methods aren't listed, nor what [profiles](profiles.md) add for you to call.

The panel is part of JupyterLab's debugger, which also has [breakpoints](#breakpoints). The button
is there because the kernel's `kernel.json` has `"metadata": {"debugger": true}`. Take that out if you'd rather not have it. A kernel
installed before 0.8.0 needs installing again to get it. VS Code offers this for Python only.

## Breakpoints

*Experimental.* With the debugger on (the bug button again), click to the left of a line's number for a red dot, then run
the cell. It pauses when it gets there, shows the variables at that point, and goes on when you say so.

![A cell paused at a breakpoint inside a method, with its variables and the calls that led there](../demos/breakpoints.png)

* The buttons above the call stack continue to the next breakpoint, or go a step at a time: over a call, into it, or out of it.
* The `<>` button opens a console, to try out code with the variables as they are. What it assigns doesn't last.
* A dot beside a line with nothing to run, such as `def area(w, h) {`, moves to the next line that has.
* The notebook's stop button works on a paused cell too, as does turning the debugger off, which lets it go on.

**To pause only sometimes**, say when in a comment at the end of the dot's line, or on the line above:

```groovy
for (order in orders) {
    total += order.price  // pause if order.price > 1000 || total < 0
}
```

That's any Groovy that's true or false, and can use whatever you could use on that line. Without a dot it's only a comment. If it fails, the
cell pauses and says why.

**To pause at an error**, click the triangle above the breakpoints and pick "uncaught". A cell that's about to end with an error then pauses
first, at the line it came from:

![A cell paused at a division by zero, showing that people is 0](../demos/errors.png)

* Click any of the calls in the call stack for its variables. They're as they were when the line that failed began.
* It's too late to carry on from there: continuing ends the cell with its error, as usual.
* An error that the cell catches doesn't pause it.
* The busiest loops can take a few times as long with this on.

It pauses in cells' own code, but not everywhere:

* **Only in cells run since you turned the debugger on.** If a method is from an earlier cell, run that cell again first.
* **Only on the cell's own thread.** Code that a cell starts on another, or that Spark runs in its tasks, goes past breakpoints.
* Not in Python cells, profiles or libraries. Stepping goes over what they do.
* Inside a closure, you see its own variables and those from outside that it uses. For the calls further down the stack, you see the
  notebook's variables, but not the call's own, unless it's at an error.

Cells run a little slower with the debugger on, and just as before with it off. Turn it off before sending closures to a Spark or Flink
cluster, as they'd need the kernel's own classes there.

## Progress

`progress` goes through a number of steps, or the items of a collection, with a bar that shows how
far it is and how long it has taken:

```groovy
progress(100) { i -> train(i) }
progress(files, 'Reading') { file -> read(file) }
```

A cell whose `@Grab` or `profile` takes a while to download shows the file it's on, then how many
there were. Nothing shows for what's already downloaded. Spark's jobs [show their progress](profiles.md#spark) too.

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

`pad()` (from 0.9.0) is somewhere to draw, with the mouse, a pen or a finger. The closure gets the strokes, each a list of the
`[x, y]` points the pen went through, and runs again each time it's lifted:

```groovy
interact(drawing: pad(size: 250, pen: 20)) { strokes -> "${strokes.size()} strokes" }
```

It can start with a drawing: `pad(strokes: [[[10, 10], [90, 90]]])`.

The [splines](../notebooks/splines.ipynb) notebook has some sliders to try, and
[handwriting](../notebooks/handwriting.ipynb) has a pad.

![Dragging a slider changes how many rows a table has](../demos/slider.gif)

The controls are ipywidgets' own, so the frontend needs its extension: `pip install
jupyterlab_widgets` for JupyterLab and Notebook. They work only while the kernel runs, and a
control changed while a cell runs takes effect once the cell finishes. Where there are no widgets, such as a
notebook on GitHub, what the closure first made shows instead, if it's a picture, a table or text.

## Libraries that display themselves

A library can register renderers for its own types with the kernel, through a ServiceLoader
`Extension`: grabbing its jar is enough. [DFLib](https://dflib.org/)'s data frames and
[Matrix](https://github.com/Alipsa/matrix)'s tables and charts work this way. Some profiles
add renderers too, such as `tablesaw`, which shows Tablesaw tables as HTML.

Unless you load the `plotly` or `widgets` profile, the kernel sends only standard Jupyter output: HTML,
SVG, PNG, Markdown and Vega-Lite, which needs no extra frontend extension.
