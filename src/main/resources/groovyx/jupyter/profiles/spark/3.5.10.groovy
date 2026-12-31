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
// Apache Spark 3.5 driver inside the kernel (local[*]), bound to spark, for sharing a session with the wayang profile; needs Spark's JVM flags
//
// It checks the JVM before downloading Spark (~300 MB, cached afterwards).
// Spark's launcher gives a driver these flags (org.apache.spark.launcher.JavaModuleOptions);
// an in-kernel driver needs them in the kernelspec's argv.
//
// Wayang has no build for Spark 4, so with this one they use the same Spark: profile 'spark:3.5', 'wayang', 'iceberg'
//
// Interrupting a cell cancels the Spark jobs it started. A cell whose jobs take a while shows how many of their tasks
// are done: for none of that, profileSettings 'spark', progress: false.
//
// For Spark's own web UI, with its query plans and timings: profileSettings 'spark', ui: true, before loading this.

// %% settings
setting 'progress', "show how far a cell's Spark jobs are", choices: [true, false], variable: 'sparkProgress', initial: true, live: true
setting 'ui', "run Spark's own web UI, for this machine only", choices: [true, false], variable: 'sparkUi', initial: false

// %%
if ('spark-connect' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("spark can't share a session with the spark-connect profile: both bring " +
            'their own org.apache.spark.sql.SparkSession. Restart the kernel to switch')
}
if (profiles().any { it.profile == 'python' && it.loaded } && !profiles().any { it.profile == 'wayang' && it.loaded }) {
    throw new IllegalStateException("Spark 3.5 needs an earlier Scala than python loaded. Restart the kernel, then: profile 'spark:3.5', 'python'")
}
// a session of your own is fine
provides('spark') { yours ->
    def type = yours.getClass()
    while (type != null && type.name != 'org.apache.spark.sql.SparkSession') type = type.superclass
    type != null
}
def opens = [
        'java.base'         : ['java.lang', 'java.lang.invoke', 'java.lang.reflect', 'java.io', 'java.net', 'java.nio',
                               'java.util', 'java.util.concurrent', 'java.util.concurrent.atomic', 'jdk.internal.ref',
                               'sun.nio.ch', 'sun.nio.cs', 'sun.security.action', 'sun.util.calendar'],
        'java.security.jgss': ['sun.security.krb5']]
def missing = opens.collectMany { module, packages ->
    def m = ModuleLayer.boot().findModule(module).orElse(null)
    // packages a JDK has dropped (sun.security.action in 25) need no flag
    packages.findAll { m != null && it in m.packages && !m.isOpen(it, this.class.module) }
            .collect { "--add-opens=$module/$it=ALL-UNNAMED" }
}
if (missing) {
    throw new IllegalStateException("""Spark needs JVM flags this kernel wasn't started with. Add these to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
-XX:+IgnoreUnrecognizedVMOptions ${missing.join(' ')}
--sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED""")
}
if (Runtime.version().feature() > 17) {
    System.err.println "note: Spark 3.5 officially supports JDK 17, and this kernel runs JDK ${Runtime.version().feature()}"
}
if ('iceberg' in profiles().findAll { it.loaded }*.profile) {
    System.err.println "note: Spark can't see Iceberg's tables unless it loads first. Restart the kernel, then: profile 'spark:3.5', 'iceberg'"
}
// read by Spark's shaded Netty when its classes load, so it can still be set here
System.setProperty('org.sparkproject.io.netty.tryReflectionSetAccessible',
        System.getProperty('org.sparkproject.io.netty.tryReflectionSetAccessible', 'true'))
System.setProperty('io.netty.tryReflectionSetAccessible',
        System.getProperty('io.netty.tryReflectionSetAccessible', 'true'))

// %%
profile 'slf4j-fallback:1.0.0'

// %%
Slf4jLogging.set('org.apache.hadoop.util.NativeCodeLoader', 'error') // it has no native code for most machines, nor needs it
def solo = { String group, String version, String... modules ->
    modules.collect { [group: group, module: it, version: version, transitive: false] }
}
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *(
        // later than the ones Spark 3.5 asks for, so that the datafusion and python profiles can share them; Spark 3.5's Hadoop doesn't
        // work on JDK 24 or later
        solo('com.fasterxml.jackson.core', '2.21.10', 'jackson-core', 'jackson-databind') +
        solo('com.fasterxml.jackson.core', '2.21', 'jackson-annotations') +
        solo('com.fasterxml.jackson.datatype', '2.21.10', 'jackson-datatype-jsr310') +
        solo('com.fasterxml.jackson.module', '2.21.10', 'jackson-module-scala_2.12') +
        solo('org.apache.arrow', '19.0.0', 'arrow-vector', 'arrow-format', 'arrow-memory-core', 'arrow-memory-unsafe') +
        solo('com.google.flatbuffers', '25.2.10', 'flatbuffers-java') +
        solo('net.java.dev.jna', '5.19.1', 'jna') +
        solo('org.apache.hadoop', '3.4.3', 'hadoop-client-api', 'hadoop-client-runtime') as Map[]))
