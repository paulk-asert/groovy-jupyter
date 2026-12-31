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
// Spark Connect 4.3 client, bound to spark: queries run on a Spark Connect server (sc://localhost:15002 unless set)
//
// SPARK_REMOTE is the standard Spark setting for the server's address. Tokens are better kept there, e.g. in the
// kernelspec's env, than in a notebook, which is easily committed or shared; the address is shown without its parameters.
//
// No Spark driver in the kernel, so far fewer JVM flags than the spark profile. For a server, e.g.:
//   docker run -d -p 15002:15002 -e SPARK_NO_DAEMONIZE=1 spark:4.3.0-scala2.13-java25-ubuntu /opt/spark/sbin/start-connect-server.sh
// The server reads files itself, so paths in queries are the server's. spark.ship(SomeClass) uploads
// classes compiled in cells, such as UDFs, when the kernel writes them to disk (groovy.jupyter.classOutputDir).

// %% settings
setting 'remote', "the Spark Connect server's address", variable: 'sparkRemote', property: 'spark.remote', env: 'SPARK_REMOTE',
        initial: 'sc://localhost:15002', shown: { it.replaceFirst(';.*', '') } // no ;token=... in outputs

// %%
if ('wayang' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("spark-connect can't share a session with the wayang profile, which brings Spark 3.5. Restart the kernel to switch")
}
if ('spark' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("spark-connect can't share a session with the spark profile: both bring " +
            'their own org.apache.spark.sql.SparkSession. Restart the kernel to switch')
}
// a session of your own is fine
provides('spark') { yours ->
    def type = yours.getClass()
    while (type != null && type.name != 'org.apache.spark.sql.SparkSession') type = type.superclass
    type != null
}
sparkRemote = setting('remote')
def shown = sparkRemote.replaceFirst(';.*', '') // no ;token=... in outputs
// fail fast: the gRPC client would otherwise retry with exponential backoff for minutes
def server = URI.create(sparkRemote.replaceFirst('^sc://', 'http://'))
try {
    new Socket().withCloseable { it.connect(new InetSocketAddress(server.host, server.port == -1 ? 15002 : server.port), 3000) }
} catch (IOException e) {
    throw new IllegalStateException("""No Spark Connect server at $shown ($e.message). Start one, e.g.
docker run -d -p 15002:15002 -e SPARK_NO_DAEMONIZE=1 spark:4.3.0-scala2.13-java25-ubuntu /opt/spark/sbin/start-connect-server.sh
or name another before loading this profile: profileSettings 'spark-connect', remote: 'sc://host:15002' (or SPARK_REMOTE)""")
}
// Arrow, which decodes results, needs java.nio opened
if (!Object.module.isOpen('java.nio', this.class.module)) {
    throw new IllegalStateException('''Spark Connect needs a JVM flag this kernel wasn't started with. Add these to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
-XX:+IgnoreUnrecognizedVMOptions --add-opens=java.base/java.nio=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow''')
}
if (!System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))) {
    System.err.println 'note: without -Dgroovy.jupyter.classOutputDir in the kernelspec, spark.ship() has no class files to upload'
}
// read by Spark's shaded Netty when its classes load, so it can still be set here
['org.sparkproject.io.netty.tryReflectionSetAccessible', 'io.netty.tryReflectionSetAccessible'].each {
    System.setProperty(it, System.getProperty(it, 'true'))
}

// %%
@Grab('org.apache.spark:spark-connect-client-jvm_2.13:4.3.0')
import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

if (binding.variables.spark == null) {
    spark = SparkSession.builder().remote(sparkRemote).getOrCreate()
}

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

// spark.ship(SomeClass) uploads classes compiled in cells (with their nested and closure classes) to the
// server, so it can run them, e.g. as UDFs; the first call also uploads Groovy's runtime
boolean groovyShipped = false
spark.getClass().metaClass.ship << { Class... classes ->
    def session = delegate
    def dir = System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))
    if (!dir) {
        throw new IllegalStateException('spark.ship() needs the kernel to write cell classes to disk: ' +
                'add -Dgroovy.jupyter.classOutputDir=<dir> to the kernelspec')
    }
    def shipped = []
    if (!groovyShipped) {
        def groovyJar = new File(GroovySystem.protectionDomain.codeSource.location.toURI())
        session.addArtifact(groovyJar.absolutePath)
        groovyShipped = true
        shipped << groovyJar.name
    }
    classes.each { cls ->
        def path = cls.name.replace('.', '/')
        def folder = new File(dir, path).parentFile
        def base = path.substring(path.lastIndexOf('/') + 1)
        def files = folder.listFiles()?.findAll { it.name == "${base}.class" || it.name.startsWith(base + '$') }
        if (!files) {
            throw new IllegalArgumentException("no class files for ${cls.name} in $folder: was it compiled in a cell?")
        }
        def prefix = path.contains('/') ? path.substring(0, path.lastIndexOf('/') + 1) : ''
        files.sort { it.name }.each { file ->
            session.addArtifact(file.absolutePath, prefix + file.name)
            shipped << prefix + file.name
        }
    }
    shipped
}

"Spark ${spark.version()} via Spark Connect at ${sparkRemote.replaceFirst(';.*', '')} as spark; spark.rows 'select ...' shows a table, spark.ship(SomeClass) uploads cell classes"
