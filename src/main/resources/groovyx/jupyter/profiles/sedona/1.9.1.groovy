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
// Apache Sedona 1.9: Spark SQL for places. ST_ functions for distances, areas and joins, and sedona.map draws the results
//
//   profile 'spark:4.1', 'sedona'                        // or spark:3.5, beside Wayang. On its own it loads Spark 4.1
//   sedona.table 'towns', [[name: 'Oban', lon: -5.47, lat: 56.41], [name: 'Wick', lon: -3.09, lat: 58.44]]
//   spark.rows "select name, ST_DistanceSphere(geometry, ST_Point(-3.19, 55.95)) / 1000 as km from towns"
//   sedona.read 'regions', 'regions.geojson'             // or .shp, .gpkg or .parquet: a table with a geometry column
//   sedona.map('regions').add('towns', label: 'name')    // each a table's name, a query, a DataFrame or rows
//
// A layer's options are colour (a column, or a CSS colour), size (a column, or pixels) and label (a column). Its
// colours can be a list, with the lowest number's first, or a map from names. For numbers, range is the [lowest, highest] they're for.
// The map's are width, title and bounds: [west, south, east, north].
//
// Sedona knows the usual coordinate systems, such as EPSG:4326, EPSG:3857 and UTM's, and looks up others online.
// It has no build for Spark 4.3 yet. It downloads about 80 MB, on top of Spark.

// %%
provides 'sedona'
if (binding.variables.spark == null) {
    profile 'wayang' in profiles().findAll { it.loaded }*.profile ? 'spark:3.5' : 'spark:4.1'
}
profile 'slf4j-fallback:1.0.0'

// %%
def version = spark.version()
def forSpark = version.startsWith('4.1.') ? '4.1_2.13' : version.startsWith('4.0.') ? '4.0_2.13' : version.startsWith('3.5.') ? '3.5_2.12' : null
if (!forSpark) {
    throw new IllegalStateException("Sedona 1.9.1 has no build for Spark $version. Restart the kernel, then: profile 'spark:4.1', 'sedona'")
}
groovy.grape.Grape.grab([classLoader: this.class.classLoader],
        [group: 'org.apache.sedona', module: "sedona-spark-shaded-$forSpark".toString(), version: '1.9.1', transitive: false])

// %%
import groovyx.jupyter.GroovyDisplays
import org.apache.sedona.spark.SedonaContext
import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row
import org.apache.spark.sql.RowFactory
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions
import org.apache.spark.sql.types.DataType
import org.apache.spark.sql.types.DataTypes
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LineString
// under other names, as they'd get in the way of java.awt's
import org.locationtech.jts.geom.Point as JtsPoint
import org.locationtech.jts.geom.Polygon as JtsPolygon

/** Sedona in a notebook: tables with a geometry column, for Spark's SQL, and maps of them. */
class NotebookSedona {
    static final String GEOMETRY = 'geometry'

    private SparkSession known

    /** The session in use, which gets Sedona's functions here if a cell has made it since. */
    SparkSession session() {
        def session = SparkSession.active()
        if (!session.is(known)) {
            known = SedonaContext.create(session)
            // where ST_DBSCAN keeps its work
            def context = session.sparkContext()
            if (context.getCheckpointDir().isEmpty()) context.setCheckpointDir(temporaryFolder().path)
        }
        session
    }

    /** Makes a table for SQL from maps or records. Its geometry column comes from their lon and lat, unless they have one. */
    Dataset<Row> table(Map<String, ?> options = [:], String name, Collection<?> rows) {
        unknown(options, ['lon', 'lat'])
        if (!rows) throw new IllegalArgumentException("$name needs at least one row, to know its columns")
        def lon = (options.lon ?: 'lon').toString(), lat = (options.lat ?: 'lat').toString()
        def maps = rows.collect { asMap(it) }
        def columns = maps.collectMany(new LinkedHashSet<String>()) { it.keySet() } as List<String>
        boolean places = GEOMETRY in columns
        if (!places && !columns.containsAll([lon, lat])) {
            throw new IllegalArgumentException("$name needs columns for longitude and latitude, and has ${columns.join(', ')}. " +
                    "To say which: sedona.table '$name', rows, lon: 'x', lat: 'y'")
        }
        def types = columns.collectEntries { column -> [column, typeOf(maps*.get(column).findAll { it != null })] }
        def fields = types.collect { column, type -> DataTypes.createStructField(column, type, true) }
        if (!places) fields << DataTypes.createStructField(GEOMETRY, geometryType(), true)
        def factory = new GeometryFactory()
        def data = maps.collect { row ->
            def values = types.collect { column, type -> valueOf(row[column], type) }
            if (!places) {
                values << (row[lon] == null || row[lat] == null ? null : factory.createPoint(new Coordinate(row[lon] as double, row[lat] as double)))
            }
            RowFactory.create(values as Object[])
        }
        view(name, session().createDataFrame(data, DataTypes.createStructType(fields)))
    }

