/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
// EXPERIMENTAL: %%python cells and python(...), run by your own Python (3.9+, with its packages) inside the kernel
//
//   %%python -i rows -o total
//   import pandas as pd
//   df = pd.DataFrame(rows)
//   total = df['price'].sum()
//
// -i passes Groovy variables in and -o brings Python ones back; python('code', rows: rows) and
// fromPython('expression') do the same from a Groovy cell. Values are copied, as JSON, so they're
// numbers, strings, booleans, lists and maps: a list of maps for a pandas DataFrame.
//
// The Python, unless it's set, is the active virtual environment's (VIRTUAL_ENV), else python3
// on the PATH. It's loaded once per session. It needs its shared library, which most have.
//
// The work is done by almond's scalapy support (https://github.com/almond-sh/almond-scalapy), whose
// version is this profile's, and ScalaPy. The classes used are almond's own, not a public API, and
// Python shares the kernel's process: a crash in a native package ends the session.
//
// With Spark, load this profile first: Spark's version of JNA is too old for a Mac with Apple Silicon.

// %% settings
setting 'command', 'the Python to run: a path, or a name on the PATH', variable: 'pythonCommand', env: 'GROOVY_JUPYTER_PYTHON', initial: {
    def windows = System.getProperty('os.name').startsWith('Windows')
    def active = System.getenv('VIRTUAL_ENV')
    active ? new File(active, windows ? 'Scripts/python.exe' : 'bin/python').path : windows ? 'python' : 'python3'
}

// %%
provides 'python', 'fromPython'

// %%
/** Turns a %%python cell into the Groovy that runs it (see GroovyEvaluator.rewriteCells). */
class PythonCell {

    static List<String> rewrite(String source) {
        def cell = source =~ /(?s)^\s*%%python(?:[ \t]+([^\r\n]*))?[ \t]*(?:\r?\n(.*))?$/
        if (!cell.matches()) {
            return [source]
        }
        def names = [i: [], o: []]
        def option = null
        (cell.group(1) ?: '').split(/[\s,]+/).findAll().each { word ->
            if (word in ['-i', '-o']) {
                option = word[1]
            } else if (option && word ==~ /[A-Za-z_]\w*/) {
                names[option] << word
            } else {
                throw new IllegalArgumentException("%%python doesn't understand '$word': use %%python -i input, ... -o output, ...")
            }
        }
        // by the class, not python(...), as a notebook can have a variable called python
        def inputs = names.i.collect { "$it: $it" }.join(', ') ?: ':'
        def outputs = names.o.collect { "; $it = PythonSession.value('$it')" }.join('')
        // one line, so that a missing input is reported against the %%python line
        ["PythonSession.run(${(cell.group(2) ?: '').inspect()}, [$inputs])$outputs; HIDDEN".toString()]
    }
}

/** A Python error, with Python's traceback as its message. */
class PythonException extends RuntimeException {
    PythonException(String traceback) { super(traceback) }

    @Override
    synchronized Throwable fillInStackTrace() { this } // the Java frames say nothing about the Python code
}

// %%
import java.util.concurrent.TimeUnit

