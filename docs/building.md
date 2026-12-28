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

# Building from source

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

The kernel's logo is `logo-svg.svg` in `src/main/resources/groovyx/jupyter/logo`. If you change it, make the two PNGs beside it again:
`rsvg-convert -w 64 -h 64 logo-svg.svg -o logo-64x64.png`, and the same with 32.

`./gradlew build` runs the tests. Two more use the zip as someone downloading it would, and GitHub runs them too:
[jupyterlab-test](../jupyterlab-test/README.md) in JupyterLab, from Chrome, and
[spark-connect-test](../spark-connect-test/README.md) with a Spark server, in Docker.

[Design](design.md) explains how the kernel fits together.

## For Groovy 7

`-PgroovyVersion=7` builds the kernel for Groovy 7, which is in alpha, and `-PgroovyVersion=x.y.z` for any version you like. From
Groovy 7 the kernel includes Groovy's language server, so completion follows chains of calls and there are
tooltips. To keep kernels for two versions, give the second its own name:

```
./gradlew installKernelSpec -PgroovyVersion=7 -PkernelName=groovy7
```

![Completing a chain of calls, then showing a method's signature, with a Groovy 7 kernel](../demos/completion.gif)

Each shows its Groovy version in the kernel picker. [Multiple kernels](multiple-kernels.md) has more on choosing between them.

## Maven Central

The kernel jar is also on
[Maven Central](https://central.sonatype.com/artifact/io.github.paulk-asert/groovy-jupyter)
as `io.github.paulk-asert:groovy-jupyter:<version>`, e.g. for embedding. To use the kernel,
you only need the zip.
