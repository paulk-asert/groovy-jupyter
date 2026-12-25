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
// Apache DataFusion 56, as datafusion: datafusion.rows 'select ...' shows a table; macOS and Linux
//
// datafusion is a SessionContext, so all of its API applies: registerCsv, registerParquet, readCsv, sql and so on.
// It checks the machine and the JVM before downloading DataFusion (~230 MB, cached afterwards).

// %%
if ('wayang' in profiles().findAll { it.loaded }*.profile) {
    throw new IllegalStateException("datafusion can't share a session with the wayang profile: they need different versions of Apache Arrow and Jackson. Restart the kernel to switch")
}
// a session of your own is fine
provides('datafusion') { it.getClass().name == 'org.apache.datafusion.SessionContext' }
if (!(System.getProperty('os.name') =~ /(?i)^(mac|linux)/)) {
    throw new IllegalStateException("DataFusion's Java library has no Windows version. The duckdb profile is similar, and does; or use WSL")
}
if (!Object.module.isOpen('java.nio', this.class.module)) {
    throw new IllegalStateException("""DataFusion needs a JVM flag this kernel wasn't started with. Add these to argv in the
kernelspec's kernel.json (jupyter kernelspec list shows where), before -cp, and restart the kernel:
--add-opens=java.base/java.nio=ALL-UNNAMED --enable-native-access=ALL-UNNAMED""")
}
profile 'slf4j-fallback:1.0.0'

// %%
// Arrow can do without Netty, and Spark needs a version of its own if it loads later
@GrabExclude('org.apache.arrow:arrow-memory-netty')
@GrabExclude('io.netty:netty-common')
@Grab('org.apache.datafusion:datafusion-java:56.0.0')
@Grab('org.apache.arrow:arrow-memory-unsafe:19.0.0')
import org.apache.datafusion.CsvReadOptions
import org.apache.datafusion.SessionContext

if (binding.variables.datafusion == null) {
    datafusion = SessionContext.builder().informationSchema(true).build() // for show tables
}

/** Runs DataFusion's queries, and gives their rows as maps of Java's own types. */
class DataFusionRows {
    private static final Map UNITS = [SECOND: 1_000_000_000L, MILLISECOND: 1_000_000L, MICROSECOND: 1000L, NANOSECOND: 1L]

    /** The first limit rows of a query, or null for a statement that has none. Prints the note if there are more. */
    static List<Map<String, Object>> rows(SessionContext context, String query, int limit, String note) {
        interruptibly(note) { context.sql(query).withCloseable { read(it, limit) } }
    }

    static List<Map<String, Object>> rows(org.apache.datafusion.DataFrame df, int limit, String note) {
        interruptibly(note) {
            // a DataFrame can be read only once, but its limit() is another; except that a plan can't have one
            df.schema().fields*.name == ['plan_type', 'plan'] ? read(df, limit) : df.limit(limit + 1).withCloseable { read(it, limit) }
        }
    }

    /** On a thread of its own, as DataFusion's can't be interrupted, and a cell should be. */
    private static List<Map<String, Object>> interruptibly(String note, Closure<List> query) {
        def task = new java.util.concurrent.FutureTask<List>(query)
        Thread.startDaemon('datafusion') { task.run() }
        List result
        try {
            result = task.get()
        } catch (InterruptedException e) {
            System.err.println "DataFusion can't stop a query, so this one carries on in the background until it's done, or you restart the kernel"
            throw e
        } catch (java.util.concurrent.ExecutionException e) {
            def cause = e.cause
            cause.stackTrace = cause.stackTrace + new Throwable().stackTrace // so the error shows the cell's line
            throw cause
        }
        if (result == null) return null
        def (List rows, boolean more) = result
        if (more) println note
        rows
    }

