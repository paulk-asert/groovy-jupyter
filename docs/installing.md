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


# Installing

You need Jupyter (JupyterLab, Jupyter Notebook, [VS Code](#vs-code), `jupyter console`, or Apache Zeppelin
through its [Jupyter bridge](zeppelin.md)) and a JDK 17+ `java` on the PATH. JDK 25 is
recommended, as [some libraries need a newer JDK](#choosing-a-jdk).

## Install a release

Download `groovy-jupyter-kernelspec-<version>.zip` from the
[releases page](https://github.com/paulk-asert/groovy-jupyter/releases), then:

```
unzip groovy-jupyter-kernelspec-<version>.zip
jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
```

Pick "Groovy" as the kernel in your frontend, or run `jupyter console --kernel groovy`.
`SHA256SUMS`, next to the zip, has its checksum.

The installed kernel launches the first `java` on the PATH. To pin a JDK or add JVM flags,
edit `argv` in the installed `kernel.json` (`jupyter kernelspec list` shows where it lives):
the first entry is the `java` to run.

## VS Code

VS Code opens notebooks by itself, but needs Microsoft's
[Jupyter extension](https://marketplace.visualstudio.com/items?itemName=ms-toolsai.jupyter) to run them. The Python
extension isn't needed.

1. [Install the kernel](#install-a-release). VS Code finds it where Jupyter does.
2. Install the extension: `code --install-extension ms-toolsai.jupyter`.
3. If a notebook was already open, run **Developer: Reload Window** from the Command Palette. Without that, widgets fail with
   *"Cannot read properties of undefined (reading 'ipywidgetsKernel')"*.
4. Open a notebook and choose **Select Kernel**, **Jupyter Kernel...**, then Groovy.

If all it offers is to browse the marketplace for kernels, the extension isn't installed.

For completion, add this to your `settings.json` (**Preferences: Open User Settings (JSON)**). The extension has
completion off for languages it has no such setting for, even when you press Ctrl+Space:

```json
"jupyter.completionTriggerCharacters": { "groovy": ["."] }
```

The extension's 2025.9.1 release can't interrupt a running cell: it says it's interrupting, but the cell runs on, and only
restarting the kernel stops it. That's [fixed](https://github.com/microsoft/vscode-jupyter/pull/17144) in its pre-release version,
which you can get by adding `--pre-release` to the command above.

Tables, SVG, Vega-Lite and Plotly charts, maths, progress bars and [widgets](display.md#widgets) all show.

## JVM flags

`argv` starts with two flags, which most notebooks never need to think about:

* `--add-modules=ALL-SYSTEM` gives the kernel every module its JDK has, including incubator
  ones such as the Vector API (`jdk.incubator.vector`) that libraries like jitNN use when they
  find it. It names no particular module, so a JDK that drops one, as incubator modules are
  dropped when their API is finalized, still starts the kernel; naming a missing module with
  `--add-modules` stops the JVM. The JVM notes the incubator modules on startup
  (`WARNING: Using incubator modules: ...`), in Jupyter's log rather than in notebooks. Delete
  the flag to load only the JDK's default modules.
* `--enable-native-access=ALL-UNNAMED` lets grabbed libraries call native code (jitNN's CPU
  backend, ND4J, TornadoVM) without the JDK warning that a future release will block it. It
  applies to every library on the classpath, not just those; delete it to have the JVM warn
  about each one instead.

Some libraries need more. JVM flags can't be added to a running kernel, so a profile that
needs them (Spark's `--add-opens`, for example) stops before downloading anything and lists
the flags to add to `argv`. The [Spark notebooks](../notebooks/) give the full lists.

## Behind a proxy

If `https_proxy` or `http_proxy` is set where Jupyter starts, the kernel uses that proxy for `@Grab`, profiles and
Java's own connections, and goes straight to the hosts in `no_proxy`. The JVM's own properties, such as
`-Dhttps.proxyHost=...` in `argv`, work too, and win. Proxies that need a password aren't supported, nor, with Groovy 6, are
repositories that a notebook adds with `@GrabResolver`.

## Choosing a JDK

The kernel needs JDK 17+, but libraries you grab may need a newer one. On an older JDK they
fail with `UnsupportedClassVersionError`, and profiles say which JDK they need before they
download anything. The [example notebooks](../README.md#example-notebooks) list theirs.

To offer several JDKs, install the zip more than once, e.g. with `--name groovy17` and
`--name groovy25`. In each installed `kernel.json`, set the first entry of `argv` to the
full path of that JDK's `java`, and give `display_name` a distinct value to tell them apart
in the kernel picker.

## Build from source

```
./gradlew installKernelSpec
```

installs the kernel jars and `kernel.json` into the per-user Jupyter kernels directory,
recording the JVM that ran the build, as `groovy` unless `-PkernelName=...` names it otherwise.
To pin a different JVM (e.g. JDK 25), pass `-PjavaHome=/path/to/jdk`; extra JVM flags go in
`-PjvmArgs='--add-opens=... -Dfoo=bar'`, after the defaults `--add-modules=ALL-SYSTEM` and
`--enable-native-access=ALL-UNNAMED` (replace them with `-PdefaultJvmArgs='...'`, or drop them
with `-PdefaultJvmArgs=`). `./gradlew kernelSpecZip` builds the same portable zip the releases
ship, into `build/distributions/`.

`-PgroovyVersion=x.y.z` builds the kernel for another version of Groovy. From Groovy 7 the
kernel includes Groovy's language server, so completion follows chains of calls and there are
tooltips. To keep kernels for two versions, give the second its own name:

```
./gradlew installKernelSpec -PgroovyVersion=7.0.0-alpha-1 -PkernelName=groovy7
```

![Completing a chain of calls, then showing a method's signature, with a Groovy 7 kernel](../demos/completion.gif)

Each shows its Groovy version in the kernel picker. Notebooks record the kernel's name, so keep
`groovy` for the one most of your notebooks should open with.

## Maven Central

The kernel jar is also on
[Maven Central](https://central.sonatype.com/artifact/io.github.paulk-asert/groovy-jupyter)
as `io.github.paulk-asert:groovy-jupyter:<version>`, e.g. for embedding. To use the kernel,
you only need the zip.

## Google Colab and other `ipc` hosts

Hosts that launch kernels with `--transport=ipc` (Unix domain sockets, as hosted Google Colab
does) are supported: the kernel uses a [fork of JeroMQ](https://github.com/fbacchella/jeromq) which
has real Unix-socket `ipc://`, as JeroMQ's own releases don't, and the launcher bridges the
socket-naming gap in jjava-jupyter ≤ 1.0-a8
([dflib/jjava#134](https://github.com/dflib/jjava/issues/134)).

Colab's hosted runtimes only *offer* Python, R and Julia, but the kernel can be installed into
a hosted session, free T4 GPU included: open
[colab-kernel-bootstrap.ipynb](../notebooks/colab-kernel-bootstrap.ipynb) in Colab, run its
install cell, and reload the tab.

## Binder

The Binder badge on the [README](../README.md) builds an image with JDK 25 and the kernel from
`main`, as set up in [binder/](../binder/), and opens the example notebooks. Its kernelspec has
the flags `spark.ipynb` needs. Binder gives each session about 2 GB of memory and no GPU, so
jitNN runs on the CPU there.

For now Binder also [limits which sites a session can reach](https://discourse.jupyter.org/t/mybinder-org-outbound-restrictions/39300),
through [a proxy](#behind-a-proxy). Maven Central is one it allows, so `@Grab` and profiles work, but libraries or data from
elsewhere may not download. Some notebooks need other things it lacks:

* `ai`: an Ollama server
* `spark-connect`: a Spark Connect server
* `whisky-python`: Python's pandas, seaborn and SciPy
* `butterflies`: a kernel built for Groovy 7
* `shapes3d`: a Mac, to draw 3D shapes
* `neural-engine`: an Apple silicon Mac
* `colab-kernel-bootstrap`: Colab
