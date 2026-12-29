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
// Apache Ignite 2.18 in the kernel, as ignite: a database whose nodes share the data and the work, with machine learning; needs a JVM flag
//
// ignite is an org.apache.ignite.Ignite, so all of its API applies: getOrCreateCache, compute, affinity and so on. Its nodes are all
// in this kernel, for trying out what Ignite does across computers. They keep their data in memory, for as long as the kernel
// lasts, and only this machine can reach them. For more of them, or one: profileSettings 'ignite', nodes: 5

// %% settings
setting 'nodes', 'how many nodes share the data, all in this kernel', initial: 3

// %%
// a node of your own is fine
provides('ignite') { it.getClass().name.startsWith('org.apache.ignite.') }
if (!Object.module.isOpen('java.lang', this.class.module)) {
    throw new IllegalStateException("""Ignite needs a JVM flag this kernel wasn't started with. Add this to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
--add-opens=java.base/java.lang=ALL-UNNAMED""")
}
// Ignite reads the fields of many of the JDK's classes to send them between nodes. Its launcher opens these packages with a flag
// for each, but with that one, they can be opened now
def open = Module.getDeclaredMethod('implAddOpensToAllUnnamed', String)
open.accessible = true
['java.base'  : ['java.io', 'java.lang.invoke', 'java.math', 'java.net', 'java.nio', 'java.text', 'java.time', 'java.util', 'java.util.concurrent',
                 'java.util.concurrent.atomic', 'java.util.concurrent.locks', 'jdk.internal.access', 'jdk.internal.misc', 'sun.nio.ch', 'sun.util.calendar'],
 'java.sql': ['java.sql']].each { name, packages ->
    def m = ModuleLayer.boot().findModule(name).get()
    packages.findAll { it in m.packages }.each { open.invoke(m, it) }
}
profile 'slf4j-fallback:1.0.0'

// %%
// it warns of much that doesn't matter here; what does matter is an exception too. To see it all: logLevel('org.apache.ignite', 'info')
Slf4jLogging.set('org.apache.ignite', 'error') // not logLevel(...), which a notebook can give another meaning
Slf4jLogging.set('org.apache.ignite.spi.discovery.tcp.TcpDiscoverySpi', 'off') // as nodes start or stop, a connection that ends is an "error"
Slf4jLogging.set('org.apache.ignite.internal.processors.query', 'off') // a query's errors are exceptions, and rows tries some again

// %%
@Grab('com.fasterxml.jackson.core:jackson-databind:2.21.10') // a Spark loaded later refuses Ignite's 2.19, and 2.22
@Grab('org.apache.ignite:ignite-core:2.18.0')
@Grab('org.apache.ignite:ignite-calcite:2.18.0')
@Grab('org.apache.ignite:ignite-slf4j:2.18.0')
@Grab('org.apache.ignite:ignite-ml-ext:1.0.0')
import org.apache.ignite.Ignite
import org.apache.ignite.IgniteException
import org.apache.ignite.Ignition
import org.apache.ignite.cache.affinity.rendezvous.RendezvousAffinityFunction
import org.apache.ignite.cache.query.SqlFieldsQuery
import org.apache.ignite.calcite.CalciteQueryEngineConfiguration
import org.apache.ignite.configuration.CacheConfiguration
import org.apache.ignite.configuration.DataRegionConfiguration
import org.apache.ignite.configuration.DataStorageConfiguration
import org.apache.ignite.configuration.IgniteConfiguration
import org.apache.ignite.configuration.QueryEngineConfiguration
import org.apache.ignite.configuration.SqlConfiguration
import org.apache.ignite.failure.StopNodeFailureHandler
import org.apache.ignite.logger.slf4j.Slf4jLogger
import org.apache.ignite.spi.discovery.tcp.TcpDiscoverySpi
import org.apache.ignite.spi.discovery.tcp.ipfinder.vm.TcpDiscoveryVmIpFinder

import javax.cache.CacheException

/** Logs through SLF4J until the kernel stops, when each node has a lot to say about the others going. */
class IgniteLog extends Slf4jLogger {
    static volatile boolean stopping

    IgniteLog(org.slf4j.Logger logger) { super(logger) }

    Slf4jLogger getLogger(Object category) {
        new IgniteLog(org.slf4j.LoggerFactory.getLogger(category instanceof Class ? category.name : category.toString()))
    }

    void warning(String category, String message, Throwable e) { if (!stopping) super.warning(category, message, e) }

    void error(String category, String message, Throwable e) { if (!stopping) super.error(category, message, e) }
}

/** Starts Ignite's nodes, and runs its SQL. */
class IgniteNodes {
    private static volatile long settled // the last set of nodes that answered a query

