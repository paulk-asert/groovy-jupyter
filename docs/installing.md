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

You need three things: Jupyter, Java and the kernel. To try it without installing anything, [run it online](online.md).

## Install Jupyter

If you don't have it, any of these will do:

* JupyterLab, with `pip install jupyterlab`
* JupyterLab with [uv](https://docs.astral.sh/uv/), in a Python environment of its own:
  `uv tool install jupyterlab --with-executables-from jupyter-core,jupyter-client`
* [VS Code](#vs-code)
* [Apache Zeppelin](zeppelin.md), through its Jupyter bridge

Its own [installation guide](https://jupyter.org/install) has more.

## Install Java

You need a JDK, 17 or later. JDK 25 is recommended, as [some libraries need a newer JDK](#choosing-a-jdk). Check what you have with
`java -version`. If there's none, or it's old, get one from [Adoptium](https://adoptium.net/) or your system's package manager, or with
[SDKMAN!](https://sdkman.io/): `sdk install java`.

You don't need to install Groovy: the kernel brings its own.

## Install the kernel

Download `groovy-jupyter-kernelspec-<version>.zip` from the
[releases page](https://github.com/paulk-asert/groovy-jupyter/releases/latest), then:

```
unzip groovy-jupyter-kernelspec-<version>.zip
jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
```

Start `jupyter lab` and pick "Groovy" as the kernel, or run `jupyter console --kernel groovy`. The unzipped folder can go once
that's done. `SHA256SUMS`, next to the zip, has its checksum.

The kernel runs on the first `java` on the PATH where Jupyter starts. To give it another, or [JVM flags](jvm-flags.md), edit `argv`
in its `kernel.json`, which `jupyter kernelspec list` shows the place of: the first entry is the `java` to run.

To upgrade, do the same with the newer zip. That replaces `kernel.json` too, so keep a copy if you've edited it. To remove the
kernel, run `jupyter kernelspec remove groovy`.

## VS Code

VS Code opens notebooks by itself, but needs Microsoft's
[Jupyter extension](https://marketplace.visualstudio.com/items?itemName=ms-toolsai.jupyter) to run them. The Python
extension isn't needed.

1. [Install the kernel](#install-the-kernel). VS Code finds it where Jupyter does.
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

## Choosing a JDK

The kernel needs JDK 17+, but libraries you grab may need a newer one. On an older JDK they
fail with `UnsupportedClassVersionError`, and profiles say which JDK they need before they
download anything. The [example notebooks](../notebooks/README.md) list theirs.

To offer several JDKs, install the zip more than once, e.g. with `--name groovy17` and
`--name groovy25`. In each installed `kernel.json`, set the first entry of `argv` to the
full path of that JDK's `java`, and give `display_name` a distinct value to tell them apart
in the kernel picker.

## Behind a proxy

From 0.5.0, if `https_proxy` or `http_proxy` is set where Jupyter starts, the kernel uses that proxy for `@Grab`, profiles and
Java's own connections, and goes straight to the hosts in `no_proxy`. The JVM's own properties, such as
`-Dhttps.proxyHost=...` in `argv`, work too, and win. Proxies that need a password aren't supported, nor, with Groovy 6, are
repositories that a notebook adds with `@GrabResolver`.
