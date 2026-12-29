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

# Running online

Nothing to install on your own machine, for a try-out or a free GPU.

## Binder

The Binder badge on the [README](../README.md) builds an image with JDK 25 and the kernel from
`main`, as set up in [binder/](../binder/), and opens the example notebooks. There's a
[Groovy 7 kernel](multiple-kernels.md#switching-between-kernels) too, which `butterflies` and `rollercoaster` use. Both kernelspecs have
the flags `spark.ipynb` needs. Binder gives each session about 2 GB of memory and no GPU, so
jitNN runs on the CPU there.

For now Binder also [limits which sites a session can reach](https://discourse.jupyter.org/t/mybinder-org-outbound-restrictions/39300),
through [a proxy](installing.md#behind-a-proxy). Maven Central is one it allows, so `@Grab` and profiles work, but libraries or data from
elsewhere may not download. Some notebooks need other things it lacks:

* `ai`: an Ollama server
* `jitllm`: its models, from a site Binder doesn't reach
* `spark-connect`: a Spark Connect server
* `whisky-python`: Python's pandas, seaborn and SciPy
* `shapes3d`: a Mac, to draw 3D shapes
* `neural-engine`: an Apple silicon Mac
* `christmas-trees`: models and pictures from sites Binder doesn't reach, and more memory
* `anchored-maps`: more computing than Binder puts up with, as it ends the session during the first map
* `colab-kernel-bootstrap`: Colab

## Google Colab

Colab's hosted runtimes only *offer* Python, R and Julia, but the kernel can be installed into
a hosted session, free T4 GPU included: open
[colab-kernel-bootstrap.ipynb](../notebooks/colab-kernel-bootstrap.ipynb) in Colab, run its
install cell, and reload the tab.

[Widgets](display.md#widgets) work there too, with nothing else to install.

## Other hosts that use `ipc`

Hosts that launch kernels with `--transport=ipc` (Unix domain sockets, as hosted Google Colab
does) are supported: the kernel uses a [fork of JeroMQ](https://github.com/fbacchella/jeromq) which
has real Unix-socket `ipc://`, as JeroMQ's own releases don't, and the launcher bridges the
socket-naming gap in jjava-jupyter ≤ 1.0-a8
([dflib/jjava#134](https://github.com/dflib/jjava/issues/134)).
