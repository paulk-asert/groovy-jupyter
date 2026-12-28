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
// Apache Iceberg 1.12, as iceberg: tables that remember their past, in a folder. iceberg.create 'whisky', rows makes one
//
//   iceberg.append 'whisky', rows                        // so do update, delete and rollback: each makes a snapshot
//   iceberg.rows 'whisky', where: [smoky: 4]             // or where: Expressions.greaterThan('smoky', 3)
//   iceberg.rows 'whisky', snapshot: iceberg.history('whisky')[0].snapshot
//   iceberg.table('whisky')                              // Iceberg's own Table, for everything else
//
// The folder is a temporary one, gone when the kernel stops. To keep it: profileSettings 'iceberg', warehouse: 'lake'
// Its catalog is an SQLite file that PyIceberg and other tools can open too. It downloads about 90 MB.
//
// For SQL, load it with the Spark that Iceberg has a build for, and the tables are Spark's as well:
//   profile 'spark:4.1', 'iceberg'           // or spark:3.5, to have Wayang too
//   spark.rows 'select * from iceberg.default.whisky'

// %% settings
setting 'warehouse', 'the folder for the tables and their catalog: a temporary one if not given', live: true, initial: null

// %%
provides 'iceberg'
profile 'slf4j-fallback:1.0.0'

// %%
Slf4jLogging.set('org.apache.hadoop.util.NativeCodeLoader', 'error') // it has no native code for most machines, nor needs it
def solo = { String group, String version, String... modules ->
    modules.collect { [group: group, module: it, version: version, transitive: false] }
}
// 3.5 is Wayang's Spark too, whose own Parquet is earlier than Iceberg's
def loaded = profiles().findAll { it.loaded }.collectEntries { [it.profile, it.loaded] }
def forSpark = loaded.spark?.startsWith('4.1.') ? '4.1_2.13' : loaded.spark?.startsWith('3.5.') || loaded.wayang ? '3.5_2.12' : null
// Iceberg's build for Spark has nearly everything in it, under names that don't clash with Spark's own
def libraries = forSpark ? solo('org.apache.iceberg', '1.12.0', "iceberg-spark-runtime-$forSpark".toString()) : (
        // what's needed for Parquet files in a local folder
        solo('org.apache.iceberg', '1.12.0', 'iceberg-core', 'iceberg-api', 'iceberg-common', 'iceberg-data', 'iceberg-parquet', 'iceberg-bundled-guava') +
        solo('org.apache.parquet', '1.17.1', 'parquet-hadoop', 'parquet-column', 'parquet-common', 'parquet-encoding',
                'parquet-format-structures', 'parquet-jackson', 'parquet-variant', 'parquet-avro') +
        solo('com.fasterxml.jackson.core', '2.21.10', 'jackson-core', 'jackson-databind') + // a Spark loaded later refuses 2.22
        solo('com.fasterxml.jackson.core', '2.21', 'jackson-annotations') +
        solo('org.apache.avro', '1.12.2', 'avro') +
        solo('org.apache.hadoop', '3.5.0', 'hadoop-client-api', 'hadoop-client-runtime') + // Parquet's settings are Hadoop's
        solo('com.github.luben', '1.5.7-3', 'zstd-jni') +
        solo('org.xerial.snappy', '1.1.10.7', 'snappy-java') +
        solo('io.airlift', '2.0.3', 'aircompressor') +
        solo('com.github.ben-manes.caffeine', '3.2.4', 'caffeine') +
        solo('org.locationtech.jts', '1.20.0', 'jts-core') +
        solo('org.roaringbitmap', '1.6.23', 'RoaringBitmap'))
groovy.grape.Grape.grab([classLoader: this.class.classLoader], *(libraries + solo('org.xerial', '3.55.0.0', 'sqlite-jdbc') as Map[]))