// The kernel has a logging backend already, and RocksDB, 60 MB of it, is for streaming queries
def unwanted = ['org.slf4j:slf4j-api', 'org.slf4j:slf4j-log4j12', 'org.slf4j:slf4j-reload4j', 'org.slf4j:jul-to-slf4j', 'org.slf4j:jcl-over-slf4j',
                'org.apache.logging.log4j:log4j-slf4j-impl', 'org.apache.logging.log4j:log4j-slf4j2-impl', 'org.rocksdb:rocksdbjni', 'net.java.dev.jna:jna',
                'org.apache.hadoop:hadoop-client-api', 'org.apache.hadoop:hadoop-client-runtime',
                'com.fasterxml.jackson.core:jackson-core', 'com.fasterxml.jackson.core:jackson-databind', 'com.fasterxml.jackson.core:jackson-annotations',
                'com.fasterxml.jackson.datatype:jackson-datatype-jsr310', 'com.fasterxml.jackson.module:jackson-module-scala_2.12',
                'org.apache.arrow:arrow-vector', 'org.apache.arrow:arrow-format', 'org.apache.arrow:arrow-memory-core', 'org.apache.arrow:arrow-memory-netty',
                'com.google.flatbuffers:flatbuffers-java']
groovy.grape.Grape.grab([classLoader: this.class.classLoader,
                         excludes: unwanted.collect { def (group, module) = it.split(':'); [group: group, module: module] }],
        [group: 'org.apache.spark', module: 'spark-core_2.12', version: '3.5.10'],
        [group: 'org.apache.spark', module: 'spark-sql_2.12', version: '3.5.10'])

// %%
import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

/** Spark's web UI has no login, and listens to the whole network unless this is in the environment. This keeps it to this machine. */
class LocalUiConf extends org.apache.spark.SparkConf {
    String getenv(String name) {
        System.getenv(name) ?: name == 'SPARK_LOCAL_IP' ? '127.0.0.1' : null
    }

    LocalUiConf clone() { // Spark uses a copy
        def copy = new LocalUiConf()
        getAll().each { copy.set(it._1(), it._2()) }
        copy
    }
}

def showUi = setting('ui')
if (binding.variables.spark == null) {
    def options = ['spark.app.name': 'groovy-jupyter', 'spark.master': 'local[*]', 'spark.ui.enabled': showUi.toString(), 'spark.log.level': 'WARN']
    if (!System.getenv('SPARK_LOCAL_IP')) {
        // no other machine takes part, so none needs to reach the driver
        options += ['spark.driver.host': '127.0.0.1', 'spark.driver.bindAddress': '127.0.0.1']
    }
    // cell classes on disk (groovy.jupyter.classOutputDir) are what executors on a cluster load
    def classDir = System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))
    if (classDir) {
        options['spark.repl.class.outputDir'] = classDir
    }
    if (showUi) {
        // the session uses the context that's there
        def conf = new LocalUiConf()
        options.each { name, value -> conf.set(name, value) }
        org.apache.spark.SparkContext.getOrCreate(conf)
    }
    def builder = SparkSession.builder()
    options.each { name, value -> builder.config(name, value) }
    spark = builder.getOrCreate()
}
def uiUrl = showUi && spark.sparkContext().uiWebUrl().isDefined() ? spark.sparkContext().uiWebUrl().get() : null
if (showUi && !uiUrl) {
    System.err.println "note: your own Spark session has no web UI. For one, give its builder .config('spark.ui.enabled', 'true')"
}

/** Ties Spark's jobs to the cell that starts them, by a tag: to show their progress, and to cancel them if it's interrupted. */
class SparkCells extends org.apache.spark.scheduler.SparkListener implements groovyx.jupyter.CellListener {
    private boolean showing
    private final Map<Integer, List<Integer>> jobs = [:] // by id: how many tasks it has, and has done
    private final Map<Integer, Integer> stages = [:] // the job of each stage
    private org.apache.spark.SparkContext heard
    private volatile org.apache.spark.SparkContext context
    private volatile String tag
    private volatile boolean stopped
    private final Set<String> interruptedTags = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private groovyx.jupyter.TaskProgress progress

    synchronized boolean isShowing() { showing }

    /** From the next job on, even in the cell that's running. */
    void setShowing(boolean showing) {
        def before
        synchronized (this) {
            if (showing == this.showing) return
            this.showing = showing
            if (tag == null) return
            before = progress
            progress = showing ? new groovyx.jupyter.TaskProgress('Spark') : null
        }
        before?.finish(false)
    }

