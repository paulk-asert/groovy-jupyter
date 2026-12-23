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

# Multiple kernels

You can install the kernel more than once: for Groovy 6 and Groovy 7, for different JDKs, or to try a new release beside the one you
use. Each needs a name of its own, and Jupyter lets you choose one for each notebook.

A kernel brings its own Groovy. Whatever `groovy` you've installed, or switched to with SDKMAN!, makes no difference to it.

## Groovy 6 and Groovy 7

Groovy 7 is in alpha, so its kernel is a preview. It adds completion and tooltips from Groovy's own language server, and the
[`groovy-fx`](profiles.md#javafx) profile.

From 0.5.0, each [release](https://github.com/paulk-asert/groovy-jupyter/releases/latest) has a zip for it. Unzip it, then:

```
jupyter kernelspec install groovy-jupyter-kernelspec-groovy7-<version> --user --name groovy7
```

For 0.4.0, [build it from source](building.md#for-groovy-7).

## Switching between kernels

* **JupyterLab and Notebook:** click the kernel's name at the top right of the notebook, or choose **Kernel**, **Change Kernel...**.
* **VS Code:** click the kernel's name at the top right.
* **Command line:** `jupyter console --kernel groovy7`, or, to run a notebook once with another kernel,
  `jupyter nbconvert --to notebook --execute --ExecutePreprocessor.kernel_name=groovy7 my.ipynb`.

The new kernel starts afresh, without the old one's variables or grabbed libraries, so run the notebook's cells again.

A notebook remembers its kernel's name once you've saved it. If you share it with someone who has no kernel of that name, their
Jupyter asks for another, or, in JupyterLab, uses their Groovy kernel without asking if they have just one. So keep the name `groovy`
for the kernel that most of your notebooks should open with, and have a notebook that needs Groovy 7 say so at the top.

## One kernel for each JDK

[Some libraries need a newer JDK](installing.md#choosing-a-jdk), and some don't work on the newest.

### From 0.5.0

The kernel can install itself, for the JDK you run it with. In the folder where you unzipped the release:

```
/path/to/jdk17/bin/java -cp "groovy-jupyter-kernelspec-<version>/lib/*" groovyx.jupyter.GroovyKernelLauncher --install --name groovy17 --display-name "Groovy (JDK 17)"
```

Do the same with another JDK's `java` and another name. The kernel gets its own copy of the jars, so the unzipped folder can go
afterwards. The options are:

| Option | What it does | Without it |
|---|---|---|
| `--name` | what Jupyter and notebooks call the kernel | `groovy` |
| `--display-name` | what the kernel picker shows | `Groovy` and its version |
| `--java` | the `java` that runs the kernel | the one running the command |
| `--java-opt` | a [JVM flag](jvm-flags.md), such as `--java-opt=-Xmx8g`; repeat it for more | the usual two flags |
| `--force` | replaces a kernel of the same name, along with any changes to its `kernel.json` | it stops instead |

### With 0.4.0

Install the zip once for each JDK, each with its own `--name`. Then, in each `kernel.json` (`jupyter kernelspec list` shows where they
are), set the first entry of `argv` to the full path of that JDK's `java`, and give `display_name` a value of its own.

## With SDKMAN! or JBang

Both can fetch the JDKs, and say where they are. With [SDKMAN!](https://sdkman.io/), use a version from `sdk list java`:

```
sdk install java 25.0.3-tem
"$(sdk home java 25.0.3-tem)/bin/java" -cp "groovy-jupyter-kernelspec-<version>/lib/*" groovyx.jupyter.GroovyKernelLauncher --install --name groovy25
```

With [JBang](https://www.jbang.dev/):

```
jbang jdk install 25
"$(jbang jdk home 25)/bin/java" -cp "groovy-jupyter-kernelspec-<version>/lib/*" groovyx.jupyter.GroovyKernelLauncher --install --name groovy25
```

Either way the kernel stays on that exact JDK, so if you uninstall it, install the kernel again with another. To have a kernel follow
SDKMAN!'s default JDK instead, add `--java "$HOME/.sdkman/candidates/java/current/bin/java"`.

A kernel installed with `jupyter kernelspec install` uses the first `java` on the PATH where Jupyter starts. So `sdk use java 25.0.3-tem`
before `jupyter lab` in the same terminal changes the JDK of that one, but not of a kernel that names its JDK.

## Seeing and removing them

`jupyter kernelspec list` shows the kernels you have, and `jupyter kernelspec remove groovy17` removes one.
