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
// Apache Flink 2.4 in the kernel, as flink: flink.sql '...' shows a table, and flink.env and flink.tables are its APIs; JDK 17+
//
// flink.env is a StreamExecutionEnvironment and flink.tables a StreamTableEnvironment, both on one small cluster that lasts as
// long as the kernel, so what one job caches another can use. Interrupting a cell cancels the jobs it started.
//
// As in Flink itself, data is a stream unless you say otherwise. For files and other data that ends, SQL can do more
// (such as order by any column) in batch mode: profileSettings 'flink', mode: 'batch' before loading this profile.

// %% settings
setting 'mode', 'streaming, or batch if all the data has an end', choices: ['streaming', 'batch'], initial: 'streaming'
setting 'parallelism', 'how many parts of a job run at once', initial: { Math.min(4, Runtime.runtime.availableProcessors()) }

// %%
provides 'flink'
profile 'slf4j-fallback:1.0.0'

// %%
// it warns of much that doesn't matter here; what does matter is an exception too. To see it all: logLevel('org.apache.flink', 'info')
Slf4jLogging.set('org.apache.flink', 'error') // not logLevel(...), which a notebook can give another meaning

// %%
@Grab('org.apache.flink:flink-clients:2.4.0')
@Grab('org.apache.flink:flink-table-api-java-bridge:2.4.0')
@Grab('org.apache.flink:flink-table-runtime:2.4.0')
@Grab('org.apache.flink:flink-table-planner-loader:2.4.0')
@Grab('org.apache.flink:flink-connector-files:2.4.0')
@Grab('org.apache.flink:flink-csv:2.4.0')
@Grab('org.apache.flink:flink-json:2.4.0')
import org.apache.flink.api.common.ExecutionConfig
import org.apache.flink.api.common.RuntimeExecutionMode
import org.apache.flink.api.common.typeinfo.Types
import org.apache.flink.api.dag.Pipeline
import org.apache.flink.api.java.tuple.Tuple2
import org.apache.flink.api.java.tuple.Tuple3
import org.apache.flink.client.ClientUtils
import org.apache.flink.client.deployment.executors.PipelineExecutorUtils
import org.apache.flink.configuration.BatchExecutionOptions
import org.apache.flink.configuration.Configuration
import org.apache.flink.configuration.CoreOptions
import org.apache.flink.configuration.DeploymentOptions
import org.apache.flink.configuration.JobManagerOptions
import org.apache.flink.configuration.PipelineOptions
import org.apache.flink.configuration.RestOptions
import org.apache.flink.core.execution.CacheSupportedPipelineExecutor
import org.apache.flink.core.execution.JobClient
import org.apache.flink.core.execution.PipelineExecutor
import org.apache.flink.core.execution.PipelineExecutorFactory
import org.apache.flink.core.execution.PipelineExecutorServiceLoader
import org.apache.flink.runtime.minicluster.MiniCluster
import org.apache.flink.runtime.minicluster.MiniClusterConfiguration
import org.apache.flink.runtime.minicluster.MiniClusterJobClient
import org.apache.flink.runtime.util.EnvironmentInformation
import org.apache.flink.streaming.api.datastream.DataStream
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment
import org.apache.flink.table.api.EnvironmentSettings
import org.apache.flink.table.api.ExplainDetail
import org.apache.flink.table.api.bridge.java.StreamTableEnvironment
import org.apache.flink.types.Row
import org.apache.flink.types.RowKind
import org.apache.flink.util.AbstractID

import java.util.concurrent.CompletableFuture

/**
 * Gives jobs straight to a cluster in this JVM. Flink's own way, for a cluster that lasts longer than a job, is over HTTP,
 * where its client can't read an error if it comes from a grabbed library, as Flink's all do.
 */
class FlinkJobs implements PipelineExecutorServiceLoader, PipelineExecutorFactory, CacheSupportedPipelineExecutor {
    private final MiniCluster cluster

    FlinkJobs(MiniCluster cluster) { this.cluster = cluster }

    PipelineExecutorFactory getExecutorFactory(Configuration config) { this }

    java.util.stream.Stream<String> getExecutorNames() { [name].stream() }

    String getName() { 'kernel' }

    boolean isCompatibleWith(Configuration config) { true }

    PipelineExecutor getExecutor(Configuration config) { this }

    CompletableFuture<JobClient> execute(Pipeline pipeline, Configuration config, ClassLoader loader) {
        def graph = PipelineExecutorUtils.getStreamGraph(pipeline, config)
        graph.serializeUserDefinedInstances()
        cluster.submitJob(graph).thenApplyAsync { submitted ->
            def id = submitted.jobID
            ClientUtils.waitUntilJobInitializationFinished({ cluster.getJobStatus(id).get() }, { cluster.requestJobResult(id).get() }, loader)
            new MiniClusterJobClient(id, cluster, loader, MiniClusterJobClient.JobFinalizationBehavior.NOTHING)
        }
    }

    CompletableFuture<Set<AbstractID>> listCompletedClusterDatasetIds(Configuration config, ClassLoader loader) {
        cluster.listCompletedClusterDatasetIds()
    }

    CompletableFuture<Void> invalidateClusterDataset(AbstractID id, Configuration config, ClassLoader loader) {
        cluster.invalidateClusterDataset(id)
    }
}