    void started() {
        // asked of Spark each time: a cell may have stopped it and started it afresh, or called the session something else
        def session = SparkSession.getDefaultSession()
        context = session.isDefined() && !session.get().sparkContext().isStopped() ? session.get().sparkContext() : null
        if (context == null) return
        stopped = false
        tag = 'groovy-cell-' + UUID.randomUUID()
        context.addJobTag(tag)
        synchronized (this) {
            progress = showing ? new groovyx.jupyter.TaskProgress('Spark') : null
        }
        if (!context.is(heard)) {
            context.addSparkListener(this)
            heard = context
        }
    }

    void interrupted() {
        stopped = true
        if (context == null || context.isStopped()) return
        interruptedTags << tag // first, so that a job is either running now or seen by onJobStart
        context.cancelJobsWithTag(tag)
    }

    void finished() {
        if (context == null) return
        context.removeJobTag(tag)
        progress?.finish(stopped)
        synchronized (this) {
            tag = null
            jobs.clear()
            stages.clear()
        }
    }

    synchronized void onJobStart(org.apache.spark.scheduler.SparkListenerJobStart start) {
        def tags = start.properties()?.getProperty('spark.job.tags')?.tokenize(',') ?: []
        // Spark plans a query on threads of its own, which can submit a job after the cell has gone
        if (tags.any { it in interruptedTags }) heard.cancelJob(start.jobId(), 'the cell was interrupted')
        if (progress == null || !(tag in tags)) return
        int tasks = 0
        for (def infos = start.stageInfos().iterator(); infos.hasNext();) {
            def info = infos.next()
            tasks += info.numTasks()
            stages[info.stageId()] = start.jobId()
        }
        jobs[start.jobId()] = [tasks, 0]
        progress.begin(tasks)
    }

    synchronized void onTaskEnd(org.apache.spark.scheduler.SparkListenerTaskEnd end) {
        def job = jobs[stages[end.stageId()]]
        if (job && end.taskInfo().successful() && job[1] < job[0]) {
            job[1]++
            progress.done()
        }
    }

    synchronized void onJobEnd(org.apache.spark.scheduler.SparkListenerJobEnd end) {
        def job = jobs.remove(end.jobId())
        // stages whose results Spark still has are skipped; a job that was stopped keeps its count
        if (job) progress.end(end.jobResult() instanceof org.apache.spark.scheduler.JobSucceeded$ ? job[0] - job[1] : 0)
    }
}

def sparkCells = new SparkCells()
setting 'progress', get: { sparkCells.isShowing() }, set: { sparkCells.setShowing(it) }
groovyx.jupyter.GroovyEvaluator.current().addCellListener(sparkCells)

// spark.rows 'select ...' runs a query and shows its first 100 rows as a table, and spark.rows(query, n) the first n. Statements
// with no result show nothing. spark.rows(df) does the same for a DataFrame, such as Spark's own spark.sql gives
def rowsOf = { Dataset<Row> df, int limit, String note ->
    def columns = df.columns() as List
    if (!columns) {
        return null
    }
    def rows = df.limit(limit + 1).collectAsList()
    if (rows.size() > limit) {
        println note
    }
    rows.take(limit).collect { row -> columns.withIndex().collectEntries { name, i -> [name, row.get(i)] } }
}
spark.getClass().metaClass.with {
    rows << { CharSequence query -> rowsOf(delegate.sql(query.toString()), 100, 'first 100 rows: spark.rows(query, n) shows n') }
    rows << { CharSequence query, int limit -> rowsOf(delegate.sql(query.toString()), limit, "first $limit rows") }
    rows << { Dataset<Row> df -> rowsOf(df, 100, 'first 100 rows: spark.rows(df, n) shows n') }
    rows << { Dataset<Row> df, int limit -> rowsOf(df, limit, "first $limit rows") }
}

// Spark names these as Scala does, with no get, so Groovy doesn't see properties: spark.version failed, and spark.conf gave a
// private field's null. spark.version() and spark.conf() work as before
spark.getClass().metaClass.with {
    getVersion = { -> delegate.version() }
    getConf = { -> delegate.conf() }
}

// A DataFrame shows its columns, but not its rows, as finding those could take a while
org.dflib.jjava.jupyter.kernel.BaseKernel.notebookKernel().renderer.createRegistration(Dataset).preferring('text/html').register { df, context ->
    context.outputContainer.putText(df.toString())
    def fields
    try {
        fields = df.schema().fields()
    } catch (Exception ignored) {
        return // a query with a mistake in it, which the text describes
    }
    if (!fields) return // from a statement with no result, such as creating a view
    def table = groovyx.jupyter.GroovyDisplays.tableHtml(['column', 'type'], fields.length) { row, column ->
        column ? fields[row].dataType().simpleString() : fields[row].name()
    }
    // rows can't be taken from a stream
    context.outputContainer.putHTML(df.isStreaming() ? table : table + '<p>To see its rows: <code>spark.rows(df)</code></p>')
}

"Spark ${spark.version()} (local[*], ${Runtime.runtime.availableProcessors()} cores) as spark; spark.rows 'select ...' shows a table${uiUrl ? ". Spark's web UI: $uiUrl" : ''}"
