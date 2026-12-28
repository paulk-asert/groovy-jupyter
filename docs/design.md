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
the original plan are in the [assessment](assessment.md).

* **A minimal core** speaking the Jupyter wire protocol, built on the
  [jjava-jupyter](https://github.com/dflib/jjava) base module (Apache-2.0).
* **Groovy 6 on a recent JDK.** JDK 17 is the minimum; JDK 25 LTS is recommended. The kernel
  can also be built for Groovy 7.
* **Completion and tooltips from Groovy's language server, with Groovy 7.** The kernel calls `groovy-lsp`, the
  server behind groovysh and the Groovy Console, inside its own JVM. The server compiles the
  session's imports, a typed declaration for each variable, and the cell being typed, and
  resolves classes through the session class loader. So members complete along a chain of
  calls, for the cell's own variables, and for classes from earlier cells or grabbed jars. The
  live variables add what only a running session knows: the members of a value's actual class,
  and methods added to its metaclass. Nothing is run or grabbed to answer. The server knows what a
  call returns only in type-checked code
  ([GROOVY-12913](https://issues.apache.org/jira/browse/GROOVY-12913)), so the kernel has it type
  check what it compiles; cells still run as dynamic Groovy. Groovy 6 has no
  `groovy-lsp`, so there the kernel completes from the live variables alone.
* **Sessions as you'd expect.** Variables, `def` declarations, methods, classes and imports
  carry from cell to cell. Each cell is compiled as its own script into one session class
  loader, which sees only the JDK and Groovy. The kernel's own dependencies stay hidden, so
  grabbed libraries bring their own versions without clashing.
* **Dependencies arrive with `@Grab`,** through Groovy's maven-resolver-based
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
  renderers. The kernel ships no frontend extension, which would have to keep up with JupyterLab's
  releases, as BeakerX's did. The optional `widgets` profile drives the controls ipywidgets already
  has, and `plotly` loads plotly.js with a few lines of script. See [Display](display.md).
* **Stays in step with the frontend.** When a cell fails, the cells queued after it by Run All are
  skipped, and when Jupyter dies without stopping its kernels, the kernel notices and exits.
  `jjava-jupyter` has no support for these yet, so the kernel fills them in (`KernelConnection`,
  `ExecuteEnvironment`, `ParentWatch`, `DebugMessages`), to be deleted once it does.
* **Python cells are an experiment,** in the optional `python` profile. It relies on classes inside almond's
  Python support that aren't a public API, so its versions are pinned, and it may go if they stop working.

## Limitations

* A widget's closure runs between cells, so moving a slider while a cell runs has no effect until
  the cell finishes.
* The kernel keeps no history between sessions, so `jupyter console` can't recall earlier ones.
* Interrupts are cooperative: a loop inside a third-party jar can't be stopped, so restart the
  kernel. Profiles do better for some libraries: `spark` and `flink` cancel the jobs a cell started.
* With Groovy 6, completion covers variables, keywords and members of a variable, without
  chaining through expressions, and there are no tooltips.
* With Groovy 7, completion after a call offers a compiled class's getters but not the properties they
  stand for (`LocalDate.now().getY` completes, `LocalDate.now().ye` doesn't), and a class's name is
  offered only once the session has imported or defined it.
* [Breakpoints](display.md#breakpoints) are an experiment. A cell run with the debugger on is compiled with a check ahead of each
  statement, rather than with the JVM's own debugger, so it needs no JVM flags, but it can't go into libraries or stop other threads.
  Pausing at an error comes once the cell has unwound, from variables noted ahead of each statement, so it can't pause where one that's
  caught is thrown.
* Tooltips describe the name the cursor is in or just after, or the call whose `(` it follows,
  but not a call from among its arguments.
* There are no `%magics`, as `@Grab` covers dependencies, except those that profiles add: BeakerX's `%%classpath` and
  `%import` with `beakerx`, and `%%python` with `python`.
