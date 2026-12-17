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

A [Jupyter](https://jupyter.org/) kernel for [Apache Groovy](https://groovy.apache.org/)&trade;.
**Try it without installing anything** — the Binder badge above launches
JupyterLab in your browser with the kernel (Groovy 6 on JDK 25) and the
example notebooks ready to run.

Status: **phases 0–4 (initial cut) — a working kernel, packaged and
showcased**. The kernel: execute with session semantics (`def` lifting,
classes/methods/imports persisting across cells), `@Grab` on Groovy 6's
maven-resolver Grape engine, **working interrupts** (cells compile with
`ThreadInterrupt`), power-assert error rendering, member completion, stdin,
and rich display — `List<Map>` rows, `Map`s and GINQ results render as HTML
tables automatically; `display`/`displaySvg`/`displayHtml`/`displayVegaLite`/...
helpers with in-place updates (SVG also ships as a PNG copy, so plots show in
untrusted notebooks); renderer extensions self-register from `@Grab`-ed jars via
a ServiceLoader SPI; `groovy-csv` and `groovy-ginq` ship with the kernel.
Runs on **JDK 17+** (JDK 25 recommended). Packaging: a portable kernelspec zip attached to each
[GitHub release](https://github.com/paulk-asert/groovy-jupyter/releases) and a working
[Binder deployment](https://mybinder.org/v2/gh/paulk-asert/groovy-jupyter/main?labpath=notebooks%2Fwhisky.ipynb);
five example notebooks (clustering, classification, regression, NLP,
time-series) ported from the BeakerX era, with a
[migration guide](docs/beakerx-migration.md). The wider plan is still
being socialized with the Groovy community; design decisions below are
proposals, not commitments. The full plan-of-attack assessment is recorded in
[docs/assessment.md](docs/assessment.md).

Getting started
---------------

You need Jupyter (JupyterLab, Jupyter Notebook, VS Code, `jupyter console`, or
Apache Zeppelin via its built-in Jupyter bridge — see
[docs/zeppelin.md](docs/zeppelin.md)) and a JDK 17+ `java` on the PATH
(JDK 25 recommended, as [some example notebooks need it](#choosing-a-jdk)).

### Install a release

Download `groovy-jupyter-kernelspec-<version>.zip` from the
[releases page](https://github.com/paulk-asert/groovy-jupyter/releases), then:

```
unzip groovy-jupyter-kernelspec-<version>.zip
jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
```

Pick "Groovy" as the kernel in your frontend, or run
`jupyter console --kernel groovy`. The installed kernel launches the first
`java` on the PATH; to pin a JDK or add JVM flags (needed e.g. for Spark
Connect/Arrow or classic Spark — the Spark notebooks document the exact flags), edit `argv`
in the installed `kernel.json` (`jupyter kernelspec list` shows where it lives).

`argv` starts with `--add-modules=ALL-SYSTEM`, which gives the kernel every module its JDK has,
including incubator ones such as the Vector API (`jdk.incubator.vector`) that libraries like
jitNN use when they find it. It names no particular module, so a JDK that drops one, as
incubator modules are dropped when their API is finalized, still starts the kernel; naming a
missing module with `--add-modules` stops the JVM. The JVM notes the incubator modules on
startup (`WARNING: Using incubator modules: ...`), in Jupyter's log rather than in notebooks.
Delete the flag to load only the JDK's default modules.

`argv` also has `--enable-native-access=ALL-UNNAMED`, which lets grabbed libraries call native
code (jitNN's CPU backend, ND4J, TornadoVM) without the JDK warning that a future release will
block it. It applies to every library on the classpath, not just those; delete it to have the
JVM warn about each one instead.

The kernel jar is also on
[Maven Central](https://central.sonatype.com/artifact/io.github.paulk-asert/groovy-jupyter)
as `io.github.paulk-asert:groovy-jupyter:<version>`, e.g. for embedding; to use the kernel
you only need the zip.

### Choosing a JDK

The kernel needs JDK 17+, but libraries you grab may need a newer one. On an older
JDK they fail with `UnsupportedClassVersionError`. Among the example notebooks:

| Notebooks | JDK |
|---|---|
| `iris`, `houseprices`, `whisky`, `whisky-matrix` (Smile 7) | 25+ |
| `iris-jitnn`, `whisky-jitnn` (jitNN) | 22+ |
| `tornadoes` (Tablesaw, GINQ, jitNN) | 22+, or 17+ without its GPU map |
| `iris-dl4j` (DeepLearning4j) | 17+ |
| `languageprocessing` (OpenNLP 3) | 21+ |
| `life-expectancy` (DFLib 2) | 21+ |
| `spark` | 17, 21 or 25 |

To offer several JDKs, install the zip more than once, e.g. with `--name groovy17` and
`--name groovy25`. In each installed `kernel.json`, set the first entry of `argv` to the
full path of that JDK's `java`, and give `display_name` a distinct value to tell them apart
in the kernel picker. (`installKernelSpec`, below, always installs as `groovy`.)

### Build from source

```
./gradlew installKernelSpec
```

installs the kernel jars and `kernel.json` into the per-user Jupyter kernels
directory, recording the JVM that ran the build. To pin a different JVM (e.g.
JDK 25), pass `-PjavaHome=/path/to/jdk`; extra JVM flags go in
`-PjvmArgs='--add-opens=... -Dfoo=bar'`, after the defaults `--add-modules=ALL-SYSTEM` and
`--enable-native-access=ALL-UNNAMED` (replace them with `-PdefaultJvmArgs='...'`, or drop them
with `-PdefaultJvmArgs=`). `./gradlew kernelSpecZip` builds the
same portable zip the releases ship, into `build/distributions/`.

### Rich display

Cells can emit any of the helpers below; each returns a display id that the
matching `update...` call (`updateSvg(id, svg)`, `updateVegaLite(id, spec)`, ...)
redraws in place. End a cell with `HIDDEN` to suppress its own result.

```groovy
displaySvg("<svg xmlns='http://www.w3.org/2000/svg' width='120' height='40'>...</svg>")
displayVegaLite([mark: 'point', data: [values: rows],
                 encoding: [x: [field: 'a', type: 'quantitative'], y: [field: 'b', type: 'quantitative']]])
```

* `displaySvg` also sends a PNG rendering of the SVG. JupyterLab won't render SVG
  from an untrusted notebook (one just cloned, say) but does render PNG; frontends
  that can show the SVG still prefer it, keeping hover titles. SVG from renderer
  extensions (e.g. `matrix-jupyter` charts) gets the same PNG copy.
* `displayVegaLite` takes a Groovy map, a JSON string, or anything whose
  `toString()` is the spec — e.g. a Smile `smile.plot.vega.View` or the Jackson
  `ObjectNode` from its `spec()`. It is sent as `application/vnd.vegalite.v5+json`,
  which JupyterLab renders natively (Smile 7's v6 specs render fine) and treats
  as safe in untrusted notebooks. GitHub and nbviewer don't render Vega-Lite;
  they show a short text placeholder.
* `displayPng(bytes)` shows a PNG at its natural size; `displayPng(bytes, width, height)`
  sets the displayed size, e.g. half of what it was rendered at, to stay crisp on HiDPI screens.
  `updatePng(id, bytes)` (or `updatePng(id, bytes, width, height)`) replaces it, e.g. to animate
  the frames of a simulation.
* Also: `displayHtml`, `displayMarkdown`.

### Profiles

A profile sets a session up for one kind of work, as the first cells of a notebook would:
it grabs the dependencies, checks the JVM has what they need, and binds ready-made variables.
Load one in a cell of its own, as its imports apply to later cells only:

```groovy
profile 'spark'       // Spark 4.3 driver in the kernel, bound to `spark`; sql 'select ...' shows a table
profile 'spark-connect' // Spark Connect client to a server (SPARK_REMOTE), bound to `spark`; also has sql, and ship(Cls) to upload UDFs
profile 'jitnn'       // jitNN on the CPU: Tensor, F, Grad, JitnnRuntime imported
profile 'jitnn-gpu'   // jitNN on TornadoVM: Metal on macOS, else CUDA (no TornadoVM install needed)
profile 'matrix'      // Matrix tables, stats and charts, at the versions its BOM pins together
profile 'smile'       // Smile 7 machine learning (JDK 25+; GPL or commercial, downloaded when loaded)
profile 'dl4j'        // DeepLearning4j, with ND4J's native libraries for this machine only
profile 'tablesaw'    // Tablesaw data frames, shown as HTML tables
profile 'dflib'       // DFLib data frames for CSV, Excel, Parquet and more, with ECharts charts (JDK 21+)
profile 'slf4j-quiet' // SLF4J logging at warnings and errors, and logLevel('org.example', 'debug') to see more
profile 'slf4j-fallback' // as slf4j-quiet, but only if you haven't chosen a backend; profiles whose libraries log use it
profile 'beakerx'     // runs BeakerX notebooks: %%classpath, %import, OutputCell, Plot, TimePlot and Histogram
profiles()            // what's available and what's loaded, as a table
```

No profile is the plain kernel. Loading a profile twice does nothing; `jitnn-gpu` loads
`jitnn` itself.

* **Versions:** a profile is versioned after its main component (Spark's version for `spark`,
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
  the kernel. `profiles()` lists the versions of each and which is loaded. JVM flags can't be added to a running kernel, so a profile that needs them
(Spark's `--add-opens`) stops before downloading anything and lists the flags to add to
`argv` in the kernelspec's `kernel.json`. Similarly for JDK versions (jitNN needs 22+).

* **Your own:** put `name.groovy` in `~/.groovy-jupyter/profiles` (or a directory on the
  `GROOVY_JUPYTER_PROFILE_PATH`); it replaces a built-in profile of the same name, except where
  a version is asked for. For versions of your own, use `name/<version>.groovy` files.
  `profile '/path/to/file.groovy'` loads a file directly. A profile is Groovy code split into
  cells by `// %%` lines, each compiled after the one before it ran, so an early cell can
  check prerequisites, or add a jar that a later cell imports. Unlike in a notebook, a profile's
  `def` variables stay local: undeclared assignments (`spark = ...`), methods and imports carry into the session.
  The first `//` comment line is its description in `profiles()`.
* **Settings:** a profile can read a variable set before it loads, for choices that don't change
  what it grabs. `sparkRemote = 'sc://host:15002'` before `profile 'spark-connect'` picks the server
  (else `SPARK_REMOTE`, else `sc://localhost:15002`), and `tornadoDriver = 'opencl'` before
  `profile 'jitnn-gpu'` picks the GPU driver (else `GROOVY_JUPYTER_TORNADO_DRIVER`, else Metal on
  macOS and CUDA elsewhere). A profile reads its settings once, when it loads.
* **Imports:** a profile's imports reach later cells, but never take a name the session already
  has, so whichever profile imports `Row` first keeps it. A note suggests an alias for the other
  (`import org.duckdb.Row as DuckdbRow`). A cell's own import, by contrast, always replaces an
  earlier one of the same name, as a later assignment replaces a variable. `imports()` lists
  what later cells get and where each import came from.
* **Logging:** libraries that log through SLF4J need a backend for it, or SLF4J prints
  "No SLF4J providers were found", and some bring one that prints debug messages. Load
  `profile 'slf4j-quiet'` before them for warnings and errors only. Loaded later it adds a backend
  if there's none, and otherwise sets the one there to warnings, unless a library has already logged:
  then restart the kernel. Profiles whose libraries log (`tablesaw`, `dflib`, `matrix`, `smile`) load
  `profile 'slf4j-fallback'` instead, which adds the same quiet backend only if there's none: to use
  your own, `@Grab` it, or name it with SLF4J's `slf4j.provider` system property, before loading them.
  Either way, to see more while you look into something, then go back:

  ```groovy
  logLevel('org.apache.parquet', 'debug')  // one library
  logLevel('debug')                        // everything
  logLevel('warn')                         // all back to quiet
  ```
* **Profile kernels:** set `GROOVY_JUPYTER_PROFILE` (comma-separated, e.g. `spark:4.3,matrix`) in a kernelspec's
  `env` to load profiles before the first cell runs. Paired with that kernelspec's JDK and flags,
  this gives a "Groovy (Spark)" or "Groovy (GPU)" entry in the kernel picker. For example:

  ```json
  "env": {"GROOVY_JUPYTER_PROFILE": "jitnn-gpu", "GROOVY_JUPYTER_TORNADO_DRIVER": "opencl"}
  ```

Have notebooks from BeakerX? `profile 'beakerx'` runs many of them nearly as they are; the
[BeakerX migration guide](docs/beakerx-migration.md) covers that and porting them.

Hosts that launch kernels with `--transport=ipc` (Unix domain sockets — hosted
Google Colab does) are supported: the kernel jar embeds a JeroMQ built from
master with real Unix-socket `ipc://` (see [libs/README.md](libs/README.md)),
and the launcher bridges the socket-naming gap in jjava-jupyter ≤ 1.0-a8
([dflib/jjava#134](https://github.com/dflib/jjava/issues/134)). Colab's hosted
runtimes only *offer* Python, R and Julia, but the kernel can be installed into
a hosted session (free T4 included): open
[notebooks/colab-kernel-bootstrap.ipynb](notebooks/colab-kernel-bootstrap.ipynb)
in Colab, run its install cell, reload the tab.

Current limitations: interrupts are cooperative — loops inside third-party
jars can't be stopped (restart the kernel); completion doesn't yet chain through
expressions; no `%magics`, as `@Grab` covers
dependency needs (`profile 'beakerx'` accepts BeakerX's `%%classpath` and `%import`).

Design sketch
-------------

* A deliberately minimal kernel core speaking the Jupyter wire protocol,
  built on the [jjava-jupyter](https://github.com/dflib/jjava) base module (Apache-2.0)
* Targets Groovy 6 on a recent JDK (25 LTS)
* Dependencies arrive via `@Grab`, backed by Groovy 6's maven-resolver-based
  `groovy-grape-maven` engine — no bundled user-facing libraries (the kernel's
  own runtime pieces, such as JSVG for SVG→PNG, aside)
* Cells compiled with the `ThreadInterrupt` customizer, so interrupting a
  runaway cell actually works on modern JDKs
* Display via pass-through Jupyter mime bundles (HTML, SVG with a PNG copy, PNG,
  Vega-Lite JSON) with a ServiceLoader extension SPI so libraries self-register their own
  renderers — no custom JavaScript, no widgets

License
-------

This project is licensed under the [Apache License, Version 2.0](LICENSE); see
also [NOTICE](NOTICE). The kernelspec zip bundles third-party jars: its LICENSE
and NOTICE list each one with its licence and required notices (assembled from
[src/dist](src/dist) by `./gradlew binaryLegal`, which fails the build if a
bundled jar isn't listed), and its `licenses/` directory holds the
non-Apache licence texts.