// %%
import org.apache.iceberg.DataFile
import org.apache.iceberg.FileFormat
import org.apache.iceberg.PartitionKey
import org.apache.iceberg.PartitionSpec
import org.apache.iceberg.Schema
import org.apache.iceberg.Snapshot
import org.apache.iceberg.Table
import org.apache.iceberg.catalog.Namespace
import org.apache.iceberg.catalog.TableIdentifier
import org.apache.iceberg.data.GenericFileWriterFactory
import org.apache.iceberg.data.GenericReader
import org.apache.iceberg.data.GenericRecord
import org.apache.iceberg.data.IcebergGenerics
import org.apache.iceberg.data.InternalRecordWrapper
import org.apache.iceberg.exceptions.AlreadyExistsException
import org.apache.iceberg.exceptions.NoSuchTableException
import org.apache.iceberg.expressions.Evaluator
import org.apache.iceberg.expressions.Expression
import org.apache.iceberg.expressions.Expressions
import org.apache.iceberg.io.FileIO
import org.apache.iceberg.io.InputFile
import org.apache.iceberg.io.OutputFile
import org.apache.iceberg.io.OutputFileFactory
import org.apache.iceberg.jdbc.JdbcCatalog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
// under other names, as they'd get in the way of Java's and other libraries' in a notebook
import org.apache.iceberg.data.Record as IcebergRecord
import org.apache.iceberg.types.Type as IcebergType
import org.apache.iceberg.types.Types as IcebergTypes

/** This machine's files. Iceberg's own way is through Hadoop. */
class IcebergFiles implements FileIO {
    static File file(String address) {
        new File(address.replaceFirst('^file:/+(?=[A-Za-z]:)', '').replaceFirst('^file:/+', '/'))
    }

    InputFile newInputFile(String address) { new Named(address) }

    OutputFile newOutputFile(String address) {
        def output = org.apache.iceberg.Files.localOutput(file(address))
        [create: { -> output.create() }, createOrOverwrite: { -> output.createOrOverwrite() }, location: { -> address },
         toInputFile: { -> newInputFile(address) }] as OutputFile
    }

    void deleteFile(String address) {
        if (!file(address).delete()) throw new UncheckedIOException(new IOException("couldn't delete $address"))
    }

    /** A file that goes by the address it was asked for by, which is how Iceberg tells them apart. */
    static class Named implements InputFile {
        private final String address
        private final InputFile input

        Named(String address) {
            this.address = address
            input = org.apache.iceberg.Files.localInput(file(address))
        }

        long getLength() { input.length }

        org.apache.iceberg.io.SeekableInputStream newStream() { input.newStream() }

        String location() { address }

        boolean exists() { input.exists() }
    }
}

/** Between Groovy's values and Iceberg's. */
class IcebergValues {
    private static final int MOST_DIGITS = 38

    static Map<String, Object> map(row) {
        switch (row) {
            case Map: return row
            case IcebergRecord: return row.struct().fields().collectEntries { [it.name(), fromIceberg(row.getField(it.name()))] }
            case java.lang.Record: return row.getClass().recordComponents.collectEntries { [it.name, row."$it.name"()] }
        }
        // GINQ's rows
        if (row?.metaClass?.hasProperty(row, 'nameList')) return [row.nameList*.toString(), row as List].transpose().collectEntries()
        throw new IllegalArgumentException("each row is to be a map or a record, not ${row == null ? null : row.getClass().name}")
    }

    /** The schema that suits some rows. */
    static Schema schema(List<Map> rows) {
        if (!rows) throw new IllegalArgumentException("with no rows to go by, say what the columns are: columns: [name: 'string', smoky: 'int']")
        int id = 0
        new Schema(struct(rows, '') { ++id }.fields())
    }

    /** From [name: 'string', price: 'decimal(10,2)']. */
    static Schema schema(Map<String, ?> columns) {
        int id = 0
        new Schema(columns.collect { name, type ->
            try {
                IcebergTypes.NestedField.optional(++id, name.toString(), type instanceof IcebergType ? type : IcebergTypes.fromPrimitiveString(type.toString()))
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("$name can't be ${type}: there's string, int, long, float, double, decimal(10,2), boolean, date, time, " +
                        'timestamp, timestamptz, uuid and binary', e)
            }
        })
    }

    private static IcebergTypes.StructType struct(List<Map> rows, String within, Closure<Integer> nextId) {
        def names = rows.collectMany { it.keySet()*.toString() }.unique()
        def ids = names.collect { nextId() }
        IcebergTypes.StructType.of([names, ids].transpose().collect { name, id ->
            IcebergTypes.NestedField.optional(id, name, type(rows.collect { it[name] }.findAll { it != null }, within + name, nextId))
        })
    }

