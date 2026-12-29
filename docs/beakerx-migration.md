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

# Migrating BeakerX Groovy notebooks

[BeakerX](https://github.com/twosigma/beakerx)'s Groovy kernel has been frozen
since 2020 and predates JupyterLab 4 / Notebook 7. Its notebooks port to
`groovy-jupyter` with a handful of mechanical substitutions — the kernelspec
name is already `groovy`, so the notebook files themselves need no metadata
changes, and BeakerX's binding-style session variables (`records = ...`)
behave identically here.

## Running a notebook without porting it

Add one cell at the top:

```groovy
profile 'beakerx'
```

or set `GROOVY_JUPYTER_PROFILE=beakerx` in a kernelspec's `env`, which needs no change to the
notebook at all. Later cells can then use:

| BeakerX | With the profile |
|---|---|
| `%%classpath add mvn`, `%classpath add mvn`, `%classpath add jar`, `%classpath config resolver` | Work as before |
| `%import`, `%import static` | Work as before |
| `OutputCell.HIDDEN` | Works as before |
| `Plot` and `TimePlot` with `Line`, `Points`, `Bars`, `Stems`, `Text`, `ConstantLine` | Drawn with Vega-Lite, so they need no front-end extension but can't be zoomed or panned. An option that isn't supported is ignored, with a note |
| `Histogram` | Drawn the same way, with the bins BeakerX would use. Several datasets can be overlapped, stacked or side by side; `cumulative`, `normed`, `log` and `rightClose` work too |
| `TablesawDisplayer.register()`, and other libraries' `Displayer`s | Work as before, except that a table is plain HTML showing the first 100 rows, without BeakerX's sorting and filtering, and a `Displayer` for something the kernel already shows as more than text, such as a list of maps, isn't used |
| `CategoryPlot`, `HeatMap`, `TreeMap`, `CombinedPlot`, `TableDisplay`, `EasyForm`, other magics | Not supported |

The profile has small stand-ins for these, not BeakerX's jars, so it adds nothing else to the
classpath. It can't help with what a notebook's own libraries need, such as an old version that
fails on a recent JDK or a download link that has gone.

[`candles-beakerx.ipynb`](../notebooks/candles-beakerx.ipynb) is BeakerX's `Candles.ipynb` run this
way: only where it reads its spreadsheets has changed.

To leave BeakerX behind instead, port the notebook with the substitutions below.

## The five substitutions

| BeakerX construct | Under groovy-jupyter |
|---|---|
| `%%classpath add mvn`<br>`group artifact version` (one per line) | `@Grab('group:artifact:version')` (one per line), attached to an `import` — see below. **Scope note:** BeakerX's `%%classpath` was session-wide while its `@Grab` was scoped to the declaring cell; here `@Grab` resolves into the persistent session classloader, so it is session-wide — one mechanism covers both. |
| `%import a.b.C`<br>`%import static a.b.C.*` | Plain `import` / `import static` statements in any cell — imports persist to later cells. |
| `SomethingDisplayer.register()` (e.g. `tech.tablesaw.beakerx.TablesawDisplayer`) | Delete the line. Libraries self-register renderers via the kernel's ServiceLoader `Extension` mechanism when their jar is grabbed; `List<Map>` rows, `Map`s and GINQ results already render as HTML tables out of the box. |
| `OutputCell.HIDDEN` | End the cell with `HIDDEN` (auto-imported — often just delete the `OutputCell.` prefix), or delete the line entirely. Ending with `null` also works: a null result produces no output. |
| `new Plot(…) << new Points(…)`, `TimePlot`, `Histogram`, `SimpleTimePlot`, … (BeakerX JS widgets) | The one non-mechanical step: produce SVG or HTML instead and pass it through — `displaySvg(svg)` / `displayHtml(html)` — or use a charting library that exports SVG/PNG (XChart, matrix-charts, ECharts-as-HTML). Or build a Vega-Lite spec as a Groovy map for `displayVegaLite(spec)`: [`candles.ipynb`](../notebooks/candles.ipynb) has a layered time series with a reference line, and bars with error whiskers, and [`candles-svg.ipynb`](../notebooks/candles-svg.ipynb) draws the same charts as hand-rolled SVG. |

## Gotchas worth knowing

- **Anchor `@Grab` on an import or declaration.** A `@Grab` annotation attached
  to a bare assignment statement (`@Grab(...)` directly followed by `x = 1`)
  turns that assignment into an annotated local declaration (as any annotation
  would), so `x` works within the cell but does not persist to later cells.
  Grabs followed by an `import` — the usual style — are fine.
- **GINQ grouping over CSV-style data: prefer `groupby ... into`.** Groovy 6's
  `groupby k into g` binds the group as a first-class object with explicit
  aggregate lambdas:

  ```groovy
  GQ {
      from r in rows
      groupby r.Class into g
      select g.key as species, g.min(r -> r.'Petal length' as double) as min,
             (g.avg(r -> r.'Petal length' as double) as double).round(2) as mean
  }
  ```

  Besides reading well, this form sidesteps two problems that the classic implicit
  aggregates have in older versions of Groovy. Up to 6.0.0, calling a method on one, e.g.
  `(avg(r.'Petal length' as double) as double).round(2)`, fails with
  `BUG! exception in phase 'conversion'`. Up to 6.0.1, `sum(r.Xyz)`, `avg(r.Xyz)` or
  `max(r.Xyz)` is wrong, with no error, when the property name starts with a capital
  letter, as CSV column names often do. Groovy 6.0.2 has neither problem.
- **Session semantics are a superset of BeakerX's.** Undeclared variables
  persist (as before), and `def`, typed and tuple declarations (`def (a, b) = ...`)
  at the top level of a cell now persist too, as do methods and classes defined
  in cells.
- **Interrupts work.** Cells compile with Groovy's `ThreadInterrupt`, so
  *Kernel → Interrupt* actually stops a runaway loop in cell code (loops inside
  third-party jars still require a kernel restart).

## Worked examples

Each classic notebook from
[groovy-data-science](https://github.com/paulk-asert/groovy-data-science) and
its port in this repository:

| BeakerX original | Port | Notes |
|---|---|---|
| `Whiskey.ipynb` | [`whisky.ipynb`](../notebooks/whisky.ipynb) | Tablesaw → Smile 7 data frame; seeded best-of-20 k-means; GINQ counts; cluster flavor profiles as auto-table; PCA + Smile Vega-Lite scatter |
| `Iris.ipynb` | [`iris.ipynb`](../notebooks/iris.ipynb) | GINQ `groupby ... into` stats; Smile 7 data frame, LOOCV splits and metrics; confusion matrix as auto-table; Smile Vega-Lite scatter with misclassification rings |
| `HousePrices.ipynb` | [`houseprices.ipynb`](../notebooks/houseprices.ipynb) | Smile 7 data frame (unzipped via `GZIPInputStream`) and OLS R² comparison table; Smile Vega-Lite histogram and layered fit-line scatter |
| `LanguageProcessing.ipynb` | [`languageprocessing.ipynb`](../notebooks/languageprocessing.ipynb) | OpenNLP models via Maven Central `@Grab`s where available; cached classic models; results as tables |
| `Candles.ipynb` | [`candles.ipynb`](../notebooks/candles.ipynb), [`candles-svg.ipynb`](../notebooks/candles-svg.ipynb), [`candles-beakerx.ipynb`](../notebooks/candles-beakerx.ipynb) | tablesaw-excel → Apache Fesod `@Grab` (rows read into a Groovy class); Vega-Lite time series with reference line and error-whisker bars (`candles-svg`: the same as hand-rolled SVG); `candles-beakerx` is the original, run with `profile 'beakerx'` |
| `WhiskeyWayang` | [`whisky-wayang.ipynb`](../notebooks/whisky-wayang.ipynb) | `profile 'wayang'` (Wayang 1.2.0, Spark 3.5); checkboxes to choose the engine; ML4all |
| `WhiskeyIgnite` | [`whisky-ignite.ipynb`](../notebooks/whisky-ignite.ipynb) | `profile 'ignite'` (Ignite 2.18); a SQL table shared by three nodes, and one of them stopped |

Not ported: `DrunkenSailor` (superseded by the SVG examples above).
