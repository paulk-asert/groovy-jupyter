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
// Apache Wayang 1.2 in the kernel, as wayang: one program that runs on Java Streams or on Apache Spark; Spark needs JVM flags
//
//   context = wayang.context(java: true, spark: true)   // Wayang picks whichever it expects to be faster
//   ... new JavaPlanBuilder(context) ...
//   context.platforms                                   // what it picked
//
// Leave one out, or make it false, to have Wayang use the other. The context is an ordinary WayangContext, and
// new WayangContext().withPlugin(Java.basicPlugin()) works too.
//
// It downloads about 280 MB. Wayang's own dependencies come to over 1 GB, with TensorFlow and the whole of three cloud providers' libraries.
// This has what the Java and Spark platforms need, but reading from cloud storage, Kafka or Iceberg needs those as well.

// %%
def clash = ['spark', 'spark-connect'].find { name -> profiles().any { it.profile == name && it.loaded } }
if (clash) {
    throw new IllegalStateException("wayang can't share a session with the $clash profile: Wayang needs Spark 3.5, which isn't " +
            "the Spark that $clash brings. Restart the kernel to switch")
}
if ('datafusion' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("wayang can't share a session with the datafusion profile: they need different versions of Apache Arrow and Jackson. " +
            'Restart the kernel to switch')
}
if ('iceberg' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("wayang can't share a session with the iceberg profile: they need different versions of Apache Parquet and Jackson. " +
            'Restart the kernel to switch')
}
provides 'wayang'
profile 'slf4j-fallback:1.0.0'

// %%
Slf4jLogging.set('org.apache.hadoop.util.NativeCodeLoader', 'error') // it has no native code for most machines, nor needs it
Slf4jLogging.set('org.apache.spark.metrics.GarbageCollectionMetrics', 'error') // it doesn't know JDK 21's name for a part of G1

// %%
def solo = { String group, String version, String... modules ->
    modules.collect { [group: group, module: it, version: version, transitive: false] }
}
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *(
        solo('org.apache.wayang', '1.2.0', 'wayang-core', 'wayang-basic', 'wayang-java', 'wayang-spark', 'wayang-ml4all',
                'wayang-api-scala-java', 'wayang-api-python', 'wayang-utils-profile-db') +
        solo('de.odysseus.juel', '2.2.7', 'juel-api', 'juel-impl') +
        solo('org.antlr', '4.9.3', 'antlr4-runtime') +
        solo('org.yaml', '2.3', 'snakeyaml') +
        solo('com.google.code.gson', '2.13.2', 'gson') +
        solo('org.json', '20260719', 'json') +
        // Wayang loads its connectors' classes whether or not a program uses them, but these are enough for that
        solo('org.apache.iceberg', '1.10.1', 'iceberg-api') +
        solo('org.apache.kafka', '3.9.2', 'kafka-clients') +
        solo('software.amazon.awssdk', '2.20.28', 'annotations', 'aws-core', 'http-client-spi', 's3', 'sdk-core', 'utils') +
        solo('com.amazonaws', '1.12.261', 'aws-java-sdk-core', 'aws-java-sdk-s3') +
        solo('com.google.auth', '1.33.1', 'google-auth-library-credentials', 'google-auth-library-oauth2-http') +
        solo('com.google.cloud', '2.40.1', 'google-cloud-storage') +
        solo('com.google.cloud', '2.49.0', 'google-cloud-core') +
        solo('com.azure', '12.26.0', 'azure-storage-blob') +
        solo('com.azure', '12.25.0', 'azure-storage-common') +
        // later than the one Spark 3.5 asks for, which doesn't work on JDK 24 or later
        solo('org.apache.hadoop', '3.4.3', 'hadoop-client-api', 'hadoop-client-runtime') as Map[]))