    private static IcebergType type(List values, String name, Closure<Integer> nextId) {
        if (!values) throw new IllegalArgumentException("there's no value for $name to tell its type by. Say what the columns are: columns: [$name: 'string', ...]")
        def all = { Class... types -> values.every { value -> types.any { it.isInstance(value) } } }
        if (all(Number)) {
            if (all(Byte, Short, Integer)) return IcebergTypes.IntegerType.get()
            if (all(Byte, Short, Integer, Long)) return IcebergTypes.LongType.get()
            if (all(Float)) return IcebergTypes.FloatType.get()
            if (values.any { it instanceof Double || it instanceof Float }) return IcebergTypes.DoubleType.get()
            return IcebergTypes.DecimalType.of(MOST_DIGITS, values.collect { Math.max(0, (it as BigDecimal).scale()) }.max())
        }
        if (all(CharSequence, Character, Enum)) return IcebergTypes.StringType.get()
        if (all(Boolean)) return IcebergTypes.BooleanType.get()
        if (all(LocalDate, java.sql.Date)) return IcebergTypes.DateType.get()
        if (all(LocalTime, java.sql.Time)) return IcebergTypes.TimeType.get()
        if (all(LocalDateTime, java.sql.Timestamp)) return IcebergTypes.TimestampType.withoutZone()
        if (all(Instant, OffsetDateTime, ZonedDateTime, Date)) return IcebergTypes.TimestampType.withZone()
        if (all(UUID)) return IcebergTypes.UUIDType.get()
        if (all(byte[])) return IcebergTypes.BinaryType.get()
        if (all(Map)) return struct(values, "${name}.", nextId)
        if (all(Collection)) {
            int id = nextId()
            return IcebergTypes.ListType.ofOptional(id, type(values.collectMany { it }.findAll { it != null }, "$name's items", nextId))
        }
        throw new IllegalArgumentException("can't tell what type $name should be, from ${values*.getClass()*.simpleName.unique().join(', ')}")
    }

    static IcebergRecord record(IcebergTypes.StructType type, Map row, String within = '') {
        def names = type.fields()*.name()
        def unknown = row.keySet()*.toString() - names
        if (unknown) {
            throw new IllegalArgumentException("there's no column $within${unknown.join(', ')}: there's ${names.join(', ')}" +
                    (within ? '' : '. iceberg.append(name, rows, addColumns: true) makes new ones'))
        }
        def values = row.collectEntries { name, value -> [name.toString(), value] }
        def record = GenericRecord.create(type)
        type.fields().each { record.setField(it.name(), toIceberg(it.type(), values[it.name()], within + it.name())) }
        record
    }

    static Object toIceberg(IcebergType type, value, String name) {
        if (value == null) return null
        try {
            switch (type.typeId().name()) {
                case 'STRING': return value.toString()
                case 'INTEGER': return (value as BigDecimal).intValueExact()
                case 'LONG': return (value as BigDecimal).longValueExact()
                case 'FLOAT': return value as float
                case 'DOUBLE': return value as double
                case 'DECIMAL': return (value as BigDecimal).setScale(type.scale())
                case 'BOOLEAN': if (value instanceof Boolean) return value; break
                case 'UUID': return value instanceof UUID ? value : UUID.fromString(value.toString())
                case 'BINARY': return java.nio.ByteBuffer.wrap(value as byte[])
                case 'FIXED': return value as byte[]
                case 'DATE': return value instanceof java.sql.Date ? value.toLocalDate() : value instanceof LocalDate ? value : LocalDate.parse(value.toString())
                case 'TIME': return value instanceof java.sql.Time ? value.toLocalTime() : value instanceof LocalTime ? value : LocalTime.parse(value.toString())
                case ['TIMESTAMP', 'TIMESTAMP_NANO']:
                    if (value instanceof java.sql.Timestamp && !type.shouldAdjustToUTC()) return value.toLocalDateTime()
                    if (value instanceof LocalDateTime && !type.shouldAdjustToUTC()) return value
                    if (value instanceof ZonedDateTime) value = value.toOffsetDateTime()
                    if (value instanceof Date) value = Instant.ofEpochMilli(value.time)
                    if (value instanceof Instant) value = value.atOffset(ZoneOffset.UTC)
                    if (value instanceof OffsetDateTime && type.shouldAdjustToUTC()) return value.withOffsetSameInstant(ZoneOffset.UTC)
                    if (value instanceof CharSequence) return type.shouldAdjustToUTC() ? OffsetDateTime.parse(value) : LocalDateTime.parse(value)
                    break
                case 'STRUCT': return record(type, map(value), "${name}.")
                case 'LIST': return value.collect { toIceberg(type.elementType(), it, name) }
                case 'MAP': return value.collectEntries { k, v -> [toIceberg(type.keyType(), k, name), toIceberg(type.valueType(), v, name)] }
                default: return value
            }
        } catch (ArithmeticException | NumberFormatException | java.time.DateTimeException | org.codehaus.groovy.runtime.typehandling.GroovyCastException e) {
            throw new IllegalArgumentException("$name is $type, so it can't hold $value", e)
        }
        throw new IllegalArgumentException("$name is $type, so it can't hold $value")
    }