    /** Makes a table for SQL from a file of shapes, with a column for each of their properties, and geometry. */
    Dataset<Row> read(String name, path) {
        def file = path.toString()
        if (!file.contains('://') && !new File(file).exists()) throw new FileNotFoundException(new File(file).absolutePath)
        def ending = file.replaceFirst('.*\\.', '').toLowerCase(Locale.ROOT)
        def reader = session().read()
        def found
        switch (ending) {
            case ['geojson', 'json']:
                def all = reader.format('geojson').option('multiLine', 'true').load(file)
                // most files are one collection, though some have a shape a line
                if ('features' in all.columns()) all = all.selectExpr('explode(features) as feature').select('feature.*')
                else all = session().read().format('geojson').load(file)
                found = 'properties' in all.columns() ? all.select('properties.*', GEOMETRY) : all.select(GEOMETRY)
                break
            case 'shp':
                found = reader.format('shapefile').load(withoutPrj(file))
                // its text is padded, with spaces or zeros
                def text = found.schema().fields().findAll { it.dataType() == DataTypes.StringType }*.name()
                text.each { found = found.withColumn(it, functions.regexp_replace(functions.col("`$it`"), /[\s\x00]+$/, '')) }
                break
            case 'gpkg':
                def layers = session().read().format('geopackage').option('showMetadata', 'true').load(file).select('table_name').collectAsList()*.getString(0)
                if (layers.size() != 1) {
                    throw new IllegalArgumentException("$file has ${layers.size()} layers: ${layers.join(', ')}. " +
                            "To read one: spark.read().format('geopackage').option('tableName', '${layers ? layers[0] : ''}').load(file)")
                }
                found = reader.format('geopackage').option('tableName', layers[0]).load(file)
                break
            case ['parquet', 'geoparquet']:
                found = reader.format('geoparquet').load(file)
                break
            default:
                throw new IllegalArgumentException("sedona.read knows .geojson, .shp, .gpkg and .parquet files, not $file")
        }
        // some files call it something else
        if (!(GEOMETRY in found.columns())) found = found.withColumnRenamed(found.schema().fields().find { it.dataType() == geometryType() }.name(), GEOMETRY)
        view(name, found)
    }

    /** A map with one layer. Others go on top with add. */
    SedonaMap map(Map<String, ?> options = [:], layer) {
        def own = options.findAll { it.key in SedonaMap.OPTIONS }
        new SedonaMap(this, own).add(options - own, layer)
    }

