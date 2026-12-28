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

# JupyterLab test

Installs the kernel's zip into a JupyterLab of its own, as someone downloading it would, and then uses it from a headless Chrome
with [Geb](https://groovy.apache.org/geb/). It checks what the kernel's own tests can't see:

* results show as text and as a table, and a failed `assert` shows its power assertion
* dragging a slider runs its code again
* Tab completes a name from an earlier cell
* the stop button stops an endless loop, and the next cell still works
* the Variables panel lists the variables, and keeps up with the cells
* a cell pauses at a breakpoint, when a condition is true and at an error, and goes on a step at a time

You need Python 3 and Chrome, on Linux or macOS. From the project's folder:

```
./gradlew kernelSpecZip
./gradlew -p jupyterlab-test test
```

`-Pshow` lets you watch it, and `-Pzip=<file>` tests another zip, such as a release's. The build downloads JupyterLab, at the version in
[requirements.txt](requirements.txt), into its own `build` folder. It leaves your own Jupyter alone.

If a test fails, `build/reports/geb` has a screenshot of the page, its HTML and JupyterLab's log. GitHub Actions
[runs this](../.github/workflows/jupyterlab.yml) for Groovy 6 and 7, and keeps those as an artifact.

A new JupyterLab may build its pages differently. What the test needs to know about them is all in
[NotebookPage](src/test/groovy/groovyx/jupyter/lab/NotebookPage.groovy).

This is a build by itself, as Geb is built for Groovy 4. Nothing here ends up in the kernel.