    static Object fromIceberg(value) {
        switch (value) {
            case IcebergRecord: return map(value)
            case List: return value.collect { fromIceberg(it) }
            case Map: return value.collectEntries { k, v -> [fromIceberg(k), fromIceberg(v)] }
            case java.nio.ByteBuffer:
                def bytes = new byte[value.remaining()]
                value.duplicate().get(bytes)
                return bytes
        }
        value
    }

    /** Which rows: all of them, those with the values in a map, or an expression of Iceberg's. */
    static Expression where(which) {
        if (which == null) return Expressions.alwaysTrue()
        if (which instanceof Expression) return which
        if (!(which instanceof Map)) {
            throw new IllegalArgumentException("which rows is a map such as [smoky: 4], or an Expression such as Expressions.greaterThan('smoky', 3), not $which")
        }
        // Iceberg reads dates and times from text
        def literal = { it instanceof ZonedDateTime ? it.toOffsetDateTime().toString() : it instanceof Number || it instanceof Boolean ? it : it.toString() }
        which.inject(Expressions.alwaysTrue() as Expression) { all, name, value ->
            Expressions.and(all, value == null ? Expressions.isNull(name.toString()) :
                    value instanceof Collection ? Expressions.in(name.toString(), value.collect(literal) as Object[]) :
                            Expressions.equal(name.toString(), literal(value)))
        }
    }
}

/** Iceberg's tables in a folder: what the iceberg variable is. */
class NotebookIceberg {
    private static final String DEFAULT_NAMESPACE = 'default'
    /** The catalog's name, which others need to give to find these tables in it. */
    static final String NAME = 'iceberg'
    private File folder
    private boolean temporary
    /** Iceberg's own Catalog. */
    JdbcCatalog catalog
    private Map<String, String> properties
    private boolean shared

    NotebookIceberg(String warehouse) {
        open(warehouse)
        Runtime.runtime.addShutdownHook(new Thread({ close() }))
    }

    String getWarehouse() { folder.path }

    void setWarehouse(String warehouse) {
        if (shared) throw new IllegalStateException('Spark has this folder now. Restart the kernel, and choose another before loading the iceberg profile')
        def before = [folder, temporary, catalog]
        open(warehouse)
        shut(*before)
    }

    /** Has a Spark session find these tables, as iceberg.default.whisky. */
    void shareWith(spark) {
        def catalog = "spark.sql.catalog.$NAME".toString()
        def conf = spark.conf()
        properties.each { name, value -> conf.set("${catalog}.$name".toString(), value) }
        conf.set("${catalog}.type".toString(), 'jdbc')
        conf.set("${catalog}.cache-enabled".toString(), 'false') // or it would miss changes made here
        conf.set(catalog, 'org.apache.iceberg.spark.SparkCatalog')
        shared = true
    }

    void close() { shut(folder, temporary, catalog) }