    /** The first of count nodes that share this kernel, and nothing else. */
    static Ignite start(int count) {
        if (count < 1) throw new IllegalArgumentException("Ignite needs at least 1 node, not $count")
        System.setProperty('IGNITE_QUIET', 'false') // to the log, rather than printed
        System.setProperty('IGNITE_UPDATE_NOTIFIER', 'false') // or it asks its website
        System.setProperty('IGNITE_NO_SHUTDOWN_HOOK', 'true') // there's one below
        def folder = File.createTempDir('ignite-', '')
        def others = new TcpDiscoveryVmIpFinder(true) // a list these nodes share, so another kernel's aren't on it
        // each node would take a fifth of the machine's memory if it had the data to fill it
        long memory = Math.max(100L << 20, (long) (physicalMemory() / 5 / count))
        Runtime.runtime.addShutdownHook {
            IgniteLog.stopping = true
            Ignition.stopAll(true)
            folder.deleteDir()
        }
        def nodes = (0..<count).collect { n ->
            Ignition.start(new IgniteConfiguration(
                    igniteInstanceName: "node${n + 1}".toString(),
                    consistentId: "node${n + 1}".toString(),
                    workDirectory: new File(folder, "node${n + 1}").path,
                    classLoader: IgniteNodes.classLoader, // so they know a cell's classes
                    gridLogger: new IgniteLog(org.slf4j.LoggerFactory.getLogger('org.apache.ignite')),
                    metricsLogFrequency: 0,
                    localHost: '127.0.0.1',
                    connectorConfiguration: null, // no way in for other programs
                    clientConnectorConfiguration: null,
                    discoverySpi: new TcpDiscoverySpi(ipFinder: others),
                    // Ignite's newer SQL, and its default from 2.19. The other brings an H2 from 2018, which another library's may clash with
                    sqlConfiguration: new SqlConfiguration(queryEnginesConfiguration: [new CalciteQueryEngineConfiguration(default: true)] as QueryEngineConfiguration[]),
                    dataStorageConfiguration: new DataStorageConfiguration(defaultDataRegionConfiguration:
                            new DataRegionConfiguration(name: 'default', initialSize: Math.min(memory, 256L << 20), maxSize: memory)),
                    failureDetectionTimeout: 60_000, // rather than 10 seconds: nodes that share a small machine are slow, not gone
                    failureHandler: new StopNodeFailureHandler())) // where Ignite's own stops the JVM
        }
        // What a table is like unless it says otherwise. Ignite would split each into 1024 parts, enough for a big cluster, and
        // machine learning runs a job for each part
        nodes[0].addCacheConfiguration(new CacheConfiguration('PARTITIONED').setAffinity(new RendezvousAffinityFunction(false, 64)))
        nodes[0]
    }

    private static long physicalMemory() {
        java.lang.management.ManagementFactory.operatingSystemMXBean.totalMemorySize
    }

    /** The first limit rows of a query, or null for a statement that has none. Prints the note if there are more. */
    static List<Map<String, Object>> rows(Ignite ignite, String statement, List parameters, int limit, String note) {
        for (int tries = 1; ; tries++) {
            long nodes = ignite.cluster().topologyVersion()
            try {
                def rows = read(ignite, statement, parameters, limit, note)
                settled = nodes
                return rows
            } catch (IgniteException | CacheException e) {
                // for a moment after a node comes or goes, a query can fail in several ways. One that only reads is safe to try again
                if (ignite.cluster().topologyVersion() == settled || tries == 10 || !(statement =~ /(?i)^\s*(select|with)\b/)) throw e
                sleep(100) { throw new InterruptedException() }
            }
        }
    }

    private static List<Map<String, Object>> read(Ignite ignite, String statement, List parameters, int limit, String note) {
        ignite.context().query().querySqlFields(new SqlFieldsQuery(statement).setArgs(parameters as Object[]), true).withCloseable { cursor ->
            if (!cursor.isQuery()) return null
            def names = (0..<cursor.columnsCount).collect { cursor.getFieldName(it) }
            def rows = []
            for (row in cursor) {
                if (rows.size() == limit) {
                    println note
                    break
                }
                rows << [names, row].transpose().collectEntries()
            }
            rows
        }
    }
}

// %%
if (binding.variables.ignite == null) {
    ignite = IgniteNodes.start(setting('nodes') as int)
}
// ignite.rows 'select ...' runs a query and shows its first 100 rows as a table, and ignite.rows(query, n) the first n. A list gives the
// values for its question marks, as in ignite.rows('select * from whisky where smoky > ?', [3]). Statements with no result show nothing
ignite.class.metaClass.with {
    rows << { CharSequence query -> IgniteNodes.rows(delegate, query.toString(), [], 100, 'first 100 rows: ignite.rows(query, n) shows n') }
    rows << { CharSequence query, int limit -> IgniteNodes.rows(delegate, query.toString(), [], limit, "first $limit rows") }
    rows << { CharSequence query, List values -> IgniteNodes.rows(delegate, query.toString(), values, 100, 'first 100 rows: ignite.rows(query, values, n) shows n') }
    rows << { CharSequence query, List values, int limit -> IgniteNodes.rows(delegate, query.toString(), values, limit, "first $limit rows") }
}

def count = ignite.cluster().nodes().size()
"Ignite ${ignite.version().toString().split('#')[0]} in the kernel (${count == 1 ? '1 node' : "$count nodes"}) as ignite: ignite.rows 'select ...' shows a table"
