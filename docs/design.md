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


# Design

groovy-jupyter is a kernel for Groovy, and a deliberately small one. It aims to do the core
well and leave the rest to libraries, which is what kept earlier JVM notebook projects
(BeakerX, IJava, Apache Toree) from lasting. The background, the alternatives considered and
the plan are in the [assessment](assessment.md).

* **A minimal core** speaking the Jupyter wire protocol, built on the
  [jjava-jupyter](https://github.com/dflib/jjava) base module (Apache-2.0).
* **Groovy 6 on a recent JDK.** JDK 17 is the minimum; JDK 25 LTS is recommended.
* **Sessions as you'd expect.** Variables, `def` declarations, methods, classes and imports
  carry from cell to cell. Each cell is compiled as its own script into one session class
  loader, which sees only the JDK and Groovy. The kernel's own dependencies stay hidden, so
  grabbed libraries bring their own versions without clashing.
* **Dependencies arrive with `@Grab`,** through Groovy 6's maven-resolver-based
  `groovy-grape-maven` engine, and the kernel bundles no user-facing libraries (its own runtime
  pieces, such as JSVG for SVG→PNG, aside). Groovy's own small modules ship with the kernel: `groovy-json`, `groovy-xml`, `groovy-sql`,
  `groovy-csv`, `groovy-ginq`, `groovy-datetime` and `groovy-nio`. The kernel registers a stand-in
  for each JDBC driver a notebook grabs, so the bundled `groovy.sql.Sql` can use it.
* **Profiles** package a library's setup as versioned Groovy scripts, so a notebook says
  `profile 'spark:4.3'` rather than copying setup cells. See [Profiles](profiles.md).
* **Interrupts work:** cells are compiled with the `ThreadInterrupt` customizer, so stopping a
  runaway cell works on modern JDKs, where `Thread.stop` is gone.
* **Display through plain Jupyter output** (HTML, SVG with a PNG copy, PNG, Markdown,
  Vega-Lite), with a ServiceLoader extension mechanism so libraries register their own
  renderers. No custom JavaScript and no widgets. See [Display](display.md).

## Limitations

* Interrupts are cooperative: a loop inside a third-party jar can't be stopped, so restart the
  kernel.
* Completion covers variables, keywords and members of a variable, but doesn't yet chain
  through expressions.
* There are no `%magics`, as `@Grab` covers dependencies (`profile 'beakerx'` accepts
  BeakerX's `%%classpath` and `%import`).