    private void open(String warehouse) {
        def chosen = warehouse ? new File(warehouse.replaceFirst('^~(?=/|$)', java.util.regex.Matcher.quoteReplacement(System.getProperty('user.home')))).canonicalFile :
                File.createTempDir('iceberg-', '').canonicalFile
        if (!chosen.directory && !chosen.mkdirs()) throw new IOException("can't make a folder at $chosen")
        def opened = new JdbcCatalog({ new IcebergFiles() }, null, true)
        def path = chosen.path.replace('\\', '/')
        def settings = [uri: "jdbc:sqlite:$path/catalog.db".toString(), 'jdbc.schema-version': 'V1',
                        warehouse: (path.startsWith('/') ? "file://$path" : "file:///$path").toString()]
        opened.initialize(NAME, settings)
        (folder, temporary, catalog, properties) = [chosen, !warehouse, opened, settings]
    }

    private static void shut(File folder, boolean temporary, JdbcCatalog catalog) {
        catalog.close()
        if (temporary) folder.deleteDir()
    }

    /**
     * Makes a table, from its rows, its columns such as [name: 'string', smoky: 'int'], or both. partitionBy: ['month(when)', 'bucket(8, id)', 'region']
     * keeps rows apart in files of their own, and replace: true puts it in place of one with the same name.
     */
    Map<String, Object> create(Map options, String name, Iterable rows = null) {
        allow(options, 'columns', 'partitionBy', 'replace')
        def data = rows?.collect { IcebergValues.map(it) }
        def columns = options.columns
        def schema = columns instanceof Schema ? columns : columns ? IcebergValues.schema(columns) : IcebergValues.schema(data)
        def id = identify(name)
        if (!catalog.namespaceExists(id.namespace())) catalog.createNamespace(id.namespace())
        def builder = catalog.buildTable(id, schema).withPartitionSpec(spec(schema, options.partitionBy))
        def change
        try {
            change = options.replace ? builder.createOrReplaceTransaction() : builder.createTransaction()
        } catch (AlreadyExistsException e) {
            throw new IllegalStateException("there's a table $name already. replace: true puts this in its place, and iceberg.append adds to it", e)
        }
        if (data) {
            def append = change.newAppend()
            write(change.table(), data.collect { IcebergValues.record(change.table().schema().asStruct(), it) }).each { append.appendFile(it) }
            append.commit()
        }
        change.commitTransaction()
        latest(name)
    }

    Map<String, Object> create(String name, Iterable rows) { create([:], name, rows) }

    /** Adds rows. addColumns: true makes a column for anything new in them. */
    Map<String, Object> append(Map options = [:], String name, Iterable rows) {
        allow(options, 'addColumns')
        def data = rows.collect { IcebergValues.map(it) }
        if (data) {
            def change = table(name).newTransaction()
            if (options.addColumns) {
                // those that have values, as a type can't be told from null
                def valued = data.collect { it.findAll { it.value != null } }
                def known = change.table().schema().columns()*.name()
                if (valued.any { it.keySet()*.toString() - known }) {
                    def fresh = valued.collect { it.findAll { !(it.key.toString() in known) } }
                    change.updateSchema().unionByNameWith(IcebergValues.schema(fresh)).commit()
                }
            }
            def append = change.newAppend()
            write(change.table(), data.collect { IcebergValues.record(change.table().schema().asStruct(), it) }).each { append.appendFile(it) }
            append.commit()
            change.commitTransaction()
        }
        latest(name)
    }

    /**
     * The rows, as maps: all of them, or where: [smoky: 4] or an Expression, only some columns: ['name'], and at most limit: 10.
     * snapshot: is the id of an earlier version, and asOf: a time, for how the table was then.
     */
    List<Map<String, Object>> rows(Map options = [:], String name) {
        allow(options, 'where', 'columns', 'limit', 'snapshot', 'asOf')
        def read = IcebergGenerics.read(table(name)).where(IcebergValues.where(options.where))
        if (options.snapshot != null) read.useSnapshot(options.snapshot as long)
        if (options.asOf != null) read.asOfTime(millis(options.asOf))
        def columns = options.columns?.collect { it.toString() }
        if (columns) read.select(columns)
        int limit = options.limit == null ? Integer.MAX_VALUE : options.limit as int
        def rows = []
        read.build().withCloseable { records ->
            def each = records.iterator()
            while (rows.size() < limit && each.hasNext()) {
                pause()
                def row = IcebergValues.map(each.next())
                rows << (columns ? columns.collectEntries { [it, row[it]] } : row) // it also reads those that where needs
            }
        }
        rows
    }