/** Flink in this kernel: its cluster, and its APIs for streams and tables. */
class Flink implements groovyx.jupyter.CellListener {
    final MiniCluster cluster
    /** For streams: Flink's DataStream API. */
    final StreamExecutionEnvironment env
    /** For tables: Flink's Table API and SQL. */
    final StreamTableEnvironment tables
    private volatile long cellStarted
    private volatile boolean running

    Flink(boolean batch, int parallelism) {
        def config = new Configuration()
        // a cluster looks for classes where the JVM started, not where they were grabbed, unless a job has a classpath: any will do
        config.set(PipelineOptions.CLASSPATHS, [MiniCluster.protectionDomain.codeSource.location.toString()])
        config.set(CoreOptions.CLASSLOADER_RESOLVE_ORDER, 'parent-first') // so a cell's classes are the same ones here and there
        config.set(CoreOptions.CHECK_LEAKED_CLASSLOADER, false)
        // it takes closures apart to see what they use, which a JVM forbids; CellScript makes that unnecessary
        config.set(PipelineOptions.CLOSURE_CLEANER_LEVEL, ExecutionConfig.ClosureCleanerLevel.NONE)
        // else batch mode picks a parallelism from the size of the data, and then can't read back what it cached with another
        config.set(BatchExecutionOptions.ADAPTIVE_AUTO_PARALLELISM_ENABLED, false)
        // for this machine only, as anyone who can reach a cluster can run code on it
        config.set(RestOptions.BIND_ADDRESS, 'localhost')
        config.set(RestOptions.ADDRESS, 'localhost')
        config.set(RestOptions.BIND_PORT, '0')
        config.set(JobManagerOptions.BIND_HOST, 'localhost')
        cluster = new MiniCluster(new MiniClusterConfiguration.Builder().setConfiguration(config)
                .setNumSlotsPerTaskManager(4 * parallelism).build()) // room for jobs that carry on in the background
        cluster.start()
        config.set(DeploymentOptions.TARGET, 'kernel')
        config.set(DeploymentOptions.ATTACHED, true)
        env = new StreamExecutionEnvironment(new FlinkJobs(cluster), config, this.class.classLoader)
        env.parallelism = parallelism
        env.runtimeMode = batch ? RuntimeExecutionMode.BATCH : RuntimeExecutionMode.STREAMING
        def settings = EnvironmentSettings.newInstance()
        tables = StreamTableEnvironment.create(env, (batch ? settings.inBatchMode() : settings.inStreamingMode()).build())
    }

    /**
     * Runs a statement, and shows a query's first 100 rows as a table. For a query that updates its answers as data
     * arrives, that's the last of them. Other statements show nothing, and an insert carries on in the background.
     */
    List<Map<String, Object>> sql(String statement) { table(statement, 100, false) }

    /** As sql(statement), showing the first limit rows. */
    List<Map<String, Object>> sql(String statement, int limit) { table(statement, limit, true) }

    private List<Map<String, Object>> table(String statement, int limit, boolean chosen) {
        def result = tables.executeSql(statement)
        if (result.resultKind.name() == 'SUCCESS' || statement.trim().toLowerCase().startsWith('insert')) {
            return null
        }
        def names = result.resolvedSchema.columnNames
        def updating = result.jobClient.present && updates(statement)
        def rows = new LinkedHashMap<Row, Integer>() // and how many there are of each
        int size = 0
        result.collect().withCloseable { arriving ->
            // the first rows of a query that updates them aren't its answer, so that has to end
            while ((updating || size <= limit) && arriving.hasNext()) {
                def row = arriving.next()
                boolean gone = row.kind in [RowKind.UPDATE_BEFORE, RowKind.DELETE]
                row.kind = RowKind.INSERT // equality counts it
                size += gone ? -1 : 1
                rows.merge(row, gone ? -1 : 1) { a, b -> a + b ?: null }
            }
        }
        if (size > limit) {
            println(chosen ? "first $limit rows" : "first $limit rows: flink.sql(query, n) shows n")
        }
        if (updating && size > 1 && statement =~ /(?i)\border\s+by\b[^()]*$/) {
            println "note: these are the right rows, but in the order they arrived. To sort them, load flink in batch mode, for data that has an end"
        }
        def shown = rows.collectMany { row, count -> [row] * count }
        shown.take(limit).collect { row -> names.indexed().collectEntries { i, name -> [name, row.getField(i)] } }
    }

    /** Whether a query changes rows it has already given, as a count that goes up does. */
    private boolean updates(String query) {
        def plan = tables.explainSql(query, ExplainDetail.CHANGELOG_MODE)
        def last = plan =~ /(?s)Optimized Physical Plan ==.*?changelogMode=\[([^\]]*)\]/
        last.find() && last.group(1) != 'I'
    }

    void started() {
        cellStarted = System.currentTimeMillis()
        running = true
    }

    void finished() { running = false }

    void interrupted() {
        def since = cellStarted
        Thread.startDaemon('flink-cancel') {
            while (running && cellStarted == since) { // it may be about to start another
                cluster.listJobs().get().findAll { it.startTime >= since && !it.jobState.globallyTerminalState }.each { cluster.cancelJob(it.jobId) }
                sleep 100
            }
        }
    }
}

flink = new Flink(setting('mode') == 'batch', setting('parallelism') as int)
groovyx.jupyter.GroovyEvaluator.current().addCellListener(flink)
"Flink ${EnvironmentInformation.version} in the kernel (${setting('mode')}, ${setting('parallelism')} at once) as flink: " +
        "flink.sql 'select ...' shows a table, and flink.env and flink.tables are its APIs"