// The kernel has a logging backend already, and RocksDB, 60 MB of it, is for streaming queries
def unwanted = ['org.slf4j:slf4j-api', 'org.slf4j:slf4j-log4j12', 'org.slf4j:slf4j-reload4j', 'org.slf4j:jul-to-slf4j', 'org.slf4j:jcl-over-slf4j',
                'org.apache.logging.log4j:log4j-slf4j-impl', 'org.apache.logging.log4j:log4j-slf4j2-impl', 'org.rocksdb:rocksdbjni',
                'org.apache.hadoop:hadoop-client-api', 'org.apache.hadoop:hadoop-client-runtime']
groovy.grape.Grape.grab([classLoader: this.class.classLoader,
                         excludes: unwanted.collect { def (group, module) = it.split(':'); [group: group, module: module] }],
        [group: 'org.apache.spark', module: 'spark-core_2.12', version: '3.5.10'],
        [group: 'org.apache.spark', module: 'spark-sql_2.12', version: '3.5.10'])

// %%
import org.apache.wayang.api.JavaPlanBuilder
import org.apache.wayang.core.api.Configuration
import org.apache.wayang.core.api.Job
import org.apache.wayang.core.api.WayangContext
import org.apache.wayang.core.monitor.Monitor
import org.apache.wayang.core.plan.wayangplan.WayangPlan
import org.apache.wayang.java.Java
import org.apache.wayang.spark.Spark

/** A context that can say what its last job ran on. */
class NotebookWayangContext extends WayangContext {
    private Job job

    NotebookWayangContext(Configuration configuration) { super(configuration) }

    Job createJob(String name, Monitor monitor, WayangPlan plan, String... jars) {
        job = super.createJob(name, monitor, plan, jars)
    }

    /** The platforms the last job used, such as [Java Streams], or none if there hasn't been one. */
    List<String> getPlatforms() {
        job?.@planImplementation?.utilizedPlatforms?.collect { it.name }?.sort() ?: []
    }

    /** How long Wayang expected the last job to take, in milliseconds, which is what it chooses by. */
    Long getEstimatedMillis() {
        def estimates = job?.@timeEstimates
        estimates ? estimates.last().geometricMeanEstimate : null
    }
}

class WayangPlatforms implements groovyx.jupyter.CellListener {
    /** The JVM flags that Spark needs and this kernel wasn't started with. */
    final List<String> missingFlags

    WayangPlatforms(List<String> missingFlags) { this.missingFlags = missingFlags }

    /** Everything that can run here. */
    WayangContext context() { context(java: true, spark: !missingFlags) }

    /** The platforms Wayang can choose from: context(java: true, spark: false). */
    WayangContext context(Map<String, Boolean> platforms, Configuration configuration = new Configuration()) {
        def unknown = platforms.keySet() - ['java', 'spark']
        if (unknown) throw new IllegalArgumentException("no platform ${unknown.join(', ')}: there are java and spark")
        if (!platforms.any { it.value }) throw new IllegalArgumentException('Wayang needs a platform to run on: java, spark or both')
        if (platforms.spark && missingFlags) {
            throw new IllegalStateException("""Spark needs JVM flags this kernel wasn't started with. Add these to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
-XX:+IgnoreUnrecognizedVMOptions ${missingFlags.join(' ')}""")
        }
        def context = new NotebookWayangContext(configuration)
        if (platforms.java) context.withPlugin(Java.basicPlugin())
        if (platforms.spark) context.withPlugin(Spark.basicPlugin())
        context
    }

    /** Wayang stops waiting for Spark, but doesn't stop Spark. */
    void interrupted() {
        def running = org.apache.spark.SparkContext$.MODULE$.getActive()
        if (running.isDefined()) running.get().cancelAllJobs()
    }

    String toString() { 'Apache Wayang 1.2.0: context(java: true, spark: true) is a WayangContext' }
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
            .collect { "--add-opens=$module/$it=ALL-UNNAMED".toString() }
}
wayang = new WayangPlatforms(missing)
groovyx.jupyter.GroovyEvaluator.current().addCellListener(wayang)

"Apache Wayang 1.2.0 as wayang, on Java Streams" + (missing ? ". Spark needs JVM flags, which wayang.context(spark: true) lists" :
        ' or Apache Spark 3.5.10: wayang.context(java: true, spark: true)')