    /** Changes the rows that where picks: the closure is given each, as a map, to change. */
    Map<String, Object> update(String name, where, Closure change) {
        rewrite(name, where) { Schema schema, IcebergRecord record ->
            def row = IcebergValues.map(record)
            change(row)
            IcebergValues.record(schema.asStruct(), row)
        }
    }

    /** Leaves out the rows that where picks. */
    Map<String, Object> delete(String name, where) {
        rewrite(name, where) { Schema schema, IcebergRecord record -> null }
    }

    /** Each snapshot, the first one first: when it was made, by what, and how many rows it added, removed and had. */
    List<Map<String, Object>> history(String name) {
        def table = table(name)
        table.snapshots().sort(false) { it.sequenceNumber() }.collect { describe(it, table) }
    }

    /** The files that hold a table's rows now, and what each has. */
    List<Map<String, Object>> files(String name) {
        def table = table(name)
        table.newScan().planFiles().withCloseable { tasks ->
            tasks.collect {
                def file = it.file()
                def row = [file: file.location().tokenize('/').last(), rows: file.recordCount(), bytes: file.fileSizeInBytes()]
                it.spec().partitioned ? [partition: it.spec().partitionToPath(file.partition())] + row : row
            }
        }
    }

    /** Makes an earlier snapshot the table's current one. Those since are still there to go forward to. */
    Map<String, Object> rollback(String name, Number snapshot) {
        table(name).manageSnapshots().setCurrentSnapshot(snapshot as long).commit()
        latest(name)
    }

