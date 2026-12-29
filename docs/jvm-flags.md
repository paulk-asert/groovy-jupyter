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

# JVM flags

Jupyter starts the kernel with the command in its `kernel.json`, under `argv`. To add a flag, such as `-Xmx8g` for more memory,
edit that file, putting the flag after the `java`. `jupyter kernelspec list` shows where it is. Then shut the kernel down and open the
notebook again: restarting the kernel isn't enough, as Jupyter restarts it with the command it had.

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
needs them (those for Spark, DataFusion and Ignite, which need `--add-opens`) stops before downloading anything and lists
the flags to add to `argv`. The [Spark notebook](../notebooks/spark.ipynb) gives the full list.
