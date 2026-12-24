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

# Profile controls

*A design note for 0.6.0, December 2026. Status: **proposed**. None of this is built yet.*

One way for a profile to say what can be set about it, and for a notebook to see and change those settings.

## The problem

Seven built-in profiles have a setting, each with a variable of its own:

| Profile | Set with | Otherwise | Read |
|---|---|---|---|
| `spark` | `sparkProgress` | on | once, at load |
| `spark-connect` | `sparkRemote` | `spark.remote`, `SPARK_REMOTE`, then `sc://localhost:15002` | once, at load |
| `jitnn-gpu` | `tornadoDriver` | a system property, an environment variable, then a guess from the machine | once, at load |
| `djl` | `djlPlatform` | the same | once, at load |
| `dl4j` | `nd4jPlatform` | the same | once, at load |
| `duckdb` | `duckdbUrl` | in memory | once, at load |
| `python` | `pythonCommand` | `GROOVY_JUPYTER_PYTHON`, the active virtual environment, then `python3` | once, at load |

* You only find them by reading the docs or the profile.
* A misspelt name (`sparkProgres = false`) does nothing, and nothing says so.
* Setting one after the profile has loaded does nothing either, though some of them could change then.
* Each profile has its own code for the variable, then the system property, then the environment variable.

## What it's not

* Not a wrapper around a library's configuration. Spark has `spark.conf()`. A control is for how a library runs *in the notebook*: where,
  on what, and how much it says.
* Not a user interface. Widgets may come later, on top.
* Not for the kernel's own settings. `displaySettings` stays as it is.

## Using controls

```groovy
controls()                               // a table of every loaded profile's
controls 'jitnn-gpu'                     // one profile's, loaded or not
controls 'jitnn', backend: 'reference'   // change one now
controls 'jitnn-gpu', driver: 'opencl'   // or choose before loading it
profile 'jitnn-gpu'
```

`controls()` might show:

| Profile | Control | Value | Choices | Change |
|---|---|---|---|---|
| `jitnn` | `backend` | `cpu` | `cpu`, `reference` | any time |
| `spark` | `progress` | `true` | `true`, `false` | any time |

As with `displaySettings`, `null` puts a control's default back.

Options on `profile` itself, as in `profile 'jitnn-gpu', driver: 'opencl'`, would read better, but that already means something:
in `profile spark: '4.3', matrix: '2.6'`, named arguments are profiles and their versions.

## Two kinds

| Kind | Examples | After the profile has loaded |
|---|---|---|
| **Live** | jitNN's `cpu` or `reference` backend, Spark's progress | changes straight away |
| **At load** | the TornadoVM driver, DJL's platform, which Python | an error, saying to restart the kernel and set it first |

At-load controls pick jars or native libraries, and a JVM can't swap those. jitNN shows why both kinds are needed. Its backend is live, but
`tornado` is only one of the choices once `jitnn-gpu` has loaded a driver, and the driver itself is at-load, as TornadoVM sets itself
up once for each JVM.

A change must never be ignored in silence. An unknown profile, control or choice is an error that lists the known ones.

## Declaring controls

In the profile, in a cell marked `// %% controls`, before any that use them:

```groovy
// %% controls
control 'driver', 'which TornadoVM driver to grab',
        choices: ['metal', 'cuda', 'opencl'],
        variable: 'tornadoDriver', property: 'groovy.jupyter.tornado.driver', env: 'GROOVY_JUPYTER_TORNADO_DRIVER',
        initial: { guessDriver() }

// %%
def driver = control('driver')     // its value
```

A live control says how to read and change it:

```groovy
control 'backend', "what runs jitNN's tensors",
        choices: { usableBackends() },
        get: { JitnnRuntime.backend() }, set: { JitnnRuntime.setBackend(it) },
        note: 'tensors made before stay where they are'
```

| Option | Meaning |
|---|---|
| `choices` | a list, or a closure for a list that can change. Without it, any value |
| `initial` | the default: a value, or a closure to work it out |
| `variable`, `property`, `env` | where else a value can come from |
| `get`, `set` | make the control live. Without `set`, it's at-load |
| `note` | shown when the control changes, for what the change doesn't reach |
| `shown` | how to show the value, if not as it is |

A value comes from the first of these that has one: `controls`, the variable, the system property, the environment variable, `initial`.
So today's variables, properties and environment variables all keep working.

## Rules

* **Ask the library.** `controls()` calls `get` each time. It doesn't remember what was last set, as a cell can call
  `JitnnRuntime.setBackend` itself.
* **Hide secrets.** `sparkRemote` can hold a token (`sc://host;token=...`), and a table's contents are saved in the notebook. That's what
  `shown` is for: `spark-connect` already shows its address without the parameters.
* **Change all or none.** If one of several values isn't valid, none is applied. If `set` throws, the error shows as it is.
* **Changes are code.** A control changed in a cell is in the notebook, so running it again gives the same result. That's why widgets, if they come,
  should show the line of code that does the same.
* **One owner.** A control belongs to the profile that declares it, though another can affect its choices, as `jitnn-gpu` does `jitnn`'s.

## The awkward part: before loading

At-load controls matter most before the profile has loaded, which is when it hasn't run and so hasn't declared anything. That's what the marked
cell is for. `controls 'jitnn-gpu'` can run that cell alone, in a scope that's thrown away, to list the controls and check a choice.

That only works if the cell does nothing but declare. It can't grab, load other profiles, or use the library except inside a closure, and
`choices` or `initial` may need the library to answer. Before loading, `controls` therefore calls neither `get` nor a `choices`
closure, and shows *once loaded* in their place.

The alternative is to describe controls as data, in a comment or a file beside the profile. That's safer to read, but it's a second format
to learn, and defaults such as "CUDA if there's an NVIDIA GPU" need code anyway.

## What doesn't fit

* **`logLevel('org.apache.parquet', 'debug')`** takes a logger's name as well as a level. A `level` control could cover the level for everything,
  but `logLevel` stays.
* **DuckDB's URL** could be made live by reconnecting, but that would drop an in-memory database's tables. It stays at-load.

## Steps

1. **`control` and `controls()`, for at-load controls**, and the seven profiles moved to them. That solves today's problem, and removes the
   repeated lookup code.
2. **Live controls**, for jitNN's backend and Spark's progress.
3. **Later, if asked for:** dropdowns and checkboxes through the `widgets` profile, and controls from a library's own jar in
   `META-INF/groovy`, as with output transforms.

Jars wait until the built-in profiles have used controls for a release. After that the format is hard to change. A library with several live
choices, such as a query engine that can run on the CPU or the GPU, would be a good test of it before then.

## Open questions

1. **The name.** The docs call these *settings*, and there's a `displaySettings`. `profileSettings` would match, but `controls` is shorter,
   and suits things you change as you go. This note uses `controls`.
2. **A released profile never changes**, by the policy in `Profiles`. Do the seven get new versions, or is moving to controls, with
   the same behaviour, a fair exception?
3. **Your own profiles.** `control` should work in them too, but should it be documented in 0.6.0, or once it has settled?