    /** Iceberg's own Table, for its schema and what it can do beside this. */
    Table table(String name) {
        try {
            catalog.loadTable(identify(name))
        } catch (NoSuchTableException e) {
            throw new IllegalArgumentException("there's no table $name${tables() ? ": there's ${tables().join(', ')}" : ', nor any other yet'}", e)
        }
    }

    /** The address of the file that describes a table as it is now, which is what DuckDB's iceberg_scan asks for. */
    String metadata(String name) { table(name).operations().current().metadataFileLocation() }

    List<String> tables() {
        catalog.listNamespaces().collectMany { catalog.listTables(it) }.collect {
            it.namespace() == Namespace.of(DEFAULT_NAMESPACE) ? it.name() : it.toString()
        }.sort()
    }

    /** Removes a table, its files and its history. */
    void drop(String name) {
        table(name)
        catalog.dropTable(identify(name), true)
    }

    String toString() { "Iceberg tables in $folder${temporary ? ', until the kernel stops' : ''}" }

    private static void allow(Map options, String... known) {
        def unknown = options.keySet() - known.toList()
        if (unknown) throw new IllegalArgumentException("no option ${unknown.join(', ')}: there's ${known.join(', ')}")
    }

    private static void pause() {
        if (Thread.interrupted()) throw new InterruptedException()
    }

    private static TableIdentifier identify(String name) {
        def id = TableIdentifier.parse(name)
        id.hasNamespace() ? id : TableIdentifier.of(DEFAULT_NAMESPACE, name)
    }

    private static long millis(when) {
        switch (when) {
            case Number: return when as long
            case Date: return when.time
            case Instant: return when.toEpochMilli()
            case [OffsetDateTime, ZonedDateTime]: return when.toInstant().toEpochMilli()
            case LocalDateTime: return when.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        throw new IllegalArgumentException("asOf is a time, such as an Instant or a LocalDateTime, not $when")
    }

    private static PartitionSpec spec(Schema schema, by) {
        def builder = PartitionSpec.builderFor(schema)
        ([by].flatten() - null)*.toString().each { String part ->
            def call = part =~ /^(\w+)\((?:(\d+)\s*,\s*)?([\w.]+)\)$/
            def (function, number, column) = call ? call[0].tail() : ['identity', null, part]
            if (!(function in ['identity', 'year', 'month', 'day', 'hour', 'bucket', 'truncate']) || (function in ['bucket', 'truncate']) != (number != null)) {
                throw new IllegalArgumentException("can't partition by $part: there's a column, or year(column), month, day, hour, bucket(8, column) and truncate(3, column)")
            }
            number ? builder."$function"(column, number as int) : builder."$function"(column)
        }
        builder.build()
    }

    /** Writes records to new files, one for each partition. They're not part of the table until it's told of them. */
    private static List<DataFile> write(Table table, List<IcebergRecord> records) {
        if (!records) return []
        def key = new PartitionKey(table.spec(), table.schema())
        def wrapper = new InternalRecordWrapper(table.schema().asStruct())
        def groups = table.spec().partitioned ? records.groupBy { key.partition(wrapper.wrap(it)); key.copy() } : [(null): records]
        def names = OutputFileFactory.builderFor(table, 1, 1).format(FileFormat.PARQUET).build()
        // the transaction's table may be newer than its schema
        def writers = new GenericFileWriterFactory.Builder(table).dataFileFormat(FileFormat.PARQUET).build()
        groups.collect { partition, group ->
            def file = partition == null ? names.newOutputFile() : names.newOutputFile(partition)
            def writer = writers.newDataWriter(file, table.spec(), partition)
            writer.withCloseable { group.each { pause(); writer.write(it) } }
            writer.toDataFile()
        }
    }

    /** Files don't change, so this writes those with any of the rows again, with what change makes of each, or without it if that's null. */
    private Map<String, Object> rewrite(String name, where, Closure<IcebergRecord> change) {
        if (where == null) throw new IllegalArgumentException('say which rows, as in [smoky: 4]. Expressions.alwaysTrue() is all of them')
        def table = table(name)
        def schema = table.schema(), snapshot = table.currentSnapshot()
        if (snapshot == null) return [changed: 0]
        def which = IcebergValues.where(where)
        def matches = new Evaluator(schema.asStruct(), which)
        def wrapper = new InternalRecordWrapper(schema.asStruct())
        def scan = table.newScan().useSnapshot(snapshot.snapshotId())
        def affected = scan.filter(which).planFiles().withCloseable { tasks -> tasks.collect { it.file().location() } as Set }
        def reader = new GenericReader(scan, false)
        def (List<DataFile> old, List<IcebergRecord> kept, int changed) = [[], [], 0]
        scan.planFiles().withCloseable { tasks ->
            tasks.findAll { it.file().location() in affected }.each { task ->
                boolean any = false
                def records = []
                reader.open(task).withCloseable {
                    it.each { record ->
                        pause()
                        if (matches.eval(wrapper.wrap(record))) {
                            any = true
                            changed++
                            record = change(schema, record)
                        }
                        if (record != null) records << record
                    }
                }
                if (any) {
                    old << task.file()
                    kept.addAll(records)
                }
            }
        }
        if (!changed) return [changed: 0] + latest(name)
        def overwrite = table.newOverwrite().validateFromSnapshot(snapshot.snapshotId()).conflictDetectionFilter(which)
                .validateNoConflictingData().validateNoConflictingDeletes()
        old.each { overwrite.deleteFile(it) }
        write(table, kept).each { overwrite.addFile(it) }
        overwrite.commit()
        [changed: changed] + latest(name)
    }

    private Map<String, Object> latest(String name) {
        def table = table(name)
        table.currentSnapshot() ? describe(table.currentSnapshot(), table) : null
    }

    private static Map<String, Object> describe(Snapshot snapshot, Table table) {
        def count = { (snapshot.summary()[it] ?: 0) as long }
        [snapshot: snapshot.snapshotId(), time: Instant.ofEpochMilli(snapshot.timestampMillis()).atZone(ZoneId.systemDefault()).toLocalDateTime(),
         operation: snapshot.operation(), added: count('added-records'), removed: count('deleted-records'), rows: count('total-records'),
         current: snapshot.snapshotId() == table.currentSnapshot().snapshotId()]
    }
}

// %%
def lake = new NotebookIceberg(setting('warehouse')?.toString())
setting 'warehouse', get: { lake.warehouse }, set: { lake.setWarehouse(it?.toString()) }
iceberg = lake

def sql = ''
if (profiles().any { it.profile == 'spark' && it.loaded =~ /^(4\.1|3\.5)\./ } && binding.variables.spark != null) {
    lake.shareWith(spark)
    sql = ", and spark.rows 'select * from iceberg.default.name' queries it"
}

"Iceberg 1.12.0 as iceberg, its tables in ${setting('warehouse')}: iceberg.create 'name', rows makes one$sql"
