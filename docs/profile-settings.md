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

# Profile settings

*A design note for 0.6.0, December 2026. Status: **agreed**. [Steps 1 and 2](#steps) are built. See [Settings](profiles.md#settings) for how to
use it.*

One way for a profile to say what can be set about it, and for a notebook to see and change those settings.

## The problem

Seven built-in profiles have a setting. Before this, each had only a variable of its own:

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

* Not a wrapper around a library's configuration. Spark has `spark.conf()`. A setting is for how a library runs *in the notebook*: where,
  on what, and how much it says.
* Not a user interface. Widgets may come later, on top.
* Not for the kernel's own settings. `displaySettings` stays as it is.

## Using settings

```groovy
profileSettings()                               // a table of every loaded profile's
profileSettings 'jitnn-gpu'                     // one profile's, loaded or not
profileSettings 'jitnn', backend: 'reference'   // change one now
profileSettings 'jitnn-gpu', driver: 'opencl'   // or choose before loading it
profile 'jitnn-gpu'
```

`profileSettings()` might show:

| Profile | Setting | Value | Choices | Change |
|---|---|---|---|---|
| `jitnn` | `backend` | `cpu` | `cpu`, `reference` | any time |
| `spark` | `progress` | `true` | `true`, `false` | any time |

As with `displaySettings`, `null` puts a setting's default back.

Options on `profile` itself, as in `profile 'jitnn-gpu', driver: 'opencl'`, would read better, but that already means something:
in `profile spark: '4.3', matrix: '2.6'`, named arguments are profiles and their versions.

## Two kinds

| Kind | Examples | After the profile has loaded |
|---|---|---|
| **Live** | jitNN's `cpu` or `reference` backend, Spark's progress | changes straight away |
| **At load** | the TornadoVM driver, DJL's platform, which Python | an error, saying to restart the kernel and set it first |

At-load settings pick jars or native libraries, and a JVM can't swap those. jitNN shows why both kinds are needed. Its backend is live, but
`tornado` is only one of the choices once `jitnn-gpu` has loaded a driver, and the driver itself is at-load, as TornadoVM sets itself
up once for each JVM.

Asking a loaded profile for the value it already has is fine, so that a notebook can be run again from the top.

A change must never be ignored in silence. An unknown profile, setting or choice is an error that lists the known ones.

## Declaring settings

In the profile, in a cell marked `// %% settings`. These run before the profile's other cells, each in a scope of its own, so all they can do is
declare settings, and methods to work them out:

```groovy
// %% settings
setting 'driver', 'which TornadoVM driver to grab',
        choices: ['metal', 'cuda', 'opencl'],
        variable: 'tornadoDriver', property: 'groovy.jupyter.tornado.driver', env: 'GROOVY_JUPYTER_TORNADO_DRIVER',
        initial: { guessDriver() }

// %%
def driver = setting('driver')     // its value
```

A live setting says so, with `live: true`. How to read and change it comes in a later cell, as it takes the library, which
the settings cell runs too early to have:

```groovy
// %% settings
setting 'backend', "what runs jitNN's operators", choices: ['tornado', 'cpu', 'reference'], initial: 'cpu', live: true

// %%
@Grab('ai.beestream:jitnn-nn:0.3.0')
import ai.beestream.jitnn.*

setting 'backend', choices: { usableBackends() },
        get: { JitnnRuntime.backend() }, set: { JitnnRuntime.setBackend(Backend.valueOf(it.toUpperCase())) }
```

That second part also sets the value it starts with, so the profile needn't.

| Option | Meaning |
|---|---|
| `choices` | a list, or in the second part, a closure for a list that can change. Without it, any value |
| `initial` | the default: a value, or a closure to work it out |
| `variable`, `property`, `env` | where else a value can come from |
| `live` | `true` if it can change at any time. Without it, it's at-load |
| `get`, `set` | how to read and change a live setting, in the second part |
| `note` | shown when the setting changes, for what the change doesn't reach |
| `shown` | how to show the value, if not as it is |

A value comes from the first of these that has one: `profileSettings`, the variable, the system property, the environment variable, `initial`.
So today's variables, properties and environment variables all keep working.

## Rules

* **Ask the library.** `profileSettings()` calls `get` each time. It doesn't remember what was last set, as a cell can call
  `JitnnRuntime.setBackend` itself.
* **Hide secrets.** `sparkRemote` can hold a token (`sc://host;token=...`), and a table's contents are saved in the notebook. That's what
  `shown` is for: `spark-connect` already shows its address without the parameters.
* **Change all or none.** If one of several values isn't valid, none is applied. If `set` throws, the error shows as it is.
* **Changes are code.** A setting changed in a cell is in the notebook, so running it again gives the same result. That's why widgets, if they come,
  should show the line of code that does the same.
* **One owner.** A setting belongs to the profile that declares it, though another can affect its choices, as `jitnn-gpu` does `jitnn`'s.

## The awkward part: before loading

At-load settings matter most before the profile has loaded, which is when it hasn't run and so hasn't declared anything. That's what the marked
cell is for. `profileSettings 'jitnn-gpu'` runs that cell alone, in a scope that's thrown away, to list the settings and check a choice.

That only works if the cell does nothing but declare. It can't grab, load other profiles, or use the library, which is why a live setting has
two parts. Before loading, `profileSettings` shows the choices as declared, and *known once loaded* for a default whose `initial` closure
fails. The library may turn out to allow fewer, so a value is checked again as the profile loads.

The alternative is to describe settings as data, in a comment or a file beside the profile. That's safer to read, but it's a second format
to learn, and defaults such as "CUDA if there's an NVIDIA GPU" need code anyway.

## What doesn't fit

* **`logLevel('org.apache.parquet', 'debug')`** takes a logger's name as well as a level. A `level` setting could cover the level for everything,
  but `logLevel` stays.
* **DuckDB's URL** could be made live by reconnecting, but that would drop an in-memory database's tables. It stays at-load.

## Steps

1. **Built: `setting` and `profileSettings()`, for at-load settings**, and the seven profiles moved to them.
2. **Built: live settings**, for jitNN's backend and Spark's progress.
3. **Later, if asked for:** dropdowns and checkboxes through the `widgets` profile, and settings from a library's own jar in
   `META-INF/groovy`, as with output transforms.

Jars wait until the built-in profiles have used settings for a release. After that the format is hard to change. A library with several live
choices, such as a query engine that can run on the CPU or the GPU, would be a good test of it before then.

## Decided

1. **The name is `profileSettings`.** It matches `displaySettings`, and the docs already call these *settings*. In a profile, one is declared
   with `setting`.
2. **The seven profiles change in place.** A released profile normally never changes, by the policy in `Profiles`. But their behaviour stays the
   same, and there are few users yet, if any, so new versions would only add clutter.
3. **Declaring settings in your own profiles isn't documented in 0.6.0.** It will work, as every profile is loaded the same way, but `setting` and its
   options may change until the built-in profiles have tried them out. Using `profileSettings` in a notebook is documented from the start.