/** Asks a Python where it and its shared library are. Private: not for later cells. */
private List<String> describePython(String command) {
    def script = '''
import os, sys, sysconfig
get = lambda name: sysconfig.get_config_var(name) or ""
if os.name == "nt":
    files = [os.path.join(sys.base_prefix, "python%d%d.dll" % sys.version_info[:2])]
else:
    dirs = [get("PYTHONFRAMEWORKPREFIX"), get("LIBDIR"), os.path.join(get("LIBDIR"), get("MULTIARCH")), os.path.join(sys.base_prefix, "lib")]
    files = [os.path.join(d, get(lib)) for lib in ("INSTSONAME", "LDLIBRARY") for d in dirs if d and get(lib)]
    files.append(os.path.join(sys.base_prefix, os.path.basename(get("LDLIBRARY")))) # a macOS framework that has been moved, as Apple's has
found = [f for f in files if os.path.isfile(f) and not f.endswith(".a")]
print("groovy-jupyter")
print(sys.executable)
print("%d.%d" % sys.version_info[:2])
print(found[0] if found else "")
'''
    def advice = "Name one before loading this profile, with profileSettings 'python', command: '/path/to/python', or GROOVY_JUPYTER_PYTHON in the kernelspec's env."
    def output = new StringBuffer()
    def process
    try {
        process = [command, '-'].execute()
    } catch (IOException e) {
        throw new IllegalStateException("can't run Python as '$command'. $advice", e)
    }
    def readers = [process.consumeProcessOutputStream(output), process.consumeProcessErrorStream(output)]
    try {
        // not as an argument: Windows would lose its double quotes
        process.outputStream.withStream { it << script }
    } catch (IOException ignored) {
        // it ended without reading the script: what it said instead is reported below
    }
    if (!process.waitFor(60, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        throw new IllegalStateException("'$command' didn't answer within a minute. $advice")
    }
    readers*.join()
    def lines = output.readLines()*.trim()
    int start = lines.indexOf('groovy-jupyter')
    if (process.exitValue() != 0 || start < 0) {
        throw new IllegalStateException("'$command' isn't a working Python 3: ${output.toString().trim()}\n$advice")
    }
    def (executable, version, library) = lines.drop(start + 1) + ['', '', '']
    if ((version - '3.') as int < 9) {
        throw new IllegalStateException("$executable is Python $version, and this profile needs 3.9 or later. $advice")
    }
    if (!library) {
        throw new IllegalStateException("$executable has no shared library (libpython), which running it inside the kernel needs. " +
                "On Debian or Ubuntu, install libpython$version; pyenv builds it with PYTHON_CONFIGURE_OPTS=--enable-shared. $advice")
    }
    [executable, version, library]
}

def (executable, version, library) = describePython(setting('command'))
// what ScalaPy reads when it loads Python
System.setProperty('scalapy.python.library', library)
System.setProperty('scalapy.python.programname', executable)
if (!System.getProperty('jna.encoding')) {
    System.setProperty('jna.encoding', 'UTF-8') // what Python takes its code in, where JNA would use the system's, e.g. Cp1252 on Windows
}
pythonCommand = executable

// %%
// Spark 3.5, and so Wayang, are for an earlier Scala
def older = profiles().any { it.profile == 'wayang' && it.loaded || it.profile == 'spark' && it.loaded.startsWith('3.5.') }
def scala = older ? '2.12' : '2.13'
// first, so that they win over the older ones the others ask for: Spark loaded afterwards has to share them
groovy.grape.Grape.grab([classLoader: this.class.classLoader],
        [group: 'org.scala-lang', module: 'scala-library', version: older ? '2.12.18' : '2.13.18'],
        [group: 'net.java.dev.jna', module: 'jna', version: '5.19.1'],
        [group: 'sh.almond', module: "ammonite-scalapy_$scala".toString(), version: '0.16.0'],
        [group: 'me.shadaj', module: "scalapy-core_$scala".toString(), version: '0.5.2'])

// %%
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.temporal.TemporalAccessor
import java.util.concurrent.atomic.AtomicBoolean
import org.apache.groovy.ginq.provider.collection.runtime.NamedRecord
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.DisplayData

/** Shows what Python prints and displays in the running cell. */
class PythonOutput implements almond.scalapy.PythonCells.Host {
    void stdout(String text) {
        System.out.print(text)
        System.out.flush()
    }

    void stderr(String text) {
        System.err.print(text)
        System.err.flush()
    }

    void display(almond.scalapy.PythonCells.DisplayData shown) {
        def data = new DisplayData()
        def json = shown.jsonMimes()
        def each = shown.data().iterator()
        while (each.hasNext()) {
            def content = each.next()
            data.putData(content._1(), json.contains(content._1()) ? new JsonSlurper().parseText(content._2()) : content._2())
        }
        BaseKernel.notebookKernel().display(data)
    }

    Throwable error(almond.scalapy.PythonCells.RunResult.Error failure) {
        new PythonException(failure.traceback().mkString('\n'))
    }

    boolean inlineFigures() { true }
}

/** The session's Python. */
class PythonSession {

    // converts values to JSON for Groovy, in a module of its own to stay out of the notebook's names
    private static final String CONVERT = '''
import json, math, sys, traceback

def plain(value):
    if value is None or isinstance(value, (bool, int, str)):
        return value
    if isinstance(value, float):
        return float(value) if math.isfinite(value) else None
    if isinstance(value, dict):
        return {str(plain(k)): plain(v) for k, v in value.items()}
    if isinstance(value, (list, tuple, set, frozenset, range)):
        return [plain(v) for v in value]
    pandas = sys.modules.get("pandas")
    if pandas is not None:
        if isinstance(value, pandas.DataFrame):
            return [plain(row) for row in value.to_dict("records")]
        if isinstance(value, (pandas.Series, pandas.Index)):
            return [plain(v) for v in value.tolist()]
        if value is pandas.NaT or value is pandas.NA:
            return None
    if hasattr(value, "tolist"): # numpy's arrays and numbers
        return plain(value.tolist())
    if hasattr(value, "isoformat"):
        return value.isoformat()
    raise TypeError("can't pass a value of type " + type(value).__name__ + " to Groovy: convert it to numbers, strings, lists or dicts first")

def evaluate(expression, names):
    try:
        return "=" + json.dumps(plain(eval(expression, names)))
    except BaseException as e:
        tb = e.__traceback__.tb_next if e.__traceback__ else None
        return "!" + "".join(traceback.format_exception(type(e), e, tb)).rstrip()
'''

    static final python = me.shadaj.scalapy.interpreter.CPythonInterpreter$.MODULE$
    static final cells = almond.scalapy.PythonCells$.MODULE$

    static void start() {
        cells.init(new PythonOutput(), false)
        set('__groovy', CONVERT)
        python.execManyLines('''def __groovy_load(source):
    import sys, types
    module = types.ModuleType("groovy_jupyter")
    exec(compile(source, "groovy_jupyter.py", "exec"), module.__dict__)
    sys.modules["groovy_jupyter"] = module
__groovy_load(__groovy)
del __groovy_load, __groovy
''')
    }

    static void run(String code, Map<String, Object> inputs) {
        inputs.each { name, value ->
            if (!(name ==~ /[A-Za-z_]\w*/)) {
                throw new IllegalArgumentException("'$name' isn't a name Python can use")
            }
            set(name, JsonOutput.toJson(plain(value)))
            python.execManyLines("$name = __import__('json').loads($name)".toString())
        }
        // Python can't see that the cell was interrupted, so tell it
        def cell = Thread.currentThread()
        def running = new AtomicBoolean(true)
        Thread.startDaemon('python-interrupt') {
            while (running.get()) {
                if (cell.isInterrupted()) {
                    cells.interrupt()
                    break
                }
                Thread.sleep(50)
            }
        }
        try {
            cells.runCell(code)
        } finally {
            running.set(false)
            if (Thread.interrupted()) {
                throw new InterruptedException("Execution interrupted.")
            }
        }
    }

    static Object value(String expression) {
        set('__groovy', expression)
        String answer = python.load("__import__('groovy_jupyter').evaluate(__groovy, globals())").stringified
        python.execManyLines('del __groovy')
        if (answer.startsWith('!')) {
            throw new PythonException(answer.substring(1))
        }
        new JsonSlurper().parseText(answer.substring(1))
    }

    private static void set(String name, String text) {
        python.set(name, python.valueFromString(text, true))
    }

    /** The value as something JSON has: GINQ results as maps, dates as text, NaN as null. */
    static Object plain(value) {
        if (value instanceof NamedRecord) {
            return value.nameList.collectEntries { [it, plain(value[it])] }
        }
        if (value instanceof Map) {
            return value.collectEntries { k, v -> [k.toString(), plain(v)] }
        }
        if (value instanceof Double || value instanceof Float) {
            return Double.isFinite(value as double) ? value : null
        }
        if (value instanceof CharSequence || value instanceof TemporalAccessor) {
            return value.toString()
        }
        if (value instanceof Iterable || value instanceof Iterator || value?.class?.array) {
            return value.collect { plain(it) }
        }
        if (value?.class?.name?.startsWith('org.apache.groovy.ginq.')) {
            return value.toList().collect { plain(it) }
        }
        value
    }
}

// %%
import groovyx.jupyter.GroovyEvaluator

/** Runs Python code, after setting Python variables of the names given: python('print(n)', n: 3). */
def python(Map inputs = [:], String code) {
    PythonSession.run(code, inputs)
    HIDDEN
}

/** The value of a Python expression, copied to Groovy: fromPython('df') is a list of maps. */
def fromPython(String expression) { PythonSession.value(expression) }

try {
    PythonSession.start()
} catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError e) {
    if (!com.sun.jna.Platform.protectionDomain.codeSource?.location?.path?.contains('jna-5.19.1')) {
        throw new IllegalStateException("couldn't load Python, as this session already has another version of JNA, which something loaded " +
                "earlier brought. Restart the kernel and load profile 'python' first.", e)
    }
    throw new IllegalStateException("couldn't load $pythonCommand's shared library, ${System.getProperty('scalapy.python.library')}: is it for " +
            "this kernel's processor, ${System.getProperty('os.arch')}? Restart the kernel before trying another Python.", e)
}
GroovyEvaluator.current().rewriteCells { PythonCell.rewrite(it) }
"$pythonCommand: start a cell with %%python (-i and -o pass variables in and out), or call python(...) and fromPython(...). Experimental."
