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
// Spark Connect 4.3 client, bound to spark: queries run on a Spark Connect server (sparkRemote, SPARK_REMOTE or sc://localhost:15002)
//
// The server's address: a sparkRemote variable set before loading this profile, else the spark.remote
// system property, else SPARK_REMOTE (the standard Spark setting, e.g. in the kernelspec's env), else
// sc://localhost:15002. It's read once, when the profile loads. Tokens are better kept in SPARK_REMOTE
// than in a notebook, which is easily committed or shared; the address is shown without its parameters.
//
// No Spark driver in the kernel, so far fewer JVM flags than the spark profile. For a server, e.g.:
//   docker run -d -p 15002:15002 -e SPARK_NO_DAEMONIZE=1 spark:4.3.0-scala2.13-java25-ubuntu /opt/spark/sbin/start-connect-server.sh
// The server reads files itself, so paths in queries are the server's. ship(SomeClass) uploads
// classes compiled in cells, such as UDFs, when the kernel writes them to disk (groovy.jupyter.classOutputDir).
if ('spark' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("spark-connect can't share a session with the spark profile: both bring " +
            'their own org.apache.spark.sql.SparkSession. Restart the kernel to switch')
}
if (!binding.hasVariable('sparkRemote') || !sparkRemote) {
    sparkRemote = System.getProperty('spark.remote', System.getenv('SPARK_REMOTE')) ?: 'sc://localhost:15002'
}
def shown = sparkRemote.replaceFirst(';.*', '') // no ;token=... in outputs
// fail fast: the gRPC client would otherwise retry with exponential backoff for minutes
def server = URI.create(sparkRemote.replaceFirst('^sc://', 'http://'))
try {
    new Socket().withCloseable { it.connect(new InetSocketAddress(server.host, server.port == -1 ? 15002 : server.port), 3000) }
} catch (IOException e) {
    throw new IllegalStateException("""No Spark Connect server at $shown ($e.message). Start one, e.g.
docker run -d -p 15002:15002 -e SPARK_NO_DAEMONIZE=1 spark:4.3.0-scala2.13-java25-ubuntu /opt/spark/sbin/start-connect-server.sh
or point sparkRemote (set before loading this profile) or SPARK_REMOTE at another""")
}
// Arrow, which decodes results, needs java.nio opened
if (!Object.module.isOpen('java.nio', this.class.module)) {
    throw new IllegalStateException('''Spark Connect needs a JVM flag this kernel wasn't started with. Add these to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
-XX:+IgnoreUnrecognizedVMOptions --add-opens=java.base/java.nio=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow''')
}
if (!System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))) {
    System.err.println 'note: without -Dgroovy.jupyter.classOutputDir in the kernelspec, ship() has no class files to upload'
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

if (!binding.hasVariable('spark')) {
    spark = SparkSession.builder().remote(sparkRemote).getOrCreate()
}

/** The first rows of a DataFrame as maps, which the notebook shows as a table. */
List<Map<String, Object>> asRows(Dataset<Row> df, int limit = 20) {
    def columns = df.columns() as List
    df.limit(limit).collectAsList().collect { row ->
        columns.withIndex().collectEntries { name, i -> [name, row.get(i)] }
    }
}

/** Runs a query and shows its first 100 rows as a table, as asRows does; statements with no result show nothing. */
List<Map<String, Object>> sql(String query) { sqlRows(query, 100, false) }

/** As sql(query), showing the first limit rows. */
List<Map<String, Object>> sql(String query, int limit) { sqlRows(query, limit, true) }

private List<Map<String, Object>> sqlRows(String query, int limit, boolean chosen) {
    def df = spark.sql(query)
    if (!df.columns()) {
        return null
    }
    def rows = asRows(df, limit + 1)
    if (rows.size() > limit) {
        println(chosen ? "first $limit rows" : "first $limit rows: sql(query, n) shows n")
    }
    rows.take(limit)
}

@groovy.transform.Field boolean groovyShipped

/**
 * Uploads classes compiled in cells (with their nested and closure classes) to the
 * server, so it can run them, e.g. as UDFs; the first call also uploads Groovy's runtime.
 */
List<String> ship(Class... classes) {
    def dir = System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))
    if (!dir) {
        throw new IllegalStateException('ship() needs the kernel to write cell classes to disk: ' +
                'add -Dgroovy.jupyter.classOutputDir=<dir> to the kernelspec')
    }
    def shipped = []
    if (!groovyShipped) {
        def groovyJar = new File(GroovySystem.protectionDomain.codeSource.location.toURI())
        spark.addArtifact(groovyJar.absolutePath)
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
            spark.addArtifact(file.absolutePath, prefix + file.name)
            shipped << prefix + file.name
        }
    }
    shipped
}

"Spark ${spark.version()} via Spark Connect at ${sparkRemote.replaceFirst(';.*', '')} as spark; sql 'select ...' and asRows(df) show tables, ship(SomeClass) uploads cell classes"