    private static List read(org.apache.datafusion.DataFrame df, int limit) {
        new org.apache.arrow.memory.RootAllocator().withCloseable { memory ->
            df.executeStream(memory).withCloseable { reader ->
                def columns = reader.vectorSchemaRoot.fieldVectors
                if (!columns) return null
                def rows = []
                while (rows.size() <= limit && reader.loadNextBatch()) {
                    int count = Math.min(reader.vectorSchemaRoot.rowCount, limit + 1 - rows.size())
                    for (int i = 0; i < count; i++) {
                        rows << columns.collectEntries { [it.name, value(it, i, reader)] }
                    }
                }
                [rows.take(limit), rows.size() > limit]
            }
        }
    }

    private static Object value(org.apache.arrow.vector.FieldVector column, int i, org.apache.arrow.vector.ipc.ArrowReader reader) {
        if (column.isNull(i)) return null
        def encoding = column.field.dictionary
        if (encoding != null) {
            return value(reader.dictionaryVectors[encoding.id].vector, column.getObject(i) as int, reader)
        }
        def type = column.field.type
        switch (type.typeID.name()) {
            case ['List', 'LargeList', 'FixedSizeList', 'Map']:
                def items = (column.getElementStartIndex(i) as int)..<(column.getElementEndIndex(i) as int)
                def values = items.collect { value(column.dataVector, it, reader) }
                return type.typeID.name() == 'Map' ? values.collectEntries { it.values() as List } : values
            case 'Struct':
                return column.childrenFromFields.collectEntries { [it.name, value(it, i, reader)] }
            case 'Date':
                def date = column.getObject(i)
                return date instanceof Integer ? java.time.LocalDate.ofEpochDay(date) : date.toLocalDate()
            case 'Time':
                def time = column.getObject(i)
                return time instanceof java.time.LocalDateTime ? time.toLocalTime() : java.time.LocalTime.ofNanoOfDay(time * UNITS[type.unit.name()])
            case 'Timestamp':
                def time = column.getObject(i)
                if (!(time instanceof Long)) return time
                long perSecond = 1_000_000_000L.intdiv(UNITS[type.unit.name()])
                return java.time.Instant.ofEpochSecond(Math.floorDiv(time, perSecond), Math.floorMod(time, perSecond) * UNITS[type.unit.name()])
                        .atZone(java.time.ZoneId.of(type.timezone))
            case 'Int':
                if (type.isSigned) return column.getObject(i)
                if (type.bitWidth == 16) return column.get(i) as int
                def number = column.getObjectNoOverflow(i)
                return number instanceof BigInteger && number.bitLength() < 64 ? number.longValue() : number
            default:
                def value = column.getObject(i)
                return value instanceof org.apache.arrow.vector.util.Text ? value.toString() : value
        }
    }
}

// %%
// datafusion.rows 'select ...' runs a query and shows its first 100 rows as a table, and datafusion.rows(query, n) the first n. Statements
// with no result show nothing. datafusion.rows(df) does the same for a DataFrame, such as datafusion.sql gives
SessionContext.metaClass.with {
    rows << { CharSequence query -> DataFusionRows.rows(delegate, query.toString(), 100, 'first 100 rows: datafusion.rows(query, n) shows n') }
    rows << { CharSequence query, int limit -> DataFusionRows.rows(delegate, query.toString(), limit, "first $limit rows") }
    rows << { org.apache.datafusion.DataFrame df -> DataFusionRows.rows(df, 100, 'first 100 rows: datafusion.rows(df, n) shows n') }
    rows << { org.apache.datafusion.DataFrame df, int limit -> DataFusionRows.rows(df, limit, "first $limit rows") }
}
// DataFusion's own prints where a notebook doesn't see it
org.apache.datafusion.DataFrame.metaClass.with {
    show = { -> groovyx.jupyter.Notebook.display(DataFusionRows.rows(delegate, 100, 'first 100 rows: show(n) shows n')); null }
    show = { int limit -> groovyx.jupyter.Notebook.display(DataFusionRows.rows(delegate, limit, "first $limit rows")); null }
}

"DataFusion ${datafusion.rows('select version() as v')[0].v.tokenize()[2]} as datafusion: datafusion.rows 'select ...' shows a table"