    /** At most this many of the rows of a table, a query, a DataFrame or a list, as maps. */
    List<Map<String, ?>> rows(layer, int limit) {
        def found = layer
        if (layer instanceof CharSequence) {
            def text = layer.toString().trim()
            found = text ==~ /[\w.`]+/ ? session().table(text) : session().sql(text)
        }
        if (found instanceof Geometry) return [[(GEOMETRY): found]]
        if (found instanceof Collection) return found.take(limit).collect { it instanceof Geometry ? [(GEOMETRY): it] : asMap(it) }
        if (!(found instanceof Dataset)) {
            throw new IllegalArgumentException("a layer is a table's name, a query, a DataFrame, rows or a geometry, not a ${found?.getClass()?.name}")
        }
        def columns = found.columns() as List<String>
        found.limit(limit).collectAsList().collect { row -> columns.withIndex().collectEntries { name, i -> [name, row.get(i)] } }
    }

    /** Sedona reads a .prj file with GeoTools, and finds no shapes if that isn't there. The rest it reads itself. */
    private static String withoutPrj(String file) {
        def shapes = new File(file).absoluteFile
        if (file.contains('://') || !shapes.isFile()) return file
        def name = shapes.name[0..-5]
        def parts = shapes.parentFile.listFiles().findAll { it.name.toLowerCase(Locale.ROOT) in ['shp', 'shx', 'dbf', 'cpg'].collect { "${name}.$it".toString().toLowerCase(Locale.ROOT) } }
        def folder = temporaryFolder()
        parts.each { java.nio.file.Files.copy(it.toPath(), folder.toPath().resolve(it.name)) }
        new File(folder, shapes.name).path
    }

    private static File temporaryFolder() {
        def folder = File.createTempDir('sedona-', '')
        Runtime.runtime.addShutdownHook { folder.deleteDir() }
        folder
    }

    static void unknown(Map<String, ?> options, List<String> allowed) {
        def others = options.keySet() - allowed
        if (others) throw new IllegalArgumentException("no such option as ${others.join(', ')}. There's ${allowed.join(', ')}")
    }

    private static Map<String, Object> asMap(row) {
        if (row instanceof Map) return row.collectEntries { [it.key.toString(), it.value] }
        if (row instanceof java.lang.Record) return row.getClass().recordComponents.collectEntries { [it.name, row."$it.name"()] }
        throw new IllegalArgumentException("a row is a map or a record, not a ${row?.getClass()?.name}")
    }

    private static Dataset<Row> view(String name, Dataset<Row> rows) {
        rows.createOrReplaceTempView(name)
        rows
    }

    private static DataType geometryType() { new org.apache.spark.sql.sedona_sql.UDT.GeometryUDT() }

    private static DataType typeOf(List<?> values) {
        if (!values) return DataTypes.StringType
        if (values.every { it instanceof Geometry }) return geometryType()
        if (values.every { it instanceof Boolean }) return DataTypes.BooleanType
        if (values.every { it instanceof Integer }) return DataTypes.IntegerType
        if (values.every { it instanceof Integer || it instanceof Long }) return DataTypes.LongType
        if (values.every { it instanceof Number }) return DataTypes.DoubleType
        if (values.every { it instanceof java.time.LocalDate }) return DataTypes.DateType
        DataTypes.StringType
    }

    private static Object valueOf(value, DataType type) {
        if (value == null) return null
        switch (type) {
            case DataTypes.LongType: return value as long
            case DataTypes.DoubleType: return value as double
            case DataTypes.DateType: return java.sql.Date.valueOf(value)
            case DataTypes.StringType: return value.toString()
        }
        value
    }
}

/** Layers of shapes, drawn as SVG. Longitudes and latitudes are in proportion for the middle of the map. */
class SedonaMap {
    static final List<String> OPTIONS = ['width', 'title', 'bounds']
    private static final int MOST_SHAPES = 20_000
    private static final int MARGIN = 12
    private static final List<String> HUES = ['#257de0', '#f47230', '#00b894', '#f2a600', '#ee7fac', '#008a17', '#6a4ce2', '#ec4647']
    private static final List<String> SHADES = ['#cce3fd', '#9dc8f7', '#6aabf1', '#338ced', '#2370cd', '#1757ac', '#0e3d7e']
    private static final String LAND = '#e9e7e0', EDGE = '#a9a69b', INK = '#0b0b0b', QUIET = '#5c5c5c', OTHER = '#b5b5b5', PAPER = '#ffffff'

    private final NotebookSedona sedona
    private final int width
    private final String title
    private final Envelope bounds
    private final List<Map<String, Object>> layers = []

    SedonaMap(NotebookSedona sedona, Map<String, ?> options) {
        this.sedona = sedona
        width = (options.width ?: 480) as int
        title = options.title
        if (options.bounds != null) {
            def edges = options.bounds as List
            if (edges.size() != 4 || edges[0] >= edges[2] || edges[1] >= edges[3]) {
                throw new IllegalArgumentException("bounds are [west, south, east, north], not $edges")
            }
            bounds = new Envelope(edges[0] as double, edges[2] as double, edges[1] as double, edges[3] as double)
        }
    }

    /** Puts a layer on top: a table's name, a query, a DataFrame, rows or a geometry. */
    SedonaMap add(Map<String, ?> options = [:], layer) {
        def all = options.collectEntries { [[color: 'colour', colors: 'colours'][it.key] ?: it.key, it.value] }
        NotebookSedona.unknown(all, ['colour', 'colours', 'range', 'size', 'label'])
        ['colours', 'range'].each { option ->
            if (all[option] != null && !all.colour) throw new IllegalArgumentException("$option needs a colour too: the column it's for")
        }
        if (all.colours != null && !((all.colours instanceof List || all.colours instanceof Map) && all.colours)) {
            throw new IllegalArgumentException("colours is a list of CSS colours, with the lowest number's first, or a map from names to colours, not $all.colours")
        }
        if (all.range != null && !(all.range instanceof List && all.range.size() == 2 && all.range.every { it instanceof Number } && all.range[0] < all.range[1])) {
            throw new IllegalArgumentException("range is [lowest, highest], not $all.range")
        }
        def rows = sedona.rows(layer, MOST_SHAPES + 1)
        if (rows.size() > MOST_SHAPES) {
            println "the first $MOST_SHAPES shapes: a query can choose which, or count them by area"
            rows = rows.take(MOST_SHAPES)
        }
        def columns = rows ? rows[0].keySet() : []
        def geometry = columns.find { name -> rows.any { it[name] instanceof Geometry } }
        if (rows && !geometry) throw new IllegalArgumentException("a layer needs a geometry column, such as ST_Point makes, and has ${columns.join(', ')}")
        ['size', 'label'].each { option ->
            if (rows && all[option] instanceof CharSequence && !(all[option].toString() in columns)) {
                throw new IllegalArgumentException("there's no column ${all[option]} for $option. There's ${columns.join(', ')}")
            }
        }
        if (rows && all.colour && !(all.colour.toString() in columns) && !(all.colour.toString() ==~ /#\p{XDigit}{3,8}|[a-z]+/)) {
            throw new IllegalArgumentException("${all.colour} is neither a column nor a CSS colour. The columns are ${columns.join(', ')}")
        }
        layers << [rows: rows.findAll { it[geometry] != null && !it[geometry].isEmpty() }, columns: columns, geometry: geometry] + all
        this
    }

    String toString() { "a map of ${layers.collect { it.rows.size() }.join(' + ')} shapes" }

    String getSvg() {
        def whole = new Envelope()
        layers.each { layer -> layer.rows.each { whole.expandToInclude(it[layer.geometry].envelopeInternal) } }
        def shown = bounds ?: whole
        if (shown.isNull()) shown = new Envelope(-180, 180, -90, 90)
        boolean degrees = [whole, shown].every { it.isNull() || it.minX >= -180.001 && it.maxX <= 360.001 && it.minY >= -90.001 && it.maxY <= 90.001 }
        double across = degrees ? Math.max(0.05, Math.cos(Math.toRadians((shown.minY + shown.maxY) / 2))) : 1
        double wide = shown.width * across, high = shown.height
        double top = title ? 30 : 0, room = width - 2 * MARGIN
        // to fit, without being too tall for a page. A single point has no size of its own
        double scale = wide || high ? [wide ? room / wide : Double.MAX_VALUE, high ? room * 1.6 / high : Double.MAX_VALUE].min() : 1
        double height = Math.max(60, high * scale)
        double middleX = shown.centre().x, middleY = shown.centre().y
        def x = { double it -> width / 2 + (it - middleX) * across * scale }
        def y = { double it -> top + MARGIN + height / 2 - (it - middleY) * scale }

        def marks = new StringBuilder(), labels = new StringBuilder(), legend = new StringBuilder()
        def keys = [], wanted = [], taken = []
        layers.each { layer ->
            def (Closure<String> colour, Map key) = colouring(layer)
            if (key) keys << key
            def size = sizing(layer)
            layer.rows.each { row ->
                Geometry shape = row[layer.geometry]
                if (!shape.envelopeInternal.intersects(shown)) return
                double radius = size(row)
                draw(marks, shape, x, y, colour(row), radius)
                boolean point = shape instanceof JtsPoint
                if (point) taken << [x(shape.x) - radius, y(shape.y) - radius, x(shape.x) + radius, y(shape.y) + radius]
                def text = layer.label ? row[layer.label.toString()] : null
                if (text == null) return
                def at = shape.interiorPoint.coordinate
                if (shown.contains(at)) wanted << [text: text.toString(), x: x(at.x), y: y(at.y), gap: point ? radius + 3 : 0]
            }
        }
        double foot = top + height + 2 * MARGIN
        // each where it fits beside its shape, or not at all: a closer look has room for more
        wanted.each { label ->
            double length = label.text.size() * 6.0 + 2
            def places = !label.gap ? [[label.x, label.y + 4, 'middle']] :
                    [[label.x + label.gap, label.y + 4, 'start'], [label.x - label.gap, label.y + 4, 'end'],
                     [label.x, label.y - label.gap - 1, 'middle'], [label.x, label.y + label.gap + 9, 'middle']]
            for (place in places) {
                def (double tx, double ty, String anchor) = place
                double left = anchor == 'start' ? tx : anchor == 'end' ? tx - length : tx - length / 2
                def box = [left, ty - 9, left + length, ty + 2]
                if (left < 2 || box[2] > width - 2 || box[1] < top || box[3] > foot) continue
                if (taken.any { box[0] < it[2] && it[0] < box[2] && box[1] < it[3] && it[1] < box[3] }) continue
                taken << box
                // drawn twice, as not everything that shows SVG can put the outline behind the letters
                def where = """x="${n(tx)}" y="${n(ty)}" text-anchor="$anchor" font-size="11\""""
                def words = GroovyDisplays.escape(label.text)
                labels << """<text $where fill="$PAPER" stroke="$PAPER" stroke-width="3" stroke-linejoin="round">$words</text>"""
                labels << """<text $where fill="$INK">$words</text>"""
                break
            }
        }
        double end = foot
        keys.each { end = drawKey(legend, it, end) }
        int tall = Math.ceil(end)
        """<svg xmlns="http://www.w3.org/2000/svg" width="$width" height="$tall" viewBox="0 0 $width $tall" font-family="sans-serif" """ +
                """role="img" aria-label="${GroovyDisplays.escape(title ?: toString())}"><rect width="$width" height="$tall" fill="$PAPER"/>""" +
                """<defs><clipPath id="map"><rect x="0" y="${n(top)}" width="$width" height="${n(foot - top)}"/></clipPath></defs>""" +
                (title ? """<text x="$MARGIN" y="20" font-size="14" font-weight="bold" fill="$INK">${GroovyDisplays.escape(title)}</text>""" : '') +
                """<g clip-path="url(#map)">$marks</g>$labels$legend</svg>"""
    }

    /** A place on the page, to a tenth of a pixel. */
    private static String n(double value) {
        double rounded = Math.round(value * 10) / 10d
        rounded == Math.rint(rounded) ? Long.toString((long) rounded) : Double.toString(rounded)
    }

    private static void draw(StringBuilder out, Geometry shape, Closure x, Closure y, String colour, double radius) {
        switch (shape) {
            case JtsPoint:
                out << """<circle cx="${n(x(shape.x))}" cy="${n(y(shape.y))}" r="${n(radius)}" fill="${colour ?: HUES[0]}" stroke="$PAPER" stroke-width="1"/>"""
                break
            case LineString:
                out << """<path d="${path(shape, x, y)}" fill="none" stroke="${colour ?: HUES[0]}" stroke-width="1.5" stroke-linejoin="round"/>"""
                break
            case JtsPolygon:
                def rings = [shape.exteriorRing] + (0..<shape.numInteriorRing).collect { shape.getInteriorRingN(it) }
                out << """<path d="${rings.collect { path(it, x, y) + 'Z' }.join('')}" fill="${colour ?: LAND}" fill-rule="evenodd" """ +
                        """stroke="${colour ? PAPER : EDGE}" stroke-width="0.7" stroke-linejoin="round"/>"""
                break
            default: // a collection
                for (int i = 0; i < shape.numGeometries; i++) draw(out, shape.getGeometryN(i), x, y, colour, radius)
        }
    }

    /** Leaves out what's too close to the last point to see. */
    private static String path(LineString line, Closure x, Closure y) {
        def out = new StringBuilder()
        def points = line.coordinateSequence
        double lastX = 0, lastY = 0
        int last = points.size() - 1
        for (int i = 0; i <= last; i++) {
            double px = x(points.getX(i)), py = y(points.getY(i))
            if (i > 0 && i < last && Math.abs(px - lastX) < 0.5 && Math.abs(py - lastY) < 0.5) continue
            out << (i ? 'L' : 'M') << n(px) << ' ' << n(py)
            lastX = px
            lastY = py
        }
        out
    }

    /** What gives a row's colour, or null for the usual, and the key to it: shades for numbers, and up to eight colours for names. */
    private static List colouring(Map<String, Object> layer) {
        def colour = layer.colour?.toString()
        if (!colour || !(colour in layer.columns)) return [{ colour }, null]
        if (layer.colours instanceof Map) {
            def of = layer.colours.collectEntries { [it.key.toString(), it.value.toString()] }
            return [{ row -> of[row[colour]?.toString()] ?: OTHER }, [name: colour, names: of]]
        }
        def values = layer.rows*.get(colour).findAll { it != null }
        if (!values) return [{ OTHER }, null]
        if (values.every { it instanceof Number }) {
            def shades = layer.colours ? layer.colours*.toString() : SHADES
            double low = layer.range ? layer.range[0] : values.min(), high = layer.range ? layer.range[1] : values.max()
            // a shade for each of a few whole numbers, such as scores
            if (!layer.range && high - low < shades.size() && values.every { it == Math.rint(it as double) }) {
                int steps = high - low
                def of = (0..steps).collectEntries { [((long) low + it).toString(), shades[steps ? Math.round(it * (shades.size() - 1) / steps) as int : shades.size().intdiv(2)]] }
                return [{ row -> row[colour] == null ? OTHER : of[(row[colour] as long).toString()] }, [name: colour, names: of]]
            }
            def shade = { row ->
                if (row[colour] == null) return OTHER
                double part = high == low ? 0.5 : (row[colour] - low) / (high - low)
                shades[Math.max(0, Math.min(shades.size() - 1, (int) (part * shades.size())))]
            }
            return [shade, [name: colour, low: low, high: high, shades: shades]]
        }
        def names = values.countBy { it.toString() }.sort { a, b -> b.value <=> a.value ?: a.key <=> b.key }.keySet() as List // the commonest first
        def hues = layer.colours ? layer.colours*.toString() : HUES
        def used = names.take(names.size() > hues.size() ? hues.size() - 1 : hues.size()).sort()
        def of = [used, hues].transpose().collectEntries()
        [{ row -> of[row[colour]?.toString()] ?: OTHER }, [name: colour, names: of + (names.size() > used.size() ? [others: OTHER] : [:])]]
    }

    /** What gives the radius of a row's point: by area, if it's for a column. */
    private static Closure<Double> sizing(Map<String, Object> layer) {
        if (layer.size instanceof Number) return { layer.size as double }
        if (!layer.size) return { layer.rows.size() > 2000 ? 2d : 4.5d }
        def column = layer.size.toString()
        def of = { row -> Math.abs((row[column] ?: 0) as double) }
        double most = layer.rows.collect(of).max() ?: 1
        return { row -> 2 + 12 * Math.sqrt(of(row) / most) }
    }

    private double drawKey(StringBuilder out, Map key, double from) {
        double at = MARGIN, line = from + 8
        def text = { String words, String ink = INK ->
            out << """<text x="${n(at)}" y="${n(line + 4)}" font-size="11" fill="$ink">${GroovyDisplays.escape(words)}</text>"""
            at += words.size() * 6.2 + 8
        }
        text(key.name, QUIET)
        if (key.names) {
            key.names.each { String name, String colour ->
                if (at + 14 + name.size() * 6.2 > width - MARGIN) {
                    at = MARGIN
                    line += 18
                }
                out << """<circle cx="${n(at + 5)}" cy="${n(line)}" r="4.5" fill="$colour"/>"""
                at += 13
                text(name)
            }
        } else {
            def number = { double it -> it == Math.rint(it) && Math.abs(it) < 1e9 ? Long.toString((long) it) : String.format(Locale.ROOT, '%.3g', it) }
            text(number(key.low))
            double wide = Math.min(18, 180 / key.shades.size())
            key.shades.each {
                out << """<rect x="${n(at)}" y="${n(line - 5)}" width="${n(wide)}" height="10" fill="$it"/>"""
                at += wide
            }
            at += 6
            text(number(key.high))
        }
        line + 16
    }
}

// %%
// they warn of what's meant to happen, such as replacing Spark's few functions of the same names
['org.apache.sedona', 'org.apache.spark.sql.sedona_sql', 'org.apache.spark.sql.catalyst.analysis.SimpleFunctionRegistry', 'org.apache.spark.graphframes',
 'org.graphframes', 'org.apache.spark.util.SparkStringUtils', 'org.apache.spark.sql.catalyst.util.package'].each { Slf4jLogging.set(it, 'error') }

sedona = new NotebookSedona()
sedona.session()

BaseKernel.notebookKernel().renderer.createRegistration(SedonaMap).preferring('image/svg+xml').register { map, context ->
    context.outputContainer.putData(MIMEType.IMAGE_SVG, map.svg)
    context.outputContainer.putText(map.toString())
}

"Sedona 1.9.1 as sedona: ST_ functions for spark.rows 'select ...', sedona.table and sedona.read for places, and sedona.map draws them"
