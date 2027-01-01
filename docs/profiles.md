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


# Profiles

A profile sets a session up for one kind of work, as the first cells of a notebook would:
it grabs the dependencies, checks the JVM has what they need, and binds ready-made variables.
Load one in a cell of its own, as its imports apply to later cells only:

```groovy
profile 'spark'
profiles()   // what's available and what's loaded, as a table
```

| Profile | What it sets up |
|---|---|
| `spark` | A Spark 4.3 driver in the kernel, as `spark`; `spark.rows 'select ...'` shows a result as a table. `spark:4.1` is for [Iceberg](#iceberg) and [Sedona](#sedona), and `spark:3.5` for [Wayang](#wayang) |
| `spark-connect` | A Spark Connect client to a server (`SPARK_REMOTE`), as `spark`; `spark.rows`, and `spark.ship(SomeClass)` to upload UDFs |
| `flink` | An Apache Flink 2.4 cluster in the kernel, as `flink`; `flink.sql 'select ...'` shows a result as a table (see [Flink](#flink)) |
| `ignite` | [Apache Ignite](https://ignite.apache.org/) 2.18 as `ignite`: a database in memory whose nodes share the data and the work, with machine learning; `ignite.rows 'select ...'` shows a table (see [Ignite](#ignite)) |
| `wayang` | [Apache Wayang](https://wayang.apache.org/) 1.2, as `wayang`: one program that runs on Java streams or Spark 3.5, whichever it expects to be faster (see [Wayang](#wayang)) |
| `jitllm` | [jitLLM](https://github.com/beehive-lab/jitllm) as `jitllm`: language models inside the kernel, on the CPU or a GPU, with nothing else to install. `jitllm.stream '...'` writes an answer (JDK 22+, see [Language models](#language-models)) |
| `jitnn` | jitNN on the CPU, with `Tensor`, `F`, `Grad` and `JitnnRuntime` imported |
| `jitnn-gpu` | jitNN on a GPU through TornadoVM: Metal on macOS, CUDA with an NVIDIA GPU, else OpenCL, with no TornadoVM install needed |
| `smile` | Smile 7 machine learning (JDK 25+; GPL or commercial, downloaded when loaded) |
| `tribuo` | [Tribuo](https://tribuo.org/) machine learning, and ONNX models from other tools (see [Tribuo](#tribuo)) |
| `dl4j` | DeepLearning4j, with ND4J's native libraries for this machine only |
| `djl` | [DJL](https://djl.ai/) running PyTorch (TorchScript) models on the CPU, with PyTorch's native libraries for this machine only; `Classifications` show as a table and `Image` as a picture. From 0.10.0, its `device` [setting](#settings) runs them on an NVIDIA GPU (see [DJL on a GPU](#djl-on-a-gpu)) |
| `imagej` | [ImageJ](https://imagej.net/) image processing, as `ij`, with images shown as pictures (see [ImageJ](#imagej)) |
| `javafx` | [JavaFX](https://openjfx.io/) charts and controls, shown as pictures, with no window or display needed (JDK 25+; see [JavaFX](#javafx)) |
| `jfreechart`, `xchart` | [JFreeChart](https://www.jfree.org/jfreechart/) and [XChart](https://knowm.org/open-source/xchart/) charts, shown as pictures (see [XChart and JFreeChart](#xchart-and-jfreechart)) |
| `matrix` | Matrix tables, statistics and charts, at the versions its BOM pins together |
| `tablesaw` | Tablesaw data frames, shown as HTML tables |
| `dflib` | DFLib data frames for CSV, Excel, Parquet and more, with ECharts charts (JDK 21+) |
| `eclipse-collections` | [Eclipse Collections](https://eclipse.dev/collections/), with bags, multimaps, partitions and primitive maps shown as tables (see [Eclipse Collections](#eclipse-collections)) |
| `slf4j-quiet` | SLF4J logging at warnings and errors, and `logLevel(...)` to see more (see [Logging](#logging)) |
| `slf4j-fallback` | As `slf4j-quiet`, but only if you haven't chosen a backend; profiles whose libraries log use it |
| `log4j-quiet` | As `slf4j-quiet`, and Log4j 2 API logging (Apache POI's) sent through it |
| `choco` | [Choco](https://choco-solver.org/) constraint solving, with solutions, variables and models shown as tables (see [Choco](#choco)) |
| `duckdb` | [DuckDB](https://duckdb.org/) as `duckdb`, a Groovy `Sql` on an in-memory database: `duckdb.rows 'select ...'` shows a table |
| `datafusion` | [Apache DataFusion](https://datafusion.apache.org/) as `datafusion`: `datafusion.rows 'select ...'` shows a table (macOS and Linux; see [DataFusion](#datafusion)) |
| `iceberg` | [Apache Iceberg](https://iceberg.apache.org/) as `iceberg`: tables in a folder that remember their past, made from lists of maps, with `iceberg.create`, `rows`, `update` and `history` (see [Iceberg](#iceberg)) |
| `sedona` | [Apache Sedona](https://sedona.apache.org/) as `sedona`: Spark SQL for places, and `sedona.map` to draw them (see [Sedona](#sedona)) |
| `widgets` | ipywidgets' sliders, checkboxes, dropdowns and text boxes, and a pad to draw on: `interact(n: 1..25) { n -> ... }` (see [Display](display.md#widgets)) |
| `plotly` | Plotly charts, 3D ones included: `displayPlotly(traces, layout, config)` (see [Display](display.md#plotly-charts)) |
| `python` | Experimental: `%%python` cells, `python(...)` and `fromPython(...)`, run by your own Python inside the kernel (see [Python](#python)) |
| `monitor` | How busy the machine and the kernel are, as `monitor`: CPU, memory and GPU, as a table, a live panel, or charts for some code (see [Monitoring](#monitoring)) |
| `groovy-yaml`, `groovy-toml` | YAML and TOML with Groovy's slurpers and builders (bring Jackson) |
| `xml` | Groovy's XML support as `xml`: `xml.parse(...)`, `xml.rows(...)` for a table, `xml.text(...)` and `xml.builder` (see [XML](#xml)) |
| `groovy-templates` | Groovy's template engines, including `MarkupTemplateEngine` |
| `groovy-dateutil`, `groovy-contracts`, `groovy-typecheckers`, `groovy-jmx` | Groovy's other modules, from `Date` extension methods to design by contract |
| `groovy-fx` | Groovy's DSL for JavaFX, with the `javafx` profile (Groovy 7 and JDK 25+; see [JavaFX](#javafx)) |
| `beakerx` | Runs BeakerX notebooks: `%%classpath`, `%import`, `OutputCell`, `Plot`, `TimePlot` and `Histogram` |

No profile is the plain kernel. Loading a profile twice does nothing; `jitnn-gpu` loads
`jitnn` itself.

## Versions

A profile is versioned after its main component (Spark's version for `spark`,
Matrix's BOM for `matrix`), and the kernel keeps every version it has released. Pin one to keep
a notebook running as it did, whatever later kernels bring:

```groovy
profile 'spark'           // the newest this kernel has
profile 'spark:4.3'       // the newest 4.3.x (4.3 matches 4.3.0 and 4.3.2, not 4.30.0)
profile 'spark:4.3.0'     // exactly 4.3.0
profile spark: '4.3', matrix: '2.6'
```

Versions compare numerically (4.10.0 comes after 4.2.0), and pre-releases (`4.4.0-rc1`) load
only when asked for or when nothing else matches. "Newest" means newest in the installed
kernel, so an unpinned notebook changes only when the kernel is upgraded. A session can't
unload a profile, so asking for a different version of a loaded one is an error: restart
the kernel. `profiles()` lists the versions of each and which is loaded.

JVM flags can't be added to a running kernel, so a profile that needs them (Spark's
`--add-opens`) stops before downloading anything and lists the flags to add to `argv` in the
kernelspec's `kernel.json` (see [JVM flags](jvm-flags.md)). Similarly for JDK
versions (jitNN needs 22+).

## Your own profiles

For setup that a few notebooks share, another notebook will do: `runNotebook 'setup.ipynb'`, in a
cell of its own, runs its code cells in this session, and its variables, methods, classes and
imports carry over. A relative path starts from the kernel's directory, usually this notebook's.
For anything more, write a profile.

Put `name.groovy` in `~/.groovy-jupyter/profiles` (or a directory on the
`GROOVY_JUPYTER_PROFILE_PATH`); it replaces a built-in profile of the same name, except where
a version is asked for. For versions of your own, use `name/<version>.groovy` files.
`profile '/path/to/file.groovy'` loads a file directly. A profile is Groovy code split into
cells by `// %%` lines, each compiled after the one before it ran, so an early cell can
check prerequisites, or add a jar that a later cell imports. Unlike in a notebook, a profile's
`def` variables stay local: undeclared assignments (`spark = ...`), methods and imports carry into the
session. The first `//` comment line is its description in `profiles()`.

`provides 'spark'` in an early cell says which variables the profile is about to set, and which methods it adds. Loading stops there if the notebook already has
one, rather than replacing it. `provides('spark') { it instanceof Something }` accepts one that suits.

A profile whose library works outside the cell's own thread, as Spark does, can hear when each cell starts, ends and is
interrupted: `GroovyEvaluator.current().addCellListener(...)` takes a
[`CellListener`](../src/main/java/groovyx/jupyter/CellListener.java). The
[`spark`](../src/main/resources/groovyx/jupyter/profiles/spark/4.3.0.groovy) profile is an example.

## Settings

Some profiles have settings, for where or on what a library runs, or how much it says. Set them with `profileSettings`,
usually before loading the profile:

```groovy
profileSettings 'jitnn-gpu', driver: 'opencl'
profile 'jitnn-gpu'
```

`profileSettings 'jitnn-gpu'` shows a profile's settings, loaded or not, as a table of their values, choices and what they're
for, and when each can change. `profileSettings()` shows those of every profile you've loaded or set.

| Profile | Setting | Default | Or set this variable | Or this environment variable |
|---|---|---|---|---|
| `djl` | `platform` | this machine's | `djlPlatform` | `GROOVY_JUPYTER_DJL_PLATFORM` |
| `djl` | `device` | `cpu` (from 0.10.0) | | `GROOVY_JUPYTER_DJL_DEVICE` |
| `dl4j` | `platform` | this machine's | `nd4jPlatform` | `GROOVY_JUPYTER_ND4J_PLATFORM` |
| `duckdb` | `url` | in memory | `duckdbUrl` | |
| `flink` | `mode` | `streaming` | | |
| `flink` | `parallelism` | the number of processors, up to 4 | | |
| `iceberg` | `warehouse` | a temporary folder | | yes |
| `ignite` | `nodes` | 3 | | |
| `jitllm` | `model` | Qwen3 0.6B, from Hugging Face | | |
| `jitllm` | `context` | 2048 tokens | | |
| `jitllm` | `device` | `cpu` | | |
| `jitllm` | `memory` | half of a Mac's memory, else `4GB` | | |
| `jitnn` | `backend` | `cpu`, or `tornado` once `jitnn-gpu` has loaded | | |
| `jitnn-gpu` | `driver` | `metal` on macOS, `cuda` with an NVIDIA GPU, else `opencl` | `tornadoDriver` | `GROOVY_JUPYTER_TORNADO_DRIVER` |
| `monitor` | `every` | a reading each second | | |
| `python` | `command` | the active virtual environment's, else `python3` on the PATH | `pythonCommand` | `GROOVY_JUPYTER_PYTHON` |
| `spark` | `progress` | `true` | `sparkProgress` | |
| `spark` | `ui` | `false` (from 0.10.0) | `sparkUi` | |
| `spark-connect` | `remote` | `sc://localhost:15002` | `sparkRemote` | `SPARK_REMOTE` |

* **The variables** (`tornadoDriver = 'opencl'`) are how it's done in earlier versions, and still work. But a misspelt one does nothing, where
  `profileSettings` says so.
* **The environment variables** go in a kernelspec's `env`, to set every notebook that uses the kernel. `profileSettings` comes before a variable, and a
  variable before the environment.
* **Some can change at any time**: `jitnn`'s `backend`, `monitor`'s `every`, `spark`'s `progress`, and `jitllm`'s `model` and `context`. For instance, `profileSettings 'jitnn', backend: 'cpu'` moves
  jitNN off the GPU, to compare the two, and `backend: 'tornado'` moves it back.
* **A profile takes its other settings as it loads.** To change one after that, restart the kernel.
* **To use a GPU, load `jitnn-gpu` before running anything with jitNN.** TornadoVM looks for a driver only once.
* **`null` puts a default back**, as in `profileSettings 'jitnn-gpu', driver: null`.
* **Passwords and tokens** in a server's address aren't shown, as a notebook is saved with its output. They're better kept in the environment
  than in a notebook, though.

## Imports

A profile's imports reach later cells, but never take a name the session already
has, so whichever profile imports `Row` first keeps it. A note suggests an alias for the other
(`import org.duckdb.Row as DuckdbRow`). A cell's own import, by contrast, always replaces an
earlier one of the same name, as a later assignment replaces a variable. `imports()` lists
what later cells get and where each import came from.

Groovy 6's `import module org.chocosolver.solver` brings all of a module's public packages at once, for later cells too. It works for the
JDK's modules and for the many libraries that are modules, from the cell after the one with their `@Grab`. An import of one class wins over it,
as do the classes your cells define. Watch for `import module java.desktop`, which makes `List` mean `java.awt.List` until you
`import java.util.List`.

## Names

A profile puts what it adds under one name, its library's: `duckdb.rows '...'`, `flink.sql '...'`, `spark.rows '...'`. So you can use several in one
notebook, and typing the name and a dot shows what there is. The name `sql` is left for you, such as for a database of your own with Groovy SQL:

```groovy
@Grab('com.h2database:h2:2.4.240')
sql = groovy.sql.Sql.newInstance('jdbc:h2:mem:', 'org.h2.Driver')
sql.rows 'select 6 * 7 as answer'
```

A profile never replaces a variable or method of yours. If you already have a `flink`, say, `profile 'flink'` stops before downloading anything, and asks you to
rename yours. One you've made for the profile to use, a Spark session called `spark`, is fine. Once a profile has loaded, its name is an ordinary
variable: `fl = flink` gives you a shorter one.

Up to 0.5.0, `spark` and `spark-connect` had `sql '...'` for what is now `spark.rows '...'`, `asRows(df)` for `spark.rows(df)`, and `ship(SomeClass)` for
`spark.ship(SomeClass)`. Spark's own `spark.sql '...'` still gives a DataFrame.

The kernel's own helpers, such as `latex`, `progress` and `saveGif`, are bare names, but they give way to yours. Define a closure or a method
called `latex`, and that's what your cells call. The kernel's is still there as `groovyx.jupyter.Notebook.latex`, and profiles keep using it. To have it back
in later cells, set yours to `null`.

## Groovy's modules

The kernel comes with Groovy's `groovy-json`, `groovy-xml`, `groovy-sql`, `groovy-csv`,
`groovy-ginq`, `groovy-datetime` and `groovy-nio` modules, so they need no `@Grab`. Groovy's other
modules come as profiles named after them, such as `profile 'groovy-yaml'`. Each grabs the version
of Groovy the kernel runs, where `@Grab('org.apache.groovy:groovy-yaml:6.0.2')` would mix versions
once the kernel is upgraded.

A JDBC driver that a notebook grabs works with the bundled `groovy.sql.Sql`, as
`Sql.newInstance('jdbc:h2:mem:')` would anywhere else.

## Spark

`profile 'spark'` starts a Spark driver in the kernel, and `profile 'spark-connect'` connects to a server that has one. A session has one or the
other, as their classes have the same names. The
[spark](../notebooks/spark.ipynb) and [spark-connect](../notebooks/spark-connect.ipynb) notebooks show both.

From 0.10.0, `spark.version` and `spark.conf` work as properties, in both. Most of Spark's other methods need their `()`, such as `df.schema()`,
as Scala doesn't name them the way Groovy expects of a property.
Showing `spark.conf` gives away nothing, but `spark.conf.getAll()` has every setting's value, including any passwords or access keys you've set,
and what a cell shows is saved in the notebook.

Also from 0.10.0, a cell that ends with a DataFrame shows a table of its columns and their types. It doesn't show the rows, as Spark would have to
run the query to find them. For those, use `spark.rows(df)`.

Interrupting a cell stops its queries on a Spark Connect server. For the `spark` profile:

* **Interrupting a cell stops its Spark jobs**, where before they ran on. Jobs that other cells started carry on. A task that's in the
  middle of a long calculation may take a while to notice.
* **A cell whose jobs take a while shows how far they are**: how many tasks are done, of those known so far, as Spark
  works out later steps as it goes. For none of that, use `profileSettings 'spark', progress: false`.

* **Closures work as user-defined functions**, and can use the notebook's variables: `spark.udf().register('inc', { it + step } as UDF1, IntegerType)`.
  That's for Spark in the kernel. A cluster's other machines need a class.
* **Spark's own web UI** shows a slow query's plan, and how long its steps took. It's off unless you ask for it, from 0.10.0, before loading the
  profile: `profileSettings 'spark', ui: true`. The profile then gives its address, such as `http://127.0.0.1:4040`. It has no login, so only the
  kernel's machine can open it: the link won't work from Binder or Colab. It goes when the kernel stops, or with `spark.stop()`.
  Its *SQL / DataFrame* tab lists each query a cell ran. This is the page for one that counts the whiskies of each body:

  ![Spark's page for a query: a chain of boxes from Scan csv to AdaptiveSparkPlan, with the rows passed along and the time two of the steps took](../demos/spark-ui.png)

![A bar fills as Spark finishes a query's 96 tasks, then the answer shows](../demos/spark.gif)

## Flink

`profile 'flink'` starts a small [Apache Flink](https://flink.apache.org/) cluster in the kernel, with everything under one name, `flink`:

* **`flink.sql '...'`** runs a statement, and shows a query's result as a table: the first 100 rows, or the first `n` with `flink.sql(query, n)`
* **`flink.env`** is a `StreamExecutionEnvironment`, for the DataStream API
* **`flink.tables`** is a `StreamTableEnvironment`, for the Table API

```groovy
flink.sql "create temporary table ticks (id bigint, ts as proctime()) with ('connector' = 'datagen', 'rows-per-second' = '100')"
flink.sql("select window_end, count(*) as n from table(tumble(table ticks, descriptor(ts), interval '1' second)) group by window_start, window_end", 3)
```

```groovy
limit = 2
flink.env.fromData(1, 2, 3, 4).filter { it > limit }.map { it * 10 }.returns(Types.INT).executeAndCollect(10)
```

* **Closures can use the notebook's variables**, as `limit` is here. That only works in the kernel: for a program to send to a cluster elsewhere, use
  classes. Flink can't tell what type a closure returns, so say so with `returns`.
* **Data is a stream**, as is usual in Flink. If yours has an end, `profileSettings 'flink', mode: 'batch'` before loading the profile lets SQL sort
  it by any column, and gives each answer once rather than updating it.
* **`cache()` works between cells and jobs**, as they share a cluster. It lasts as long as the kernel, and only this machine can reach it.
* **When a job fails, the cell shows why**, with the line of the closure that failed.
* **Interrupting a cell cancels the jobs it started.** Those that other cells started, such as an `insert`, carry on.

The [flink-streaming](../notebooks/flink-streaming.ipynb) notebook follows a bar's orders as they arrive, with a chart that grows, late orders and an alert:

![Bars for each hour grow in turn, higher until nine in the evening and then lower](../notebooks/whisky/bar-orders.gif)

And [whisky-flink](../notebooks/whisky-flink.ipynb) finds groups of whiskies that taste alike, and shows it happening:

![Dots change color as three rings move to the middle of their groups](../notebooks/whisky/flink-rounds.gif)

Connectors other than files, CSV and JSON need a `@Grab`. Flink's own machine learning library, Flink ML, doesn't work with Flink 2.

## Ignite

[Apache Ignite](https://ignite.apache.org/) is a database that keeps its data in memory, shared out between computers, or *nodes*, which also share the work.
`profile 'ignite'` starts three nodes in the kernel, to try that out on one computer. `ignite` is the first of them, with all of Ignite's API:

```groovy
profile 'ignite'
ignite.rows 'create table whisky (id int primary key, name varchar, smoky double) with "backups=1, cache_name=whisky"'
ignite.rows 'insert into whisky values (?, ?, ?)', [1, 'Ardbeg', 4]
ignite.rows 'select name from whisky where smoky > 3'
Ignition.stop('node3', true)   // with backups, nothing is lost
```

* **`ignite.rows` runs SQL**, and shows the first 100 rows of a query, or the first `n` with `ignite.rows(query, n)`. A list gives the values for its question
  marks. Names come back in capitals, unless you put double quotes around them.
* **For more nodes, or just one**, use `profileSettings 'ignite', nodes: 5` before loading the profile. Only this machine can reach them, and the data goes when
  the kernel does.
* **Each table is in 64 parts**, shared between the nodes, rather than Ignite's usual 1024. That suits a few nodes on one computer, and makes training quicker.
* **It needs a JVM flag**, `--add-opens=java.base/java.lang=ALL-UNNAMED`, which is one of those that Spark needs. Without it, the profile says so before downloading
  anything. The profile uses it to open the other JDK packages that Ignite reads, which would otherwise take a flag each.
* **To send work to the nodes, use a class** that implements the likes of `IgniteCallable`. Closures mostly fail there. Ignite can't store records either, so use a
  class for those too.
* **Machine learning** is a separate library, Ignite ML (`ignite-ml-ext`), which the profile adds. It trains where the data is, and was last released in
  2024. If something of yours fails inside it, it keeps trying for hours instead of saying so. Restart the kernel to stop it.
* **It can share a session with `spark`, `flink`, `duckdb`, `datafusion`, `iceberg` and `wayang`.** Load `ignite` before `wayang`.

It downloads about 65 MB. The [whisky-ignite](../notebooks/whisky-ignite.ipynb) notebook shares 86 whiskies between three nodes, finds those that taste alike,
and then unplugs a node.

## Wayang

[Apache Wayang](https://wayang.apache.org/) runs one program on different engines, and picks the one it expects to be fastest. `profile 'wayang'` gives it
Java streams and Apache Spark:

```groovy
context = wayang.context(java: true, spark: true)   // the engines to choose from
new JavaPlanBuilder(context).loadCollection([1, 2, 3]).collect()
context.platforms                                   // what it ran on: [Java Streams]
context.estimatedMillis                             // how long Wayang expected it to take
```

* **To force one engine**, leave the other out: `wayang.context(spark: true)`. The context is an ordinary `WayangContext`, and
  `new WayangContext().withPlugin(Java.basicPlugin())` works too.
* **Checkboxes for the engines** take one line with the `widgets` profile: `interact(java: true, spark: true) { java, spark -> ... }`.
* **To use Spark itself too**, load the version Wayang is for, in either order: `profile 'spark:3.5', 'wayang'`. They share one Spark. Wayang has no build
  for Spark 4, so it can't share a session with `spark:4.3` or `spark-connect`. Whichever loads second says so.
* **It works beside `iceberg` and `datafusion`.** Load `python` after it, though, as Python's bridge takes its Scala from what's there.
* **Spark needs the same JVM flags** as the `spark` profile does. Without them, Wayang still runs on Java streams, and asking for Spark lists what's missing.
* **Interrupting a cell stops its Spark jobs.**
* **The Spark it starts is for this machine only**, from 0.10.0: its web UI is off, and its other ports can't be reached from the network. To see the web UI,
  use the `spark` profile's: `sparkUi = true`, then `profile 'spark:3.5', 'wayang'`. If you set `SPARK_LOCAL_IP`, or a `spark.master` that's a cluster, Spark
  picks the address as usual.
* **ML4all**, Wayang's machine learning library, is there too.

It downloads about 280 MB, where all that Wayang asks for comes to 1.6 GB. Left out are its other engines, such as Flink and PostgreSQL, and what it takes to
read from cloud storage, Kafka or Iceberg.

[whisky-wayang](../notebooks/whisky-wayang.ipynb) groups whiskies that taste alike on both engines:

![Unticking java makes the job run on Apache Spark, and ticking it again puts it back on Java Streams](../notebooks/whisky/wayang-checkboxes.gif)

## DuckDB

`profile 'duckdb'` opens an in-memory [DuckDB](https://duckdb.org/) database as `duckdb`, a Groovy
`Sql`, so all of Groovy SQL applies. Its `rows` are a list of maps, which shows as a table, and
DuckDB reads CSV, Parquet and JSON files directly. A GString's values become query parameters:

```groovy
minimum = 3
duckdb.rows "select Distillery, Smoky from 'whisky.csv' where Smoky >= $minimum"
```

For a database in a file, use `profileSettings 'duckdb', url: 'jdbc:duckdb:data.duckdb'` before loading the profile (before 0.6.0,
`duckdbUrl = 'jdbc:duckdb:data.duckdb'`).
It's `duckdb.rows` and not `sql`, which [is yours](#names).

## DataFusion

[Apache DataFusion](https://datafusion.apache.org/) is a fast query engine for files, written in Rust. `profile 'datafusion'` runs it in the kernel, as
`datafusion`, its `SessionContext`:

```groovy
datafusion.registerCsv 'whisky', 'whisky.csv'
datafusion.rows 'select "Distillery", "Smoky" from whisky where "Smoky" > 3'
```

* **Names with capitals need double quotes**, as DataFusion reads others as lower case. To do without, run
  `datafusion.rows 'set datafusion.sql_parser.enable_ident_normalization = false'` first. Names then have to match exactly.
* **`datafusion.rows` shows the first 100 rows**, and `datafusion.rows(query, n)` the first `n`. They're a list of maps, with Java's own types for dates,
  lists and so on. Values in a GString become part of the query's text, not parameters as in DuckDB, so don't use one for text you don't trust.
* **DataFrames work too**: `datafusion.readParquet('sales.parquet').filter('total > 100').show()`. In the kernel, `show()` shows a table, and
  `datafusion.rows(df)` gives you the rows. `registerParquet`, `registerJson` and others are for more kinds of file.
* **Interrupting a cell gives you the kernel back**, but DataFusion can't stop a query, which carries on in the background until it's done. That's for
  `datafusion.rows` and `show()`: other methods, such as `count()`, can't be interrupted.
* **It needs a JVM flag**, `--add-opens=java.base/java.nio=ALL-UNNAMED`, which is one of those that Spark needs. Without it, the profile says so before
  downloading anything.
* **It's for macOS and Linux**, as its Java library has no Windows version. It downloads about 230 MB, for all four machines it supports.
* **It can share a session with `spark`, `flink`, `duckdb` and `wayang`.**

The [rides-datafusion](../notebooks/rides-datafusion.ipynb) notebook watches how little of a file DataFusion reads, and gives it a function written in Groovy.

DuckDB does much the same, on Windows too, with a smaller download and Groovy SQL. DataFusion has the DataFrame API, and is what several other
engines are built on.

## Iceberg

A table in [Apache Iceberg](https://iceberg.apache.org/) remembers its past. Each change makes a new *snapshot*, and the old ones stay readable.
`profile 'iceberg'` keeps such tables in a folder, with no server to run:

```groovy
profile 'iceberg'
iceberg.create 'whisky', [[name: 'Ardbeg', smoky: 4], [name: 'Scapa', smoky: 1]]
iceberg.update('whisky', [name: 'Scapa']) { it.smoky = 2 }
iceberg.history 'whisky'
```

| Method | What it does |
|---|---|
| `iceberg.create name, rows` | makes a table from a list of maps or records. `columns: [name: 'string', smoky: 'int']` says what the columns are, `partitionBy: ['month(sold)']` splits its files, and `replace: true` takes the place of an earlier one |
| `iceberg.append name, rows` | adds rows. With `addColumns: true`, they can have new columns |
| `iceberg.rows name` | gives the rows, as a list of maps. `where: [smoky: 4]`, `columns: ['name']` and `limit: 10` give some of them |
| `iceberg.update(name, which) { ... }` | gives the closure each row that matches, to change |
| `iceberg.delete name, which` | removes the rows that match |
| `iceberg.history name` | lists the snapshots |
| `iceberg.rollback name, snapshot` | goes back to one, or forward again |

* **To see the past**, give `rows` a snapshot or a time: `iceberg.rows 'whisky', snapshot: iceberg.history('whisky')[0].snapshot`, or `asOf: LocalDateTime.now().minusHours(1)`.
* **To choose rows** by more than equal values, use Iceberg's `Expressions`: `where: Expressions.greaterThan('smoky', 3)`. A list means any of them: `where: [smoky: [3, 4]]`.
  Rows have no order of their own. GINQ can sort, join and group what `rows` gives you.
* **The folder is temporary**, and gone when the kernel stops. To keep it, and find it there next time: `profileSettings 'iceberg', warehouse: 'lake'`.
  Tables know where their files are, so don't move it.
* **Files don't change once written**, so to update one row, Iceberg writes its file again. That's why `history` can show several rows added and removed for it.
* **Numbers such as `4.5` are decimals**, with as many places as the first rows have. For fewer surprises with prices, say so: `columns: [price: 'decimal(10,2)']`, or `'double'`.
* **`iceberg.table('whisky')` is Iceberg's own `Table`**, for its schema, tags, branches and more. There's also `iceberg.tables()`, `iceberg.files(name)` and `iceberg.drop(name)`.

For SQL, load it with Spark 4.1, which is the latest that Iceberg has a build for. Both then work on the same tables:

```groovy
profile 'spark:4.1', 'iceberg'
iceberg.create 'whisky', [[name: 'Ardbeg', smoky: 4], [name: 'Scapa', smoky: 1]]
spark.rows "update iceberg.default.whisky set smoky = 2 where name = 'Scapa'"
spark.rows "select * from iceberg.default.whisky version as of ${iceberg.history('whisky')[0].snapshot}"
```

Spark has to come first, as it does there. Iceberg works beside Spark 4.3 too, but that Spark can't see the tables.
Spark 3.5 can see them, and Wayang can load beside it: `profile 'spark:3.5', 'iceberg', 'wayang'`.

The [whisky-iceberg](../notebooks/whisky-iceberg.ipynb) notebook spoils a table with SQL, then puts it right.

Others can use the folder too. Its catalog is an SQLite file, which PyIceberg opens with
`load_catalog('iceberg', type='sql', uri='sqlite:////path/to/lake/catalog.db', warehouse='file:///path/to/lake')`. DuckDB can read a table:
`duckdb.rows "select * from iceberg_scan(${iceberg.metadata('whisky')})"`.

## Sedona

[Apache Sedona](https://sedona.apache.org/) adds places to Spark's SQL: points, lines and areas, with functions for distances, overlaps and joins by where things are.
It needs Spark 4.1 or 3.5, as it has no build for a later Spark yet:

```groovy
profile 'spark:4.1', 'sedona'
sedona.table 'towns', [[name: 'Oban', lon: -5.47, lat: 56.41], [name: 'Wick', lon: -3.09, lat: 58.44]]
spark.rows "select name, ST_DistanceSphere(geometry, ST_Point(-3.19, 55.95)) / 1000 as km from towns"
sedona.map 'towns', label: 'name'
```

| | |
|---|---|
| `sedona.table name, rows` | makes a table for SQL from a list of maps or records, with a `geometry` column from their `lon` and `lat`. For other names: `lon: 'x', lat: 'y'` |
| `sedona.read name, file` | makes one from a GeoJSON, Shapefile, GeoPackage or GeoParquet file |
| `sedona.map layer` | draws a table, by name, or a query, a DataFrame or rows. `.add(layer)` puts another on top |

Both `table` and `read` give the DataFrame too. A map's options:

| Option | What it does |
|---|---|
| `colour` (or `color`) | colors a layer's shapes by a column, with a key: shades for numbers, or up to eight colors for names. Or one CSS color for them all |
| `colours` (or `colors`) | from 0.10.0: the CSS colors to use for a column: a list, with the lowest number's first, or a map such as `[dry: 'tan', wet: 'navy']` for names |
| `range` | from 0.10.0: the `[lowest, highest]` numbers that the colors are for, to keep them the same on several maps. Anything beyond gets the color at that end |
| `size` | the radius of a layer's points in pixels, or a column, to make their areas match it |
| `label` | a column to name the shapes by, where there's room |
| `width`, `title` | for the whole map, given to `sedona.map` |
| `bounds` | `[west, south, east, north]`, to look closer |

* **It works beside `iceberg`, and `wayang` with `spark:3.5`.** On its own, `profile 'sedona'` loads the Spark it needs.
* **For distances in meters**, use `ST_DistanceSphere` between points. For other shapes, put them on a flat map first: `ST_Transform(geometry, 'EPSG:4326', 'EPSG:32630')`.
* **Sedona looks up some coordinate systems online.** It knows longitude and latitude, web maps' `EPSG:3857` and UTM's grids (`EPSG:326` or `327`, then the zone) by itself. Without a
  connection, it takes others written out, as `+proj=...`.
* **Rasters need GeoTools**, which isn't included, as its license is the LGPL.
* It downloads about 80 MB, on top of Spark. Maps are drawn with up to 20,000 shapes a layer.

The [whisky-map](../notebooks/whisky-map.ipynb) notebook asks whether whisky from beside the sea tastes of it, and
[heatwave](../notebooks/heatwave.ipynb) makes a weather map from 600 thermometers.

## Language models

`profile 'jitllm'` runs a language model inside the kernel with [jitLLM](https://github.com/beehive-lab/jitllm), which is written in Java. There's
no server and no account, and nothing you ask leaves your machine:

```groovy
profile 'jitllm'
jitllm.stream 'Explain a closure to a Java programmer, in two sentences.'
```

| Method | What it does |
|---|---|
| `jitllm.stream '...'` | writes the answer as the model thinks of it |
| `jitllm.ask '...'` | gives you the answer as a String, to use in code |
| `jitllm.chat '...'` | as `stream`, but remembers what was said before. `jitllm.newChat()` starts again |
| `jitllm.classify(texts, labels)` | picks the label that suits each text best, as a table with how probable the model finds it |

The first three take options: `jitllm.ask 'Name a colour.', temperature: 1, maxTokens: 20`. There's also `topK`, `topP`, `seed`, `system` for how to behave, and
`think: true` for models that can reason first. `jitllm.model` is jitLLM's own model, for everything else.

* **The first question downloads the model**, 640 MB, to `~/.cache/jitllm/models`, and checks its checksum.
* **The usual model is small**: Qwen3 0.6B. It's quick on a CPU, and writes well enough to try things out, but it gets facts wrong, and is poor at `classify`. For
  another, give a file, an https address, or a name from Hugging Face, for a model that jitLLM [supports](https://github.com/beehive-lab/jitllm#models):
  `profileSettings 'jitllm', model: 'unsloth/Qwen3-8B-GGUF/Qwen3-8B-Q4_K_M.gguf'`. Files that end in `Q8_0` are usually fastest on a CPU.
* **For a GPU**, choose its driver before loading the profile: `profileSettings 'jitllm', device: 'metal'` on a Mac, `cuda` for NVIDIA (which needs the CUDA
  Toolkit), or `opencl` for others. A GPU's first answer takes a while, as jitLLM compiles its code for it. Big models need one, but with graphics built into the
  processor, the CPU may be as fast.
* **If the GPU runs out of memory**, raise `memory`, as in `profileSettings 'jitllm', device: 'cuda', memory: '12GB'`.
* **With `jitnn-gpu`**, both can use the GPU in one session. Load `jitllm` first, as it knows how much memory it needs.
* **Interrupting a cell stops the model.**
* **It needs JDK 22 or later**, and the `--add-modules=ALL-SYSTEM` that the kernel starts with by default.

The [jitllm](../notebooks/jitllm.ipynb) notebook tries three sizes of model on the same questions. For how a language model works, [clippy](../notebooks/clippy.ipynb)
has a tiny one in plain Groovy. For models run by a server, such as Ollama's, see [ai](../notebooks/ai.ipynb).

## XML

`profile 'xml'` puts Groovy's XML support under one name. It downloads nothing, as `groovy-xml` comes with the kernel:

```groovy
bar = xml.parse('<bar><whisky smoky="4"><name>Ardbeg</name></whisky><whisky smoky="1"><name>Scapa</name></whisky></bar>')
xml.rows(bar.whisky)
```

| smoky | name |
|---|---|
| 4 | Ardbeg |
| 1 | Scapa |

* `xml.parse(...)` is `XmlSlurper`'s result for a file, path, URL, stream or reader. A string can be XML itself, a URL, or a file's path.
* `xml.rows(...)` gives a map for each element: its attributes, then the text of the elements in it. So the rows can go to a chart, or
  to GINQ, too. Values are text, as they are in XML. Several elements of one name give a list, and one with only elements in it a map.
  If an attribute and an element share a name, the attribute is `@name`.
* `xml.slurper` and `xml.parser` are a new `XmlSlurper` and `XmlParser`, for the rest of what they do: `xml.parser.parseText(...)`.
* `xml.builder` makes elements, which show as XML, and which you can query as `XmlParser`'s:

```groovy
bar = xml.builder.bar(open: 'yes') {
    whisky(smoky: 4) { name 'Ardbeg' }
}
new File('bar.xml').text = xml.text(bar)
```

* `xml.text(...)` is the XML as a string: what's shown, but never cut off. It's indented, and has no `<?xml ...?>` line.

Parsed XML [shows indented and highlighted](display.md#parsed-xml) without the profile too.

## Choco

`profile 'choco'` imports the classes that most [Choco](https://choco-solver.org/) models use, and shows a list of solutions as a table, with a
row for each and a column for each variable:

```groovy
model = new Model('change')
(tens, fives, ones) = ['tens', 'fives', 'ones'].collect { model.intVar(it, 0, 20) }
(tens * 10 + fives * 5 + ones).eq(20).post()
model.solver.findAllSolutions()
```

Lists of variables show what each could still be, a model its variables and constraints, and `model.solver` its statistics. Choco makes
variables of its own to work out expressions, and tables leave those out.

`+`, `-`, `*`, `%` and `**` work between variables, and with whole numbers. Comparisons are methods: `eq`, `ne`, `lt`, `le`, `gt` and `ge`. Take care with
`==`, `<` and `>`, which compare the variables themselves, and give `true` or `false` rather than a constraint.

The [puzzles](../notebooks/puzzles.ipynb) notebook is an example.

## Eclipse Collections

`profile 'eclipse-collections'` imports [Eclipse Collections](https://eclipse.dev/collections/)' factories, such as `Lists`, `Bags`, `Multimaps` and
`IntLists`, and shows its types as tables. A bag has a row for each item, with its count:

```groovy
Bags.mutable.with('🍒', '🍎', '🍒')
```

Its lists, sets and maps are Java's too, so the kernel shows those the same way with or without the profile. Lists of primitives show as arrays do:
the first 100 values, rounded if you've asked [`displaySettings`](display.md#settings) to.

Groovy has `groupBy`, `countBy` and `collect` methods of its own for every collection, and those are the ones a closure gets you. They return Java's
collections. For Eclipse Collections' own, and so a multimap or a bag, add `as Function`, which the profile imports:

```groovy
fruit = Lists.immutable.with('apple', 'avocado', 'banana')
fruit.groupBy { it[0] }                  // a Map
fruit.groupBy({ it[0] } as Function)     // a Multimap
```

A kernel started with `-Dgroovy.extension.disable=groupBy,countBy` (see [JVM flags](jvm-flags.md)) needs no `as Function`, but then Java's own
collections have neither method. A static import gets Groovy's back, to call as `groupBy(list) { ... }`:

```groovy
import static org.codehaus.groovy.runtime.DefaultGroovyMethods.groupBy
```

With one of Eclipse Collections' maps, avoid `map.collect { k, v -> ... }`, and `groupBy` and `countBy` likewise. Unlike Java's, these maps can also be
iterated, over their values. Groovy has one `collect` for maps and another for anything iterable, and which it picks can change from one session to the next.
`map.entrySet().collect { ... }` always works.

The [fruit](../notebooks/fruit.ipynb) notebook is an example.

## ImageJ

`profile 'imagej'` starts [ImageJ2](https://imagej.net/), the scientific image processing library, as `ij`. Its images show as pictures:

```groovy
image = ij.io().open('https://imagej.net/images/clown.png')
blurred = ij.op().filter().gauss(image, [4, 4, 0] as double[])
```

`ij.op().help('gauss')` says how to call an operation, and `ij.notebook().display([[before: image, after: blurred]])` shows images side by
side. The [blobs](../notebooks/blobs.ipynb) notebook is an example.

The profile has what a notebook needs of ImageJ, about 30 MB: its Ops library, and SCIFIO to read and write files. It leaves out the
windows, the script editor and the updater, and has no Fiji plugins. It stays with ImageJ 2.15.0, as ImageJ's notebook support can't
yet show every image in later releases. The libraries come from SciJava's repository, not Maven Central. The first load can take
a minute or two to download them.

If you'd rather work in Python, with NumPy or scikit-image say, use [PyImageJ](https://py.imagej.net/) in a Python notebook. It starts a
JVM of its own, so it isn't meant for `%%python` cells here.

## DJL on a GPU

From 0.10.0, the `djl` profile can run models on an NVIDIA GPU, on Windows or Linux (x86_64). Choose it before loading the profile:

```groovy
profileSettings 'djl', device: 'cuda'
profile 'djl'
```

* **The first time, DJL downloads PyTorch for CUDA 12.8**: 3 GB, which become 4.6 GB in `~/.djl.ai`, or wherever the `ENGINE_CACHE_DIR`
  environment variable says. Maven Central has no jar of it to grab. It brings CUDA's own libraries, so the GPU's driver is all you need to have installed.
* **The GPU becomes DJL's default device**, so `NDManager.newBaseManager()` makes its arrays there, and a model loads there. `djlDevice` is that
  device, for where DJL asks for one: `Device.cpu()` is still there for a comparison.
* **A TorchScript model saved on a CPU** has to be told to move, with one more line in its `Criteria`: `.optOption('mapLocation', 'true')`.
  Without it, the first prediction fails with `Expected all tensors to be on the same device`.
* **`Engine.getGpuCount()` is still 0** unless a CUDA Toolkit is installed, so code that asks DJL for its devices, as training does, should be given `djlDevice`.
* On a GeForce GTX 1070, the ResNet-18 of the [resnet-djl](../notebooks/resnet-djl.ipynb) notebook takes 3 ms for a photo, against 16 ms on that
  machine's CPU. Getting the photo ready is done on the CPU either way, so a whole prediction takes 40 ms against 58.
* It has been tried on Windows, with and without a CUDA Toolkit, but not yet on Linux. If a CUDA Toolkit is installed, restart the kernel after
  the download: until then its libraries may be used in place of some of the downloaded ones, and the two don't always agree.

## Tribuo

`profile 'tribuo'` brings Tribuo's classification, regression, clustering and anomaly detection, and imports what most notebooks start with:

```groovy
import org.tribuo.classification.sgd.linear.LogisticRegressionTrainer

flowers = new CSVLoader(new LabelFactory()).loadDataSource(java.nio.file.Path.of('iris/iris_data.csv'), 'Class')
split = new TrainTestSplitter(flowers, 0.7, 1L)
model = new LogisticRegressionTrainer().train(new MutableDataset(split.train))
new LabelEvaluator().evaluate(model, new MutableDataset(split.test))
```

Evaluations and confusion matrices show as tables, and `model.provenance`, Tribuo's record of the data and settings behind a model, as an
outline. That record includes the full path of the data file, and goes into saved models too. The
[iris-tribuo](../notebooks/iris-tribuo.ipynb) notebook is an example, and loads a scikit-learn model saved as [ONNX](https://onnx.ai/).

* The profile has ONNX Runtime 1.28.0, as the 1.20 that Tribuo asks for can't load models that newer tools save. From 1.29, ONNX Runtime sends
  usage events to Microsoft from Linux and macOS, unless `ORT_DISABLE_TELEMETRY=1` is set (in the kernelspec's `env`, say) before the kernel starts.
* Tribuo's modules for XGBoost, TensorFlow and Oracle's cloud aren't included. `@Grab('org.tribuo:tribuo-classification-xgboost:4.3.2')` adds the first,
  though not on a Mac with Apple Silicon, as the XGBoost release it uses has no native library for one.

## JavaFX

`profile 'javafx'` shows [JavaFX](https://openjfx.io/)'s charts, controls and shapes as pictures. `plotFx` draws functions, and gives you a
JavaFX `LineChart` to change as you like:

```groovy
plotFx(-10, 10, 'sin(x)': { Math.sin(it) }, 'cos(x)': { Math.cos(it) }).tap { title = 'Waves' }
```

Any other node, scene or window that's a cell's result shows too. `displayFx(node)` shows one part way through a cell, and returns an id for
`updateFx(id, node)`, which replaces it. `fxImage(node)` gives the picture itself, such as for a frame of
[`saveGif`](display.md#animated-gifs). It's drawn at twice the node's size, for sharper screens: `fxImage(node, 1)` keeps to its
size, for a smaller file.

With a kernel [for Groovy 7](multiple-kernels.md#groovy-6-and-groovy-7), `profile 'groovy-fx'` adds Groovy's incubating `groovy-fx` module, a DSL for
JavaFX. `fxNode` gives what it builds:

```groovy
fxNode {
    vbox(spacing: 10, padding: 16, alignment: 'CENTER') {
        label('Tasting notes', font: 20)
        pieChart(prefWidth: 340, prefHeight: 260, data: [Smoky: 9, Sweet: 28, Fruity: 40])
    }
}
```

<img src="../demos/groovy-fx.png" width="300" alt="A pie chart headed Tasting notes, with slices for Smoky, Sweet and Fruity">

The [butterflies](../notebooks/butterflies.ipynb) notebook builds a panel this way, and updates it as a neural network works. The
[rollercoaster](../notebooks/rollercoaster.ipynb) one draws on a `canvas`, for 3D that needs no GPU.

* These are pictures: buttons can't be clicked, nor sliders dragged. For controls that work, use [widgets](display.md#widgets).
* JavaFX runs without a display, so it works on a server. 3D shapes, such as [FXyz](https://github.com/FXyz/FXyz)'s, show only on a Mac, as
  that's where JavaFX can use a GPU without a display. The [shapes3d](../notebooks/shapes3d.ipynb) notebook is an example.
* On Linux it needs the Pango library and a font: on Debian and Ubuntu, `apt install libpangoft2-1.0-0` brings both.
* `onFx { ... }` runs code on JavaFX's own thread, which it insists on for windows. Nodes that aren't in one don't need it.

## XChart and JFreeChart

These draw charts with Java's own graphics, and much Java and Groovy code has used them. Their profiles show a chart as a picture when it's a cell's
result, or you `display` it:

```groovy
profile 'xchart'
```

```groovy
QuickChart.getChart('Squares', 'x', 'y', 'x²', [1, 2, 3, 4], [1, 4, 9, 16])
```

The [whisky-flink](../notebooks/whisky-flink.ipynb) notebook draws a radar chart with XChart, and
[whisky-jfreechart](../notebooks/whisky-jfreechart.ipynb) several charts with JFreeChart.

An XChart chart has a size of its own. A JFreeChart one, with `profile 'jfreechart'`, shows at 600 by 400, or whatever you ask for with
`chartPicture(chart, 900, 300)`.

* **Code written for a window:** put the chart in place of `new SwingWrapper(chart).displayChart()`, or of the frame around a JFreeChart one. Otherwise a
  window opens, or on a server without a display, such as Binder, there's a `HeadlessException`.
* **Several together:** put JFreeChart's `new ChartPanel(chart, false)` in a Swing panel, and that shows too. XChart's `XChartPanel` needs a display.
* **Animations:** `chart.createBufferedImage(600, 400)`, or XChart's `BitmapEncoder.getBufferedImage(chart)`, is a frame for
  [`saveGif`](display.md#animated-gifs).

They're pictures, so there's nothing to point at. For charts with that, use Vega-Lite or [Plotly](display.md#plotly-charts). The
[whisky-jfreechart](../notebooks/whisky-jfreechart.ipynb) notebook is an example.

## Python

`profile 'python'` is experimental. It runs Python in the notebook, using your own Python (3.9 or later)
and its packages. Load it in a cell of its own; from the next cell on, `%%python` starts a Python cell:

```
%%python -i rows -o total
import pandas as pd
df = pd.DataFrame(rows)
total = float(df['price'].sum())
df
```

`-i` passes Groovy variables in, and `-o` brings Python ones back. From a Groovy cell,
`python('print(n)', n: 3)` and `fromPython('df')` do the same. Python's variables last from cell to cell,
and its output, tables and matplotlib figures show as they would in a Python notebook.
The [whisky-python](../notebooks/whisky-python.ipynb) notebook is an example.

Values are copied, as JSON, so what passes is numbers, text, booleans, lists and maps. Going to Python,
GINQ results become lists of dicts and dates become text. Coming back, a pandas `DataFrame` is a list of maps,
which shows as a table, numpy arrays are lists, and NaN is `null`.

Which Python: the first of the profile's `command` [setting](#settings),
`GROOVY_JUPYTER_PYTHON` (in the kernelspec's `env`, say), the active virtual environment, and `python3`
on the PATH. It needs Python's shared library, which most have; on Debian and Ubuntu install `libpython3.x`.

Python runs inside the kernel, through [almond](https://almond.sh/)'s Scala bridge and ScalaPy, so:

* A native package that crashes ends the session, Groovy's variables included.
* Interrupting stops Python code between two of its steps, but not a long call into native code, or `time.sleep`.
* With Spark, load `python` before or after `spark`, but after `spark:3.5` or `wayang`, which need an earlier Scala. Before 0.8.0, load it before `spark`.
* There's no Python completion, and only one Python per session.

## Logging

Libraries that log through SLF4J need a backend for it, or SLF4J prints
"No SLF4J providers were found", and some bring one that prints debug messages. Load
`profile 'slf4j-quiet'` before them for warnings and errors only. Loaded later it adds a backend
if there's none, and otherwise sets the one there to warnings, unless a library has already logged:
then restart the kernel. Profiles whose libraries log (`tablesaw`, `dflib`, `matrix`, `smile`) load
`profile 'slf4j-fallback'` instead, which adds the same quiet backend only if there's none: to use
your own, `@Grab` it, or name it with SLF4J's `slf4j.provider` system property, before loading them.
Some libraries, Apache POI among them, log through the Log4j 2 API instead, which without a
backend prints "Log4j API could not find a logging provider". `profile 'log4j-quiet'` loads
`slf4j-quiet` and sends Log4j's logging through it, so the same levels and `logLevel(...)` apply;
it leaves a session that has `log4j-core` as it is. Like `slf4j-quiet`, load it before the libraries log.
Either way, to see more while you look into something, then go back:

```groovy
logLevel('org.apache.parquet', 'debug')  // one library
logLevel('debug')                        // everything
logLevel('warn')                         // all back to quiet
```

## Monitoring

`profile 'monitor'` shows how much of the CPU, memory and GPU is in use. It downloads nothing. To see what some code takes, put it
in `monitor.during`, which gives the code's result as well:

![Charts of CPU, memory and GPU use while a cell counts primes, then fills some memory](../demos/monitor.png)

* `monitor.during { ... }` updates as the code runs, and leaves a picture of the whole run, which still shows when the notebook is opened elsewhere, such as on GitHub.
* `monitor.show()` is a panel that follows every cell from then on, until `monitor.stop()`. In JupyterLab, right-click it and choose
  "Create New View for Cell Output" to keep it beside the notebook. It pauses between cells.
* `monitor.now()` is a table of what's in use at the moment.
* `monitor.readings` is what's been read so far, as a list of maps, to chart or save yourself.

Three notebooks use it: [tornadoes](../notebooks/tornadoes.ipynb) compares the CPU with the GPU, [spark](../notebooks/spark.ipynb) keeps every core busy, and
[jitllm](../notebooks/jitllm.ipynb) runs three sizes of language model.

Each chart goes from nothing to all there is, so a high line means nearly full. "This kernel" for the CPU is a share of the whole machine: one busy
thread on 12 cores is 8%. "Memory, this kernel" is all of the kernel's memory, where the heap is only Java's objects.

There's a reading each second. For others, `profileSettings 'monitor', every: 0.2`. Cells that take under half a second aren't read, unless they use
`monitor.during`.

| | macOS | Linux | Windows |
|---|---|---|---|
| CPU, memory, heap | yes | yes | yes |
| GPU | Apple's | NVIDIA's, with `nvidia-smi` | any make, as Task Manager shows |

* **The GPU's figures are for the whole machine**, so they include whatever else is using it, such as your browser. Windows has a line for this kernel's
  share too. Its counters can be two seconds behind, so go by the charts, not one `monitor.now()`.
* **A Mac's Neural Engine has no figures.** macOS gives only the power it uses, and only to an administrator: `sudo powermetrics --samplers ane_power`.

## Profile kernels

Set `GROOVY_JUPYTER_PROFILE` (comma-separated, e.g. `spark:4.3,matrix`) in a kernelspec's
`env` to load profiles before the first cell runs. Paired with that kernelspec's JDK and flags,
this gives a "Groovy (Spark)" or "Groovy (GPU)" entry in the kernel picker. For example:

```json
"env": {"GROOVY_JUPYTER_PROFILE": "jitnn-gpu", "GROOVY_JUPYTER_TORNADO_DRIVER": "opencl"}
```

## BeakerX

`profile 'beakerx'` runs many notebooks written for BeakerX nearly as they are: see the
[BeakerX migration guide](beakerx-migration.md).
