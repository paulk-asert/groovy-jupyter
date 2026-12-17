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
// Apache Spark 4.3 driver inside the kernel (local[*]), bound to spark; JDK 17-25 plus Spark's JVM flags
//
// Cell 1 checks the JVM before cell 2 downloads Spark (~300 MB, cached afterwards).
// Spark's launcher gives a driver these flags (org.apache.spark.launcher.JavaModuleOptions);
// an in-kernel driver needs them in the kernelspec's argv.
if ('spark-connect' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("spark can't share a session with the spark-connect profile: both bring " +
            'their own org.apache.spark.sql.SparkSession. Restart the kernel to switch')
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
if (Runtime.version().feature() > 25) {
    System.err.println "warning: Spark 4.3 supports JDK 17 to 25; this kernel runs JDK ${Runtime.version()}"
}
// read by Spark's shaded Netty when its classes load, so it can still be set here
System.setProperty('org.sparkproject.io.netty.tryReflectionSetAccessible',
        System.getProperty('org.sparkproject.io.netty.tryReflectionSetAccessible', 'true'))
System.setProperty('io.netty.tryReflectionSetAccessible',
        System.getProperty('io.netty.tryReflectionSetAccessible', 'true'))

// %%
@Grab('org.apache.spark:spark-sql_2.13:4.3.0')
import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

if (!binding.hasVariable('spark')) {
    def builder = SparkSession.builder()
            .appName('groovy-jupyter')
            .master('local[*]')
            .config('spark.ui.enabled', 'false')
            .config('spark.log.level', 'WARN')
    // cell classes on disk (groovy.jupyter.classOutputDir) are what executors on a cluster load
    def classDir = System.getProperty('groovy.jupyter.classOutputDir', System.getenv('GROOVY_JUPYTER_CLASS_DIR'))
    if (classDir) {
        builder.config('spark.repl.class.outputDir', classDir)
    }
    spark = builder.getOrCreate()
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

"Spark ${spark.version()} (local[*], ${Runtime.runtime.availableProcessors()} cores) as spark; sql 'select ...' and asRows(df) show tables"
